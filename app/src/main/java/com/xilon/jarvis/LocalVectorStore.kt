package com.xilon.jarvis

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File
import java.util.Locale

data class VectorSearchHit(
    val docId: String,
    val sourceTitle: String,
    val category: String,
    val content: String,
    val score: Float,
    val vectorScore: Float,
    val lexicalScore: Float,
) {
    val matchPercent: Int get() = (score * 100f).toInt().coerceIn(1, 100)
}

data class IndexedDocumentSummary(
    val docId: String,
    val title: String,
    val category: String,
    val chunkCount: Int,
    val updatedAt: Long,
)

data class VectorStoreStats(
    val documentCount: Int = 0,
    val chunkCount: Int = 0,
    val vectorDimensions: Int = LocalVectorEngine.DIMENSIONS,
    val dbSizeBytes: Long = 0L,
)

/**
 * 100% offline SQLite-backed indexed vector database with FTS4 full-text search
 * and 256-dimensional float32 BLOB embeddings for long-term memory and RAG retrieval.
 */
class LocalVectorStore(private val appContext: Context) : SQLiteOpenHelper(
    appContext.applicationContext,
    DB_NAME,
    null,
    DB_VERSION,
) {
    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
        runCatching { db.enableWriteAheadLogging() }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE rag_documents (
                doc_id TEXT PRIMARY KEY,
                title TEXT NOT NULL,
                category TEXT NOT NULL,
                chunk_count INTEGER NOT NULL,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE rag_chunks (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                doc_id TEXT NOT NULL,
                chunk_index INTEGER NOT NULL,
                source_title TEXT NOT NULL,
                category TEXT NOT NULL,
                content TEXT NOT NULL,
                normalized_content TEXT NOT NULL,
                embedding BLOB NOT NULL,
                embedder_id TEXT NOT NULL DEFAULT 'legacy:unknown',
                created_at INTEGER NOT NULL,
                FOREIGN KEY(doc_id) REFERENCES rag_documents(doc_id) ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_rag_chunks_doc_id ON rag_chunks(doc_id)")
        db.execSQL("CREATE INDEX idx_rag_chunks_category ON rag_chunks(category)")
        db.execSQL(
            """
            CREATE VIRTUAL TABLE rag_chunks_fts USING fts4(
                chunk_id,
                source_title,
                normalized_content
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS rag_meta (
                meta_key TEXT PRIMARY KEY,
                meta_value TEXT NOT NULL
            )
            """.trimIndent()
        )
        createPendingQueue(db)
    }

    private fun createPendingQueue(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS rag_pending (
                doc_id TEXT PRIMARY KEY,
                title TEXT NOT NULL,
                category TEXT NOT NULL,
                content TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )
        """.trimIndent())
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Non-destructive migration: preserve indexed user memories and documents across versions.
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS rag_meta (
                meta_key TEXT PRIMARY KEY,
                meta_value TEXT NOT NULL
            )
            """.trimIndent()
        )
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE rag_chunks ADD COLUMN embedder_id TEXT NOT NULL DEFAULT 'legacy:unknown'")
            createPendingQueue(db)
        }
    }

    /**
     * Chunks [text], generates 256D offline vectors, and atomically inserts/updates
     * both the vector table and FTS4 inverted index inside a single SQLite transaction.
     */
    fun upsertDocument(
        docId: String,
        title: String,
        category: String,
        text: String,
    ): Int {
        return upsertDocumentInternal(docId, title, category, text, fromQueue = false)
    }

    private fun upsertDocumentInternal(
        docId: String,
        title: String,
        category: String,
        text: String,
        fromQueue: Boolean,
    ): Int {
        val cleanDocId = docId.trim().take(120)
        val cleanTitle = title.trim().ifEmpty { cleanDocId }.take(120)
        val cleanCategory = category.trim().lowercase(Locale.ROOT).ifEmpty { CATEGORY_NOTE }
        require(cleanDocId.isNotEmpty()) { "docId nu poate fi gol" }

        val chunks = LocalVectorEngine.chunkText(text)
        if (chunks.isEmpty()) return 0

        // Embedding/normalization may take much longer than inserts. Do not hold the write lock during inference.
        val prepared = chunks.mapIndexed { idx, chunk ->
            val combined = if (idx == 0 && !chunk.contains(cleanTitle, ignoreCase = true)) "$cleanTitle: $chunk" else chunk
            LocalVectorEngine.normalize(combined) to embedActive(combined)
        }
        val now = System.currentTimeMillis()
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (fromQueue) {
                val stillPending = db.rawQuery("SELECT 1 FROM rag_pending WHERE doc_id = ?", arrayOf(cleanDocId))
                    .use { it.moveToFirst() }
                if (!stillPending) return 0
            }
            deleteDocumentInternal(db, cleanDocId)

            val docValues = ContentValues().apply {
                put("doc_id", cleanDocId)
                put("title", cleanTitle)
                put("category", cleanCategory)
                put("chunk_count", chunks.size)
                put("created_at", now)
                put("updated_at", now)
            }
            db.insertOrThrow("rag_documents", null, docValues)

            chunks.forEachIndexed { idx, chunk ->
                val (normalized, vector) = prepared[idx]

                val chunkValues = ContentValues().apply {
                    put("doc_id", cleanDocId)
                    put("chunk_index", idx)
                    put("source_title", cleanTitle)
                    put("category", cleanCategory)
                    put("content", chunk)
                    put("normalized_content", normalized)
                    put("embedding", LocalVectorEngine.toBytes(vector.vector))
                    put("embedder_id", vector.identity)
                    put("created_at", now)
                }
                val rowId = db.insertOrThrow("rag_chunks", null, chunkValues)

                val ftsValues = ContentValues().apply {
                    put("chunk_id", rowId)
                    put("source_title", LocalVectorEngine.normalize(cleanTitle))
                    put("normalized_content", normalized)
                }
                db.insertOrThrow("rag_chunks_fts", null, ftsValues)
            }

            if (fromQueue) db.delete("rag_pending", "doc_id = ?", arrayOf(cleanDocId))
            db.setTransactionSuccessful()
            return chunks.size
        } finally {
            db.endTransaction()
        }
    }

    /** Persist the bounded conversation backlog before scheduling CPU work. */
    fun enqueueConversation(docId: String, title: String, text: String): Boolean {
        require(docId.length in 1..120 && title.isNotBlank() && text.isNotBlank())
        val db = writableDatabase
        db.beginTransaction()
        try {
            val count = db.rawQuery("SELECT COUNT(*) FROM rag_pending", null).use {
                if (it.moveToFirst()) it.getInt(0) else 0
            }
            if (count >= 128) return false
            val cv = ContentValues().apply {
                put("doc_id", docId)
                put("title", title.take(120))
                put("category", CATEGORY_CONVERSATION)
                put("content", text)
                put("created_at", System.currentTimeMillis())
            }
            db.insertOrThrow("rag_pending", null, cv)
            db.setTransactionSuccessful()
            return true
        } finally {
            db.endTransaction()
        }
    }

    /** Commit chunks, FTS and queue acknowledgement together. Process death leaves the job queued. */
    fun drainPending(maxJobs: Int = 128): Int {
        var done = 0
        repeat(maxJobs.coerceIn(1, 128)) {
            if (Thread.currentThread().isInterrupted) return done
            val row = readableDatabase.rawQuery(
                "SELECT doc_id, title, category, content FROM rag_pending ORDER BY created_at, doc_id LIMIT 1", null,
            ).use { c -> if (c.moveToFirst()) List(4) { c.getString(it) } else null } ?: return done
            val chunks = upsertDocumentInternal(row[0], row[1], row[2], row[3], fromQueue = true)
            if (chunks > 0) done++ else return done
        }
        return done
    }

    /**
     * Hybrid offline retrieval combining SQLite FTS4 inverted-index matches with
     * 256D dense vector cosine similarity and lexical overlap scoring.
     */
    fun search(
        query: String,
        limit: Int = 4,
        categoryFilter: String? = null,
        minScore: Float = 0.16f,
    ): List<VectorSearchHit> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()

        val queryTokens = LocalVectorEngine.tokenize(trimmed)
        if (queryTokens.isEmpty()) return emptyList()
        val queryEmbedding = embedActive(trimmed)
        val hashQuery by lazy { LocalVectorEngine.embed(trimmed) }

        val db = readableDatabase
        val ftsMatchedIds = queryFtsIds(db, queryTokens)

        val whereClause = if (!categoryFilter.isNullOrBlank()) "WHERE category = ?" else ""
        val whereArgs = if (!categoryFilter.isNullOrBlank()) arrayOf(categoryFilter.lowercase(Locale.ROOT)) else null

        val topK = limit.coerceIn(1, 20)
        val topHits = java.util.PriorityQueue<VectorSearchHit>(topK + 1, compareBy<VectorSearchHit> { it.score })
        db.rawQuery(
            "SELECT id, doc_id, source_title, category, content, normalized_content, embedding, embedder_id FROM rag_chunks $whereClause",
            whereArgs,
        ).use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val docId = c.getString(1)
                val title = c.getString(2)
                val cat = c.getString(3)
                val content = c.getString(4)
                val normContent = c.getString(5)
                val blob = c.getBlob(6)

                val chunkVec = LocalVectorEngine.fromBytes(blob)
                val identity = c.getString(7)
                // Dimensions alone do not establish that vectors share an embedding space.
                val vecScore = when {
                    identity == queryEmbedding.identity && chunkVec.size == queryEmbedding.vector.size ->
                        LocalVectorEngine.cosineSimilarity(queryEmbedding.vector, chunkVec)
                    identity == HASH_ID && chunkVec.size == LocalVectorEngine.DIMENSIONS ->
                        LocalVectorEngine.cosineSimilarity(hashQuery, chunkVec)
                    else -> 0f // Legacy/other neural model: lexical retrieval stays available.
                }
                val lexScore = LocalVectorEngine.lexicalOverlapScore(queryTokens, normContent)
                val finalScore = LocalVectorEngine.hybridScore(
                    vectorScore = vecScore,
                    lexicalScore = lexScore,
                    ftsMatched = id in ftsMatchedIds,
                )

                if (finalScore >= minScore && (topHits.size < topK || finalScore > (topHits.peek()?.score ?: 0f))) {
                    topHits.offer(
                        VectorSearchHit(
                            docId = docId,
                            sourceTitle = title,
                            category = cat,
                            content = content,
                            score = finalScore,
                            vectorScore = vecScore,
                            lexicalScore = lexScore,
                        )
                    )
                    if (topHits.size > topK) topHits.poll()
                }
            }
        }

        return topHits.toList().sortedByDescending { it.score }
    }

    fun listDocuments(limit: Int = 60): List<IndexedDocumentSummary> {
        val out = ArrayList<IndexedDocumentSummary>()
        readableDatabase.rawQuery(
            "SELECT doc_id, title, category, chunk_count, updated_at FROM rag_documents ORDER BY updated_at DESC LIMIT ?",
            arrayOf(limit.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                out += IndexedDocumentSummary(
                    docId = c.getString(0),
                    title = c.getString(1),
                    category = c.getString(2),
                    chunkCount = c.getInt(3),
                    updatedAt = c.getLong(4),
                )
            }
        }
        return out
    }

    fun stats(): VectorStoreStats {
        val db = readableDatabase
        val docs = db.rawQuery("SELECT COUNT(*) FROM rag_documents", null).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }
        val chunks = db.rawQuery("SELECT COUNT(*) FROM rag_chunks", null).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }
        val dbFile = appContext.getDatabasePath(DB_NAME)
        val sizeBytes = if (dbFile.exists()) dbFile.length() else 0L
        return VectorStoreStats(
            documentCount = docs,
            chunkCount = chunks,
            vectorDimensions = NeuralEmbedder.activeDimensions(appContext),
            dbSizeBytes = sizeBytes,
        )
    }

    /**
     * Re-embeds any chunks whose stored vector dimension does not match the currently active
     * embedder (e.g. upgrading existing 256D chunks to 384D ONNX Neural vectors).
     */
    fun reindexMismatchedChunks(maxChunks: Int = 250): Int {
        val target = embedActive("Xilon semantic index")
        // A temporarily failing installed neural model must not trigger downgrade of the whole database.
        if (target.identity == HASH_ID && NeuralEmbedder.isInstalled(appContext)) return 0
        val expectedBytes = target.vector.size * 4
        data class ChunkToUpdate(val id: Long, val index: Int, val title: String, val content: String)
        val toUpdate = ArrayList<ChunkToUpdate>()
        readableDatabase.rawQuery(
            "SELECT id, chunk_index, source_title, content FROM rag_chunks WHERE embedder_id != ? OR length(embedding) != ? ORDER BY id LIMIT ?",
            arrayOf(target.identity, expectedBytes.toString(), maxChunks.coerceIn(1, 1000).toString()),
        ).use { c ->
            while (c.moveToNext()) toUpdate += ChunkToUpdate(c.getLong(0), c.getInt(1), c.getString(2), c.getString(3))
        }
        val prepared = toUpdate.mapNotNull { chunk ->
            val combined = if (chunk.index == 0 && !chunk.content.contains(chunk.title, ignoreCase = true))
                "${chunk.title}: ${chunk.content}" else chunk.content
            val vector = embedActive(combined)
            // Do not label failed ONNX inference as belonging to the neural model.
            if (vector.identity == target.identity && vector.vector.size == target.vector.size)
                chunk.id to vector else null
        }
        if (prepared.isEmpty()) return 0
        val db = writableDatabase
        var updated = 0
        db.beginTransaction()
        try {
            for ((id, vector) in prepared) {
                val cv = ContentValues().apply {
                    put("embedding", LocalVectorEngine.toBytes(vector.vector))
                    put("embedder_id", vector.identity)
                }
                updated += db.update("rag_chunks", cv, "id = ?", arrayOf(id.toString()))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return updated
    }

    fun recentConversationSnippets(limit: Int = 18): List<String> {
        val out = ArrayList<String>()
        readableDatabase.rawQuery(
            "SELECT content FROM rag_chunks WHERE category IN (?, ?) ORDER BY created_at DESC LIMIT ?",
            arrayOf(CATEGORY_CONVERSATION, CATEGORY_NOTE, limit.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                val text = c.getString(0)
                if (text.isNotBlank()) out += text
            }
        }
        return out
    }

    fun pruneOldConversations(maxAgeMs: Long): Int {
        val cutoff = System.currentTimeMillis() - maxAgeMs
        val oldDocIds = ArrayList<String>()
        readableDatabase.rawQuery(
            "SELECT doc_id FROM rag_documents WHERE category = ? AND updated_at < ?",
            arrayOf(CATEGORY_CONVERSATION, cutoff.toString()),
        ).use { c ->
            while (c.moveToNext()) oldDocIds += c.getString(0)
        }
        val db = writableDatabase
        var removed = 0
        db.beginTransaction()
        try {
            db.delete("rag_pending", "category = ? AND created_at < ?", arrayOf(CATEGORY_CONVERSATION, cutoff.toString()))
            oldDocIds.forEach { id ->
                if (deleteDocumentInternal(db, id)) removed++
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return removed
    }

    private fun embedActive(text: String): NeuralEmbedder.TaggedEmbedding =
        NeuralEmbedder.embedTagged(appContext, text) ?: NeuralEmbedder.TaggedEmbedding(LocalVectorEngine.embed(text), HASH_ID)

    fun deleteDocument(docId: String): Boolean {
        val db = writableDatabase
        db.beginTransaction()
        return try {
            val pending = db.delete("rag_pending", "doc_id = ?", arrayOf(docId)) > 0
            val deleted = deleteDocumentInternal(db, docId) || pending
            db.setTransactionSuccessful()
            deleted
        } finally {
            db.endTransaction()
        }
    }

    fun clearAll() {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("rag_pending", null, null)
            db.delete("rag_chunks_fts", null, null)
            db.delete("rag_chunks", null, null)
            db.delete("rag_documents", null, null)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Migrates/syncs any pre-existing files in `filesDir/knowledge` and `LocalMemory`
     * entries into the indexed SQLite vector store (idempotent).
     */
    fun syncExistingLocalSources(knowledgeDir: File, memoryEntries: Map<String, String>) {
        val existingIds = readableDatabase.rawQuery("SELECT doc_id FROM rag_documents", null).use { c ->
            val ids = HashSet<String>()
            while (c.moveToNext()) ids += c.getString(0)
            ids
        }

        // Sync memory facts
        memoryEntries.forEach { (key, value) ->
            val docId = "mem:$key"
            if (docId !in existingIds) {
                runCatching { upsertDocument(docId, key, CATEGORY_MEMORY, "$key: $value") }
            }
        }

        // Sync legacy files in knowledge/ directory
        if (knowledgeDir.isDirectory) {
            knowledgeDir.listFiles().orEmpty().forEach { file ->
                if (!file.isFile) return@forEach
                val ext = file.extension.lowercase(Locale.ROOT)
                if (ext !in listOf("txt", "md", "jsonl")) return@forEach
                val docId = "file:${file.name}"
                if (docId !in existingIds && file.length() in 3..(512 * 1024)) {
                    runCatching {
                        val content = readBoundedUtf8(file, 512 * 1024)
                        if (content.isNotBlank()) {
                            upsertDocument(docId, file.name, CATEGORY_DOCUMENT, content)
                        }
                    }
                }
            }
        }
    }

    private fun readBoundedUtf8(file: File, maxChars: Int): String {
        val sb = StringBuilder()
        file.bufferedReader(Charsets.UTF_8).use { reader ->
            val buf = CharArray(8192)
            while (sb.length < maxChars) {
                val read = reader.read(buf, 0, minOf(buf.size, maxChars - sb.length))
                if (read <= 0) break
                sb.append(buf, 0, read)
            }
        }
        return sb.toString()
    }

    private fun queryFtsIds(db: SQLiteDatabase, tokens: List<String>): Set<Long> {
        val safeTerms = tokens
            .map { it.filter { ch -> ch.isLetterOrDigit() } }
            .filter { it.length >= 2 }
            .distinct()
            .take(8)
        if (safeTerms.isEmpty()) return emptySet()

        val matchExpr = safeTerms.joinToString(" OR ") { "$it*" }
        val ids = HashSet<Long>()
        runCatching {
            db.rawQuery(
                "SELECT chunk_id FROM rag_chunks_fts WHERE rag_chunks_fts MATCH ? LIMIT 64",
                arrayOf(matchExpr),
            ).use { c ->
                while (c.moveToNext()) {
                    ids += c.getLong(0)
                }
            }
        }
        return ids
    }

    private fun deleteDocumentInternal(db: SQLiteDatabase, docId: String): Boolean {
        val chunkIds = ArrayList<Long>()
        db.rawQuery("SELECT id FROM rag_chunks WHERE doc_id = ?", arrayOf(docId)).use { c ->
            while (c.moveToNext()) chunkIds += c.getLong(0)
        }
        chunkIds.forEach { id ->
            db.delete("rag_chunks_fts", "chunk_id = ?", arrayOf(id.toString()))
        }
        db.delete("rag_chunks", "doc_id = ?", arrayOf(docId))
        return db.delete("rag_documents", "doc_id = ?", arrayOf(docId)) > 0
    }

    companion object {
        const val DB_NAME = "xilon_vector_rag.db"
        const val DB_VERSION = 3
        private val HASH_ID = "hash:v1:d${LocalVectorEngine.DIMENSIONS}"

        const val CATEGORY_MEMORY = "memory"
        const val CATEGORY_PROFILE = "profile"
        const val CATEGORY_DOCUMENT = "document"
        const val CATEGORY_PDF = "pdf"
        const val CATEGORY_AUDIO = "audio"
        const val CATEGORY_IMAGE = "image"
        const val CATEGORY_SHARED = "shared"
        const val CATEGORY_NOTE = "note"
        const val CATEGORY_CONVERSATION = "conversation"
    }
}
