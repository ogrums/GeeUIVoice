/** Addresses and names of the servers (voice, chat, emotions) the robot uses. */
package com.geeui.voiceemo

/** Address and model settings, using the same names as the sidecar. An empty field means “use the default”. On Android they are passed as launch options, not environment variables. */
data class HostConfig(
    val sidecar: String,
    val lemonadeHost: String,
    val kokoroModel: String,
    val kokoroVoiceFr: String,
    val kokoroVoiceEn: String,
    val cosyVoiceHost: String,
    val cosyVoiceModel: String,
    val audioModel: String,
    val chatModel: String,
) {
    /** True if a Cosy voice address is set (a more expressive voice). */
    val cosyEnabled: Boolean get() = cosyVoiceHost.isNotBlank()

    companion object {
        /** Default sidecar address (http://nimbus:13306). */
        const val SIDECAR = "http://nimbus:13306"
        /** Default Lemonade server address (voice and chat). */
        const val LEMONADE = "http://nimbus:13305/api/v1"
        /** Default Kokoro voice name. */
        const val KOKORO = "kokoro-v1"
        /** Default French voice (ff_siwis). */
        const val VOICE_FR = "ff_siwis"
        /** Default English voice (af_heart). */
        const val VOICE_EN = "af_heart"
        /** Default CosyVoice model, for a more expressive voice. */
        const val COSY = "Fun-CosyVoice3-0.5B-2512"
        /** Model that reads emotion in the voice (emotion2vec). */
        const val AUDIO = "emotion2vec"
        /** Default speech-to-text model (Whisper-Small). */
        const val STT = "Whisper-Small"
        /** Default chat model. */
        const val CHAT = "gemma4e-flash-e2b-FLM"

        /** Uses the given value, or the default if it is empty. Strips a trailing slash from an address. */
        fun orDefault(raw: String?, fallback: String): String {
            val value = raw?.trim().orEmpty()
            return if (value.isEmpty()) fallback else value.trimEnd('/')
        }

        /** Builds the settings from a list of names (sidecar, lemonade, kokoro, and so on). */
        fun from(values: Map<String, String?>): HostConfig = HostConfig(
            sidecar = orDefault(values["sidecar"], SIDECAR),
            lemonadeHost = orDefault(values["lemonade"], LEMONADE),
            kokoroModel = orDefault(values["kokoro"], KOKORO),
            kokoroVoiceFr = orDefault(values["voice_fr"], VOICE_FR),
            kokoroVoiceEn = orDefault(values["voice_en"], VOICE_EN),
            cosyVoiceHost = values["cosyvoice"]?.trim()?.trimEnd('/').orEmpty(),
            cosyVoiceModel = orDefault(values["cosy_model"], COSY),
            audioModel = orDefault(values["audio_model"], AUDIO),
            chatModel = orDefault(values["chat_model"], CHAT),
        )
    }
}
