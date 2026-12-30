package com.xilon.jarvis

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

data class VoiceMacro(
    val id: String = UUID.randomUUID().toString().take(8),
    val triggerPhrase: String,
    val steps: List<String>,
)

/**
 * 100% Local Custom Voice Macro Engine ("Când spun X, fă A + B + C").
 */
class VoiceMacroStore(context: Context) {
    private val prefs = context.getSharedPreferences("jarvis_voice_macros", Context.MODE_PRIVATE)

    init {
        if (!prefs.contains(KEY_SEEDED)) {
            val defaults = listOf(
                VoiceMacro(
                    id = "preset_leave",
                    triggerPhrase = "plec de acasă",
                    steps = listOf("activează modul șofat", "pune muzică pe Spotify", "volum 70"),
                ),
                VoiceMacro(
                    id = "preset_home",
                    triggerPhrase = "am ajuns acasă",
                    steps = listOf("oprește modul șofat", "mod sunet", "citește mesajele"),
                ),
            )
            saveAll(defaults)
            prefs.edit().putBoolean(KEY_SEEDED, true).apply()
        }
    }

    fun all(): List<VoiceMacro> {
        val raw = prefs.getString(KEY_MACROS, "[]") ?: "[]"
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val stepsArr = obj.optJSONArray("steps") ?: JSONArray()
                    val steps = buildList {
                        for (j in 0 until stepsArr.length()) {
                            val s = stepsArr.optString(j).trim()
                            if (s.isNotEmpty()) add(s)
                        }
                    }
                    val trigger = obj.optString("trigger").trim()
                    if (trigger.isNotEmpty() && steps.isNotEmpty()) {
                        add(
                            VoiceMacro(
                                id = obj.optString("id").ifBlank { UUID.randomUUID().toString().take(8) },
                                triggerPhrase = trigger,
                                steps = steps,
                            )
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    fun upsert(triggerPhrase: String, steps: List<String>): VoiceMacro {
        val cleanTrigger = triggerPhrase.trim().trim('"', '„', '”', '«', '»', '.', ',', ' ')
        val cleanSteps = steps.map { it.trim() }.filter { it.isNotEmpty() }
        require(cleanTrigger.isNotEmpty()) { "Fraza de activare lipsește." }
        require(cleanSteps.isNotEmpty()) { "Specifică cel puțin o acțiune pentru macro." }

        val normTarget = LocalSovereignBrain.normalizeDiacritics(cleanTrigger.lowercase(Locale.ROOT))
        val existing = all().filterNot {
            LocalSovereignBrain.normalizeDiacritics(it.triggerPhrase.lowercase(Locale.ROOT)) == normTarget
        }
        val created = VoiceMacro(triggerPhrase = cleanTrigger, steps = cleanSteps)
        saveAll(existing + created)
        return created
    }

    fun deleteById(id: String): Boolean {
        val current = all()
        val next = current.filterNot { it.id == id }
        if (next.size == current.size) return false
        saveAll(next)
        return true
    }

    fun deleteByTrigger(query: String): Boolean {
        val normQ = LocalSovereignBrain.normalizeDiacritics(query.trim().lowercase(Locale.ROOT))
        val current = all()
        val next = current.filterNot {
            val nt = LocalSovereignBrain.normalizeDiacritics(it.triggerPhrase.lowercase(Locale.ROOT))
            nt == normQ || nt.contains(normQ)
        }
        if (next.size == current.size) return false
        saveAll(next)
        return true
    }

    fun findMatch(spokenInput: String): VoiceMacro? {
        val normInput = LocalSovereignBrain.normalizeDiacritics(spokenInput.trim().lowercase(Locale.ROOT))
            .replace(Regex("^(?:hey\\s+|hei\\s+)?(?:jarvis|xilon)[,\\s]+"), "")
            .trim('.', '!', '?', ' ')
        if (normInput.isEmpty()) return null
        return all().firstOrNull { macro ->
            val nt = LocalSovereignBrain.normalizeDiacritics(macro.triggerPhrase.lowercase(Locale.ROOT)).trim()
            normInput == nt || normInput == "ruleaza $nt" || normInput == "executa $nt"
        }
    }

    private fun saveAll(macros: List<VoiceMacro>) {
        val arr = JSONArray()
        macros.forEach { m ->
            val stepsArr = JSONArray()
            m.steps.forEach { stepsArr.put(it) }
            arr.put(
                JSONObject()
                    .put("id", m.id)
                    .put("trigger", m.triggerPhrase)
                    .put("steps", stepsArr)
            )
        }
        prefs.edit().putString(KEY_MACROS, arr.toString()).apply()
    }

    companion object {
        private const val KEY_MACROS = "macros_json"
        private const val KEY_SEEDED = "seeded_v1"
    }
}
