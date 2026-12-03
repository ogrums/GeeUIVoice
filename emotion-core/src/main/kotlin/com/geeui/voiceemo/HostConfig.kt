/** Adresses et noms des serveurs (voix, discussion, émotions) utilisés par le robot. */
package com.geeui.voiceemo

/** Réglages d'adresses et de modèles, avec les mêmes noms que le sidecar. Un champ vide signifie « prendre la valeur par défaut ». Sur Android on les passe en options au lancement, pas par variable d'environnement. */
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
    /** Vrai si une adresse de voix Cosy est renseignée (voix plus expressive). */
    val cosyEnabled: Boolean get() = cosyVoiceHost.isNotBlank()

    companion object {
        /** Adresse par défaut du sidecar (http://nimbus:13306). */
        const val SIDECAR = "http://nimbus:13306"
        /** Adresse par défaut du serveur Lemonade (voix et discussion). */
        const val LEMONADE = "http://nimbus:13305/api/v1"
        /** Nom par défaut de la voix Kokoro. */
        const val KOKORO = "kokoro-v1"
        /** Voix française par défaut (ff_siwis). */
        const val VOICE_FR = "ff_siwis"
        /** Voix anglaise par défaut (af_heart). */
        const val VOICE_EN = "af_heart"
        /** Modèle CosyVoice par défaut, pour une voix plus expressive. */
        const val COSY = "Fun-CosyVoice3-0.5B-2512"
        /** Modèle qui lit l'émotion dans la voix (emotion2vec). */
        const val AUDIO = "emotion2vec"
        /** Modèle de reconnaissance vocale par défaut (Whisper-Small). */
        const val STT = "Whisper-Small"
        /** Modèle de discussion par défaut. */
        const val CHAT = "gemma4e-flash-e2b-FLM"

        /** Prend la valeur fournie, ou le défaut si elle est vide. Enlève le slash final d'une adresse. */
        fun orDefault(raw: String?, fallback: String): String {
            val value = raw?.trim().orEmpty()
            return if (value.isEmpty()) fallback else value.trimEnd('/')
        }

        /** Construit les réglages à partir d'une liste de noms (sidecar, lemonade, kokoro, etc.). */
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
