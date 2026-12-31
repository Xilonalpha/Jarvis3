package com.xilon.jarvis

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

enum class NewsCategory(val labelRo: String, val googleTopic: String?) {
    TOP("România și principalele știri", null),
    WORLD("Știri din lume", "WORLD"),
    TECH("Tehnologie și AI", "TECHNOLOGY"),
    BUSINESS("Economie și afaceri", "BUSINESS"),
    SCIENCE("Știință", "SCIENCE"),
    SPORTS("Sport", "SPORTS"),
    HEALTH("Sănătate", "HEALTH"),
    ENTERTAINMENT("Cultură și divertisment", "ENTERTAINMENT"),
}

data class NewsHeadline(
    val title: String,
    val source: String,
    val pubDate: String = "",
)

data class WeatherReport(
    val location: String,
    val tempC: String,
    val feelsLikeC: String,
    val descRo: String,
    val humidity: String,
    val windKmph: String,
    val minC: String? = null,
    val maxC: String? = null,
)

data class LiveLookupResult(
    val kind: String,
    val title: String,
    val summaryText: String,
    val llmContextBlock: String,
    val sourceLabel: String,
)

/**
 * Zero-API-key, on-device HTTPS live news, weather & factual web lookup engine.
 *
 * Gives both the fixed Romanian intent layer and the local GGUF LLM instant access to:
 * - World & Romania breaking news (Google News RO RSS, Digi24 RSS, BBC World RSS)
 * - Topic news (Tech, Economy, Science, Sports, Health, Entertainment, custom search queries)
 * - Live weather (`wttr.in` JSON in Romanian)
 * - Quick factual summaries (Wikipedia RO / EN REST summary + search fallback)
 *
 * Includes a short TTL in-memory cache so repeated queries respond in <5ms and saves mobile data.
 */
object LiveWebAndNewsEngine {
    private const val USER_AGENT = "XilonJarvis/1.0 (+https://example.invalid)"
    private const val NEWS_TTL_MS = 5 * 60 * 1000L
    private const val WEATHER_TTL_MS = 10 * 60 * 1000L
    private const val WIKI_TTL_MS = 30 * 60 * 1000L
    private const val MAX_RSS_BYTES = 192 * 1024
    private const val MAX_JSON_BYTES = 64 * 1024

    private data class CacheEntry(val result: LiveLookupResult, val expiresAtMs: Long)

    private val cache = ConcurrentHashMap<String, CacheEntry>()

    private val ITEM_REGEX = Regex("<item\\b[^>]*>(.*?)</item>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val TITLE_REGEX = Regex("<title\\b[^>]*>(.*?)</title>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val SOURCE_REGEX = Regex("<source\\b[^>]*>(.*?)</source>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val PUBDATE_REGEX = Regex("<pubDate\\b[^>]*>(.*?)</pubDate>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val HTML_TAG_REGEX = Regex("<[^>]+>")
    private val MULTI_WS_REGEX = Regex("\\s+")
    private val NUMERIC_ENTITY_REGEX = Regex("&#(x?[0-9a-fA-F]+);")

    fun fetchNews(
        category: NewsCategory = NewsCategory.WORLD,
        query: String? = null,
        maxItems: Int = 5,
    ): LiveLookupResult? {
        val cleanQuery = query?.trim()?.takeIf { it.length >= 2 }
        val cacheKey = if (cleanQuery != null) {
            "news:q:${LocalSovereignBrain.normalizeDiacritics(cleanQuery.lowercase(Locale.ROOT))}"
        } else {
            "news:cat:${category.name}"
        }
        getCached(cacheKey)?.let { return it }

        val candidates: List<Pair<String, String>> = when {
            cleanQuery != null -> {
                val enc = encodeQuery(cleanQuery)
                listOf(
                    "https://news.google.com/rss/search?q=$enc&hl=ro&gl=RO&ceid=RO:ro" to "Google News RO",
                )
            }
            category == NewsCategory.WORLD -> listOf(
                "https://news.google.com/rss/headlines/section/topic/WORLD?hl=ro&gl=RO&ceid=RO:ro" to "Google News Lume",
                "https://www.digi24.ro/rss" to "Digi24",
                "https://feeds.bbci.co.uk/news/world/rss.xml" to "BBC World",
            )
            category == NewsCategory.TOP -> listOf(
                "https://news.google.com/rss?hl=ro&gl=RO&ceid=RO:ro" to "Google News RO",
                "https://www.digi24.ro/rss" to "Digi24",
            )
            else -> {
                val topic = category.googleTopic
                val enc = encodeQuery(category.labelRo)
                listOfNotNull(
                    topic?.let { "https://news.google.com/rss/headlines/section/topic/$it?hl=ro&gl=RO&ceid=RO:ro" to "Google News ${category.labelRo}" },
                    "https://news.google.com/rss/search?q=$enc&hl=ro&gl=RO&ceid=RO:ro" to "Google News RO",
                )
            }
        }

        val items = ArrayList<NewsHeadline>()
        var usedSource = ""
        for ((url, fallbackSource) in candidates) {
            val xml = httpGetText(url, MAX_RSS_BYTES) ?: continue
            val parsed = parseRssHeadlines(xml, defaultSource = fallbackSource, maxItems = maxItems)
            if (parsed.isNotEmpty()) {
                items.addAll(parsed)
                usedSource = fallbackSource
                break
            }
        }
        if (items.isEmpty()) return null

        val heading = if (cleanQuery != null) {
            "Ultimele știri despre „$cleanQuery”"
        } else {
            category.labelRo
        }
        val spokenLines = items.mapIndexed { idx, h ->
            val srcNote = if (h.source.isNotBlank() && !h.title.contains(h.source, ignoreCase = true)) " (${h.source})" else ""
            "${idx + 1}. ${h.title}$srcNote."
        }
        val summary = "$heading:\n" + spokenLines.joinToString("\n")
        val compactContext = items.take(5).mapIndexed { idx, h ->
            "${idx + 1}) ${h.title.take(140)}${if (h.source.isNotBlank()) " [${h.source}]" else ""}"
        }.joinToString(" | ")
        val result = LiveLookupResult(
            kind = "news",
            title = heading,
            summaryText = summary,
            llmContextBlock = "$heading ($usedSource): $compactContext",
            sourceLabel = usedSource,
        )
        putCached(cacheKey, result, NEWS_TTL_MS)
        return result
    }

    fun fetchWeather(cityRaw: String): LiveLookupResult? {
        val city = cityRaw.trim().ifBlank { "Bucuresti" }.take(48)
        val cacheKey = "weather:${LocalSovereignBrain.normalizeDiacritics(city.lowercase(Locale.ROOT))}"
        getCached(cacheKey)?.let { return it }

        val encCity = encodeQuery(city)
        val json = httpGetText("https://wttr.in/$encCity?format=j1&lang=ro", MAX_JSON_BYTES) ?: return null
        val report = parseWttrWeatherJson(json, requestedCity = city) ?: return null

        val rangeNote = if (report.minC != null && report.maxC != null) {
            " Minima ${report.minC}°C, maxima ${report.maxC}°C."
        } else {
            ""
        }
        val summary = "Vremea în ${report.location}: ${report.tempC}°C (${report.descRo}), " +
            "resimțită ${report.feelsLikeC}°C, umiditate ${report.humidity}%, vânt ${report.windKmph} km/h.$rangeNote"
        val result = LiveLookupResult(
            kind = "weather",
            title = "Vremea în ${report.location}",
            summaryText = summary,
            llmContextBlock = summary,
            sourceLabel = "wttr.in",
        )
        putCached(cacheKey, result, WEATHER_TTL_MS)
        return result
    }

    fun fetchWebSummary(queryRaw: String): LiveLookupResult? {
        val query = queryRaw.trim().trim('?', '.', '!', ',').take(100)
        if (query.length < 2) return null
        val cacheKey = "web:${LocalSovereignBrain.normalizeDiacritics(query.lowercase(Locale.ROOT))}"
        getCached(cacheKey)?.let { return it }

        // 1. Try Romanian Wikipedia exact / search summary
        fetchWikipediaSummary(query, lang = "ro")?.let { (title, extract) ->
            val shortExtract = trimSentences(extract, maxChars = 460)
            val result = LiveLookupResult(
                kind = "wiki",
                title = title,
                summaryText = "$title (Wikipedia RO): $shortExtract",
                llmContextBlock = "Wikipedia RO — $title: ${shortExtract.take(360)}",
                sourceLabel = "Wikipedia RO",
            )
            putCached(cacheKey, result, WIKI_TTL_MS)
            return result
        }

        // 2. Fallback to fresh Google News RO search (covers recent events, people, tech, matches)
        fetchNews(category = NewsCategory.TOP, query = query, maxItems = 4)?.let { newsRes ->
            putCached(cacheKey, newsRes, NEWS_TTL_MS)
            return newsRes
        }

        // 3. Final fallback: English Wikipedia summary
        fetchWikipediaSummary(query, lang = "en")?.let { (title, extract) ->
            val shortExtract = trimSentences(extract, maxChars = 420)
            val result = LiveLookupResult(
                kind = "wiki",
                title = title,
                summaryText = "$title (Wikipedia EN): $shortExtract",
                llmContextBlock = "Wikipedia EN — $title: ${shortExtract.take(340)}",
                sourceLabel = "Wikipedia EN",
            )
            putCached(cacheKey, result, WIKI_TTL_MS)
            return result
        }

        return null
    }

    /**
     * Fast heuristic for auto-grounding free-form LLM questions that ask about current events,
     * world news, weather, or recent updates without needing a dedicated command keyword.
     */
    fun looksLikeCurrentEventsQuestion(rawInput: String): Boolean {
        val norm = LocalSovereignBrain.normalizeDiacritics(rawInput.lowercase(Locale.ROOT))
            .replace('-', ' ')
            .replace(Regex("[?!.,;:]+"), " ")
            .replace(MULTI_WS_REGEX, " ")
            .trim()
        val keywords = listOf(
            "ce s a intamplat", "ce sa intamplat", "in lume", "stiri", "noutat", "actualitat",
            "ultima ora", "ultimele evenimente", "breaking news", "ce e nou", "ce mai e nou",
            "ce mai nou", "ce se mai intampla", "azi in lume", "azi in romania", "prognoz",
            "vremea", "cum e afara", "ploua azi", "temperatur", "scorul", "cine a castigat",
        )
        return keywords.any { norm.contains(it) }
    }

    /**
     * Resolves best live context block to ground the local GGUF LLM for a free-form query.
     * Returns `null` for ordinary timeless/creative questions so chat stays 100% instant & offline.
     */
    fun resolveAutoContextForLlm(rawInput: String, savedCity: String? = null): LiveLookupResult? {
        val norm = LocalSovereignBrain.normalizeDiacritics(rawInput.lowercase(Locale.ROOT))
        if (!looksLikeCurrentEventsQuestion(rawInput)) return null
        return when {
            norm.contains("vreme") || norm.contains("prognoz") || norm.contains("ploua") || norm.contains("cum e afara") ->
                fetchWeather(savedCity ?: "Bucuresti")
            norm.contains("sport") || norm.contains("meci") || norm.contains("fotbal") || norm.contains("scor") ->
                fetchNews(NewsCategory.SPORTS, maxItems = 4)
            norm.contains("tehnolog") || norm.contains("tech") || norm.contains("inteligenta artificiala") || Regex("\\bai\\b").containsMatchIn(norm) ->
                fetchNews(NewsCategory.TECH, maxItems = 4)
            norm.contains("econom") || norm.contains("burs") || norm.contains("financ") || norm.contains("inflati") ->
                fetchNews(NewsCategory.BUSINESS, maxItems = 4)
            norm.contains("romania") || norm.contains("bucuresti") ->
                fetchNews(NewsCategory.TOP, maxItems = 4)
            else ->
                fetchNews(NewsCategory.WORLD, maxItems = 4)
        }
    }

    fun parseRssHeadlines(xml: String, defaultSource: String, maxItems: Int = 6): List<NewsHeadline> {
        val results = ArrayList<NewsHeadline>(maxItems)
        val seenTitles = HashSet<String>()
        for (match in ITEM_REGEX.findAll(xml)) {
            if (results.size >= maxItems) break
            val block = match.groupValues[1]
            val rawTitle = TITLE_REGEX.find(block)?.groupValues?.getOrNull(1)?.let(::stripCdataAndTags).orEmpty()
            if (rawTitle.length < 8) continue

            val explicitSource = SOURCE_REGEX.find(block)?.groupValues?.getOrNull(1)?.let(::stripCdataAndTags).orEmpty()
            var cleanTitle = decodeXmlEntities(rawTitle).replace(MULTI_WS_REGEX, " ").trim()
            var source = decodeXmlEntities(explicitSource).replace(MULTI_WS_REGEX, " ").trim().ifBlank { defaultSource }

            // Google News appends " - Publisher" to titles; strip duplicate suffix cleanly
            val dashIdx = cleanTitle.lastIndexOf(" - ")
            if (dashIdx in 16 until cleanTitle.length - 2) {
                val tail = cleanTitle.substring(dashIdx + 3).trim()
                if (tail.length in 2..40 && (explicitSource.isBlank() || tail.equals(explicitSource, ignoreCase = true))) {
                    source = tail
                    cleanTitle = cleanTitle.substring(0, dashIdx).trim()
                }
            }

            val dedupeKey = LocalSovereignBrain.normalizeDiacritics(cleanTitle.lowercase(Locale.ROOT)).take(60)
            if (!seenTitles.add(dedupeKey)) continue
            val pubDate = PUBDATE_REGEX.find(block)?.groupValues?.getOrNull(1)?.let(::stripCdataAndTags).orEmpty()
            results.add(NewsHeadline(title = cleanTitle, source = source, pubDate = pubDate))
        }
        return results
    }

    fun parseWttrWeatherJson(json: String, requestedCity: String): WeatherReport? {
        val cur = extractFirstObjectInArray(json, "current_condition") ?: return null
        val tempC = extractJsonString(cur, "temp_C")?.takeIf { it.isNotBlank() } ?: return null
        val feelsC = extractJsonString(cur, "FeelsLikeC")?.takeIf { it.isNotBlank() } ?: tempC
        val humidity = extractJsonString(cur, "humidity")?.takeIf { it.isNotBlank() } ?: "?"
        val wind = extractJsonString(cur, "windspeedKmph")?.takeIf { it.isNotBlank() } ?: "?"
        val langRoObj = extractFirstObjectInArray(cur, "lang_ro")
        val descFallbackObj = extractFirstObjectInArray(cur, "weatherDesc")
        val descRo = langRoObj?.let { extractJsonString(it, "value") }?.takeIf { it.isNotBlank() }
            ?: descFallbackObj?.let { extractJsonString(it, "value") }?.takeIf { it.isNotBlank() }
            ?: "condiții variabile"
        val areaObj = extractFirstObjectInArray(json, "nearest_area")
            ?.let { extractFirstObjectInArray(it, "areaName") }
        val areaName = areaObj?.let { extractJsonString(it, "value") }?.takeIf { it.isNotBlank() }
            ?: requestedCity
        val today = extractFirstObjectInArray(json, "weather")
        val minC = today?.let { extractJsonString(it, "mintempC") }?.takeIf { it.isNotBlank() }
        val maxC = today?.let { extractJsonString(it, "maxtempC") }?.takeIf { it.isNotBlank() }
        return WeatherReport(
            location = areaName,
            tempC = tempC,
            feelsLikeC = feelsC,
            descRo = descRo,
            humidity = humidity,
            windKmph = wind,
            minC = minC,
            maxC = maxC,
        )
    }

    fun parseWikipediaSummaryJson(json: String): Pair<String, String>? {
        val type = extractJsonString(json, "type").orEmpty()
        if (type.equals("disambiguation", ignoreCase = true)) return null
        val title = extractJsonString(json, "title")?.trim().orEmpty()
        val extract = extractJsonString(json, "extract")?.replace(MULTI_WS_REGEX, " ")?.trim().orEmpty()
        if (title.isBlank() || extract.length < 30) return null
        return title to extract
    }

    private fun extractFirstObjectInArray(json: String, arrayKey: String): String? {
        val needle = "\"$arrayKey\""
        val keyIdx = json.indexOf(needle)
        if (keyIdx < 0) return null
        val bracketIdx = json.indexOf('[', keyIdx + needle.length)
        if (bracketIdx < 0) return null
        var i = bracketIdx + 1
        while (i < json.length && json[i].isWhitespace()) i++
        if (i >= json.length || json[i] != '{') return null
        val start = i
        var depth = 0
        var inString = false
        var escaped = false
        while (i < json.length) {
            val c = json[i]
            if (inString) {
                if (escaped) escaped = false
                else if (c == '\\') escaped = true
                else if (c == '"') inString = false
            } else {
                when (c) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) return json.substring(start, i + 1)
                    }
                }
            }
            i++
        }
        return null
    }

    private fun extractJsonString(json: String, key: String): String? {
        val needle = "\"$key\""
        var from = 0
        while (from < json.length) {
            val keyIdx = json.indexOf(needle, from)
            if (keyIdx < 0) return null
            var i = keyIdx + needle.length
            while (i < json.length && json[i].isWhitespace()) i++
            if (i >= json.length || json[i] != ':') {
                from = keyIdx + needle.length
                continue
            }
            i++
            while (i < json.length && json[i].isWhitespace()) i++
            if (i >= json.length || json[i] != '"') {
                from = keyIdx + needle.length
                continue
            }
            i++
            val sb = StringBuilder()
            while (i < json.length) {
                val c = json[i]
                if (c == '\\' && i + 1 < json.length) {
                    val esc = json[i + 1]
                    when (esc) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'n' -> sb.append(' ')
                        'r' -> sb.append(' ')
                        't' -> sb.append(' ')
                        'u' -> if (i + 5 < json.length) {
                            val code = json.substring(i + 2, i + 6).toIntOrNull(16)
                            if (code != null) {
                                sb.append(code.toChar())
                                i += 4
                            }
                        }
                        else -> sb.append(esc)
                    }
                    i += 2
                } else if (c == '"') {
                    return sb.toString()
                } else {
                    sb.append(c)
                    i++
                }
            }
            return null
        }
        return null
    }

    fun decodeXmlEntities(raw: String): String {
        if (!raw.contains('&')) return raw
        var s = raw
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&#39;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
        s = NUMERIC_ENTITY_REGEX.replace(s) { m ->
            val token = m.groupValues[1]
            val code = if (token.startsWith("x", ignoreCase = true)) {
                token.substring(1).toIntOrNull(16)
            } else {
                token.toIntOrNull(10)
            }
            if (code != null && code in 1..0x10FFFF) {
                String(Character.toChars(code))
            } else {
                m.value
            }
        }
        return s
    }

    private fun fetchWikipediaSummary(query: String, lang: String): Pair<String, String>? {
        val directSlug = encodeQuery(query.replace(' ', '_'))
        httpGetText("https://$lang.wikipedia.org/api/rest_v1/page/summary/$directSlug", MAX_JSON_BYTES)
            ?.let { parseWikipediaSummaryJson(it) }
            ?.let { return it }

        val searchEnc = encodeQuery(query)
        val searchJson = httpGetText(
            "https://$lang.wikipedia.org/w/api.php?action=query&list=search&srsearch=$searchEnc&srlimit=1&utf8=1&format=json",
            MAX_JSON_BYTES,
        ) ?: return null
        val bestTitle = extractFirstObjectInArray(searchJson, "search")
            ?.let { extractJsonString(it, "title") }
            ?.takeIf { it.isNotBlank() } ?: return null
        val slug = encodeQuery(bestTitle.replace(' ', '_'))
        return httpGetText("https://$lang.wikipedia.org/api/rest_v1/page/summary/$slug", MAX_JSON_BYTES)
            ?.let { parseWikipediaSummaryJson(it) }
    }

    private fun stripCdataAndTags(raw: String): String = raw
        .replace("<![CDATA[", "")
        .replace("]]>", "")
        .replace(HTML_TAG_REGEX, " ")
        .trim()

    private fun trimSentences(text: String, maxChars: Int): String {
        if (text.length <= maxChars) return text
        val sliced = text.substring(0, maxChars)
        val lastEnd = maxOf(sliced.lastIndexOf(". "), sliced.lastIndexOf("! "), sliced.lastIndexOf("? "))
        return if (lastEnd > maxChars / 2) sliced.substring(0, lastEnd + 1) else "$sliced..."
    }

    private fun encodeQuery(q: String): String =
        URLEncoder.encode(q, "UTF-8").replace("+", "%20")

    private fun getCached(key: String): LiveLookupResult? {
        val entry = cache[key] ?: return null
        return if (System.currentTimeMillis() < entry.expiresAtMs) entry.result else {
            cache.remove(key)
            null
        }
    }

    private fun putCached(key: String, result: LiveLookupResult, ttlMs: Long) {
        if (cache.size > 48) {
            val now = System.currentTimeMillis()
            cache.entries.removeIf { it.value.expiresAtMs <= now }
        }
        cache[key] = CacheEntry(result, System.currentTimeMillis() + ttlMs)
    }

    private fun httpGetText(urlStr: String, maxBytes: Int): String? = runCatching {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 5_000
            readTimeout = 5_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept-Language", "ro-RO,ro;q=0.9,en;q=0.7")
        }
        try {
            if (conn.responseCode !in 200..299) return@runCatching null
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8 * 1024)
            BufferedInputStream(conn.inputStream).use { input ->
                var total = 0
                while (total < maxBytes) {
                    val read = input.read(buf, 0, minOf(buf.size, maxBytes - total))
                    if (read <= 0) break
                    out.write(buf, 0, read)
                    total += read
                }
            }
            out.toString("UTF-8")
        } finally {
            conn.disconnect()
        }
    }.getOrNull()
}
