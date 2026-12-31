package com.xilon.jarvis

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

/**
 * Always-On Siri-Grade Background Voice Foreground Service (`foregroundServiceType="microphone"`).
 *
 * Keeps listening while you are in ANY other app (Chrome, Instagram, YouTube, WhatsApp, Home Screen)
 * or while the phone sits locked on the table:
 * - Say "Jarvis, aprinde lanterna" / "Jarvis, dă volumul la 70" / "Jarvis, trimite mesaj pe WhatsApp"
 *   -> executes DIRECTLY in the background WITHOUT kicking you out of your current app!
 * - Supports full multi-turn Siri-style WhatsApp / SMS / Gmail / Call conversations right over
 *   any app ("Cui vrei să îi trimit?" -> "Ce mesaj?" -> "Îl trimit?" -> "Da").
 * - Automatically re-arms Wake Word after every turn and never shuts itself down on transient errors.
 */
class WakeWordForegroundService : Service() {
    private var wakeController: WakeController? = null
    private var cpuWakeLock: PowerManager.WakeLock? = null
    private var offlineVoice: OfflineVoice? = null
    private var offlineListening: OfflineListening? = null
    private var commandExecutor: BackgroundCommandExecutor? = null
    private var bluetoothRouter: BluetoothAudioRouter? = null
    private val serviceHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var serviceDestroyed = false
    @Volatile
    private var handlingVoiceSession = false
    private var pendingFollowUpListen = false
    private var silentTimeoutOnMiss = false
    private var followUpNoMatchCount = 0
    private var btListenerInitialized = false
    private var lastBtConnected = false

    private val btListener: (BluetoothAudioState) -> Unit = { btState ->
        serviceHandler.post {
            if (!serviceDestroyed) {
                handleBluetoothStateUpdate(btState)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            isRunning = false
            startedAutomatically = false
            stopSelf()
            return
        }
        createChannel()
        val activeName = JarvisSettings.loadAssistantName(applicationContext)
        val notif = buildNotification("Ascultare activă peste orice aplicație • Spune «$activeName» + comanda...")
        val startedFg = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceCompat.startForeground(
                    this,
                    NOTIF_ID,
                    notif,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
                )
            } else {
                startForeground(NOTIF_ID, notif)
            }
            true
        }.getOrElse {
            LocalNotificationCache.add("WakeService", "Restricție Android", it.message ?: "Serviciul microfon trebuie pornit cu aplicația deschisă.")
            false
        }
        if (!startedFg) {
            isRunning = false
            startedAutomatically = false
            stopSelf()
            return
        }

        isRunning = true
        acquireCpuWakeLock()

        val savedPersonaId = getSharedPreferences("jarvis_voice", Context.MODE_PRIVATE)
            .getString("persona", VoicePersona.SOL.id)
        val persona = VoicePersona.fromId(savedPersonaId)

        offlineVoice = OfflineVoice(applicationContext).apply {
            setPersona(persona)
            onAllFinished = {
                serviceHandler.post {
                    if (serviceDestroyed) return@post
                    if (pendingFollowUpListen) {
                        pendingFollowUpListen = false
                        listenForFollowUpCommand()
                    } else if (handlingVoiceSession) {
                        handlingVoiceSession = false
                        scheduleRearmWake(350L)
                    }
                }
            }
        }
        offlineListening = OfflineListening(applicationContext)
        commandExecutor = BackgroundCommandExecutor(applicationContext).apply {
            onAsyncSpokenMessage = { msg ->
                serviceHandler.post {
                    if (!serviceDestroyed) {
                        speakAndFinish(msg, expectFollowUp = false)
                    }
                }
            }
            onAsyncExecResult = { asyncRes ->
                serviceHandler.post {
                    if (!serviceDestroyed) {
                        finishBackgroundExecResult(asyncRes)
                    }
                }
            }
        }
        bluetoothRouter = BluetoothAudioRouter.get(applicationContext).also {
            it.addListener(btListener)
        }
        XilonNotificationListener.onBackgroundIncomingMessage = { session ->
            serviceHandler.post {
                handleBackgroundIncomingMessage(session)
            }
        }
        startWakeLoop()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            startedAutomatically = false
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_RELOAD_WAKE) {
            if (!handlingVoiceSession) {
                wakeController?.stop()
                wakeController = null
                startWakeLoop()
            }
            return START_STICKY
        }
        if (intent?.hasExtra(EXTRA_AUTO_STARTED) == true) {
            startedAutomatically = intent.getBooleanExtra(EXTRA_AUTO_STARTED, false)
        }
        if (wakeController == null && !handlingVoiceSession) {
            startWakeLoop()
        }
        return START_STICKY
    }

    private fun startWakeLoop() {
        if (serviceDestroyed || handlingVoiceSession) return
        serviceHandler.removeCallbacksAndMessages(null)
        offlineListening?.close()

        val activeName = JarvisSettings.loadAssistantName(applicationContext)
        val defaultPhrases = SherpaKwsKeywords.defaultPhrasesForName(activeName)
        val prefs = getSharedPreferences("jarvis_wake", Context.MODE_PRIVATE)
        val phrases = SherpaKwsKeywords.parsePhrases(
            prefs.getString("keywords", defaultPhrases) ?: defaultPhrases
        )
        val threshold = prefs.getFloat("threshold", SherpaKwsKeywords.DEFAULT_THRESHOLD)
        val isCharging = WakeController.isDeviceCharging(applicationContext)

        wakeController?.stop()
        wakeController = WakeController(
            context = applicationContext,
            keywords = phrases,
            assistantName = activeName,
            threshold = threshold,
            farFieldBoost = true,
            ecoVadMode = !isCharging,
            onDetected = { keyword, engine, inlineCommand ->
                serviceHandler.post {
                    if (serviceDestroyed) return@post
                    handleWakeDetected(keyword, engine, inlineCommand)
                }
            },
            onStatus = { msg ->
                serviceHandler.post {
                    if (serviceDestroyed || handlingVoiceSession) return@post
                    val saved = WakePowerStats.cpuSavedPercent()
                    val enriched = if (saved > 0) "$msg • Eco $saved%" else msg
                    updateNotification(enriched)
                    if (msg.contains("Permisiunea", ignoreCase = true)) {
                        LocalNotificationCache.add("WakeService", "Status", msg)
                        stopSelf()
                    } else if (msg.startsWith("WakeWord:") || msg.startsWith("ONNX") || msg == "Ascultare oprită.") {
                        LocalNotificationCache.add("WakeService", "Re-armare", msg)
                        scheduleRearmWake(2_000L)
                    }
                }
            },
        ).also { it.start() }
    }

    private fun handleWakeDetected(keyword: String, engine: String, inlineCommand: String?) {
        handlingVoiceSession = true
        followUpNoMatchCount = 0
        silentTimeoutOnMiss = false
        serviceHandler.removeCallbacksAndMessages(null)
        wakeController?.stop()
        wakeController = null

        val summary = if (inlineCommand.isNullOrBlank()) {
            "Detectat «$keyword» ($engine)"
        } else {
            "«$keyword» → $inlineCommand"
        }
        LocalNotificationCache.add("WakeService", "Comandă Fundal", summary)
        wakeScreenBriefly()
        ensureFarFieldSpeakerVolume()

        if (!inlineCommand.isNullOrBlank()) {
            executeBackgroundCommand(inlineCommand)
        } else {
            updateNotification("Te ascult... spune comanda acum")
            speakAndFinish("Da, te ascult!", expectFollowUp = true)
        }
    }

    private fun handleBluetoothStateUpdate(btState: BluetoothAudioState) {
        val prefs = getSharedPreferences("jarvis_vendor", Context.MODE_PRIVATE)
        val autoBtEnabled = prefs.getBoolean(BluetoothAudioRouter.PREF_AUTO_BT_HANDS_FREE, true)
        val wasBtAutoArmed = prefs.getBoolean(BluetoothAudioRouter.PREF_BT_AUTO_ARMED_DRIVING, false)
        val firstRun = !btListenerInitialized
        val prevConnected = if (firstRun) false else lastBtConnected
        btListenerInitialized = true
        lastBtConnected = btState.connected

        val transition = BluetoothAudioLogic.evaluateAutoDrivingTransition(
            autoEnabled = autoBtEnabled,
            wasBtConnected = prevConnected,
            isBtConnected = btState.connected,
            wasAutoArmedByBt = wasBtAutoArmed,
        )
        when (transition) {
            AutoDrivingTransition.AUTO_ENABLE -> {
                prefs.edit()
                    .putBoolean(BluetoothAudioRouter.PREF_PROACTIVE_DRIVING, true)
                    .putBoolean(BluetoothAudioRouter.PREF_BT_AUTO_ARMED_DRIVING, true)
                    .apply()
                val label = btState.deviceName ?: "dispozitiv Bluetooth"
                LocalNotificationCache.add("Bluetooth", "Hands-Free Activ", "Conectat la $label")
                if (!firstRun && !handlingVoiceSession) {
                    handlingVoiceSession = true
                    wakeController?.stop()
                    wakeController = null
                    updateNotification("Mod Hands-Free Bluetooth: $label")
                    speakAndFinish("Mod Hands-Free activat pe $label.", expectFollowUp = false)
                }
            }
            AutoDrivingTransition.AUTO_DISABLE -> {
                prefs.edit()
                    .putBoolean(BluetoothAudioRouter.PREF_PROACTIVE_DRIVING, false)
                    .putBoolean(BluetoothAudioRouter.PREF_BT_AUTO_ARMED_DRIVING, false)
                    .apply()
                LocalNotificationCache.add("Bluetooth", "Hands-Free Oprit", "Dispozitiv Bluetooth deconectat")
            }
            AutoDrivingTransition.NO_CHANGE -> Unit
        }
    }

    private fun handleBackgroundIncomingMessage(session: XilonNotificationListener.ReplySession) {
        if (serviceDestroyed || handlingVoiceSession) return
        val prefs = getSharedPreferences("jarvis_vendor", Context.MODE_PRIVATE)
        val proactive = prefs.getBoolean(BluetoothAudioRouter.PREF_PROACTIVE_DRIVING, false)
        if (!proactive) return

        handlingVoiceSession = true
        followUpNoMatchCount = 0
        silentTimeoutOnMiss = true
        serviceHandler.removeCallbacksAndMessages(null)
        wakeController?.stop()
        wakeController = null
        commandExecutor?.armNotificationQuickReply(session)

        val announcement = "Mesaj nou pe ${session.appLabel} de la ${session.senderName}: ${session.lastMessage.take(115)}. Spune răspunsul sau anulează."
        LocalNotificationCache.add("Hands-Free", "${session.senderName} (${session.appLabel})", session.lastMessage.take(120))
        updateNotification("Mesaj de la ${session.senderName} • Te ascult răspunsul...")
        speakAndFinish(announcement, expectFollowUp = true)
    }

    private fun executeBackgroundCommand(commandText: String) {
        val executor = commandExecutor ?: run {
            handlingVoiceSession = false
            scheduleRearmWake(400L)
            return
        }
        updateNotification("Execut: $commandText")
        val result = runCatching { executor.execute(commandText) }.getOrElse {
            BackgroundExecResult("Eroare execuție: ${it.message}")
        }
        if (result.deferredAsync) {
            updateNotification("Interpretez cu GGUF: ${commandText.take(60)}...")
            return
        }
        LocalNotificationCache.add("XILON Fundal", commandText.take(48), result.spokenReply.take(140))
        finishBackgroundExecResult(result)
    }

    private fun finishBackgroundExecResult(result: BackgroundExecResult) {
        // Only bring MainActivity to foreground if user explicitly asked for a visual-only UI mode
        // (Hologram or Camera Vision OCR/QR). Everything else executes seamlessly over other apps!
        if (result.openActivityAction != null) {
            launchMainActivityForUiAction(result.openActivityAction)
            handlingVoiceSession = false
            scheduleRearmWake(1_500L)
            return
        }

        updateNotification(result.spokenReply.take(90))
        speakAndFinish(result.spokenReply, expectFollowUp = result.expectFollowUp)
    }

    private fun speakAndFinish(text: String, expectFollowUp: Boolean) {
        if (serviceDestroyed) return
        val voice = offlineVoice
        if (voice == null || text.isBlank()) {
            if (expectFollowUp) {
                listenForFollowUpCommand()
            } else {
                handlingVoiceSession = false
                scheduleRearmWake(350L)
            }
            return
        }

        pendingFollowUpListen = expectFollowUp
        val savedPersonaId = getSharedPreferences("jarvis_voice", Context.MODE_PRIVATE)
            .getString("persona", VoicePersona.SOL.id)
        val err = voice.speak(text, VoicePersona.fromId(savedPersonaId))
        if (err != null) {
            // TTS unavailable -> proceed immediately without stalling
            pendingFollowUpListen = false
            if (expectFollowUp) {
                listenForFollowUpCommand()
            } else {
                handlingVoiceSession = false
                scheduleRearmWake(450L)
            }
        } else {
            // Safety watchdog in case TTS engine never fires onDone
            val watchdogMs = (text.length * 90L).coerceIn(5_000L, 18_000L)
            serviceHandler.postDelayed({
                if (!serviceDestroyed && handlingVoiceSession) {
                    if (pendingFollowUpListen) {
                        pendingFollowUpListen = false
                        listenForFollowUpCommand()
                    }
                }
            }, watchdogMs)
        }
    }

    private fun listenForFollowUpCommand() {
        if (serviceDestroyed) return
        val listener = offlineListening ?: run {
            handlingVoiceSession = false
            scheduleRearmWake(400L)
            return
        }
        val btRouter = bluetoothRouter
        val useBtMic = btRouter?.latestState?.hasHandsFreeMic == true
        if (useBtMic) {
            btRouter?.acquireVoiceCaptureRoute()
        }
        updateNotification(if (useBtMic) "Te ascult prin microfonul Bluetooth..." else "Te ascult comanda...")
        listener.listen(
            result = { transcript ->
                serviceHandler.post {
                    btRouter?.releaseVoiceCaptureRoute()
                    if (serviceDestroyed) return@post
                    silentTimeoutOnMiss = false
                    val clean = transcript.trim()
                    if (clean.isEmpty()) {
                        handleFollowUpMiss()
                    } else {
                        followUpNoMatchCount = 0
                        executeBackgroundCommand(clean)
                    }
                }
            },
            error = { err ->
                serviceHandler.post {
                    btRouter?.releaseVoiceCaptureRoute()
                    if (serviceDestroyed) return@post
                    if (err == OfflineListening.ERR_PERMISSION_DENIED) {
                        silentTimeoutOnMiss = false
                        handlingVoiceSession = false
                        stopSelf()
                    } else if (err == OfflineListening.ERR_OFFLINE_UNAVAILABLE) {
                        silentTimeoutOnMiss = false
                        commandExecutor?.cancelDialog()
                        speakAndFinish(err, expectFollowUp = false)
                    } else {
                        handleFollowUpMiss()
                    }
                }
            },
            preferOffline = true,
        )
    }

    private fun handleFollowUpMiss() {
        followUpNoMatchCount++
        if (silentTimeoutOnMiss) {
            silentTimeoutOnMiss = false
            commandExecutor?.clearPendingNotificationReply()
            commandExecutor?.cancelDialog()
            handlingVoiceSession = false
            val activeName = JarvisSettings.loadAssistantName(applicationContext)
            updateNotification("Ascultare activă peste orice aplicație • Spune «$activeName»...")
            scheduleRearmWake(400L)
            return
        }
        val inDialog = commandExecutor?.isDialogActive() == true
        if (inDialog && followUpNoMatchCount <= 1) {
            // Give the user one more turn during a Siri WhatsApp/SMS dialog before cancelling
            speakAndFinish("Nu am auzit. Poți repeta, sau spune anulează.", expectFollowUp = true)
        } else {
            commandExecutor?.cancelDialog()
            handlingVoiceSession = false
            val activeName = JarvisSettings.loadAssistantName(applicationContext)
            updateNotification("Ascultare activă peste orice aplicație • Spune «$activeName»...")
            scheduleRearmWake(400L)
        }
    }

    private fun scheduleRearmWake(delayMs: Long) {
        serviceHandler.removeCallbacksAndMessages(null)
        serviceHandler.postDelayed({
            if (!serviceDestroyed && isRunning && !handlingVoiceSession) {
                startWakeLoop()
            }
        }, delayMs)
    }

    private fun launchMainActivityForUiAction(action: String) {
        val launch = Intent(this, MainActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            )
            putExtra(EXTRA_WAKE_TRIGGERED, true)
            putExtra(EXTRA_WAKE_LAUNCH_TOKEN, issueWakeLaunchToken())
            putExtra(EXTRA_UI_ACTION, action)
            putExtra(EXTRA_FROM_BACKGROUND_SERVICE, true)
        }
        LocalScreen.startActivitySafe(this, launch)
    }

    private fun acquireCpuWakeLock() {
        runCatching {
            val pm = getSystemService(PowerManager::class.java) ?: return
            cpuWakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "xilon:wake_farfield").apply {
                setReferenceCounted(false)
                acquire(6L * 60L * 60L * 1000L)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun wakeScreenBriefly() {
        runCatching {
            val pm = getSystemService(PowerManager::class.java) ?: return
            if (!pm.isInteractive) {
                val screenLock = pm.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                    "xilon:wake_screen",
                )
                screenLock.acquire(6_000L)
            }
        }
    }

    private fun ensureFarFieldSpeakerVolume() {
        // Never blast headphone/car Bluetooth users at forced 72% speaker volume!
        if (bluetoothRouter?.latestState?.connected == true) return
        runCatching {
            val am = getSystemService(AudioManager::class.java) ?: return
            val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val current = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            val target = (maxVol * 0.72f).toInt().coerceAtLeast(1)
            if (current < target) {
                am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
            }
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        runCatching {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "XILON Wake Word Fundal",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Ascultare continuă peste orice aplicație pentru execuție vocală instant."
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, WakeWordForegroundService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_waveform)
            .setContentTitle("XILON Holo — Ascultare Fundal")
            .setContentText(text)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openIntent)
            .addAction(0, "Oprește", stopIntent)
            .build()
    }

    private fun updateNotification(text: String) {
        runCatching {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            nm.notify(NOTIF_ID, buildNotification(text))
        }
    }

    override fun onDestroy() {
        serviceDestroyed = true
        handlingVoiceSession = false
        pendingFollowUpListen = false
        silentTimeoutOnMiss = false
        XilonNotificationListener.onBackgroundIncomingMessage = null
        bluetoothRouter?.releaseVoiceCaptureRoute()
        bluetoothRouter?.removeListener(btListener)
        bluetoothRouter = null
        serviceHandler.removeCallbacksAndMessages(null)
        wakeController?.stop()
        wakeController = null
        offlineListening?.close()
        offlineListening = null
        offlineVoice?.close()
        offlineVoice = null
        commandExecutor?.close()
        commandExecutor = null
        runCatching {
            if (cpuWakeLock?.isHeld == true) cpuWakeLock?.release()
        }
        cpuWakeLock = null
        isRunning = false
        startedAutomatically = false
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "xilon_wake_fgs"
        private const val NOTIF_ID = 4107
        const val ACTION_STOP = "com.aistudio.xilonholo.jrvs.action.STOP_WAKE_SERVICE"
        const val ACTION_RELOAD_WAKE = "com.aistudio.xilonholo.jrvs.action.RELOAD_WAKE_SERVICE"
        const val EXTRA_WAKE_TRIGGERED = "extra_wake_triggered"
        const val EXTRA_WAKE_LAUNCH_TOKEN = "extra_wake_launch_token"
        private val wakeLaunchLock = Any()
        private var wakeLaunchToken: String? = null
        private var wakeLaunchExpiry: Long = 0L

        private fun issueWakeLaunchToken(): String = synchronized(wakeLaunchLock) {
            java.util.UUID.randomUUID().toString().also {
                wakeLaunchToken = it
                wakeLaunchExpiry = android.os.SystemClock.elapsedRealtime() + 15_000L
            }
        }

        internal fun consumeWakeLaunchToken(candidate: String?): Boolean = synchronized(wakeLaunchLock) {
            if (candidate == null || candidate != wakeLaunchToken ||
                android.os.SystemClock.elapsedRealtime() >= wakeLaunchExpiry) return@synchronized false
            wakeLaunchToken = null
            wakeLaunchExpiry = 0L
            true
        }
        const val EXTRA_WAKE_KEYWORD = "extra_wake_keyword"
        const val EXTRA_WAKE_INLINE_COMMAND = "extra_wake_inline_command"
        const val EXTRA_FROM_BACKGROUND_SERVICE = "extra_from_background_service"
        const val EXTRA_UI_ACTION = "extra_ui_action"
        const val EXTRA_AUTO_STARTED = "extra_auto_started"

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        var startedAutomatically: Boolean = false
            private set

        fun start(context: Context, autoStarted: Boolean = false): Boolean {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                return false
            }
            val intent = Intent(context, WakeWordForegroundService::class.java).apply {
                putExtra(EXTRA_AUTO_STARTED, autoStarted)
            }
            return runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
                true
            }.getOrDefault(false)
        }

        fun reloadConfig(context: Context) {
            if (!isRunning) return
            val intent = Intent(context, WakeWordForegroundService::class.java).setAction(ACTION_RELOAD_WAKE)
            runCatching { context.startService(intent) }
        }

        fun stop(context: Context) {
            startedAutomatically = false
            runCatching {
                context.stopService(Intent(context, WakeWordForegroundService::class.java))
            }
        }
    }
}
