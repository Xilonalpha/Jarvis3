package com.xilon.jarvis

class NativeModel : AutoCloseable {
    companion object {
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

    @Volatile
    private var cancelled = false

    @Volatile
    private var handle = 0L

    @Volatile
    var loadedModelName: String = ""
        private set

    @Volatile
    var loadedProjectorName: String = ""
        private set

    @Volatile
    var onProgress: ((String) -> Unit)? = null

    fun stop() {
        cancelled = true
        val h = handle
        if (h != 0L && nativeLibraryLoaded) {
            runCatching { abortModel(h) }
        }
    }

    fun isCancelled(): Boolean = cancelled

    fun resetCancellation() {
        cancelled = false
    }

    fun publishProgress(bytes: ByteArray) {
        onProgress?.invoke(bytes.toString(Charsets.UTF_8))
    }

    fun hardwareBackendSummary(): String {
        if (!nativeLibraryLoaded) {
            return "Motor nativ indisponibil (${nativeLoadError ?: "ABI nesuportat"})"
        }
        return runCatching { queryHardwareBackend() }.getOrDefault("CPU ARMv8-A NEON")
    }

    @Synchronized
    fun load(path: String, gpuLayers: Int = 99) {
        check(nativeLibraryLoaded) { "Motorul nativ GGUF nu a putut fi încărcat (${nativeLoadError ?: "eroare nativă"})." }
        close()
        handle = openModel(path, gpuLayers.coerceIn(0, 99))
        check(handle != 0L) { "Model loading failed" }
        loadedModelName = java.io.File(path).name
        loadedProjectorName = ""
    }

    @Synchronized
    fun loadProjector(mmprojPath: String): Boolean {
        if (handle == 0L) return false
        val ok = loadProjectorNative(handle, mmprojPath)
        loadedProjectorName = if (ok) java.io.File(mmprojPath).name else ""
        return ok
    }

    @Synchronized
    fun unloadProjector() {
        if (handle != 0L) {
            unloadProjectorNative(handle)
        }
        loadedProjectorName = ""
    }

    fun hasVisionProjector(): Boolean {
        val h = handle
        return h != 0L && runCatching { hasProjectorNative(h) }.getOrDefault(false)
    }

    /**
     * Pre-allocates the persistent KV cache context and warms up the static system prompt right
     * after model load so the very first user message begins generating almost instantly.
     */
    @Synchronized
    fun warmUp(
        systemPrompt: String,
        decodeThreads: Int = 4,
        batchThreads: Int = 6,
        context: Int = 1024,
    ) {
        if (handle == 0L || systemPrompt.isBlank()) return
        runCatching {
            warmUpModel(
                handle = handle,
                systemPromptBytes = systemPrompt.toByteArray(Charsets.UTF_8),
                decodeThreads = decodeThreads.coerceIn(1, 8),
                batchThreads = batchThreads.coerceIn(decodeThreads.coerceIn(1, 8), 8),
                context = context.coerceIn(512, 4096),
            )
        }
    }

    @Synchronized
    fun generate(
        prompt: String,
        threads: Int = 4,
        context: Int = 1024,
        maxTokens: Int = 128,
        history: List<Pair<String, String>> = emptyList(),
        batchThreads: Int = maxOf(threads, 4),
    ): String {
        check(handle != 0L) { "Model not loaded" }
        val all = history + ("user" to prompt)
        return infer(
            handle = handle,
            roles = all.map { it.first }.toTypedArray(),
            messages = all.map { it.second.toByteArray(Charsets.UTF_8) }.toTypedArray(),
            decodeThreads = threads.coerceIn(1, 8),
            batchThreads = batchThreads.coerceIn(threads.coerceIn(1, 8), 8),
            context = context.coerceIn(512, 4096),
            maxTokens = maxTokens.coerceIn(24, 1024),
        )
    }

    @Synchronized
    fun generateVision(
        imageBytes: ByteArray,
        systemPrompt: String,
        prompt: String,
        threads: Int = 4,
        context: Int = 2048,
        maxTokens: Int = 192,
        batchThreads: Int = maxOf(threads, 4),
    ): String {
        check(handle != 0L) { "Model not loaded" }
        check(hasVisionProjector()) { "Proiectorul Vision (mmproj) nu este încărcat." }
        return inferVision(
            handle = handle,
            imageBytes = imageBytes,
            systemPromptBytes = systemPrompt.toByteArray(Charsets.UTF_8),
            userPromptBytes = prompt.toByteArray(Charsets.UTF_8),
            decodeThreads = threads.coerceIn(1, 8),
            batchThreads = batchThreads.coerceIn(threads.coerceIn(1, 8), 8),
            context = context.coerceIn(1024, 4096),
            maxTokens = maxTokens.coerceIn(32, 768),
        )
    }

    @Synchronized
    override fun close() {
        val h = handle
        handle = 0L
        loadedModelName = ""
        loadedProjectorName = ""
        if (h != 0L) {
            freeModel(h)
        }
    }

    private external fun queryHardwareBackend(): String
    private external fun openModel(path: String, gpuLayers: Int): Long
    private external fun loadProjectorNative(handle: Long, mmprojPath: String): Boolean
    private external fun unloadProjectorNative(handle: Long)
    private external fun hasProjectorNative(handle: Long): Boolean
    private external fun abortModel(handle: Long)
    private external fun warmUpModel(
        handle: Long,
        systemPromptBytes: ByteArray,
        decodeThreads: Int,
        batchThreads: Int,
        context: Int,
    )
    private external fun infer(
        handle: Long,
        roles: Array<String>,
        messages: Array<ByteArray>,
        decodeThreads: Int,
        batchThreads: Int,
        context: Int,
        maxTokens: Int,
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
    ): String
    private external fun freeModel(handle: Long)
}
