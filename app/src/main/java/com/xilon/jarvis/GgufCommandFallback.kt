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
    private val ENCYCLOPEDIC_PREFIXES = listOf(
        "ce este ", "ce inseamna ", "cine a fost ", "cine este ", "cine e ",
        "cand a fost ", "unde se afla ", "care este capitala", "care e capitala",
        "care este diferenta", "care e diferenta", "de ce ", "explica",
        "povesteste", "scrie un eseu", "scrie o poezie", "scrie o poveste",
        "compune ", "tradu ", "rezuma ", "cum functioneaza",
    )

    private val PLACEHOLDER_REGEX = Regex("<[^>]+>|\\bHH:MM\\b", RegexOption.IGNORE_CASE)

    fun shouldAttemptCommandRescue(rawInput: String): Boolean {
        val clean = rawInput.trim()
        if (clean.length < 3 || clean.length > 140) return false
        val norm = LocalSovereignBrain.normalizeDiacritics(clean.lowercase(Locale.ROOT))
            .replace(Regex("[?!.,;:]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (norm.length < 3) return false
        if (norm.startsWith("intreaba documentele ")) return false
        if (ENCYCLOPEDIC_PREFIXES.any { norm.startsWith(it) }) return false
        return true
    }

    fun buildPrompt(rawInput: String): String {
        val escaped = rawInput.trim().replace('"', '\'').take(140)
        return """
Ești doar un supliment strict pentru comenzi Android când funcțiile fixe nu au recunoscut pronunția sau formularea colocvială.
Dacă utilizatorul vrea o acțiune pe telefon, răspunde PE O SINGURĂ LINIE EXACT cu:
CMD: <comandă>
Dacă este întrebare de cultură generală sau conversație liberă, răspunde EXACT cu:
CHAT

Comenzi permise (alege forma cea mai apropiată):
- pornește lanterna
- oprește lanterna
- volum 0-100 (ex: volum 50)
- volum mai tare
- volum mai încet
- play
- pause
- următoarea melodie
- melodia anterioară
- mod silențios
- mod vibrații
- mod sunet
- alarmă HH:MM (ex: alarmă 07:30)
- cronometru <secunde> (ex: cronometru 300)
- deschide <aplicație> (ex: deschide WhatsApp, deschide YouTube, deschide Chrome, deschide Camera, deschide Setări, deschide Wifi, deschide Bluetooth)
- pune <piesă/artist> pe Spotify
- pune <piesă/artist> pe YouTube
- pune muzică din telefon
- trimite mesaj lui <nume> spune-i că <text>
- trimite sms lui <nume> spune-i că <text>
- sună pe <nume>
- citește mesajele
- citește ecranul
- citește articolul
- captură de ecran
- înapoi
- acasă
- adaugă sarcină <titlu>
- memorează <cheie>=<valoare>
- caută în memorie <termen>
- activează modul șofat
- oprește modul șofat
- activează mod bluetooth
- oprește mod bluetooth
- unde ești
- măsoară pulsul

Comandă primită: "$escaped"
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
        if (lines.isEmpty()) return null

        val candidateLine = lines.firstOrNull { line ->
            val upper = line.uppercase(Locale.ROOT)
            upper.startsWith("CMD:") || upper.startsWith("COMANDA:") || upper.startsWith("COMANDĂ:")
        } ?: lines.first()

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
        return extracted
    }

    fun rescueCommandWithModel(
        model: NativeModel,
        rawInput: String,
        decodeThreads: Int,
        batchThreads: Int,
        contextSize: Int,
    ): String? {
        if (!shouldAttemptCommandRescue(rawInput)) return null
        val prevProgress = model.onProgress
        model.onProgress = null
        return try {
            val raw = model.generate(
                prompt = buildPrompt(rawInput),
                threads = decodeThreads.coerceIn(1, 8),
                context = minOf(contextSize.coerceIn(512, 4096), 1024),
                maxTokens = 44,
                history = emptyList(),
                batchThreads = batchThreads.coerceIn(1, 8),
            )
            if (model.isCancelled()) null else parseModelOutput(raw, rawInput)
        } catch (_: Exception) {
            null
        } catch (_: LinkageError) {
            null
        } finally {
            model.onProgress = prevProgress
        }
    }
}
