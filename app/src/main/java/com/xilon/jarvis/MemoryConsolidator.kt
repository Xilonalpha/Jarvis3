package com.xilon.jarvis

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ConsolidationReport(
    val extractedFacts: Int,
    val prunedConversations: Int,
    val reindexedChunks: Int,
    val usedLlm: Boolean,
    val summary: String,
    val timestampMs: Long,
)

/**
 * Offline Episodic Memory & "Sleep Consolidation" engine.
 *
 * Distills recent raw conversations & notes into durable personal profile facts (preferences,
 * people, recurring goals, key details), stores them into [LocalMemory] + [LocalVectorStore]
 * under `profile`, and prunes old raw conversation fragments (>14 days) to keep the SQLite
 * vector database compact, fast, and clean.
 *
 * Runs manually on demand ("Consolidează Memoria Acum") or automatically in the background
 * when the phone is charging and >= 24 hours have passed since the last consolidation.
 */
object MemoryConsolidator {
    private const val PREFS_NAME = "jarvis_memory_consolidation"
    private const val KEY_LAST_RUN_MS = "last_run_ms"
    private const val KEY_LAST_SUMMARY = "last_summary"
    private const val AUTO_INTERVAL_MS = 24L * 60L * 60L * 1000L
    private const val PRUNE_CONVERSATION_AGE_MS = 14L * 24L * 60L * 60L * 1000L

    fun lastSummary(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val ts = prefs.getLong(KEY_LAST_RUN_MS, 0L)
        val summary = prefs.getString(KEY_LAST_SUMMARY, null).orEmpty()
        if (ts <= 0L || summary.isBlank()) {
            return "Încă neconsolidat — pornește automat la încărcare sau 1-tap manual."
        }
        val fmt = SimpleDateFormat("dd MMM HH:mm", Locale("ro", "RO")).format(Date(ts))
        return "$fmt • $summary"
    }

    fun shouldAutoConsolidateOnCharge(context: Context, isCharging: Boolean): Boolean {
        if (!isCharging) return false
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val last = prefs.getLong(KEY_LAST_RUN_MS, 0L)
        return System.currentTimeMillis() - last >= AUTO_INTERVAL_MS
    }

    /**
     * Executes full offline memory consolidation:
     * 1. Reads recent `conversation` & `note` documents from [vectorStore].
     * 2. Extracts durable user profile facts (via loaded GGUF LLM if available + fast deterministic Romanian/English rules).
     * 3. Upserts extracted facts into [LocalMemory] & [LocalVectorStore] (`category = profile`).
     * 4. Prunes stale raw `conv:` entries older than 14 days.
     * 5. Optionally re-indexes chunks whose vector dimensions don't match the active embedder.
     */
    fun consolidateNow(
        context: Context,
        vectorStore: LocalVectorStore,
        nativeModel: NativeModel?,
        modelLoaded: Boolean,
        reindexMismatched: Boolean = true,
    ): ConsolidationReport {
        val recentConvs = vectorStore.recentConversationSnippets(limit = 18)
        val extracted = LinkedHashMap<String, String>()
        var usedLlm = false

        // 1. Fast deterministic Romanian & English personal fact extraction (always runs, 0 ms latency)
        for (snippet in recentConvs) {
            extractDeterministicFacts(snippet).forEach { (k, v) ->
                extracted[k] = v
            }
        }

        // 2. If a local GGUF model is loaded and we have enough conversation material, distill semantic profile facts
        if (modelLoaded && nativeModel != null && recentConvs.size >= 2) {
            val corpus = recentConvs.take(10).joinToString("\n") { "- ${it.take(260)}" }
            val systemMsg = "Ești motorul de consolidare a memoriei XILON. Extrage DOAR fapte personale durabile (preferințe, nume, profesie, proiecte, rutine, adrese/coduri menționate) din istoricul de mai jos. " +
                "Răspunde strict cu linii de forma: CHEIE: VALOARE (maxim 5 linii, scurte, în română). Dacă nu există fapte noi, scrie NICIUNUL."
            val userPrompt = "Istoric recent:\n$corpus"

            val llmRaw = runCatching {
                nativeModel.generate(
                    prompt = userPrompt,
                    threads = 4,
                    context = 1536,
                    maxTokens = 140,
                    history = listOf("system" to systemMsg),
                    batchThreads = 6,
                    greedy = true,
                    priority = InferencePriority.BACKGROUND,
                )
            }.getOrNull().orEmpty()
            if (llmRaw.isNotBlank() && !llmRaw.contains("NICIUNUL", ignoreCase = true)) {
                usedLlm = true
                parseKeyValueLines(llmRaw).forEach { (k, v) ->
                    extracted.putIfAbsent(k, v)
                }
            }
        }

        // 3. Persist distilled profile facts into LocalMemory + VectorStore (`profile` category)
        val localMemory = LocalMemory(context)
        var savedCount = 0
        extracted.forEach { (key, value) ->
            val cleanKey = key.trim().take(48)
            val cleanVal = value.trim().take(240)
            if (cleanKey.length >= 2 && cleanVal.length >= 2) {
                localMemory.remember(cleanKey, cleanVal)
                vectorStore.upsertDocument(
                    docId = "profile:${LocalVectorEngine.normalize(cleanKey).replace(Regex("[^a-z0-9]+"), "_")}",
                    title = "Profil: $cleanKey",
                    category = LocalVectorStore.CATEGORY_PROFILE,
                    text = "$cleanKey: $cleanVal",
                )
                savedCount++
            }
        }

        // 4. Prune old raw conversation fragments (>14 days) so vector search stays razor-sharp
        val pruned = vectorStore.pruneOldConversations(PRUNE_CONVERSATION_AGE_MS)

        // 5. Re-index mismatched vector dimensions (e.g. upgrading 256D -> 384D ONNX Neural)
        val reindexed = if (reindexMismatched) vectorStore.reindexMismatchedChunks() else 0

        val now = System.currentTimeMillis()
        val summary = buildString {
            append("$savedCount fapte profil")
            if (pruned > 0) append(", $pruned fragmente vechi curățate")
            if (reindexed > 0) append(", $reindexed vectori re-indexați")
            if (usedLlm) append(" (GGUF)")
        }

        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_LAST_RUN_MS, now)
            .putString(KEY_LAST_SUMMARY, summary)
            .apply()

        return ConsolidationReport(
            extractedFacts = savedCount,
            prunedConversations = pruned,
            reindexedChunks = reindexed,
            usedLlm = usedLlm,
            summary = summary,
            timestampMs = now,
        )
    }

    private fun extractDeterministicFacts(text: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val userPart = text.substringBefore("\nXILON:").substringAfter("Utilizator:", text).trim()
        if (userPart.length < 6) return out

        val patterns = listOf(
            "nume_utilizator" to Regex("(?:mă cheamă|ma cheama|numele meu e(?:ste)?|my name is)\\s+([\\p{L}][\\p{L}\\s'-]{1,36})", RegexOption.IGNORE_CASE),
            "preferinta" to Regex("(?:îmi place|imi place|prefer|ador|i like|i prefer)\\s+([^.!?\n]{3,90})", RegexOption.IGNORE_CASE),
            "proiect_activ" to Regex("(?:lucrez la|proiectul meu e(?:ste)?|dezvolt)\\s+([^.!?\n]{3,90})", RegexOption.IGNORE_CASE),
            "oras_locatie" to Regex("(?:locuiesc în|locuiesc in|stau în|stau in|sunt din)\\s+([\\p{L}][\\p{L}\\s-]{2,40})", RegexOption.IGNORE_CASE),
            "profesie" to Regex("(?:lucrez ca|sunt de profesie|meseria mea e(?:ste)?)\\s+([^.!?\n]{3,60})", RegexOption.IGNORE_CASE),
            "program_trezire" to Regex("(?:mă trezesc la|ma trezesc la|alarma de obicei la)\\s+([^.!?\n]{2,40})", RegexOption.IGNORE_CASE),
        )

        for ((key, regex) in patterns) {
            val match = regex.find(userPart) ?: continue
            val value = match.groupValues.getOrNull(1)?.trim()?.trimEnd('.', ',', ';', '!', '?').orEmpty()
            if (value.length >= 2) {
                out[key] = value
            }
        }
        return out
    }

    private fun parseKeyValueLines(raw: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        raw.lines().take(8).forEach { line ->
            val cleaned = line.trim().removePrefix("-").removePrefix("*").removePrefix("•").trim()
            val idx = cleaned.indexOf(':')
            if (idx in 2..42) {
                val k = cleaned.substring(0, idx).trim().lowercase(Locale.ROOT)
                val v = cleaned.substring(idx + 1).trim()
                if (k.isNotBlank() && v.length >= 2 && !v.equals("niciunul", ignoreCase = true)) {
                    out[k] = v
                }
            }
        }
        return out
    }
}
