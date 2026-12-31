package com.xilon.jarvis

import android.content.Context
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.Locale

data class BridgeConfig(
    val homeAssistantUrl: String = "",
    val homeAssistantToken: String = "",
    val pcAgentUrl: String = "",
    val pcAgentToken: String = "",
) {
    val hasHomeAssistant: Boolean get() = homeAssistantUrl.isNotBlank()
    val hasPcAgent: Boolean get() = pcAgentUrl.isNotBlank()
}

/** Real local-network / HTTPS bridge for Home Assistant (IoT) and PC Jarvis agent endpoints. */
class LocalBridge(context: Context) {

    private val prefs = context.getSharedPreferences("xilon_bridge", Context.MODE_PRIVATE)

    fun loadConfig(): BridgeConfig = BridgeConfig(
        homeAssistantUrl = prefs.getString("ha_url", "")?.trim().orEmpty(),
        homeAssistantToken = prefs.getString("ha_token", "")?.trim().orEmpty(),
        pcAgentUrl = prefs.getString("pc_url", "")?.trim().orEmpty(),
        pcAgentToken = prefs.getString("pc_token", "")?.trim().orEmpty(),
    )

    fun saveConfig(config: BridgeConfig) {
        if (config.homeAssistantUrl.isNotBlank()) validateEndpointUrl(config.homeAssistantUrl)
        if (config.pcAgentUrl.isNotBlank()) validateEndpointUrl(config.pcAgentUrl)
        prefs.edit()
            .putString("ha_url", config.homeAssistantUrl.trim().trimEnd('/'))
            .putString("ha_token", config.homeAssistantToken.trim())
            .putString("pc_url", config.pcAgentUrl.trim().trimEnd('/'))
            .putString("pc_token", config.pcAgentToken.trim())
            .apply()
    }

    fun isBridgeCommand(command: String): Boolean {
        val q = command.trim().lowercase(Locale.ROOT)
        return q == "ha stare" ||
            q == "iot stare" ||
            q.startsWith("ha pornește ") ||
            q.startsWith("ha porneste ") ||
            q.startsWith("ha oprește ") ||
            q.startsWith("ha opreste ") ||
            q.startsWith("ha comută ") ||
            q.startsWith("ha comuta ") ||
            q.startsWith("ha stare ") ||
            q == "pc stare" ||
            q.startsWith("pc ")
    }

    fun execute(command: String, pcCommandConfirmed: Boolean = false): String {
        val raw = command.trim()
        val q = raw.lowercase(Locale.ROOT)
        return when {
            q == "ha stare" || q == "iot stare" -> checkHomeAssistant()
            q.startsWith("ha stare ") -> readHomeAssistantEntity(raw.substring("ha stare ".length).trim())
            q.startsWith("ha pornește ") -> callHomeAssistantService("turn_on", raw.substring("ha pornește ".length).trim())
            q.startsWith("ha porneste ") -> callHomeAssistantService("turn_on", raw.substring("ha porneste ".length).trim())
            q.startsWith("ha oprește ") -> callHomeAssistantService("turn_off", raw.substring("ha oprește ".length).trim())
            q.startsWith("ha opreste ") -> callHomeAssistantService("turn_off", raw.substring("ha opreste ".length).trim())
            q.startsWith("ha comută ") -> callHomeAssistantService("toggle", raw.substring("ha comută ".length).trim())
            q.startsWith("ha comuta ") -> callHomeAssistantService("toggle", raw.substring("ha comuta ".length).trim())
            q == "pc stare" -> checkPcAgent()
            q.startsWith("pc ") -> if (pcCommandConfirmed) sendPcCommand(raw.substring(3).trim())
                else "Comanda PC necesită confirmare explicită în aplicație."
            else -> "Comandă bridge necunoscută."
        }
    }

    private fun checkHomeAssistant(): String {
        val cfg = loadConfig()
        if (!cfg.hasHomeAssistant) return "Home Assistant neconfigurat. Adaugă URL-ul și tokenul în Senzori & Flux → Poduri LAN."
        validateEndpointUrl(cfg.homeAssistantUrl)
        val (code, body) = httpRequest("${cfg.homeAssistantUrl}/api/", "GET", cfg.homeAssistantToken, null)
        return if (code in 200..299) {
            val msg = runCatching { JSONObject(body).optString("message") }.getOrDefault("").ifBlank { "API activ" }
            "Home Assistant conectat ($code): $msg"
        } else {
            "Home Assistant a răspuns cu HTTP $code: ${body.take(180)}"
        }
    }

    private fun readHomeAssistantEntity(entityId: String): String {
        val cfg = loadConfig()
        if (!cfg.hasHomeAssistant) return "Home Assistant neconfigurat."
        require(ENTITY_REGEX.matches(entityId)) { "Entity ID invalid (exemplu: light.living)." }
        validateEndpointUrl(cfg.homeAssistantUrl)
        val (code, body) = httpRequest("${cfg.homeAssistantUrl}/api/states/$entityId", "GET", cfg.homeAssistantToken, null)
        return if (code in 200..299) {
            val obj = JSONObject(body)
            val state = obj.optString("state", "necunoscut")
            val name = obj.optJSONObject("attributes")?.optString("friendly_name").orEmpty().ifBlank { entityId }
            "$name ($entityId): $state"
        } else {
            "Eroare citire $entityId (HTTP $code)."
        }
    }

    private fun callHomeAssistantService(service: String, entityId: String): String {
        val cfg = loadConfig()
        if (!cfg.hasHomeAssistant) return "Home Assistant neconfigurat."
        require(ENTITY_REGEX.matches(entityId)) { "Entity ID invalid (exemplu: light.living)." }
        validateEndpointUrl(cfg.homeAssistantUrl)
        val payload = JSONObject().put("entity_id", entityId).toString()
        val (code, body) = httpRequest(
            "${cfg.homeAssistantUrl}/api/services/homeassistant/$service",
            "POST",
            cfg.homeAssistantToken,
            payload,
        )
        return if (code in 200..299) {
            "Home Assistant: $service executat pentru $entityId."
        } else {
            "Home Assistant eroare HTTP $code: ${body.take(180)}"
        }
    }

    private fun checkPcAgent(): String {
        val cfg = loadConfig()
        if (!cfg.hasPcAgent) return "Agentul PC nu este configurat. Adaugă URL-ul local în Senzori & Flux → Poduri LAN."
        validateEndpointUrl(cfg.pcAgentUrl)
        val (code, body) = httpRequest(cfg.pcAgentUrl, "GET", cfg.pcAgentToken, null)
        return if (code in 200..299) {
            "Agent PC disponibil ($code): ${body.take(180).ifBlank { "OK" }}"
        } else {
            "Agent PC a răspuns cu HTTP $code."
        }
    }

    private fun sendPcCommand(command: String): String {
        val cfg = loadConfig()
        if (!cfg.hasPcAgent) return "Agentul PC nu este configurat. Adaugă URL-ul în Senzori & Flux → Poduri LAN."
        if (command.isBlank()) return "Specifică o comandă pentru PC."
        validateEndpointUrl(cfg.pcAgentUrl)
        val payload = JSONObject().put("command", command.take(500)).toString()
        val (code, body) = httpRequest(cfg.pcAgentUrl, "POST", cfg.pcAgentToken, payload)
        return if (code in 200..299) {
            body.take(800).ifBlank { "Comandă trimisă la PC (HTTP $code)." }
        } else {
            "Agent PC eroare HTTP $code: ${body.take(180)}"
        }
    }

    private fun httpRequest(url: String, method: String, token: String, jsonBody: String?): Pair<Int, String> {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            instanceFollowRedirects = false
            connectTimeout = 5000
            readTimeout = 8000
            setRequestProperty("Accept", "application/json")
            if (token.isNotBlank()) {
                setRequestProperty("Authorization", "Bearer $token")
            }
            if (jsonBody != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        return try {
            if (jsonBody != null) {
                conn.outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.use { readBoundedUtf8(it, MAX_RESPONSE_BYTES) }.orEmpty()
            code to text
        } finally {
            conn.disconnect()
        }
    }

    private fun readBoundedUtf8(stream: java.io.InputStream, maxBytes: Int): String {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(4096)
        var total = 0
        val deadline = System.nanoTime() + 15_000_000_000L
        while (total < maxBytes) {
            require(System.nanoTime() < deadline) { "Termenul răspunsului LAN a expirat." }
            val toRead = minOf(buf.size, maxBytes - total)
            val n = stream.read(buf, 0, toRead)
            if (n <= 0) break
            out.write(buf, 0, n)
            total += n
        }
        return out.toString(Charsets.UTF_8.name())
    }

    companion object {
        private const val MAX_RESPONSE_BYTES = 128 * 1024
        private val ENTITY_REGEX = Regex("^[a-z0-9_]+\\.[a-z0-9_]+$")

        fun validateEndpointUrl(rawUrl: String) {
            val uri = runCatching { URI(rawUrl.trim()) }.getOrNull()
                ?: throw IllegalArgumentException("URL invalid.")
            require(uri.userInfo.isNullOrBlank()) {
                "URL-ul nu trebuie să conțină credențiale inline (user:parola@)."
            }
            val scheme = uri.scheme?.lowercase(Locale.ROOT)
            val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
            require(host.isNotBlank()) { "URL-ul trebuie să conțină un host valid." }
            when (scheme) {
                "https" -> Unit
                "http" -> require(isPrivateLanHost(host)) {
                    "HTTP necriptat este permis doar pentru adrese LAN locale (192.168.x.x, 10.x.x.x, 172.16-31.x.x, *.local, localhost). Pentru internet folosește HTTPS."
                }
                else -> throw IllegalArgumentException("Schema URL trebuie să fie https:// sau http:// (LAN).")
            }
        }

        private fun isPrivateLanHost(host: String): Boolean {
            if (host == "localhost" || host == "127.0.0.1") return true
            if (host.endsWith(".local") && host.count { it == '.' } == 1 && host.length > 6) return true
            val parts = host.split('.')
            if (parts.size != 4) return false
            val octets = parts.map { p ->
                val v = p.toIntOrNull() ?: return false
                if (v !in 0..255) return false
                v
            }
            return when {
                octets[0] == 10 -> true
                octets[0] == 192 && octets[1] == 168 -> true
                octets[0] == 172 && octets[1] in 16..31 -> true
                else -> false
            }
        }
    }
}
