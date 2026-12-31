package com.xilon.jarvis

import java.util.concurrent.atomic.AtomicLong

/**
 * Explicit lifecycle state machine for local LLM inference orchestration.
 * Single coordinator guarantees serialized native execution, bounded queuing,
 * stale-session rejection, watchdog abort, and privacy-safe monotonic telemetry.
 */
enum class InferenceStage {
    IDLE,
    QUEUED,
    ROUTING,
    RETRIEVING,
    PREFILL,
    DECODING,
    CANCELLING,
    RECOVERING,
    COMPLETED,
    FAILED,
}

enum class InferencePriority(val rank: Int) {
    INTERACTIVE(0),
    TOOL(1),
    BACKGROUND(2),
}

/**
 * Privacy-safe per-request timing record (NEVER stores user prompts or assistant text).
 */
data class InferenceTelemetry(
    val requestId: Long,
    val priority: InferencePriority,
    val stage: InferenceStage,
    val queueWaitMs: Long,
    val tokenizeMs: Long,
    val prefillMs: Long,
    val ttftMs: Long,
    val decodeMs: Long,
    val totalMs: Long,
    val promptTokens: Long,
    val generatedTokens: Long,
    val cacheHitTokens: Long,
    val cancelled: Boolean,
    val timedOut: Boolean,
) {
    val tokensPerSecond: Float
        get() = if (decodeMs > 0L && generatedTokens > 0L) {
            (generatedTokens * 1000f) / decodeMs.toFloat()
        } else {
            0f
        }

    fun toSafeLogLine(): String =
        "req=$requestId prio=${priority.name} stage=${stage.name} " +
            "queue=${queueWaitMs}ms tok=${tokenizeMs}ms prefill=${prefillMs}ms " +
            "ttft=${ttftMs}ms decode=${decodeMs}ms total=${totalMs}ms " +
            "pTok=$promptTokens gTok=$generatedTokens kvHit=$cacheHitTokens " +
            "tps=${"%.1f".format(java.util.Locale.US, tokensPerSecond)} " +
            "cancel=$cancelled timeout=$timedOut"
}

class InferenceCoordinator(
    private val maxQueueSize: Int = 4,
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    private data class QueuedRequest(
        val id: Long,
        val priority: InferencePriority,
        val enqueuedAtMs: Long,
        val deadlineMs: Long,
    )

    private val lock = Any()
    private val seq = AtomicLong(1L)
    private val pending = ArrayList<QueuedRequest>()
    private val cancelledIds = LinkedHashSet<Long>()

    @Volatile
    var stage: InferenceStage = InferenceStage.IDLE
        private set

    @Volatile
    var activeRequestId: Long = 0L
        private set

    @Volatile
    var lastTelemetry: InferenceTelemetry? = null
        private set

    private var activePriority: InferencePriority = InferencePriority.INTERACTIVE
    private var activeEnqueuedAtMs: Long = 0L
    private var activeStartedAtMs: Long = 0L
    private var activeDeadlineMs: Long = Long.MAX_VALUE
    private var activeTimedOut: Boolean = false
    private var cancelStartedMs: Long = 0L

    private val telemetryHistory = ArrayDeque<InferenceTelemetry>(24)

    fun reserve(
        priority: InferencePriority = InferencePriority.INTERACTIVE,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    ): Long? {
        val now = clockMs()
        val id = seq.getAndIncrement()
        synchronized(lock) {
            expireQueued(now)
            if (stage == InferenceStage.RECOVERING || stage == InferenceStage.CANCELLING) return null
            if (activeRequestId == 0L && pending.isEmpty()) {
                startInternal(id, priority, now, now + timeoutMs.coerceAtLeast(1_000L))
                return id
            }
            if (pending.size >= maxQueueSize) {
                // Only evict a lower-priority queued item when an interactive request arrives
                val evictIdx = if (priority == InferencePriority.INTERACTIVE) {
                    pending.indexOfLast { it.priority.rank > priority.rank }
                } else {
                    -1
                }
                if (evictIdx < 0) return null
                val dropped = pending.removeAt(evictIdx)
                recordCancelledId(dropped.id)
            }
            pending += QueuedRequest(id, priority, now, now + timeoutMs.coerceAtLeast(1_000L))
            pending.sortWith(compareBy<QueuedRequest> { it.priority.rank }.thenBy { it.enqueuedAtMs })
            if (stage == InferenceStage.IDLE) {
                stage = InferenceStage.QUEUED
            }
            return id
        }
    }

    fun tryActivate(requestId: Long): Boolean = synchronized(lock) {
        expireQueued(clockMs())
        if (requestId in cancelledIds) return false
        if (activeRequestId == requestId) {
            if (clockMs() >= activeDeadlineMs) {
                cancel(requestId, timedOut = true)
                return false
            }
            return true
        }
        val head = pending.firstOrNull() ?: return false
        if (head.id != requestId || activeRequestId != 0L) return false
        pending.removeAt(0)
        startInternal(head.id, head.priority, head.enqueuedAtMs, head.deadlineMs)
        return true
    }

    fun isCurrent(requestId: Long): Boolean = synchronized(lock) {
        activeRequestId == requestId && requestId !in cancelledIds
    }

    fun isCancelled(requestId: Long): Boolean = synchronized(lock) {
        requestId in cancelledIds
    }

    fun updateStage(requestId: Long, next: InferenceStage) {
        synchronized(lock) {
            if (activeRequestId == requestId && stage != InferenceStage.CANCELLING && stage != InferenceStage.RECOVERING) {
                stage = next
            }
        }
    }

    fun cancel(requestId: Long, timedOut: Boolean = false): Boolean = synchronized(lock) {
        recordCancelledId(requestId)
        val removedIdx = pending.indexOfFirst { it.id == requestId }
        if (removedIdx >= 0) {
            pending.removeAt(removedIdx)
            if (activeRequestId == 0L && pending.isEmpty()) {
                stage = InferenceStage.IDLE
            }
            return true
        }
        if (activeRequestId == requestId) {
            if (stage != InferenceStage.CANCELLING && stage != InferenceStage.RECOVERING) {
                cancelStartedMs = clockMs()
                stage = InferenceStage.CANCELLING
            }
            if (timedOut) activeTimedOut = true
            return true
        }
        return false
    }

    fun cancelAllActive() = synchronized(lock) {
        if (activeRequestId != 0L) {
            cancel(activeRequestId)
        }
        pending.forEach { recordCancelledId(it.id) }
        pending.clear()
    }

    /**
     * Checks whether the active request exceeded its monotonic deadline.
     * Returns the requestId to abort if timed out, or null otherwise.
     */
    fun checkWatchdog(): Long? = synchronized(lock) {
        val id = activeRequestId
        expireQueued(clockMs())
        if (id == 0L || stage == InferenceStage.IDLE) return null
        if (stage == InferenceStage.CANCELLING && clockMs() - cancelStartedMs >= 5_000L) {
            stage = InferenceStage.RECOVERING
        }
        if (stage == InferenceStage.CANCELLING || stage == InferenceStage.RECOVERING) return null
        if (clockMs() >= activeDeadlineMs) {
            cancel(id, timedOut = true)
            return id
        }
        return null
    }

    fun complete(
        requestId: Long,
        nativeMetrics: NativeInferenceMetrics = NativeInferenceMetrics(),
        failed: Boolean = false,
    ): InferenceTelemetry? = synchronized(lock) {
        if (activeRequestId != requestId) return null
        val finishedAt = clockMs()
        val wasCancelled = requestId in cancelledIds || nativeMetrics.cancelled
        val finalStage = when {
            failed || wasCancelled -> InferenceStage.FAILED
            else -> InferenceStage.COMPLETED
        }
        val telemetry = InferenceTelemetry(
            requestId = requestId,
            priority = activePriority,
            stage = finalStage,
            queueWaitMs = (activeStartedAtMs - activeEnqueuedAtMs).coerceAtLeast(0L),
            tokenizeMs = nativeMetrics.tokenizeMs,
            prefillMs = nativeMetrics.prefillMs,
            ttftMs = nativeMetrics.ttftMs,
            decodeMs = nativeMetrics.decodeMs,
            totalMs = (finishedAt - activeEnqueuedAtMs).coerceAtLeast(0L),
            promptTokens = nativeMetrics.promptTokens,
            generatedTokens = nativeMetrics.generatedTokens,
            cacheHitTokens = nativeMetrics.cacheHitTokens,
            cancelled = wasCancelled,
            timedOut = activeTimedOut,
        )
        lastTelemetry = telemetry
        telemetryHistory.addLast(telemetry)
        while (telemetryHistory.size > 24) telemetryHistory.removeFirst()

        activeRequestId = 0L
        activeTimedOut = false
        stage = if (pending.isNotEmpty()) InferenceStage.QUEUED else InferenceStage.IDLE
        return telemetry
    }

    fun recentTelemetry(): List<InferenceTelemetry> = synchronized(lock) {
        telemetryHistory.toList()
    }

    fun queueDepth(): Int = synchronized(lock) { pending.size }

    private fun expireQueued(now: Long) {
        val expired = pending.filter { it.deadlineMs <= now }
        expired.forEach { recordCancelledId(it.id) }
        pending.removeAll(expired.toSet())
        if (activeRequestId == 0L && pending.isEmpty()) stage = InferenceStage.IDLE
    }

    private fun startInternal(id: Long, priority: InferencePriority, enqueuedAt: Long, deadline: Long) {
        activeRequestId = id
        activePriority = priority
        activeEnqueuedAtMs = enqueuedAt
        activeStartedAtMs = clockMs()
        activeDeadlineMs = deadline
        activeTimedOut = false
        stage = InferenceStage.ROUTING
    }

    private fun recordCancelledId(id: Long) {
        cancelledIds.add(id)
        while (cancelledIds.size > 64) {
            val it = cancelledIds.iterator()
            if (it.hasNext()) {
                it.next()
                it.remove()
            }
        }
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 65_000L
        const val STREAM_UI_COALESCE_MS = 50L
    }
}
