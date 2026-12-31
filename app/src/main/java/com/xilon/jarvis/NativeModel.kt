package com.xilon.jarvis

import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Monotonic per-stage telemetry returned from the native llama.cpp session.
 * Never contains private user prompts or assistant text.
 */
data class NativeInferenceMetrics(
    val tokenizeMs: Long = 0L,
    val prefillMs: Long = 0L,
    val ttftMs: Long = 0L,
    val decodeMs: Long = 0L,
    val promptTokens: Long = 0L,
    val generatedTokens: Long = 0L,
    val cacheHitTokens: Long = 0L,
    val cancelled: Boolean = false,
) {
    val tokensPerSecond: Float
        get() = if (decodeMs > 0L && generatedTokens > 0L) {
            (generatedTokens * 1000f) / decodeMs.toFloat()
        } else {
            0f
        }
}

class NativeModel : AutoCloseable {
    companion object {
        private val watchdog = ScheduledThreadPoolExecutor(1) { task ->
        Thread(task, "jarvis-native-watchdog").apply { isDaemon = true }
    }.apply { removeOnCancelPolicy = true }

        @Volatile
        var nativeLibraryLoaded: Boolean = false
            private set

        @Volatile
        var nativeLoadError: String? = null
            private set

        init {
            try {
                System.loadLibrary("xilon_llama")
                nativeLibraryLoaded = true
            } catch (t: Throwable) {
                nativeLibraryLoaded = false
                nativeLoadError = t.message ?: t.javaClass.simpleName
            }
        }
    }

    private val lifecycleLock = Object()
    private val admission = NativeInferenceGate(4)
    private val metricsBySession = object : LinkedHashMap<Long, NativeInferenceMetrics>(16, 0.75f, false) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, NativeInferenceMetrics>?): Boolean = size > 24
    }
    private var deferredFree = 0L
    private var loadEpoch = 0L
    private val sessionSeq = AtomicLong(1L)

    // Guarded by lifecycleLock — guarantees freeModel() never races with abortModel()/infer()/inferVision().
    private var inFlightCalls: Int = 0
    private var closing: Boolean = false

    @Volatile
    private var cancelled = false

    @Volatile
    private var activeSessionId = 0L


    @Volatile
    private var handle = 0L

    @Volatile
    var loadedModelName: String = ""
        private set

    @Volatile
    var loadedProjectorName: String = ""
        private set

    @Volatile
    private var onProgress: ((String) -> Unit)? = null

    @Volatile
    private var progressOwnerSessionId: Long = 0L

    fun nextSessionId(): Long = sessionSeq.getAndIncrement()

    fun setSessionProgressListener(sessionId: Long, listener: ((String) -> Unit)?) {
        synchronized(lifecycleLock) {
            progressOwnerSessionId = sessionId
            onProgress = listener
        }
    }

    fun clearSessionProgressListener(sessionId: Long) {
        synchronized(lifecycleLock) {
            if (progressOwnerSessionId == sessionId) {
                onProgress = null
                progressOwnerSessionId = 0L
            }
        }
    }

    /** Stop active and queued native work; never release the owner until JNI returns. */
    fun stop() {
        val id = admission.cancelAll()
        cancelled = true
        if (id != 0L) abortSession(id)
    }

    fun abortSession(sessionId: Long) {
        if (!admission.cancel(sessionId)) return
        synchronized(lifecycleLock) {
            // Gate owner may have changed while acquiring the lifecycle lock.
            if (admission.activeId() != sessionId || handle == 0L || closing) return
            cancelled = true
            runCatching { abortModel(handle, sessionId) }
        }
    }

    fun isCancelled(): Boolean {
        val cur = activeSessionId
        return if (cur > 0L) admission.isCancelled(cur) else cancelled
    }

    fun isSessionCancelled(sessionId: Long): Boolean = admission.isCancelled(sessionId)

    // Legacy callers may reset the display status, never an admitted session's cancellation.
    fun resetCancellation() {
        if (admission.activeId() == 0L) cancelled = false
    }

    fun publishProgress(bytes: ByteArray) {
        val cur = activeSessionId
        val listener = synchronized(lifecycleLock) {
            if (cur == 0L || progressOwnerSessionId != cur || admission.isCancelled(cur)) null
            else onProgress
        }
        listener?.invoke(bytes.toString(Charsets.UTF_8))
    }

    fun getSessionMetrics(sessionId: Long): NativeInferenceMetrics =
        synchronized(lifecycleLock) { metricsBySession[sessionId] ?: NativeInferenceMetrics() }

    private fun <T> admitted(
        id: Long = nextSessionId(),
        priority: InferencePriority = InferencePriority.TOOL,
        timeoutMs: Long = 65_000L,
        block: () -> T,
    ): T {
        val start = System.nanoTime()
        check(admission.acquire(id, priority.rank, minOf(timeoutMs, 15_000L))) {
            "Motor GGUF ocupat, cerere expirată sau anulată."
        }
        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
        val deadline = watchdog.schedule({ abortSession(id) }, (timeoutMs - elapsedMs).coerceAtLeast(1L), TimeUnit.MILLISECONDS)
        try {
            check(!admission.isCancelled(id)) { "Cerere GGUF anulată." }
            return block()
        } finally {
            deadline.cancel(false)
            cancelled = admission.isCancelled(id)
            admission.release(id)
        }
    }

    fun getLastMetrics(): NativeInferenceMetrics {
        val h = acquireHandleForNonBlockingCall() ?: return NativeInferenceMetrics()
        return try { readMetrics(h) } finally { releaseHandle() }
    }

    private fun readMetrics(h: Long): NativeInferenceMetrics {
        return if (!nativeLibraryLoaded) {
                NativeInferenceMetrics()
            } else {
                val arr = runCatching { getLastMetricsNative(h) }.getOrNull()
                if (arr != null && arr.size >= 8) {
                    NativeInferenceMetrics(
                        tokenizeMs = arr[0],
                        prefillMs = arr[1],
                        ttftMs = arr[2],
                        decodeMs = arr[3],
                        promptTokens = arr[4],
                        generatedTokens = arr[5],
                        cacheHitTokens = arr[6],
                        cancelled = arr[7] != 0L,
                    )
                } else {
                    NativeInferenceMetrics()
                }
            }
    }

    fun hardwareBackendSummary(): String {
        if (!nativeLibraryLoaded) {
            return "Motor nativ indisponibil (${nativeLoadError ?: "ABI nesuportat"})"
        }
        return runCatching { queryHardwareBackend() }.getOrDefault("CPU ARMv8-A NEON")
    }

    fun load(path: String, gpuLayers: Int = 99) {
        check(nativeLibraryLoaded) { "Motorul nativ GGUF nu a putut fi încărcat (${nativeLoadError ?: "eroare nativă"})." }
        admitted(timeoutMs = 120_000L) {
            detachModel()
            val epoch = synchronized(lifecycleLock) {
                check(!closing) { "Motorul precedent încă se închide." }
                loadEpoch
            }
            val newHandle = openModel(path, gpuLayers.coerceIn(0, 99))
            check(newHandle != 0L) { "Model loading failed" }
            synchronized(lifecycleLock) {
                if (epoch != loadEpoch || admission.isCancelled(admission.activeId())) {
                    freeModel(newHandle)
                    error("Încărcare model anulată.")
                }
                handle = newHandle
                cancelled = false
                activeSessionId = 0L
                loadedModelName = java.io.File(path).name
                loadedProjectorName = ""
            }
        }
    }

    fun loadProjector(mmprojPath: String): Boolean = admitted {
        val h = acquireHandleForNonBlockingCall() ?: return@admitted false
        try {
            val ok = loadProjectorNative(h, mmprojPath)
            synchronized(lifecycleLock) {
                if (handle != h || admission.isCancelled(admission.activeId())) false
                else {
                    loadedProjectorName = if (ok) java.io.File(mmprojPath).name else ""
                    ok
                }
            }
        } finally {
            releaseHandle()
        }
    }

    fun unloadProjector() = admitted {
        val h = acquireHandleForNonBlockingCall()
        try {
            if (h != null) unloadProjectorNative(h)
        } finally {
            if (h != null) releaseHandle()
        }
        loadedProjectorName = ""
    }

    fun hasVisionProjector(): Boolean = synchronized(lifecycleLock) {
        handle != 0L && !closing && loadedProjectorName.isNotEmpty()
    }

    /**
     * Pre-allocates the persistent KV cache context and warms up the static system prompt right
     * after model load so the very first user message begins generating almost instantly.
     */
    fun warmUp(
        systemPrompt: String,
        decodeThreads: Int = 4,
        batchThreads: Int = 6,
        context: Int = 1024,
    ) = admitted(timeoutMs = 45_000L) {
        if (systemPrompt.isBlank()) return@admitted
        val h = acquireHandleForNonBlockingCall() ?: return@admitted
        try {
            runCatching {
                warmUpModel(
                    handle = h,
                    systemPromptBytes = systemPrompt.toByteArray(Charsets.UTF_8),
                    decodeThreads = decodeThreads.coerceIn(1, 8),
                    batchThreads = batchThreads.coerceIn(decodeThreads.coerceIn(1, 8), 8),
                    context = context.coerceIn(512, 4096),
                    sessionId = admission.activeId(),
                )
            }
        } finally {
            releaseHandle()
        }
    }

    fun generate(
        prompt: String,
        threads: Int = 4,
        context: Int = 1024,
        maxTokens: Int = 128,
        history: List<Pair<String, String>> = emptyList(),
        batchThreads: Int = maxOf(threads, 4),
        greedy: Boolean = false,
        sessionId: Long = nextSessionId(),
        priority: InferencePriority = InferencePriority.TOOL,
        timeoutMs: Long = 65_000L,
    ): String = admitted(sessionId, priority, timeoutMs) {
        val h = acquireHandleForNonBlockingCall() ?: error("Model not loaded")
        try {
            if (admission.isCancelled(sessionId)) {
                return@admitted ""
            }
            activeSessionId = sessionId
            cancelled = false
            val all = history + ("user" to prompt)
            val result = infer(
                handle = h,
                roles = all.map { it.first }.toTypedArray(),
                messages = all.map { it.second.toByteArray(Charsets.UTF_8) }.toTypedArray(),
                decodeThreads = threads.coerceIn(1, 8),
                batchThreads = batchThreads.coerceIn(threads.coerceIn(1, 8), 8),
                context = context.coerceIn(512, 4096),
                maxTokens = maxTokens.coerceIn(24, 1024),
                greedy = greedy,
                sessionId = sessionId,
            )
            if (admission.isCancelled(sessionId)) "" else result
        } finally {
            val metrics = if (activeSessionId == sessionId) readMetrics(h) else NativeInferenceMetrics(cancelled = admission.isCancelled(sessionId))
            synchronized(lifecycleLock) { metricsBySession[sessionId] = metrics }
            if (activeSessionId == sessionId) {
                activeSessionId = 0L
            }
            releaseHandle()
        }
    }

    fun generateVision(
        imageBytes: ByteArray,
        systemPrompt: String,
        prompt: String,
        threads: Int = 4,
        context: Int = 2048,
        maxTokens: Int = 192,
        batchThreads: Int = maxOf(threads, 4),
        sessionId: Long = nextSessionId(),
        priority: InferencePriority = InferencePriority.TOOL,
        timeoutMs: Long = 65_000L,
    ): String = admitted(sessionId, priority, timeoutMs) {
        val h = acquireHandleForNonBlockingCall() ?: error("Model not loaded")
        try {
            check(hasProjectorNative(h)) { "Proiectorul Vision (mmproj) nu este încărcat." }
            if (admission.isCancelled(sessionId)) {
                return@admitted ""
            }
            activeSessionId = sessionId
            cancelled = false
            val result = inferVision(
                handle = h,
                imageBytes = imageBytes,
                systemPromptBytes = systemPrompt.toByteArray(Charsets.UTF_8),
                userPromptBytes = prompt.toByteArray(Charsets.UTF_8),
                decodeThreads = threads.coerceIn(1, 8),
                batchThreads = batchThreads.coerceIn(threads.coerceIn(1, 8), 8),
                context = context.coerceIn(1024, 4096),
                maxTokens = maxTokens.coerceIn(32, 768),
                sessionId = sessionId,
            )
            if (admission.isCancelled(sessionId)) "" else result
        } finally {
            val metrics = if (activeSessionId == sessionId) readMetrics(h) else NativeInferenceMetrics(cancelled = admission.isCancelled(sessionId))
            synchronized(lifecycleLock) { metricsBySession[sessionId] = metrics }
            if (activeSessionId == sessionId) {
                activeSessionId = 0L
            }
            releaseHandle()
        }
    }

    override fun close() {
        stop()
        detachModel()
    }

    /** Retire the handle. The last JNI caller, not the UI, frees an in-use model. */
    private fun detachModel() {
        var handleToFree = 0L
        synchronized(lifecycleLock) {
            loadEpoch++
            if (handle != 0L) {
                closing = true
                val h = handle
                handle = 0L
                if (nativeLibraryLoaded) runCatching { abortModel(h, admission.activeId()) }
                if (inFlightCalls == 0) {
                    handleToFree = h
                    closing = false
                } else {
                    deferredFree = h
                }
            }
            onProgress = null
            progressOwnerSessionId = 0L
            loadedModelName = ""
            loadedProjectorName = ""
        }
        if (handleToFree != 0L && nativeLibraryLoaded) freeModel(handleToFree)
    }

    private fun acquireHandleForNonBlockingCall(): Long? {
        synchronized(lifecycleLock) {
            if (closing || handle == 0L) return null
            inFlightCalls++
            return handle
        }
    }

    private fun releaseHandle() {
        var handleToFree = 0L
        synchronized(lifecycleLock) {
            check(inFlightCalls > 0)
            inFlightCalls--
            if (inFlightCalls == 0 && deferredFree != 0L) {
                handleToFree = deferredFree
                deferredFree = 0L
                closing = false
            }
        }
        if (handleToFree != 0L && nativeLibraryLoaded) freeModel(handleToFree)
    }

    private external fun queryHardwareBackend(): String
    private external fun openModel(path: String, gpuLayers: Int): Long
    private external fun loadProjectorNative(handle: Long, mmprojPath: String): Boolean
    private external fun unloadProjectorNative(handle: Long)
    private external fun hasProjectorNative(handle: Long): Boolean
    private external fun abortModel(handle: Long, sessionId: Long)
    private external fun getLastMetricsNative(handle: Long): LongArray
    private external fun warmUpModel(
        handle: Long,
        systemPromptBytes: ByteArray,
        decodeThreads: Int,
        batchThreads: Int,
        context: Int,
        sessionId: Long,
    )
    private external fun infer(
        handle: Long,
        roles: Array<String>,
        messages: Array<ByteArray>,
        decodeThreads: Int,
        batchThreads: Int,
        context: Int,
        maxTokens: Int,
        greedy: Boolean,
        sessionId: Long,
    ): String
    private external fun inferVision(
        handle: Long,
        imageBytes: ByteArray,
        systemPromptBytes: ByteArray,
        userPromptBytes: ByteArray,
        decodeThreads: Int,
        batchThreads: Int,
        context: Int,
        maxTokens: Int,
        sessionId: Long,
    ): String
    private external fun freeModel(handle: Long)
}
