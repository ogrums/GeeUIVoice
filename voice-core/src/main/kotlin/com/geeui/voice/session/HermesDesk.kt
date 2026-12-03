/** Confier une tâche à Hermes, lire un résultat, et suivre ce qui est en attente. */
package com.geeui.voice.session

import com.geeui.voice.engine.jsonUnquote
import java.text.Normalizer

/** Réponse HTTP du sidecar : le code (0 = pas de réponse) et le contenu. */
data class HermesHttp(val code: Int, val body: String?)

/** Compte des tâches Hermes (service allumé, résultats non lus, tâches en cours), pour le bandeau et la lumière. */
data class HermesState(val enabled: Boolean, val unread: Int, val running: Int)

/** Passe par le sidecar pour confier une tâche à Hermes, lire un résultat, ou donner l'état. Le robot répond tout de suite, sans appeler le modèle de discussion. */
class HermesDesk(
    private val get: (path: String) -> HermesHttp,
    private val post: (path: String, json: String) -> HermesHttp,
) {
    /** Si la phrase concerne Hermes, renvoie le texte à dire. Sinon, renvoie rien pour laisser le tour normal se dérouler. */
    fun handle(text: String): String? {
        if (!mayConcern(text)) return null
        val intent = post("/hermes/intent", "{\"text\":${quote(text)}}")
        if (intent.code !in 200..299 || intent.body == null) return null
        return when (field(intent.body, "intent")) {
            "create" -> create(field(intent.body, "prompt"))
            "read" -> read(explicit = mentionsHermes(text))
            "status" -> status()
            else -> null
        }
    }

    /** Crée une tâche Hermes à partir de la demande de l'utilisateur, et prépare la phrase de confirmation. */
    private fun create(prompt: String?): String {
        if (prompt.isNullOrBlank()) return ASK_WHAT
        val answer = post("/hermes/tasks", "{\"prompt\":${quote(prompt)}}")
        return when {
            answer.code in 200..299 -> CREATED
            answer.code == 503 -> DISABLED
            else -> UNREACHABLE
        }
    }

    /** Lit un résultat en attente. Une simple « lis le résultat » ne parle que s'il y a vraiment quelque chose à dire. */
    private fun read(explicit: Boolean): String? {
        if (!explicit) {
            val state = state() ?: return null
            if (!state.enabled || state.unread == 0) return null
        }
        val answer = post("/hermes/tasks/latest/speak", "{}")
        return when {
            answer.code in 200..299 -> field(answer.body ?: "", "text")?.takeIf { it.isNotBlank() } ?: EMPTY
            answer.code == 404 -> NO_TASK
            answer.code == 503 -> DISABLED
            else -> UNREACHABLE
        }
    }

    /** Prépare une courte phrase sur le nombre de résultats et de tâches en cours. */
    private fun status(): String {
        val state = state() ?: return UNREACHABLE
        if (!state.enabled) return DISABLED
        return statusLine(state)
    }

    /** Demande l'état au sidecar, ou rien s'il ne répond pas. */
    fun state(): HermesState? {
        val answer = get("/hermes/tasks")
        if (answer.code == 503) return HermesState(false, 0, 0)
        if (answer.code !in 200..299 || answer.body == null) return null
        return HermesState(true, number(answer.body, "unread"), number(answer.body, "running"))
    }

    companion object {
        const val ASK_WHAT = "Que veux-tu confier à Hermes ? Dis par exemple : confie à Hermes de compter les fichiers du dossier demo."
        const val CREATED = "D'accord, je confie ça à Hermes. Je m'allume quand c'est prêt."
        const val DISABLED = "Hermes n'est pas branché sur mon serveur."
        const val UNREACHABLE = "Je n'arrive pas à joindre Hermes pour l'instant."
        const val NO_TASK = "Hermes n'a encore aucune tâche à me rendre."
        const val EMPTY = "Hermes a terminé, mais sans rien répondre."

        /** Met l'état en une courte phrase lisible (pour l'écran ou le journal). */
        fun statusLine(state: HermesState): String = when {
            state.unread > 0 && state.running > 0 ->
                "Hermes a ${plural(state.unread, "résultat")} prêt et ${plural(state.running, "tâche")} en cours."
            state.unread > 0 -> "Hermes a ${plural(state.unread, "résultat")} prêt. Dis : lis le résultat."
            state.running > 0 -> "Hermes travaille encore sur ${plural(state.running, "tâche")}."
            else -> "Hermes n'a rien en cours."
        }

        /** Accorde un mot au pluriel selon le nombre. */
        private fun plural(n: Int, word: String): String =
            (if (n == 1) (if (word == "tâche") "une" else "un") else n.toString()) + " " + word + if (n > 1) "s" else ""

        private val HERMES = Regex("\\b(hermes|hermesse|erm[e]s|air ?mess)\\b")
        private val RESULT = Regex("\\bresultats?\\b")

        /** Normalise le texte (minuscules, accents) pour y chercher des mots. */
        fun fold(text: String): String =
            Normalizer.normalize(text, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
                .lowercase().replace('’', '\'')

        /** Vrai si la phrase cite Hermes. */
        fun mentionsHermes(text: String): Boolean = HERMES.containsMatchIn(fold(text))

        /** Filtre local rapide : seules ces phrases sont envoyées au sidecar. */
        fun mayConcern(text: String): Boolean {
            val t = fold(text)
            return HERMES.containsMatchIn(t) || (RESULT.containsMatchIn(t) && t.length <= 40)
        }

        /** Met un texte entre guillemets pour l'envoyer en JSON. */
        fun quote(s: String): String = buildString {
            append('"')
            for (c in s) when (c) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (c < ' ') append(String.format("\\u%04x", c.code)) else append(c)
            }
            append('"')
        }

        /** Lit un champ texte dans une réponse simple du sidecar. */
        fun field(raw: String, key: String): String? {
            val marker = "\"$key\""
            var at = raw.indexOf(marker)
            if (at < 0) return null
            at = raw.indexOf(':', at + marker.length)
            if (at < 0) return null
            val rest = raw.substring(at + 1).trimStart()
            return if (rest.startsWith("\"")) jsonUnquote(rest) else null
        }

        /** Lit un nombre dans une réponse simple du sidecar. */
        fun number(raw: String, key: String): Int =
            Regex("\"$key\"\\s*:\\s*(\\d+)").find(raw)?.groupValues?.get(1)?.toIntOrNull() ?: 0
    }
}
