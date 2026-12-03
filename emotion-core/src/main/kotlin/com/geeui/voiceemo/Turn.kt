/** Builds a spoken reply: chosen emotion, mood, pose, and which voice to use. */
package com.geeui.voiceemo

/** A reply after arbitration and mood: the text to say, what the user expressed, the robot’s mood, the pose, and the voice engine. Direct commands (walk forward, and so on) do not go through here. */
data class EmotionTurn(
    val say: String,
    val user: Affect,
    val mood: Affect,
    val pose: SdkPose,
    val engine: TtsEngine,
)

/** Runs arbitration, updates the mood, and chooses the voice to produce an EmotionTurn. */
object EmotionPipeline {
    /** From the text to say and the voice/text votes, updates the mood and builds the full reply (pose + voice). */
    fun turn(
        say: String,
        audio: Affect,
        text: Affect,
        mood: Mood,
        now: Long,
        sidecarOkAt: Long,
    ): EmotionTurn {
        val user = Arbiter.merge(audio, text)
        mood.observe(user, now)
        val felt = mood.snapshot(now)
        val shown = if (felt.confidence >= 0.25f) felt.emotion else Emotion.NEUTRAL
        return EmotionTurn(
            say = say,
            user = user,
            mood = felt,
            pose = SdkMap.pose(shown),
            engine = TtsRoute.choose(say, shown, sidecarOkAt, now),
        )
    }
}
