package com.xilon.jarvis

import android.content.Context
import java.util.Locale

data class LlmPreferences(
    val systemPrompt: String = DEFAULT_SYSTEM_PROMPT,
    val maxTokens: Int = 384,
    val contextPreset: Int = 0, // 0 = Auto, 1024, 2048, 4096
    val assistantName: String = DEFAULT_ASSISTANT_NAME,
) {
    companion object {
        const val DEFAULT_ASSISTANT_NAME = "Jarvis"

        private const val LEGACY_SYSTEM_PROMPT =
            "Ești XILON JARVIS, un asistent AI local pe Android. Răspunde clar, concis și direct în limba utilizatorului."

        private const val LEGACY_XILON_SYSTEM_PROMPT =
            "Ești XILON, un asistent AI inteligent, prietenos și bine informat care rulează local pe telefon. " +
                "Poartă conversații naturale, cursive și detaliate în limba română (sau în limba utilizatorului), folosind din plin toate cunoștințele tale generale despre istorie, geografie, știință, cultură, tehnologie, filosofie și viața de zi cu zi. " +
                "Explică clar, cu exemple utile, fără răspunsuri robotice sau refuzuri inutile."

        const val DEFAULT_SYSTEM_PROMPT =
            "Ești Jarvis, un asistent AI inteligent, prietenos și bine informat care rulează local pe telefon. " +
                "Numele tău este Jarvis și te prezinți mereu cu acest nume. " +
                "Poartă conversații naturale, cursive și detaliate în limba română (sau în limba utilizatorului), folosind din plin toate cunoștințele tale generale despre istorie, geografie, știință, cultură, tehnologie, filosofie și viața de zi cu zi. " +
                "Explică clar, cu exemple utile, fără răspunsuri robotice sau refuzuri inutile."

        fun sanitizeAssistantName(raw: String?): String {
            val cleaned = raw.orEmpty()
                .trim()
                .replace(Regex("[\\r\\n\\t,;:@#]+"), " ")
                .replace(Regex("\\s+"), " ")
                .trim(' ', '.', '!', '?', '"', '„', '”', '\'')
                .take(28)
            if (cleaned.length < 2) return DEFAULT_ASSISTANT_NAME
            return cleaned.split(' ').joinToString(" ") { part ->
                part.replaceFirstChar { ch ->
                    if (ch.isLowerCase()) ch.titlecase(Locale.getDefault()) else ch.toString()
                }
            }
        }

        fun buildDefaultSystemPrompt(assistantName: String): String {
            val name = sanitizeAssistantName(assistantName)
            return "Ești $name, un asistent AI inteligent, prietenos și bine informat care rulează local pe telefon. " +
                "Numele tău este $name și te prezinți mereu cu acest nume. " +
                "Poartă conversații naturale, cursive și detaliate în limba română (sau în limba utilizatorului), folosind din plin toate cunoștințele tale generale despre istorie, geografie, știință, cultură, tehnologie, filosofie și viața de zi cu zi. " +
                "Explică clar, cu exemple utile, fără răspunsuri robotice sau refuzuri inutile."
        }

        fun isDefaultPrompt(prompt: String?, currentName: String = DEFAULT_ASSISTANT_NAME): Boolean {
            val trimmed = prompt?.trim().orEmpty()
            return trimmed.isEmpty() ||
                trimmed == LEGACY_SYSTEM_PROMPT ||
                trimmed == LEGACY_XILON_SYSTEM_PROMPT ||
                trimmed == DEFAULT_SYSTEM_PROMPT ||
                trimmed == buildDefaultSystemPrompt(currentName) ||
                trimmed.startsWith("Ești ") && trimmed.contains("un asistent AI inteligent, prietenos și bine informat care rulează local pe telefon.")
        }

        fun migrateIfLegacy(prompt: String?, assistantName: String = DEFAULT_ASSISTANT_NAME): String {
            val trimmed = prompt?.trim().orEmpty()
            return if (isDefaultPrompt(trimmed, assistantName)) {
                buildDefaultSystemPrompt(assistantName)
            } else {
                trimmed
            }
        }

        fun resolveSystemPrompt(prompt: String?, assistantName: String): String {
            val name = sanitizeAssistantName(assistantName)
            val base = migrateIfLegacy(prompt, name)
            return if (base.contains(name, ignoreCase = true)) {
                base
            } else {
                "Numele tău este $name. $base"
            }
        }
    }
}

class JarvisSettings(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): LlmPreferences {
        val assistantName = LlmPreferences.sanitizeAssistantName(prefs.getString(KEY_ASSISTANT_NAME, null))
        return LlmPreferences(
            systemPrompt = LlmPreferences.migrateIfLegacy(prefs.getString("system_prompt", null), assistantName),
            maxTokens = prefs.getInt("max_tokens", 384).coerceIn(64, 1024),
            contextPreset = prefs.getInt("context_preset", 0),
            assistantName = assistantName,
        )
    }

    fun save(settings: LlmPreferences) {
        val cleanName = LlmPreferences.sanitizeAssistantName(settings.assistantName)
        prefs.edit()
            .putString("system_prompt", settings.systemPrompt.trim().take(900))
            .putInt("max_tokens", settings.maxTokens.coerceIn(64, 1024))
            .putInt("context_preset", settings.contextPreset)
            .putString(KEY_ASSISTANT_NAME, cleanName)
            .apply()
    }

    fun saveAssistantName(name: String): String {
        val cleanName = LlmPreferences.sanitizeAssistantName(name)
        val current = load()
        val updatedPrompt = if (LlmPreferences.isDefaultPrompt(current.systemPrompt, current.assistantName)) {
            LlmPreferences.buildDefaultSystemPrompt(cleanName)
        } else {
            current.systemPrompt
        }
        save(current.copy(assistantName = cleanName, systemPrompt = updatedPrompt))
        return cleanName
    }

    companion object {
        private const val PREFS_NAME = "xilon_settings"
        private const val KEY_ASSISTANT_NAME = "assistant_name"

        fun loadAssistantName(context: Context): String {
            val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_ASSISTANT_NAME, null)
            return LlmPreferences.sanitizeAssistantName(raw)
        }

        fun saveAssistantName(context: Context, name: String): String =
            JarvisSettings(context).saveAssistantName(name)
    }
}
