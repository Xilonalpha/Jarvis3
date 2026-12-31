package com.xilon.jarvis

import com.jarvis.assistant.voice.SpeechChunks
import com.jarvis.mobile.core.agent.AgentStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskRuntimeTest {
    @Test
    fun duplicatePlanNeverExecutes() {
        val runtime = TaskRuntime()
        var calls = 0
        runtime.run(listOf("baterie", " BATERIE ")) {
            calls++
            "50%"
        }
        assertEquals(0, calls)
        assertEquals(AgentStatus.FAILED, runtime.status)
    }

    @Test
    fun failedObservationStopsRemainingSteps() {
        val runtime = TaskRuntime()
        var calls = 0
        runtime.run(listOf("baterie", "ora")) {
            calls++
            "101%"
        }
        assertEquals(1, calls)
        assertEquals(AgentStatus.FAILED, runtime.status)
    }

    @Test
    fun invalidPlanNeverExecutes() {
        val runtime = TaskRuntime()
        var calls = 0
        runtime.run(listOf("baterie", "unknown")) {
            calls++
            "50%"
        }
        assertEquals(0, calls)
        assertEquals(AgentStatus.FAILED, runtime.status)
    }

    @Test
    fun validObservationCompletes() {
        val runtime = TaskRuntime()
        runtime.run(listOf("baterie")) { "50%" }
        assertEquals(AgentStatus.COMPLETED, runtime.status)
    }

    @Test
    fun impossibleBatteryFails() {
        val runtime = TaskRuntime()
        runtime.run(listOf("baterie")) { "101%" }
        assertEquals(AgentStatus.FAILED, runtime.status)
    }

    @Test
    fun networkToolObservationValidates() {
        val runtime = TaskRuntime()
        runtime.run(listOf("rețea")) { "Rețea: Wi-Fi (internet confirmat)" }
        assertEquals(AgentStatus.COMPLETED, runtime.status)
        assertFalse(ObservationVerifier.valid("rețea", "indisponibil"))
    }

    @Test
    fun calculatorEvaluatesExpressionsSafely() {
        assertEquals("14", LocalCalculator.evaluate("2 + 3 * 4"))
        assertEquals("20", LocalCalculator.evaluate("(2 + 3) * 4"))
        assertEquals("9", LocalCalculator.evaluate("sqrt(81)"))
        assertEquals("0.25", LocalCalculator.evaluate("25%"))
        assertEquals("8", LocalCalculator.evaluate("2^3"))
        assertThrows(IllegalArgumentException::class.java) { LocalCalculator.evaluate("10 / 0") }
    }

    @Test
    fun bridgeValidatesLanAndHttpsUrls() {
        LocalBridge.validateEndpointUrl("http://192.168.1.50:8123")
        LocalBridge.validateEndpointUrl("http://homeassistant.local:8123")
        LocalBridge.validateEndpointUrl("https://ha.example.com")
        assertTrue(ToolCatalog.permits("rețea"))
        assertThrows(IllegalArgumentException::class.java) {
            LocalBridge.validateEndpointUrl("http://example.com")
        }
    }

    @Test
    fun conversationalFormatterCleansMarkdownAndStreamsSentences() {
        val cleaned = ConversationalSpeechFormatter.cleanForSpeech("**Bateria** este la 85% și ai `512 MiB` liberi.")
        assertEquals("Bateria este la 85 la sută și ai 512 megabytes liberi.", cleaned)

        val stream = "Salut! Valoarea este 3.14 acum. A doua propoziție este gata! Continuă"
        val (sentences, nextCursor) = ConversationalSpeechFormatter.extractReadySentences(stream, 0)
        assertEquals(2, sentences.size)
        assertEquals("Salut! Valoarea este 3.14 acum.", sentences[0])
        assertEquals("A doua propoziție este gata!", sentences[1])
        assertEquals("Continuă", stream.substring(nextCursor).trim())
    }

    @Test
    fun sovereignBrainParsesNaturalRomanianIntentsAndConversions() {
        assertEquals(
            SovereignIntent.RunRoutine(TacticalRoutine.BRIEFING),
            LocalSovereignBrain.interpretNaturalCommand("Fă un briefing tactic")
        )
        assertEquals(
            SovereignIntent.AddTask("cumpără cafea"),
            LocalSovereignBrain.interpretNaturalCommand("Adaugă sarcină cumpără cafea")
        )
        assertEquals(
            SovereignIntent.DispatchCommand("alarmă 07:30"),
            LocalSovereignBrain.interpretNaturalCommand("Pune-mi o alarmă la 7 și jumătate")
        )
        assertEquals(
            SovereignIntent.DispatchCommand("cronometru 300"),
            LocalSovereignBrain.interpretNaturalCommand("Cronometru 5 minute")
        )
        val pct = LocalSovereignBrain.interpretNaturalCommand("15% din 400") as SovereignIntent.DirectReply
        assertTrue(pct.text.contains("60"))
        val math = LocalSovereignBrain.interpretNaturalCommand("Cât face 24 ori 5?") as SovereignIntent.DirectReply
        assertTrue(math.text.contains("120"))
        val conv = LocalSovereignBrain.interpretNaturalCommand("100 km în mile") as SovereignIntent.DirectReply
        assertTrue(conv.text.contains("62.14"))
        assertEquals("N", SensorFusionEngine.degreesToCardinal(5))
        assertEquals("SE", SensorFusionEngine.degreesToCardinal(135))
    }

    @Test
    fun localVectorEngineEmbedsNormalizesAndRanksSemantically() {
        val v1 = LocalVectorEngine.embed("Mașina este parcată la nivelul 2, locul B14 lângă lift.")
        val v2 = LocalVectorEngine.embed("Unde am parcat masina? nivelul 2 lift")
        val vUnrelated = LocalVectorEngine.embed("Rețetă de clătite cu lapte, ouă și făină.")

        assertEquals(LocalVectorEngine.DIMENSIONS, v1.size)
        val normSq = v1.fold(0.0) { acc, x -> acc + x * x }
        assertTrue("Expected unit L2 norm, got $normSq", kotlin.math.abs(normSq - 1.0) < 1e-4)

        val relatedSim = LocalVectorEngine.cosineSimilarity(v1, v2)
        val unrelatedSim = LocalVectorEngine.cosineSimilarity(v1, vUnrelated)
        assertTrue("Expected related ($relatedSim) > unrelated ($unrelatedSim)", relatedSim > unrelatedSim + 0.15f)

        val serialized = LocalVectorEngine.toBytes(v1)
        assertEquals(LocalVectorEngine.DIMENSIONS * 4, serialized.size)
        val restored = LocalVectorEngine.fromBytes(serialized)
        assertEquals(1.0f, LocalVectorEngine.cosineSimilarity(v1, restored), 1e-5f)

        val lexical = LocalVectorEngine.lexicalOverlapScore(
            queryTokens = LocalVectorEngine.tokenize("unde am parcat masina"),
            normalizedCandidate = LocalVectorEngine.normalize("Mașina este parcată la nivelul 2, locul B14."),
        )
        assertTrue("Expected lexical overlap > 0.3, got $lexical", lexical > 0.3f)

        val hybridBoosted = LocalVectorEngine.hybridScore(
            vectorScore = relatedSim,
            lexicalScore = lexical,
            ftsMatched = true,
        )
        assertTrue(hybridBoosted in 0f..1f)
        assertTrue(hybridBoosted > relatedSim)
    }

    @Test
    fun localVectorEngineChunksLongDocumentsWithOverlap() {
        val short = LocalVectorEngine.chunkText("Codul de la interfon este 4829#.")
        assertEquals(1, short.size)

        val paragraph = (1..25).joinToString(" ") { idx ->
            "Propoziția numărul $idx conține detalii importante despre configurarea sistemului local XILON."
        }
        val chunks = LocalVectorEngine.chunkText(paragraph, maxChars = 300, overlapChars = 60)
        assertTrue("Expected multiple chunks, got ${chunks.size}", chunks.size >= 4)
        assertTrue(chunks.all { it.isNotBlank() })
    }

    @Test
    fun sherpaKwsKeywordsTokenizesAndFormatsWakePhrases() {
        val phrases = SherpaKwsKeywords.parsePhrases("Hey Jarvis, Jarvis;  Hey Jarvis ")
        assertEquals(listOf("Hey Jarvis", "Jarvis"), phrases)

        val spieceVocab = setOf(
            "\u2581H", "E", "Y",
            "\u2581J", "AR", "V", "IS",
            "\u2581X", "IL", "ON",
        )
        val tokens = SherpaKwsKeywords.tokenizePhrase("Hey Jarvis", spieceVocab)
        assertEquals(listOf("\u2581H", "E", "Y", "\u2581J", "AR", "V", "IS"), tokens)

        val content = SherpaKwsKeywords.buildKeywordsContent(
            phrases = listOf("Hey Jarvis", "Xilon"),
            tokens = spieceVocab,
            scoreBoost = 1.5f,
            threshold = 0.25f,
        )
        val lines = content.lines()
        assertEquals(2, lines.size)
        // Sherpa-ONNX C++ EncodeKeywords splits on whitespace -> '@' labels MUST use '_' instead of spaces
        assertEquals("\u2581H E Y \u2581J AR V IS :1.50 #0.25 @Hey_Jarvis", lines[0])
        assertEquals("\u2581X IL ON :1.50 #0.25 @Xilon", lines[1])

        // Pre-formatted line with space in @label gets sanitized; unknown tokens get rejected cleanly
        assertEquals(
            "\u2581H E Y \u2581J AR V IS :1.50 #0.25 @Hey_Jarvis",
            SherpaKwsKeywords.sanitizePreformattedLine("\u2581H E Y \u2581J AR V IS :1.50 #0.25 @Hey Jarvis", spieceVocab),
        )
        assertEquals(
            null,
            SherpaKwsKeywords.sanitizePreformattedLine("\u2581H E Y UNKNOWN_TOKEN :1.50 #0.25 @Bad", spieceVocab),
        )

        // Unknown characters outside vocabulary return null cleanly
        assertEquals(null, SherpaKwsKeywords.tokenizePhrase("Zebra", spieceVocab))
    }

    @Test
    fun localRiskGuardClassifiesAndEscalatesByContext() {
        assertEquals(ActionRisk.LOW, LocalRiskGuard.classify("baterie"))
        assertEquals(ActionRisk.HIGH, LocalRiskGuard.classify("șterge memoria"))
        assertEquals(ActionRisk.HIGH, LocalRiskGuard.classify("formează 0712345678"))
        assertEquals(ActionRisk.HIGH, LocalRiskGuard.classify("pc shutdown"))
        assertEquals(ActionRisk.LOW, LocalRiskGuard.classify("pc stare"))
        assertEquals(ActionRisk.MEDIUM, LocalRiskGuard.classify("ha pornește light.living"))
        // Context escalation inside finance & messaging apps
        assertEquals(
            ActionRisk.HIGH,
            LocalRiskGuard.classify("apasă Plătește", observedScreenContext = "Aplicație: com.revolut.revolut"),
        )
        assertEquals(
            ActionRisk.MEDIUM,
            LocalRiskGuard.classify("apasă Trimite", observedScreenContext = "Aplicație: com.whatsapp"),
        )
        assertFalse(LocalRiskGuard.requiresConfirmation(ActionRisk.LOW, autoApproveMedium = false))
        assertTrue(LocalRiskGuard.requiresConfirmation(ActionRisk.MEDIUM, autoApproveMedium = false))
        assertFalse(LocalRiskGuard.requiresConfirmation(ActionRisk.MEDIUM, autoApproveMedium = true))
        assertTrue(LocalRiskGuard.requiresConfirmation(ActionRisk.HIGH, autoApproveMedium = true))
    }

    @Test
    fun notificationCacheScrubsOtpAndStoresNormalEvents() {
        assertTrue(LocalNotificationCache.isSensitiveOtp("Codul tău OTP de verificare este 482910"))
        assertTrue(LocalNotificationCache.isSensitiveOtp("PIN card bancar: 1234"))
        assertFalse(LocalNotificationCache.isSensitiveOtp("Ședință de proiect la ora 14:30"))
        assertFalse(LocalNotificationCache.add("Bank", "Securitate", "Cod verificare 991204"))
        assertTrue(LocalNotificationCache.add("Calendar", "Reminder", "Ședință de proiect mâine"))
        assertTrue(LocalNotificationCache.snapshot().any { it.source == "Calendar" })
    }

    @Test
    fun graphifyUtilitiesComputeStableHashesAndFuzzyDistance() {
        val h1 = GraphifyAnalyzer.sha256Short("ora → baterie → ram")
        val h2 = GraphifyAnalyzer.sha256Short("ora → baterie → ram")
        assertEquals(16, h1.length)
        assertEquals(h1, h2)
        assertEquals(0, GraphifyAnalyzer.levenshtein("andrei", "andrei"))
        assertEquals(1, GraphifyAnalyzer.levenshtein("andrei", "andrey"))
        assertEquals(2, GraphifyAnalyzer.levenshtein("maria", "marius"))
    }

    @Test
    fun sovereignBrainRepliesInstantlyToGreetingsWithoutGguf() {
        val greet = LocalSovereignBrain.interpretNaturalCommand("Salut ce faci?")
        assertTrue("Expected instant DirectReply for greeting, got $greet", greet is SovereignIntent.DirectReply)

        val check = LocalSovereignBrain.interpretNaturalCommand("Jarvis mă auzi?")
        assertTrue("Expected instant DirectReply for audio check, got $check", check is SovereignIntent.DirectReply)

        // Complex open-ended prompt should NOT be swallowed by greeting fast-path
        val openPrompt = LocalSovereignBrain.interpretNaturalCommand("Salut, explică-mi cum funcționează gravitația cuantică în 3 puncte")
        assertEquals(null, openPrompt)
    }

    @Test
    fun sovereignBrainParsesWhatsAppGmailCallAndMusicZeroGguf() {
        val wa = LocalSovereignBrain.interpretNaturalCommand(
            "trimite mesaj lui Alex spune-i că ajung în 5 minute"
        ) as SovereignIntent.SendWhatsApp
        assertEquals("Alex", wa.recipient)
        assertEquals("ajung în 5 minute", wa.message)

        // Siri-style partial commands (missing recipient or missing message)
        val waPromptAll = LocalSovereignBrain.interpretNaturalCommand("trimite un mesaj pe whatsapp") as SovereignIntent.SendWhatsApp
        assertEquals("", waPromptAll.recipient)
        assertEquals("", waPromptAll.message)

        val waPromptMsg = LocalSovereignBrain.interpretNaturalCommand("trimite mesaj lui Andrei pe whatsapp") as SovereignIntent.SendWhatsApp
        assertEquals("Andrei", waPromptMsg.recipient)
        assertEquals("", waPromptMsg.message)

        val gmail = LocalSovereignBrain.interpretNaturalCommand(
            "trimite email lui Maria subiect Raport mesaj Am trimis documentele"
        ) as SovereignIntent.SendGmail
        assertEquals("Maria", gmail.recipient)
        assertEquals("Raport", gmail.subject)
        assertEquals("Am trimis documentele", gmail.body)

        val call = LocalSovereignBrain.interpretNaturalCommand("sună-o pe Ioana") as SovereignIntent.CallContact
        assertEquals("Ioana", call.recipient)

        val spot = LocalSovereignBrain.interpretNaturalCommand("pune Queen pe Spotify") as SovereignIntent.PlayMusic
        assertEquals(MusicSource.SPOTIFY, spot.source)
        assertEquals("Queen", spot.query)

        val yt = LocalSovereignBrain.interpretNaturalCommand("pune muzică chill pe YouTube") as SovereignIntent.PlayMusic
        assertEquals(MusicSource.YOUTUBE, yt.source)
        assertEquals("chill", yt.query)

        val phone = LocalSovereignBrain.interpretNaturalCommand("pune muzică din telefon") as SovereignIntent.PlayMusic
        assertEquals(MusicSource.PHONE, phone.source)
    }

    @Test
    fun contactResolverNormalizesRomanianPhoneAndInflections() {
        assertEquals("40712345678", LocalContactActions.normalizeForWhatsApp("0712 345 678"))
        assertEquals("40712345678", LocalContactActions.normalizeForWhatsApp("+40 712-345-678"))
        assertEquals("ioana", LocalContactActions.stripRomanianInflection("ioanei"))
        assertEquals("maria", LocalContactActions.stripRomanianInflection("mariei"))
        assertTrue(LocalContactActions.matchContactScore("mariei", "maria", "Maria Popescu") >= 80)
    }

    @Test
    fun wakeControllerMatchesFarFieldWakeAndExtractsInlineCommand() {
        val hit = WakeController.matchWakePhrase(
            "Hey Jarvis, aprinde lanterna",
            listOf("Hey Jarvis", "Jarvis"),
        )
        assertEquals("Hey Jarvis", hit?.first)
        assertEquals("aprinde lanterna", hit?.second)

        val pure = WakeController.matchWakePhrase("Jarvis", listOf("Hey Jarvis", "Jarvis"))
        assertEquals("Jarvis", pure?.first)
        assertEquals(null, pure?.second)
    }

    @Test
    fun acousticVadGateSleepsInSilenceAndWakesWithPreRollOnSpeech() {
        val gate = AcousticVadGate(preRollFrames = 4, hangoverFrames = 3, ecoMode = true)
        val silentFrame = ShortArray(1280) { 0 }
        // Silence frames must stay asleep (0% Stage-2 CPU)
        repeat(5) {
            assertEquals(AcousticVadGate.Decision.Sleep, gate.evaluate(silentFrame))
        }
        assertEquals(100, gate.cpuSavedPercent)

        // Generate 800 Hz speech-band sine wave at comfortable amplitude (~0.25)
        val voiceFrame = ShortArray(1280) { i ->
            (kotlin.math.sin(2.0 * Math.PI * 800.0 * i / 16000.0) * 8000.0).toInt().toShort()
        }
        // Eco mode requires 2 consecutive speech frames to reject single clicks
        assertEquals(AcousticVadGate.Decision.Sleep, gate.evaluate(voiceFrame))
        val wakeDecision = gate.evaluate(voiceFrame)
        assertTrue("Expected WakeWithPreRoll, got $wakeDecision", wakeDecision is AcousticVadGate.Decision.WakeWithPreRoll)
        val preRoll = (wakeDecision as AcousticVadGate.Decision.WakeWithPreRoll).preRoll
        assertEquals(4, preRoll.size)
        // Next frame stays active during hangover
        assertEquals(AcousticVadGate.Decision.Active, gate.evaluate(silentFrame))

        // Low-frequency 50 Hz electrical hum should NOT wake the gate (ZCR ~0.006 < 0.018)
        val humFrame = ShortArray(1280) { i ->
            (kotlin.math.sin(2.0 * Math.PI * 50.0 * i / 16000.0) * 6000.0).toInt().toShort()
        }
        assertFalse(AcousticVadGate.isHumanSpeechFrame(humFrame, ecoMode = true))
    }

    @Test
    fun acousticVadGateIgnoresSteadyRoomNoiseAndWakesOnSpeech() {
        val gate = AcousticVadGate(preRollFrames = 4, hangoverFrames = 3, ecoMode = true, calibrationFrames = 4)
        // Steady ambient room noise around rms ~0.025 (e.g. AC/fan/distant traffic in speech ZCR band)
        val roomNoise = ShortArray(1280) { i ->
            (kotlin.math.sin(2.0 * Math.PI * 650.0 * i / 16000.0) * 1150.0).toInt().toShort()
        }
        // After startup calibration absorbs the ambient floor, steady room noise MUST NOT false-trigger!
        repeat(12) {
            assertEquals(AcousticVadGate.Decision.Sleep, gate.evaluate(roomNoise))
        }
        // Genuine speech clearly above the ambient floor (~0.17 RMS) must still wake on 2 eco frames
        val voiceFrame = ShortArray(1280) { i ->
            (kotlin.math.sin(2.0 * Math.PI * 800.0 * i / 16000.0) * 8000.0).toInt().toShort()
        }
        assertEquals(AcousticVadGate.Decision.Sleep, gate.evaluate(voiceFrame))
        val decision = gate.evaluate(voiceFrame)
        assertTrue("Expected WakeWithPreRoll on speech above room noise, got $decision", decision is AcousticVadGate.Decision.WakeWithPreRoll)
    }

    @Test
    fun sovereignBrainParsesLockscreenDirectReplyAndReadMessages() {
        val replyNamed = LocalSovereignBrain.interpretNaturalCommand(
            "răspunde-i lui Alex că ajung în 5 minute"
        ) as SovereignIntent.ReplyToMessage
        assertEquals("Alex", replyNamed.recipient)
        assertEquals("ajung în 5 minute", replyNamed.message)

        val replyLast = LocalSovereignBrain.interpretNaturalCommand(
            "răspunde-i că vin acum"
        ) as SovereignIntent.ReplyToMessage
        assertEquals(null, replyLast.recipient)
        assertEquals("vin acum", replyLast.message)

        val readAll = LocalSovereignBrain.interpretNaturalCommand("citește mesajele") as SovereignIntent.ReadIncomingMessages
        assertEquals(null, readAll.senderFilter)

        val readFrom = LocalSovereignBrain.interpretNaturalCommand("ce mi-a scris Maria?") as SovereignIntent.ReadIncomingMessages
        assertEquals("Maria", readFrom.senderFilter)
    }

    @Test
    fun commandChainSplitterSplitsCompoundOrdersAndProtectsMessageConjunctions() {
        val chain = CommandChainSplitter.split(
            "pune Queen pe Spotify, dă volumul la 60, trimite mesaj lui Alex că am pornit și pune cronometru 10 minute"
        )
        assertEquals(4, chain.size)
        assertEquals("pune Queen pe Spotify", chain[0])
        assertEquals("dă volumul la 60", chain[1])
        assertEquals("trimite mesaj lui Alex că am pornit", chain[2])
        assertEquals("pune cronometru 10 minute", chain[3])

        // Conjunctions inside a message body must NOT split
        val protectedMsg = CommandChainSplitter.split("trimite mesaj lui Alex spune-i că vin cu pâine și lapte")
        assertEquals(1, protectedMsg.size)

        // Alarm "7 și jumătate" must NOT split
        val alarm = CommandChainSplitter.split("pune alarmă la 7 și jumătate")
        assertEquals(1, alarm.size)

        // Vocative wake prefix and macro definitions must NOT split
        assertEquals(1, CommandChainSplitter.split("Jarvis, unde ești?").size)
        assertEquals(1, CommandChainSplitter.split("Da, spune-i că ajung în 5 minute").size)
        assertEquals(1, CommandChainSplitter.split("când spun plec de acasă, pune Spotify și volum 70").size)
    }

    @Test
    fun sovereignBrainParsesCompleteSiriKillerSuiteIntents() {
        assertEquals(SovereignIntent.FindMyPhone, LocalSovereignBrain.interpretNaturalCommand("Jarvis, unde ești?"))
        assertEquals(SovereignIntent.StopAlert, LocalSovereignBrain.interpretNaturalCommand("Te-am găsit"))
        assertEquals(SovereignIntent.SetSentryMode(true), LocalSovereignBrain.interpretNaturalCommand("Activează modul santinelă"))
        assertEquals(SovereignIntent.SetSentryMode(false), LocalSovereignBrain.interpretNaturalCommand("Oprește santinela"))
        assertEquals(SovereignIntent.SetDrivingMode(true), LocalSovereignBrain.interpretNaturalCommand("Activează modul șofat"))
        assertEquals(SovereignIntent.SetDrivingMode(false), LocalSovereignBrain.interpretNaturalCommand("Dezactivează modul șofat"))

        assertEquals(SovereignIntent.ReadScreenArticle(scrollNext = false), LocalSovereignBrain.interpretNaturalCommand("Citește articolul"))
        assertEquals(SovereignIntent.ReadScreenArticle(scrollNext = true), LocalSovereignBrain.interpretNaturalCommand("Continuă citirea"))

        assertEquals(
            SovereignIntent.OpenVisionScanner(qrMode = false, autoSaveRag = false),
            LocalSovereignBrain.interpretNaturalCommand("Ce scrie aici?"),
        )
        assertEquals(
            SovereignIntent.OpenVisionScanner(qrMode = true, autoSaveRag = false),
            LocalSovereignBrain.interpretNaturalCommand("Scanează codul QR"),
        )
        assertEquals(
            SovereignIntent.OpenVisionScanner(qrMode = false, autoSaveRag = true),
            LocalSovereignBrain.interpretNaturalCommand("Memorează documentul"),
        )

        val macro = LocalSovereignBrain.interpretNaturalCommand(
            "când spun plec de acasă, pune Queen pe Spotify și activează modul șofat"
        ) as SovereignIntent.CreateVoiceMacro
        assertEquals("plec de acasă", macro.trigger)
        assertEquals(listOf("pune Queen pe Spotify", "activează modul șofat"), macro.steps)

        // Driving mode proactive reply
        val drivingReply = LocalSovereignBrain.interpretNaturalCommand(
            "da, spune-i că ajung în 5 minute"
        ) as SovereignIntent.ReplyToMessage
        assertEquals(null, drivingReply.recipient)
        assertEquals("ajung în 5 minute", drivingReply.message)

        // Sentry movement threshold check
        assertFalse(SentryAndFinderEngine.isMovementAlarmThreshold(0.8f))
        assertTrue(SentryAndFinderEngine.isMovementAlarmThreshold(3.2f))
    }

    @Test
    fun offlineListeningClassifiesRecoverableErrorsCorrectly() {
        assertTrue(OfflineListening.isRecoverable(OfflineListening.ERR_NO_MATCH))
        assertTrue(OfflineListening.isRecoverable(OfflineListening.ERR_SPEECH_TIMEOUT))
        assertTrue(OfflineListening.isRecoverable(OfflineListening.ERR_RECOGNIZER_BUSY))
        assertTrue(OfflineListening.isRecoverable(OfflineListening.ERR_TRANSIENT_AUDIO))
        assertTrue(OfflineListening.isRecoverable(OfflineListening.ERR_TRANSIENT_CLIENT))
        assertTrue(OfflineListening.isRecoverable(OfflineListening.ERR_TRANSIENT_NETWORK))
        assertFalse(OfflineListening.isRecoverable(OfflineListening.ERR_PERMISSION_DENIED))
        assertFalse(OfflineListening.isRecoverable("Eroare necunoscută"))
    }

    @Test
    fun siriDialogHelpersDisambiguateAndDetectConfirmations() {
        val candidates = listOf(
            ResolvedContact("Andrei Popescu", phone = "0712000001"),
            ResolvedContact("Andrei Ionescu", phone = "0712000002"),
        )
        assertEquals("Andrei Popescu", SiriMessagingDialog.pickCandidate(candidates, "primul", "primul")?.displayName)
        assertEquals("Andrei Ionescu", SiriMessagingDialog.pickCandidate(candidates, "al doilea", "al doilea")?.displayName)
        assertEquals("Andrei Ionescu", SiriMessagingDialog.pickCandidate(candidates, "Ionescu", "ionescu")?.displayName)

        assertTrue(SiriMessagingDialog.isAffirmativePhrase("da"))
        assertTrue(SiriMessagingDialog.isAffirmativePhrase("trimite"))
        assertTrue(SiriMessagingDialog.isCancelPhrase("anuleaza"))
        assertTrue(SovereignIntent.SearchMemoryAndDocs("parola wifi") == LocalSovereignBrain.interpretNaturalCommand("caută în memorie parola wifi"))
        assertTrue(SiriMessagingDialog.isChangeMessagePhrase("schimba mesajul"))
    }

    @Test
    fun generalKnowledgeAndCreativePromptsRouteToGgufNotMemoryHijack() {
        assertEquals(null, LocalSovereignBrain.interpretNaturalCommand("Ce știi despre Italia?"))
        assertEquals(null, LocalSovereignBrain.interpretNaturalCommand("Ce stii despre umanitate?"))
        assertEquals(null, LocalSovereignBrain.interpretNaturalCommand("Care este capitala Italiei?"))
        assertEquals(null, LocalSovereignBrain.interpretNaturalCommand("Care e sensul vieții?"))
        assertEquals(null, LocalSovereignBrain.interpretNaturalCommand("Scrie un eseu despre istoria Romei"))
        assertEquals(null, LocalSovereignBrain.interpretNaturalCommand("Ce este presiunea atmosferică?"))
        assertEquals(null, LocalSovereignBrain.interpretNaturalCommand("Ce altitudine are vârful Everest?"))

        // Explicit personal memory queries MUST still hit SearchMemoryAndDocs
        assertEquals(
            SovereignIntent.SearchMemoryAndDocs("cheia de la garaj"),
            LocalSovereignBrain.interpretNaturalCommand("Ce ți-am zis despre cheia de la garaj?"),
        )
        assertEquals(
            SovereignIntent.SearchMemoryAndDocs("factura de curent"),
            LocalSovereignBrain.interpretNaturalCommand("Unde am salvat factura de curent?"),
        )
    }

    @Test
    fun youtubeVideoExtractionWhatsappAliasesAndTranslatorLocalesWork() {
        val sampleHtml = """{"videoRenderer":{"videoId":"dQw4w9WgXcQ","title":{"runs":[{"text":"Test"}]}}}"""
        assertEquals("dQw4w9WgXcQ", MediaActions.extractVideoIdFromHtml(sampleHtml))
        assertEquals(null, MediaActions.extractVideoIdFromHtml("<html>no video here</html>"))

        // WhatsApp typo aliases
        val waTypo = LocalSovereignBrain.interpretNaturalCommand(
            "trimite mesaj pe whatapt lui Mama spune-i că ajung imediat"
        ) as SovereignIntent.SendWhatsApp
        assertEquals("Mama", waTypo.recipient)
        assertEquals("ajung imediat", waTypo.message)

        // Combined YouTube command stays unsplit
        val ytCombined = CommandChainSplitter.split("deschide youtube și pune muzică relaxantă")
        assertEquals(1, ytCombined.size)

        // Translator BCP-47 language tags
        assertEquals("en-US", OfflineListening.languageTagForCode("en"))
        assertEquals("de-DE", OfflineListening.languageTagForCode("de"))
        assertEquals("fr-FR", OfflineListening.languageTagForCode("fr"))
        assertEquals("es-ES", OfflineListening.languageTagForCode("es"))
        assertEquals("it-IT", OfflineListening.languageTagForCode("it"))
        assertEquals("ro-RO", OfflineListening.languageTagForCode("ro"))

        // Legacy prompt auto-migration
        val legacy = "Ești XILON JARVIS, un asistent AI local pe Android. Răspunde clar, concis și direct în limba utilizatorului."
        assertEquals(LlmPreferences.DEFAULT_SYSTEM_PROMPT, LlmPreferences.migrateIfLegacy(legacy))
        assertEquals("Prompt personalizat", LlmPreferences.migrateIfLegacy("Prompt personalizat"))
    }

    @Test
    fun customAssistantNameUpdatesWakeMatchingVoiceRenameAndIdentityReplies() {
        // Voice rename commands
        assertEquals(
            SovereignIntent.SetAssistantName("Nova"),
            LocalSovereignBrain.interpretNaturalCommand("Schimbă-ți numele în Nova"),
        )
        assertEquals(
            SovereignIntent.SetAssistantName("Alex"),
            LocalSovereignBrain.interpretNaturalCommand("De acum te cheamă Alex"),
        )
        assertEquals(
            SovereignIntent.SetAssistantName("Atlas"),
            LocalSovereignBrain.interpretNaturalCommand("Numele tău este Atlas"),
        )

        // Identity replies use the custom name instead of Jarvis
        val idReply = LocalSovereignBrain.interpretNaturalCommand("Cum te cheamă?", assistantName = "Nova") as SovereignIntent.DirectReply
        assertTrue("Expected Nova in reply: ${idReply.text}", idReply.text.contains("Nova"))
        assertFalse("Did not expect Jarvis in renamed reply: ${idReply.text}", idReply.text.contains("Jarvis"))

        val checkReply = LocalSovereignBrain.interpretNaturalCommand("Nova mă auzi?", assistantName = "Nova") as SovereignIntent.DirectReply
        assertTrue("Expected Nova in presence check: ${checkReply.text}", checkReply.text.contains("Nova"))

        // Wake phrase matching responds to custom name and ignores Jarvis when renamed
        val novaKeywords = SherpaKwsKeywords.parsePhrases(SherpaKwsKeywords.defaultPhrasesForName("Nova"))
        val novaHit = WakeController.matchWakePhrase("Hey Nova, aprinde lanterna", novaKeywords, assistantName = "Nova")
        assertEquals("aprinde lanterna", novaHit?.second)
        assertEquals(null, WakeController.matchWakePhrase("Hey Jarvis, aprinde lanterna", novaKeywords, assistantName = "Nova"))

        // Diacritic normalization in SherpaKwsKeywords for Romanian custom names
        val vocab = setOf("\u2581ST", "EF", "AN")
        assertEquals(listOf("\u2581ST", "EF", "AN"), SherpaKwsKeywords.tokenizePhrase("Ștefan", vocab))

        // Far-field shout sensitivity (~0.014 RMS speech-band signal wakes after 2 frames = 160ms,
        // filtering out single-frame switch taps while preserving the full 640ms pre-roll!)
        val turboGate = AcousticVadGate(preRollFrames = 4, hangoverFrames = 3, ecoMode = false, calibrationFrames = 5)
        val steadyAmbient = ShortArray(1280) { i ->
            (kotlin.math.sin(2.0 * Math.PI * 600.0 * i / 16000.0) * 500.0).toInt().toShort()
        }
        // 5 calibration frames + 4 more ambient frames MUST stay asleep (never false-trigger on room noise!)
        repeat(9) {
            assertEquals(AcousticVadGate.Decision.Sleep, turboGate.evaluate(steadyAmbient))
        }
        // Single 80ms tap/spike MUST NOT false-trigger
        val loudVoice = ShortArray(1280) { i ->
            (kotlin.math.sin(2.0 * Math.PI * 800.0 * i / 16000.0) * 2800.0).toInt().toShort()
        }
        assertEquals(AcousticVadGate.Decision.Sleep, turboGate.evaluate(loudVoice))
        // Sustained 2nd voice frame (160ms) wakes cleanly with pre-roll intact!
        val decision = turboGate.evaluate(loudVoice)
        assertTrue("Expected WakeWithPreRoll on sustained 2-frame far-field shout, got $decision", decision is AcousticVadGate.Decision.WakeWithPreRoll)
        assertTrue((decision as AcousticVadGate.Decision.WakeWithPreRoll).preRoll.isNotEmpty())

        // ModelStore.whisperFiles MUST NOT misidentify Sherpa KWS transducer bundles as Whisper models
        val kwsFiles = listOf(
            java.io.File("encoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx"),
            java.io.File("decoder-epoch-12-avg-2-chunk-16-left-64.onnx"),
            java.io.File("joiner-epoch-12-avg-2-chunk-16-left-64.int8.onnx"),
            java.io.File("tokens.txt"),
        )
        assertEquals(null, com.jarvis.ai.memory.ModelStore.whisperFiles(kwsFiles))
        val realWhisperFiles = listOf(
            java.io.File("tiny-encoder.int8.onnx"),
            java.io.File("tiny-decoder.int8.onnx"),
            java.io.File("tiny-tokens.txt"),
        )
        assertTrue(com.jarvis.ai.memory.ModelStore.whisperFiles(realWhisperFiles) != null)
    }

    @Test
    fun screenOcrLogicFiltersDuplicatesParsesCoordsAndProtectsSensitiveActions() {
        // Sparse / WebView / failed step triggers OCR enrichment
        assertTrue(ScreenOcrLogic.needsOcrEnrichment(elementCount = 2, readableTextLength = 120))
        assertTrue(ScreenOcrLogic.needsOcrEnrichment(elementCount = 10, readableTextLength = 12))
        assertTrue(ScreenOcrLogic.needsOcrEnrichment(elementCount = 15, readableTextLength = 300, previousStepFailed = true))
        assertFalse(ScreenOcrLogic.needsOcrEnrichment(elementCount = 12, readableTextLength = 250, previousStepFailed = false))

        // Coordinate parsing with screen bounds guard
        assertEquals(540f to 1220f, ScreenOcrLogic.parseCoordinates("540, 1220", maxWidth = 1080, maxHeight = 2400))
        assertEquals(120f to 340f, ScreenOcrLogic.parseCoordinates("x=120 y=340", maxWidth = 1080, maxHeight = 2400))
        assertEquals(null, ScreenOcrLogic.parseCoordinates("1500, 300", maxWidth = 1080, maxHeight = 2400))

        // Deduplicates items overlapping accessibility nodes and drops status bar clock / battery % noise
        val existing = listOf("Setări" to ScreenBox(40, 100, 260, 180))
        val candidates = listOf(
            OcrDetectedItem("12:45", ScreenBox(20, 10, 100, 40)),
            OcrDetectedItem("85%", ScreenBox(950, 10, 1020, 40)),
            OcrDetectedItem("Setari", ScreenBox(60, 110, 240, 170)), // overlaps Accessibility node
            OcrDetectedItem("Continuă plata", ScreenBox(100, 900, 500, 990)),
            OcrDetectedItem("Continuă plata", ScreenBox(105, 905, 505, 995)), // nearby duplicate OCR
            OcrDetectedItem("Redă acum", ScreenBox(120, 600, 420, 680)),
        )
        val filtered = ScreenOcrLogic.filterAndDeduplicateOcrItems(candidates, existing)
        assertEquals(2, filtered.size)
        assertEquals("Continuă plata", filtered[0].label)
        assertEquals("Redă acum", filtered[1].label)

        // Fuzzy diacritic-insensitive match returns center coordinates cleanly
        val matched = ScreenOcrLogic.findBestOcrMatch("reda acum", filtered)
        assertEquals("Redă acum", matched?.label)
        assertEquals(270f, matched?.bounds?.centerX ?: 0f, 0.1f)
        assertEquals(640f, matched?.bounds?.centerY ?: 0f, 0.1f)

        // Risk Guard MUST block sensitive OCR / coordinate taps
        assertTrue(OsCopilotEngine.isSensitiveAction("CLICK_OCR", "Plătește acum 199 RON", ""))
        assertTrue(OsCopilotEngine.isSensitiveAction("TAP_COORDS", "Confirmă plata comandă", ""))
        assertFalse(OsCopilotEngine.isSensitiveAction("CLICK_OCR", "Redă acum", ""))
    }

    @Test
    fun bluetoothAudioLogicManagesHandsFreeTransitionsAndVoiceCommands() {
        assertTrue(BluetoothAudioLogic.isBluetoothOutputType(BluetoothAudioLogic.TYPE_BT_A2DP))
        assertTrue(BluetoothAudioLogic.isBluetoothOutputType(BluetoothAudioLogic.TYPE_BT_SCO))
        assertTrue(BluetoothAudioLogic.isBluetoothOutputType(BluetoothAudioLogic.TYPE_BLE_HEADSET))
        assertFalse(BluetoothAudioLogic.isHandsFreeMicType(BluetoothAudioLogic.TYPE_BT_A2DP))
        assertTrue(BluetoothAudioLogic.isHandsFreeMicType(BluetoothAudioLogic.TYPE_BT_SCO))
        assertTrue(BluetoothAudioLogic.isHandsFreeMicType(BluetoothAudioLogic.TYPE_BLE_HEADSET))

        assertEquals("Galaxy Buds2 Pro", BluetoothAudioLogic.formatDeviceLabel("  Galaxy Buds2 Pro ", true))
        assertEquals("Cască / Auto Bluetooth", BluetoothAudioLogic.formatDeviceLabel(" ", true))
        assertEquals("Audio Bluetooth", BluetoothAudioLogic.formatDeviceLabel(null, false))

        // Auto-arm on connect; auto-disarm ONLY if it was auto-armed by Bluetooth (respect manual Driving Mode!)
        assertEquals(
            AutoDrivingTransition.AUTO_ENABLE,
            BluetoothAudioLogic.evaluateAutoDrivingTransition(
                autoEnabled = true,
                wasBtConnected = false,
                isBtConnected = true,
                wasAutoArmedByBt = false,
            ),
        )
        assertEquals(
            AutoDrivingTransition.AUTO_DISABLE,
            BluetoothAudioLogic.evaluateAutoDrivingTransition(
                autoEnabled = true,
                wasBtConnected = true,
                isBtConnected = false,
                wasAutoArmedByBt = true,
            ),
        )
        assertEquals(
            AutoDrivingTransition.NO_CHANGE,
            BluetoothAudioLogic.evaluateAutoDrivingTransition(
                autoEnabled = true,
                wasBtConnected = true,
                isBtConnected = false,
                wasAutoArmedByBt = false,
            ),
        )

        // Voice intent parsing for Bluetooth auto hands-free toggle
        assertEquals(
            SovereignIntent.SetBluetoothAutoMode(true),
            LocalSovereignBrain.interpretNaturalCommand("Activează mod bluetooth"),
        )
        assertEquals(
            SovereignIntent.SetBluetoothAutoMode(false),
            LocalSovereignBrain.interpretNaturalCommand("Dezactivează auto bluetooth"),
        )
    }

    @Test
    fun ggufCommandFallbackParsesRescuedCommandsAndSkipsEncyclopedicChat() {
        // Candidate gating skips pure encyclopedic / RAG queries and accepts colloquial / mispronounced commands
        assertFalse(GgufCommandFallback.shouldAttemptCommandRescue("Care este capitala Franței?"))
        assertFalse(GgufCommandFallback.shouldAttemptCommandRescue("Ce este gravitația cuantică?"))
        assertFalse(GgufCommandFallback.shouldAttemptCommandRescue("Explică-mi cum funcționează bateriile"))
        assertFalse(GgufCommandFallback.shouldAttemptCommandRescue("Întreabă documentele despre factură"))
        assertTrue(GgufCommandFallback.shouldAttemptCommandRescue("bagă blitul ăla să văd"))
        assertTrue(GgufCommandFallback.shouldAttemptCommandRescue("pune roch pe spotifai"))
        assertTrue(GgufCommandFallback.shouldAttemptCommandRescue("trezește-mă mâine la opt fără un sfert"))

        // Parses CMD/COMANDA lines cleanly into canonical commands
        assertEquals(
            "pornește lanterna",
            GgufCommandFallback.parseModelOutput("CMD: pornește lanterna", "bagă blitul ăla"),
        )
        assertEquals(
            "pune Queen pe Spotify",
            GgufCommandFallback.parseModelOutput("COMANDĂ: «pune Queen pe Spotify»", "pune quin pe spotifai"),
        )
        assertEquals(
            "alarmă 07:45",
            GgufCommandFallback.parseModelOutput("```\nCMD: alarmă 07:45\n```", "trezeste-ma la opt fara sfert"),
        )

        // Rejects CHAT replies, placeholders, refusals, and identical echo loops
        assertEquals(null, GgufCommandFallback.parseModelOutput("CHAT", "povestește-mi ceva"))
        assertEquals(null, GgufCommandFallback.parseModelOutput("CMD: deschide <aplicație>", "deschide ceva"))
        assertEquals(null, GgufCommandFallback.parseModelOutput("CMD: bagă blitul ăla", "bagă blitul ăla"))
        assertEquals(null, GgufCommandFallback.parseModelOutput("Nu pot face asta.", "bagă blitul ăla"))

        // End-to-end verification: rescued commands resolve through fixed LocalSovereignBrain intents
        val rescuedLight = GgufCommandFallback.parseModelOutput("CMD: pornește lanterna", "bagă blitul")!!
        assertEquals(SovereignIntent.ToggleFlashlightOn, LocalSovereignBrain.interpretNaturalCommand(rescuedLight))

        val rescuedMusic = GgufCommandFallback.parseModelOutput("CMD: pune Queen pe Spotify", "pune quin pa spotifi")!!
        assertEquals(
            SovereignIntent.PlayMusic("Queen", MusicSource.SPOTIFY),
            LocalSovereignBrain.interpretNaturalCommand(rescuedMusic),
        )
    }

    @Test
    fun biometricPpgEngineExtractsRealPulseHrvStressAndRejectsMissingFinger() {
        // 1. Hemoglobin spectral finger detection
        assertTrue(BiometricPpgLogic.isFingerPresent(210f, 58f, 38f))
        assertTrue(BiometricPpgLogic.isFingerPresent(252f, 165f, 130f))
        assertFalse(BiometricPpgLogic.isFingerPresent(12f, 10f, 9f))
        assertFalse(BiometricPpgLogic.isFingerPresent(225f, 222f, 220f))

        // 2. Session without finger must stay in WAITING_FOR_FINGER and NEVER fabricate BPM
        val session = BiometricPpgSession()
        val noFinger = session.onFrame(1000L, 220f, 218f, 215f)
        assertEquals(BiometricPhase.WAITING_FOR_FINGER, noFinger.phase)
        assertEquals(null, noFinger.bpm)

        // 3. Synthetic 72 BPM PPG signal (1.20 Hz) with respiratory envelope over 12.6 seconds
        val samples72 = (0..378).map { idx ->
            val tSec = idx / 30.0
            val jitterPhase = 0.04 * kotlin.math.sin(2.0 * Math.PI * 0.25 * tSec)
            val cardiac = 3.2 * kotlin.math.sin(2.0 * Math.PI * 1.20 * tSec + jitterPhase) +
                0.8 * kotlin.math.sin(4.0 * Math.PI * 1.20 * tSec)
            val respiratoryDrift = 1.4 * kotlin.math.sin(2.0 * Math.PI * 0.25 * tSec)
            BiometricSample(
                timestampMs = (tSec * 1000.0).toLong(),
                redMean = (212.0 + cardiac + respiratoryDrift).toFloat(),
                greenMean = 62f,
                blueMean = 42f,
            )
        }
        val reading72 = BiometricPpgLogic.analyzeSamples(samples72)
        assertEquals(BiometricPhase.COMPLETED, reading72.phase)
        assertTrue(reading72.fingerDetected)
        assertTrue("Expected ~72 BPM, got ${reading72.bpm}", (reading72.bpm ?: 0) in 70..74)
        assertTrue("Expected non-null HRV, got ${reading72.hrvRmssdMs}", (reading72.hrvRmssdMs ?: 0) >= 8)
        assertTrue("Expected valid stress 5..98, got ${reading72.stressScore}", (reading72.stressScore ?: 0) in 5..98)
        assertTrue("Expected high SNR quality, got ${reading72.signalQualityPercent}", reading72.signalQualityPercent >= 50)
        assertTrue(reading72.summary != null)
        assertTrue(reading72.waveform.isNotEmpty())

        // 4. Synthetic 108 BPM PPG signal (1.80 Hz) over 12.6 seconds
        val samples108 = (0..378).map { idx ->
            val tSec = idx / 30.0
            val cardiac = 2.8 * kotlin.math.sin(2.0 * Math.PI * 1.80 * tSec)
            BiometricSample(
                timestampMs = (tSec * 1000.0).toLong(),
                redMean = (205.0 + cardiac).toFloat(),
                greenMean = 58f,
                blueMean = 38f,
            )
        }
        val reading108 = BiometricPpgLogic.analyzeSamples(samples108)
        assertEquals(BiometricPhase.COMPLETED, reading108.phase)
        assertTrue("Expected ~108 BPM, got ${reading108.bpm}", (reading108.bpm ?: 0) in 105..111)

        // 5. Voice commands for scanning vs querying saved pulse
        assertEquals(SovereignIntent.OpenBiometricScanner, LocalSovereignBrain.interpretNaturalCommand("Măsoară-mi pulsul"))
        assertEquals(SovereignIntent.OpenBiometricScanner, LocalSovereignBrain.interpretNaturalCommand("Tricorder"))
        assertEquals(SovereignIntent.OpenBiometricScanner, LocalSovereignBrain.interpretNaturalCommand("Verifică nivelul de stres"))
        assertEquals(
            SovereignIntent.SearchMemoryAndDocs("puls biometric"),
            LocalSovereignBrain.interpretNaturalCommand("Care a fost pulsul meu?"),
        )
    }

    @Test
    fun youtubeMusicCommandsParseCleanlyAndStayUnchained() {
        assertEquals(
            SovereignIntent.PlayMusic("", MusicSource.YOUTUBE),
            LocalSovereignBrain.interpretNaturalCommand("pune muzică pe YouTube"),
        )
        assertEquals(
            SovereignIntent.PlayMusic("", MusicSource.YOUTUBE),
            LocalSovereignBrain.interpretNaturalCommand("pune muzică de pe YouTube"),
        )
        assertEquals(
            SovereignIntent.PlayMusic("", MusicSource.YOUTUBE),
            LocalSovereignBrain.interpretNaturalCommand("dă play la muzica de pe YouTube"),
        )
        assertEquals(
            SovereignIntent.PlayMusic("", MusicSource.YOUTUBE),
            LocalSovereignBrain.interpretNaturalCommand("dă play pe YouTube"),
        )
        assertEquals(
            SovereignIntent.PlayMusic("", MusicSource.YOUTUBE),
            LocalSovereignBrain.interpretNaturalCommand("deschide YouTube și pune muzică"),
        )
        assertEquals(
            SovereignIntent.PlayMusic("Queen", MusicSource.YOUTUBE),
            LocalSovereignBrain.interpretNaturalCommand("pune Queen de pe YouTube"),
        )
        val chained = CommandChainSplitter.split("caută Queen pe YouTube și dă play")
        assertEquals(listOf("caută Queen pe YouTube și dă play"), chained)
        assertEquals(
            SovereignIntent.PlayMusic("Queen", MusicSource.YOUTUBE),
            LocalSovereignBrain.interpretNaturalCommand(chained.single()),
        )
    }

    @Test
    fun liveWebAndNewsParsersAndIntentsWork() {
        // 1. RSS parsing with CDATA, HTML entities, Google News publisher suffix & deduplication
        val sampleRss = """
            <rss><channel><title>Google News</title>
            <item><title>Descoperire importantă în știință &amp; AI - Digi24</title><source>Digi24</source></item>
            <item><title><![CDATA[Descoperire importantă în știință & AI - Digi24]]></title><source>Digi24</source></item>
            <item><title><![CDATA[Misiune spațială nouă lansată azi &#39;Live&#39;]]></title></item>
            </channel></rss>
        """.trimIndent()
        val parsed = LiveWebAndNewsEngine.parseRssHeadlines(sampleRss, defaultSource = "Feed", maxItems = 5)
        assertEquals(2, parsed.size)
        assertEquals("Descoperire importantă în știință & AI", parsed[0].title)
        assertEquals("Digi24", parsed[0].source)
        assertEquals("Misiune spațială nouă lansată azi 'Live'", parsed[1].title)

        // 2. Weather JSON parsing
        val sampleWeather = """
            {"current_condition":[{"temp_C":"18","FeelsLikeC":"17","humidity":"62","windspeedKmph":"11","lang_ro":[{"value":"Parțial înnorat"}]}],
             "nearest_area":[{"areaName":[{"value":"Cluj-Napoca"}]}],
             "weather":[{"mintempC":"10","maxtempC":"21"}]}
        """.trimIndent()
        val weather = LiveWebAndNewsEngine.parseWttrWeatherJson(sampleWeather, "Cluj")!!
        assertEquals("Cluj-Napoca", weather.location)
        assertEquals("18", weather.tempC)
        assertEquals("Parțial înnorat", weather.descRo)
        assertEquals("10", weather.minC)
        assertEquals("21", weather.maxC)

        // 3. Wikipedia summary JSON parsing (accept standard, reject disambiguation)
        val wikiOk = LiveWebAndNewsEngine.parseWikipediaSummaryJson(
            """{"type":"standard","title":"România","extract":"România este un stat situat în sud-estul Europei Centrale, pe cursul inferior al Dunării."}"""
        )
        assertEquals("România", wikiOk?.first)
        assertEquals(
            null,
            LiveWebAndNewsEngine.parseWikipediaSummaryJson(
                """{"type":"disambiguation","title":"Test","extract":"Acesta este un termen cu mai multe sensuri diferite și lungi."}"""
            ),
        )

        // 4. Natural Romanian live intents
        assertEquals(
            SovereignIntent.FetchLiveNews(NewsCategory.WORLD, null),
            LocalSovereignBrain.interpretNaturalCommand("ce s-a întâmplat în lume"),
        )
        assertEquals(
            SovereignIntent.FetchLiveNews(NewsCategory.TECH, null),
            LocalSovereignBrain.interpretNaturalCommand("ultimele știri din tehnologie"),
        )
        assertEquals(
            SovereignIntent.FetchLiveNews(NewsCategory.TOP, "Tesla"),
            LocalSovereignBrain.interpretNaturalCommand("știri despre Tesla"),
        )
        assertEquals(
            SovereignIntent.FetchLiveNews(NewsCategory.TOP, null),
            LocalSovereignBrain.interpretNaturalCommand("noutăți din România"),
        )
        assertEquals(
            SovereignIntent.FetchWeather("Cluj"),
            LocalSovereignBrain.interpretNaturalCommand("cum e vremea în Cluj?"),
        )
        assertEquals(
            SovereignIntent.FetchWeather(null),
            LocalSovereignBrain.interpretNaturalCommand("vremea"),
        )
        assertEquals(
            SovereignIntent.SearchLiveWeb("istoria Sibiului"),
            LocalSovereignBrain.interpretNaturalCommand("caută pe internet istoria Sibiului"),
        )

        // 5. Fast GGUF fallback guard preserves KV cache on questions & stays compact
        assertFalse(GgufCommandFallback.shouldAttemptCommandRescue("ce s-a întâmplat în lume"))
        assertFalse(GgufCommandFallback.shouldAttemptCommandRescue("cum e vremea?"))
        assertFalse(GgufCommandFallback.shouldAttemptCommandRescue("spune-mi o poveste scurtă"))
        assertFalse(GgufCommandFallback.shouldAttemptCommandRescue("ultimele știri"))
        assertFalse(GgufCommandFallback.shouldAttemptCommandRescue("cât e cursul euro"))
        assertTrue(GgufCommandFallback.shouldAttemptCommandRescue("bagă blitul"))
        assertTrue(GgufCommandFallback.shouldAttemptCommandRescue("pune quin pa spotifi"))
        assertTrue(
            "Expected compact rescue prompt (<650 chars), got ${GgufCommandFallback.buildPrompt("bagă blitul").length}",
            GgufCommandFallback.buildPrompt("bagă blitul").length < 650,
        )
        assertTrue(LiveWebAndNewsEngine.looksLikeCurrentEventsQuestion("Spune-mi ce s-a întâmplat în lume azi"))
        assertFalse(LiveWebAndNewsEngine.looksLikeCurrentEventsQuestion("Scrie un poem despre stele"))
    }

    @Test
    fun calculatorFixesUnaryPowerPrecedenceAndSmallPrecision() {
        assertEquals("-4", LocalCalculator.evaluate("-2^2"))
        assertEquals("4", LocalCalculator.evaluate("(-2)^2"))
        assertEquals("512", LocalCalculator.evaluate("2^3^2"))
        assertEquals("0.125", LocalCalculator.evaluate("2^-3"))
        assertEquals("0.000000001", LocalCalculator.evaluate("1 / 1000000000"))
    }

    @Test
    fun siriMessagingDialogRejectsQualifiedAffirmations() {
        assertFalse(SiriMessagingDialog.isAffirmativePhrase("da dar schimba mesajul"))
        assertFalse(SiriMessagingDialog.isAffirmativePhrase("da dar modifica"))
        assertFalse(SiriMessagingDialog.isAffirmativePhrase("da alt mesaj"))
        assertFalse(SiriMessagingDialog.isAffirmativePhrase("da stai"))
        assertTrue(SiriMessagingDialog.isChangeMessagePhrase("da dar schimba mesajul"))
        assertTrue(SiriMessagingDialog.isAffirmativePhrase("da"))
        assertTrue(SiriMessagingDialog.isAffirmativePhrase("da trimite"))
        assertTrue(SiriMessagingDialog.isAffirmativePhrase("da te rog"))
        assertTrue(SiriMessagingDialog.isNegativePhrase("nu mai trimite"))
    }

    @Test
    fun notificationCacheScrubsMultilineAndExpandedSensitiveOtps() {
        assertTrue(LocalNotificationCache.isSensitiveOtp("Codul tău de verificare\neste 482910"))
        assertTrue(LocalNotificationCache.isSensitiveOtp("Security alert\n2FA code: 913042"))
        assertTrue(LocalNotificationCache.isSensitiveOtp("Confirmare tranzacție card 1234"))
        assertTrue(LocalNotificationCache.isSensitiveOtp("CVV bancar 4921"))
        assertFalse(LocalNotificationCache.isSensitiveOtp("Salut, ne vedem la ora 18?"))
        assertFalse(LocalNotificationCache.isSensitiveOtp("Ai 2 mesaje noi de la Andrei"))
    }

    @Test
    fun bridgeRejectsUserinfoOutOfRangeLanAndFakeLocalDomains() {
        LocalBridge.validateEndpointUrl("http://192.168.10.20:8123")
        LocalBridge.validateEndpointUrl("http://172.16.0.5:8123")
        LocalBridge.validateEndpointUrl("http://10.0.0.15:8123")
        LocalBridge.validateEndpointUrl("http://jarvis.local:8080")
        assertThrows(IllegalArgumentException::class.java) {
            LocalBridge.validateEndpointUrl("http://admin:secret@192.168.1.50:8123")
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalBridge.validateEndpointUrl("http://172.32.0.1:8123")
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalBridge.validateEndpointUrl("http://192.168.999.1:8123")
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalBridge.validateEndpointUrl("http://evil.local.example.com")
        }
    }

    @Test
    fun sovereignBrainBlocksNegatedActionsButPreservesReminders() {
        assertEquals(null, LocalSovereignBrain.interpretNaturalCommand("nu deschide YouTube"))
        assertEquals(null, LocalSovereignBrain.interpretNaturalCommand("nu pune muzică"))
        assertEquals(null, LocalSovereignBrain.interpretNaturalCommand("nu aprinde lanterna"))
        assertEquals(null, LocalSovereignBrain.interpretNaturalCommand("nu suna pe Andrei"))
        assertEquals(null, LocalSovereignBrain.interpretNaturalCommand("nu trimite mesaj lui Maria"))
        assertEquals(
            SovereignIntent.AddTask("cumpăr pâine"),
            LocalSovereignBrain.interpretNaturalCommand("nu uita să cumpăr pâine"),
        )
    }

    @Test
    fun inferenceCoordinatorEnforcesPriorityWatchdogAndCancelOwnership() {
        var now = 1_000L
        val coordinator = InferenceCoordinator(maxQueueSize = 2, clockMs = { now })
        assertEquals(InferenceStage.IDLE, coordinator.stage)

        val r1 = coordinator.reserve(InferencePriority.INTERACTIVE, timeoutMs = 5_000L)!!
        assertTrue(coordinator.isCurrent(r1))
        assertEquals(InferenceStage.ROUTING, coordinator.stage)

        // Queue a background job then an interactive job; interactive must run before background
        val rBg = coordinator.reserve(InferencePriority.BACKGROUND, timeoutMs = 10_000L)!!
        val rFg = coordinator.reserve(InferencePriority.INTERACTIVE, timeoutMs = 10_000L)!!
        assertEquals(2, coordinator.queueDepth())
        assertFalse(coordinator.tryActivate(rBg))

        // Watchdog triggers after deadline
        now = 6_500L
        assertEquals(r1, coordinator.checkWatchdog())
        assertEquals(InferenceStage.CANCELLING, coordinator.stage)

        val metrics = NativeInferenceMetrics(
            tokenizeMs = 12,
            prefillMs = 80,
            ttftMs = 95,
            decodeMs = 200,
            promptTokens = 40,
            generatedTokens = 10,
            cacheHitTokens = 28,
            cancelled = true,
        )
        val t1 = coordinator.complete(r1, metrics)!!
        assertTrue(t1.timedOut)
        assertTrue(t1.cancelled)
        assertTrue(t1.toSafeLogLine().contains("kvHit=28"))

        // Interactive request is activated ahead of background request
        assertFalse(coordinator.tryActivate(rBg))
        assertTrue(coordinator.tryActivate(rFg))
        coordinator.updateStage(rFg, InferenceStage.DECODING)
        assertEquals(InferenceStage.DECODING, coordinator.stage)
        val tFg = coordinator.complete(rFg, NativeInferenceMetrics(generatedTokens = 5, decodeMs = 100))!!
        assertEquals(InferenceStage.COMPLETED, tFg.stage)
        assertFalse(tFg.cancelled)

        // Cancel background request before activation
        assertTrue(coordinator.cancel(rBg))
        assertFalse(coordinator.tryActivate(rBg))
        assertEquals(InferenceStage.IDLE, coordinator.stage)
    }

    @Test
    fun speechChunksHandlesZeroAndNegativeLimitsSafely() {
        val parts = SpeechChunks.split("text lung de test", first = 0, max = 0)
        assertTrue(parts.isNotEmpty())
        assertEquals("textlungdetest", parts.joinToString(""))

        val (first, rest) = SpeechChunks.take("abc def", -5)
        assertEquals("a", first)
        assertEquals("bc def", rest)
    }

    @Test
    fun biometricSummaryFormatsUnavailableMetricsHonestly() {
        val summary = BiometricScanSummary(
            bpm = 72,
            hrvRmssdMs = null,
            stressScore = null,
            stressLabel = "Indisponibil",
            respiratoryRate = null,
            signalQualityPercent = 40,
            durationSec = 12,
            advice = BiometricPpgLogic.buildAdvice(72, null),
        )
        val badge = summary.formatCompactBadge()
        assertTrue(badge.contains("72 BPM"))
        assertTrue(badge.contains("HRV N/A"))
        assertTrue(badge.contains("Stres est. N/A"))
        assertFalse(badge.contains("32"))
        assertFalse(badge.contains("34"))
        assertFalse(badge.contains("15"))

        val spoken = summary.formatSpokenReport()
        assertTrue(spoken.contains("indisponibilă"))
        assertFalse(spoken.contains("15 respirații"))
    }

    @Test
    fun inferenceExpiredQueueAndRecoveryKeepOwnerUntilAck() {
        var now = 1000L
        val c = InferenceCoordinator(clockMs = { now })
        val active = c.reserve(timeoutMs = 5000)!!
        val queued = c.reserve(timeoutMs = 1000)!!
        now = 2100
        assertFalse(c.tryActivate(queued))
        assertTrue(c.isCancelled(queued))
        now = 6000
        assertEquals(active, c.checkWatchdog())
        now = 11000
        assertEquals(null, c.checkWatchdog())
        assertEquals(InferenceStage.RECOVERING, c.stage)
        assertEquals(null, c.reserve())
        assertEquals(active, c.activeRequestId)
        assertTrue(c.complete(active)!!.cancelled)
        assertEquals(InferenceStage.IDLE, c.stage)
    }

    @Test
    fun shortChatAndUnsafeModelCommandsAbstain() {
        assertFalse(GgufCommandFallback.shouldAttemptCommandRescue("Salut Jarvis"))
        assertFalse(GgufCommandFallback.shouldAttemptCommandRescue("Italia este frumoasă"))
        assertFalse(GgufCommandFallback.shouldAttemptCommandRescue("nu porni lanterna"))
        assertTrue(GgufCommandFallback.shouldAttemptCommandRescue("bagă blitul"))
        assertEquals(null, GgufCommandFallback.parseModelOutput("CMD: pc rm -rf /", "deschide ceva"))
        assertEquals(null, GgufCommandFallback.parseModelOutput("CMD: trimite mesaj lui Ion", "pune ceva"))
    }

    @Test
    fun confirmationExpiresAndRequiresUnambiguousAffirmation() {
        val confirmation = PendingConfirmation(command = "test", risk = ActionRisk.LOW, title = "test", reason = "test", createdAtNanos = 100L)
        assertFalse(confirmation.isExpired(59_000_000_100L))
        assertTrue(confirmation.isExpired(60_000_000_100L))
        assertFalse(SiriMessagingDialog.isAffirmativePhrase("da trimite altceva"))
        assertTrue(SiriMessagingDialog.isAffirmativePhrase("da te rog"))
    }
}
