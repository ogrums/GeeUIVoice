/** Settings that can be changed in the menu (servers, faces, wake word, and so on). A saved value wins over the launch option. */
package com.geeui.voice

import android.content.Context
import android.content.Intent
import com.geeui.voiceemo.HostConfig

/** List of menu settings. A value already saved wins over the option passed at launch. */
object VoiceSettings {
    private const val FILE = "geeui_voice"
    private const val SCHEMA = "faces_schema"

    /** Anciens réglages d'adresses directes : encore lus pour compatibilité / retour arrière, jamais utilisés en appel direct. */
    val LEGACY_KEYS = listOf("lemonade", "phonon", "phonon_voice")

    val fields = listOf(
        "sidecar" to HostConfig.SIDECAR,
        "stt" to HostConfig.STT,
        "chat" to HostConfig.CHAT,
        "tts" to HostConfig.KOKORO,
        "cosy" to HostConfig.COSY,
        "listen_mode" to "auto",
        "wake_word" to "both",
        "listen_face" to "h0347",
        "backend_face" to "h0242",
        "think_face" to "",
        "idle_faces" to "off",
        "idle_face_interval" to "",
        "talk_face" to "speak",
        "idle_video" to "30",
        "dobby_gate" to "auto",
        "hermes" to "on",
        "hermes_token" to "",
        "face_backend" to "geeuiface",
        "shutter_fx" to "off",
        "face_recog" to "off",
        "face_threshold" to "",
        "follow_up_listen" to "8",
        "tts_stream" to "on",
        "robot_ws" to "off",
        "robot_ws_token" to "",
        "face_lipsync" to "off",
    )

    private val labels = mapOf(
        "sidecar" to "Sidecar (serveur unique : chat, STT, voix, Hermes)",
        "stt" to "STT (défaut côté sidecar)",
        "chat" to "Chat (défaut côté sidecar)",
        "tts" to "TTS (défaut côté sidecar)",
        "cosy" to "Modèle Cosy",
        "listen_mode" to "Écoute (auto, wake, continuous)",
        "wake_word" to "Mot de réveil (hirux, dobby, both)",
        "listen_face" to "Visage écoute (h0347)",
        "backend_face" to "Visage backend (h0242)",
        "think_face" to "Visage réflexion (vide = backend)",
        "idle_faces" to "Visages au repos (off, ou on = alternance)",
        "idle_face_interval" to "Intervalle repos en secondes (min. 60, défaut 90)",
        "talk_face" to "Visage pendant la parole (speak = bouche h0292, emotion)",
        "idle_video" to "Vidéo au repos (secondes entre deux lectures, défaut 30 ; loop, once)",
        "dobby_gate" to "Seuil Hey Dobby (auto, ou RMS fixe ex. 50)",
        "hermes" to "Hermes (on, off)",
        "hermes_token" to "Jeton Hermes (vide = aucun)",
        "face_backend" to "Visage (geeuiface = vidéos, ruxface = RuxFace vectoriel si installé)",
        "shutter_fx" to "Animation « photo prise » avec RuxFace (off, video = son de la vidéo, ia = son IA)",
        "face_recog" to "Reconnaissance des visages au réveil (off, on ; NPU, rien ne sort du robot)",
        "face_threshold" to "Seuil visage (vide = 0.40, entre 0.2 et 0.9)",
        "follow_up_listen" to "Écoute après chaque réponse, en secondes (défaut 8, 0 ou off = désactivé)",
        "tts_stream" to "Voix en flux PCM via sidecar (on = flux PCM avec repli MP3, off = MP3)",
        "robot_ws" to "Canal robot-ws avec le sidecar (on, off par défaut)",
        "robot_ws_token" to "Jeton robot-ws (vide = aucun)",
        "face_lipsync" to "Synchronisation des lèvres de RuxFace (on, off par défaut)",
    )

    private val extras = mapOf(
        "lemonade" to "host",
        "sidecar" to "sidecar",
        "stt" to "model",
        "chat" to "chat",
        "tts" to "tts",
        "cosy" to "cosy_model",
        "phonon" to "phonon",
        "phonon_voice" to "phonon_voice",
        "listen_mode" to "listen_mode",
        "wake_word" to "wake_word",
        "listen_face" to "listen_face",
        "backend_face" to "backend_face",
        "think_face" to "think_face",
        "idle_faces" to "idle_faces",
        "idle_face_interval" to "idle_face_interval",
        "talk_face" to "talk_face",
        "idle_video" to "idle_video",
        "dobby_gate" to "dobby_gate",
        "hermes" to "hermes",
        "hermes_token" to "hermes_token",
        "face_backend" to "face_backend",
        "shutter_fx" to "shutter_fx",
        "face_recog" to "face_recog",
        "face_threshold" to "face_threshold",
        "follow_up_listen" to "follow_up_listen",
        "tts_stream" to "tts_stream",
        "robot_ws" to "robot_ws",
        "robot_ws_token" to "robot_ws_token",
        "face_lipsync" to "face_lipsync",
    )

    /** Label shown in the menu for this setting. */
    fun label(key: String): String = labels.getValue(key)

    /** Name of the launch option that matches this setting. */
    fun extra(key: String): String = extras.getValue(key)

    /** Updates old settings once (old listen or wait faces). */
    internal fun migrate(prefs: android.content.SharedPreferences) {
        if (prefs.getInt(SCHEMA, 0) >= 2) return
        val edit = prefs.edit()
        if (prefs.getString("listen_face", null) == "h0180") edit.putString("listen_face", "h0347")
        if (prefs.getString("think_face", null) == "h0181") edit.remove("think_face")
        edit.putInt(SCHEMA, 2)
        edit.apply()
    }

    /** Saved with the menu or from a launch extra, so face recognition survives a restart. */
    private val FACE_KEYS = setOf("face_recog", "face_threshold")

    fun isOn(value: String): Boolean = value.trim().lowercase() in setOf("1", "true", "oui", "on")

    /**
     * face_recog and face_threshold for the service: a launch extra wins and is saved,
     * otherwise the saved value, otherwise off / default threshold.
     */
    fun face(context: Context, intent: Intent?): Pair<String, String> {
        val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        saveFaceExtras(prefs, intent)
        return (prefs.getString("face_recog", null)?.trim()?.takeIf { it.isNotEmpty() } ?: "off") to
            (prefs.getString("face_threshold", null)?.trim().orEmpty())
    }

    private fun saveFaceExtras(prefs: android.content.SharedPreferences, intent: Intent?) {
        if (intent == null) return
        val edit = prefs.edit()
        var changed = false
        for (key in FACE_KEYS) {
            val value = intent.getStringExtra(extra(key))?.trim() ?: continue
            if (key == "face_recog" && value.isEmpty()) continue
            if (prefs.getString(key, null) != value) {
                edit.putString(key, value)
                changed = true
            }
        }
        if (changed) edit.apply()
    }

    fun effective(context: Context, intent: Intent): Map<String, String> {
        val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        migrate(prefs)
        saveFaceExtras(prefs, intent)
        return fields.associate { (key, fallback) ->
            val saved = prefs.getString(key, null)?.trim()?.takeIf { it.isNotEmpty() }
            val fromIntent = intent.getStringExtra(extra(key))?.trim()?.takeIf { it.isNotEmpty() }
            // Face keys: an explicit launch extra wins and is saved (kept after a restart).
            val raw = if (key in FACE_KEYS && fromIntent != null) fromIntent else saved ?: fromIntent ?: fallback
            key to if (key == "lemonade" || key == "sidecar" || key == "phonon") raw.trimEnd('/') else raw
        }
    }

    /**
     * Lit les anciens réglages (lemonade, phonon, phonon_voice) sans les effacer ni les utiliser
     * pour des appels directs, afin de ne rien casser et de préserver un éventuel retour arrière.
     */
    fun readLegacy(context: Context, intent: Intent?): Map<String, String> {
        val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val out = mutableMapOf<String, String>()
        for (key in LEGACY_KEYS) {
            val saved = prefs.getString(key, null)?.trim()?.takeIf { it.isNotEmpty() }
            val fromIntent = intent?.getStringExtra(extra(key))?.trim()?.takeIf { it.isNotEmpty() }
            val value = saved ?: fromIntent
            if (!value.isNullOrEmpty()) out[key] = value.trimEnd('/')
        }
        return out
    }

    /** Saves all of the menu settings. */
    fun save(context: Context, values: Map<String, String>) {
        val edit = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
        for ((key, _) in fields) edit.putString(key, values[key]?.trim().orEmpty())
        edit.apply()
    }
}
