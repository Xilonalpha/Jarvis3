package com.xilon.jarvis

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

data class UiNodeSummary(
    val index: Int,
    val label: String,
    val type: String,
    val clickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    val bounds: Rect,
    val isOcr: Boolean = false,
)

data class UiTreeSnapshot(
    val packageName: String,
    val elements: List<UiNodeSummary>,
    val readableText: String,
    val usedOcr: Boolean = false,
) {
    fun toCompactPromptString(maxElements: Int = 36): String {
        val sb = StringBuilder()
        sb.append("App activă: ").append(packageName)
        if (usedOcr) sb.append(" [Accessibility + Screen OCR]")
        sb.append('\n')
        elements.take(maxElements).forEach { el ->
            val flags = buildList {
                if (el.editable) add("INPUT")
                if (el.clickable) add("CLICK")
                if (el.scrollable) add("SCROLL")
            }.joinToString(",")
            val typeTag = if (el.isOcr) "OCR_${el.type}" else el.type
            sb.append("[#").append(el.index).append("] ")
                .append(typeTag).append(if (flags.isNotEmpty()) "($flags)" else "")
                .append(": ").append(el.label.take(90)).append('\n')
        }
        return sb.toString().trim()
    }
}

class LocalScreen : AccessibilityService() {

    companion object {
        @Volatile
        private var active: LocalScreen? = null

        fun isConnected(): Boolean = active != null

        fun snapshot(): String? = active?.readScreen()

        fun performBack(): Boolean = active?.performGlobalAction(GLOBAL_ACTION_BACK) == true

        fun performHome(): Boolean = active?.performGlobalAction(GLOBAL_ACTION_HOME) == true

        fun performRecents(): Boolean = active?.performGlobalAction(GLOBAL_ACTION_RECENTS) == true

        fun openNotifications(): Boolean = active?.performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS) == true

        fun openQuickSettings(): Boolean = active?.performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS) == true

        fun scrollScreen(forward: Boolean): Boolean = active?.performScroll(forward) == true

        fun clickByText(label: String): String {
            val svc = active ?: return "Serviciul de accesibilitate XILON Holo nu este activat."
            return svc.findAndClick(label.trim())
        }

        fun takeScreenshot(): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            active?.performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT) == true
        } else {
            false
        }

        fun lockScreen(): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            active?.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) == true
        } else {
            false
        }

        fun typeText(text: String): String {
            val svc = active ?: return "Serviciul de accesibilitate XILON Holo nu este activat."
            return svc.setFocusedInputText(text)
        }

        fun startActivitySafe(context: android.content.Context, intent: android.content.Intent): Boolean {
            intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            val svc = active
            if (svc != null) {
                val ok = runCatching {
                    svc.startActivity(intent)
                    true
                }.getOrDefault(false)
                if (ok) return true
            }
            return runCatching {
                context.startActivity(intent)
                true
            }.getOrDefault(false)
        }

        fun scheduleAutoSend(delayMs: Long = 1100L, pendingMessage: String? = null) {
            val svc = active ?: return
            val handler = Handler(Looper.getMainLooper())
            val attemptDelays = listOf(
                delayMs,
                delayMs + 800L,
                delayMs + 1700L,
                delayMs + 2700L,
                delayMs + 3900L,
                delayMs + 5300L,
            )
            var sent = false
            attemptDelays.forEach { d ->
                handler.postDelayed({
                    if (!sent && active === svc) {
                        if (svc.tryClickSendAction(pendingMessage)) {
                            sent = true
                        }
                    }
                }, d)
            }
        }

        /**
         * Accessibility autoplay helper for YouTube / YouTube Music:
         * - On `directVideoLaunch = true`: only clicks an explicit paused Play button and NEVER falls
         *   through to video cards (so it cannot misclick a related video under the player).
         * - On `directVideoLaunch = false`: also taps the first real non-ad video item in search results.
         */
        fun scheduleAutoPlayYouTube(delayMs: Long = 1400L, directVideoLaunch: Boolean = false) {
            val svc = active ?: return
            val handler = Handler(Looper.getMainLooper())
            val attemptDelays = if (directVideoLaunch) {
                listOf(delayMs, delayMs + 1_000L, delayMs + 2_200L)
            } else {
                listOf(delayMs, delayMs + 900L, delayMs + 2_000L, delayMs + 3_400L, delayMs + 5_000L)
            }
            var played = false
            attemptDelays.forEach { d ->
                handler.postDelayed({
                    if (!played && active === svc) {
                        if (svc.tryClickFirstYouTubeVideo(directVideoLaunch)) {
                            played = true
                        }
                    }
                }, d)
            }
        }

        /**
         * Extracts clean, natural prose from the active app screen (Chrome, PDF, email, notes, e-book),
         * filtering out short UI buttons/chrome so Jarvis can read it aloud like an audiobook.
         */
        fun extractReadableArticle(): String? = active?.readCleanArticle()

        /**
         * Auto-scrolls the current article down and extracts the next page's prose after layout settles.
         */
        fun scrollAndReadNext(onReady: (String) -> Unit) {
            val svc = active
            if (svc == null) {
                onReady("Serviciul de accesibilitate XILON Holo nu este activat. Activează-l din fila Sistem.")
                return
            }
            val scrolled = svc.performScroll(forward = true)
            Handler(Looper.getMainLooper()).postDelayed({
                val nextText = active?.readCleanArticle()
                val reply = when {
                    !nextText.isNullOrBlank() -> nextText
                    !scrolled -> "Am ajuns la finalul paginii sau această aplicație nu permite derularea automată."
                    else -> "Nu am găsit text nou pe pagina următoare."
                }
                onReady(reply)
            }, 650L)
        }

        fun captureStructuredUiTree(): UiTreeSnapshot? = active?.buildStructuredTree()

        /**
         * Captures the live Accessibility tree AND (on Android 11+ / API 30+) automatically enriches
         * sparse, WebView, image-heavy, or canvas screens with real ML Kit Screen OCR bounding boxes.
         * Must be called from a background thread (no-op OCR if invoked on main looper).
         */
        fun captureHybridUiTree(forceOcr: Boolean = false): UiTreeSnapshot? {
            val svc = active ?: return null
            val base = svc.buildStructuredTree()
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return base
            val shouldOcr = forceOcr || base == null ||
                ScreenOcrLogic.needsOcrEnrichment(base.elements.size, base.readableText.length)
            return if (shouldOcr) svc.enrichWithScreenOcr(base) ?: base else base
        }

        fun snapshotWithOcrFallback(): String? {
            val svc = active ?: return null
            val baseText = svc.readScreen()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                Looper.myLooper() != Looper.getMainLooper()
            ) {
                val emptyBase = baseText == null || baseText.contains("Niciun text vizibil.") || baseText.lines().size <= 2
                if (emptyBase) {
                    val ocrSnap = svc.enrichWithScreenOcr(svc.buildStructuredTree())
                    if (ocrSnap != null && ocrSnap.readableText.isNotBlank()) {
                        return "Aplicație: ${ocrSnap.packageName} (OCR Ecran)\n${ocrSnap.readableText}".take(8000)
                    }
                }
            }
            return baseText
        }

        fun clickByTextOrOcr(label: String): String {
            val svc = active ?: return "Serviciul de accesibilitate XILON Holo nu este activat."
            val clean = label.trim()
            val direct = svc.findAndClick(clean)
            if (direct.startsWith("Am apăsat")) return direct
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && Looper.myLooper() != Looper.getMainLooper()) {
                val enriched = svc.enrichWithScreenOcr(svc.buildStructuredTree())
                val ocrCandidates = enriched?.elements
                    ?.filter { it.isOcr }
                    ?.map { OcrDetectedItem(it.label, ScreenBox(it.bounds.left, it.bounds.top, it.bounds.right, it.bounds.bottom)) }
                    .orEmpty()
                val match = ScreenOcrLogic.findBestOcrMatch(clean, ocrCandidates)
                if (match != null && svc.tapPoint(match.bounds.centerX, match.bounds.centerY)) {
                    return "Am atins prin Screen OCR: „${match.label.take(60)}”."
                }
            }
            return direct
        }

        fun tapCoordinates(x: Float, y: Float): Boolean = active?.tapPoint(x, y) == true

        fun clickByNodeIndex(index: Int): String {
            val svc = active ?: return "Serviciul de accesibilitate nu este activ."
            return svc.clickIndexedNode(index)
        }

        fun typeIntoNodeIndex(index: Int, text: String): String {
            val svc = active ?: return "Serviciul de accesibilitate nu este activ."
            return svc.typeIntoIndexedNode(index, text)
        }

        fun performSwipe(scrollDown: Boolean): Boolean = active?.dispatchVerticalSwipe(scrollDown) == true
    }

    private val ocrExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "xilon-screen-ocr") }

    @Volatile
    private var lastOcrCaptureAtMs: Long = 0L

    @Volatile
    private var indexedNodes: Map<Int, AccessibilityNodeInfo> = emptyMap()

    @Volatile
    private var indexedOcrBounds: Map<Int, Pair<String, Rect>> = emptyMap()

    @Volatile
    private var indexedAtMs: Long = 0L

    @Volatile
    private var indexedPackageName: String = ""
    @Volatile private var indexedWindowId: Int = -1

    override fun onServiceConnected() {
        active = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) {
            val pkg = event.packageName?.toString()?.substringAfterLast('.') ?: "Sistem"
            val body = event.text?.joinToString(" ") { it?.toString().orEmpty() }?.trim().orEmpty()
            if (body.isNotBlank()) {
                LocalNotificationCache.add(pkg, "Notificare", body.take(180))
            }
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        if (active === this) active = null
        runCatching { ocrExecutor.shutdownNow() }
        super.onDestroy()
    }

    private fun performScroll(forward: Boolean): Boolean {
        val root = rootInActiveWindow ?: return false
        val queue = java.util.ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var scanned = 0
        val action = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        while (queue.isNotEmpty() && scanned < 150) {
            val node = queue.removeFirst()
            scanned++
            if (node.isScrollable && node.performAction(action)) {
                return true
            }
            for (i in 0 until minOf(node.childCount, 25)) {
                if (queue.size >= 150) break
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return false
    }

    private fun findAndClick(query: String): String {
        if (query.isBlank()) return "Specifică textul butonului de apăsat."
        val root = rootInActiveWindow ?: return "Fereastra activă nu este disponibilă."
        val queue = java.util.ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var scanned = 0
        while (queue.isNotEmpty() && scanned < 200) {
            val node = queue.removeFirst()
            scanned++
            val label = (node.text ?: node.contentDescription)?.toString().orEmpty()
            if (node.isVisibleToUser && label.contains(query, ignoreCase = true)) {
                var target: AccessibilityNodeInfo? = node
                var hops = 0
                while (target != null && !target.isClickable && hops < 4) {
                    target = target.parent
                    hops++
                }
                if (target != null && target.isClickable && target.isEnabled) {
                    val ok = target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    return if (ok) "Am apăsat elementul: „${label.take(60)}”." else "Click refuzat de aplicație pentru „$query”."
                }
            }
            for (i in 0 until minOf(node.childCount, 30)) {
                if (queue.size >= 200) break
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return "Nu am găsit un element interactiv cu textul „$query”."
    }

    private fun readScreen(): String? {
        val root = rootInActiveWindow ?: return null
        val queue = java.util.ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        val lines = mutableListOf<String>()
        val packageName = root.packageName?.toString() ?: "necunoscut"
        var count = 0
        while (queue.isNotEmpty() && count < 200) {
            val n = queue.removeFirst()
            count++
            if (n.isPassword) continue
            if (n.isVisibleToUser && !n.isEditable) {
                val value = (n.text ?: n.contentDescription)?.toString()?.take(240)
                if (!value.isNullOrBlank()) {
                    val bounds = Rect()
                    n.getBoundsInScreen(bounds)
                    lines.add(
                        value + if (n.isClickable && n.isEnabled) {
                            " [interactiv; ${bounds.left},${bounds.top},${bounds.right},${bounds.bottom}]"
                        } else {
                            ""
                        }
                    )
                }
            }
            for (i in 0 until minOf(n.childCount, 30)) {
                if (queue.size >= 200) break
                n.getChild(i)?.let { queue.add(it) }
            }
        }
        return ("Aplicație: $packageName\n" + lines.distinct().joinToString("\n").ifBlank { "Niciun text vizibil." }).take(8000)
    }

    private fun readCleanArticle(): String? {
        val root = rootInActiveWindow ?: return null
        val queue = java.util.ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        val paragraphs = LinkedHashSet<String>()
        val fallbackLines = LinkedHashSet<String>()
        var scanned = 0
        val chromeNoise = setOf(
            "înapoi", "inapoi", "acasă", "acasa", "meniu", "menu", "back", "home",
            "search", "caută", "cauta", "share", "distribuie", "more options",
            "mai multe opțiuni", "close", "închide", "inchide", "ok", "anulează",
        )
        while (queue.isNotEmpty() && scanned < 280) {
            val n = queue.removeFirst()
            scanned++
            if (n.isPassword || !n.isVisibleToUser || n.isEditable) continue
            val rawText = n.text?.toString()?.trim().orEmpty()
            if (rawText.isNotBlank()) {
                val lower = rawText.lowercase(java.util.Locale.ROOT)
                val wordCount = rawText.split(Regex("\\s+")).count { it.isNotBlank() }
                val isStatusChrome = rawText.matches(Regex("^\\d{1,2}:\\d{2}$")) ||
                    rawText.matches(Regex("^\\d{1,3}%$")) ||
                    lower in chromeNoise
                if (!isStatusChrome) {
                    val isLikelyArticleProse = (rawText.length >= 24 && wordCount >= 4) ||
                        (!n.isClickable && rawText.length >= 16 && wordCount >= 3)
                    if (isLikelyArticleProse) {
                        paragraphs.add(rawText.take(600))
                    } else if (!n.isClickable && rawText.length >= 8) {
                        fallbackLines.add(rawText.take(240))
                    }
                }
            }
            for (i in 0 until minOf(n.childCount, 30)) {
                if (queue.size >= 280) break
                n.getChild(i)?.let { queue.add(it) }
            }
        }
        val chosen = if (paragraphs.isNotEmpty()) paragraphs else fallbackLines
        if (chosen.isEmpty()) return null
        return chosen.joinToString(". ").replace(Regex("\\.\\s*\\."), ".").take(2800)
    }

    private fun setFocusedInputText(text: String): String {
        val root = rootInActiveWindow ?: return "Fereastra activă nu este disponibilă."
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: findFirstEditable(root)
            ?: return "Nu am găsit niciun câmp de text activ pe ecran."
        if (focused.isPassword) {
            return "Introducerea automată este blocată în câmpuri de parolă."
        }
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val ok = focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        return if (ok) "Am introdus textul: „${text.take(80)}”." else "Câmpul nu a acceptat introducerea textului."
    }

    private fun findFirstEditable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = java.util.ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var scanned = 0
        while (queue.isNotEmpty() && scanned < 150) {
            val n = queue.removeFirst()
            scanned++
            if (n.isPassword) continue
            if (n.isEditable && n.isVisibleToUser && n.isEnabled) return n
            for (i in 0 until minOf(n.childCount, 25)) {
                if (queue.size >= 150) break
                n.getChild(i)?.let { queue.add(it) }
            }
        }
        return null
    }

    private fun tryClickSendAction(pendingMessage: String? = null): Boolean {
        val root = rootInActiveWindow ?: return false
        val pkg = root.packageName?.toString().orEmpty().lowercase(java.util.Locale.ROOT)
        val isWhatsApp = pkg.contains("whatsapp")
        val isMessagingApp = isWhatsApp || pkg.contains("google.android.gm") ||
            pkg.contains("messaging") || pkg.contains("mms") || pkg.contains("sms")
        val isBrowserInterstitial = pkg.contains("chrome") || pkg.contains("browser") || pkg.contains("sec.android.app.sbrowser")
        if (!isMessagingApp && !isBrowserInterstitial) return false

        // 1. Handle WhatsApp / browser "Continue to Chat" / "Continuă" interstitial popups first
        if (clickInterstitialContinueIfPresent(root)) {
            return false // Wait for next tick after chat opens
        }
        if (isBrowserInterstitial) return false

        // 2. Inside WhatsApp, ensure the message input box (:id/entry) actually contains the text before tapping Send!
        //    If WhatsApp opened the chat without pre-filling the text, inject pendingMessage via ACTION_SET_TEXT
        //    and return false so WhatsApp swaps the Mic icon -> Send icon before the next retry.
        if (isWhatsApp) {
            val entryNode = findWhatsAppEntryNode(root)
            if (entryNode != null) {
                val currentText = entryNode.text?.toString()?.trim().orEmpty()
                val hintText = entryNode.hintText?.toString()?.trim().orEmpty()
                val lowerText = currentText.lowercase(java.util.Locale.ROOT)
                val looksEmpty = currentText.isEmpty() ||
                    (hintText.isNotEmpty() && currentText.equals(hintText, ignoreCase = true)) ||
                    lowerText in setOf("message", "mesaj", "type a message", "scrie un mesaj")
                if (looksEmpty) {
                    if (!pendingMessage.isNullOrBlank()) {
                        val args = Bundle().apply {
                            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, pendingMessage)
                        }
                        entryNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                        entryNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                        entryNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                    }
                    return false
                }
            }
        }

        val sendLabels = listOf(
            "send", "send message", "trimite", "trimiteți", "trimiteti", "trimite mesaj", "trimiteți mesaj",
        )
        val voiceExcludeTokens = listOf("voice", "vocal", "microfon", "microphone", "audio", "record", "înregistr")
        val sendViewIds = listOf(
            ":id/send",
            ":id/send_btn",
            ":id/send_button",
            ":id/send_message_button",
            ":id/conversation_send_button",
            ":id/send_message_button_icon",
        )

        val queue = java.util.ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var scanned = 0
        while (queue.isNotEmpty() && scanned < 280) {
            val node = queue.removeFirst()
            scanned++
            val label = ((node.contentDescription ?: node.text)?.toString().orEmpty())
                .trim().lowercase(java.util.Locale.ROOT)
            val viewId = (node.viewIdResourceName ?: "").lowercase(java.util.Locale.ROOT)

            val isVoiceButton = viewId.contains("voice_note") || viewId.contains("voice_btn") ||
                voiceExcludeTokens.any { label.contains(it) }
            val isSendNode = !isVoiceButton && (
                sendViewIds.any { viewId.endsWith(it) } ||
                    sendLabels.any { label == it || label.startsWith("$it ") }
                )

            if (node.isVisibleToUser && node.isEnabled && isSendNode) {
                if (clickNodeOrGesture(node)) {
                    return true
                }
            }
            for (i in 0 until minOf(node.childCount, 30)) {
                if (queue.size >= 280) break
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return false
    }

    private fun clickInterstitialContinueIfPresent(root: AccessibilityNodeInfo): Boolean {
        val continueLabels = listOf("continue to chat", "continuă la chat", "continua la chat", "deschide în whatsapp", "open in whatsapp")
        val queue = java.util.ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var scanned = 0
        while (queue.isNotEmpty() && scanned < 160) {
            val node = queue.removeFirst()
            scanned++
            val label = ((node.contentDescription ?: node.text)?.toString().orEmpty())
                .trim().lowercase(java.util.Locale.ROOT)
            if (node.isVisibleToUser && node.isEnabled && continueLabels.any { label.contains(it) }) {
                if (clickNodeOrGesture(node)) return true
            }
            for (i in 0 until minOf(node.childCount, 25)) {
                if (queue.size >= 160) break
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return false
    }

    private fun findWhatsAppEntryNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = java.util.ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var scanned = 0
        var fallbackEditable: AccessibilityNodeInfo? = null
        while (queue.isNotEmpty() && scanned < 220) {
            val n = queue.removeFirst()
            scanned++
            val viewId = (n.viewIdResourceName ?: "").lowercase(java.util.Locale.ROOT)
            if (n.isVisibleToUser && n.isEnabled && (viewId.endsWith(":id/entry") || viewId.endsWith(":id/compose_message_text"))) {
                return n
            }
            if (fallbackEditable == null && n.isEditable && n.isVisibleToUser && n.isEnabled) {
                fallbackEditable = n
            }
            for (i in 0 until minOf(n.childCount, 25)) {
                if (queue.size >= 220) break
                n.getChild(i)?.let { queue.add(it) }
            }
        }
        return fallbackEditable
    }

    private fun tryClickFirstYouTubeVideo(directVideoLaunch: Boolean): Boolean {
        val root = rootInActiveWindow ?: return false
        val pkg = root.packageName?.toString().orEmpty().lowercase(java.util.Locale.ROOT)
        if (!pkg.contains("youtube")) return false

        val metrics = resources.displayMetrics
        val minTop = (metrics.heightPixels * 0.12f).toInt()
        val maxBottom = (metrics.heightPixels * 0.88f).toInt()
        val minFullPlayerHeight = (metrics.heightPixels * 0.18f).toInt()

        val queue = java.util.ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var scanned = 0
        var bestCandidate: AccessibilityNodeInfo? = null
        var bestTop = Int.MAX_VALUE
        var pausedPlayButton: AccessibilityNodeInfo? = null
        var fullPlayerVisible = false

        val skipHints = listOf(
            "sponsored", "sponsorizat", "reclamă", "reclama", "anunț", "anunt", "ad ·", "search", "caută", "cauta",
            "navigate up", "înapoi", "inapoi", "filter", "filtre", "shorts", "subscribe", "abonează", "aboneaza",
            "cast", "voice search", "căutare vocală", "channels", "canale", "more options", "mai multe opțiuni",
            "mai multe optiuni", "distribuie",
        )

        while (queue.isNotEmpty() && scanned < 320) {
            val node = queue.removeFirst()
            scanned++
            val viewId = (node.viewIdResourceName ?: "").lowercase(java.util.Locale.ROOT)
            val ownLabel = ((node.contentDescription ?: node.text)?.toString().orEmpty()).trim()
            val lower = ownLabel.lowercase(java.util.Locale.ROOT)
            val rect = Rect()
            node.getBoundsInScreen(rect)

            // Detect active full-size video player (NOT minimized bottom miniplayer!)
            if (node.isVisibleToUser && rect.height() >= minFullPlayerHeight && (
                    viewId.endsWith(":id/player_view") ||
                        viewId.endsWith(":id/watch_player") ||
                        viewId.endsWith(":id/player_fragment_container") ||
                        viewId.endsWith(":id/video_player") ||
                        lower.contains("pause video") ||
                        lower.contains("întrerupe videoclipul") ||
                        lower.contains("intrerupe videoclipul")
                )
            ) {
                fullPlayerVisible = true
            }
            if (node.isVisibleToUser && (
                    lower == "pause video" || lower == "pause" ||
                        lower == "pauză" || lower == "pauza" ||
                        lower == "întrerupe" || lower == "intrerupe" ||
                        lower == "întrerupe videoclipul" || lower == "intrerupe videoclipul"
                )
            ) {
                fullPlayerVisible = true
            }

            // Detect explicit Play / Resume button if player is open but paused
            val isExplicitPlayDesc = lower == "play video" || lower == "redă videoclipul" || lower == "reda videoclipul" ||
                lower == "play" || lower == "redă" || lower == "reda" ||
                lower == "continuă" || lower == "continua" || lower == "resume" ||
                lower.contains("continuă redarea") || lower.contains("continua redarea") ||
                lower.contains("play video") || lower.contains("redă videoclip") || lower.contains("reda videoclip")
            val isPlayerControlPlay = viewId.endsWith(":id/player_control_play_pause_replay_button") &&
                (lower.contains("play") || lower.contains("redă") || lower.contains("reda") ||
                    lower.contains("continu") || lower.contains("resume") || lower.contains("replay") || lower.contains("reia"))
            if (node.isVisibleToUser && node.isEnabled && (isExplicitPlayDesc || isPlayerControlPlay)) {
                pausedPlayButton = node
            }

            if (!directVideoLaunch && node.isVisibleToUser && node.isEnabled && node.isClickable) {
                val inContentZone = rect.top >= minTop && rect.bottom <= maxBottom &&
                    rect.width() >= (metrics.widthPixels * 0.45f).toInt() && rect.height() >= 120
                if (inContentZone && !viewId.contains("search") && !viewId.contains("chip") && !viewId.contains("tab")) {
                    val combinedLabel = if (ownLabel.length >= 10) ownLabel else collectDescendantLabel(node)
                    val combinedLower = combinedLabel.lowercase(java.util.Locale.ROOT)
                    val looksLikeVideo = combinedLabel.length >= 10 &&
                        skipHints.none { combinedLower.contains(it) }
                    if (looksLikeVideo && rect.top < bestTop) {
                        bestTop = rect.top
                        bestCandidate = node
                    }
                }
            }

            for (i in 0 until minOf(node.childCount, 28)) {
                if (queue.size >= 320) break
                node.getChild(i)?.let { queue.add(it) }
            }
        }

        if (pausedPlayButton != null) {
            return clickNodeOrGesture(pausedPlayButton)
        }
        if (fullPlayerVisible) {
            return true
        }
        if (directVideoLaunch) {
            return false
        }
        val target = bestCandidate ?: return false
        return clickNodeOrGesture(target)
    }

    private fun collectDescendantLabel(node: AccessibilityNodeInfo): String {
        val sb = StringBuilder()
        val stack = java.util.ArrayDeque<AccessibilityNodeInfo>()
        for (i in 0 until minOf(node.childCount, 12)) {
            node.getChild(i)?.let { stack.add(it) }
        }
        var seen = 0
        while (stack.isNotEmpty() && seen < 18 && sb.length < 100) {
            val child = stack.removeFirst()
            seen++
            val t = (child.contentDescription ?: child.text)?.toString()?.trim().orEmpty()
            if (t.isNotEmpty()) {
                if (sb.isNotEmpty()) sb.append(' ')
                sb.append(t)
            }
            for (i in 0 until minOf(child.childCount, 8)) {
                child.getChild(i)?.let { stack.add(it) }
            }
        }
        return sb.toString().trim()
    }

    private fun clickNodeOrGesture(node: AccessibilityNodeInfo): Boolean {
        var target: AccessibilityNodeInfo? = node
        var hops = 0
        while (target != null && !target.isClickable && hops < 4) {
            target = target.parent
            hops++
        }
        if (target != null && target.isClickable && target.isEnabled) {
            if (target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return true
            }
        }
        val rect = Rect()
        node.getBoundsInScreen(rect)
        if (rect.width() > 4 && rect.height() > 4) {
            val tap = Path().apply { moveTo(rect.exactCenterX(), rect.exactCenterY()) }
            val stroke = GestureDescription.StrokeDescription(tap, 0L, 60L)
            return dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
        }
        return false
    }

    private fun buildStructuredTree(): UiTreeSnapshot? {
        val root = rootInActiveWindow ?: return null
        val pkg = root.packageName?.toString() ?: "necunoscut"
        val queue = java.util.ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)

        val elements = ArrayList<UiNodeSummary>(48)
        val nodeMap = HashMap<Int, AccessibilityNodeInfo>(48)
        val readableLines = LinkedHashSet<String>()
        var scanned = 0
        var nextIdx = 1

        while (queue.isNotEmpty() && scanned < 260 && elements.size < 45) {
            val n = queue.removeFirst()
            scanned++
            if (n.isPassword || !n.isVisibleToUser) continue

            val rawLabel = (n.text ?: n.contentDescription ?: n.hintText)?.toString()?.trim().orEmpty()
            val viewIdHint = n.viewIdResourceName?.substringAfterLast('/')?.replace('_', ' ').orEmpty()
            val label = rawLabel.ifBlank { viewIdHint }
            val isInteractive = (n.isClickable || n.isEditable || n.isCheckable) && n.isEnabled

            if (rawLabel.isNotBlank() && !n.isEditable) {
                readableLines.add(rawLabel.take(160))
            }

            if ((isInteractive && label.isNotBlank()) || (n.isEditable && n.isEnabled)) {
                val rect = Rect()
                n.getBoundsInScreen(rect)
                if (rect.width() > 8 && rect.height() > 8) {
                    val shortType = n.className?.toString()?.substringAfterLast('.') ?: "View"
                    val displayLabel = label.ifBlank { "Câmp text" }.take(110)
                    elements += UiNodeSummary(
                        index = nextIdx,
                        label = displayLabel,
                        type = shortType,
                        clickable = n.isClickable,
                        editable = n.isEditable,
                        scrollable = n.isScrollable,
                        bounds = rect,
                    )
                    nodeMap[nextIdx] = n
                    nextIdx++
                }
            }

            for (i in 0 until minOf(n.childCount, 30)) {
                if (queue.size >= 260) break
                n.getChild(i)?.let { queue.add(it) }
            }
        }

        indexedNodes = nodeMap
        indexedOcrBounds = emptyMap()
        indexedAtMs = SystemClock.elapsedRealtime()
        indexedPackageName = pkg
        indexedWindowId = root.windowId
        return UiTreeSnapshot(
            packageName = pkg,
            elements = elements,
            readableText = readableLines.joinToString("\n").take(1800),
            usedOcr = false,
        )
    }

    private fun enrichWithScreenOcr(base: UiTreeSnapshot?): UiTreeSnapshot? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return base
        if (Looper.myLooper() == Looper.getMainLooper()) return base

        val elapsed = SystemClock.elapsedRealtime() - lastOcrCaptureAtMs
        if (elapsed in 0L until 420L) {
            runCatching { Thread.sleep(420L - elapsed) }
        }

        val ocrItems = captureScreenOcrItems() ?: return base
        lastOcrCaptureAtMs = SystemClock.elapsedRealtime()
        if (ocrItems.isEmpty()) return base

        val existingPairs = base?.elements.orEmpty().map { el ->
            el.label to ScreenBox(el.bounds.left, el.bounds.top, el.bounds.right, el.bounds.bottom)
        }
        val filtered = ScreenOcrLogic.filterAndDeduplicateOcrItems(ocrItems, existingPairs, maxItems = 28)
        if (filtered.isEmpty()) return base

        var nextIdx = (base?.elements?.maxOfOrNull { it.index } ?: 0) + 1
        val mergedElements = ArrayList<UiNodeSummary>(base?.elements.orEmpty().size + filtered.size)
        base?.elements?.let { mergedElements.addAll(it) }
        val newOcrBounds = HashMap<Int, Pair<String, Rect>>(filtered.size)
        val ocrReadable = ArrayList<String>(filtered.size)

        for (item in filtered) {
            val rect = Rect(item.bounds.left, item.bounds.top, item.bounds.right, item.bounds.bottom)
            mergedElements += UiNodeSummary(
                index = nextIdx,
                label = item.label,
                type = "Text",
                clickable = true,
                editable = false,
                scrollable = false,
                bounds = rect,
                isOcr = true,
            )
            newOcrBounds[nextIdx] = item.label to rect
            ocrReadable += item.label
            nextIdx++
        }
        indexedOcrBounds = newOcrBounds

        val mergedReadable = buildList {
            val baseText = base?.readableText.orEmpty().trim()
            if (baseText.isNotBlank()) add(baseText)
            val ocrBlock = ocrReadable.joinToString("\n").trim()
            if (ocrBlock.isNotBlank()) add(ocrBlock)
        }.joinToString("\n").take(2600)

        return UiTreeSnapshot(
            packageName = base?.packageName ?: rootInActiveWindow?.packageName?.toString() ?: "ecran-ocr",
            elements = mergedElements,
            readableText = mergedReadable,
            usedOcr = true,
        )
    }

    private fun captureScreenOcrItems(): List<OcrDetectedItem>? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val latch = CountDownLatch(1)
        var capturedBitmap: Bitmap? = null
        runCatching {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                ocrExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        capturedBitmap = runCatching {
                            val hwBuf = screenshot.hardwareBuffer
                            val hwBmp = try {
                                Bitmap.wrapHardwareBuffer(hwBuf, screenshot.colorSpace)
                            } finally {
                                hwBuf.close()
                            }
                            try {
                                hwBmp?.copy(Bitmap.Config.ARGB_8888, false)
                            } finally {
                                hwBmp?.recycle()
                            }
                        }.getOrNull()
                        latch.countDown()
                    }

                    override fun onFailure(errorCode: Int) {
                        latch.countDown()
                    }
                },
            )
        }.onFailure {
            latch.countDown()
        }
        runCatching { latch.await(1_600L, TimeUnit.MILLISECONDS) }

        val bitmap = capturedBitmap ?: return null
        return try {
            val ocrLatch = CountDownLatch(1)
            val detected = ArrayList<OcrDetectedItem>()
            val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            val image = InputImage.fromBitmap(bitmap, 0)
            recognizer.process(image)
                .addOnSuccessListener(ocrExecutor) { visionText ->
                    for (block in visionText.textBlocks) {
                        for (line in block.lines) {
                            val box = line.boundingBox ?: continue
                            val txt = line.text.trim()
                            if (txt.isNotBlank()) {
                                detected += OcrDetectedItem(
                                    label = txt,
                                    bounds = ScreenBox(box.left, box.top, box.right, box.bottom),
                                )
                            }
                        }
                    }
                    ocrLatch.countDown()
                }
                .addOnFailureListener(ocrExecutor) {
                    ocrLatch.countDown()
                }
            runCatching { ocrLatch.await(1_600L, TimeUnit.MILLISECONDS) }
            runCatching { recognizer.close() }
            detected
        } finally {
            bitmap.recycle()
        }
    }

    private fun isIndexSnapshotFresh(): Boolean {
        val age = SystemClock.elapsedRealtime() - indexedAtMs
        if (indexedAtMs == 0L || age < 0L || age > 5_000L) return false
        val root = rootInActiveWindow ?: return false
        val currentPkg = root.packageName?.toString().orEmpty()
        return currentPkg.isNotEmpty() && currentPkg == indexedPackageName && root.windowId == indexedWindowId
    }

    private fun clickIndexedNode(index: Int): String {
        if (!isIndexSnapshotFresh()) {
            return "Elementul [#$index] a expirat (fereastra s-a schimbat). Recitește ecranul."
        }
        val node = indexedNodes[index]
        if (node != null) {
            if (!node.refresh() || !node.isVisibleToUser || !node.isEnabled || node.isPassword) return "Elementul [#$index] nu mai este valid."
            var target: AccessibilityNodeInfo? = node
            var hops = 0
            while (target != null && !target.isClickable && hops < 4) {
                target = target.parent
                hops++
            }
            val label = (node.text ?: node.contentDescription ?: node.hintText)?.toString()?.take(60) ?: "#$index"
            if (target != null && target.isClickable && target.isEnabled) {
                if (target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    return "Am apăsat [#$index] „$label”."
                }
            }
            return "Nu am putut apăsa elementul [#$index]."
        }

        val ocrEntry = indexedOcrBounds[index]
        if (ocrEntry != null) {
            val (label, rect) = ocrEntry
            if (rect.width() > 4 && rect.height() > 4 && tapPoint(rect.exactCenterX(), rect.exactCenterY())) {
                return "Am atins elementul OCR [#$index] „${label.take(60)}”."
            }
            return "Nu am putut atinge elementul OCR [#$index]."
        }

        return "Elementul [#$index] nu mai este disponibil pe ecran."
    }

    private fun tapPoint(x: Float, y: Float): Boolean {
        val metrics = resources.displayMetrics
        val cx = x.coerceIn(1f, (metrics.widthPixels - 1).coerceAtLeast(1).toFloat())
        val cy = y.coerceIn(1f, (metrics.heightPixels - 1).coerceAtLeast(1).toFloat())
        val tap = Path().apply { moveTo(cx, cy) }
        val stroke = GestureDescription.StrokeDescription(tap, 0L, 65L)
        return dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    private fun typeIntoIndexedNode(index: Int, text: String): String {
        if (!isIndexSnapshotFresh()) {
            return "Elementul [#$index] a expirat (fereastra s-a schimbat). Recitește ecranul."
        }
        val node = indexedNodes[index] ?: return "Elementul [#$index] nu mai este disponibil pe ecran."
        if (!node.refresh() || !node.isEditable || !node.isVisibleToUser || !node.isEnabled) return "Câmpul [#$index] nu mai este valid."
        if (node.isPassword) {
            return "Introducerea automată este blocată în câmpuri de parolă."
        }
        node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val ok = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        return if (ok) {
            "Am introdus „${text.take(70)}” în câmpul [#$index]."
        } else {
            "Câmpul [#$index] nu a acceptat introducerea textului."
        }
    }

    private fun dispatchVerticalSwipe(scrollDown: Boolean): Boolean {
        val metrics = resources.displayMetrics
        val cx = metrics.widthPixels * 0.5f
        val startY = if (scrollDown) metrics.heightPixels * 0.74f else metrics.heightPixels * 0.28f
        val endY = if (scrollDown) metrics.heightPixels * 0.28f else metrics.heightPixels * 0.74f
        val path = Path().apply {
            moveTo(cx, startY)
            lineTo(cx, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 280L)
        return dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }
}
