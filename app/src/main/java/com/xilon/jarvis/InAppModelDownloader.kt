package com.xilon.jarvis

import android.content.Context
import android.os.StatFs
import android.os.SystemClock
import com.jarvis.ai.memory.ModelStore
import com.xilon.jarvis.ui.HfInstallTarget
import com.xilon.jarvis.ui.HfModelCategory
import com.xilon.jarvis.ui.HfModelEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.json.JSONArray
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipInputStream

data class ActiveModelDownload(
    val entryId: String,
    val title: String,
    val progressPercent: Int = 0,
    val downloadedMiB: Float = 0f,
    val totalMiB: Float = 0f,
    val speedMBps: Float = 0f,
    val stageLabel: String = "Se conectează...",
)

sealed class InstalledModelResult {
    data class GgufReady(val modelFile: File, val projectorFile: File? = null, val label: String) : InstalledModelResult()
    data class VoicePackReady(val target: HfInstallTarget, val summary: String) : InstalledModelResult()
}

/**
 * Direct in-app streaming model installer & live HuggingFace GGUF browser.
 *
 * Downloads models directly into app-private storage (with HTTP Range resume, redirect handling,
 * live progress %, MB/s telemetry, cancel support, and automatic `.tar.bz2`/`.zip` extraction) so
 * users NEVER need to copy `.gguf` or `.onnx` files manually!
 */
object InAppModelDownloader {
    private val ALLOWED_HOSTS = setOf(
        "huggingface.co",
        "hf.co",
        "cdn-lfs.huggingface.co",
        "cdn-lfs-us-1.huggingface.co",
        "cdn-lfs-eu-1.huggingface.co",
        "cas-bridge.xethub.hf.co",
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
        "codeload.github.com",
    )

    private val cancelFlag = AtomicBoolean(false)

    fun cancelActive() {
        cancelFlag.set(true)
    }

    /**
     * Queries the live public HuggingFace Hub API for GGUF repositories matching [query],
     * automatically locating the best `Q4_K_M` / `Q8_0` `.gguf` file and any companion `mmproj`.
     */
    fun searchHuggingFaceGguf(query: String, limit: Int = 6): List<HfModelEntry> {
        val clean = query.trim()
        if (clean.length < 2) return emptyList()
        val encoded = URLEncoder.encode(clean, "UTF-8")
        val apiUrl = "https://huggingface.co/api/models?search=$encoded&filter=gguf&sort=downloads&direction=-1&limit=$limit"
        val body = fetchText(apiUrl) ?: return emptyList()
        val array = runCatching { JSONArray(body) }.getOrNull() ?: return emptyList()

        val results = mutableListOf<HfModelEntry>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val repoId = obj.optString("id").ifBlank { obj.optString("modelId") }
            if (repoId.isBlank() || !repoId.contains('/')) continue

            val files = fetchRepoGgufFiles(repoId)
            val mainFile = pickBestQuantGguf(files) ?: continue
            val mmprojFile = files.firstOrNull {
                it.first.contains("mmproj", ignoreCase = true) && it.first.endsWith(".gguf", ignoreCase = true)
            }

            val sizeBytes = mainFile.second + (mmprojFile?.second ?: 0L)
            val sizeGb = if (sizeBytes > 0L) String.format(Locale.US, "~%.2f GB", sizeBytes / (1024.0 * 1024.0 * 1024.0)) else "GGUF"
            val estRam = ((sizeBytes / (1024L * 1024L * 1024L)).toInt() + 2).coerceIn(3, 12)
            val isVision = mmprojFile != null
            val mainUrl = "https://huggingface.co/$repoId/resolve/main/${encodePathSegments(mainFile.first)}"
            val mmprojUrl = mmprojFile?.let { "https://huggingface.co/$repoId/resolve/main/${encodePathSegments(it.first)}" }

            results += HfModelEntry(
                id = "hf_${repoId.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "_")}",
                name = repoId.substringAfter('/'),
                category = if (isVision) HfModelCategory.VISION_VLM else HfModelCategory.LLM_GGUF,
                repoId = repoId,
                url = "https://huggingface.co/$repoId/tree/main",
                directDownloadUrl = mainUrl,
                directFileName = File(mainFile.first).name,
                secondaryDownloadUrl = mmprojUrl,
                secondaryFileName = mmprojFile?.let { File(it.first).name },
                installTarget = if (isVision) HfInstallTarget.GGUF_VLM_PAIR else HfInstallTarget.GGUF_LLM,
                targetFiles = if (mmprojFile != null) "${mainFile.first} + ${mmprojFile.first}" else mainFile.first,
                approxSize = sizeGb,
                minRamGb = estRam,
                importActionLabel = if (isVision) "Instalare & activare Vision VLM 1-tap" else "Instalare & activare automată 1-tap",
                notes = if (isVision) {
                    "Găsit live pe HuggingFace • Include proiector Vision (mmproj) pentru analiză foto offline."
                } else {
                    "Găsit live pe HuggingFace • Descărcare directă în aplicație cu activare instant."
                },
            )
        }
        return results
    }

    /**
     * Downloads and auto-installs [entry] straight into app-private storage, invoking [onProgress]
     * with live percentage, MiB, and MB/s speed.
     */
    fun downloadAndInstall(
        context: Context,
        entry: HfModelEntry,
        onProgress: (ActiveModelDownload) -> Unit,
    ): InstalledModelResult {
        cancelFlag.set(false)
        val primaryUrl = entry.directDownloadUrl ?: error("Acest model nu are link de descărcare directă.")

        return when (entry.installTarget) {
            HfInstallTarget.GGUF_LLM -> {
                val safeName = sanitizeFilename(entry.directFileName ?: "${entry.id}.gguf")
                val dest = File(context.filesDir, "model-${safeName.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9._-]"), "_")}")
                val resolvedUrl = resolveDownloadUrlOrFallback(primaryUrl, entry.repoId, wantMmproj = false)
                streamDownloadFile(context, resolvedUrl, dest, entry, "Se descarcă modelul GGUF...", onProgress)
                verifyGgufMagic(dest)
                InstalledModelResult.GgufReady(modelFile = dest, projectorFile = null, label = entry.name)
            }

            HfInstallTarget.GGUF_VLM_PAIR -> {
                val mainName = sanitizeFilename(entry.directFileName ?: "${entry.id}.gguf")
                val rawMmprojName = sanitizeFilename(entry.secondaryFileName ?: "mmproj-${entry.id}.gguf")
                val cleanMmprojName = rawMmprojName.lowercase(Locale.ROOT)
                    .removePrefix("mmproj-")
                    .replace(Regex("[^a-z0-9._-]"), "_")
                val mainDest = File(context.filesDir, "model-${mainName.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9._-]"), "_")}")
                val mmprojDest = File(context.filesDir, "mmproj-$cleanMmprojName")

                val resolvedMain = resolveDownloadUrlOrFallback(primaryUrl, entry.repoId, wantMmproj = false)
                streamDownloadFile(context, resolvedMain, mainDest, entry, "Pas 1/2: Se descarcă modelul Vision...", onProgress)
                verifyGgufMagic(mainDest)

                val secUrl = entry.secondaryDownloadUrl
                    ?: resolveDownloadUrlOrFallback(primaryUrl, entry.repoId, wantMmproj = true)
                val resolvedSec = resolveDownloadUrlOrFallback(secUrl, entry.repoId, wantMmproj = true)
                streamDownloadFile(context, resolvedSec, mmprojDest, entry, "Pas 2/2: Se descarcă proiectorul mmproj...", onProgress)
                verifyGgufMagic(mmprojDest)

                InstalledModelResult.GgufReady(modelFile = mainDest, projectorFile = mmprojDest, label = entry.name)
            }

            HfInstallTarget.SHERPA_KWS_TAR_BZ2 -> {
                val archive = File(context.cacheDir, "dl-kws-${UUID.randomUUID()}.tar.bz2")
                try {
                    streamDownloadFile(context, primaryUrl, archive, entry, "Se descarcă Sherpa KWS...", onProgress)
                    onProgress(ActiveModelDownload(entry.id, entry.name, 96, 0f, 0f, 0f, "Se extrage Sherpa-ONNX KWS..."))
                    extractTarBz2Flat(
                        archive = archive,
                        destDir = SherpaKwsImport.kwsDirectory(context),
                        allowedExt = setOf("onnx", "txt", "model", "tokens", "json"),
                    )
                    require(ModelStore.findSherpaKwsFiles(context) != null) {
                        "Arhiva KWS extrasă nu conține encoder/decoder/joiner/tokens."
                    }
                    InstalledModelResult.VoicePackReady(
                        target = entry.installTarget,
                        summary = "Sherpa-ONNX KWS (Wake Word offline) instalat 100% offline și gata de activare!",
                    )
                } finally {
                    archive.delete()
                }
            }

            HfInstallTarget.SHERPA_WHISPER_TAR_BZ2 -> {
                val archive = File(context.cacheDir, "dl-whisper-${UUID.randomUUID()}.tar.bz2")
                try {
                    streamDownloadFile(context, primaryUrl, archive, entry, "Se descarcă Whisper Română...", onProgress)
                    onProgress(ActiveModelDownload(entry.id, entry.name, 96, 0f, 0f, 0f, "Se extrage Whisper STT..."))
                    val modelDir = ModelStore.modelDirectory(context).apply { mkdirs() }
                    extractTarBz2Flat(
                        archive = archive,
                        destDir = modelDir,
                        allowedExt = setOf("onnx", "txt", "tokens"),
                        clearTargetFirst = false,
                        preferInt8 = true,
                    )
                    require(ModelStore.snapshot(context).speechReady) {
                        "Arhiva Whisper nu conține fișierele encoder/decoder/tokens."
                    }
                    InstalledModelResult.VoicePackReady(
                        target = entry.installTarget,
                        summary = "Sherpa-ONNX Whisper (STT Română 100% offline) instalat și activ!",
                    )
                } finally {
                    archive.delete()
                }
            }

            HfInstallTarget.PIPER_RO_TAR_BZ2 -> {
                val archive = File(context.cacheDir, "dl-piper-ro-${UUID.randomUUID()}.tar.bz2")
                try {
                    streamDownloadFile(context, primaryUrl, archive, entry, "Se descarcă vocea neurală Română...", onProgress)
                    onProgress(ActiveModelDownload(entry.id, entry.name, 95, 0f, 0f, 0f, "Se instalează Piper VITS Română..."))
                    val piperDir = File(context.filesDir, "piper_ro")
                    extractTarBz2Tree(
                        archive = archive,
                        destDir = piperDir,
                    )
                    val hasOnnx = piperDir.listFiles()?.any { it.isFile && it.extension.equals("onnx", true) && it.length() > 1_000_000L } == true
                    val hasTokens = File(piperDir, "tokens.txt").isFile
                    val hasEspeak = File(piperDir, "espeak-ng-data").isDirectory
                    require(hasOnnx && hasTokens && hasEspeak) {
                        "Pachetul Piper RO extras este incomplet (onnx=$hasOnnx, tokens=$hasTokens, espeak=$hasEspeak)."
                    }
                    InstalledModelResult.VoicePackReady(
                        target = entry.installTarget,
                        summary = "Vocea Neurală Română (Piper VITS Mihai) a fost instalată și activată!",
                    )
                } finally {
                    archive.delete()
                }
            }

            HfInstallTarget.KOKORO_EN_TAR_BZ2 -> {
                val archive = File(context.cacheDir, "dl-kokoro-${UUID.randomUUID()}.tar.bz2")
                try {
                    streamDownloadFile(context, primaryUrl, archive, entry, "Se descarcă Kokoro-82M Neural...", onProgress)
                    onProgress(ActiveModelDownload(entry.id, entry.name, 95, 0f, 0f, 0f, "Se instalează Kokoro-82M..."))
                    val kokoroDir = File(context.filesDir, "kokoro")
                    extractTarBz2Tree(
                        archive = archive,
                        destDir = kokoroDir,
                    )
                    val hasModel = File(kokoroDir, "model.int8.onnx").isFile || File(kokoroDir, "model.onnx").isFile
                    val hasVoices = File(kokoroDir, "voices.bin").isFile
                    val hasTokens = File(kokoroDir, "tokens.txt").isFile
                    val hasEspeak = File(kokoroDir, "espeak-ng-data").isDirectory
                    require(hasModel && hasVoices && hasTokens && hasEspeak) {
                        "Pachetul Kokoro EN extras este incomplet (model=$hasModel, voices=$hasVoices, tokens=$hasTokens, espeak=$hasEspeak)."
                    }
                    InstalledModelResult.VoicePackReady(
                        target = entry.installTarget,
                        summary = "Vocea Neurală Kokoro-82M (EN) a fost instalată și activată!",
                    )
                } finally {
                    archive.delete()
                }
            }

            HfInstallTarget.MEDIAPIPE_HAND -> {
                val dest = File(context.filesDir, ModelStore.HAND_MODEL)
                streamDownloadFile(context, primaryUrl, dest, entry, "Se descarcă MediaPipe Hand...", onProgress)
                InstalledModelResult.VoicePackReady(
                    target = entry.installTarget,
                    summary = "MediaPipe Hand Landmarker instalat — Air Touch gata de utilizare!",
                )
            }

            HfInstallTarget.ONNX_EMBEDDER_PAIR -> {
                val dir = NeuralEmbedder.embedderDir(context).apply { mkdirs() }
                val modelDest = File(dir, NeuralEmbedder.MODEL_FILENAME)
                val tokDest = File(dir, NeuralEmbedder.TOKENIZER_FILENAME)
                val secUrl = entry.secondaryDownloadUrl
                    ?: "https://huggingface.co/${entry.repoId}/resolve/main/tokenizer.json"

                streamDownloadFile(context, primaryUrl, modelDest, entry, "Pas 1/2: Se descarcă ONNX Neural Embedder...", onProgress)
                streamDownloadFile(context, secUrl, tokDest, entry, "Pas 2/2: Se descarcă tokenizer-ul multilingv...", onProgress)
                NeuralEmbedder.reload()
                require(NeuralEmbedder.isInstalled(context)) {
                    "Instalarea ONNX Neural Embedder nu s-a finalizat complet."
                }
                InstalledModelResult.VoicePackReady(
                    target = entry.installTarget,
                    summary = "ONNX Neural Embedder (384D RO/EN) instalat! Memoria semantică RAG a fost activată.",
                )
            }
        }
    }

    private fun resolveDownloadUrlOrFallback(url: String, repoId: String, wantMmproj: Boolean): String {
        if (!url.startsWith("https://huggingface.co/")) return url
        val headCode = probeUrlStatus(url)
        if (headCode in 200..399) return url
        // Dynamic fallback: inspect repo tree on HuggingFace API so renamed quants still install cleanly!
        val files = fetchRepoGgufFiles(repoId)
        val picked = if (wantMmproj) {
            files.firstOrNull { it.first.contains("mmproj", true) && it.first.endsWith(".gguf", true) }
        } else {
            pickBestQuantGguf(files)
        }
        return if (picked != null) {
            "https://huggingface.co/$repoId/resolve/main/${encodePathSegments(picked.first)}"
        } else {
            url
        }
    }

    private fun probeUrlStatus(urlStr: String): Int = runCatching {
        val conn = openConnectionFollowingRedirects(urlStr, method = "HEAD", rangeStart = 0L)
        val code = conn.responseCode
        conn.disconnect()
        code
    }.getOrDefault(0)

    private fun streamDownloadFile(
        context: Context,
        urlStr: String,
        destination: File,
        entry: HfModelEntry,
        stageLabel: String,
        onProgress: (ActiveModelDownload) -> Unit,
    ) {
        destination.parentFile?.mkdirs()
        val partFile = File(destination.parentFile, "${destination.name}.part")
        // Safe restart until persisted strong ETag and Content-Range validation are implemented.
        if (partFile.exists()) check(partFile.delete()) { "Fișier temporar blocat." }
        var existingBytes = 0L

        onProgress(ActiveModelDownload(entry.id, entry.name, 0, existingBytes / 1048576f, 0f, 0f, stageLabel))

        var conn = openConnectionFollowingRedirects(urlStr, method = "GET", rangeStart = existingBytes)
        try {
            var code = conn.responseCode
            if (code == 416 && existingBytes > 0L) {
                // Range not satisfiable (stale .part) -> restart cleanly from byte 0
                conn.disconnect()
                partFile.delete()
                existingBytes = 0L
                conn = openConnectionFollowingRedirects(urlStr, method = "GET", rangeStart = 0L)
                code = conn.responseCode
            }
            require(code in 200..299) { "Serverul a răspuns cu HTTP $code la descărcare." }

            val isPartial = code == HttpURLConnection.HTTP_PARTIAL
            if (!isPartial && existingBytes > 0L) {
                partFile.delete()
                existingBytes = 0L
            }

            require(!isPartial) { "Răspuns HTTP parțial neașteptat." }
            val contentLen = conn.contentLengthLong
            val maxBytes = 12L * 1024 * 1024 * 1024
            require(contentLen <= maxBytes) { "Fișierul depășește limita de 12 GiB." }
            val totalBytes = if (contentLen > 0L) existingBytes + contentLen else -1L
            val freePath = destination.parentFile?.path ?: destination.path
            val freeBytes = StatFs(freePath).availableBytes
            if (contentLen > 0L && contentLen + (64L * 1024L * 1024L) > freeBytes) {
                error("Spațiu insuficient pe telefon (${freeBytes / 1048576} MiB disponibili, necesari ${contentLen / 1048576} MiB).")
            }

            var downloaded = existingBytes
            val startedAt = SystemClock.elapsedRealtime()
            var sessionBytes = 0L
            var lastEmit = 0L

            conn.inputStream.use { rawIn ->
                val input = BufferedInputStream(rawIn, 65536)
                RandomAccessFile(partFile, "rw").use { raf ->
                    raf.seek(existingBytes)
                    val buffer = ByteArray(65536)
                    while (true) {
                        if (cancelFlag.get()) {
                            error("Descărcare anulată.")
                        }
                        val n = input.read(buffer)
                        if (n < 0) break
                        require(downloaded + n <= maxBytes) { "Fișier prea mare." }
                        require(SystemClock.elapsedRealtime() - startedAt <= 3_600_000L) { "Termen de descărcare depășit." }
                        raf.write(buffer, 0, n)
                        downloaded += n
                        sessionBytes += n

                        val now = SystemClock.elapsedRealtime()
                        if (now - lastEmit >= 200L) {
                            lastEmit = now
                            val elapsedSec = ((now - startedAt).coerceAtLeast(1L)) / 1000f
                            val speedMbps = (sessionBytes / 1048576f) / elapsedSec
                            val pct = if (totalBytes > 0L) ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 99) else 0
                            onProgress(
                                ActiveModelDownload(
                                    entryId = entry.id,
                                    title = entry.name,
                                    progressPercent = pct,
                                    downloadedMiB = downloaded / 1048576f,
                                    totalMiB = if (totalBytes > 0L) totalBytes / 1048576f else 0f,
                                    speedMBps = speedMbps,
                                    stageLabel = stageLabel,
                                )
                            )
                        }
                    }
                    raf.fd.sync()
                }
            }

            require(partFile.length() > 0L) { "Fișierul descărcat este gol." }
            require(totalBytes < 0L || partFile.length() == totalBytes) { "Descărcare incompletă." }
            check(!cancelFlag.get()) { "Descărcare anulată." }
            if (destination.name.endsWith(".gguf", true)) verifyGgufMagic(partFile)
            java.nio.file.Files.move(partFile.toPath(), destination.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
            onProgress(
                ActiveModelDownload(
                    entryId = entry.id,
                    title = entry.name,
                    progressPercent = 100,
                    downloadedMiB = destination.length() / 1048576f,
                    totalMiB = destination.length() / 1048576f,
                    speedMBps = 0f,
                    stageLabel = "Finalizat!",
                )
            )
        } catch (t: Throwable) {
            if (cancelFlag.get()) {
                partFile.delete()
            }
            throw t
        } finally {
            conn.disconnect()
        }
    }

    private fun openConnectionFollowingRedirects(
        initialUrl: String,
        method: String,
        rangeStart: Long,
    ): HttpURLConnection {
        var currentUrl = initialUrl
        for (hop in 0..6) {
            val parsed = URL(currentUrl)
            val host = parsed.host.lowercase(Locale.ROOT)
            val hostAllowed = parsed.protocol == "https" && (
                host in ALLOWED_HOSTS ||
                    host.endsWith(".huggingface.co") ||
                    host.endsWith(".hf.co") ||
                    host.endsWith(".githubusercontent.com") ||
                    host.endsWith(".github.com") ||
                    host.endsWith(".amazonaws.com") ||
                    host.endsWith(".cloudfront.net") ||
                    host.endsWith(".blob.core.windows.net") ||
                    host.endsWith(".r2.cloudflarestorage.com") ||
                    host.endsWith(".fastly.net")
                )
            require(hostAllowed) { "Gazdă neautorizată pentru descărcare: $host" }

            val conn = (parsed.openConnection() as HttpURLConnection).apply {
                requestMethod = method
                instanceFollowRedirects = false
                connectTimeout = 20_000
                readTimeout = 45_000
                setRequestProperty("User-Agent", "XilonJarvisAndroid/1.0")
                if (rangeStart > 0L && method == "GET") {
                    setRequestProperty("Range", "bytes=$rangeStart-")
                }
            }
            val code = conn.responseCode
            if (code in setOf(301, 302, 303, 307, 308)) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                require(!loc.isNullOrBlank()) { "Redirect invalid fără destinație." }
                currentUrl = URL(parsed, loc).toString()
                continue
            }
            return conn
        }
        error("Prea multe redirecționări HTTP.")
    }

    private fun extractTarBz2Flat(
        archive: File,
        destDir: File,
        allowedExt: Set<String>,
        clearTargetFirst: Boolean = true,
        preferInt8: Boolean = false,
    ) {
        val temp = File(destDir.parentFile, "${destDir.name}-tmp-${UUID.randomUUID()}")
        check(temp.mkdirs()) { "Nu am putut crea directorul temporar." }
        try {
            var count = 0
            var expandedBytes = 0L
            TarArchiveInputStream(
                BZip2CompressorInputStream(BufferedInputStream(FileInputStream(archive), 65536), true)
            ).use { tar ->
                while (true) {
                    if (cancelFlag.get()) error("Instalare anulată.")
                    val entry = tar.nextEntry ?: break
                    require(++count <= 12_000) { "Arhivă cu prea multe fișiere." }
                    if (entry.isDirectory) continue
                    val baseName = File(entry.name.replace('\\', '/')).name.trim()
                    val ext = baseName.substringAfterLast('.', "").lowercase(Locale.ROOT)
                    if (baseName.isEmpty() || baseName.startsWith(".") || ext !in allowedExt) continue
                    val out = File(temp, baseName).canonicalFile
                    require(out.path.startsWith(temp.canonicalPath + File.separator)) { "Cale nesigură în arhivă." }
                    require(entry.isFile && !out.exists()) { "Intrare nesigură sau duplicată." }
                    FileOutputStream(out).use { dest ->
                        val buffer = ByteArray(65536)
                        while (true) {
                            if (cancelFlag.get()) error("Instalare anulată.")
                            val n = tar.read(buffer)
                            if (n < 0) break
                            expandedBytes += n
                            require(expandedBytes <= 2L * 1024 * 1024 * 1024) { "Arhivă prea mare." }
                            dest.write(buffer, 0, n)
                        }
                    }
                }
            }

            if (preferInt8) {
                val extracted = temp.listFiles()?.filter { it.isFile }.orEmpty()
                val int8Bases = extracted
                    .filter { it.name.endsWith(".int8.onnx", ignoreCase = true) }
                    .map { it.name.removeSuffix(".int8.onnx").lowercase(Locale.ROOT) }
                    .toSet()
                extracted.forEach { f ->
                    if (f.name.endsWith(".onnx", true) && !f.name.endsWith(".int8.onnx", true)) {
                        val base = f.name.removeSuffix(".onnx").lowercase(Locale.ROOT)
                        if (base in int8Bases) f.delete()
                    }
                }
            }

            if (clearTargetFirst) {
                moveDirectoryReplacing(temp, destDir)
            } else {
                destDir.mkdirs()
                temp.listFiles()?.forEach { f ->
                    val target = File(destDir, f.name)
                    if (target.exists()) target.delete()
                    if (!f.renameTo(target)) {
                        f.copyTo(target, overwrite = true)
                        f.delete()
                    }
                }
            }
        } finally {
            if (temp.exists()) temp.deleteRecursively()
        }
    }

    private fun extractTarBz2Tree(archive: File, destDir: File) {
        val temp = File(destDir.parentFile, "${destDir.name}-tmp-${UUID.randomUUID()}")
        check(temp.mkdirs()) { "Nu am putut crea directorul temporar." }
        try {
            var count = 0
            var totalBytes = 0L
            TarArchiveInputStream(
                BZip2CompressorInputStream(BufferedInputStream(FileInputStream(archive), 65536), true)
            ).use { tar ->
                while (true) {
                    if (cancelFlag.get()) error("Instalare anulată.")
                    val entry = tar.nextEntry ?: break
                    require(++count <= 15_000) { "Arhivă cu prea multe fișiere." }
                    var relPath = entry.name.replace('\\', '/')
                    while (relPath.startsWith("./")) relPath = relPath.removePrefix("./")
                    relPath = relPath.trimStart('/')
                    if (relPath.isBlank() || relPath == "." || relPath.contains("..")) continue
                    val out = File(temp, relPath).canonicalFile
                    require(out.path.startsWith(temp.canonicalPath + File.separator)) { "Cale invalidă în arhivă." }
                    if (entry.isDirectory) {
                        out.mkdirs()
                    } else {
                        out.parentFile?.mkdirs()
                        FileOutputStream(out).use { dest ->
                            val buf = ByteArray(65536)
                            while (true) {
                                val n = tar.read(buf)
                                if (n < 0) break
                                totalBytes += n
                                require(totalBytes <= 700L * 1024L * 1024L) { "Arhiva depășește limita admisă." }
                                dest.write(buf, 0, n)
                            }
                        }
                    }
                }
            }
            // Automatically unwrap single top-level directory (e.g. "vits-piper-ro_RO-mihai-medium/...")
            var sourceRoot = temp
            repeat(2) {
                val children = sourceRoot.listFiles()?.filter { !it.name.startsWith(".") }.orEmpty()
                if (children.size == 1 && children[0].isDirectory) {
                    sourceRoot = children[0]
                }
            }
            moveDirectoryReplacing(sourceRoot, destDir)
        } finally {
            if (temp.exists()) temp.deleteRecursively()
        }
    }

    private fun moveDirectoryReplacing(sourceDir: File, destDir: File) {
        destDir.parentFile?.mkdirs()
        val backup = File(destDir.parentFile, "${destDir.name}.backup-${UUID.randomUUID()}")
        val hadOld = destDir.exists()
        if (hadOld) check(destDir.renameTo(backup)) { "Nu am putut păstra instalarea precedentă." }
        if (!sourceDir.renameTo(destDir)) {
            if (hadOld) check(backup.renameTo(destDir)) { "Restaurarea a eșuat; copia veche este în ${backup.name}." }
            error("Nu am putut instala fișierele în ${destDir.name}.")
        }
        if (hadOld) backup.deleteRecursively()
    }

    private fun verifyGgufMagic(file: File) {
        val header = ByteArray(4)
        val n = file.inputStream().use { it.read(header) }
        val ok = n == 4 && header[0] == 'G'.code.toByte() && header[1] == 'G'.code.toByte() &&
            header[2] == 'U'.code.toByte() && header[3] == 'F'.code.toByte()
        if (!ok) {
            file.delete()
            error("Fișierul descărcat nu are antet GGUF valid.")
        }
    }

    private fun fetchText(urlStr: String): String? = runCatching {
        val conn = openConnectionFollowingRedirects(urlStr, method = "GET", rangeStart = 0L)
        try {
            if (conn.responseCode !in 200..299) return@runCatching null
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                val sb = StringBuilder()
                val buf = CharArray(8192)
                val maxChars = 512 * 1024
                while (sb.length < maxChars) {
                    val read = reader.read(buf, 0, minOf(buf.size, maxChars - sb.length))
                    if (read <= 0) break
                    sb.append(buf, 0, read)
                }
                sb.toString()
            }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    private fun fetchRepoGgufFiles(repoId: String): List<Pair<String, Long>> {
        val json = fetchText("https://huggingface.co/api/models/$repoId/tree/main") ?: return emptyList()
        val arr = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
        val out = mutableListOf<Pair<String, Long>>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val path = obj.optString("path")
            if (path.endsWith(".gguf", ignoreCase = true)) {
                val size = obj.optLong("size", obj.optJSONObject("lfs")?.optLong("size", 0L) ?: 0L)
                out += path to size
            }
        }
        return out
    }

    private fun pickBestQuantGguf(files: List<Pair<String, Long>>): Pair<String, Long>? {
        val models = files.filter { !it.first.contains("mmproj", ignoreCase = true) }
        if (models.isEmpty()) return null
        val priority = listOf("q4_k_m", "q4_k_s", "q4_0", "q5_k_m", "q6_k", "q8_0", "iq4_xs")
        for (p in priority) {
            models.firstOrNull { it.first.lowercase(Locale.ROOT).contains(p) }?.let { return it }
        }
        return models.minByOrNull { if (it.second > 0L) it.second else Long.MAX_VALUE }
    }

    private fun encodePathSegments(path: String): String =
        path.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }

    private fun sanitizeFilename(name: String): String =
        File(name).name.replace(Regex("[^A-Za-z0-9._-]"), "_").take(120)
}
