/** Normalisation de l'adresse unique du sidecar et lecture de GET /health (disponibilité CosyVoice). */
package com.geeui.voice.engine

import com.geeui.voiceemo.HostConfig

/** État renvoyé par GET /health du sidecar. */
data class SidecarHealth(
    val ok: Boolean,
    val cosyVoiceEnabled: Boolean,
)

/** Utilitaires autour de l'adresse unique du sidecar (par défaut http://nimbus:13306). */
object SidecarEndpoint {
    private val COSY_ENABLED_RE = Regex(""""cosyvoice_enabled"\s*:\s*(true|false)""", RegexOption.IGNORE_CASE)

    /** Base du sidecar sans slash final ni suffixe /v1 ou /api/v1. */
    fun baseUrl(raw: String?): String {
        var url = HostConfig.orDefault(raw, HostConfig.SIDECAR)
        url = when {
            url.endsWith("/api/v1", ignoreCase = true) -> url.dropLast("/api/v1".length)
            url.endsWith("/v1", ignoreCase = true) -> url.dropLast("/v1".length)
            else -> url
        }
        val clean = url.trimEnd('/')
        return clean.ifEmpty { HostConfig.SIDECAR }
    }

    /** Base OpenAI du sidecar : <sidecar>/v1 (chat, modèles, STT, TTS). */
    fun v1(raw: String?): String = baseUrl(raw) + "/v1"

    /**
     * Interprète la réponse de GET /health.
     * Un sidecar sain sans champ cosyvoice_enabled=true n'active PAS CosyVoice,
     * afin d'éviter qu'une phrase non neutre ne contourne le flux PCM quand CosyVoice est coupé.
     */
    fun parseHealth(code: Int, body: String?): SidecarHealth {
        if (code !in 200..299) return SidecarHealth(ok = false, cosyVoiceEnabled = false)
        val match = body?.let { COSY_ENABLED_RE.find(it) }
        val cosy = match?.groupValues?.getOrNull(1)?.equals("true", ignoreCase = true) == true
        return SidecarHealth(ok = true, cosyVoiceEnabled = cosy)
    }
}
