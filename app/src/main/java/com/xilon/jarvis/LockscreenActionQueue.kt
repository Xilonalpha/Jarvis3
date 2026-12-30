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
 * Real Android `KeyguardManager` + `Intent.ACTION_USER_PRESENT` auto-execution queue.
 *
 * When the phone is locked with a PIN/biometric and an outgoing action requires launching an
 * external app UI (e.g., first-time WhatsApp message without an active notification, or a new
 * Gmail compose), XILON queues the action and automatically executes it the instant the user
 * unlocks the screen — zero lost commands!
 */
object LockscreenActionQueue {
    data class QueuedAction(
        val label: String,
        val enqueuedAtMs: Long = System.currentTimeMillis(),
        val run: () -> String,
    )

    private val queue = mutableListOf<QueuedAction>()
    private var receiverRegistered = false
    private var onExecutedCallback: ((String, String) -> Unit)? = null

    private val unlockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent?) {
            if (intent?.action == Intent.ACTION_USER_PRESENT) {
                flushNow()
            }
        }
    }

    fun isDeviceLocked(context: Context): Boolean = runCatching {
        val km = context.getSystemService(KeyguardManager::class.java)
        km?.isKeyguardLocked == true
    }.getOrDefault(false)

    @Synchronized
    fun enqueue(
        context: Context,
        label: String,
        onExecuted: ((label: String, result: String) -> Unit)? = null,
        action: () -> String,
    ): String {
        if (onExecuted != null) onExecutedCallback = onExecuted
        queue.add(QueuedAction(label = label, run = action))
        ensureUnlockReceiver(context.applicationContext)
        return "Telefonul este blocat cu PIN. Am pus în coadă «$label» și o execut automat imediat ce deblochezi ecranul."
    }

    @Synchronized
    fun pendingCount(): Int = queue.size

    @Synchronized
    fun pendingLabels(): List<String> = queue.map { it.label }

    @Synchronized
    fun clear() {
        queue.clear()
    }

    fun flushNow() {
        val toRun: List<QueuedAction>
        synchronized(this) {
            if (queue.isEmpty()) return
            toRun = queue.toList()
            queue.clear()
        }
        val mainHandler = Handler(Looper.getMainLooper())
        toRun.forEachIndexed { idx, item ->
            mainHandler.postDelayed({
                val res = runCatching { item.run() }.getOrElse { "Eroare la execuția după deblocare: ${it.message}" }
                onExecutedCallback?.invoke(item.label, res)
            }, 350L + idx * 1400L)
        }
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
