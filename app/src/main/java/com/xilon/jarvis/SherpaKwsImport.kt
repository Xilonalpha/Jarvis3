package com.xilon.jarvis

import android.content.Context
import android.net.Uri
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipInputStream

/**
 * Atomically extracts a Sherpa-ONNX Keyword Spotting (KWS) ZIP archive into app-private `filesDir/kws/`.
 * Supports archives containing encoder/decoder/joiner `.onnx`, `tokens.txt`, optional `keywords.txt` and `bpe.model`.
 */
object SherpaKwsImport {
    const val KWS_DIRECTORY = "kws"
    private const val MAX_ENTRIES = 200
    private const val MAX_TOTAL_BYTES = 256L * 1024L * 1024L
    private val ALLOWED_EXTENSIONS = setOf("onnx", "txt", "model", "tokens", "json")

    fun kwsDirectory(context: Context): File = File(context.filesDir, KWS_DIRECTORY)

    fun installZip(context: Context, uri: Uri): List<String> {
        val target = kwsDirectory(context)
        val temp = File(context.filesDir, "kws-${UUID.randomUUID()}")
        check(temp.mkdirs()) { "Nu am putut crea directorul temporar KWS." }
        try {
            var total = 0L
            var count = 0
            val extracted = mutableListOf<String>()
            ZipInputStream(
                context.contentResolver.openInputStream(uri) ?: error("Arhiva ZIP nu poate fi deschisă.")
            ).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    require(++count <= MAX_ENTRIES) { "Arhivă KWS cu prea multe fișiere." }
                    if (entry.isDirectory) {
                        zip.closeEntry()
                        continue
                    }
                    val baseName = File(entry.name.replace('\\', '/')).name.trim()
                    val ext = baseName.substringAfterLast('.', "").lowercase(Locale.ROOT)
                    if (baseName.isEmpty() || baseName.startsWith(".") || ext !in ALLOWED_EXTENSIONS) {
                        zip.closeEntry()
                        continue
                    }
                    val out = File(temp, baseName).canonicalFile
                    require(out.path.startsWith(temp.canonicalPath + File.separator)) { "Cale ZIP invalidă." }
                    out.outputStream().use { dest ->
                        val buf = ByteArray(65536)
                        while (true) {
                            val n = zip.read(buf)
                            if (n < 0) break
                            total += n
                            require(total <= MAX_TOTAL_BYTES) { "Arhiva KWS depășește limita de 256 MB." }
                            dest.write(buf, 0, n)
                        }
                    }
                    if (out.length() > 0L) extracted += baseName
                    zip.closeEntry()
                }
            }

            val files = temp.listFiles()?.filter { it.isFile && it.length() > 0L }.orEmpty()
            val hasEncoder = files.any { it.extension.equals("onnx", true) && it.name.contains("encoder", true) }
            val hasDecoder = files.any { it.extension.equals("onnx", true) && it.name.contains("decoder", true) }
            val hasJoiner = files.any { it.extension.equals("onnx", true) && it.name.contains("joiner", true) }
            val hasTokens = files.any { it.extension.equals("txt", true) && it.name.contains("token", true) }
            require(hasEncoder && hasDecoder && hasJoiner && hasTokens) {
                "Arhiva KWS este incompletă. Sunt necesare: encoder*.onnx, decoder*.onnx, joiner*.onnx și tokens.txt."
            }

            if (target.exists()) target.deleteRecursively()
            check(temp.renameTo(target)) { "Instalarea modelului Sherpa KWS a eșuat." }
            return extracted.sorted()
        } finally {
            if (temp.exists()) temp.deleteRecursively()
        }
    }
}
