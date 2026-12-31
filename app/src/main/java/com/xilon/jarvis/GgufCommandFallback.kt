package com.xilon.jarvis

import java.util.Locale

/**
 * Thread-safe holder for the currently loaded local GGUF [NativeModel] so both foreground
 * (`JarvisController`) and background (`WakeWordForegroundService` -> `BackgroundCommandExecutor`)
 * can invoke GGUF as a secondary supplement when all deterministic/fixed commands miss.
 */
object NativeModelRegistry {
    @Volatile
    var activeModel: NativeModel? = null
        private set

    @Volatile
    var activePrefs: LlmPreferences = LlmPreferences()
        private set

    fun register(model: NativeModel?, prefs: LlmPreferences) {
        activeModel = model
        activePrefs = prefs
    }

    fun updatePrefs(prefs: LlmPreferences) {
        activePrefs = prefs
    }

    fun clearIfSame(model: NativeModel?) {
        if (model == null || activeModel === model) {
            activeModel = null
        }
    }
}

/**
 * GGUF Command Supplement Engine.
 *
 * Strictly secondary: NEVER runs before fixed/deterministic functions (`LocalSovereignBrain`,
 * `DeviceActions`, `MediaActions`, `PlatformControl`, `LocalScreen`, `VoiceMacroStore`, `LocalBridge`).
 * Activated ONLY when every fixed handler returns `null` (for example due to speech-recognition typos,
 * mispronunciations, slang, or incomplete phrasing) so the loaded GGUF model translates the utterance
 * into one canonical XILON command — or replies `CHAT` if it is a genuine conversational prompt.
 */
object GgufCommandFallback {
    private val NON_COMMAND_PREFIXES = listOf(
        "ce este ", "ce e ", "ce inseamna ", "ce s a ", "ce sa intamplat", "ce mai ", "ce parere",
        "cine a ", "cine este ", "cine e ", "cine castig", "cand a ", "cand e ", "cand este ",
        "unde se ", "unde e ", "unde este ", "care este ", "care e ", "care sunt ",
        "de ce ", "explica", "povesteste", "scrie ", "compune ", "tradu ", "rezuma ",
        "cum functioneaza", "cum e ", "cum a fost ", "cum pot ", "cum sa ", "cum se ",
        "spune mi ", "zi mi ", "da mi un ", "vreau sa stiu", "poti sa ", "stii ", "afla ",
        "stiri", "ultimele stiri", "noutati", "actualitati", "breaking", "vremea", "prognoza",
        "cum e vremea", "cat e cursul", "scorul", "rezultat", "cauta pe net", "cauta pe google",
        "cauta pe internet", "ajuta ma sa inteleg", "care i ", "cati ", "cate ",
    )

    private val PLACEHOLDER_REGEX = Regex("<[^>]+>|\\bHH:MM\\b", RegexOption.IGNORE_CASE)

    fun shouldAttemptCommandRescue(rawInput: String): Boolean {
        val clean = rawInput.trim()
        if (clean.length < 3 || clean.length > 96) return false
        if (clean.endsWith('?')) return false
        val wordCount = clean.split(Regex("\\s+")).count { it.isNotBlank() }
        if (wordCount > 11) return false
        val norm = LocalSovereignBrain.normalizeDiacritics(clean.lowercase(Locale.ROOT))
            .replace('-', ' ')
            .replace(Regex("[?!.,;:]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (norm.length < 3) return false
        if (norm.startsWith("intreaba documentele ")) return false
        if (norm.contains(" in lume") || norm.contains("stiri") || norm.contains("noutat") ||
            norm.contains("vreme") || norm.contains("prognoz") || norm.contains("actualitat")
        ) {
            return false
        }
        if (NON_COMMAND_PREFIXES.any { norm.startsWith(it) }) return false
        // Abstain by default. Short greetings, statements and questions are not commands.
        if (Regex("(^| )(nu|not|dont|don't|never)( |$)").containsMatchIn(norm)) return false
        return Regex("^(baga|pune|trezeste|porneste|opreste|aprinde|stinge|deschide|inchide|seteaza|schimba|da volumul|mareste|redu|start|stop|open|play|pause|set)( |$)").containsMatchIn(norm)
    }

    fun buildPrompt(rawInput: String): String {
        val escaped = rawInput.trim().replace('"', '\'').take(96)
        return """
Răspunde 1 linie: `CMD: <comandă>` sau `CHAT` (întrebare/conversație).
Comenzi: pornește/oprește lanterna | volum 0-100/tare/încet | play | pause | următoarea/anterioara melodie | mod silențios/vibrații/sunet | alarmă HH:MM | cronometru <sec> | deschide <app> | pune <x> pe Spotify/YouTube | pune muzică din telefon | trimite mesaj/sms lui <n> spune-i că <t> | sună pe <n> | citește mesajele/ecranul | captură de ecran | înapoi | acasă | adaugă sarcină <t> | memorează <k>=<v> | știri | vremea | măsoară pulsul.
Text: "$escaped"
Răspuns:
        """.trimIndent()
    }

    fun parseModelOutput(rawOutput: String, originalInput: String): String? {
        val lines = rawOutput
            .replace("```", "\n")
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .toList()
        if (lines.size != 1) return null

        val candidateLine = lines.single()

        val upperFirst = candidateLine.uppercase(Locale.ROOT)
        if (upperFirst == "CHAT" || upperFirst.startsWith("CHAT ") ||
            upperFirst.startsWith("CHAT:") || upperFirst.startsWith("CONVERSAT") ||
            upperFirst.startsWith("NU ESTE COMAND")
        ) {
            return null
        }

        val extracted = when {
            upperFirst.startsWith("CMD:") -> candidateLine.substringAfter(':')
            upperFirst.startsWith("COMANDA:") -> candidateLine.substringAfter(':')
            upperFirst.startsWith("COMANDĂ:") -> candidateLine.substringAfter(':')
            else -> return null
        }
            .trim()
            .trim('"', '„', '”', '\'', '«', '»', '`', '.')
            .replace(Regex("\\s+"), " ")
            .trim()

        if (extracted.length < 3 || extracted.length > 110) return null
        if (PLACEHOLDER_REGEX.containsMatchIn(extracted)) return null

        val extNorm = LocalSovereignBrain.normalizeDiacritics(extracted.lowercase(Locale.ROOT))
        val origNorm = LocalSovereignBrain.normalizeDiacritics(originalInput.trim().lowercase(Locale.ROOT))
        if (extNorm == origNorm) return null
        if (extNorm.startsWith("nu pot") || extNorm.startsWith("imi pare rau") ||
            extNorm.startsWith("nu inteleg") || extNorm == "chat" || extNorm == "none"
        ) {
            return null
        }
        if (!shouldAttemptCommandRescue(originalInput)) return null
        // Model output is untrusted. Only a narrow set of reversible local actions is eligible.
        if (!SAFE_RESCUE.matches(extNorm)) return null
        return extracted
    }

    private val SAFE_RESCUE = Regex(
        "^(porneste lanterna|opreste lanterna|volum (?:100|[0-9]{1,2}|tare|incet)|play|pause|urmatoarea melodie|anterioara melodie|mod (?:silentios|vibratii|sunet)|alarma (?:[01][0-9]|2[0-3]):[0-5][0-9]|pune [^;|\\r\\n]{1,65} pe (?:spotify|youtube)|deschide [\\p{L}\\p{N} ._-]{1,45})$"
    )

    fun rescueCommandWithModel(
        model: NativeModel,
        rawInput: String,
        decodeThreads: Int,
        batchThreads: Int,
        contextSize: Int,
        sessionId: Long = model.nextSessionId(),
        priority: InferencePriority = InferencePriority.TOOL,
    ): String? {
        if (!shouldAttemptCommandRescue(rawInput)) return null
        val sid = sessionId
        return try {
            val raw = model.generate(
                prompt = buildPrompt(rawInput),
                threads = decodeThreads.coerceIn(1, 8),
                context = minOf(contextSize.coerceIn(512, 4096), 1024),
                maxTokens = 32,
                history = emptyList(),
                batchThreads = batchThreads.coerceIn(1, 8),
                greedy = true,
                sessionId = sid,
                timeoutMs = 20_000L,
                priority = priority,
            )
            if (model.isSessionCancelled(sid)) null else parseModelOutput(raw, rawInput)
        } catch (_: Exception) {
            null
        } catch (_: LinkageError) {
            null
        }
    }
}
