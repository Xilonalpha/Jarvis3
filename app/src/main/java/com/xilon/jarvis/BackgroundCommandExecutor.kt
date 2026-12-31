package com.xilon.jarvis

import android.app.ActivityManager
import android.content.Context
import android.os.BatteryManager
import android.os.StatFs
import android.os.SystemClock
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

data class BackgroundExecResult(
    val spokenReply: String,
    val expectFollowUp: Boolean = false,
    val openActivityAction: String? = null,
    val deferredAsync: Boolean = false,
)

/**
 * 100% Local Always-On Background Command Executor.
 *
 * Runs directly inside [WakeWordForegroundService] using `Context` — so XILON can hear and execute
 * flashlight, volume, music, WhatsApp (Siri multi-turn!), SMS, Gmail, calls, alarms, timers,
 * apps, macros, chained commands, screen reading, sensors, tasks, RAG, and LAN bridges WHILE
 * THE USER IS IN ANY OTHER APP (Chrome, Instagram, YouTube, Home Screen, or locked screen)
 * without forcing the user out of their current app!
 */
class BackgroundCommandExecutor(private val context: Context) {
    private val memory = LocalMemory(context)
    private val vectorStore = LocalVectorStore(context)
    private val tasksVault = LocalTasksVault(context)
    private val macroStore = VoiceMacroStore(context)
    private val bridge = LocalBridge(context)
    private val sensorFusion = SensorFusionEngine(context)
    private val siriDialog = SiriMessagingDialog(context, memory)
    private val bgWorker = Executors.newSingleThreadExecutor()
    private val sentryEngine = SentryAndFinderEngine(
        context = context,
        onSentryTriggered = { alert -> onAsyncSpokenMessage?.invoke(alert) },
    )

    var onAsyncSpokenMessage: ((String) -> Unit)? = null
    var onAsyncExecResult: ((BackgroundExecResult) -> Unit)? = null

    @Volatile
    private var pendingQuickReplySession: XilonNotificationListener.ReplySession? = null

    @Volatile
    private var pendingQuickReplyArmedAtMs: Long = 0L

    fun armNotificationQuickReply(session: XilonNotificationListener.ReplySession) {
        pendingQuickReplySession = session
        pendingQuickReplyArmedAtMs = SystemClock.elapsedRealtime()
    }

    fun clearPendingNotificationReply() {
        pendingQuickReplySession = null
        pendingQuickReplyArmedAtMs = 0L
    }

    fun isDialogActive(): Boolean = siriDialog.isActive()

    fun cancelDialog() {
        clearPendingNotificationReply()
        siriDialog.cancel()
    }

    fun execute(rawInput: String): BackgroundExecResult {
        val text = rawInput.trim()
        if (text.isEmpty()) {
            return BackgroundExecResult("Nu am auzit comanda.", expectFollowUp = false)
        }
        val lower = text.lowercase(Locale.ROOT)
        val norm = LocalSovereignBrain.normalizeDiacritics(lower)

        // 0. If a Siri multi-turn WhatsApp/SMS/Gmail/Call dialog is active, route this turn directly to it!
        if (siriDialog.isActive()) {
            clearPendingNotificationReply()
            return when (val out = siriDialog.handleTurn(text)) {
                is SiriDialogOutcome.Prompt -> BackgroundExecResult(out.spokenPrompt, expectFollowUp = true)
                is SiriDialogOutcome.Completed -> BackgroundExecResult(out.spokenReply, expectFollowUp = false)
                is SiriDialogOutcome.NeedContactsPermission -> BackgroundExecResult(
                    "Deschide XILON Holo și acordă permisiunea la Contacte ca să găsesc persoana ${out.recipientQuery}.",
                    expectFollowUp = false,
                )
            }
        }

        // 0.2. If a proactive notification quick-reply window is active, accept direct dictation or cancellation
        val quickSession = pendingQuickReplySession
        if (quickSession != null) {
            val fresh = (SystemClock.elapsedRealtime() - pendingQuickReplyArmedAtMs) <= 25_000L
            clearPendingNotificationReply()
            if (fresh) {
                val cleanNorm = norm.replace(Regex("[?!.,;:]+"), " ").replace(Regex("\\s+"), " ").trim()
                if (SiriMessagingDialog.isCancelPhrase(cleanNorm) || SiriMessagingDialog.isNegativePhrase(cleanNorm)) {
                    return BackgroundExecResult("Am anulat răspunsul.", expectFollowUp = false)
                }
                val currentName = JarvisSettings.loadAssistantName(context)
                if (LocalSovereignBrain.interpretNaturalCommand(text, assistantName = currentName) == null &&
                    executeDeterministic(text, lower) == null
                ) {
                    val sent = XilonNotificationListener.tryDirectReply(
                        context = context,
                        senderQuery = quickSession.senderName,
                        message = text,
                        packageHint = quickSession.packageName,
                    )
                    if (sent != null) {
                        return BackgroundExecResult(sent, expectFollowUp = false)
                    }
                }
            }
        }

        // 0.5 Explicit UI-only requests (Hologram / XILON app / Camera OCR/QR scanner)
        if (norm in setOf("deschide holograma", "holograma", "mod holograma", "deschide xilon", "deschide jarvis")) {
            return BackgroundExecResult(
                spokenReply = "Deschid XILON Holograma.",
                openActivityAction = ACTION_OPEN_HOLOGRAM,
            )
        }

        // 1. Custom Voice Macros
        macroStore.findMatch(text)?.let { macro ->
            val replies = executeSafeChain(macro.steps)
            return BackgroundExecResult(
                spokenReply = "Macro «${macro.triggerPhrase}»: ${replies.joinToString(" ")}",
                expectFollowUp = false,
            )
        }

        // 2. Multi-Command Voice Chaining ("aprinde lanterna și dă volumul la 70")
        val chain = CommandChainSplitter.split(text)
        if (chain.size > 1) {
            val replies = executeSafeChain(chain)
            return BackgroundExecResult(
                spokenReply = replies.joinToString(" "),
                expectFollowUp = false,
            )
        }

        return executeSingleStep(text)
    }

    private fun executeSafeChain(steps: List<String>): List<String> {
        val replies = mutableListOf<String>()
        for ((index, step) in steps.take(6).withIndex()) {
            if (LocalRiskGuard.classify(step) != ActionRisk.LOW || bridge.isBridgeCommand(step)) {
                replies += "${index + 1}) Lanț oprit. Execută separat comanda în aplicație și confirmă dacă este necesar."
                break
            }
            val result = executeSingleStep(step)
            replies += "${index + 1}) ${result.spokenReply}"
            if (result.expectFollowUp || result.deferredAsync || result.openActivityAction != null || siriDialog.isActive()) break
        }
        return replies
    }

    private fun executeSingleStep(text: String): BackgroundExecResult {
        if (LocalRiskGuard.classify(text) != ActionRisk.LOW) {
            return BackgroundExecResult("Această comandă necesită confirmare. Deschide aplicația și execut-o separat.")
        }
        executeFixedStep(text)?.let { return it }

        val currentName = JarvisSettings.loadAssistantName(context)
        val activeModel = NativeModelRegistry.activeModel
        if (activeModel != null && onAsyncExecResult != null && GgufCommandFallback.shouldAttemptCommandRescue(text)) {
            bgWorker.execute {
                val prefs = NativeModelRegistry.activePrefs
                val ctx = if (prefs.contextPreset in listOf(512, 1024, 2048)) prefs.contextPreset else 1024
                val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(2)
                val rescuedCmd = GgufCommandFallback.rescueCommandWithModel(
                    model = activeModel,
                    rawInput = text,
                    decodeThreads = (cores / 2).coerceIn(2, 4),
                    batchThreads = (cores * 3 / 4).coerceIn(3, 6),
                    contextSize = ctx,
                    priority = InferencePriority.BACKGROUND,
                )
                val finalResult = if (rescuedCmd != null) {
                    BackgroundExecResult("Am interpretat comanda «$rescuedCmd». Deschide aplicația și confirmă înainte de execuție.")
                } else {
                    BackgroundExecResult(conversationalOfflineReply(text, currentName))
                }
                onAsyncExecResult?.invoke(finalResult)
            }
            return BackgroundExecResult("", deferredAsync = true)
        }

        // Conversational offline fallback
        return BackgroundExecResult(conversationalOfflineReply(text, currentName))
    }

    private fun conversationalOfflineReply(text: String, assistantName: String): String =
        LocalSovereignBrain.respondConversationalOffline(
            rawInput = text,
            persona = VoicePersona.SOL,
            sensorSnapshot = sensorFusion.refreshNow(),
            pendingTaskCount = tasksVault.pending().size,
            memoryCount = memory.allEntries().size,
            hasLocalDocs = false,
            assistantName = assistantName,
        )

    private fun executeFixedStep(text: String): BackgroundExecResult? {
        val lower = text.lowercase(Locale.ROOT)

        // LAN Bridge (Home Assistant / PC Agent)
        if (bridge.isBridgeCommand(text)) {
            bgWorker.execute {
                val res = runCatching { bridge.execute(text) }.getOrElse { "Eroare LAN: ${it.message}" }
                onAsyncSpokenMessage?.invoke(res)
            }
            return BackgroundExecResult("Execut comanda pe rețeaua locală.")
        }

        val currentName = JarvisSettings.loadAssistantName(context)

        // Natural Sovereign Intent Engine (100% local, <5ms)
        val intent = LocalSovereignBrain.interpretNaturalCommand(text, assistantName = currentName)
        if (intent != null) {
            return handleIntent(intent)
        }

        // Direct deterministic Android / Media / Accessibility / Telemetry commands
        val direct = executeDeterministic(text, lower)
        if (direct != null) {
            return BackgroundExecResult(direct)
        }

        return null
    }

    private fun handleIntent(intent: SovereignIntent): BackgroundExecResult = when (intent) {
        is SovereignIntent.DirectReply -> BackgroundExecResult(intent.text)
        is SovereignIntent.DispatchCommand -> {
            val res = executeDeterministic(intent.command, intent.command.lowercase(Locale.ROOT))
                ?: "Comanda nu a putut fi executată."
            BackgroundExecResult(res)
        }
        is SovereignIntent.ToggleFlashlightOn -> BackgroundExecResult(DeviceActions(context).setTorch(true))
        is SovereignIntent.ToggleFlashlightOff -> BackgroundExecResult(DeviceActions(context).setTorch(false))
        is SovereignIntent.PlayMusic -> BackgroundExecResult(MediaActions(context).playMusic(intent.query, intent.source))
        is SovereignIntent.SendWhatsApp -> wrapDialog(
            siriDialog.startWhatsApp(intent.recipient, intent.message, requireConfirmation = true)
        )
        is SovereignIntent.SendSms -> wrapDialog(
            siriDialog.startSms(intent.recipient, intent.message, requireConfirmation = true)
        )
        is SovereignIntent.SendGmail -> wrapDialog(
            siriDialog.startGmail(intent.recipient, intent.subject, intent.body, requireConfirmation = true)
        )
        is SovereignIntent.CallContact -> wrapDialog(
            siriDialog.startCall(intent.recipient)
        )
        is SovereignIntent.ReplyToMessage -> {
            val direct = XilonNotificationListener.tryDirectReply(
                context = context,
                senderQuery = intent.recipient,
                message = intent.message,
            )
            when {
                direct != null -> BackgroundExecResult(direct)
                !intent.recipient.isNullOrBlank() -> wrapDialog(
                    siriDialog.startWhatsApp(intent.recipient, intent.message, requireConfirmation = true)
                )
                !XilonNotificationListener.isEnabledInSettings(context) -> BackgroundExecResult(
                    "Activează Direct Reply din fila Sistem a aplicației XILON Holo pentru răspunsuri directe în fundal."
                )
                else -> BackgroundExecResult("Nu există niciun mesaj recent în notificări la care să răspund.")
            }
        }
        is SovereignIntent.ReadIncomingMessages -> BackgroundExecResult(
            XilonNotificationListener.formatIncomingMessagesSpoken(intent.senderFilter)
        )
        SovereignIntent.ReadSensors -> BackgroundExecResult(sensorFusion.refreshNow().formatSpokenReport())
        is SovereignIntent.AddTask -> {
            val item = tasksVault.add(intent.title)
            XilonHudWidgetProvider.refreshAll(context)
            BackgroundExecResult("Am adăugat pe listă: ${item.title}.")
        }
        is SovereignIntent.CompleteTask -> {
            val done = tasksVault.completeMatching(intent.query)
            if (done != null) XilonHudWidgetProvider.refreshAll(context)
            BackgroundExecResult(
                if (done != null) "Am bifat sarcina: ${done.title}."
                else "Nu am găsit sarcina „${intent.query}”."
            )
        }
        SovereignIntent.ReadTasks -> BackgroundExecResult(tasksVault.spokenSummary())
        is SovereignIntent.RememberFact -> {
            val ok = runCatching { memory.remember(intent.key, intent.value) }.getOrDefault(false)
            if (ok) {
                runCatching {
                    vectorStore.upsertDocument(
                        docId = "mem:${intent.key}",
                        title = intent.key,
                        category = LocalVectorStore.CATEGORY_MEMORY,
                        text = "${intent.key}: ${intent.value}",
                    )
                }
                BackgroundExecResult("Am reținut local: ${intent.key} — ${intent.value}.")
            } else {
                BackgroundExecResult("Nu am putut salva în memorie.")
            }
        }
        is SovereignIntent.SearchMemoryAndDocs -> {
            val hit = runCatching { vectorStore.search(intent.query, limit = 1, minScore = 0.22f) }
                .getOrDefault(emptyList())
                .firstOrNull()
            if (hit != null) {
                BackgroundExecResult("Din memoria ta locală: ${hit.content.take(240)}")
            } else {
                val needle = LocalSovereignBrain.normalizeDiacritics(intent.query.lowercase(Locale.ROOT))
                val memMatch = memory.allEntries().entries.firstOrNull { (k, v) ->
                    LocalSovereignBrain.normalizeDiacritics("$k $v".lowercase(Locale.ROOT)).contains(needle)
                }
                BackgroundExecResult(
                    if (memMatch != null) "Din memoria ta: ${memMatch.key} este ${memMatch.value}."
                    else "Nu am găsit informații salvate despre ${intent.query}."
                )
            }
        }
        is SovereignIntent.RunRoutine -> BackgroundExecResult(runRoutine(intent.routine))
        SovereignIntent.FindMyPhone -> BackgroundExecResult(sentryEngine.triggerPhoneFinder())
        SovereignIntent.StopAlert -> {
            sentryEngine.stopPhoneFinder()
            val msg = if (sentryEngine.sentryArmed) sentryEngine.stopSentry() else null
            BackgroundExecResult(msg ?: "Am oprit alarma și semnalul sonor.")
        }
        is SovereignIntent.SetSentryMode -> BackgroundExecResult(
            if (intent.enabled) sentryEngine.startSentry() else sentryEngine.stopSentry()
        )
        is SovereignIntent.SetDrivingMode -> {
            context.getSharedPreferences("jarvis_vendor", Context.MODE_PRIVATE)
                .edit()
                .putBoolean(BluetoothAudioRouter.PREF_PROACTIVE_DRIVING, intent.enabled)
                .putBoolean(BluetoothAudioRouter.PREF_BT_AUTO_ARMED_DRIVING, false)
                .apply()
            BackgroundExecResult(
                if (intent.enabled) "Mod Șofat Proactiv activat." else "Mod Șofat Proactiv oprit."
            )
        }
        is SovereignIntent.SetBluetoothAutoMode -> {
            val prefs = context.getSharedPreferences("jarvis_vendor", Context.MODE_PRIVATE)
            val btState = BluetoothAudioRouter.get(context).currentState()
            prefs.edit().putBoolean(BluetoothAudioRouter.PREF_AUTO_BT_HANDS_FREE, intent.enabled).apply()
            if (intent.enabled && btState.connected) {
                prefs.edit()
                    .putBoolean(BluetoothAudioRouter.PREF_PROACTIVE_DRIVING, true)
                    .putBoolean(BluetoothAudioRouter.PREF_BT_AUTO_ARMED_DRIVING, true)
                    .apply()
            }
            BackgroundExecResult(
                when {
                    intent.enabled && btState.connected ->
                        "Mod Auto Hands-Free Bluetooth activat pe ${btState.deviceName ?: "dispozitivul conectat"}."
                    intent.enabled ->
                        "Mod Auto Hands-Free Bluetooth activat. Se va porni automat când conectezi căștile sau mașina."
                    else ->
                        "Mod Auto Hands-Free Bluetooth oprit."
                }
            )
        }
        is SovereignIntent.ReadScreenArticle -> {
            if (intent.scrollNext) {
                LocalScreen.scrollAndReadNext { pageText -> onAsyncSpokenMessage?.invoke(pageText) }
                BackgroundExecResult("Derulez la pagina următoare...")
            } else {
                BackgroundExecResult(
                    LocalScreen.extractReadableArticle()
                        ?: "Nu am găsit text de citit pe ecran. Verifică Serviciul de Accesibilitate XILON Holo."
                )
            }
        }
        is SovereignIntent.OpenVisionScanner -> BackgroundExecResult(
            spokenReply = "Deschid camera OCR și QR în XILON Holo.",
            openActivityAction = if (intent.qrMode) ACTION_OPEN_VISION_QR else ACTION_OPEN_VISION_OCR,
        )
        SovereignIntent.OpenBiometricScanner -> BackgroundExecResult(
            spokenReply = "Deschid Tricorderul Biometric XILON. Așază degetul pe camera principală și bliț.",
            openActivityAction = ACTION_OPEN_BIOMETRIC_SCANNER,
        )
        is SovereignIntent.CreateVoiceMacro -> runCatching { macroStore.upsert(intent.trigger, intent.steps) }.fold(
            onSuccess = { BackgroundExecResult("Am salvat macro-ul «${it.triggerPhrase}» cu ${it.steps.size} pași.") },
            onFailure = { BackgroundExecResult("Nu am putut salva macro-ul: ${it.message}") },
        )
        is SovereignIntent.DeleteVoiceMacro -> {
            val ok = macroStore.deleteByTrigger(intent.trigger)
            BackgroundExecResult(if (ok) "Am șters macro-ul «${intent.trigger}»." else "Macro negăsit.")
        }
        SovereignIntent.ListVoiceMacros -> {
            val all = macroStore.all()
            BackgroundExecResult(
                if (all.isEmpty()) "Nu ai macro-uri salvate."
                else "Ai ${all.size} macro-uri: " + all.joinToString(", ") { it.triggerPhrase }
            )
        }
        is SovereignIntent.SetAssistantName -> {
            val savedName = JarvisSettings.saveAssistantName(context, intent.name)
            val updatedKeywords = SherpaKwsKeywords.defaultPhrasesForName(savedName)
            context.getSharedPreferences("jarvis_wake", Context.MODE_PRIVATE)
                .edit().putString("keywords", updatedKeywords).apply()
            WakeWordForegroundService.reloadConfig(context)
            BackgroundExecResult("Perfect! De acum mă numesc $savedName. Mă poți striga cu $savedName sau Hey $savedName.")
        }
        is SovereignIntent.FetchLiveNews -> {
            bgWorker.execute {
                val res = LiveWebAndNewsEngine.fetchNews(category = intent.category, query = intent.query, maxItems = 4)
                    ?.summaryText
                    ?: "Nu am putut prelua știrile acum. Verifică conexiunea la internet."
                if (onAsyncExecResult != null) {
                    onAsyncExecResult?.invoke(BackgroundExecResult(res))
                } else {
                    onAsyncSpokenMessage?.invoke(res)
                }
            }
            BackgroundExecResult("", deferredAsync = true)
        }
        is SovereignIntent.FetchWeather -> {
            val city = intent.city ?: memory.allEntries()["oras"] ?: memory.allEntries()["oraș"] ?: "Bucuresti"
            bgWorker.execute {
                val res = LiveWebAndNewsEngine.fetchWeather(city)
                    ?.summaryText
                    ?: "Nu am putut obține vremea pentru $city acum. Verifică conexiunea la internet."
                if (onAsyncExecResult != null) {
                    onAsyncExecResult?.invoke(BackgroundExecResult(res))
                } else {
                    onAsyncSpokenMessage?.invoke(res)
                }
            }
            BackgroundExecResult("", deferredAsync = true)
        }
        is SovereignIntent.SearchLiveWeb -> {
            bgWorker.execute {
                val res = LiveWebAndNewsEngine.fetchWebSummary(intent.query)
                    ?.summaryText
                    ?: "Nu am găsit rezultate live pentru „${intent.query}”."
                if (onAsyncExecResult != null) {
                    onAsyncExecResult?.invoke(BackgroundExecResult(res))
                } else {
                    onAsyncSpokenMessage?.invoke(res)
                }
            }
            BackgroundExecResult("", deferredAsync = true)
        }
    }

    private fun wrapDialog(outcome: SiriDialogOutcome): BackgroundExecResult = when (outcome) {
        is SiriDialogOutcome.Prompt -> BackgroundExecResult(outcome.spokenPrompt, expectFollowUp = true)
        is SiriDialogOutcome.Completed -> BackgroundExecResult(outcome.spokenReply, expectFollowUp = false)
        is SiriDialogOutcome.NeedContactsPermission -> BackgroundExecResult(
            "Deschide aplicația XILON Holo și acordă permisiunea la Contacte ca să pot căuta persoana ${outcome.recipientQuery}.",
            expectFollowUp = false,
        )
    }

    private fun executeDeterministic(q: String, lower: String): String? = when {
        lower.startsWith("calculează ") || lower.startsWith("calculeaza ") || lower.startsWith("calc ") -> {
            val expr = q.substringAfter(" ").trim()
            runCatching { "$expr face ${LocalCalculator.evaluate(expr)}." }.getOrElse { "Expresie invalidă." }
        }
        lower == "înapoi" || lower == "inapoi" ->
            if (LocalScreen.performBack()) "Înapoi." else "Serviciul de accesibilitate nu este activat."
        lower == "acasă" || lower == "acasa" ->
            if (LocalScreen.performHome()) "Ecran principal." else "Serviciul de accesibilitate nu este activat."
        lower == "aplicații recente" || lower == "aplicatii recente" ->
            if (LocalScreen.performRecents()) "Aplicații recente." else "Serviciul de accesibilitate nu este activat."
        lower == "notificări" || lower == "notificari" ->
            if (LocalScreen.openNotifications()) "Bara de notificări deschisă." else "Serviciul de accesibilitate nu este activat."
        lower == "setări rapide" || lower == "setari rapide" ->
            if (LocalScreen.openQuickSettings()) "Setările rapide au fost deschise." else "Serviciul de accesibilitate nu este activat."
        lower == "derulează jos" || lower == "deruleaza jos" ->
            if (LocalScreen.scrollScreen(true)) "Derulat în jos." else "Nu am putut derula."
        lower == "derulează sus" || lower == "deruleaza sus" ->
            if (LocalScreen.scrollScreen(false)) "Derulat în sus." else "Nu am putut derula."
        lower.startsWith("apasă ") || lower.startsWith("apasa ") ->
            LocalScreen.clickByText(q.substringAfter(" "))
        lower == "captură de ecran" || lower == "captura de ecran" || lower == "screenshot" ->
            if (LocalScreen.takeScreenshot()) "Captură de ecran realizată." else "Activează Accesibilitate XILON Holo pentru captură de ecran."
        lower == "blochează ecranul" || lower == "blocheaza ecranul" ->
            if (LocalScreen.lockScreen()) "Ecran blocat." else "Activează Accesibilitate XILON Holo pentru blocare ecran."
        lower.startsWith("scrie pe ecran ") ->
            LocalScreen.typeText(q.substring("scrie pe ecran ".length).trim())
        lower.startsWith("tastează ") || lower.startsWith("tasteaza ") ||
            lower.startsWith("dictează ") || lower.startsWith("dicteaza ") ->
            LocalScreen.typeText(q.substringAfter(" ").trim())
        lower == "ora" -> DateFormat.getTimeInstance(DateFormat.SHORT).format(Date())
        lower == "data" -> SimpleDateFormat("EEEE, d MMMM yyyy", Locale("ro", "RO")).format(Date())
        lower == "baterie" -> {
            val bm = context.getSystemService(BatteryManager::class.java)
            val pct = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            if (pct != null && pct in 0..100) "Bateria este la $pct la sută." else "Nivel baterie indisponibil."
        }
        lower == "ram" -> {
            val info = ActivityManager.MemoryInfo()
            context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(info)
            "Memorie RAM liberă: ${info.availMem / 1048576} megabytes."
        }
        lower == "stocare" -> {
            val freeMb = StatFs(context.filesDir.path).availableBytes / 1048576
            "Spațiu liber: $freeMb megabytes."
        }
        else -> PlatformControl.execute(context, q)
            ?: MediaActions(context).execute(q)
            ?: DeviceActions(context).execute(q)
    }

    private fun runRoutine(routine: TacticalRoutine): String = when (routine) {
        TacticalRoutine.BRIEFING -> {
            val now = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date())
            val bm = context.getSystemService(BatteryManager::class.java)
            val pct = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            val bat = if (pct != null && pct in 0..100) "$pct la sută" else "indisponibilă"
            val net = DeviceActions(context).networkStatus()
            val pending = tasksVault.pending()
            val tasksLine = if (pending.isEmpty()) "Nu ai sarcini restante." else "Ai ${pending.size} sarcini active."
            "Briefing XILON. Este ora $now, bateria la $bat. $net. $tasksLine"
        }
        TacticalRoutine.FOCUS -> {
            MediaActions(context).execute("pause")
            DeviceActions(context).execute("cronometru 1500")
            "Mod Focus activat: pauză media și cronometru 25 de minute."
        }
        TacticalRoutine.NIGHT -> {
            MediaActions(context).execute("volum 15")
            if (DeviceActions.isTorchEnabled()) DeviceActions(context).setTorch(false)
            "Mod Noapte activat. Volum la 15 la sută și lanterna oprită."
        }
        TacticalRoutine.DIAGNOSTIC -> {
            val bm = context.getSystemService(BatteryManager::class.java)
            val pct = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            val net = DeviceActions(context).networkStatus()
            "Diagnostic rapid: Baterie ${pct ?: 0}%, $net. ${sensorFusion.refreshNow().formatSpokenReport()}"
        }
    }

    fun close() {
        sentryEngine.close()
        sensorFusion.stop()
        runCatching { vectorStore.close() }
        bgWorker.shutdownNow()
    }

    companion object {
        const val ACTION_OPEN_HOLOGRAM = "open_hologram"
        const val ACTION_OPEN_VISION_OCR = "open_vision_ocr"
        const val ACTION_OPEN_VISION_QR = "open_vision_qr"
        const val ACTION_OPEN_BIOMETRIC_SCANNER = "open_biometric_scanner"
    }
}
