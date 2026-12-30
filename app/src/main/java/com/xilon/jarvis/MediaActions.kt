package com.xilon.jarvis

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.KeyEvent
import java.io.BufferedInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors

enum class MusicSource {
    AUTO,
    PHONE,
    YOUTUBE,
    YOUTUBE_MUSIC,
    SPOTIFY,
}

class MediaActions(private val context: Context) {

    fun execute(command: String): String? {
        val raw = command.trim()
        val q = raw.lowercase(Locale.ROOT)
        val audio = context.getSystemService(AudioManager::class.java)

        val key = when (q) {
            "play", "redă", "reda" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause", "pauză", "pauza" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "următoarea melodie", "urmatoarea melodie" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "melodia anterioară", "melodia anterioara" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            else -> null
        }
        if (key != null) {
            if (audio == null) return "Controlul multimedia nu este disponibil pe acest dispozitiv."
            runCatching {
                audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
                audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
            }
            return "Comandă multimedia executată."
        }

        val stream = AudioManager.STREAM_MUSIC
        if (q == "volum mai tare" || q == "mai tare") {
            if (audio == null) return "Controlul volumului nu este disponibil."
            if (audio.isVolumeFixed) return "Volumul este fix pe acest dispozitiv."
            return runCatching {
                audio.adjustStreamVolume(stream, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                audio.adjustStreamVolume(stream, AudioManager.ADJUST_RAISE, 0)
                "Am dat volumul mai tare (${audio.getStreamVolume(stream)}/${audio.getStreamMaxVolume(stream)})."
            }.getOrElse { "Nu am putut modifica volumul (verifică modul Nu deranjați)." }
        }
        if (q == "volum mai încet" || q == "volum mai incet" || q == "mai încet" || q == "mai incet") {
            if (audio == null) return "Controlul volumului nu este disponibil."
            if (audio.isVolumeFixed) return "Volumul este fix pe acest dispozitiv."
            return runCatching {
                audio.adjustStreamVolume(stream, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                audio.adjustStreamVolume(stream, AudioManager.ADJUST_LOWER, 0)
                "Am dat volumul mai încet (${audio.getStreamVolume(stream)}/${audio.getStreamMaxVolume(stream)})."
            }.getOrElse { "Nu am putut modifica volumul (verifică modul Nu deranjați)." }
        }
        if (q == "volum" || q.startsWith("volum ")) {
            if (audio == null) return "Controlul volumului nu este disponibil."
            val max = audio.getStreamMaxVolume(stream)
            if (q != "volum") {
                val percent = q.substringAfter(" ").removeSuffix("%").toIntOrNull()
                    ?: return "Format: volum 0–100"
                if (percent !in 0..100) return "Volum invalid."
                if (audio.isVolumeFixed) return "Volumul este fix pe acest dispozitiv."
                val ok = runCatching {
                    audio.setStreamVolume(stream, ((max * percent + 50) / 100).coerceIn(0, max), AudioManager.FLAG_SHOW_UI)
                    true
                }.getOrDefault(false)
                if (!ok) return "Nu am putut seta volumul (verifică modul Nu deranjați)."
            }
            return "Volum multimedia: ${audio.getStreamVolume(stream)}/$max"
        }

        if (q.startsWith("caută youtube ") || q.startsWith("cauta youtube ")) {
            val query = raw.substringAfter(" ").substringAfter(" ").trim()
            return playMusic(query, MusicSource.YOUTUBE)
        }
        if (q.startsWith("spotify ")) {
            return playMusic(raw.substringAfter(" ").trim(), MusicSource.SPOTIFY)
        }
        if (q.startsWith("muzică telefon") || q.startsWith("muzica telefon")) {
            val query = raw.substringAfter("telefon", "").trim()
            return playMusic(query, MusicSource.PHONE)
        }

        return null
    }

    fun playMusic(rawQuery: String, source: MusicSource): String {
        val query = rawQuery.trim()
        return when (source) {
            MusicSource.SPOTIFY -> playOnSpotify(query)
            MusicSource.YOUTUBE -> playOnYouTube(query, youtubeMusic = false)
            MusicSource.YOUTUBE_MUSIC -> playOnYouTube(query, youtubeMusic = true)
            MusicSource.PHONE -> playLocalPhoneMusic(query)
            MusicSource.AUTO -> playAutoMusic(query)
        }
    }

    private fun isPackageInstalled(pkg: String): Boolean =
        runCatching { context.packageManager.getPackageInfo(pkg, 0) }.isSuccess

    private fun playOnSpotify(query: String): String {
        val spotifyPkg = "com.spotify.music"
        if (query.isBlank()) {
            if (isPackageInstalled(spotifyPkg)) {
                val launch = context.packageManager.getLaunchIntentForPackage(spotifyPkg)
                if (launch != null && tryStart(launch)) {
                    dispatchMediaPlayDelayed()
                    return "Am deschis Spotify și am pornit redarea."
                }
            }
            return openWeb("https://open.spotify.com", "Am deschis Spotify în browser.")
        }

        if (isPackageInstalled(spotifyPkg)) {
            val playSearch = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
                setPackage(spotifyPkg)
                putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
                putExtra(SearchManager.QUERY, query)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (tryStart(playSearch)) {
                return "Redau „$query” pe Spotify."
            }
            val deepLink = Intent(Intent.ACTION_VIEW, Uri.parse("spotify:search:${Uri.encode(query)}")).apply {
                setPackage(spotifyPkg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (tryStart(deepLink)) {
                return "Am deschis căutarea „$query” în Spotify."
            }
        }
        return openWeb(
            "https://open.spotify.com/search/${Uri.encode(query)}",
            "Am deschis „$query” pe Spotify Web.",
        )
    }

    /**
     * Bulletproof 3-layer YouTube / YouTube Music instant auto-play (EU/Romania GDPR-safe):
     * 1. Resolves the top real YouTube video ID via InnerTube/web search (never blocked by
     *    `consent.youtube.com`!) and launches the official HTTPS App Link (`watch?v=<videoId>`)
     *    directly into YouTube (falling back to `vnd.youtube:`).
     * 2. If offline or lookup fails, tries Android's native `INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH`.
     * 3. Final fallback opens YouTube search inside the app and triggers `LocalScreen.scheduleAutoPlayYouTube()`
     *    to tap the first non-ad video card automatically.
     */
    private fun playOnYouTube(query: String, youtubeMusic: Boolean): String {
        val targetPkg = if (youtubeMusic) "com.google.android.apps.youtube.music" else "com.google.android.youtube"
        val label = if (youtubeMusic) "YouTube Music" else "YouTube"
        val appInstalled = isPackageInstalled(targetPkg)
        val effectiveQuery = query.ifBlank { "muzica" }
        val spokenTarget = if (query.isBlank()) "muzică" else "„$query”"

        youtubeResolverExecutor.execute {
            val videoId = resolveTopYouTubeVideoId(effectiveQuery)
            if (videoId != null) {
                val watchUrl = if (youtubeMusic) {
                    "https://music.youtube.com/watch?v=$videoId"
                } else {
                    "https://www.youtube.com/watch?v=$videoId"
                }
                val launchedDirect = if (!youtubeMusic && appInstalled) {
                    val watchIntent = Intent(Intent.ACTION_VIEW, Uri.parse(watchUrl)).apply {
                        setPackage(targetPkg)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    val vndIntent = Intent(Intent.ACTION_VIEW, Uri.parse("vnd.youtube:$videoId")).apply {
                        setPackage(targetPkg)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    tryStart(watchIntent) || tryStart(vndIntent) ||
                        tryStart(Intent(Intent.ACTION_VIEW, Uri.parse(watchUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } else {
                    val directAppIntent = Intent(Intent.ACTION_VIEW, Uri.parse(watchUrl)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        if (appInstalled) setPackage(targetPkg)
                    }
                    tryStart(directAppIntent) ||
                        tryStart(Intent(Intent.ACTION_VIEW, Uri.parse(watchUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                if (launchedDirect) {
                    if (LocalScreen.isConnected()) {
                        LocalScreen.scheduleAutoPlayYouTube(delayMs = 2_000L, directVideoLaunch = true)
                    } else {
                        dispatchMediaPlayDelayed(2_200L)
                    }
                    return@execute
                }
            }

            // Layer 2: Native Android MEDIA_PLAY_FROM_SEARCH (auto-plays top match inside YouTube / YT Music)
            if (appInstalled) {
                val playFromSearch = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
                    setPackage(targetPkg)
                    putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
                    putExtra(SearchManager.QUERY, effectiveQuery)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (tryStart(playFromSearch)) {
                    if (LocalScreen.isConnected()) {
                        LocalScreen.scheduleAutoPlayYouTube(delayMs = 1_800L, directVideoLaunch = false)
                    } else {
                        dispatchMediaPlayDelayed(1_800L)
                    }
                    return@execute
                }
            }

            // Layer 3: Fallback search page + Accessibility auto-click on first real video result
            val searchUrl = if (youtubeMusic) {
                "https://music.youtube.com/search?q=${Uri.encode(effectiveQuery)}"
            } else {
                "https://www.youtube.com/results?search_query=${Uri.encode(effectiveQuery)}"
            }
            val launchedFallback = if (appInstalled) {
                val appSearchView = Intent(Intent.ACTION_VIEW, Uri.parse(searchUrl)).apply {
                    setPackage(targetPkg)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                val appSearchAction = Intent(Intent.ACTION_SEARCH).apply {
                    setPackage(targetPkg)
                    putExtra("query", effectiveQuery)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                tryStart(appSearchView) || tryStart(appSearchAction) ||
                    tryStart(Intent(Intent.ACTION_VIEW, Uri.parse(searchUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } else {
                tryStart(Intent(Intent.ACTION_VIEW, Uri.parse(searchUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            if (launchedFallback && LocalScreen.isConnected()) {
                LocalScreen.scheduleAutoPlayYouTube(delayMs = 1_300L, directVideoLaunch = false)
            }
        }

        return "Pornesc $spokenTarget pe $label."
    }

    private fun playLocalPhoneMusic(query: String): String {
        val localPlayerPackages = listOf(
            "com.sec.android.app.music",
            "com.miui.player",
            "com.inshot.musicplayer",
            "in.krosbits.musicolet",
            "com.maxmpz.audioplayer",
            "org.videolan.vlc",
            "com.android.music",
            "com.google.android.apps.youtube.music",
        )
        val installedLocal = localPlayerPackages.firstOrNull { isPackageInstalled(it) }

        if (query.isNotBlank()) {
            val intent = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
                if (installedLocal != null) setPackage(installedLocal)
                putExtra(MediaStore.EXTRA_MEDIA_FOCUS, MediaStore.Audio.Media.ENTRY_CONTENT_TYPE)
                putExtra(SearchManager.QUERY, query)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (tryStart(intent)) {
                return "Pornesc „$query” din playerul de muzică al telefonului."
            }
        }

        if (installedLocal != null) {
            val launch = context.packageManager.getLaunchIntentForPackage(installedLocal)
            if (launch != null && tryStart(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))) {
                dispatchMediaPlayDelayed()
                return "Am deschis muzica din telefon și am pornit redarea."
            }
        }

        val musicSelector = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (tryStart(musicSelector)) {
            dispatchMediaPlayDelayed()
            return "Am deschis aplicația de muzică a telefonului și am pornit redarea."
        }

        runCatching {
            val audio = context.getSystemService(AudioManager::class.java) ?: return@runCatching
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY))
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY))
        }
        return "Am transmis comanda de redare pentru muzica din telefon."
    }

    private fun playAutoMusic(query: String): String {
        if (query.isBlank()) {
            return playLocalPhoneMusic("")
        }
        // Prefer Spotify (supports native autoplay) -> YouTube (direct watch?v= autoplay) -> YouTube Music -> Local
        return when {
            isPackageInstalled("com.spotify.music") -> playOnSpotify(query)
            isPackageInstalled("com.google.android.youtube") -> playOnYouTube(query, youtubeMusic = false)
            isPackageInstalled("com.google.android.apps.youtube.music") -> playOnYouTube(query, youtubeMusic = true)
            else -> playLocalPhoneMusic(query)
        }
    }

    private fun dispatchMediaPlayDelayed(delayMs: Long = 750L) {
        Handler(Looper.getMainLooper()).postDelayed({
            runCatching {
                val audio = context.getSystemService(AudioManager::class.java) ?: return@runCatching
                audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY))
                audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY))
            }
        }, delayMs)
    }

    private fun tryStart(intent: Intent): Boolean = LocalScreen.startActivitySafe(context, intent)

    private fun openWeb(url: String, okMessage: String): String =
        if (LocalScreen.startActivitySafe(context, Intent(Intent.ACTION_VIEW, Uri.parse(url)))) {
            okMessage
        } else {
            "Nu am putut deschide redarea din fundal."
        }

    companion object {
        private val youtubeResolverExecutor = Executors.newCachedThreadPool()
        private val VIDEO_RENDERER_REGEX = Regex(""""videoRenderer"\s*:\s*\{\s*"videoId"\s*:\s*"([A-Za-z0-9_-]{11})"""")
        private val MOBILE_VIDEO_REGEX = Regex(""""videoWithContextRenderer"\s*:\s*\{.{0,300}?"videoId"\s*:\s*"([A-Za-z0-9_-]{11})"""")
        private val GENERIC_VIDEO_ID_REGEX = Regex(""""videoId"\s*:\s*"([A-Za-z0-9_-]{11})"""")

        internal fun extractVideoIdFromHtml(html: String): String? {
            if (html.isBlank()) return null
            VIDEO_RENDERER_REGEX.find(html)?.groupValues?.getOrNull(1)?.let { return it }
            MOBILE_VIDEO_REGEX.find(html)?.groupValues?.getOrNull(1)?.let { return it }
            return GENERIC_VIDEO_ID_REGEX.find(html)?.groupValues?.getOrNull(1)
        }

        private fun resolveTopYouTubeVideoId(query: String): String? {
            resolveViaInnerTubeApi(query)?.let { return it }
            return resolveViaWebSearchWithConsentCookie(query)
        }

        /**
         * Queries YouTube's public InnerTube search endpoint (JSON) — completely immune to
         * the EU `consent.youtube.com` HTML wall that blocks plain GET requests in Romania/Europe!
         */
        private fun resolveViaInnerTubeApi(query: String): String? = runCatching {
            val url = URL("https://www.youtube.com/youtubei/v1/search?prettyPrint=false")
            val escapedQuery = query
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", " ")
                .replace("\r", " ")
            val payload = """{"context":{"client":{"clientName":"WEB","clientVersion":"2.20261105.00.00","hl":"ro","gl":"RO"}},"query":"$escapedQuery"}"""
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 5_000
                readTimeout = 5_000
                instanceFollowRedirects = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("Origin", "https://www.youtube.com")
                setRequestProperty("Referer", "https://www.youtube.com/")
                setRequestProperty(
                    "User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
                )
            }
            try {
                conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                if (conn.responseCode !in 200..299) return@runCatching null
                val maxBytes = 384 * 1024
                val buf = ByteArray(16 * 1024)
                val out = java.io.ByteArrayOutputStream()
                BufferedInputStream(conn.inputStream).use { input ->
                    var total = 0
                    while (total < maxBytes) {
                        val read = input.read(buf, 0, minOf(buf.size, maxBytes - total))
                        if (read <= 0) break
                        out.write(buf, 0, read)
                        total += read
                        if (total >= 4 * 1024) {
                            VIDEO_RENDERER_REGEX.find(out.toString("UTF-8"))?.groupValues?.getOrNull(1)?.let {
                                return@runCatching it
                            }
                        }
                    }
                }
                extractVideoIdFromHtml(out.toString("UTF-8"))
            } finally {
                conn.disconnect()
            }
        }.getOrNull()

        private fun resolveViaWebSearchWithConsentCookie(query: String): String? = runCatching {
            val encoded = Uri.encode(query)
            val url = URL("https://www.youtube.com/results?search_query=$encoded&hl=ro&gl=RO")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 3_500
                readTimeout = 3_500
                instanceFollowRedirects = true
                setRequestProperty(
                    "User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
                )
                setRequestProperty("Accept-Language", "ro-RO,ro;q=0.9,en;q=0.8")
                setRequestProperty("Cookie", "SOCS=CAISHAgCEhJnd3NfMjAyNDAxMDEtMF9SQzIaAnJvIAEaBgiA_LyaBg; CONSENT=YES+cb")
            }
            try {
                if (conn.responseCode !in 200..299) return@runCatching null
                val maxBytes = 480 * 1024
                val buf = ByteArray(16 * 1024)
                val out = java.io.ByteArrayOutputStream()
                BufferedInputStream(conn.inputStream).use { input ->
                    var total = 0
                    while (total < maxBytes) {
                        val read = input.read(buf, 0, minOf(buf.size, maxBytes - total))
                        if (read <= 0) break
                        out.write(buf, 0, read)
                        total += read
                        if (total >= 32 * 1024) {
                            val partial = out.toString("UTF-8")
                            VIDEO_RENDERER_REGEX.find(partial)?.groupValues?.getOrNull(1)?.let {
                                return@runCatching it
                            }
                        }
                    }
                }
                extractVideoIdFromHtml(out.toString("UTF-8"))
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }
}
