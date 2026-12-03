/** Assemble une réponse parlée : émotion retenue, humeur, posture et choix de la voix. */
package com.geeui.voiceemo

/** Une réponse après arbitrage et humeur : le texte à dire, ce que l'utilisateur a exprimé, l'humeur du robot, la posture et le moteur de voix. Les commandes directes (avancer, etc.) ne passent pas par ici. */
data class EmotionTurn(
    val say: String,
    val user: Affect,
    val mood: Affect,
    val pose: SdkPose,
    val engine: TtsEngine,
)

/** Enchaîne arbitrage, mise à jour de l'humeur et choix de la voix pour produire une EmotionTurn. */
object EmotionPipeline {
    /** À partir du texte à dire et des votes voix/texte, met à jour l'humeur et construit la réponse complète (posture + voix). */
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
