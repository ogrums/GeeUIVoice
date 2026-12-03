/** Exécute une commande reconnue : marcher, changer le volume, prendre une photo, etc. */
package com.geeui.voice.skill

import com.geeui.voice.bus.RobotBus

/** Met en œuvre une commande déjà reconnue. Si ce n'est pas une commande connue, le texte est laissé à la discussion. « Avancer » utilise le pas validé sur le robot ; « reculer » reste un voisin du catalogue, non confirmé sur cet appareil. */
class SkillRouter(
    private val bus: RobotBus,
    private val charging: () -> Boolean = { false },
) {
    /** Exécute la commande. En charge, le robot refuse de marcher et le dit. Renvoie vrai si la commande a été traitée, faux sinon. */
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
