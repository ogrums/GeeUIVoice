/** Runs a recognized command: walk, change the volume, take a photo, and so on. */
package com.geeui.voice.skill

import com.geeui.voice.bus.RobotBus

/** Carries out a command that is already recognized. If it is not a known command, the text is left to the chat. “Avancer” uses the step validated on the robot; “reculer” is still a neighbour in the catalogue, not confirmed on this device. */
class SkillRouter(
    private val bus: RobotBus,
    private val charging: () -> Boolean = { false },
) {
    /** Runs the command. While charging, the robot refuses to walk and says so. Returns true if the command was handled, false otherwise. */
    fun handle(hit: SkillHit): Boolean {
        when (hit.id) {
            "actin" -> {
                if (charging()) {
                    bus.speakText("Je charge, je ne peux pas marcher.")
                    return true
                }
                val number = hit.slots["number"]?.toIntOrNull() ?: return false
                val step = hit.slots["step"]?.toIntOrNull() ?: 3
                val speed = hit.slots["speed"]?.toIntOrNull() ?: 2
                bus.controlMotion(number, step, speed)
            }
            "volumeUp" -> bus.speechCmd("DUI.MediaController.SetVolume", "+")
            "volumeDown" -> bus.speechCmd("DUI.MediaController.SetVolume", "-")
            "volumemax" -> bus.speechCmd("DUI.MediaController.SetVolume", "100")
            "volumemix" -> bus.speechCmd("DUI.MediaController.SetVolume", "0")
            "volumeadjust" -> {
                val value = hit.slots["value"] ?: return false
                bus.speechCmd("DUI.MediaController.SetVolume", value)
            }
            "takePhoto" -> bus.speechCmd("rhj.controller.takephoto", "1")
            "goHome" -> bus.speechCmd("rhj.controller.openApp", "自动回充")
            "reboot" -> bus.speechCmd("DUI.System.Reboot", "1")
            "shutdown" -> bus.speechCmd("DUI.System.Shutdown", "1")
            "face" -> {
                val id = hit.slots["id"] ?: return false
                bus.showFace(id)
            }
            "open" -> {
                val pkg = hit.slots["package"] ?: return false
                bus.speechCmd("rhj.controller.openApp", pkg)
            }
            else -> return false
        }
        return true
    }
}
