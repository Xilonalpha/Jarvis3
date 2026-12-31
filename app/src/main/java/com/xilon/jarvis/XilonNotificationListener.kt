package com.xilon.jarvis

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import java.util.concurrent.atomic.AtomicBoolean
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Caches live notification reply handles in RAM. Sensitive OTP content is filtered.
 * A reply requires confirmation of the exact recipient and message; stale or changed
 * notifications invalidate a draft. Android permissions and app behavior still apply.
 */
class XilonNotificationListener : NotificationListenerService() {

    data class ReplySession(
        val key: String,
        val packageName: String,
        val appLabel: String,
        val senderName: String,
        val lastMessage: String,
        val timestampMs: Long,
        val pendingIntent: PendingIntent,
        val remoteInput: RemoteInput,
    )

    override fun onListenerConnected() {
        super.onListenerConnected()
        synchronized(replyLock) {
            replySessions.clear()
            connected = true
        }
        runCatching {
            activeNotifications?.forEach { captureNotification(it, isLivePost = false) }
        }
    }

    override fun onListenerDisconnected() {
        synchronized(replyLock) {
            connected = false
            replySessions.clear()
        }
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn != null) captureNotification(sbn, isLivePost = true)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn != null) {
            synchronized(replyLock) { replySessions.remove(sbn.key) }
        }
    }

    private fun captureNotification(sbn: StatusBarNotification, isLivePost: Boolean) {
        // Every update invalidates an earlier reply handle, even if it is now sensitive or lacks RemoteInput.
        val previous = synchronized(replyLock) { replySessions.remove(sbn.key) }
        val pkg = sbn.packageName ?: return
        if (pkg == packageName) return
        val notif = sbn.notification ?: return
        val extras = notif.extras ?: return

        val title = (extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)
            ?: extras.getCharSequence(Notification.EXTRA_TITLE))
            ?.toString()?.trim().orEmpty()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))
            ?.toString()?.trim().orEmpty()

        if (title.isBlank() && text.isBlank()) return
        // Strictly scrub OTP / PIN / verification messages
        if (LocalNotificationCache.isSensitiveOtp("$title $text")) return

        val appLabel = friendlyAppLabel(pkg)
        if (text.isNotBlank()) {
            LocalNotificationCache.add(appLabel, title.ifBlank { appLabel }, text.take(200))
        }

        // Extract inline RemoteInput reply action (WhatsApp, Telegram, Messenger, SMS, Signal, Gmail)
        val actions = notif.actions ?: return
        for (action in actions) {
            val remoteInputs = action.remoteInputs
            val replyInput = remoteInputs?.firstOrNull { it.allowFreeFormInput }
            val intent = action.actionIntent
            if (replyInput != null && intent != null && title.isNotBlank() && intent.creatorPackage == pkg &&
                (android.os.Build.VERSION.SDK_INT < 28 || action.semanticAction == Notification.Action.SEMANTIC_ACTION_REPLY)) {
                val nowMs = System.currentTimeMillis()
                val prev = previous
                val session = ReplySession(
                    key = sbn.key,
                    packageName = pkg,
                    appLabel = appLabel,
                    senderName = title,
                    lastMessage = text.take(220),
                    timestampMs = sbn.postTime.takeIf { it > 0L } ?: nowMs,
                    pendingIntent = intent,
                    remoteInput = replyInput,
                )
                synchronized(replyLock) {
                    if (!connected) return
                    replySessions[sbn.key] = session
                }

                // Proactive Hands-Free / Driving Mode announcement callback (live posts only, deduped)
                if (isLivePost && text.isNotBlank()) {
                    val sameAsPrev = prev != null &&
                        prev.senderName == session.senderName &&
                        prev.lastMessage == session.lastMessage &&
                        (nowMs - lastAnnouncedAtMs) < 5_000L
                    if (!sameAsPrev) {
                        lastAnnouncedAtMs = nowMs
                        val handler = onForegroundIncomingMessage ?: onIncomingMessage ?: onBackgroundIncomingMessage
                        runCatching { handler?.invoke(session) }
                    }
                }
                break
            }
        }
    }

    companion object {
        @Volatile
        private var connected: Boolean = false

        @Volatile
        private var lastAnnouncedAtMs: Long = 0L

        /** Live callback invoked when a new reply-capable message arrives (Proactive Driving Mode). */
        @Volatile
        var onIncomingMessage: ((ReplySession) -> Unit)? = null

        @Volatile
        var onForegroundIncomingMessage: ((ReplySession) -> Unit)? = null

        @Volatile
        var onBackgroundIncomingMessage: ((ReplySession) -> Unit)? = null

        private val replySessions = ConcurrentHashMap<String, ReplySession>()
        private val replyLock = Any()

        class ReplyDraft internal constructor(
            internal val target: ReplySession,
            internal val message: String,
            internal val expiresAt: Long,
        ) {
            internal val consumed = AtomicBoolean(false)
            val prompt: String get() = "Răspund lui ${target.senderName} prin ${target.appLabel}: «$message». Confirmi?"
        }

        fun isConnected(): Boolean = connected

        fun isEnabledInSettings(context: Context): Boolean {
            if (connected) return true
            val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners") ?: return false
            val target = ComponentName(context, XilonNotificationListener::class.java).flattenToString()
            return flat.split(':').any { it.equals(target, ignoreCase = true) || it.contains(context.packageName) }
        }

        fun activeSessionCount(): Int = recentMessages().size

        fun recentMessages(senderFilter: String? = null): List<ReplySession> {
            val now = System.currentTimeMillis()
            val all = synchronized(replyLock) {
                if (!connected) emptyList() else {
                    replySessions.entries.removeIf { now - it.value.timestampMs !in 0L..MAX_SESSION_AGE_MS }
                    replySessions.values.sortedByDescending { it.timestampMs }
                }
            }
            if (senderFilter.isNullOrBlank()) return all
            val cleaned = LocalContactActions.normalizeRecipientQuery(senderFilter)
            val qNorm = LocalSovereignBrain.normalizeDiacritics(cleaned.lowercase(Locale.ROOT))
            val stem = LocalContactActions.stripRomanianInflection(qNorm)
            return all.filter { LocalContactActions.matchContactScore(qNorm, stem, it.senderName) > 0 }
        }

        /** Prepare an exact, one-shot reply; preparing has no external side effect. */
        fun prepareReply(
            senderQuery: String?,
            message: String,
            expectedSession: ReplySession? = null,
        ): ReplyDraft? = synchronized(replyLock) {
            val clean = message.trim()
            if (!connected || clean.isBlank() || clean.length > 2000) return@synchronized null
            val sessions = recentMessages()
            val target = if (expectedSession != null) {
                sessions.singleOrNull { it === expectedSession }
            } else {
                val query = senderQuery?.let {
                    LocalSovereignBrain.normalizeDiacritics(LocalContactActions.normalizeRecipientQuery(it).lowercase(Locale.ROOT))
                }.orEmpty()
                val matches = if (query.isBlank()) sessions else sessions.filter {
                    LocalSovereignBrain.normalizeDiacritics(it.senderName.lowercase(Locale.ROOT)) == query
                }
                matches.singleOrNull()
            } ?: return@synchronized null
            if (target.pendingIntent.creatorPackage != target.packageName || !target.remoteInput.allowFreeFormInput) return@synchronized null
            ReplyDraft(target, clean, SystemClock.elapsedRealtime() + 30_000L)
        }

        /** Explicit send command: dispatch directly to a unique, current notification target. */
        fun tryDirectReply(context: Context, senderQuery: String?, message: String, packageHint: String? = null): String? {
            val candidates = recentMessages().filter { packageHint == null || it.packageName.contains(packageHint, ignoreCase = true) }
            val query = senderQuery?.let {
                LocalSovereignBrain.normalizeDiacritics(LocalContactActions.normalizeRecipientQuery(it).lowercase(Locale.ROOT))
            }.orEmpty()
            val target = if (query.isBlank()) candidates.firstOrNull() else candidates.singleOrNull {
                LocalSovereignBrain.normalizeDiacritics(it.senderName.lowercase(Locale.ROOT)) == query
            }
            val draft = target?.let { prepareReply(null, message, it) } ?: return null
            return sendConfirmedReply(context, draft)
        }

        /** Call only after explicit confirmation of the displayed/spoken draft. */
        fun sendConfirmedReply(context: Context, draft: ReplyDraft): String = synchronized(replyLock) {
            if (!draft.consumed.compareAndSet(false, true)) return@synchronized "Confirmarea a fost deja utilizată."
            val target = draft.target
            if (!connected || SystemClock.elapsedRealtime() >= draft.expiresAt ||
                replySessions[target.key] !== target ||
                System.currentTimeMillis() - target.timestampMs !in 0L..MAX_SESSION_AGE_MS ||
                target.pendingIntent.creatorPackage != target.packageName ||
                !target.remoteInput.allowFreeFormInput) {
                return@synchronized "Răspuns neexpediat: notificarea sau confirmarea a expirat."
            }
            runCatching {
                val fillIn = Intent()
                val bundle = Bundle().apply {
                    putCharSequence(target.remoteInput.resultKey, draft.message)
                }
                RemoteInput.addResultsToIntent(arrayOf(target.remoteInput), fillIn, bundle)
                target.pendingIntent.send(context, 0, fillIn)
                "Am solicitat aplicației ${target.appLabel} să trimită răspunsul către ${target.senderName}. Livrarea nu este confirmată."
            }.getOrElse { "Răspuns neexpediat: aplicația a refuzat acțiunea." }
        }

        private const val MAX_SESSION_AGE_MS = 2 * 60 * 60 * 1000L

        fun formatIncomingMessagesSpoken(senderFilter: String? = null): String {
            val list = recentMessages(senderFilter)
            if (list.isEmpty()) {
                return if (!isConnected()) {
                    "Activează Accesul la Notificări (Direct Reply) în fila Sistem ca să pot citi și răspunde la mesaje cu ecranul blocat."
                } else if (!senderFilter.isNullOrBlank()) {
                    "Nu ai mesaje active în notificări de la $senderFilter."
                } else {
                    "Nu ai mesaje noi necitite cu răspuns rapid în notificări."
                }
            }
            return list.take(4).joinToString(". ") { s ->
                "${s.senderName} pe ${s.appLabel} a scris: ${s.lastMessage.take(120)}"
            }
        }

        private fun friendlyAppLabel(pkg: String): String = when {
            pkg.contains("whatsapp") -> "WhatsApp"
            pkg.contains("telegram") -> "Telegram"
            pkg.contains("orca") || pkg.contains("messenger") -> "Messenger"
            pkg.contains("google.android.gm") -> "Gmail"
            pkg.contains("messaging") || pkg.contains("mms") || pkg.contains("sms") -> "SMS"
            pkg.contains("signal") -> "Signal"
            else -> pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
        }
    }
}
