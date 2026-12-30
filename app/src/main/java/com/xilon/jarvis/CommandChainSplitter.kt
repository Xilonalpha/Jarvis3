package com.xilon.jarvis

import java.util.Locale

/**
 * Deterministic Zero-GGUF Multi-Command Voice Chaining Splitter (< 1ms).
 *
 * Splits compound Romanian spoken instructions like:
 *   "pune Queen pe Spotify, dă volumul la 60, trimite mesaj lui Olivia că am pornit și pune cronometru 10 minute"
 * into clean sequential steps WITHOUT breaking natural conjunctions inside message bodies
 * (e.g. "trimite mesaj lui Olivia că vin cu pâine și lapte" stays intact as 1 command!).
 */
object CommandChainSplitter {
    private val ACTION_STARTERS = listOf(
        "pune", "da ", "da-", "seteaza", "trimite", "raspunde", "suna", "apeleaza",
        "aprinde", "stinge", "porneste", "opreste", "deschide", "inchide", "lanseaza",
        "activeaza", "dezactiveaza", "citeste", "scaneaza", "blocheaza", "fa ", "captura",
        "screenshot", "adauga", "noteaza", "tine minte", "retine", "navigheaza", "du-ma",
        "du ma", "volum", "cronometru", "alarma", "trezeste", "mod ", "modul ", "briefing",
        "diagnostic", "senzori", "baterie", "ora", "data", "ram", "stocare", "retea",
        "calculeaza", "cat face", "asculta", "pauza", "play", "pause", "next", "inapoi",
        "acasa", "notificari", "deruleaza", "apasa", "scrie", "filmeaza", "memoreaza",
        "paze", "pazeste", "unde esti", "gaseste", "cauta", "ha ", "pc ", "holograma",
    )

    private val CONNECTOR_REGEX = Regex(
        "\\s*(?:;\\s*|,\\s*(?:[șs]i\\s+)?(?:apoi|dup[aă]\\s+care|dup[aă]\\s+aia)?\\s*|\\s+(?:[șs]i\\s+apoi|apoi|dup[aă]\\s+care|dup[aă]\\s+aia)\\s+|\\s+[șs]i\\s+)",
        RegexOption.IGNORE_CASE,
    )

    fun split(rawInput: String): List<String> {
        val trimmed = rawInput.trim()
        if (trimmed.length < 6) return listOf(trimmed).filter { it.isNotEmpty() }

        val normLower = LocalSovereignBrain.normalizeDiacritics(trimmed.lowercase(Locale.ROOT))
        if (normLower.startsWith("cand spun ") ||
            normLower.startsWith("cand zic ") ||
            normLower.startsWith("creeaza macro") ||
            normLower.startsWith("adauga macro") ||
            normLower.startsWith("salveaza macro") ||
            normLower.startsWith("salveaza abilitate") ||
            normLower.startsWith("sarcina ")
        ) {
            return listOf(trimmed)
        }

        val matches = CONNECTOR_REGEX.findAll(trimmed).toList()
        if (matches.isEmpty()) return listOf(trimmed)

        val vocativeFillers = setOf(
            "jarvis", "hey jarvis", "hei jarvis", "ok jarvis", "alo jarvis",
            "xilon", "hey xilon", "hei xilon", "salut", "salut jarvis",
            "da", "nu", "te rog", "te rog frumos", "ok", "bine",
        )

        val segments = mutableListOf<String>()
        var cursor = 0

        for (match in matches) {
            val connectorText = match.value
            val isHardDelimiter = connectorText.contains(';') ||
                connectorText.contains("apoi", ignoreCase = true) ||
                connectorText.contains("dup", ignoreCase = true)

            val rightStart = match.range.last + 1
            if (rightStart >= trimmed.length) continue
            val rightPreview = trimmed.substring(rightStart).trim()
            val leftChunk = trimmed.substring(cursor, match.range.first).trim()

            val leftNorm = LocalSovereignBrain.normalizeDiacritics(leftChunk.lowercase(Locale.ROOT)).trim(',', ' ')
            if (leftNorm in vocativeFillers) {
                continue
            }

            val rightNorm = LocalSovereignBrain.normalizeDiacritics(rightPreview.lowercase(Locale.ROOT))
            if (rightNorm.startsWith("jumatate") || rightNorm.startsWith("un sfert") || Regex("^\\d").containsMatchIn(rightNorm)) {
                continue
            }

            if (rightNorm.startsWith("spune") || rightNorm.startsWith("zi-i") || rightNorm.startsWith("zi i")) {
                continue
            }

            // Keep "deschide youtube și pune/redă/caută ..." or "caută Queen pe youtube și dă play" together as one PlayMusic command!
            val leftOpensMediaApp = leftNorm in setOf("deschide youtube", "deschide youtube music", "deschide yt", "deschide spotify")
            val rightPlaysMedia = rightNorm.startsWith("pune") || rightNorm.startsWith("reda") ||
                rightNorm.startsWith("cauta") || rightNorm.startsWith("baga") ||
                rightNorm.startsWith("da play") || rightNorm.startsWith("porneste") || rightNorm.startsWith("asculta")
            if (leftOpensMediaApp && rightPlaysMedia) {
                continue
            }
            val leftMentionsMediaApp = leftNorm.contains("youtube") || leftNorm.contains("spotify") ||
                Regex("\\byt\\b").containsMatchIn(leftNorm)
            val rightIsJustPlay = rightNorm in setOf("da play", "reda", "play", "porneste", "da drumul")
            if (leftMentionsMediaApp && rightIsJustPlay) {
                continue
            }

            val rightStartsAction = startsWithActionStarter(rightNorm)
            if (leftChunk.length >= 2 && (isHardDelimiter || rightStartsAction)) {
                segments.add(leftChunk)
                cursor = rightStart
            }
        }

        val tail = trimmed.substring(cursor).trim()
        if (tail.isNotEmpty()) segments.add(tail)

        return if (segments.isEmpty()) listOf(trimmed) else segments
    }

    private fun startsWithActionStarter(normClause: String): Boolean {
        return ACTION_STARTERS.any { starter ->
            if (starter.endsWith(" ") || starter.endsWith("-")) {
                normClause.startsWith(starter)
            } else {
                normClause == starter ||
                    normClause.startsWith("$starter ") ||
                    normClause.startsWith("$starter-")
            }
        }
    }
}
