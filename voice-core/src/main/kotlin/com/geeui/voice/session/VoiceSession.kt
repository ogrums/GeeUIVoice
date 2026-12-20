/** One conversation turn: direct commands first, then chat, voice, face, and the return to rest. */
package com.geeui.voice.session

import com.geeui.voice.bus.IDLE_FACE
import com.geeui.voice.bus.RobotBus
import com.geeui.voice.bus.PoseTiming
import com.geeui.voice.bus.applyPose
import com.geeui.voice.bus.standAtAttention
import com.geeui.voice.engine.Chat
import com.geeui.voice.engine.LemonadeClient
import com.geeui.voice.engine.StreamingChat
import com.geeui.voice.engine.TextToSpeech
import com.geeui.voice.engine.TtsPlan
import com.geeui.voice.engine.isErrorText
import com.geeui.voice.engine.isPlaceholderReply
import com.geeui.voiceemo.TtsEngine
import com.geeui.voice.skill.SkillLexicon
import com.geeui.voice.skill.SkillRouter
import com.geeui.voiceemo.Affect
import com.geeui.voiceemo.Emotion
import com.geeui.voiceemo.EmotionPipeline
import com.geeui.voiceemo.EmotionTurn
import com.geeui.voiceemo.Mood
import com.geeui.voiceemo.TextAffect

/** Where the conversation is: at rest, listening, or speaking. */
enum class Dialogue { Idle, Listening, Speaking }

/** Runs a full turn: known commands first (“avance”), a photo if we are asked to look, a Hermes task if one is handed over, otherwise chat, pose, speech, then back to rest. */
class VoiceSession(
    private val bus: RobotBus,
    private val tts: TextToSpeech,
    private val chat: Chat,
    private val language: String = "fr",
    charging: () -> Boolean = { false },
    private val mood: Mood? = null,
    private val onEmotion: ((EmotionTurn) -> Unit)? = null,
    private val audioAffect: () -> Affect = { Affect.UNKNOWN },
    private val now: () -> Long = { System.currentTimeMillis() },
    private val sidecarOkAt: () -> Long = { 0L },
    private val plan: TtsPlan? = null,
    private val pause: (Long) -> Unit = { Thread.sleep(it) },
    private val fusion: com.geeui.voiceemo.EmotionFusion? = null,
    /** Action kinds allowed for the person who just spoke (sidecar allowed_actions); null = all. */
    private val allowedActions: () -> Set<String>? = { null },
    /** One JPEG on demand ("qu'est-ce que tu vois ?"), or null when the camera fails. Null = no vision. */
    private val camera: (() -> ByteArray?)? = null,
    /** Tasks handed to Hermes through the sidecar (« confie à Hermes … »). Null = off. */
    private val hermes: HermesDesk? = null,
    /**
     * Spontaneous greeting for a face recognized at wake time (« Bonjour John ! »), said once
     * just before the turn is handled, so it never talks over the question. Null = none.
     */
    private val greeting: () -> String? = { null },
    /** « retiens mon visage », « oublie mon visage », « tu me reconnais ? ». Null = face recognition off. */
    private val faces: com.geeui.voice.face.FaceVoice? = null,
    /** Name from the sidecar voice recognition for this turn ("" = unknown). */
    private val speaker: () -> String = { "" },
) {
    private val skills = SkillRouter(bus, charging)
    /** Action waiting for a “oui” (walk forward or go home). */
    private var pending: RobotAction? = null
    private var pendingAt = 0L
    /** Current state of the conversation (rest, listen, speak). */
    var state: Dialogue = Dialogue.Idle
        private set

    /** If the sentence asks to look, takes a photo and attaches it to the next chat turn. If the camera fails, the model is told not to invent what it sees. */
    private fun look(text: String): String {
        val shoot = camera ?: return text
        if (!VisionIntent.wants(text)) return text
        val jpeg = try {
            shoot()
        } catch (_: Exception) {
            null
        }
        if (jpeg == null || jpeg.isEmpty()) return VisionIntent.BLIND + text
        chat.attachImage(jpeg)
        return text
    }

    /** Handles a user sentence and returns the text that was spoken (or a short confirmation). This is the heart of a turn. */
    fun onUserText(text: String): String {
        val hello = try {
            greeting()
        } catch (_: Exception) {
            null
        }
        if (!hello.isNullOrBlank()) say(hello)
        state = Dialogue.Listening
        val waiting = pending
        pending = null
        if (waiting != null && now() - pendingAt <= CONFIRM_MS) {
            if (ActionTags.isYes(text)) {
                if (allowed(waiting.kind)) run(waiting) else say(REFUSED)
                state = Dialogue.Idle
                return ""
            }
            if (NO.containsMatchIn(text)) {
                say(CANCELLED)
                state = Dialogue.Idle
                return ""
            }
        }
        val faceLine = try {
            faces?.handle(text, speaker()) { say(it) }
        } catch (_: Exception) {
            null
        }
        if (faceLine != null) return say(faceLine)
        val hit = SkillLexicon.match(text)
        if (hit != null && !allowed(kindOf(hit.id))) {
            say(REFUSED)
            state = Dialogue.Idle
            return ""
        }
        if (hit != null && skills.handle(hit)) {
            state = Dialogue.Idle
            return ""
        }
        val desk = hermes
        if (desk != null && HermesDesk.mayConcern(text)) {
            if (!allowed(HERMES_KIND)) {
                if (HermesDesk.mentionsHermes(text)) {
                    say(REFUSED)
                    state = Dialogue.Idle
                    return ""
                }
            } else {
                val line = try {
                    desk.handle(text)
                } catch (_: Exception) {
                    null
                }
                if (line != null) return say(line)
            }
        }
        state = Dialogue.Speaking
        val asked = look(text)
        val answer = StringBuilder()
        val tags = com.geeui.voiceemo.EmotionTagParser()
        var tagged = false
        var replyEmotion = Emotion.NEUTRAL
        var nuanceFace: String? = null
        fun delta(piece: String) {
            val parsed = tags.consume(piece)
            if (parsed.emotion != Emotion.NEUTRAL) {
                tagged = true
                replyEmotion = parsed.emotion
            }
            if (parsed.face != null) nuanceFace = parsed.face
            answer.append(parsed.text)
        }
        if (chat is StreamingChat) {
            chat.stream(asked) { piece -> delta(piece) }
            answer.append(tags.finish().text)
        } else {
            delta(chat.reply(asked))
            answer.append(tags.finish().text)
        }
        val rawAnswer = answer.toString()
        if (isErrorText(rawAnswer)) {
            return say(LemonadeClient.SPOKEN_ERROR)
        }
        if (isPlaceholderReply(ActionTags.split(rawAnswer).first)) {
            return say(NO_ANSWER)
        }
        val (withoutActions, taggedActions) = ActionTags.split(rawAnswer)
        // Guard: a [move:…] or [home] tag only counts if the user really asked to move or go home.
        val actions = ActionTags.keepIntended(taggedActions, text)
        // Always look at a trailing emoji, even when a [happy] tag is already present.
        // Previously a leading tag skipped the cue, and a tag alone stayed under the
        // fusion threshold, so a reply like "[happy] 😄" left the face at h0059.
        val cue = com.geeui.voiceemo.EmojiEmotion.cue(withoutActions)
        if (cue?.face != null && nuanceFace == null) nuanceFace = cue.face
        if (!tagged && cue != null) {
            tagged = true
            if (cue.emotion != Emotion.NEUTRAL) replyEmotion = cue.emotion
        }
        val whole = spoken(withoutActions)
        var moved = false
        var pendingPose: com.geeui.voiceemo.SdkPose? = null
        if (mood != null) {
            val fused = fusion?.fuse(
                audioAffect().emotion,
                audioAffect().confidence.toDouble(),
                replyEmotion,
                tagged,
            )
            // Emoji (or a tag when fusion is missing) still shows a face if audio did not win.
            val reaction = when {
                fused != null && fused.emotion != Emotion.NEUTRAL -> fused
                cue != null && cue.emotion != Emotion.NEUTRAL ->
                    com.geeui.voiceemo.EmotionFusion.Result(cue.emotion, EMOJI_SCORE)
                tagged && replyEmotion != Emotion.NEUTRAL && fused == null ->
                    com.geeui.voiceemo.EmotionFusion.Result(replyEmotion, EMOJI_SCORE)
                else -> fused
            }
            val base = EmotionPipeline.turn(
                say = whole,
                audio = if (reaction == null) audioAffect() else Affect(
                    reaction.emotion,
                    reaction.score.toFloat().coerceIn(0f, 1f),
                ),
                // Fusion is the single arbiter; avoid a second Arbiter.merge pass.
                text = when {
                    reaction != null -> Affect.UNKNOWN
                    cue != null && cue.emotion != Emotion.NEUTRAL ->
                        Affect(cue.emotion, EMOJI_SCORE.toFloat())
                    else -> TextAffect.of(text)
                },
                mood = mood,
                now = now(),
                sidecarOkAt = sidecarOkAt(),
            )
            // The fused (or emoji) emotion drives the face, not a diluted mood leftover.
            val poseEmotion = when {
                reaction != null && reaction.emotion != Emotion.NEUTRAL -> reaction.emotion
                else -> if (base.mood.confidence >= 0.25f) base.mood.emotion else Emotion.NEUTRAL
            }
            var pose = com.geeui.voiceemo.SdkMap.pose(poseEmotion)
            val nuance = nuanceFace
            val nuanceEmotion = com.geeui.voiceemo.FaceCodes.NUANCE.values
                .firstOrNull { it.second == nuance }?.first
            // A finer face (🥰 😂 🤔 or [love]…) when audio did not pick a different emotion.
            if (nuance != null && (poseEmotion == Emotion.NEUTRAL || poseEmotion == nuanceEmotion || nuanceEmotion == null)) {
                pose = pose.copy(faceId = nuance)
            }
            val turn = base.copy(pose = pose)
            plan?.engine = turn.engine
            plan?.emotion = poseEmotion.name.lowercase()
            plan?.prosody = if (reaction == null) com.geeui.voiceemo.Prosody.NEUTRAL
            else com.geeui.voiceemo.EmotionProsody.of(reaction.emotion, reaction.score)
            onEmotion?.invoke(turn)
            // Keep the thinking face until TTS starts. An emoji-only reply has
            // nothing to play, so apply immediately; EchoTts (tests) never
            // fires whenAudible, so we also apply after speak() if needed.
            tts.whenAudible {
                if (pose.faceId != IDLE_FACE) {
                    bus.applyPose(pose)
                    moved = true
                }
            }
            if (whole.isEmpty() && pose.faceId != IDLE_FACE) {
                bus.applyPose(pose)
                moved = true
            }
            pendingPose = pose
        }
        if (whole.isNotEmpty()) tts.speak(whole, language)
        if (!moved) {
            val pose = pendingPose
            if (pose != null && pose.faceId != IDLE_FACE && whole.isNotEmpty()) {
                bus.applyPose(pose)
                moved = true
            }
        }
        // Hold the emotion face for the whole clip (speak is blocking) plus a short
        // tail, then rest. Do not start the rest timer at the beginning of speech.
        if (moved) {
            pause(PoseTiming.REST_AFTER_MS)
            bus.standAtAttention()
        }
        // AGENTS.md: one action tag per reply. Others are dropped.
        actions.firstOrNull()?.let { act(it) }
        state = Dialogue.Idle
        return whole
    }

    /** True if this person is allowed to do this kind of action (list from the sidecar, or everyone if the list is missing). */
    private fun allowed(kind: String): Boolean = allowedActions()?.contains(kind) ?: true

    /** Starts the action, or first asks for confirmation to walk and go home, or politely refuses if it is not allowed. */
    private fun act(action: RobotAction) {
        when {
            !allowed(action.kind) -> say(REFUSED)
            action.needsConfirmation -> {
                say(ASK)
                pending = action
                pendingAt = now()
            }
            else -> run(action)
        }
    }

    /** Really runs the action (a command or a light). */
    private fun run(action: RobotAction) {
        val hit = action.hit
        if (hit != null) {
            skills.handle(hit)
        } else if (action.light != null) {
            bus.antennaLight(action.light != 0, action.light)
        }
    }

    /**
     * Initiative from the sidecar (reminder, follow-up): say [text] as is, with its leading
     * emotion tag driving face and voice, without calling the LLM or the skills.
     * Also used for the short confirmation / refusal lines of action tags.
     */
    /** A question of ours (« comment tu t'appelles ? ») waits for its answer: the mic must stay open. */
    fun awaitsAnswer(): Boolean = faces?.asking == true

    /** The mic is open again after the question: the answer window starts now. */
    fun answerWindowOpened() {
        faces?.listening()
    }

    fun say(text: String): String {
        state = Dialogue.Speaking
        val tags = com.geeui.voiceemo.EmotionTagParser()
        val head = tags.consume(text)
        val whole = spoken(head.text + tags.finish().text)
        val emotion = head.emotion
        var moved = false
        // Short system / initiative lines must not inherit CosyVoice from the previous turn.
        plan?.engine = TtsEngine.KOKORO
        if (mood != null && emotion != com.geeui.voiceemo.Emotion.NEUTRAL) {
            plan?.emotion = emotion.name.lowercase()
            plan?.prosody = com.geeui.voiceemo.EmotionProsody.of(emotion, INITIATIVE_SCORE)
            val pose = com.geeui.voiceemo.SdkMap.pose(emotion)
            tts.whenAudible {
                moved = true
                bus.applyPose(pose)
            }
        }
        if (whole.isNotEmpty()) tts.speak(whole, language)
        if (moved) {
            pause(PoseTiming.REST_AFTER_MS)
            bus.standAtAttention()
        }
        plan?.prosody = com.geeui.voiceemo.Prosody.NEUTRAL
        state = Dialogue.Idle
        return whole
    }

    /** Cleans the text before speaking it: emojis and some symbols would be spelled out, so only letters, spaces, and usual punctuation are kept. Internal sidecar tags are never spoken. */
    private fun spoken(raw: String): String {
        // Sidecar tags such as [rappel:2026-11-10T19:30|linge] are read by the sidecar, never spoken.
        var s = raw.replace(Regex("\\[[a-zA-Z_]+:[^\\]\\n]{0,120}]"), "")
        s = com.geeui.voiceemo.EmojiEmotion.strip(s)
        s = s.replace(Regex("\\[([^\\]]+)]\\([^)]*\\)")) { it.groupValues[1] }
        s = s.replace(Regex("(?m)^#{1,6}\\s*"), "")
        s = s.replace(Regex("[*_`~]+"), "")
        s = s.replace(Regex("\\s+"), " ").trim()
        return s
    }

    companion object {
        const val CONFIRM_MS = 10_000L
        /** allowed_actions kind needed to hand a task to Hermes (null list = everyone). */
        const val HERMES_KIND = "hermes"
        const val ASK = "Je peux y aller ?"
        /** Spoken when the chat returned nothing (empty reply or an « (empty) » placeholder). */
        const val NO_ANSWER = "Je n'ai pas de réponse, tu peux répéter ?"
        const val CANCELLED = "D'accord, je ne bouge pas."
        const val REFUSED = "Je n'ai pas le droit de faire ça pour toi."
        private val NO = Regex("^\\W*(non|nan|stop|attends|annule|pas maintenant)\\b", RegexOption.IGNORE_CASE)

        /** Turns a local command (walk forward, volume, and so on) into an action type, to check permissions. */
        fun kindOf(skill: String): String = when (skill) {
            "actin" -> "move"
            "goHome" -> "home"
            "takePhoto" -> "photo"
            "volumeUp", "volumeDown", "volumemax", "volumemix", "volumeadjust" -> "volume"
            else -> "other"
        }

        private const val INITIATIVE_SCORE = 0.7
        private const val EMOJI_SCORE = 0.7
    }
}
