package com.xilon.jarvis

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Real Android `NotificationListenerService` that enables **lockscreen-safe background replies**
 * (just like Wear OS / Android Auto / Siri) via `Notification.Action` + `RemoteInput`.
 *
 * When a message arrives on WhatsApp, Telegram, Messenger, Signal, SMS, or Gmail, XILON caches
 * its live `RemoteInput` handle in RAM (never persisted, OTP/PIN codes strictly scrubbed).
 * Even if the phone is **locked with a PIN**, shouting:
 *   "Hey Jarvis, trimite mesaj lui Olivia că ajung în 5 minute"
 * or:
 *   "Hey Jarvis, răspunde-i că vin acum"
 * dispatches the reply silently in the background without needing to unlock the screen!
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
        connected = true
        runCatching {
            activeNotifications?.forEach { captureNotification(it, isLivePost = false) }
        }
    }

    override fun onListenerDisconnected() {
        connected = false
        replySessions.clear()
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn != null) captureNotification(sbn, isLivePost = true)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn != null) {
            replySessions.remove(sbn.key)
        }
    }

    private fun captureNotification(sbn: StatusBarNotification, isLivePost: Boolean) {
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
            if (replyInput != null && intent != null && title.isNotBlank()) {
                val nowMs = System.currentTimeMillis()
                val prev = replySessions[sbn.key]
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
                replySessions[sbn.key] = session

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

        fun isConnected(): Boolean = connected

        fun isEnabledInSettings(context: Context): Boolean {
            if (connected) return true
            val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners") ?: return false
            val target = ComponentName(context, XilonNotificationListener::class.java).flattenToString()
            return flat.split(':').any { it.equals(target, ignoreCase = true) || it.contains(context.packageName) }
        }

        fun activeSessionCount(): Int = replySessions.size

        fun recentMessages(senderFilter: String? = null): List<ReplySession> {
            val all = replySessions.values.sortedByDescending { it.timestampMs }
            if (senderFilter.isNullOrBlank()) return all
            val cleaned = LocalContactActions.normalizeRecipientQuery(senderFilter)
            val qNorm = LocalSovereignBrain.normalizeDiacritics(cleaned.lowercase(Locale.ROOT))
            val stem = LocalContactActions.stripRomanianInflection(qNorm)
            return all.filter { LocalContactActions.matchContactScore(qNorm, stem, it.senderName) > 0 }
        }

        /**
         * Attempts to send a silent background reply via Android `RemoteInput` (`PendingIntent.send`).
         * **Works even when the device is locked with a PIN / fingerprint!**
         *
         * @return Spoken Romanian confirmation if sent, or `null` if no matching active reply session exists.
         */
        fun tryDirectReply(
            context: Context,
            senderQuery: String?,
            message: String,
            packageHint: String? = null,
        ): String? {
            val cleanMsg = message.trim()
            if (cleanMsg.isBlank()) return null

            val nowMs = System.currentTimeMillis()
            replySessions.entries.removeIf { nowMs - it.value.timestampMs > MAX_SESSION_AGE_MS }
            val sessions = replySessions.values
                .filter { packageHint == null || it.packageName.contains(packageHint, ignoreCase = true) }
                .sortedByDescending { it.timestampMs }
            if (sessions.isEmpty()) return null

            val target: ReplySession = if (senderQuery.isNullOrBlank()) {
                // "răspunde-i că ajung în 5 minute" -> reply to the latest valid sender!
                sessions.first()
            } else {
                val cleaned = LocalContactActions.normalizeRecipientQuery(senderQuery)
                val qNorm = LocalSovereignBrain.normalizeDiacritics(cleaned.lowercase(Locale.ROOT))
                val stem = LocalContactActions.stripRomanianInflection(qNorm)
                sessions
                    .mapNotNull { session ->
                        val score = LocalContactActions.matchContactScore(qNorm, stem, session.senderName)
                        if (score > 0) session to score else null
                    }
                    .maxWithOrNull(compareBy<Pair<ReplySession, Int>> { it.second }.thenBy { it.first.timestampMs })
                    ?.first ?: return null
            }

            if (nowMs - target.timestampMs > MAX_SESSION_AGE_MS) {
                replySessions.remove(target.key)
                return null
            }

            return runCatching {
                val fillIn = Intent()
                val bundle = Bundle().apply {
                    putCharSequence(target.remoteInput.resultKey, cleanMsg)
                }
                RemoteInput.addResultsToIntent(arrayOf(target.remoteInput), fillIn, bundle)
                target.pendingIntent.send(context, 0, fillIn)
                "Răspuns expediat către ${target.senderName} prin ${target.appLabel}: „$cleanMsg” (livrarea depinde de aplicație)."
            }.getOrNull()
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
