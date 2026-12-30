package com.xilon.jarvis

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.MediaStore
import android.provider.Settings
import java.util.Locale

class DeviceActions(private val context: Context) {

    companion object {
        @Volatile
        private var torchEnabled = false

        fun isTorchEnabled(): Boolean = torchEnabled
    }

    private fun apps() = context.packageManager
        .queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        .filter { it.activityInfo.exported && it.activityInfo.packageName != context.packageName }
        .distinctBy { it.activityInfo.packageName }

    fun openApp(name: String): String = launch(name)

    private fun launch(name: String): String {
        val cleaned = name.trim().trim('.', '!', '?')
        if (cleaned.isBlank()) return "Specifică numele aplicației."
        val normQuery = LocalSovereignBrain.normalizeDiacritics(cleaned.lowercase(Locale.ROOT))

        // Direct common Romanian aliases -> packages
        val aliasPackages = mapOf(
            "whatsapp" to listOf("com.whatsapp", "com.whatsapp.w4b"),
            "gmail" to listOf("com.google.android.gm"),
            "email" to listOf("com.google.android.gm"),
            "mail" to listOf("com.google.android.gm"),
            "spotify" to listOf("com.spotify.music"),
            "youtube" to listOf("com.google.android.youtube"),
            "youtube music" to listOf("com.google.android.apps.youtube.music"),
            "maps" to listOf("com.google.android.apps.maps"),
            "harti" to listOf("com.google.android.apps.maps"),
            "waze" to listOf("com.waze"),
            "chrome" to listOf("com.android.chrome"),
            "browser" to listOf("com.android.chrome"),
            "instagram" to listOf("com.instagram.android"),
            "facebook" to listOf("com.facebook.katana"),
            "tiktok" to listOf("com.zhiliaoapp.musically", "com.ss.android.ugc.trill"),
            "telegram" to listOf("org.telegram.messenger"),
            "ceas" to listOf("com.google.android.deskclock", "com.sec.android.app.clockpackage"),
            "calculator" to listOf("com.google.android.calculator", "com.sec.android.app.popupcalculator"),
            "calendar" to listOf("com.google.android.calendar", "com.samsung.android.calendar"),
        )
        aliasPackages[normQuery]?.forEach { pkg ->
            val launchIntent = context.packageManager.getLaunchIntentForPackage(pkg)
            if (launchIntent != null) {
                return launchIntent(launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), "Am deschis $cleaned.")
            }
        }

        val allApps = apps()
        val exact = allApps.filter {
            val labelNorm = LocalSovereignBrain.normalizeDiacritics(it.loadLabel(context.packageManager).toString().lowercase(Locale.ROOT))
            labelNorm == normQuery || it.activityInfo.packageName.equals(cleaned, true)
        }
        val partial = if (exact.isNotEmpty()) exact else allApps.filter {
            val labelNorm = LocalSovereignBrain.normalizeDiacritics(it.loadLabel(context.packageManager).toString().lowercase(Locale.ROOT))
            labelNorm.contains(normQuery) || normQuery.contains(labelNorm)
        }
        val best = partial.firstOrNull() ?: allApps.minByOrNull {
            val labelNorm = LocalSovereignBrain.normalizeDiacritics(it.loadLabel(context.packageManager).toString().lowercase(Locale.ROOT))
            GraphifyAnalyzer.levenshtein(labelNorm, normQuery)
        }?.takeIf {
            val labelNorm = LocalSovereignBrain.normalizeDiacritics(it.loadLabel(context.packageManager).toString().lowercase(Locale.ROOT))
            GraphifyAnalyzer.levenshtein(labelNorm, normQuery) <= 2
        } ?: return "Aplicație negăsită: $cleaned"

        val info = best.activityInfo
        val label = best.loadLabel(context.packageManager).toString()
        val targetIntent = Intent.makeMainActivity(ComponentName(info.packageName, info.name))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return launchIntent(targetIntent, "Am deschis $label.")
    }

    fun setTorch(enable: Boolean): String {
        val camManager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            ?: return "CameraManager indisponibil."
        return try {
            val cameraId = camManager.cameraIdList.firstOrNull { id ->
                val chars = camManager.getCameraCharacteristics(id)
                val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                val facing = chars.get(CameraCharacteristics.LENS_FACING)
                hasFlash && facing == CameraCharacteristics.LENS_FACING_BACK
            } ?: camManager.cameraIdList.firstOrNull { id ->
                camManager.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return "Dispozitivul nu are bliț / lanternă disponibilă."
            camManager.setTorchMode(cameraId, enable)
            torchEnabled = enable
            if (enable) "Lanterna a fost pornită." else "Lanterna a fost oprită."
        } catch (e: Exception) {
            "Eroare lanternă: ${e.message}"
        }
    }

    fun networkStatus(): String {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return "Rețea: indisponibilă"
        val active = cm.activeNetwork ?: return "Rețea: Offline"
        val caps = cm.getNetworkCapabilities(active) ?: return "Rețea: Offline"
        val transports = buildList {
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) add("Wi-Fi")
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) add("Date mobile")
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) add("Ethernet")
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) add("VPN")
        }
        val validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        val kind = transports.joinToString(" + ").ifBlank { "Activă" }
        return "Rețea: $kind (${if (validated) "internet confirmat" else "fără validare internet"})"
    }

    fun execute(command: String): String? {
        val raw = command.trim()
        if (raw.equals("lista aplicații", true)) {
            return apps()
                .map { "${it.loadLabel(context.packageManager)} (${it.activityInfo.packageName})" }
                .sorted()
                .joinToString("\n")
                .ifEmpty { "Nicio aplicație vizibilă." }
        }
        if (raw.startsWith("lansează ", true)) return launch(raw.substringAfter(" ").trim())

        val q = raw.lowercase(Locale.ROOT)

        when (q) {
            "rețea", "retea" -> return networkStatus()
            "lanterna pornită", "lanterna pornita", "pornește lanterna", "porneste lanterna" -> return setTorch(true)
            "lanterna oprită", "lanterna oprita", "oprește lanterna", "opreste lanterna" -> return setTorch(false)
            "lanterna", "lanternă" -> return setTorch(!torchEnabled)
            "deschide camera", "pornește camera", "porneste camera", "fă o poză", "fa o poza" -> {
                return launchIntent(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), "Am deschis camera foto.")
            }
            "filmează", "filmeaza", "deschide video" -> {
                return launchIntent(Intent(MediaStore.INTENT_ACTION_VIDEO_CAMERA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), "Am deschis camera video.")
            }
            "deschide galeria", "deschide galerie" -> {
                val gallery = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_GALLERY)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                return launchIntent(gallery, "Am deschis galeria.")
            }
            "mod silențios", "mod silentios", "telefon silențios" -> {
                return runCatching {
                    val audio = context.getSystemService(AudioManager::class.java)
                    audio.ringerMode = AudioManager.RINGER_MODE_SILENT
                    "Telefonul a fost pus pe modul silențios."
                }.getOrElse {
                    launchIntent(Intent(Settings.ACTION_SOUND_SETTINGS), "Deschid setările de sunet (Android cere acces Nu deranjați pentru silențios).")
                }
            }
            "mod vibrații", "mod vibratii", "pe vibrații" -> {
                return runCatching {
                    val audio = context.getSystemService(AudioManager::class.java)
                    audio.ringerMode = AudioManager.RINGER_MODE_VIBRATE
                    "Telefonul a fost pus pe vibrații."
                }.getOrElse {
                    launchIntent(Intent(Settings.ACTION_SOUND_SETTINGS), "Deschid setările de sunet.")
                }
            }
            "mod sunet", "sunet normal", "sonerie pornită" -> {
                return runCatching {
                    val audio = context.getSystemService(AudioManager::class.java)
                    audio.ringerMode = AudioManager.RINGER_MODE_NORMAL
                    "Sunetul normal al telefonului a fost reactivat."
                }.getOrElse {
                    launchIntent(Intent(Settings.ACTION_SOUND_SETTINGS), "Deschid setările de sunet.")
                }
            }
            "clipboard" -> {
                val cm = context.getSystemService(ClipboardManager::class.java)
                val text = cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
                return if (text.isNullOrBlank()) "Clipboard gol." else "Clipboard: ${text.take(600)}"
            }
        }

        if (q.startsWith("copiază ") || q.startsWith("copiaza ")) {
            val content = raw.substringAfter(" ").trim()
            if (content.isBlank()) return "Specifică textul de copiat."
            val cm = context.getSystemService(ClipboardManager::class.java)
            cm?.setPrimaryClip(ClipData.newPlainText("XILON JARVIS", content))
            return "Text copiat în clipboard."
        }

        if (q.startsWith("navighează ") || q.startsWith("navigheaza ")) {
            val dest = raw.substringAfter(" ").trim()
            if (dest.isBlank()) return "Specifică destinația."
            val uri = Uri.parse("geo:0,0").buildUpon().appendQueryParameter("q", dest).build()
            return launchIntent(Intent(Intent.ACTION_VIEW, uri), "Navigație deschisă spre: $dest")
        }

        if (q.startsWith("caută ") || q.startsWith("cauta ")) {
            val query = raw.substringAfter(" ").trim()
            if (query.isBlank()) return "Specifică termenul de căutare."
            val uri = Uri.parse("https://www.google.com/search").buildUpon().appendQueryParameter("q", query).build()
            return launchIntent(Intent(Intent.ACTION_VIEW, uri), "Căutare web deschisă pentru: $query")
        }

        if (q.startsWith("mesaj ")) {
            val rest = raw.substringAfter(" ").trim()
            val parts = rest.split(" ", limit = 2)
            val number = parts.getOrNull(0).orEmpty()
            val body = parts.getOrNull(1).orEmpty().trim()
            if (!Regex("[+]?[0-9]{3,15}").matches(number)) return "Format: mesaj <număr> <text>"
            val smsIntent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$number")).apply {
                if (body.isNotEmpty()) putExtra("sms_body", body)
            }
            return launchIntent(smsIntent, "Composer SMS deschis pentru $number; confirmă trimiterea manual.")
        }

        if (q.startsWith("eveniment ")) {
            val title = raw.substringAfter(" ").trim()
            if (title.isBlank()) return "Format: eveniment <titlu>"
            val calIntent = Intent(Intent.ACTION_INSERT)
                .setData(CalendarContract.Events.CONTENT_URI)
                .putExtra(CalendarContract.Events.TITLE, title)
            return launchIntent(calIntent, "Calendar deschis pentru evenimentul: $title")
        }

        val intent = when (q) {
            "deschide setări", "deschide setari" -> Intent(Settings.ACTION_SETTINGS)
            "deschide wifi", "pornește wifi", "porneste wifi", "oprește wifi", "opreste wifi" -> Intent(Settings.ACTION_WIFI_SETTINGS)
            "deschide bluetooth", "pornește bluetooth", "porneste bluetooth", "oprește bluetooth", "opreste bluetooth" -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
            "deschide sunet", "setări sunet", "setari sunet" -> Intent(Settings.ACTION_SOUND_SETTINGS)
            "deschide mod avion", "mod avion" -> Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS)
            "deschide alarme" -> Intent(AlarmClock.ACTION_SHOW_ALARMS)
            "deschide afișaj", "deschide afisaj", "luminozitate" -> Intent(Settings.ACTION_DISPLAY_SETTINGS)
            "deschide baterie" -> Intent(Intent.ACTION_POWER_USAGE_SUMMARY)
            "deschide locație", "deschide locatie" -> Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
            "deschide aplicații", "deschide aplicatii" -> Intent(Settings.ACTION_APPLICATION_SETTINGS)
            else -> when {
                q.startsWith("alarmă ") || q.startsWith("alarma ") -> {
                    val m = Regex("alarm[ăa] (\\d{1,2}):(\\d{2})").matchEntire(q) ?: return "Format: alarmă HH:MM"
                    val h = m.groupValues[1].toInt()
                    val min = m.groupValues[2].toInt()
                    if (h !in 0..23 || min !in 0..59) return "Ora invalidă."
                    Intent(AlarmClock.ACTION_SET_ALARM)
                        .putExtra(AlarmClock.EXTRA_HOUR, h)
                        .putExtra(AlarmClock.EXTRA_MINUTES, min)
                        .putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                }
                q.startsWith("cronometru ") -> {
                    val seconds = q.substringAfter(" ").toIntOrNull() ?: return "Format: cronometru secunde"
                    if (seconds !in 1..86400) return "Durata trebuie să fie între 1 și 86400 secunde."
                    Intent(AlarmClock.ACTION_SET_TIMER)
                        .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                        .putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                }
                q.startsWith("formează ") || q.startsWith("formeaza ") -> {
                    val number = q.substringAfter(" ")
                    if (!Regex("[+]?[0-9]{3,15}").matches(number)) return "Număr invalid."
                    Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null))
                }
                else -> return null
            }
        }
        return launchIntent(intent, "Solicitare transmisă aplicației Android; verifică și confirmă acolo.")
    }

    private fun launchIntent(intent: Intent, successMessage: String): String =
        if (LocalScreen.startActivitySafe(context, intent)) {
            successMessage
        } else {
            "Acțiunea nu a putut fi deschisă din fundal."
        }
}
