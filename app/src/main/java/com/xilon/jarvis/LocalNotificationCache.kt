package com.xilon.jarvis

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Ported from `vendor/android-jarvis` (`NotificationCache.kt`) & `vendor/anaay-jarvis` (`GESTURE-CONTROLS.md`).
 * Stores local system events in a 40-item ring buffer while strictly scrubbing OTP/PIN codes.
 */
object LocalNotificationCache {
    data class Entry(
        val source: String,
        val title: String,
        val text: String,
        val atMs: Long = System.currentTimeMillis(),
    ) {
        fun render(): String {
            val t = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(atMs))
            return "$t [$source] $title — $text"
        }
    }

    private val buffer = ArrayDeque<Entry>(40)
    private val otpKeyword = Regex(
        "\\b(code|cod|otp|pin|verificare|parol[aă]|cvv|cvc|tan|2fa|mfa|token|passcode|one[-\\s]?time|security|autentificare|confirmare|bancar|card|tranzac[tț]ie|iban|cheie)\\b",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    private val otpDigits = Regex("\\b\\d{4,8}\\b")

    fun isSensitiveOtp(text: String): Boolean =
        otpKeyword.containsMatchIn(text) && otpDigits.containsMatchIn(text)

    fun add(source: String, title: String, text: String): Boolean {
        if (isSensitiveOtp("$title $text")) return false
        synchronized(buffer) {
            if (buffer.size >= 40) buffer.removeFirst()
            buffer.addLast(Entry(source, title, text))
        }
        return true
    }

    fun snapshot(): List<Entry> = synchronized(buffer) { buffer.toList().reversed() }
}

/**
 * Gesture Activity Presets ported from `vendor/anaay-jarvis/docs/GESTURE-CONTROLS.md`.
 */
enum class GestureActivityMode(val labelRo: String, val summaryRo: String) {
    PHONE("Telefon", "Palmă: Play/Pause • Pace: Lanternă • Pumn: Stop • Ciupire: Click"),
    VOICE("Voce & AI", "Palmă: Stop voce • Pace: Microfon Live • Pumn: Oprire cameră"),
    MUSIC("Muzică", "Palmă: Play/Pause • Pace: Melodia următoare • Pumn: Stop"),
    PRESENTATION("Prezentare", "Palmă: Pauză • Pace: Slide următor • Ciupire: Click cursor"),
}
