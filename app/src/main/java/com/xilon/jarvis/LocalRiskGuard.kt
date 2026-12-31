package com.xilon.jarvis

import java.util.Locale
import java.util.UUID

/**
 * Ported & adapted from `vendor/android-jarvis` (`RiskClassifier` + `ConfirmationManager`).
 * Classifies commands into LOW, MEDIUM, or HIGH risk with context-aware escalation when
 * sensitive financial or messaging apps are observed on screen.
 */
enum class ActionRisk(val labelRo: String) {
    LOW("Scăzut"),
    MEDIUM("Mediu"),
    HIGH("Ridicat"),
}

data class PendingConfirmation(
    val id: String = UUID.randomUUID().toString().take(8),
    val command: String,
    val risk: ActionRisk,
    val title: String,
    val reason: String,
    val createdAtNanos: Long = System.nanoTime(),
) {
    fun isExpired(nowNanos: Long = System.nanoTime()): Boolean =
        nowNanos - createdAtNanos >= 60_000_000_000L
}

object LocalRiskGuard {
    private val messagingHints = listOf(
        "whatsapp", "telegram", "messenger", "instagram", "sms", "gmail", "outlook", "discord", "slack",
    )
    private val financeHints = listOf(
        "bank", "revolut", "ing", "btpay", "bcr", "george", "brd", "raiffeisen",
        "gpay", "googlepay", "paypal", "wallet", "binance", "coinbase", "amazon", "emag",
    )

    fun classify(command: String, observedScreenContext: String? = null): ActionRisk {
        val lower = command.trim().lowercase(Locale.ROOT)
        val screenLower = (observedScreenContext ?: "").lowercase(Locale.ROOT)

        // Destructive data wipes or high-impact external calls/SMS/PC execution
        if (lower == "șterge memoria" || lower == "sterge memoria") return ActionRisk.HIGH
        if (lower.startsWith("formează ") || lower.startsWith("formeaza ")) return ActionRisk.HIGH
        if (Regex("^mesaj\\s+[+]?\\d{3,15}\\b").containsMatchIn(lower)) return ActionRisk.HIGH
        if (lower.startsWith("pc ") && lower != "pc stare") return ActionRisk.HIGH

        // Context escalation: clicking UI inside finance/payment apps is always HIGH risk
        if ((lower.startsWith("apasă ") || lower.startsWith("apasa ")) &&
            financeHints.any { screenLower.contains(it) }
        ) {
            return ActionRisk.HIGH
        }

        // Medium risk: clicking in messaging apps, IoT device state changes, opening settings/links
        if ((lower.startsWith("apasă ") || lower.startsWith("apasa ")) &&
            messagingHints.any { screenLower.contains(it) }
        ) {
            return ActionRisk.MEDIUM
        }
        if (lower.startsWith("ha pornește ") || lower.startsWith("ha porneste ") ||
            lower.startsWith("ha oprește ") || lower.startsWith("ha opreste ") ||
            lower.startsWith("ha comută ") || lower.startsWith("ha comuta ")
        ) {
            return ActionRisk.MEDIUM
        }

        return ActionRisk.LOW
    }

    fun requiresConfirmation(risk: ActionRisk, autoApproveMedium: Boolean): Boolean = when (risk) {
        ActionRisk.LOW -> false
        ActionRisk.MEDIUM -> !autoApproveMedium
        ActionRisk.HIGH -> true
    }

    fun buildConfirmation(command: String, risk: ActionRisk): PendingConfirmation {
        val lower = command.trim().lowercase(Locale.ROOT)
        val reason = when {
            lower == "șterge memoria" || lower == "sterge memoria" ->
                "Această acțiune șterge definitiv memoria locală și vectorii asociați."
            lower.startsWith("formează ") || lower.startsWith("formeaza ") ->
                "JARVIS va deschide apelatorul telefonic cu acest număr."
            lower.startsWith("mesaj ") ->
                "JARVIS va pregăti trimiterea unui mesaj către un contact extern."
            lower.startsWith("pc ") ->
                "JARVIS va trimite o comandă către bridge-ul LAN al PC-ului tău."
            lower.startsWith("ha ") ->
                "JARVIS va schimba starea unui dispozitiv Home Assistant din rețeaua locală."
            risk == ActionRisk.HIGH ->
                "Acțiune cu risc ridicat (aplicație sensibilă sau modificare critică). Necesită confirmare explicită."
            else ->
                "JARVIS solicită confirmarea ta înainte de a executa comanda."
        }
        return PendingConfirmation(
            command = command,
            risk = risk,
            title = "Confirmare acțiune (${risk.labelRo})",
            reason = reason,
        )
    }
}
