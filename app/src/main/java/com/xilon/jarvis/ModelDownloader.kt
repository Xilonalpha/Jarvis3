package com.xilon.jarvis

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment

/** Enqueues real background downloads of verified HTTPS Hugging Face model files into Downloads/. */
object ModelDownloader {

    fun enqueue(context: Context, title: String, fileName: String, url: String): String {
        val uri = Uri.parse(url)
        require(uri.scheme == "https" && uri.host == "huggingface.co") {
            "Descărcarea directă este permisă doar de pe https://huggingface.co."
        }
        val safeFile = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_").take(120)
        require(safeFile.isNotBlank()) { "Nume fișier invalid." }

        val manager = context.getSystemService(DownloadManager::class.java)
            ?: error("DownloadManager indisponibil pe dispozitiv.")
        val request = DownloadManager.Request(uri)
            .setTitle("XILON JARVIS: $title")
            .setDescription("Se descarcă $safeFile în Downloads")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, safeFile)
            .setAllowedOverMetered(true)
            .setAllowedOverRoaming(false)

        val id = manager.enqueue(request)
        return "Descărcare pornită (#$id): $safeFile → Downloads. După finalizare apasă „Importă”."
    }
}
