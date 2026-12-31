package com.xilon.jarvis

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.codotype.jarvis.rag.Chunk
import java.io.File
import java.util.Locale
import java.util.UUID

/**
 * Offline local document & knowledge manager backed by [LocalVectorStore]
 * (SQLite FTS4 + 256D dense vector embeddings) with full backward compatibility.
 */
class LocalKnowledge(private val context: Context) {
    private val dir = File(context.filesDir, "knowledge").apply { mkdirs() }

    fun add(uri: Uri, vectorStore: LocalVectorStore? = null): String {
        val displayName = resolveDisplayName(uri)
        val safeBase = displayName
            .replace(Regex("[^\\p{L}\\p{N}._-]+"), "_")
            .take(48)
            .ifBlank { "doc-${UUID.randomUUID().toString().take(8)}.txt" }
        val targetName = if (safeBase.endsWith(".txt", true) || safeBase.endsWith(".md", true)) {
            safeBase
        } else {
            "$safeBase.txt"
        }
        val uniqueName = "${UUID.randomUUID()}-$targetName"
        val target = File(dir, uniqueName)
        try {
            val contentBuilder = StringBuilder()
            context.contentResolver.openInputStream(uri)?.use { src ->
                target.outputStream().use { dst ->
                    val buffer = ByteArray(8192)
                    var total = 0
                    while (true) {
                        val n = src.read(buffer)
                        if (n < 0) break
                        total += n
                        require(total <= 512 * 1024) { "Maximum 512 KiB per document" }
                        dst.write(buffer, 0, n)
                    }
                }
            } ?: error("Document inaccesibil")

            target.bufferedReader(Charsets.UTF_8).use { reader ->
                val charBuf = CharArray(8192)
                while (contentBuilder.length < 512 * 1024) {
                    val remaining = (512 * 1024) - contentBuilder.length
                    val read = reader.read(charBuf, 0, minOf(charBuf.size, remaining))
                    if (read <= 0) break
                    contentBuilder.append(charBuf, 0, read)
                }
            }
            val store = vectorStore ?: LocalVectorStore(context)
            val shouldClose = vectorStore == null
            val chunks = try {
                store.upsertDocument(
                    docId = "file:$uniqueName",
                    title = displayName,
                    category = LocalVectorStore.CATEGORY_DOCUMENT,
                    text = contentBuilder.toString(),
                )
            } finally {
                if (shouldClose) store.close()
            }
            return "Document indexat vectorial offline: $displayName ($chunks fragmente, 256D)."
        } catch (e: Exception) {
            target.delete()
            throw e
        }
    }

    fun passages(query: String, limit: Int = 3, vectorStore: LocalVectorStore? = null): List<Chunk> {
        val store = vectorStore ?: LocalVectorStore(context)
        val shouldClose = vectorStore == null
        return try {
            val hits = store.search(query, limit = limit, minScore = 0.14f)
            hits.map { hit ->
                Chunk(
                    source = "${hit.sourceTitle} (${hit.matchPercent}%)",
                    text = hit.content,
                    tokens = LocalVectorEngine.tokenize(hit.content),
                )
            }
        } finally {
            if (shouldClose) store.close()
        }
    }

    fun search(query: String, vectorStore: LocalVectorStore? = null): String {
        val store = vectorStore ?: LocalVectorStore(context)
        val shouldClose = vectorStore == null
        return try {
            val hits = store.search(query, limit = 4, minScore = 0.14f)
            if (hits.isEmpty()) {
                "Niciun fragment relevant în baza vectorială offline."
            } else {
                hits.mapIndexed { idx, hit ->
                    "[${idx + 1}] ${hit.sourceTitle} (${hit.category.uppercase(Locale.ROOT)} • ${hit.matchPercent}%):\n${hit.content.take(420)}"
                }.joinToString("\n\n")
            }
        } finally {
            if (shouldClose) store.close()
        }
    }

    private fun resolveDisplayName(uri: Uri): String {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null
            }
        }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: "document-${UUID.randomUUID().toString().take(6)}.txt"
    }
}
