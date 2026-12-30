package com.xilon.jarvis

import java.io.File
import java.util.Locale

/**
 * Converts human-readable wake phrases (e.g. "Hey Jarvis, Jarvis") into Sherpa-ONNX KWS
 * keyword lines tokenized against the installed model's `tokens.txt` vocabulary.
 */
object SherpaKwsKeywords {
    const val DEFAULT_PHRASES = "HEY JARVIS, JARVIS"
    const val DEFAULT_SCORE_BOOST = 1.5f
    const val DEFAULT_THRESHOLD = 0.25f

    private const val SPIECE_PREFIX = "\u2581" // SentencePiece '▁'

    /** Builds default wake phrases for a custom assistant name (e.g. "Nova" -> "HEY NOVA, NOVA"). */
    fun defaultPhrasesForName(assistantName: String): String {
        val clean = assistantName.trim().ifBlank { "Jarvis" }
        val asciiUpper = LocalSovereignBrain.normalizeDiacritics(clean.lowercase(Locale.ROOT))
            .uppercase(Locale.ROOT)
        return "HEY $asciiUpper, $asciiUpper"
    }

    /** Splits comma or newline separated wake phrases cleanly. */
    fun parsePhrases(raw: String): List<String> = raw
        .split(',', '\n', ';')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()

    /** Loads all valid non-blank token symbols from a Sherpa-ONNX `tokens.txt` file. */
    fun loadTokenSet(tokensFile: File): Set<String> {
        if (!tokensFile.isFile) return emptySet()
        return tokensFile.useLines { lines ->
            lines.mapNotNull { line ->
                if (line.isEmpty() || line[0].isWhitespace()) return@mapNotNull null
                val trimmed = line.trim()
                if (trimmed.isEmpty()) return@mapNotNull null
                val token = trimmed.substringBefore(' ').substringBefore('\t')
                if (token.isEmpty() || token.startsWith("<")) null else token
            }.toHashSet()
        }
    }

    /**
     * Tokenizes a single human phrase (e.g. "Hey Nova" or "Ștefan") into Sherpa-ONNX KWS BPE/char tokens
     * using greedy longest-match against [tokens]. Automatically normalizes Romanian diacritics
     * when the model vocabulary is ASCII/English BPE.
     */
    fun tokenizePhrase(phrase: String, tokens: Set<String>): List<String>? {
        val clean = phrase.trim()
        if (clean.isEmpty() || tokens.isEmpty()) return null

        // If user already supplied raw Sherpa tokens (contains SentencePiece marker '▁'), keep them.
        if (clean.contains(SPIECE_PREFIX)) {
            val rawParts = clean.split(Regex("\\s+")).filter { it.isNotEmpty() }
            return if (rawParts.all { it in tokens }) rawParts else null
        }

        val usesSentencePiece = tokens.any { it.startsWith(SPIECE_PREFIX) }
        val uppercaseVocab = tokens.count { tok -> tok.any { it in 'A'..'Z' } } >=
            tokens.count { tok -> tok.any { it in 'a'..'z' } }
        val words = clean.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return null

        val result = mutableListOf<String>()
        for (rawWord in words) {
            val normalizedWord = LocalSovereignBrain.normalizeDiacritics(rawWord.lowercase(Locale.ROOT))
                .replace(Regex("[^a-z0-9']"), "")
            val rawClean = rawWord.replace(Regex("[^\\p{L}0-9']"), "")
            val candidates = listOf(rawClean, normalizedWord)
                .filter { it.isNotEmpty() }
                .distinct()
                .map { if (uppercaseVocab) it.uppercase(Locale.ROOT) else it.lowercase(Locale.ROOT) }

            var matched: List<String>? = null
            for (word in candidates) {
                val pieceTarget = if (usesSentencePiece) "$SPIECE_PREFIX$word" else word
                matched = greedySplit(pieceTarget, tokens) ?: greedySplit(word, tokens)
                if (matched != null) break
            }
            if (matched == null) return null
            result.addAll(matched)
        }
        return result.ifEmpty { null }
    }

    /**
     * Formats a display label safe for Sherpa-ONNX `keywords.txt` `@label` syntax.
     * Sherpa-ONNX C++ `EncodeKeywords` splits every line on whitespace, so spaces inside `@...`
     * would be parsed as unknown model tokens and trigger a fatal native `exit(-1)` crash.
     */
    fun sanitizeTagLabel(label: String): String = label
        .replace(Regex("[\\r\\n\\t]+"), " ")
        .replace(Regex("[:#@]"), "")
        .trim()
        .replace(Regex("\\s+"), "_")
        .ifBlank { "WAKE" }

    /**
     * Validates and sanitizes a pre-formatted Sherpa-ONNX keyword line against [tokens],
     * merging any whitespace after `@` into underscores and rejecting lines with unknown tokens.
     */
    fun sanitizePreformattedLine(rawLine: String, tokens: Set<String>): String? {
        val trimmed = rawLine.trim()
        if (trimmed.isEmpty() || trimmed.startsWith("#")) return null
        val atIdx = trimmed.indexOf('@')
        val beforeAt = if (atIdx >= 0) trimmed.substring(0, atIdx).trim() else trimmed
        val afterAt = if (atIdx >= 0) sanitizeTagLabel(trimmed.substring(atIdx + 1)) else null

        val parts = beforeAt.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null
        val modelTokens = mutableListOf<String>()
        val modifiers = mutableListOf<String>()
        for (part in parts) {
            when {
                part.startsWith(":") || part.startsWith("#") -> modifiers += part
                part in tokens -> modelTokens += part
                else -> return null
            }
        }
        if (modelTokens.isEmpty()) return null
        return buildList {
            addAll(modelTokens)
            addAll(modifiers)
            if (afterAt != null) add("@$afterAt")
        }.joinToString(" ")
    }

    /**
     * Generates the full Sherpa-ONNX `keywords.txt` content for [phrases] against [tokens],
     * appending `:scoreBoost #threshold @Safe_Display_Label` to each line.
     */
    fun buildKeywordsContent(
        phrases: List<String>,
        tokens: Set<String>,
        scoreBoost: Float = DEFAULT_SCORE_BOOST,
        threshold: Float = DEFAULT_THRESHOLD,
    ): String {
        val boostText = String.format(Locale.US, "%.2f", scoreBoost.coerceIn(0.5f, 4.0f))
        val thresholdText = String.format(Locale.US, "%.2f", threshold.coerceIn(0.05f, 0.95f))
        val lines = mutableListOf<String>()
        for (raw in phrases) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) continue
            // Allow advanced users to supply pre-formatted lines with '@' or ':'/'#', validated against tokens.
            if (trimmed.contains("@") || (trimmed.contains(":") && trimmed.contains("#"))) {
                sanitizePreformattedLine(trimmed, tokens)?.let { lines += it }
                continue
            }
            val tokenList = tokenizePhrase(trimmed, tokens) ?: continue
            val safeLabel = sanitizeTagLabel(trimmed)
            lines += "${tokenList.joinToString(" ")} :$boostText #$thresholdText @$safeLabel"
        }
        return lines.joinToString("\n")
    }

    /**
     * Writes a validated active `keywords.txt` file for Sherpa-ONNX `KeywordSpotter`.
     * Falls back to validated lines from [fallbackKeywordsFile] when custom phrases cannot be
     * tokenized against [tokensFile]. Never writes invalid tokens that would abort C++ JNI.
     */
    fun prepareKeywordsFile(
        outputFile: File,
        phrases: List<String>,
        tokensFile: File,
        fallbackKeywordsFile: File? = null,
        scoreBoost: Float = DEFAULT_SCORE_BOOST,
        threshold: Float = DEFAULT_THRESHOLD,
    ): File {
        val tokens = loadTokenSet(tokensFile)
        val generated = buildKeywordsContent(phrases, tokens, scoreBoost, threshold)
        if (generated.isNotBlank()) {
            outputFile.parentFile?.mkdirs()
            outputFile.writeText(generated + "\n", Charsets.UTF_8)
            return outputFile
        }
        if (fallbackKeywordsFile != null && fallbackKeywordsFile.isFile && fallbackKeywordsFile.length() > 0L) {
            val validatedFallback = fallbackKeywordsFile.useLines { lines ->
                lines.mapNotNull { sanitizePreformattedLine(it, tokens) }.toList()
            }
            if (validatedFallback.isNotEmpty()) {
                outputFile.parentFile?.mkdirs()
                outputFile.writeText(validatedFallback.joinToString("\n") + "\n", Charsets.UTF_8)
                return outputFile
            }
        }
        throw IllegalStateException(
            "Nu am putut mapa cuvintele de activare (${phrases.joinToString(", ")}) pe vocabularul din ${tokensFile.name}. " +
                "Folosește cuvinte în alfabet latin (ex: HEY JARVIS, JARVIS) sau importă un model KWS compatibil."
        )
    }

    private fun greedySplit(target: String, tokens: Set<String>): List<String>? {
        val pieces = mutableListOf<String>()
        var idx = 0
        while (idx < target.length) {
            var matchEnd = -1
            val maxLen = minOf(target.length - idx, 24)
            for (len in maxLen downTo 1) {
                val candidate = target.substring(idx, idx + len)
                if (candidate in tokens) {
                    matchEnd = idx + len
                    break
                }
            }
            if (matchEnd < 0) return null
            pieces += target.substring(idx, matchEnd)
            idx = matchEnd
        }
        return pieces
    }
}
