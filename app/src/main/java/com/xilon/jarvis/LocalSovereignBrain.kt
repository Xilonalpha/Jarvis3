package com.xilon.jarvis

import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

enum class TacticalRoutine(
    val id: String,
    val title: String,
    val subtitle: String,
) {
    BRIEFING("briefing", "Briefing Tactic", "Raport complet: oră, baterie, senzori, memorie și sarcini"),
    FOCUS("focus", "Mod Focus 25m", "Pauză media, cronometru Pomodoro 25 min și profil silențios"),
    NIGHT("night", "Mod Noapte", "Volum redus 15%, voce calmă Cove, lanternă oprită și rezumat"),
    DIAGNOSTIC("diagnostic", "Diagnostic Sistem", "Verificare completă RAM, stocare, termic, rețea și senzori"),
}

sealed interface SovereignIntent {
    data class DirectReply(val text: String) : SovereignIntent
    data class DispatchCommand(val command: String) : SovereignIntent
    data class RunRoutine(val routine: TacticalRoutine) : SovereignIntent
    data class AddTask(val title: String) : SovereignIntent
    data class CompleteTask(val query: String) : SovereignIntent
    data object ReadTasks : SovereignIntent
    data class RememberFact(val key: String, val value: String) : SovereignIntent
    data class SearchMemoryAndDocs(val query: String) : SovereignIntent
    data object ReadSensors : SovereignIntent
    data object ToggleFlashlightOn : SovereignIntent
    data object ToggleFlashlightOff : SovereignIntent
    data class SendWhatsApp(val recipient: String, val message: String) : SovereignIntent
    data class SendGmail(val recipient: String, val subject: String, val body: String) : SovereignIntent
    data class SendSms(val recipient: String, val message: String) : SovereignIntent
    data class CallContact(val recipient: String) : SovereignIntent
    data class PlayMusic(val query: String, val source: MusicSource) : SovereignIntent
    data class ReplyToMessage(val recipient: String?, val message: String) : SovereignIntent
    data class ReadIncomingMessages(val senderFilter: String? = null) : SovereignIntent
    data object FindMyPhone : SovereignIntent
    data object StopAlert : SovereignIntent
    data class SetSentryMode(val enabled: Boolean) : SovereignIntent
    data class SetDrivingMode(val enabled: Boolean) : SovereignIntent
    data class SetBluetoothAutoMode(val enabled: Boolean) : SovereignIntent
    data class ReadScreenArticle(val scrollNext: Boolean) : SovereignIntent
    data class OpenVisionScanner(val qrMode: Boolean, val autoSaveRag: Boolean) : SovereignIntent
    data object OpenBiometricScanner : SovereignIntent
    data class CreateVoiceMacro(val trigger: String, val steps: List<String>) : SovereignIntent
    data class DeleteVoiceMacro(val trigger: String) : SovereignIntent
    data object ListVoiceMacros : SovereignIntent
    data class SetAssistantName(val name: String) : SovereignIntent
    data class FetchLiveNews(val category: NewsCategory = NewsCategory.WORLD, val query: String? = null) : SovereignIntent
    data class FetchWeather(val city: String? = null) : SovereignIntent
    data class SearchLiveWeb(val query: String) : SovereignIntent
}

/**
 * 100% Local Zero-Cloud Romanian & English Natural-Language Intent & Conversational Brain.
 * Understands natural spoken phrasing instantly (<5ms) WITHOUT requiring a GGUF model:
 * greetings fast-path, WhatsApp, Gmail, SMS, Calls, Music (Phone / YouTube / Spotify),
 * Android system controls, sensors, routines, math, conversions, tasks, and local memory.
 */
object LocalSovereignBrain {
    private val ALARM_TIME_REGEX = Regex("(\\d{1,2})\\s*(?::|și|si|h|ora)?\\s*(\\d{2})?")
    private val TIMER_REGEX = Regex("(\\d+)\\s*(ore|oră|ora|minute|minut|min|secunde|secundă|secunda|sec)")
    private val UNIT_CONVERSION_REGEX = Regex(
        "(\\d+(?:[.,]\\d+)?)\\s*(km|kilometri|mile|mi|celsius|°c|c|fahrenheit|°f|f|kg|kilograme|lb|livre|cm|inch|inci|m|metri|ft|picioare)\\s+(?:in|în|la|to)\\s+(km|kilometri|mile|mi|celsius|°c|c|fahrenheit|°f|f|kg|kilograme|lb|livre|cm|inch|inci|m|metri|ft|picioare)",
        RegexOption.IGNORE_CASE,
    )
    private val PERCENT_OF_REGEX = Regex(
        "(\\d+(?:[.,]\\d+)?)\\s*(?:%|la\\s+sută|la\\s+suta|procent|procente)\\s+din\\s+(\\d+(?:[.,]\\d+)?)",
        RegexOption.IGNORE_CASE,
    )
    private val PUNCT_CLEAN_REGEX = Regex("[?!.,;:]+")
    private val MULTI_SPACE_REGEX = Regex("\\s+")
    private val EMAIL_REGEX = Regex("[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}")

    fun interpretNaturalCommand(
        rawInput: String,
        assistantName: String = LlmPreferences.DEFAULT_ASSISTANT_NAME,
    ): SovereignIntent? {
        val raw = rawInput.trim()
        if (raw.isEmpty()) return null
        val lower = raw.lowercase(Locale.ROOT)
        val norm = normalizeDiacritics(lower)
        val cleanNorm = norm.replace(PUNCT_CLEAN_REGEX, " ").replace(MULTI_SPACE_REGEX, " ").trim()

        // 0. Instant Small-Talk & Greeting Fast-Path (< 5ms even when local GGUF is loaded!)
        fastSmallTalkReply(cleanNorm, assistantName)?.let { return SovereignIntent.DirectReply(it) }

        // 0.25 Custom Assistant Name ("schimbă-ți numele în Nova", "de acum te cheamă Alex")
        parseRenameAssistantIntent(raw, norm)?.let { return it }

        // 0.5 Custom Voice Macros ("când spun plec de acasă, pune Spotify și activează modul șofat")
        // Checked early so nested commands inside a macro definition aren't hijacked as single intents.
        parseVoiceMacroIntent(raw, norm)?.let { return it }

        // 0.6 Acoustic Phone Finder, Accelerometer Sentry Mode, Proactive Driving Mode, Audiobook Reader & Offline Vision
        parseSiriKillerIntent(norm)?.let { return it }

        // 0.7 Live World News, Weather & Web Lookup (zero-API-key, works with or without GGUF!)
        parseLiveWorldIntent(raw, norm)?.let { return it }

        // 0.8 Negation Safety Guard: never execute actions when the user explicitly says "nu deschide...", "nu pune...", etc.
        if (isNegatedDeviceCommand(cleanNorm)) return null

        // 1. Tactical Routines
        if (norm.contains("briefing") || norm.contains("raport matinal") || norm.contains("raport complet") || norm.contains("raport zilnic")) {
            return SovereignIntent.RunRoutine(TacticalRoutine.BRIEFING)
        }
        if (norm.contains("mod focus") || norm.contains("modul focus") || norm.contains("pomodoro") || norm.contains("incep sa lucrez")) {
            return SovereignIntent.RunRoutine(TacticalRoutine.FOCUS)
        }
        if (norm.contains("mod noapte") || norm.contains("modul noapte") || norm.contains("noapte buna")) {
            return SovereignIntent.RunRoutine(TacticalRoutine.NIGHT)
        }
        if (norm.contains("diagnostic") || norm.contains("verifica sistemul") || norm.contains("starea sistemului")) {
            return SovereignIntent.RunRoutine(TacticalRoutine.DIAGNOSTIC)
        }

        // 1.5 Lockscreen Direct Reply & Read Incoming Messages (NotificationListenerService)
        parseDirectReplyIntent(raw, norm)?.let { return it }
        parseReadMessagesIntent(raw, norm)?.let { return it }

        // 2. Gmail / Email Compose & Send (zero-GGUF)
        parseGmailIntent(raw, norm)?.let { return it }

        // 3. WhatsApp & SMS by Contact Name (zero-GGUF)
        parseMessagingIntent(raw, norm)?.let { return it }

        // 4. Phone Call by Contact Name or Number (zero-GGUF)
        parseCallIntent(raw, norm)?.let { return it }

        // 5. Music Control: Local Phone + YouTube + YouTube Music + Spotify (zero-GGUF)
        parseMusicIntent(raw, norm)?.let { return it }

        // 6. Hardware Sensors (Light, Compass, Barometer, Battery Temp) — explicit device queries only
        if (norm == "senzori" || norm.contains("citeste senzorii") || norm.contains("senzorii telefonului") ||
            norm.contains("stare senzori") || norm.contains("busola") || norm.contains("incotro e nord") ||
            norm.contains("cata lumina e") || norm.contains("lumina ambientala") ||
            norm.contains("presiunea de aici") || norm.contains("presiunea acum") ||
            norm.contains("altitudinea mea") || norm.contains("la ce altitudine sunt") ||
            norm.contains("temperatura bateriei")
        ) {
            return SovereignIntent.ReadSensors
        }

        // 7. Natural Flashlight phrases
        if ((norm.contains("aprinde") || norm.contains("porneste") || norm.contains("fa lumina") || norm.contains("activeaza")) &&
            (norm.contains("lanterna") || norm.contains("lumina") || norm.contains("blitz"))
        ) {
            return SovereignIntent.ToggleFlashlightOn
        }
        if ((norm.contains("stinge") || norm.contains("opreste") || norm.contains("inchide")) &&
            (norm.contains("lanterna") || norm.contains("lumina") || norm.contains("blitz"))
        ) {
            return SovereignIntent.ToggleFlashlightOff
        }

        // 8. Natural Time & Date
        if (norm.contains("cat e ceasul") || norm.contains("ce ora e") || norm.contains("ce ora este") || norm.contains("spune-mi ora") || norm.contains("spune mi ora")) {
            val cal = Calendar.getInstance()
            val h = cal.get(Calendar.HOUR_OF_DAY)
            val m = cal.get(Calendar.MINUTE)
            val minText = if (m == 0) "fix" else "și $m ${if (m == 1) "minut" else "minute"}"
            return SovereignIntent.DirectReply("Este ora $h $minText.")
        }
        if (norm.contains("ce data e") || norm.contains("ce data este") || norm.contains("ce zi e") || norm.contains("ce zi este")) {
            val formatted = SimpleDateFormat("EEEE, d MMMM yyyy", Locale("ro", "RO")).format(Date())
            return SovereignIntent.DirectReply("Astăzi este $formatted.")
        }

        // 9. Natural Battery / RAM / Storage / Network
        if (norm.contains("cata baterie") || norm.contains("nivel baterie") || norm.contains("mai am baterie") || norm.contains("stare baterie")) {
            return SovereignIntent.DispatchCommand("baterie")
        }
        if (norm.contains("cat ram") || norm.contains("memorie ram") || norm.contains("memorie libera")) {
            return SovereignIntent.DispatchCommand("ram")
        }
        if (norm.contains("cat spatiu") || norm.contains("stocare libera")) {
            return SovereignIntent.DispatchCommand("stocare")
        }
        if (norm.contains("am internet") || norm.contains("stare retea") || norm.contains("sunt conectat la wifi")) {
            return SovereignIntent.DispatchCommand("rețea")
        }

        // 10. Natural Alarms & Timers
        if (norm.contains("alarma") || norm.contains("trezeste-ma") || norm.contains("trezeste ma")) {
            val match = ALARM_TIME_REGEX.find(norm)
            if (match != null) {
                val h = match.groupValues[1].toIntOrNull()?.coerceIn(0, 23) ?: 7
                val rawMin = match.groupValues[2]
                val m = when {
                    rawMin.isNotEmpty() -> rawMin.toIntOrNull()?.coerceIn(0, 59) ?: 0
                    norm.contains("jumatate") || norm.contains("juma") -> 30
                    norm.contains("un sfert") -> 15
                    else -> 0
                }
                return SovereignIntent.DispatchCommand(String.format(Locale.US, "alarmă %02d:%02d", h, m))
            }
        }
        if (norm.contains("cronometru") || norm.contains("timer") || norm.contains("numara invers")) {
            val match = TIMER_REGEX.find(norm)
            if (match != null) {
                val amount = match.groupValues[1].toIntOrNull() ?: 60
                val unit = match.groupValues[2]
                val seconds = when {
                    unit.startsWith("or") -> amount * 3600
                    unit.startsWith("min") -> amount * 60
                    else -> amount
                }
                return SovereignIntent.DispatchCommand("cronometru $seconds")
            }
        }

        // 11. Voice Task & Note Vault
        val addTaskPrefixes = listOf(
            "adauga sarcina ", "adaugă sarcină ", "adauga o sarcina ", "adaugă o sarcină ",
            "noteaza ", "notează ", "noteaza-mi ", "notează-mi ", "pune pe lista ", "pune pe listă ",
            "nu uita sa ", "nu uita să ",
        )
        for (prefix in addTaskPrefixes) {
            if (lower.startsWith(prefix)) {
                val content = raw.substring(prefix.length).trim()
                if (content.isNotEmpty()) return SovereignIntent.AddTask(content)
            }
        }
        if (norm.contains("ce sarcini am") || norm.contains("lista de sarcini") || norm.contains("ce am pe lista") || norm.contains("notitele mele") || norm == "sarcini") {
            return SovereignIntent.ReadTasks
        }
        val completeTaskPrefixes = listOf("am terminat ", "bifeaza ", "bifează ", "finalizeaza ", "finalizează ")
        for (prefix in completeTaskPrefixes) {
            if (lower.startsWith(prefix)) {
                val q = raw.substring(prefix.length).trim()
                if (q.isNotEmpty()) return SovereignIntent.CompleteTask(q)
            }
        }

        // 12. Natural Memory ("ține minte că X este Y")
        val rememberPrefixes = listOf("tine minte ca ", "ține minte că ", "retine ca ", "reține că ", "tine minte ", "ține minte ")
        for (prefix in rememberPrefixes) {
            if (lower.startsWith(prefix)) {
                val body = raw.substring(prefix.length).trim()
                if (body.isNotEmpty()) {
                    val splitters = listOf(" este ", " e ", " = ", " la ")
                    val found = splitters.firstOrNull { body.contains(it, ignoreCase = true) }
                    return if (found != null) {
                        val idx = body.indexOf(found, ignoreCase = true)
                        val k = body.substring(0, idx).trim().take(48)
                        val v = body.substring(idx + found.length).trim()
                        if (k.isNotEmpty() && v.isNotEmpty()) {
                            SovereignIntent.RememberFact(k, v)
                        } else {
                            SovereignIntent.RememberFact("notă_${System.currentTimeMillis() % 1000}", body)
                        }
                    } else {
                        SovereignIntent.RememberFact("notă_${System.currentTimeMillis() % 1000}", body)
                    }
                }
            }
        }
        // Only hijack explicit personal-memory queries — NEVER general knowledge like "ce știi despre Italia?" or "care este..."
        val recallPrefixes = listOf(
            "ce ti-am zis despre ", "ce ți-am zis despre ",
            "ce am salvat despre ", "ce am notat despre ",
            "ce am in memorie despre ", "ce am în memorie despre ",
            "cauta in memorie ", "caută în memorie ",
            "cauta in documente ", "caută în documente ",
            "unde am pus ", "unde am salvat ",
        )
        for (prefix in recallPrefixes) {
            if (lower.startsWith(prefix)) {
                val topic = raw.substring(prefix.length).trim('?', ' ', '.')
                if (topic.length >= 2) return SovereignIntent.SearchMemoryAndDocs(topic)
            }
        }

        // 13. Full Android System Controls (zero-GGUF)
        if (norm.contains("captura de ecran") || norm.contains("screenshot") || norm.contains("poza la ecran")) {
            return SovereignIntent.DispatchCommand("captură de ecran")
        }
        if (norm.contains("blocheaza ecranul") || norm.contains("blocheaza telefonul") || norm.contains("inchide ecranul")) {
            return SovereignIntent.DispatchCommand("blochează ecranul")
        }
        if (norm.contains("fa o poza") || norm.contains("fa o fotografie") || norm == "camera" || norm == "deschide camera") {
            return SovereignIntent.DispatchCommand("fă o poză")
        }
        if (norm.contains("filmeaza") || norm.contains("porneste video") || norm.contains("fa un video")) {
            return SovereignIntent.DispatchCommand("filmează")
        }
        if (norm.contains("deschide galeria") || norm.contains("deschide pozele") || norm.contains("arata pozele")) {
            return SovereignIntent.DispatchCommand("deschide galeria")
        }
        if (norm.contains("mod silentios") || norm.contains("pune pe silentios") || norm.contains("pe silentios")) {
            return SovereignIntent.DispatchCommand("mod silențios")
        }
        if (norm.contains("mod vibratii") || norm.contains("pune pe vibratii") || norm.contains("pe vibratii")) {
            return SovereignIntent.DispatchCommand("mod vibrații")
        }
        if (norm.contains("mod sunet") || norm.contains("scoate de pe silentios") || norm.contains("porneste soneria")) {
            return SovereignIntent.DispatchCommand("mod sunet")
        }
        val dictatePrefixes = listOf("scrie pe ecran ", "tasteaza ", "tastează ", "dicteaza ", "dictează ")
        val matchedDictate = dictatePrefixes.firstOrNull { norm.startsWith(normalizeDiacritics(it)) }
        if (matchedDictate != null) {
            val text = raw.substring(matchedDictate.length).trim()
            if (text.isNotEmpty()) return SovereignIntent.DispatchCommand("scrie pe ecran $text")
        }

        // 14. Natural Media / Volume / App launch / Navigation
        val systemOpenKeywords = listOf(
            "wifi", "bluetooth", "setari", "baterie", "locatie", "afisaj", "ecran",
            "sunet", "mod avion", "avion", "camera", "galeria", "poze", "aplicatii",
        )
        if (norm.startsWith("deschide ") && systemOpenKeywords.none { norm.contains(it) }) {
            return SovereignIntent.DispatchCommand("lansează ${raw.substringAfter(" ").trim()}")
        }
        if (norm.contains("pune pauza") || norm.contains("opreste muzica") || norm == "pauza") {
            return SovereignIntent.DispatchCommand("pause")
        }
        if (norm.contains("continua muzica") || norm.contains("da play")) {
            return SovereignIntent.DispatchCommand("play")
        }
        if (norm.contains("piesa urmatoare") || norm.contains("melodia urmatoare") || norm.contains("schimba melodia") || norm == "next") {
            return SovereignIntent.DispatchCommand("următoarea melodie")
        }
        if (norm.contains("piesa anterioara") || norm.contains("melodia anterioara")) {
            return SovereignIntent.DispatchCommand("melodia anterioară")
        }
        if (norm.contains("da volumul la ") || norm.contains("seteaza volumul la ") || norm.contains("volumul la ")) {
            val pct = Regex("\\d+").find(norm)?.value
            if (pct != null) return SovereignIntent.DispatchCommand("volum $pct")
        }
        if (norm.contains("da mai tare") || norm == "mai tare" || norm.contains("creste volumul") || norm.contains("mareste volumul")) {
            return SovereignIntent.DispatchCommand("volum mai tare")
        }
        if (norm.contains("da mai incet") || norm == "mai incet" || norm.contains("scade volumul") || norm.contains("micsoreaza volumul")) {
            return SovereignIntent.DispatchCommand("volum mai încet")
        }
        if (norm.contains("volum maxim") || norm.contains("da la maxim")) {
            return SovereignIntent.DispatchCommand("volum 100")
        }
        if (norm.contains("da pe mut") || norm.contains("fara sunet")) {
            return SovereignIntent.DispatchCommand("volum 0")
        }
        if (norm.startsWith("navigheaza spre ") || norm.startsWith("navigheaza la ") || norm.startsWith("du-ma la ") || norm.startsWith("du ma la ")) {
            val dest = raw.substringAfter(" la ", missingDelimiterValue = raw.substringAfter(" spre ", "")).trim()
            if (dest.isNotEmpty()) return SovereignIntent.DispatchCommand("navighează $dest")
        }

        // 15. Natural Unit Conversions (100% local)
        val unitMatch = UNIT_CONVERSION_REGEX.find(raw)
        if (unitMatch != null) {
            val value = unitMatch.groupValues[1].replace(',', '.').toDoubleOrNull()
            if (value != null) {
                val from = unitMatch.groupValues[2].lowercase(Locale.ROOT)
                val to = unitMatch.groupValues[3].lowercase(Locale.ROOT)
                convertUnit(value, from, to)?.let { return SovereignIntent.DirectReply(it) }
            }
        }

        // 16. Spoken Percentage & Natural Romanian Math ("cât face 15% din 400", "cât face 24 ori 7")
        val pctMatch = PERCENT_OF_REGEX.find(raw)
        if (pctMatch != null) {
            val p = pctMatch.groupValues[1].replace(',', '.').toDoubleOrNull()
            val total = pctMatch.groupValues[2].replace(',', '.').toDoubleOrNull()
            if (p != null && total != null) {
                val result = (p / 100.0) * total
                return SovereignIntent.DirectReply("${formatNum(p)} la sută din ${formatNum(total)} este ${formatNum(result)}.")
            }
        }
        if (norm.startsWith("cat face ") || norm.startsWith("cat e ") || norm.startsWith("cat este ")) {
            val mathCandidate = raw.substringAfter("face ", missingDelimiterValue = raw.substringAfter("e ", "")).trim('?', ' ')
            parseSpokenMath(mathCandidate)?.let { expr ->
                runCatching { LocalCalculator.evaluate(expr) }.getOrNull()?.let { res ->
                    return SovereignIntent.DirectReply("$mathCandidate face $res.")
                }
            }
        }

        return null
    }

    /**
     * Sub-5ms conversational fast-path for greetings, readiness checks, and simple small talk.
     * Prevents simple phrases like "salut ce faci" from waiting 15–40s on CPU GGUF inference!
     */
    private fun fastSmallTalkReply(cleanNorm: String, assistantName: String): String? {
        if (cleanNorm.isEmpty()) return null
        val words = cleanNorm.split(' ').filter { it.isNotEmpty() }
        if (words.size > 8) return null

        val cleanName = LlmPreferences.sanitizeAssistantName(assistantName)
        val normName = normalizeDiacritics(cleanName.lowercase(Locale.ROOT))
        val nameRegex = Regex("\\b(?:${Regex.escape(normName)}|xilon)\\b")

        val strippedName = cleanNorm
            .replace(Regex("\\b(hey|hei|hi|hello|alo|ok)\\b"), "")
            .replace(nameRegex, "")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()

        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val timeGreeting = when {
            hour < 12 -> "Bună dimineața"
            hour < 18 -> "Bună ziua"
            else -> "Bună seara"
        }

        // Pure wake / name check: "<name>", "hey <name>", "xilon"
        if (strippedName.isEmpty() && (cleanNorm.contains(normName) || cleanNorm.contains("xilon"))) {
            return "Da, sunt $cleanName, te aud! Cu ce te ajut?"
        }

        // Presence / audio checks (great for room-to-room shout tests!)
        if (strippedName in setOf("esti acolo", "ma auzi", "esti pe faza") ||
            cleanNorm in setOf("alo", "alo $normName", "$normName ma auzi", "$normName esti acolo", "ma auzi $normName")
        ) {
            return "Da, sunt $cleanName și te aud clar! Spune-mi ce vrei să fac."
        }

        // Greeting + how are you ("salut ce faci", "buna nova ce mai faci", "salut cum esti")
        val hasGreeting = cleanNorm.startsWith("salut") || cleanNorm.startsWith("buna") ||
            cleanNorm.startsWith("neata") || cleanNorm.startsWith("servus") ||
            cleanNorm.startsWith("ciao") || cleanNorm.startsWith("hey") ||
            cleanNorm.startsWith("hei") || cleanNorm.startsWith("hello") || cleanNorm.startsWith("hi ")
        val hasHowAreYou = cleanNorm.contains("ce faci") || cleanNorm.contains("ce mai faci") ||
            cleanNorm.contains("cum esti") || cleanNorm.contains("cum o duci") ||
            cleanNorm.contains("totul bine")

        if (hasGreeting && hasHowAreYou) {
            return "$timeGreeting! Sunt $cleanName, toate sistemele locale sunt active și gata instant. Cu ce te ajut?"
        }

        // Pure greetings without follow-up question
        val pureGreetingOnly = strippedName in setOf(
            "salut", "salutare", "buna", "buna dimineata", "buna ziua", "buna seara",
            "neata", "servus", "ciao", "noroc", "te salut",
        )
        if (pureGreetingOnly) {
            return "$timeGreeting! Sunt $cleanName, te ascult."
        }

        // Pure "ce faci" / "cum esti"
        if (strippedName in setOf("ce faci", "ce mai faci", "cum esti", "cum o duci", "esti bine")) {
            return "Sunt $cleanName, în formă maximă, 100% local și rapid. Ce facem azi?"
        }

        // Thanks
        if (strippedName in setOf("multumesc", "multumesc frumos", "mersi", "mersi frumos", "ms", "thank you", "thanks")) {
            return "Cu mare plăcere! Doar strigă $cleanName oricând ai nevoie."
        }

        // Goodbye
        if (strippedName in setOf("pa", "la revedere", "ne auzim", "o zi buna", "bye")) {
            return "Pe curând! Când ai nevoie de mine, strigă $cleanName."
        }

        // Identity / capabilities / quick joke
        if (strippedName in setOf("cine esti", "cine esti tu", "cum te cheama", "care e numele tau", "care este numele tau", "ce esti")) {
            return "Sunt $cleanName, asistentul tău vocal 100% local. Controlez Android, muzica, WhatsApp, Gmail, apeluri, senzori și pot rula modele AI GGUF offline."
        }
        if (strippedName in setOf("ce poti face", "ce stii sa faci", "cu ce ma poti ajuta")) {
            return "Sunt $cleanName. Pot pune muzică din telefon, YouTube sau Spotify, pot trimite mesaje pe WhatsApp și Gmail, pot suna contacte, pot regla volumul, camera, lanterna, alarmele, captura de ecran și senzorii, iar cu un model GGUF port conversații complete offline."
        }
        if (cleanNorm.contains("spune o gluma") || cleanNorm.contains("zi o gluma") || cleanNorm == "o gluma") {
            val jokes = listOf(
                "De ce preferă un AI local telefonul tău în locul cloud-ului? Pentru că aici $cleanName răspunde instant și nu plătește chirie pe server.",
                "Un utilizator îl strigă pe $cleanName din baie: pune muzică! $cleanName răspunde: am pus muzică, dar să nu cânți mai tare decât boxa.",
                "Care e diferența dintre Wi-Fi și $cleanName? $cleanName îți răspunde și când pică netul.",
            )
            return jokes[(System.currentTimeMillis() % jokes.size).toInt()]
        }

        return null
    }

    /**
     * Parses natural Romanian & English requests for live world news, Romania news, topic updates,
     * weather forecasts, and quick web lookups (zero-API-key HTTPS feeds).
     */
    private fun parseLiveWorldIntent(raw: String, norm: String): SovereignIntent? {
        val cleanNorm = norm.replace('-', ' ').replace(PUNCT_CLEAN_REGEX, " ").replace(MULTI_SPACE_REGEX, " ").trim()

        // 1. Weather ("vremea", "cum e vremea în Cluj", "prognoza meteo pentru Iași")
        val asksWeather = cleanNorm == "vremea" || cleanNorm == "meteo" ||
            cleanNorm.contains("cum e vremea") || cleanNorm.contains("cum este vremea") ||
            cleanNorm.contains("prognoza meteo") || cleanNorm.contains("vremea in ") ||
            cleanNorm.contains("vremea la ") || cleanNorm.contains("cum e afara") ||
            cleanNorm.contains("ploua azi") || cleanNorm.contains("cat grade") ||
            cleanNorm.contains("cate grade")
        if (asksWeather) {
            val cityMatch = Regex(
                "(?:vremea|meteo|afara|afară|temperatura|temperatură|grade|prognoza|prognoză)(?:\\s+meteo)?\\s+(?:[iî]n|la|din|pentru)\\s+([\\p{L}][\\p{L}\\s-]{1,30})",
                RegexOption.IGNORE_CASE,
            ).find(raw)
            val city = cityMatch?.groupValues?.getOrNull(1)
                ?.replace(Regex("\\s+(?:azi|astazi|astăzi|acum|maine|mâine).*$", RegexOption.IGNORE_CASE), "")
                ?.trim('?', '.', '!', ',', ' ')
                ?.takeIf { it.length >= 2 }
            return SovereignIntent.FetchWeather(city)
        }

        // 2. Explicit web search ("caută pe internet ...", "caută pe google ...", "caută pe net ...", "află despre ...")
        val webPrefixes = listOf(
            "cauta pe internet ", "caută pe internet ",
            "cauta pe google ", "caută pe google ",
            "cauta pe net ", "caută pe net ",
            "cauta pe web ", "caută pe web ",
            "afla despre ", "află despre ",
            "ce e nou despre ", "ce mai e nou despre ",
        )
        for (prefix in webPrefixes) {
            val normPref = normalizeDiacritics(prefix)
            if (norm.startsWith(normPref) && raw.length > prefix.length + 1) {
                val q = raw.substring(prefix.length).trim('?', '.', '!', ' ', ',')
                if (q.length >= 2) return SovereignIntent.SearchLiveWeb(q)
            }
        }

        // 3. World & topic news ("ce s-a întâmplat în lume", "știri", "ultimele știri", "noutăți", "știri despre AI")
        val hasNewsKeyword = cleanNorm.contains("stiri") || cleanNorm.contains("noutati") ||
            cleanNorm.contains("noutatile") || cleanNorm.contains("actualitati") ||
            cleanNorm.contains("breaking news") || cleanNorm.contains("ultima ora") ||
            cleanNorm.contains("ce s a intamplat") || cleanNorm.contains("ce sa intamplat") ||
            cleanNorm.contains("ce se intampla in lume") || cleanNorm.contains("ce se mai intampla") ||
            cleanNorm.contains("ce mai e nou") || cleanNorm.contains("ce e nou in lume") ||
            cleanNorm.contains("ce e nou azi") || cleanNorm.contains("ce mai nou") ||
            cleanNorm.contains("evenimente din lume") || cleanNorm.contains("evenimentele zilei")
        if (!hasNewsKeyword) return null

        // If user asks for news ABOUT a specific topic ("știri despre Tesla", "noutăți despre OpenAI")
        val aboutMatch = Regex(
            "(?:stiri|știri|noutati|noutăți|ultimele\\s+stiri|ultimele\\s+știri|actualitati|actualități)\\s+(?:despre|cu|legate\\s+de)\\s+(.+)",
            RegexOption.IGNORE_CASE,
        ).find(raw)
        if (aboutMatch != null) {
            val topicQuery = aboutMatch.groupValues[1].trim('?', '.', '!', ',', ' ')
            if (topicQuery.length >= 2) {
                return SovereignIntent.FetchLiveNews(NewsCategory.TOP, query = topicQuery)
            }
        }

        val category = when {
            cleanNorm.contains("sport") || cleanNorm.contains("fotbal") || cleanNorm.contains("meci") -> NewsCategory.SPORTS
            cleanNorm.contains("tehnolog") || cleanNorm.contains("tech") || cleanNorm.contains("it ") ||
                cleanNorm.endsWith(" it") || cleanNorm.contains("inteligenta artificiala") || Regex("\\bai\\b").containsMatchIn(cleanNorm) -> NewsCategory.TECH
            cleanNorm.contains("econom") || cleanNorm.contains("financ") || cleanNorm.contains("bursa") || cleanNorm.contains("afacer") -> NewsCategory.BUSINESS
            cleanNorm.contains("stiint") -> NewsCategory.SCIENCE
            cleanNorm.contains("sanatat") || cleanNorm.contains("medic") -> NewsCategory.HEALTH
            cleanNorm.contains("cultur") || cleanNorm.contains("film") || cleanNorm.contains("divertisment") -> NewsCategory.ENTERTAINMENT
            cleanNorm.contains("romania") || cleanNorm.contains("tara") || cleanNorm.contains("bucuresti") -> NewsCategory.TOP
            else -> NewsCategory.WORLD
        }
        return SovereignIntent.FetchLiveNews(category = category, query = null)
    }

    /**
     * Parses voice commands that rename the assistant:
     * - "schimbă-ți numele în Nova" / "schimbă numele în Alex"
     * - "de acum te cheamă Atlas" / "numele tău este Elena"
     * - "vreau să te cheme Friday" / "redenumeste asistentul în Nova"
     */
    private fun parseRenameAssistantIntent(raw: String, norm: String): SovereignIntent? {
        val patterns = listOf(
            Regex("^(?:schimba-ti|schimba ti|schimba|schimbati|redenume[sș]te(?:-te)?)\\s+(?:numele(?:\\s+(?:tau|asistentului|de\\s+activare))?\\s+)?(?:in|la|cu)\\s+(.+)$", RegexOption.IGNORE_CASE),
            Regex("^(?:de\\s+acum\\s+)?(?:te\\s+cheama|te\\s+numesti|o\\s+sa\\s+te\\s+cheme|vreau\\s+sa\\s+te\\s+cheme|numele\\s+tau\\s+(?:este|e|va\\s+fi)|te\\s+voi\\s+numi|o\\s+sa\\s+iti\\s+zic|iti\\s+schimb\\s+numele\\s+in)\\s+(.+)$", RegexOption.IGNORE_CASE),
        )
        for (regex in patterns) {
            val m = regex.find(norm)
            if (m != null) {
                val tailLen = m.groupValues[1].length
                val rawCandidate = raw.takeLast(tailLen)
                    .trim(' ', '.', '!', '?', ',', '"', '„', '”', '\'')
                val candidate = LlmPreferences.sanitizeAssistantName(rawCandidate)
                if (rawCandidate.length >= 2 && candidate.isNotBlank()) {
                    return SovereignIntent.SetAssistantName(candidate)
                }
            }
        }
        return null
    }

    /**
     * Parses custom voice macro creation, listing, and deletion:
     * - "când spun plec de acasă, pune Queen pe Spotify și activează modul șofat"
     * - "creează macro plecare: pune Spotify și dă volumul la 70"
     * - "ce macro-uri am" / "șterge macro plecare"
     */
    private fun parseVoiceMacroIntent(raw: String, norm: String): SovereignIntent? {
        if (norm.contains("ce macro") || norm.contains("lista macro") || norm.contains("macro-uri") || norm == "macrouri") {
            if (!norm.startsWith("sterge ") && !norm.startsWith("creeaza ") && !norm.startsWith("cand spun")) {
                return SovereignIntent.ListVoiceMacros
            }
        }
        val deletePrefixes = listOf("sterge macro-ul ", "sterge macroul ", "sterge macro ", "elimina macro ")
        for (prefix in deletePrefixes) {
            if (norm.startsWith(prefix)) {
                val target = raw.substring(prefix.length).trim(' ', '"', '„', '”', '.')
                if (target.isNotEmpty()) return SovereignIntent.DeleteVoiceMacro(target)
            }
        }

        // Pattern 1: "când spun <trigger>, <steps>" or "cand zic <trigger> fa <steps>"
        val whenSayRegex = Regex(
            "^(?:c[aâ]nd\\s+(?:spun|zic|zice|spui))\\s+(.+?)\\s*(?:,|\\s+f[aă]\\s+|\\s+execut[aă]\\s+|\\s*:\\s*|\\s+atunci\\s+)\\s*(.+)$",
            RegexOption.IGNORE_CASE,
        )
        val m1 = whenSayRegex.find(raw)
        if (m1 != null) {
            val trigger = m1.groupValues[1].trim(' ', '"', '„', '”', ',')
            val body = m1.groupValues[2].trim()
                .replace(Regex("^(?:f[aă]|execut[aă]|porne[șs]te\\s+a[șs]a)\\s+", RegexOption.IGNORE_CASE), "")
                .trim()
            val steps = CommandChainSplitter.split(body)
            if (trigger.length >= 2 && steps.isNotEmpty()) {
                return SovereignIntent.CreateVoiceMacro(trigger, steps)
            }
        }

        // Pattern 2: "creează macro <trigger>: <steps>" or "macro <trigger> = <steps>"
        val createMacroRegex = Regex(
            "^(?:creeaz[aă]\\s+macro|adaug[aă]\\s+macro|salveaz[aă]\\s+macro|macro)\\s+(.+?)\\s*(?::|=|->|→)\\s*(.+)$",
            RegexOption.IGNORE_CASE,
        )
        val m2 = createMacroRegex.find(raw)
        if (m2 != null) {
            val trigger = m2.groupValues[1].trim(' ', '"', '„', '”')
            val steps = CommandChainSplitter.split(m2.groupValues[2].trim())
            if (trigger.length >= 2 && steps.isNotEmpty()) {
                return SovereignIntent.CreateVoiceMacro(trigger, steps)
            }
        }
        return null
    }

    /**
     * Parses the 6-feature Siri-Killer suite:
     * - Phone Finder ("unde ești", "găsește telefonul") & Stop Alert ("te-am găsit", "oprește alarma")
     * - Accelerometer Sentry Mode ("activează modul santinelă", "păzește telefonul")
     * - Proactive Hands-Free Driving Mode ("activează modul șofat", "mod proactiv")
     * - Instant Screen Audiobook Reader ("citește articolul", "continuă citirea")
     * - Offline ML Kit Vision OCR & QR -> RAG ("ce scrie aici", "scanează codul qr", "memorează documentul")
     */
    private fun parseSiriKillerIntent(norm: String): SovereignIntent? {
        // 1. Acoustic Phone Finder & Stop Alert
        if (norm.contains("unde esti") || norm.contains("unde e telefonul") || norm.contains("unde este telefonul") ||
            norm.contains("gaseste telefonul") || norm.contains("gaseste-mi telefonul") ||
            norm.contains("suna telefonul") || norm.contains("cauta telefonul")
        ) {
            return SovereignIntent.FindMyPhone
        }
        if (norm.contains("te-am gasit") || norm.contains("te am gasit") ||
            norm.contains("opreste alarma") || norm.contains("opreste gasirea") ||
            norm.contains("opreste sirena")
        ) {
            return SovereignIntent.StopAlert
        }

        // 2. Accelerometer Sentry Mode
        if (norm.contains("santinela") || norm.contains("pazeste telefonul") || norm.contains("paza telefon") ||
            norm.contains("alarma miscare") || norm.contains("mod paza")
        ) {
            val disable = norm.contains("opreste") || norm.contains("dezactiveaza") || norm.contains("inchide") || norm.contains("nu mai")
            return SovereignIntent.SetSentryMode(enabled = !disable)
        }

        // 3. Proactive Hands-Free / Driving Mode & Bluetooth Headset Auto Mode
        if (norm.contains("auto bluetooth") || norm.contains("bluetooth automat") ||
            norm.contains("hands free bluetooth") || norm.contains("hands-free bluetooth") ||
            norm.contains("mod bluetooth") || norm.contains("modul bluetooth") ||
            norm.contains("mod casca") || norm.contains("mod casti")
        ) {
            val disable = norm.contains("opreste") || norm.contains("dezactiveaza") || norm.contains("inchide")
            return SovereignIntent.SetBluetoothAutoMode(enabled = !disable)
        }
        if (norm.contains("mod sofat") || norm.contains("modul sofat") || norm.contains("mod condus") ||
            norm.contains("modul condus") || norm.contains("mod proactiv") || norm.contains("modul proactiv") ||
            norm.contains("mod hands free") || norm.contains("mod hands-free") ||
            norm.contains("mod masina") || norm.contains("modul masina") ||
            norm.contains("anunta mesajele") || norm.contains("citeste automat mesajele")
        ) {
            val disable = norm.contains("opreste") || norm.contains("dezactiveaza") || norm.contains("inchide")
            return SovereignIntent.SetDrivingMode(enabled = !disable)
        }

        // 4. Instant Screen Audiobook Reader
        if (norm.contains("continua citirea") || norm.contains("pagina urmatoare") ||
            norm.contains("citeste mai departe") || norm.contains("deruleaza si citeste")
        ) {
            return SovereignIntent.ReadScreenArticle(scrollNext = true)
        }
        if (norm.contains("citeste articolul") || norm.contains("citeste pagina") ||
            norm.contains("citeste-mi pagina") || norm.contains("citeste mi pagina") ||
            norm.contains("citeste textul de pe ecran") || norm.contains("mod audiobook")
        ) {
            return SovereignIntent.ReadScreenArticle(scrollNext = false)
        }

        // 5. Offline ML Kit Vision (OCR + QR -> Direct into 256D Vector RAG)
        if (norm.contains("scaneaza codul qr") || norm.contains("scaneaza qr") ||
            norm.contains("citeste codul qr") || norm.contains("cod qr") || norm.contains("cod de bare")
        ) {
            return SovereignIntent.OpenVisionScanner(qrMode = true, autoSaveRag = false)
        }
        if (norm.contains("memoreaza documentul") || norm.contains("scaneaza in memorie") ||
            norm.contains("salveaza documentul") || norm.contains("scaneaza factura") ||
            norm.contains("memoreaza cu camera") || norm.contains("scaneaza in rag")
        ) {
            return SovereignIntent.OpenVisionScanner(qrMode = false, autoSaveRag = true)
        }
        if (norm.contains("ce scrie aici") || norm.contains("citeste cu camera") ||
            norm.contains("scaneaza text") || norm.contains("scaneaza document") ||
            norm.contains("ochi offline") || norm.contains("citeste foaia") ||
            norm.contains("ce scrie pe")
        ) {
            return SovereignIntent.OpenVisionScanner(qrMode = false, autoSaveRag = false)
        }

        // 6. Optical PPG Biometric Tricorder (Pulse, HRV, Stress, Respiratory) & Saved Pulse Recall
        if (norm.contains("care a fost pulsul") || norm.contains("cat a fost pulsul") ||
            norm.contains("ce puls am avut") || norm.contains("ultimul puls") ||
            norm.contains("ultimul meu puls") || norm.contains("istoric puls")
        ) {
            return SovereignIntent.SearchMemoryAndDocs("puls biometric")
        }
        if (norm.contains("masoara pulsul") || norm.contains("masoara-mi pulsul") ||
            norm.contains("masoarami pulsul") || norm.contains("ia-mi pulsul") ||
            norm.contains("ia mi pulsul") || norm.contains("verifica pulsul") ||
            norm.contains("verifica-mi pulsul") || norm.contains("scaneaza pulsul") ||
            norm.contains("ce puls am") || norm.contains("scanare biometrica") ||
            norm.contains("scanner biometric") || norm.contains("tricorder") ||
            norm.contains("masoara stresul") || norm.contains("masoara-mi stresul") ||
            norm.contains("nivelul de stres") || norm.contains("verifica stresul")
        ) {
            return SovereignIntent.OpenBiometricScanner
        }

        return null
    }

    /**
     * Parses natural Romanian Direct Reply commands (works EVEN WITH SCREEN LOCKED WITH PIN!):
     * - "răspunde-i lui <contact> că <mesaj>"
     * - "răspunde-i că <mesaj>" (replies to latest sender!)
     * - "da, spune-i că <mesaj>" (seamless Proactive Driving Mode voice reply!)
     * - "răspunde la mesaj că <mesaj>"
     */
    private fun parseDirectReplyIntent(raw: String, norm: String): SovereignIntent? {
        val prefixes = listOf(
            "da, spune-i ", "da spune-i ", "da, spune i ", "da spune i ",
            "da, zi-i ", "da zi-i ", "da, zi i ", "da zi i ",
            "da, raspunde-i ", "da raspunde-i ", "da, răspunde-i ", "da răspunde-i ",
            "raspunde-i ", "răspunde-i ", "raspunde i ", "răspunde i ",
            "raspunde la mesaj ", "răspunde la mesaj ",
            "raspunde lui ", "răspunde lui ",
            "raspunde ", "răspunde ",
        )
        val matched = prefixes.firstOrNull { norm.startsWith(normalizeDiacritics(it)) } ?: return null
        val remainder = raw.substring(matched.length).trim()
        if (remainder.isEmpty()) return null

        val normRem = normalizeDiacritics(remainder.lowercase(Locale.ROOT))
        // Case A: Direct reply to last sender ("răspunde-i că <mesaj>" / "da, spune-i că <mesaj>")
        if (normRem.startsWith("ca ") || normRem.startsWith("sa ") || normRem.startsWith("cu ") ||
            matched.contains("la mesaj") || matched.startsWith("da")
        ) {
            val body = cleanMessageBody(
                remainder.replace(Regex("^(?:c[aă]|cu\\s+mesajul|cu\\s+textul|cu)\\s+", RegexOption.IGNORE_CASE), "")
            )
            if (body.isNotEmpty()) return SovereignIntent.ReplyToMessage(recipient = null, message = body)
        }

        // Case B: Named recipient ("răspunde-i lui <contact> că <mesaj>")
        val (r, m) = splitRecipientAndMessage(remainder)
        val cleanRecipient = cleanRecipientName(r)
        val cleanMsg = cleanMessageBody(m)
        if (cleanMsg.isEmpty()) {
            // Single-phrase reply to last sender
            return SovereignIntent.ReplyToMessage(recipient = null, message = cleanMessageBody(remainder))
        }
        return SovereignIntent.ReplyToMessage(
            recipient = cleanRecipient.ifBlank { null },
            message = cleanMsg,
        )
    }

    /**
     * Parses queries to read incoming messages aloud ("citește mesajele", "am mesaje noi", "ce mi-a scris <contact>").
     */
    private fun parseReadMessagesIntent(raw: String, norm: String): SovereignIntent? {
        if (norm.contains("citeste mesajele") || norm.contains("am mesaje noi") ||
            norm.contains("ce mesaje am") || norm.contains("ultimele mesaje")
        ) {
            return SovereignIntent.ReadIncomingMessages(senderFilter = null)
        }
        val fromRegex = Regex("(?:ce\\s+mi-?a\\s+scris|mesajele\\s+de\\s+la|mesajul\\s+de\\s+la)\\s+(.+)", RegexOption.IGNORE_CASE)
        val m = fromRegex.find(norm)
        if (m != null) {
            val rawSender = raw.substring(raw.length - m.groupValues[1].length).trim('?', '.', ' ')
            val clean = cleanRecipientName(rawSender)
            if (clean.isNotEmpty()) return SovereignIntent.ReadIncomingMessages(senderFilter = clean)
        }
        return null
    }

    /**
     * Parses Romanian natural WhatsApp & SMS requests (both full one-shot AND Siri-style partial slots):
     * - "trimite mesaj pe whatsapp" -> prompts recipient & message dynamically like Siri
     * - "trimite mesaj lui <contact> pe whatsapp" -> resolves contact, prompts message
     * - "trimite mesaj lui <contact> spune-i că <mesaj>" -> full one-shot
     * - "dă-i un sms lui <contact> că <mesaj>"
     */
    private fun parseMessagingIntent(raw: String, norm: String): SovereignIntent? {
        val waAliasRegex = Regex("\\b(?:whatapp|whatapt|watsapp|watsap|whats\\s*app|what's\\s*app|uatsap|wapp)\\b", RegexOption.IGNORE_CASE)
        val normWa = norm.replace(waAliasRegex, "whatsapp")
        val rawWa = raw.replace(waAliasRegex, "whatsapp")

        val isExplicitSms = normWa.contains(" sms") || normWa.startsWith("sms ") || normWa == "sms"
        val isExplicitWhatsApp = normWa.contains("whatsapp")

        // Avoid hijacking "deschide whatsapp" -> let app launcher open it
        if (normWa.startsWith("deschide ") || normWa.startsWith("lanseaza ")) return null

        val triggers = listOf(
            "trimite-i un mesaj pe whatsapp",
            "trimite i un mesaj pe whatsapp",
            "trimite-i mesaj pe whatsapp",
            "trimite i mesaj pe whatsapp",
            "trimite un mesaj pe whatsapp",
            "trimite mesaj pe whatsapp",
            "trimite pe whatsapp",
            "da-i un mesaj pe whatsapp",
            "da i un mesaj pe whatsapp",
            "da-i mesaj pe whatsapp",
            "da i mesaj pe whatsapp",
            "da un mesaj pe whatsapp",
            "da mesaj pe whatsapp",
            "scrie-i pe whatsapp",
            "scrie i pe whatsapp",
            "scrie un mesaj pe whatsapp",
            "scrie mesaj pe whatsapp",
            "scrie pe whatsapp",
            "mesaj pe whatsapp",
            "trimite-i un sms",
            "trimite i un sms",
            "trimite un sms",
            "trimite sms",
            "da-i un sms",
            "da i un sms",
            "da-i sms",
            "da i sms",
            "scrie un sms",
            "scrie sms",
            "trimite-i un mesaj",
            "trimite i un mesaj",
            "trimite-i mesaj",
            "trimite i mesaj",
            "trimite un mesaj",
            "trimite mesaj",
            "da-i un mesaj",
            "da i un mesaj",
            "da-i mesaj",
            "da i mesaj",
            "da un mesaj",
            "da mesaj ",
            "scrie-i un mesaj",
            "scrie i un mesaj",
            "scrie un mesaj",
            "scrie mesaj",
            "scrie-i",
            "scrie i",
            "mesaj lui ",
            "whatsapp ",
        )

        val matchedTrigger = triggers.firstOrNull { normWa.startsWith(it) } ?: return null
        // Avoid hijacking Gmail commands like "scrie-i lui X pe gmail..."
        if (normWa.contains("gmail") || normWa.contains("email") || normWa.contains("e-mail") || normWa.contains(" mail")) {
            return null
        }

        var remainder = if (matchedTrigger == "mesaj lui ") {
            rawWa.substring("mesaj ".length.coerceAtMost(rawWa.length)).trim()
        } else {
            rawWa.substring(matchedTrigger.length.coerceAtMost(rawWa.length)).trim()
        }
        // Strip platform tags ANYWHERE before splitting recipient/message so
        // "trimite mesaj lui <contact> pe whatsapp" cleanly yields recipient=<contact>, message=""!
        remainder = remainder
            .replace(Regex("\\b(?:pe|prin|in|în|de\\s+pe)?\\s*(?:whatsapp|sms)\\b", RegexOption.IGNORE_CASE), " ")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim(',', '.', ':', ';', '!', '?', ' ')

        if (remainder.isEmpty()) {
            // Classic Siri prompt: "Trimite un mesaj pe WhatsApp" -> asks "Cui vrei să îi trimit mesajul?"
            return if (isExplicitSms && !isExplicitWhatsApp) {
                SovereignIntent.SendSms(recipient = "", message = "")
            } else {
                SovereignIntent.SendWhatsApp(recipient = "", message = "")
            }
        }

        val (recipient, message) = splitRecipientAndMessage(remainder)
        val cleanRecipient = cleanRecipientName(recipient)
        val cleanMessage = cleanMessageBody(message)

        return if (isExplicitSms && !isExplicitWhatsApp) {
            SovereignIntent.SendSms(cleanRecipient, cleanMessage)
        } else {
            SovereignIntent.SendWhatsApp(cleanRecipient, cleanMessage)
        }
    }

    /**
     * Parses natural Romanian Gmail / email commands (full one-shot OR Siri-style partial slots):
     * - "trimite un email" -> prompts recipient & message
     * - "trimite email lui <contact> subiect <subiect> mesaj <corp>"
     * - "scrie pe gmail la <adresa> că <corp>"
     */
    private fun parseGmailIntent(raw: String, norm: String): SovereignIntent? {
        val hasEmailHint = norm.contains("gmail") || norm.contains("email") || norm.contains("e-mail") ||
            Regex("\\bmail\\b").containsMatchIn(norm)
        if (!hasEmailHint) return null

        val isSendVerb = norm.startsWith("trimite") || norm.startsWith("scrie") ||
            norm.startsWith("da ") || norm.startsWith("da-i") || norm.startsWith("da i") ||
            norm.startsWith("compune") || norm.startsWith("gmail ") || norm.startsWith("email ") ||
            norm.startsWith("mail ")
        if (!isSendVerb) return null

        // If user literally just says "deschide gmail", let app launcher handle it
        if (norm.startsWith("deschide ")) return null

        val directEmail = EMAIL_REGEX.find(raw)?.value

        // Strip leading verb & gmail/email boilerplate
        var remainder = raw
            .replace(
                Regex(
                    "^(?:trimite(?:-i|\\s+i)?|scrie(?:-i|\\s+i)?|d[aă](?:-i|\\s+i)?|compune)?\\s*(?:un\\s+)?(?:e-?mail|mail|mesaj)?\\s*(?:pe\\s+gmail|prin\\s+gmail|din\\s+gmail|gmail)?\\s*",
                    RegexOption.IGNORE_CASE,
                ),
                "",
            )
            .replace(Regex("\\b(?:pe|prin|din)?\\s*(?:gmail|e-?mail|mail)\\b", RegexOption.IGNORE_CASE), " ")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()

        if (remainder.isEmpty()) {
            return SovereignIntent.SendGmail(recipient = "", subject = "", body = "")
        }

        val recipient: String
        val restAfterRecipient: String
        if (directEmail != null) {
            recipient = directEmail
            restAfterRecipient = remainder.substringAfter(directEmail, "").trim()
        } else {
            val (r, m) = splitRecipientAndMessage(remainder)
            recipient = cleanRecipientName(r)
            restAfterRecipient = m
        }

        // Parse optional "subiect ... mesaj/cu textul/spune-i ..."
        var subject = "Mesaj de la XILON"
        var body = cleanMessageBody(restAfterRecipient)

        val subjMatch = Regex("\\bsubiect(?:ul)?\\s*:?\\s*(.+)", RegexOption.IGNORE_CASE).find(restAfterRecipient)
        if (subjMatch != null) {
            val afterSubj = subjMatch.groupValues[1].trim()
            val bodySplit = Regex("\\b(?:mesaj(?:ul)?|text(?:ul)?|corp(?:ul)?|spune-?i\\s+c[aă]|zi-?i\\s+c[aă]|cu\\s+textul)\\s*:?\\s*", RegexOption.IGNORE_CASE)
                .find(afterSubj)
            if (bodySplit != null) {
                subject = afterSubj.substring(0, bodySplit.range.first).trim(',', ' ', ':')
                body = afterSubj.substring(bodySplit.range.last + 1).trim()
            } else {
                subject = afterSubj.take(80).trim()
                val beforeSubj = restAfterRecipient.substring(0, subjMatch.range.first).trim()
                if (beforeSubj.isNotEmpty()) body = cleanMessageBody(beforeSubj)
            }
        }

        return SovereignIntent.SendGmail(
            recipient = recipient,
            subject = subject.ifBlank { "Mesaj de la XILON" },
            body = body,
        )
    }

    /**
     * Parses natural Romanian call requests:
     * - "sună pe <contact>", "sună-o pe <contact>", "sună-l pe <contact>", "apelează <contact>"
     * - "sună pe cineva" / "fă un apel" -> prompts who to call like Siri
     */
    private fun parseCallIntent(raw: String, norm: String): SovereignIntent? {
        if (norm in setOf("suna pe cineva", "fa un apel", "apeleaza pe cineva", "initiaza un apel")) {
            return SovereignIntent.CallContact("")
        }
        val prefixes = listOf(
            "suna-o pe ", "sună-o pe ", "suna o pe ", "sună o pe ",
            "suna-l pe ", "sună-l pe ", "suna l pe ", "sună l pe ",
            "suna pe ", "sună pe ", "suna la ", "sună la ",
            "apeleaza pe ", "apelează pe ", "apeleaza-o pe ", "apelează-o pe ",
            "apeleaza-l pe ", "apelează-l pe ", "apeleaza ", "apelează ",
            "suna ", "sună ",
        )
        val matched = prefixes.firstOrNull { norm.startsWith(normalizeDiacritics(it)) } ?: return null
        val target = cleanRecipientName(raw.substring(matched.length).trim())
        if (target.length > 50) return null
        return SovereignIntent.CallContact(target)
    }

    /**
     * Parses music requests across Local Phone Music, YouTube, YouTube Music, and Spotify.
     */
    private fun parseMusicIntent(raw: String, norm: String): SovereignIntent? {
        val normYt = norm.replace("you tube", "youtube")
        val rawYt = raw.replace(Regex("you\\s+tube", RegexOption.IGNORE_CASE), "youtube")
        // Explicit Spotify
        if (normYt.contains("spotify")) {
            if (normYt == "deschide spotify" || normYt == "lanseaza spotify") return null
            val query = stripMusicChrome(rawYt, sourceWord = "spotify")
            return SovereignIntent.PlayMusic(query, MusicSource.SPOTIFY)
        }
        // Explicit YouTube Music
        if (normYt.contains("youtube music") || normYt.contains("yt music")) {
            val query = stripMusicChrome(rawYt, sourceWord = "youtube music")
            return SovereignIntent.PlayMusic(query, MusicSource.YOUTUBE_MUSIC)
        }
        // Explicit YouTube
        if (normYt.contains("youtube") || Regex("\\byt\\b").containsMatchIn(normYt)) {
            if (normYt == "deschide youtube" || normYt == "lanseaza youtube" || normYt == "deschide yt") return null
            val src = if (normYt.contains("youtube")) "youtube" else "yt"
            val query = stripMusicChrome(rawYt, sourceWord = src)
            return SovereignIntent.PlayMusic(query, MusicSource.YOUTUBE)
        }
        // Explicit Local Phone Music
        if (normYt.contains("din telefon") || normYt.contains("de pe telefon") ||
            normYt.contains("muzica mea") || normYt.contains("muzica locala") ||
            normYt.contains("melodia mea") || normYt.contains("melodiile mele")
        ) {
            if (normYt.contains("muzic") || normYt.contains("melodi") || normYt.contains("piesa") || normYt.contains("pune") || normYt.contains("porneste") || normYt.contains("asculta") || normYt.contains("reda")) {
                val query = stripMusicChrome(rawYt, sourceWord = null)
                return SovereignIntent.PlayMusic(query, MusicSource.PHONE)
            }
        }
        // Generic natural music requests ("pune muzică", "pune melodia X", "redă X", "bagă X", "dă play la X")
        val genericMusicPrefixes = listOf(
            "pune muzica", "pune muzică", "pune niste muzica", "pune niște muzică",
            "pune o melodie", "pune melodia", "pune piesa", "pune o piesa", "pune o piesă",
            "porneste muzica", "pornește muzica", "da drumul la muzica", "dă drumul la muzică",
            "da play la ", "dă play la ", "reda ", "redă ", "baga ", "bagă ",
            "asculta muzica", "ascultă muzică", "asculta ", "ascultă ",
            "vreau sa ascult ", "vreau să ascult ", "canta ", "cântă ",
        )
        if (genericMusicPrefixes.any { normYt.startsWith(normalizeDiacritics(it)) }) {
            val query = stripMusicChrome(rawYt, sourceWord = null)
            return SovereignIntent.PlayMusic(query, MusicSource.AUTO)
        }
        return null
    }

    private fun stripMusicChrome(raw: String, sourceWord: String?): String {
        var q = raw.trim()
        // Remove trailing "și dă play" / "și redă"
        q = q.replace(
            Regex("\\s+[șs]i\\s+(?:d[aă]\\s+play|red[aă]|porne[șs]te)\\s*$", RegexOption.IGNORE_CASE),
            "",
        )
        // Remove compound open+play prefix ("deschide youtube și pune/redă/caută ...")
        q = q.replace(
            Regex(
                "^(?:te\\s+rog\\s+)?deschide\\s+(?:youtube\\s+music|youtube|yt|spotify)\\s+[șs]i\\s+(?:pune(?:-mi|\\s+mi)?|red[aă]|caut[aă]|bag[aă]|porne[șs]te|d[aă]\\s+play(?:\\s+la)?|d[aă]\\s+drumul\\s+la|ascult[aă])\\s*",
                RegexOption.IGNORE_CASE,
            ),
            "",
        )
        // Remove leading verbs / fillers
        q = q.replace(
            Regex(
                "^(?:te\\s+rog\\s+)?(?:pune(?:-mi|\\s+mi)?|red[aă](?:-mi|\\s+mi)?|bag[aă](?:-mi|\\s+mi)?|d[aă]\\s+play(?:\\s+la)?|d[aă]-?mi|porne[șs]te|d[aă]\\s+drumul\\s+la|ascult[aă]|vreau\\s+s[aă]\\s+ascult|caut[aă]|c[aâ]nt[aă]|deschide\\s+\\w+\\s+[șs]i\\s+pune)(?:\\s+|$)",
                RegexOption.IGNORE_CASE,
            ),
            "",
        )
        // Remove source phrase ("de pe youtube", "pe spotify", "pe youtube music", "de la youtube", "din telefon")
        if (sourceWord != null) {
            q = q.replace(
                Regex("(?:^|\\s)(?:de\\s+pe|de\\s+la|pe|in|în|la|din)?\\s*${Regex.escape(sourceWord)}(?=\\s|$|[.,!?])", RegexOption.IGNORE_CASE),
                " ",
            )
        }
        q = q.replace(
            Regex(
                "(?:^|\\s)(?:din\\s+telefon|de\\s+pe\\s+telefon|local[aă]|de\\s+pe\\s+card|muzic[aă]\\s+mea|melodiile\\s+mele)(?=\\s|$|[.,!?])",
                RegexOption.IGNORE_CASE,
            ),
            " ",
        )
        // Remove leading noun ("muzică rock" -> "rock", "melodia X" -> "X", "piesa X" -> "X")
        q = q.replace(
            Regex(
                "^(?:ni[șs]te\\s+)?(?:o\\s+)?(?:muzic[aă]|melodia|melodie|piesa|pies[aă]|videoclipul|video|clipul|c[aâ]ntecul|c[aâ]ntec)(?:\\s+|$)(?:(?:cu|de|lui)\\s+)?",
                RegexOption.IGNORE_CASE,
            ),
            "",
        )
        q = q.replace(MULTI_SPACE_REGEX, " ").trim(',', '.', ' ', '!', '?')
        val normClean = normalizeDiacritics(q.lowercase(Locale.ROOT))
        if (normClean in setOf("ceva", "niste", "de", "din", "la", "pe", "da play", "play", "muzica")) {
            return ""
        }
        return q
    }

    private fun splitRecipientAndMessage(input: String): Pair<String, String> {
        var text = input.trim()
        // Strip leading Romanian recipient prepositions ("lui ", "la ", "către ", "pe ")
        text = text.replace(Regex("^(?:lui|la|c[aă]tre|pentru|pe)\\s+", RegexOption.IGNORE_CASE), "").trim()

        // Ordered list of natural Romanian delimiters between recipient name and message body
        val delimiters = listOf(
            Regex("\\s*,?\\s*(?:[șs]i\\s+)?spune-?i\\s+c[aă]\\s+", RegexOption.IGNORE_CASE),
            Regex("\\s*,?\\s*(?:[șs]i\\s+)?spune\\s+i\\s+c[aă]\\s+", RegexOption.IGNORE_CASE),
            Regex("\\s*,?\\s*(?:[șs]i\\s+)?spune-?i\\s+", RegexOption.IGNORE_CASE),
            Regex("\\s*,?\\s*(?:[șs]i\\s+)?spune\\s+i\\s+", RegexOption.IGNORE_CASE),
            Regex("\\s*,?\\s*(?:[șs]i\\s+)?zi-?i\\s+c[aă]\\s+", RegexOption.IGNORE_CASE),
            Regex("\\s*,?\\s*(?:[șs]i\\s+)?zi\\s+i\\s+c[aă]\\s+", RegexOption.IGNORE_CASE),
            Regex("\\s*,?\\s*(?:[șs]i\\s+)?zi-?i\\s+", RegexOption.IGNORE_CASE),
            Regex("\\s*,?\\s*cu\\s+(?:mesajul|textul)\\s*:?\\s*", RegexOption.IGNORE_CASE),
            Regex("\\s*,?\\s*(?:mesajul|textul)\\s*:?\\s+", RegexOption.IGNORE_CASE),
            Regex("\\s*:\\s*"),
            Regex("\\s+c[aă]\\s+", RegexOption.IGNORE_CASE),
            Regex("\\s+s[aă]\\s+", RegexOption.IGNORE_CASE),
        )

        for (delim in delimiters) {
            val match = delim.find(text)
            if (match != null && match.range.first > 0) {
                val left = text.substring(0, match.range.first).trim()
                val right = text.substring(match.range.last + 1).trim()
                // Re-attach "să " if it was the delimiter so "să mă sune" keeps grammatical sense
                val adjustedRight = if (delim.pattern.contains("s[aă]")) "să $right" else right
                return left to adjustedRight
            }
        }

        // Fallback: if 2 words like "<Prenume> <Nume>" with no message delimiter, keep as full contact name
        // unless there are 3+ words (e.g., "<Nume> ajung in 5 minute").
        val tokens = text.split(MULTI_SPACE_REGEX).filter { it.isNotBlank() }
        return when {
            tokens.size >= 3 -> tokens.first() to tokens.drop(1).joinToString(" ")
            else -> text to ""
        }
    }

    private fun cleanRecipientName(raw: String): String {
        return raw
            .replace(Regex("\\b(?:pe\\s+)?(?:whatsapp|watsap|wapp|gmail|email|e-mail|mail|sms)\\b", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("^(?:lui|la|c[aă]tre|pentru|pe)\\s+", RegexOption.IGNORE_CASE), "")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim(',', '.', ':', '?', '!', ' ')
    }

    private fun cleanMessageBody(raw: String): String {
        return raw
            .replace(Regex("^(?:pe\\s+)?(?:whatsapp|watsap|wapp|gmail|sms)\\s*", RegexOption.IGNORE_CASE), "")
            .replace(Regex("^(?:c[aă]|ca)\\s+", RegexOption.IGNORE_CASE), "")
            .trim(' ', '"', '„', '”')
    }

    /**
     * Provides instant, natural 100% offline conversational replies when no GGUF model is loaded yet.
     */
    fun respondConversationalOffline(
        rawInput: String,
        persona: VoicePersona,
        sensorSnapshot: SensorSnapshot,
        pendingTaskCount: Int,
        memoryCount: Int,
        hasLocalDocs: Boolean,
        assistantName: String = LlmPreferences.DEFAULT_ASSISTANT_NAME,
    ): String {
        val cleanName = LlmPreferences.sanitizeAssistantName(assistantName)
        val normName = normalizeDiacritics(cleanName.lowercase(Locale.ROOT))
        val norm = normalizeDiacritics(rawInput.lowercase(Locale.ROOT).trim())
        return when {
            norm.startsWith("salut") || norm.startsWith("buna") || norm.startsWith("hey") || norm == normName || norm.startsWith("hello") -> {
                val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
                val greet = when {
                    hour < 12 -> "Bună dimineața"
                    hour < 18 -> "Bună ziua"
                    else -> "Bună seara"
                }
                val taskNote = if (pendingTaskCount > 0) " Ai $pendingTaskCount ${if (pendingTaskCount == 1) "sarcină activă" else "sarcini active"}." else ""
                "$greet! Sunt $cleanName, activ 100% local cu vocea ${persona.displayName}.$taskNote Pot controla Android complet fără GGUF: muzică din telefon, YouTube sau Spotify, WhatsApp, Gmail, apeluri, senzori și briefing."
            }
            norm.contains("cine esti") || norm.contains("ce esti") || norm.contains("cum te cheama") -> {
                "Sunt $cleanName, sistemul tău personal 100% local și fără cloud. Controlez Android nativ instant (WhatsApp, Gmail, Spotify, YouTube, muzica locală, apeluri, senzori, ecran) și am motor llama.cpp pentru modele GGUF."
            }
            norm.contains("ce poti face") || norm.contains("ce stii sa faci") -> {
                "Sunt $cleanName. Pot rula instant fără GGUF: muzică din telefon, YouTube sau Spotify, mesaje pe WhatsApp și Gmail după numele din contacte, apeluri, SMS, volum, lanternă, cameră, captură de ecran, alarme, senzori, calcule, sarcini, memorie RAG și Wake Word din altă cameră."
            }
            norm.contains("ce faci") || norm.contains("cum esti") -> {
                "Sunt $cleanName și sistemele locale sunt operaționale: ${sensorSnapshot.activeSensorsCount} senzori activi, $memoryCount fapte în memorie și $pendingTaskCount sarcini pe listă. Cu ce te ajut?"
            }
            norm.contains("multumesc") || norm.contains("mersi") -> {
                "Cu plăcere! Sunt $cleanName și sunt aici oricând mă strigi."
            }
            norm.contains("respir") || norm.contains("stresat") || norm.contains("calmez") -> {
                "Hai să facem 3 cicluri rapide de respirație: inspiră lent timp de 4 secunde, ține aerul 4 secunde și expiră calm 6 secunde. Dacă vrei, pot porni și Modul Focus pentru 25 de minute."
            }
            else -> {
                val docHint = if (hasLocalDocs) " Poți spune și «întreabă documentele» pentru căutare în fișierele tale." else ""
                "Pentru întrebări libere precum „$rawInput” încarcă un model GGUF din fila Modele. Poți cere instant și fără GGUF: știri din lume, vremea, căutare pe net, muzică (telefon/YouTube/Spotify), WhatsApp, Gmail, apeluri, volum, lanternă, senzori și alarme.$docHint"
            }
        }
    }

    /**
     * Injects live on-device context (time, battery, sensors, tasks, memory) into local GGUF LLM prompts
     * so your offline model is context-aware like a true Jarvis OS!
     */
    fun buildLocalContextBlock(
        batteryPercent: Int?,
        sensor: SensorSnapshot,
        pendingTasks: List<LocalTaskItem>,
        memoryEntries: Map<String, String>,
        compact: Boolean = false,
    ): String {
        val nowTime = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date())
        val sb = StringBuilder()
        sb.append("[Ora ").append(nowTime)
        if (!compact) {
            val nowDate = SimpleDateFormat("dd.MM.yyyy", Locale.ROOT).format(Date())
            sb.append(", Data ").append(nowDate)
        }
        batteryPercent?.let { sb.append(", Bat ").append(it).append("%") }
        if (!compact) {
            sensor.lightLux?.let { sb.append(", Lumină ").append(it.roundToInt()).append("lx") }
            sensor.azimuthDeg?.let { sb.append(", Busolă ").append(it).append("°").append(sensor.cardinalDirection) }
            if (pendingTasks.isNotEmpty()) {
                sb.append(", Sarcini: ")
                    .append(pendingTasks.take(2).joinToString("; ") { it.title })
            }
            if (memoryEntries.isNotEmpty()) {
                sb.append(", Mem: ")
                    .append(memoryEntries.entries.take(3).joinToString("; ") { "${it.key}=${it.value}" })
            }
        }
        sb.append("]")
        return sb.toString()
    }

    private fun parseSpokenMath(input: String): String? {
        val expr = input.lowercase(Locale.ROOT)
            .replace(',', '.')
            .replace("înmulțit cu", "*")
            .replace("inmultit cu", "*")
            .replace(" ori ", "*")
            .replace(" x ", "*")
            .replace("împărțit la", "/")
            .replace("impartit la", "/")
            .replace(" plus ", "+")
            .replace(" minus ", "-")
            .replace("la puterea", "^")
            .replace("radical din ", "sqrt(")
            .let { s -> if (s.contains("sqrt(") && !s.contains(")")) "$s)" else s }
            .trim()
        if (!expr.any { it.isDigit() }) return null
        if (!expr.any { it in "+-*/^%" || expr.contains("sqrt(") }) return null
        return expr
    }

    private fun convertUnit(value: Double, fromRaw: String, toRaw: String): String? {
        val from = normalizeUnit(fromRaw)
        val to = normalizeUnit(toRaw)
        val result: Pair<Double, String>? = when (from to to) {
            "km" to "mi" -> (value * 0.621371) to "mile"
            "mi" to "km" -> (value * 1.60934) to "kilometri"
            "c" to "f" -> (value * 9.0 / 5.0 + 32.0) to "grade Fahrenheit"
            "f" to "c" -> ((value - 32.0) * 5.0 / 9.0) to "grade Celsius"
            "kg" to "lb" -> (value * 2.20462) to "livre"
            "lb" to "kg" -> (value * 0.453592) to "kilograme"
            "cm" to "in" -> (value / 2.54) to "inci"
            "in" to "cm" -> (value * 2.54) to "centimetri"
            "m" to "ft" -> (value * 3.28084) to "picioare"
            "ft" to "m" -> (value * 0.3048) to "metri"
            else -> null
        }
        return result?.let { (v, unitLabel) ->
            "${formatNum(value)} $fromRaw înseamnă ${formatNum(v)} $unitLabel."
        }
    }

    private fun normalizeUnit(u: String): String = when {
        u.startsWith("km") || u.startsWith("kilo") && u.contains("m") -> "km"
        u == "mi" || u.startsWith("mil") -> "mi"
        u == "c" || u.contains("cels") || u == "°c" -> "c"
        u == "f" || u.contains("fahr") || u == "°f" -> "f"
        u == "kg" || u.startsWith("kilog") -> "kg"
        u == "lb" || u.startsWith("livr") -> "lb"
        u == "cm" -> "cm"
        u.startsWith("inc") -> "in"
        u == "m" || u.startsWith("metr") -> "m"
        u == "ft" || u.startsWith("pic") -> "ft"
        else -> u
    }

    private fun formatNum(v: Double): String {
        val rounded = (v * 100.0).roundToInt() / 100.0
        return if (rounded == rounded.toLong().toDouble()) {
            rounded.toLong().toString()
        } else {
            String.format(Locale.US, "%.2f", rounded).trimEnd('0').trimEnd('.')
        }
    }

    private val NEGATED_ACTION_REGEX = Regex(
        "^(?:te rog\\s+)?(?:nu|nu-mi|nu mi|nu imi|nu mai|dont|don t|do not)\\s+" +
            "(?:deschide|deschideti|inchide|pune|baga|reda|porneste|opreste|aprinde|stinge|" +
            "suna|apeleaza|trimite|scrie|cauta|da play|da volum|blocheaza|sterge|fa|activeaza|" +
            "dezactiveaza|scaneaza|instaleaza|formeaza|open|play|call|send|turn on|turn off|start|stop|lock|delete)\\b"
    )

    internal fun isNegatedDeviceCommand(cleanNorm: String): Boolean =
        NEGATED_ACTION_REGEX.containsMatchIn(cleanNorm)

    fun normalizeDiacritics(input: String): String = input
        .replace('ă', 'a')
        .replace('â', 'a')
        .replace('î', 'i')
        .replace('ș', 's')
        .replace('ş', 's')
        .replace('ț', 't')
        .replace('ţ', 't')
}
