/** Ordre exact des commandes du service interne du robot : un mauvais numéro enverrait la mauvaise action. */
package com.geeui.voice.bus

/** Ordre des méthodes du service Letianpai du robot. Le numéro d'une commande est sa position plus un. Un catalogue plus court appellerait la mauvaise méthode, et le robot ignorerait l'ordre sans rien signaler. */
object LtpApi {
    /** Nom officiel de l'interface du service robot. */
    const val TOKEN = "com.renhejia.robot.letianpaiservice.ILetianpaiService"
    /** Nom officiel de l'interface qui reçoit les événements de parole. */
    const val SPEECH_CALLBACK_TOKEN = "com.letianpai.robot.letianpaiservice.LtpSpeechCallback"

    /** Liste ordonnée de toutes les commandes, à ne pas réordonner. */
    val methods = listOf(
        "getRobotStatus",
        "setCommand",
        "setRobotStatus",
        "registerCallback",
        "unregisterCallback",
        "setLongConnectCommand",
        "registerLCCallback",
        "unregisterLCCallback",
        "setMcuCommand",
        "registerMcuCmdCallback",
        "unregisterMcuCmdCallback",
        "setAudioEffect",
        "registerAudioEffectCallback",
        "unregisterAudioEffectCallback",
        "setExpression",
        "registerExpressionCallback",
        "unregisterExpressionCallback",
        "setAppCmd",
        "registerAppCmdCallback",
        "unregisterAppCmdCallback",
        "setRobotStatusCmd",
        "registerRobotStatusCallback",
        "unregisterRobotStatusCallback",
        "setTTS",
        "registerTTSCallback",
        "unregisterTTSCallback",
        "setSpeechCmd",
        "registerSpeechCallback",
        "unregisterSpeechCallback",
        "setSensorResponse",
        "registerSensorResponseCallback",
        "unregisterSensorResponseCallback",
        "setMiCmd",
        "registerMiCmdResponseCallback",
        "unregisterMiCmdResponseCallback",
        "setIdentifyCmd",
        "registerIdentifyCmdCallback",
        "unregisterIdentifyCmdCallback",
        "setBleCmd",
        "registerBleCmdCallback",
        "unregisterBleCmdCallback",
        "setBleResponse",
        "registerBleResponseCallback",
        "unregisterBleResponseCmdCallback",
    )

    /** Renvoie le numéro à envoyer pour ce nom de commande. Une commande inconnue provoque une erreur. */
    fun code(name: String): Int {
        val index = methods.indexOf(name)
        if (index < 0) throw IllegalArgumentException(name)
        return index + 1
    }
}
