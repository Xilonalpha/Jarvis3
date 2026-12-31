package com.xilon.jarvis

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class LocalTaskItem(
    val id: String,
    val title: String,
    val done: Boolean = false,
    val createdAt: String = "",
)

/**
 * 100% local on-device task & voice note vault. No cloud, no account required.
 */
class LocalTasksVault(context: Context) {
    private val prefs = context.getSharedPreferences("jarvis_tasks_vault", Context.MODE_PRIVATE)
    private val timeFmt = SimpleDateFormat("dd MMM, HH:mm", Locale("ro", "RO"))

    fun all(): List<LocalTaskItem> {
        val raw = prefs.getString("items", "[]") ?: "[]"
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        LocalTaskItem(
                            id = obj.getString("id"),
                            title = obj.getString("title"),
                            done = obj.optBoolean("done", false),
                            createdAt = obj.optString("createdAt", ""),
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun pending(): List<LocalTaskItem> = all().filter { !it.done }

    fun add(title: String): LocalTaskItem {
        val clean = title.trim().take(240)
        require(clean.isNotEmpty()) { "Textul sarcinii nu poate fi gol." }
        val item = LocalTaskItem(
            id = UUID.randomUUID().toString(),
            title = clean,
            done = false,
            createdAt = timeFmt.format(Date()),
        )
        val existing = all()
        val active = existing.filter { !it.done }
        val completed = existing.filter { it.done }
        val updated = listOf(item) + active + completed
        persist(updated)
        return item
    }

    fun toggleDone(id: String): List<LocalTaskItem> {
        val updated = all().map { if (it.id == id) it.copy(done = !it.done) else it }
        persist(updated)
        return updated
    }

    fun completeMatching(query: String): LocalTaskItem? {
        val needle = LocalSovereignBrain.normalizeDiacritics(query.trim().lowercase(Locale.ROOT))
        if (needle.isEmpty()) return null
        val items = all()
        val active = items.filter { !it.done }
        val exact = active.filter {
            LocalSovereignBrain.normalizeDiacritics(it.title.lowercase(Locale.ROOT)) == needle
        }
        val candidates = if (exact.isNotEmpty()) {
            exact
        } else {
            active.filter {
                LocalSovereignBrain.normalizeDiacritics(it.title.lowercase(Locale.ROOT)).contains(needle)
            }
        }
        if (candidates.size != 1) return null
        val match = candidates.first()
        persist(items.map { if (it.id == match.id) it.copy(done = true) else it })
        return match.copy(done = true)
    }

    fun delete(id: String): List<LocalTaskItem> {
        val updated = all().filterNot { it.id == id }
        persist(updated)
        return updated
    }

    fun clearCompleted(): List<LocalTaskItem> {
        val updated = all().filterNot { it.done }
        persist(updated)
        return updated
    }

    fun spokenSummary(): String {
        val active = pending()
        if (active.isEmpty()) {
            return "Nu ai nicio sarcină activă pe listă. Îmi poți spune oricând: adaugă sarcină, urmat de ce vrei să rețin."
        }
        val preview = active.take(5).mapIndexed { idx, item -> "${idx + 1}: ${item.title}" }.joinToString(". ")
        val extra = if (active.size > 5) " Plus încă ${active.size - 5} sarcini." else ""
        return "Ai ${active.size} ${if (active.size == 1) "sarcină activă" else "sarcini active"}. $preview.$extra"
    }

    private fun persist(items: List<LocalTaskItem>) {
        val arr = JSONArray()
        items.forEach { item ->
            arr.put(
                JSONObject()
                    .put("id", item.id)
                    .put("title", item.title)
                    .put("done", item.done)
                    .put("createdAt", item.createdAt)
            )
        }
        prefs.edit().putString("items", arr.toString()).apply()
    }
}
