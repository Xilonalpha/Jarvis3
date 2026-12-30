package com.xilon.jarvis

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.sqrt

/**
 * Pure-Kotlin 100% offline vector embedding, chunking, and hybrid similarity engine.
 *
 * Uses multi-scale signed feature hashing (word unigrams, word bigrams, and character 3/4-grams)
 * with Romanian & English diacritic normalization to project arbitrary text into L2-normalized
 * 256-dimensional dense float vectors. Zero external models, zero network calls, instant speed.
 */
object LocalVectorEngine {
    const val DIMENSIONS = 256
    private val TOKEN_SPLIT = Regex("[^\\p{L}\\p{N}]+")

    fun normalize(text: String): String = text
        .lowercase(Locale.ROOT)
        .replace('ă', 'a')
        .replace('â', 'a')
        .replace('î', 'i')
        .replace('ș', 's')
        .replace('ş', 's')
        .replace('ț', 't')
        .replace('ţ', 't')

    fun tokenize(text: String): List<String> = normalize(text)
        .split(TOKEN_SPLIT)
        .filter { it.length >= 2 }

    /**
     * Generates a 256-dimensional L2-normalized dense embedding for [text].
     */
    fun embed(text: String): FloatArray {
        val vec = FloatArray(DIMENSIONS)
        val tokens = tokenize(text)
        if (tokens.isEmpty()) return vec

        // 1. Word unigrams (strong semantic anchor)
        for (tok in tokens) {
            accumulateFeature(vec, "w:$tok", 2.4f)
            // Character 3-grams and 4-grams capture morphological stems & typos offline
            if (tok.length >= 3) {
                val padded = "^$tok$"
                for (i in 0..padded.length - 3) {
                    accumulateFeature(vec, "3:${padded.substring(i, i + 3)}", 0.85f)
                }
                if (padded.length >= 4) {
                    for (i in 0..padded.length - 4) {
                        accumulateFeature(vec, "4:${padded.substring(i, i + 4)}", 1.0f)
                    }
                }
            }
        }

        // 2. Word bigrams (captures multi-word concepts like "parola wifi", "cod interfon")
        for (i in 0 until tokens.size - 1) {
            accumulateFeature(vec, "b:${tokens[i]}_${tokens[i + 1]}", 1.75f)
        }

        return l2Normalize(vec)
    }

    /**
     * Cosine similarity between two L2-normalized vectors in [0f, 1f] (clamped at 0).
     */
    fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size || a.isEmpty()) return 0f
        var dot = 0f
        for (i in a.indices) {
            dot += a[i] * b[i]
        }
        return dot.coerceIn(0f, 1f)
    }

    /**
     * Computes lexical overlap score in [0f, 1f] between normalized query tokens and candidate text,
     * supporting prefix stem matching (e.g. "masina" matches "masinii").
     */
    fun lexicalOverlapScore(queryTokens: List<String>, normalizedCandidate: String): Float {
        if (queryTokens.isEmpty() || normalizedCandidate.isBlank()) return 0f
        val docTokens = tokenize(normalizedCandidate).toHashSet()
        if (docTokens.isEmpty()) return 0f

        var hits = 0f
        val uniqueQuery = queryTokens.distinct()
        for (q in uniqueQuery) {
            when {
                q in docTokens -> hits += 1.0f
                q.length >= 4 && docTokens.any { it.startsWith(q.take(4)) || q.startsWith(it.take(4)) } -> hits += 0.65f
                normalizedCandidate.contains(q) -> hits += 0.45f
            }
        }
        return (hits / uniqueQuery.size).coerceIn(0f, 1f)
    }

    /**
     * Hybrid retrieval score blending dense cosine similarity (65%) + lexical overlap (35%)
     * plus a small bonus when SQLite FTS4 matched the chunk directly.
     */
    fun hybridScore(
        vectorScore: Float,
        lexicalScore: Float,
        ftsMatched: Boolean = false,
    ): Float {
        val base = vectorScore * 0.65f + lexicalScore * 0.35f
        val bonus = if (ftsMatched) 0.08f else 0f
        return (base + bonus).coerceIn(0f, 1f)
    }

    /**
     * Splits text into overlapping semantic windows (~540 chars, 80-char overlap),
     * preserving short facts/notes intact while respecting paragraph & sentence boundaries.
     */
    fun chunkText(text: String, maxChars: Int = 540, overlapChars: Int = 80): List<String> {
        val cleaned = text.trim()
        if (cleaned.length < 3) return emptyList()
        if (cleaned.length <= maxChars) return listOf(cleaned)

        val chunks = mutableListOf<String>()
        val paragraphs = cleaned.split(Regex("\\n\\s*\\n+")).map { it.trim() }.filter { it.isNotEmpty() }
        val buffer = StringBuilder()

        fun flushBuffer() {
            val s = buffer.toString().trim()
            if (s.isNotEmpty()) chunks += s
            buffer.clear()
        }

        for (para in paragraphs) {
            if (para.length > maxChars) {
                flushBuffer()
                var start = 0
                while (start < para.length) {
                    var end = (start + maxChars).coerceAtMost(para.length)
                    if (end < para.length) {
                        val boundary = findNaturalBoundary(para, start + (maxChars / 2), end)
                        if (boundary > start) end = boundary
                    }
                    val slice = para.substring(start, end).trim()
                    if (slice.isNotEmpty()) chunks += slice
                    if (end >= para.length) break
                    start = (end - overlapChars).coerceAtLeast(start + 1)
                }
            } else if (buffer.length + para.length + 2 <= maxChars) {
                if (buffer.isNotEmpty()) buffer.append("\n\n")
                buffer.append(para)
            } else {
                flushBuffer()
                buffer.append(para)
            }
        }
        flushBuffer()
        return chunks
    }

    fun toBytes(vector: FloatArray): ByteArray {
        val buf = ByteBuffer.allocate(vector.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (v in vector) buf.putFloat(v)
        return buf.array()
    }

    fun fromBytes(bytes: ByteArray): FloatArray {
        val count = bytes.size / 4
        val out = FloatArray(count)
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until count) out[i] = buf.float
        return out
    }

    private fun accumulateFeature(vec: FloatArray, feature: String, weight: Float) {
        // Dual FNV-1a hashes: hash1 picks primary bucket + sign, hash2 adds secondary projection
        val h1 = fnv1a32(feature, 0x811c9dc5.toInt())
        val h2 = fnv1a32(feature, 0x01000193)
        val idx1 = (h1 and 0x7FFFFFFF) % DIMENSIONS
        val sign1 = if ((h1 ushr 31) == 0) 1f else -1f
        vec[idx1] += sign1 * weight

        val idx2 = (h2 and 0x7FFFFFFF) % DIMENSIONS
        val sign2 = if ((h2 ushr 31) == 0) 1f else -1f
        vec[idx2] += sign2 * (weight * 0.5f)
    }

    private fun fnv1a32(s: String, seed: Int): Int {
        var h = seed
        for (i in s.indices) {
            h = h xor s[i].code
            h *= 16777619
        }
        return h
    }

    private fun l2Normalize(vec: FloatArray): FloatArray {
        var normSq = 0.0
        for (v in vec) normSq += (v * v).toDouble()
        val norm = sqrt(normSq).toFloat()
        if (norm > 1e-6f) {
            for (i in vec.indices) vec[i] /= norm
        }
        return vec
    }

    private fun findNaturalBoundary(text: String, minPos: Int, maxPos: Int): Int {
        for (i in maxPos downTo minPos) {
            val ch = text[i - 1]
            if (ch == '.' || ch == '!' || ch == '?' || ch == '\n') return i
        }
        for (i in maxPos downTo minPos) {
            if (text[i - 1].isWhitespace()) return i
        }
        return maxPos
    }
}
