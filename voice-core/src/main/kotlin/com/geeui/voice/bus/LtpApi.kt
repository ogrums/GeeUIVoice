/** Exact order of the robot’s internal service commands: a wrong number would send the wrong action. */
package com.geeui.voice.bus

/** Order of the robot’s Letianpai service methods. A command’s number is its position plus one. A shorter catalogue would call the wrong method, and the robot would ignore the order without reporting anything. */
object LtpApi {
    /** Official name of the robot service interface. */
    const val TOKEN = "com.renhejia.robot.letianpaiservice.ILetianpaiService"
    /** Official name of the interface that receives speech events. */
    const val SPEECH_CALLBACK_TOKEN = "com.letianpai.robot.letianpaiservice.LtpSpeechCallback"

    /** Ordered list of every command; do not reorder it. */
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

    /** Returns the number to send for this command name. An unknown command raises an error. */
    fun code(name: String): Int {
        val index = methods.indexOf(name)
        if (index < 0) throw IllegalArgumentException(name)
        return index + 1
    }
}
