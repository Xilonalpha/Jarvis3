package com.xilon.jarvis

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Calendar
import java.util.Locale

/**
 * Ported & adapted from `vendor/open-jarvis` (`graphify/AnalysisEngine.kt` + nodes).
 * 100% local behavioral pattern analyzer: detects repeated 3-step command chains, builds
 * time-of-day/day-of-week correlation bitmasks, applies 7-day confidence decay, and extracts
 * frequent contacts with Levenshtein fuzzy merging — zero cloud, zero Room/KSP bloat.
 */
data class HabitPattern(
    val hash: String,
    val sequence: String,
    val occurrences: Int,
    val confidence: Float,
    val lastSeenMs: Long,
    val timeOfDayMask: Int,
    val dayOfWeekMask: Int,
)

data class FrequentContact(
    val name: String,
    val method: String,
    val count: Int,
    val lastContactedMs: Long,
)

data class GraphifySnapshot(
    val patterns: List<HabitPattern> = emptyList(),
    val contacts: List<FrequentContact> = emptyList(),
    val nextPrediction: String? = null,
)

class GraphifyAnalyzer(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("jarvis_graphify", Context.MODE_PRIVATE)
    private val recentCommands = ArrayList<Pair<String, Long>>()

    init {
        loadRecentCommands()
    }

    fun observeCommand(command: String, nowMs: Long = System.currentTimeMillis()) {
        val clean = command.trim()
        if (clean.length < 2) return
        synchronized(this) {
            recentCommands.add(clean to nowMs)
            while (recentCommands.size > 40) recentCommands.removeAt(0)
            persistRecentCommands()
            extractContactFrom(clean, nowMs)
            if (recentCommands.size >= 3) {
                detectTripletPatterns(nowMs)
            }
        }
    }

    fun decayStalePatterns(nowMs: Long = System.currentTimeMillis()) {
        synchronized(this) {
            val previousDecay = prefs.getLong("last_decay_ms", nowMs)
            if (!prefs.contains("last_decay_ms")) {
                prefs.edit().putLong("last_decay_ms", nowMs).apply()
                return
            }
            if (nowMs <= previousDecay || nowMs - previousDecay < 24 * 60 * 60 * 1000L) return
            val updated = loadPatterns().map { p ->
                val from = maxOf(previousDecay, p.lastSeenMs + SEVEN_DAYS_MS)
                val elapsed = (nowMs - from).coerceAtLeast(0L)
                val factor = Math.pow(0.8, elapsed.toDouble() / SEVEN_DAYS_MS.toDouble()).toFloat()
                p.copy(confidence = (p.confidence * factor).coerceIn(0.1f, 1f))
            }
            prefs.edit().putLong("last_decay_ms", nowMs).apply()
            savePatterns(updated)
        }
    }

    fun snapshot(nowMs: Long = System.currentTimeMillis()): GraphifySnapshot = synchronized(this) {
        val patterns = loadPatterns().sortedByDescending { it.confidence }
        val contacts = loadContacts().sortedByDescending { it.count }
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        val hourBit = 1 shl cal.get(Calendar.HOUR_OF_DAY)
        val bestForNow = patterns.firstOrNull { (it.timeOfDayMask and hourBit) != 0 && it.confidence >= 0.45f }
            ?: patterns.firstOrNull { it.confidence >= 0.55f }
        val prediction = bestForNow?.let { "Tipar sugerat acum: ${it.sequence} (scor euristic ${(it.confidence * 100).toInt()}/100)" }
        GraphifySnapshot(
            patterns = patterns.take(8),
            contacts = contacts.take(8),
            nextPrediction = prediction,
        )
    }

    fun formatSpokenReport(): String {
        val snap = snapshot()
        if (snap.patterns.isEmpty() && snap.contacts.isEmpty()) {
            return "Graphify încă învață obiceiurile tale locale. Execută câteva secvențe de comenzi și voi detecta tiparele automat."
        }
        return buildString {
            append("Analiză Graphify 100% locală: ")
            if (snap.patterns.isNotEmpty()) {
                append("${snap.patterns.size} tipare detectate. Cel mai frecvent: ${snap.patterns.first().sequence}. ")
            }
            if (snap.contacts.isNotEmpty()) {
                append("Contacte frecvente: ${snap.contacts.take(3).joinToString(", ") { it.name }}.")
            }
        }
    }

    private fun detectTripletPatterns(nowMs: Long) {
        if (recentCommands.size < 3) return
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        val hourMask = 1 shl cal.get(Calendar.HOUR_OF_DAY)
        val dayMask = 1 shl cal.get(Calendar.DAY_OF_WEEK)

        val endIdx = recentCommands.size - 3
        val latestSeq = "${recentCommands[endIdx].first} → ${recentCommands[endIdx + 1].first} → ${recentCommands[endIdx + 2].first}"
        var windowCount = 0
        for (i in 0..endIdx) {
            val seq = "${recentCommands[i].first} → ${recentCommands[i + 1].first} → ${recentCommands[i + 2].first}"
            if (seq == latestSeq) windowCount++
        }
        if (windowCount < 2) return

        val patterns = loadPatterns().associateBy { it.hash }.toMutableMap()
        val hash = sha256Short(latestSeq)
        val existing = patterns[hash]
        if (existing != null) {
            patterns[hash] = existing.copy(
                occurrences = existing.occurrences + 1,
                confidence = (existing.confidence + 0.12f).coerceAtMost(1.0f),
                lastSeenMs = nowMs,
                timeOfDayMask = existing.timeOfDayMask or hourMask,
                dayOfWeekMask = existing.dayOfWeekMask or dayMask,
            )
        } else {
            patterns[hash] = HabitPattern(
                hash = hash,
                sequence = latestSeq,
                occurrences = windowCount,
                confidence = 0.50f,
                lastSeenMs = nowMs,
                timeOfDayMask = hourMask,
                dayOfWeekMask = dayMask,
            )
        }
        savePatterns(patterns.values.sortedByDescending { it.confidence }.take(24))
    }

    private fun extractContactFrom(command: String, nowMs: Long) {
        val lower = command.lowercase(Locale.ROOT)
        val match = CONTACT_REGEXES.firstNotNullOfOrNull { it.find(lower) } ?: return
        val rawName = match.groupValues.getOrNull(1)?.trim()?.take(32) ?: return
        if (rawName.length < 2 || rawName.all { it.isDigit() }) return
        val method = when {
            lower.contains("whatsapp") -> "WhatsApp"
            lower.contains("mesaj") || lower.contains("text") || lower.contains("message") -> "Mesaj"
            else -> "Apel"
        }
        val contacts = loadContacts().toMutableList()
        val existingIdx = contacts.indexOfFirst { levenshtein(it.name.lowercase(Locale.ROOT), rawName) <= 1 }
        if (existingIdx >= 0) {
            val cur = contacts[existingIdx]
            contacts[existingIdx] = cur.copy(count = cur.count + 1, lastContactedMs = nowMs, method = method)
        } else {
            val titleCase = rawName.replaceFirstChar { it.uppercase(Locale.ROOT) }
            contacts += FrequentContact(name = titleCase, method = method, count = 1, lastContactedMs = nowMs)
        }
        saveContacts(contacts.sortedByDescending { it.count }.take(20))
    }

    private fun loadRecentCommands() {
        val raw = prefs.getString(KEY_RECENT, null) ?: return
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                recentCommands += o.getString("c") to o.getLong("t")
            }
        }
    }

    private fun persistRecentCommands() {
        val arr = JSONArray()
        recentCommands.forEach { (cmd, ts) -> arr.put(JSONObject().put("c", cmd).put("t", ts)) }
        prefs.edit().putString(KEY_RECENT, arr.toString()).apply()
    }

    private fun loadPatterns(): List<HabitPattern> {
        val raw = prefs.getString(KEY_PATTERNS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        HabitPattern(
                            hash = o.getString("h"),
                            sequence = o.getString("s"),
                            occurrences = o.optInt("o", 1),
                            confidence = o.optDouble("cf", 0.5).toFloat(),
                            lastSeenMs = o.optLong("ls", 0L),
                            timeOfDayMask = o.optInt("tm", 0),
                            dayOfWeekMask = o.optInt("dm", 0),
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun savePatterns(items: List<HabitPattern>) {
        val arr = JSONArray()
        items.forEach { p ->
            arr.put(
                JSONObject()
                    .put("h", p.hash)
                    .put("s", p.sequence)
                    .put("o", p.occurrences)
                    .put("cf", p.confidence.toDouble())
                    .put("ls", p.lastSeenMs)
                    .put("tm", p.timeOfDayMask)
                    .put("dm", p.dayOfWeekMask)
            )
        }
        prefs.edit().putString(KEY_PATTERNS, arr.toString()).apply()
    }

    private fun loadContacts(): List<FrequentContact> {
        val raw = prefs.getString(KEY_CONTACTS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        FrequentContact(
                            name = o.getString("n"),
                            method = o.optString("m", "Apel"),
                            count = o.optInt("c", 1),
                            lastContactedMs = o.optLong("t", 0L),
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun saveContacts(items: List<FrequentContact>) {
        val arr = JSONArray()
        items.forEach { c ->
            arr.put(JSONObject().put("n", c.name).put("m", c.method).put("c", c.count).put("t", c.lastContactedMs))
        }
        prefs.edit().putString(KEY_CONTACTS, arr.toString()).apply()
    }

    companion object {
        private const val KEY_RECENT = "recent_cmds"
        private const val KEY_PATTERNS = "patterns_v1"
        private const val KEY_CONTACTS = "contacts_v1"
        private const val SEVEN_DAYS_MS = 7L * 24L * 60L * 60L * 1000L

        private val CONTACT_REGEXES = listOf(
            Regex("""(?:sună|suna|call|apelează|apeleaza)\s+(?:pe\s+)?([a-zăâîșț]{2,24})"""),
            Regex("""(?:mesaj|text|message|whatsapp)\s+(?:către|catre|lui|la|to)?\s*([a-zăâîșț]{2,24})"""),
        )

        fun sha256Short(input: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
            return digest.joinToString("") { "%02x".format(it) }.take(16)
        }

        fun levenshtein(a: String, b: String): Int {
            val dp = Array(a.length + 1) { IntArray(b.length + 1) }
            for (i in 0..a.length) dp[i][0] = i
            for (j in 0..b.length) dp[0][j] = j
            for (i in 1..a.length) {
                for (j in 1..b.length) {
                    val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                    dp[i][j] = minOf(dp[i - 1][j] + 1, dp[i][j - 1] + 1, dp[i - 1][j - 1] + cost)
                }
            }
            return dp[a.length][b.length]
        }
    }
}
