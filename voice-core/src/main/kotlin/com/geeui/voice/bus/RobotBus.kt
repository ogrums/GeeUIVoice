/** Le « bus » du robot : commandes pour parler, bouger, changer de visage, bouger les oreilles et allumer l'antenne. */
package com.geeui.voice.bus

import com.geeui.voiceemo.SdkPose

/** Ce que le robot sait faire sur demande (parole, mouvement, visage, oreilles, lumière). En usage réel, l'application Android envoie ces ordres au service du robot. Dans les tests, on utilise un enregistreur (RecordingBus). */
interface RobotBus {
    /** Envoie une commande interne (volume, photo, redémarrage, ouvrir une appli…). */
    fun speechCmd(command: String, data: String)
    /** Fait dire un texte au robot par sa voix intégrée (pas notre synthèse habituelle). */
    fun speakText(text: String)
    /** Lance un mouvement du corps (avancer, geste…), avec un numéro, un nombre de pas et une vitesse. */
    fun controlMotion(number: Int, step: Int, speed: Int)
    /** Affiche un visage, identifié par son code (par exemple h0059). */
    fun showFace(faceId: String)
    /** Bouge les oreilles : type de geste, pas, vitesse et angle. */
    fun ears(cmd: Int, step: Int, speedMs: Int, angle: Int)
    /** Allume ou éteint la lumière de l'antenne, avec une couleur numérotée. */
    fun antennaLight(on: Boolean, color: Int)
}

/** Traduit un nom de couleur (RED, BLUE, PURPLE…) en numéro compris par le robot, ou rien si le nom est inconnu. */
fun lightId(name: String?): Int? = when (name) {
    "RED" -> 1
    "GREEN" -> 2
    "BLUE" -> 3
    "ORANGE" -> 4
    "WHITE" -> 5
    "YELLOW" -> 6
    "PURPLE" -> 7
    "CYAN" -> 8
    "BLACK" -> 9
    else -> null
}

/** Face, ears, antenna light, and the emotion gesture. Neutral turns the light off and does not step. */
fun RobotBus.applyPose(pose: SdkPose) {
    showFace(pose.faceId)
    ears(pose.earCmd, pose.earStep, pose.earSpeedMs, pose.earAngle)
    val color = lightId(pose.light)
    if (color == null) antennaLight(false, 0) else antennaLight(true, color)
    val action = pose.action
    if (action != null) controlMotion(action, 1, 3)
}

/** Durée pendant laquelle la posture reste visible après la fin de la phrase, avant le retour au repos. C'est une courte queue (0,8 s), pas un maintien de 3 s. */
object PoseTiming {
    /** Attente après la phrase avant de revenir au repos, en millisecondes (800). */
    const val REST_AFTER_MS = 800L
}
/** Motion 0 is AT+MOVEW,0 (立正). The rest face is RestFace.current (h0059, or the robot mood). Angle 0 is rewritten to 90, so the ears come back to 15. */
fun RobotBus.standAtAttention() {
    showFace(RestFace.current)
    antennaLight(false, 0)
    ears(3, 1, 400, 15)
    controlMotion(0, 1, 1)
}

/** Prépare le message JSON que GeeUIFace et le service de tâches acceptent pour changer de visage. */
fun faceCommand(id: String): String =
    """{"face":"$id","filePrefix":null,"times":null,"desc":null,"id":0,"is24HourGesture":false}"""

/** Chemin de la vidéo du visage dans notre application. Ces fichiers ne sont pas visibles tels quels sur le disque du robot. */
fun bundledFace(id: String) = "video/$id.mp4"

/** Visage de repos par défaut (h0059). */
const val IDLE_FACE = "h0059"

/** Visage d'écoute (h0347), celui de l'assistant d'origine au début d'une phrase. Il est dans l'application GeeUIFace du robot, pas dans la liste publique h0001–h0302. */
const val LISTEN_FACE = "h0347"
/** Visage d'attente (h0242) pendant que la phrase part à la transcription et à la discussion. Il n'y a pas d'étape de « réflexion » séparée. */
const val BACKEND_FACE = "h0242"
/** Autre nom de l'attente (BACKEND_FACE), pour que les réglages think_face restent valables. */
const val THINK_FACE = BACKEND_FACE
/** Visage de parole (h0292) : les yeux et une bouche qui bouge. */
const val SPEAK_FACE = "h0292"

/** Numéros de visages du dialogue, réglables (écoute, attente, parole). Les valeurs par défaut sont h0347, h0242 et h0292. */
object DialogueFaces {
    @Volatile var listen: String = LISTEN_FACE
    @Volatile var think: String = THINK_FACE
    @Volatile var speak: String = SPEAK_FACE
    /** Remet les visages du dialogue et le réglage de parole à leurs valeurs par défaut. */
    @Volatile var speakDuringTalk: Boolean = true

    fun reset() {
        listen = LISTEN_FACE
        think = THINK_FACE
        speak = SPEAK_FACE
        speakDuringTalk = true
    }

    /** Vrai si ce visage est une émotion de réponse, et non un visage de repos, d'écoute ou d'attente. */
    fun isEmotion(pose: String): Boolean =
        pose.isNotBlank() && !RestFace.isRest(pose) && pose != listen && pose != think

    /** Lit le réglage : « speak » (défaut, la bouche pendant la phrase) ou « emotion » (l'émotion pendant la phrase). */
    fun parseTalkFace(raw: String?): Boolean =
        raw?.trim()?.lowercase() !in setOf("emotion", "émotion", "emo")

    /** Lit un numéro de visage (h0180, H0180 ou 0180). Une valeur inconnue garde le recours fourni. */
    fun parseId(raw: String?, fallback: String): String {
        val trimmed = raw?.trim()?.lowercase().orEmpty()
        if (trimmed.isEmpty()) return fallback
        val id = if (trimmed.startsWith("h")) trimmed else "h$trimmed"
        return if (id.matches(Regex("h\\d{4}"))) id else fallback
    }
}

/** Quel visage montrer à l'écran selon l'étape (écoute, attente, parole, repos) et si le robot est en train de parler. La même décision est envoyée au robot, même si notre écran n'est pas devant. Une émotion l'emporte sur la bouche si on a choisi ce mode. Après la phrase, l'émotion reste jusqu'au retour au repos. On évite un éclair du visage d'attente au moment de revenir au calme. */
fun dialogueFace(mode: String, playing: Boolean, pose: String): String {
    // The listen / backend clips are states, not emotions: they must not stay on while speaking.
    val emotion = DialogueFaces.isEmotion(pose)
    // talk_face=speak (default): the mouth clip while the robot speaks, emotion after it.
    // talk_face=emotion: the answer's emotion face replaces the mouth.
    val emotionWhileTalking = emotion && !DialogueFaces.speakDuringTalk
    return when {
        playing -> if (emotionWhileTalking) pose else DialogueFaces.speak
        mode == "talk" && emotionWhileTalking -> pose
        mode == "hear" -> DialogueFaces.listen
        mode == "think" || mode == "talk" -> DialogueFaces.think
        // Back at rest the pose can still be the listen / backend clip for a moment
        // (mode changes before the rest face is recorded): show the rest face, not a flash of h0242.
        pose == DialogueFaces.listen || pose == DialogueFaces.think -> RestFace.current
        else -> pose
    }
}

/** Vrai si on a demandé l'écran de boutons de mise au point. Sinon, le visage s'affiche en plein écran, micro ouvert. */
fun debugLaunch(mode: String?, debug: String? = null): Boolean {
    if (mode?.trim()?.equals("debug", ignoreCase = true) == true) return true
    val flag = debug?.trim()?.lowercase()
    return flag == "1" || flag == "true" || flag == "yes"
}

/** Faux bus pour les tests : il n'envoie rien au robot, il note simplement chaque ordre reçu. */
class RecordingBus(private val clock: () -> Long = { System.currentTimeMillis() }) : RobotBus {
    /** Liste des ordres reçus, sous forme de texte, pour les vérifications. */
    val events = mutableListOf<String>()
    /** Liste des visages demandés, avec le moment où ils l'ont été. */
    val faces = mutableListOf<com.geeui.voice.session.FaceEvent>()

    /** Envoie une commande interne (volume, photo, redémarrage, ouvrir une appli…). */
    override fun speechCmd(command: String, data: String) {
        events += "speech $command $data"
    }

    /** Fait dire un texte au robot par sa voix intégrée (pas notre synthèse habituelle). */
    override fun speakText(text: String) {
        events += "tts $text"
    }

    /** Lance un mouvement du corps (avancer, geste…), avec un numéro, un nombre de pas et une vitesse. */
    override fun controlMotion(number: Int, step: Int, speed: Int) {
        events += "motion $number $step $speed"
    }

    /** Affiche un visage, identifié par son code (par exemple h0059). */
    override fun showFace(faceId: String) {
        events += "face $faceId"
        faces += com.geeui.voice.session.FaceEvent(faceId, clock())
    }

    /** Bouge les oreilles : type de geste, pas, vitesse et angle. */
    override fun ears(cmd: Int, step: Int, speedMs: Int, angle: Int) {
        events += "ears $cmd $step $speedMs $angle"
    }

    /** Allume ou éteint la lumière de l'antenne, avec une couleur numérotée. */
    override fun antennaLight(on: Boolean, color: Int) {
        events += if (on) "light $color" else "light off"
    }
}
