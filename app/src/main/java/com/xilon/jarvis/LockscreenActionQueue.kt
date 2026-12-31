package com.xilon.jarvis

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper

/**
 * In-memory `KeyguardManager` + `Intent.ACTION_USER_PRESENT` auto-execution queue.
 *
 * Strictly bounded in size, protected by a 5-minute TTL, cancels pending `postDelayed`
 * callbacks on `clear()`, and re-verifies the device is unlocked before executing.
 * Note: intentionally RAM-only (not persisted across process kill) so stale actions
 * never surprise the user after a reboot.
 */
object LockscreenActionQueue {
    private const val MAX_QUEUE_SIZE = 10
    private const val ACTION_TTL_MS = 5 * 60_000L

    data class QueuedAction(
        val label: String,
        val enqueuedAtMs: Long = android.os.SystemClock.elapsedRealtime(),
        val run: () -> String,
    )

    private val queue = mutableListOf<QueuedAction>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var receiverRegistered = false
    private var flushGeneration = 0L
    private var onExecutedCallback: ((String, String) -> Unit)? = null
    private var appContextRef: Context? = null

    private val unlockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent?) {
            if (intent?.action == Intent.ACTION_USER_PRESENT) {
                flushNow(context.applicationContext)
            }
        }
    }

    fun isDeviceLocked(context: Context): Boolean = runCatching {
        val km = context.getSystemService(KeyguardManager::class.java)
        km?.isKeyguardLocked ?: true
    }.getOrDefault(true)

    @Synchronized
    fun enqueue(
        context: Context,
        label: String,
        onExecuted: ((label: String, result: String) -> Unit)? = null,
        action: () -> String,
    ): String {
        val appCtx = context.applicationContext
        appContextRef = appCtx
        if (onExecuted != null) onExecutedCallback = onExecuted
        pruneExpiredLocked(android.os.SystemClock.elapsedRealtime())
        if (queue.size >= MAX_QUEUE_SIZE) return "Coada este plină. Anulează o acțiune sau deblochează telefonul."
        queue.add(QueuedAction(label = label, run = action))
        ensureUnlockReceiver(appCtx)
        return "Telefonul este blocat cu PIN. Am pus în coadă (valabilă 5 min, doar în RAM) «$label» și o execut automat la deblocare."
    }

    @Synchronized
    fun pendingCount(): Int {
        pruneExpiredLocked(android.os.SystemClock.elapsedRealtime())
        return queue.size
    }

    @Synchronized
    fun pendingLabels(): List<String> {
        pruneExpiredLocked(android.os.SystemClock.elapsedRealtime())
        return queue.map { it.label }
    }

    @Synchronized
    fun clear() {
        queue.clear()
        flushGeneration++
        mainHandler.removeCallbacksAndMessages(null)
    }

    fun flushNow(context: Context? = appContextRef) {
        val toRun: List<QueuedAction>
        val gen: Long
        val now = android.os.SystemClock.elapsedRealtime()
        synchronized(this) {
            pruneExpiredLocked(now)
            if (queue.isEmpty()) return
            toRun = queue.toList()
            queue.clear()
            flushGeneration++
            gen = flushGeneration
        }
        toRun.forEachIndexed { idx, item ->
            mainHandler.postDelayed({
                val stillValid = synchronized(this) { flushGeneration == gen }
                if (!stillValid) return@postDelayed
                if (android.os.SystemClock.elapsedRealtime() - item.enqueuedAtMs > ACTION_TTL_MS) return@postDelayed
                if (context == null || isDeviceLocked(context)) return@postDelayed
                val res = runCatching { item.run() }.getOrElse { "Eroare la execuția după deblocare: ${it.message}" }
                onExecutedCallback?.invoke(item.label, res)
            }, 350L + idx * 1400L)
        }
    }

    private fun pruneExpiredLocked(nowMs: Long) {
        queue.removeAll { nowMs - it.enqueuedAtMs > ACTION_TTL_MS }
    }

    private fun ensureUnlockReceiver(appContext: Context) {
        if (receiverRegistered) return
        runCatching {
            val filter = IntentFilter(Intent.ACTION_USER_PRESENT)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(unlockReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                appContext.registerReceiver(unlockReceiver, filter)
            }
            receiverRegistered = true
        }
    }
}
