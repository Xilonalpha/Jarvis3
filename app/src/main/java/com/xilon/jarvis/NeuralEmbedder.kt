package com.xilon.jarvis

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.LongBuffer
import java.util.Locale
import kotlin.math.sqrt

/**
 * 100% offline ONNX Runtime Neural Sentence Embedding engine.
 *
 * Runs local multilingual Transformer models (e.g. Xenova/paraphrase-multilingual-MiniLM-L12-v2,
 * 384-dimensional dense semantic vectors) directly on-device via ONNX Runtime, enabling true
 * conceptual similarity in Romanian, English, and 50+ languages ("parola routerului" <-> "codul Wi-Fi",
 * "codul ușii" <-> "pin interfon").
 *
 * Supports both SentencePiece Unigram (`tokenizer.json` with array vocab) and WordPiece (`vocab.txt`
 * or `tokenizer.json` with object vocab) transparently.
 */
object NeuralEmbedder {
    const val EMBEDDER_DIR = "embedder"
    const val MODEL_FILENAME = "model_quantized.onnx"
    const val TOKENIZER_FILENAME = "tokenizer.json"
    private const val MAX_SEQ_LEN = 128

    private val lock = Any()

    @Volatile
    private var env: OrtEnvironment? = null

    @Volatile
    private var session: OrtSession? = null

    @Volatile
    private var tokenizer: LocalTokenizer? = null

    @Volatile
    private var loadedModelPath: String? = null
    private var loadedIdentity: String? = null

    @Volatile
    private var detectedDim: Int = 384

    fun embedderDir(context: Context): File = File(context.filesDir, EMBEDDER_DIR)

    fun findModelFile(context: Context): File? {
        val dir = embedderDir(context)
        if (!dir.isDirectory) return null
        val preferred = File(dir, MODEL_FILENAME)
        if (preferred.isFile && preferred.length() > 1_000_000L) return preferred
        return dir.listFiles()?.firstOrNull {
            it.isFile && it.extension.equals("onnx", ignoreCase = true) && it.length() > 1_000_000L
        }
    }

    fun findTokenizerFile(context: Context): File? {
        val dir = embedderDir(context)
        if (!dir.isDirectory) return null
        val tokJson = File(dir, TOKENIZER_FILENAME)
        if (tokJson.isFile && tokJson.length() > 10_000L) return tokJson
        val vocabTxt = File(dir, "vocab.txt")
        if (vocabTxt.isFile && vocabTxt.length() > 5_000L) return vocabTxt
        return null
    }

    fun isInstalled(context: Context): Boolean =
        findModelFile(context) != null && findTokenizerFile(context) != null

    fun activeDimensions(context: Context): Int =
        if (isInstalled(context)) detectedDim else LocalVectorEngine.DIMENSIONS

    fun activeLabel(context: Context): String =
        if (isInstalled(context)) {
            "ONNX Neural MiniLM (${detectedDim}D • RO/EN Semantic)"
        } else {
            "Local Hybrid Vector (${LocalVectorEngine.DIMENSIONS}D • Offline)"
        }

    fun reload() {
        synchronized(lock) {
            runCatching { session?.close() }
            session = null
            tokenizer = null
            loadedModelPath = null
            loadedIdentity = null
        }
    }

    /**
     * Generates an L2-normalized dense semantic vector via ONNX Runtime if the neural embedder
     * is installed, or returns `null` so the caller can fall back to [LocalVectorEngine].
     */
    data class TaggedEmbedding(val vector: FloatArray, val identity: String)

    // Serialize model replacement with inference, so a session cannot load a mixed pair.
    fun replaceInstalledPair(install: () -> Unit) = synchronized(lock) {
        reload()
        install()
    }

    fun validatePair(model: File, tokens: File) = synchronized(lock) {
        require(model.length() > 1_000_000L && tokens.length() > 10_000L) { "Pachet embedder incomplet." }
        LocalTokenizer.load(tokens)
        val ortEnv = env ?: OrtEnvironment.getEnvironment().also { env = it }
        OrtSession.SessionOptions().use { options ->
            ortEnv.createSession(model.absolutePath, options).use { candidate ->
                require("input_ids" in candidate.inputNames && candidate.outputNames.isNotEmpty()) {
                    "Model ONNX incompatibil cu motorul de embedding."
                }
            }
        }
    }

    fun embed(context: Context, text: String): FloatArray? = embedTagged(context, text)?.vector

    fun embedTagged(context: Context, text: String): TaggedEmbedding? {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return null

        return runCatching {
            synchronized(lock) {
            val modelFile = findModelFile(context) ?: return@runCatching null
            val tokFile = findTokenizerFile(context) ?: return@runCatching null
            val fileStamp = listOf(modelFile, tokFile).joinToString("|") { "${it.absolutePath}:${it.length()}:${it.lastModified()}" }
            val activeSession: OrtSession
            val activeTok: LocalTokenizer
            val activeEnv: OrtEnvironment
            synchronized(lock) {
                if (session == null || tokenizer == null || loadedModelPath != fileStamp) {
                    runCatching { session?.close() }
                    val ortEnv = env ?: OrtEnvironment.getEnvironment().also { env = it }
                    val opts = OrtSession.SessionOptions().apply {
                        setIntraOpNumThreads((Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4))
                        setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                    }
                    session = null
                    tokenizer = null
                    val identity = "onnx:meanpool-v1:" + sha256(modelFile) + ":" + sha256(tokFile)
                    val nextTokenizer = LocalTokenizer.load(tokFile)
                    session = opts.use { ortEnv.createSession(modelFile.absolutePath, it) }
                    tokenizer = nextTokenizer
                    loadedModelPath = fileStamp
                    loadedIdentity = identity
                }
                activeEnv = env ?: OrtEnvironment.getEnvironment().also { env = it }
                activeSession = session ?: return@runCatching null
                activeTok = tokenizer ?: return@runCatching null
            }

            val encoded = activeTok.encode(cleaned, MAX_SEQ_LEN)
            val seqLen = encoded.inputIds.size.toLong()
            val shape = longArrayOf(1L, seqLen)

            val inputNames = activeSession.inputNames
            val inputs = HashMap<String, OnnxTensor>(3)
            try {
                inputs["input_ids"] = OnnxTensor.createTensor(
                    activeEnv,
                    LongBuffer.wrap(encoded.inputIds),
                    shape,
                )
                if ("attention_mask" in inputNames) {
                    inputs["attention_mask"] = OnnxTensor.createTensor(
                        activeEnv,
                        LongBuffer.wrap(encoded.attentionMask),
                        shape,
                    )
                }
                if ("token_type_ids" in inputNames) {
                    inputs["token_type_ids"] = OnnxTensor.createTensor(
                        activeEnv,
                        LongBuffer.wrap(LongArray(encoded.inputIds.size)),
                        shape,
                    )
                }

                activeSession.run(inputs).use { result ->
                    val rawValue = result[0].value
                    val pooled = extractMeanPooledVector(rawValue, encoded.attentionMask)
                    if (pooled != null && pooled.isNotEmpty()) {
                        detectedDim = pooled.size
                        val identity = loadedIdentity ?: return@runCatching null
                        TaggedEmbedding(l2Normalize(pooled), "$identity:d${pooled.size}")
                    } else {
                        null
                    }
                }
            } finally {
                inputs.values.forEach { runCatching { it.close() } }
            }
            }
        }.getOrNull()
    }

    private fun sha256(file: File): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val bytes = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(bytes)
                if (n < 0) break
                digest.update(bytes, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(java.util.Locale.ROOT, it.toInt() and 0xff) }
    }

    private fun extractMeanPooledVector(rawValue: Any?, attentionMask: LongArray): FloatArray? {
        // Case 1: [1, seqLen, hiddenSize] (standard Transformer last_hidden_state)
        val seqTensor = rawValue as? Array<*> ?: return null
        if (seqTensor.isEmpty()) return null
        val firstBatch = seqTensor[0]
        if (firstBatch is FloatArray) {
            // Already pooled [1, hiddenSize]
            return firstBatch.copyOf()
        }
        val tokenVectors = firstBatch as? Array<*> ?: return null
        val firstVec = tokenVectors.firstOrNull() as? FloatArray ?: return null
        val hiddenSize = firstVec.size
        val sum = FloatArray(hiddenSize)
        var maskCount = 0f
        val count = minOf(tokenVectors.size, attentionMask.size)
        for (t in 0 until count) {
            if (attentionMask[t] <= 0L) continue
            val vec = tokenVectors[t] as? FloatArray ?: continue
            for (d in 0 until hiddenSize) {
                sum[d] += vec[d]
            }
            maskCount += 1f
        }
        if (maskCount <= 0f) return null
        for (d in 0 until hiddenSize) {
            sum[d] /= maskCount
        }
        return sum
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

    private data class EncodedTokens(
        val inputIds: LongArray,
        val attentionMask: LongArray,
    )

    /**
     * Lightweight offline subword tokenizer supporting:
     * - HuggingFace `tokenizer.json` SentencePiece/Unigram (XLM-RoBERTa / multilingual-MiniLM)
     * - HuggingFace `tokenizer.json` WordPiece (BERT / MiniLM)
     * - Plain `vocab.txt` WordPiece
     */
    private class LocalTokenizer(
        private val tokenToId: Map<String, Int>,
        private val isSentencePiece: Boolean,
        private val clsId: Int,
        private val sepId: Int,
        private val unkId: Int,
        private val maxPieceLen: Int,
    ) {
        fun encode(text: String, maxLen: Int): EncodedTokens {
            val ids = ArrayList<Long>(maxLen)
            ids += clsId.toLong()

            val words = text
                .replace(Regex("\\s+"), " ")
                .trim()
                .split(' ')
                .filter { it.isNotEmpty() }

            for (word in words) {
                if (ids.size >= maxLen - 1) break
                val subIds = if (isSentencePiece) encodeSentencePieceWord(word) else encodeWordPieceWord(word)
                for (id in subIds) {
                    if (ids.size >= maxLen - 1) break
                    ids += id.toLong()
                }
            }
            ids += sepId.toLong()

            val inputIds = ids.toLongArray()
            val mask = LongArray(inputIds.size) { 1L }
            return EncodedTokens(inputIds, mask)
        }

        private fun encodeSentencePieceWord(rawWord: String): List<Int> {
            // SentencePiece uses U+2581 ("▁") to mark word start
            val prefixed = "\u2581$rawWord"
            tokenToId[prefixed]?.let { return listOf(it) }
            val lowerPrefixed = "\u2581${rawWord.lowercase(Locale.ROOT)}"
            tokenToId[lowerPrefixed]?.let { return listOf(it) }

            val out = ArrayList<Int>(4)
            var pos = 0
            while (pos < prefixed.length) {
                var matchedId = -1
                var matchedEnd = pos + 1
                val maxEnd = minOf(prefixed.length, pos + maxPieceLen)
                for (end in maxEnd downTo pos + 1) {
                    val piece = prefixed.substring(pos, end)
                    val id = tokenToId[piece] ?: tokenToId[piece.lowercase(Locale.ROOT)]
                    if (id != null) {
                        matchedId = id
                        matchedEnd = end
                        break
                    }
                }
                if (matchedId >= 0) {
                    out += matchedId
                    pos = matchedEnd
                } else {
                    out += unkId
                    pos += 1
                }
            }
            return out
        }

        private fun encodeWordPieceWord(rawWord: String): List<Int> {
            val w = rawWord.lowercase(Locale.ROOT)
            tokenToId[w]?.let { return listOf(it) }

            val out = ArrayList<Int>(4)
            var start = 0
            while (start < w.length) {
                var matchedId = -1
                var matchedEnd = start + 1
                val maxEnd = minOf(w.length, start + maxPieceLen)
                for (end in maxEnd downTo start + 1) {
                    val sub = if (start == 0) w.substring(start, end) else "##${w.substring(start, end)}"
                    val id = tokenToId[sub]
                    if (id != null) {
                        matchedId = id
                        matchedEnd = end
                        break
                    }
                }
                if (matchedId >= 0) {
                    out += matchedId
                    start = matchedEnd
                } else {
                    out += unkId
                    break
                }
            }
            return out
        }

        companion object {
            fun load(file: File): LocalTokenizer {
                if (file.extension.equals("txt", ignoreCase = true)) {
                    val map = HashMap<String, Int>(32_000)
                    var maxLen = 24
                    file.bufferedReader(Charsets.UTF_8).useLines { lines ->
                        lines.forEachIndexed { idx, line ->
                            val tok = line.trimEnd('\r', '\n')
                            if (tok.isNotEmpty()) {
                                map[tok] = idx
                                if (tok.length in 2..48) maxLen = maxOf(maxLen, tok.length)
                            }
                        }
                    }
                    return LocalTokenizer(
                        tokenToId = map,
                        isSentencePiece = false,
                        clsId = map["[CLS]"] ?: 101,
                        sepId = map["[SEP]"] ?: 102,
                        unkId = map["[UNK]"] ?: 100,
                        maxPieceLen = maxLen.coerceAtMost(32),
                    )
                }

                val root = JSONObject(file.readText(Charsets.UTF_8))
                val model = root.optJSONObject("model") ?: JSONObject()
                val vocabAny = model.opt("vocab")
                val map = HashMap<String, Int>(260_000)
                var isSp = false
                var maxLen = 24

                when (vocabAny) {
                    is JSONArray -> {
                        // SentencePiece Unigram format: [["<s>", 0.0], ["<pad>", 0.0], ...]
                        isSp = true
                        for (i in 0 until vocabAny.length()) {
                            val pair = vocabAny.optJSONArray(i) ?: continue
                            val piece = pair.optString(0)
                            if (piece.isNotEmpty()) {
                                map[piece] = i
                                if (piece.length in 2..36) maxLen = maxOf(maxLen, piece.length)
                            }
                        }
                    }
                    is JSONObject -> {
                        val keys = vocabAny.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            val id = vocabAny.optInt(k, -1)
                            if (id >= 0) {
                                map[k] = id
                                if (k.startsWith("\u2581")) isSp = true
                                if (k.length in 2..36) maxLen = maxOf(maxLen, k.length)
                            }
                        }
                    }
                }

                // Also register added_tokens (e.g., <s>, </s>, [CLS], [SEP])
                val added = root.optJSONArray("added_tokens")
                if (added != null) {
                    for (i in 0 until added.length()) {
                        val obj = added.optJSONObject(i) ?: continue
                        val content = obj.optString("content")
                        val id = obj.optInt("id", -1)
                        if (content.isNotEmpty() && id >= 0) {
                            map[content] = id
                        }
                    }
                }

                val clsId = map["<s>"] ?: map["[CLS]"] ?: 0
                val sepId = map["</s>"] ?: map["[SEP]"] ?: 2
                val unkId = map["<unk>"] ?: map["[UNK]"] ?: 3
                return LocalTokenizer(
                    tokenToId = map,
                    isSentencePiece = isSp,
                    clsId = clsId,
                    sepId = sepId,
                    unkId = unkId,
                    maxPieceLen = maxLen.coerceAtMost(32),
                )
            }
        }
    }
}
