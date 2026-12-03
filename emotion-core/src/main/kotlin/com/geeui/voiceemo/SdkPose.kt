/** Posture complète du robot pour une émotion : visage, oreilles, lumière, geste et son. */
package com.geeui.voiceemo

/** Posture du robot pour une émotion : numéro de visage, mouvement des oreilles, couleur de lumière, geste du corps et son. Une lumière ou un geste vide signifie « ne rien faire ». L'angle des oreilles va de 0 à 90. */
data class SdkPose(
    val faceId: String,
    val earCmd: Int,
    val earStep: Int,
    val earSpeedMs: Int,
    val earAngle: Int,
    val light: String?,
    val action: Int?,
    val sound: String?,
)

/** Table qui associe chaque émotion à une posture concrète (visage, oreilles, lumière, geste, son). */
object SdkMap {
    /** Renvoie la posture à appliquer pour cette émotion. Au neutre, pas de lumière, pas de geste, pas de son. */
    fun pose(emotion: Emotion): SdkPose = when (emotion) {
        Emotion.HAPPY -> SdkPose(FaceCodes.of(Emotion.HAPPY), 3, 2, 250, 60, "YELLOW", 77, "a0032")
        Emotion.SAD -> SdkPose(FaceCodes.of(Emotion.SAD), 1, 1, 500, 40, "BLUE", 20, "a0086")
        Emotion.ANGRY -> SdkPose(FaceCodes.of(Emotion.ANGRY), 2, 2, 200, 70, "RED", 15, "a0020")
        Emotion.FEAR -> SdkPose(FaceCodes.of(Emotion.FEAR), 1, 1, 400, 30, "CYAN", 44, "a0037")
        Emotion.SURPRISE -> SdkPose(FaceCodes.of(Emotion.SURPRISE), 3, 1, 150, 90, "WHITE", 76, "a0095")
        // Recoil: ears pull in, purple (not angry red), a small shudder. a0033 反感 = aversion / disgust.
        Emotion.DISGUST -> SdkPose(FaceCodes.of(Emotion.DISGUST), 2, 1, 300, 50, "PURPLE", 24, "a0033")
        Emotion.NEUTRAL -> SdkPose(FaceCodes.of(Emotion.NEUTRAL), 1, 1, 400, 0, null, null, null)
    }
}
