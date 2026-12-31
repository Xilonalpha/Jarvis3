package com.xilon.jarvis

import android.content.Context
import android.os.SystemClock
import java.util.Locale

enum class MessagingChannel(val labelRo: String, val requiresEmail: Boolean) {
    WHATSAPP("pe WhatsApp", false),
    SMS("prin SMS", false),
    GMAIL("pe Gmail", true),
    CALL("apel", false),
}

sealed interface SiriDialogOutcome {
    /** Ask the user a follow-up question and keep the microphone listening. */
    data class Prompt(val spokenPrompt: String) : SiriDialogOutcome

    /** Dialog finished (sent, cancelled, or error) — return to normal listening / wake standby. */
    data class Completed(val spokenReply: String) : SiriDialogOutcome

    /** Device needs READ_CONTACTS permission before resolving contact names. */
    data class NeedContactsPermission(val recipientQuery: String) : SiriDialogOutcome
}

/**
 * True Siri-style multi-turn conversational slot-filling engine for WhatsApp, SMS, Gmail, and Phone Calls.
 *
 * Works 100% dynamically against the user's real Android Contacts (plus optional LocalMemory fallback),
 * with ZERO hardcoded contact names:
 * 1. Missing recipient -> asks "Cui vrei să îi trimit mesajul pe WhatsApp?"
 * 2. Multiple matching contacts -> asks "Am găsit mai multe contacte: A sau B. Pe care îl alegi?"
 * 3. Missing message -> asks "Ce mesaj vrei să îi trimit lui <Contact>?"
 * 4. Voice confirmation -> reads back "Mesaj pe WhatsApp pentru <Contact>: «<Mesaj>». Îl trimit?"
 *    Supports: "Da / Trimite", "Schimbă mesajul", "Schimbă contactul", "Nu / Anulează".
 */
class SiriMessagingDialog(
    private val context: Context,
    private val memory: LocalMemory,
) {
    private enum class Step {
        NEED_RECIPIENT,
        DISAMBIGUATE_CONTACT,
        NEED_MESSAGE,
        CONFIRM_SEND,
    }

    private data class Session(
        val channel: MessagingChannel,
        var step: Step,
        var contact: ResolvedContact? = null,
        var candidates: List<ResolvedContact> = emptyList(),
        var subject: String = "Mesaj de la XILON",
        var message: String = "",
        var requireConfirmation: Boolean = true,
        var updatedAtMs: Long = SystemClock.elapsedRealtime(),
    )

    private var activeSession: Session? = null

    fun isActive(): Boolean {
        val s = activeSession ?: return false
        if (SystemClock.elapsedRealtime() - s.updatedAtMs > SESSION_TIMEOUT_MS) {
            activeSession = null
            return false
        }
        return true
    }

    fun cancel() {
        activeSession = null
    }

    fun startWhatsApp(
        recipientRaw: String,
        messageRaw: String,
        requireConfirmation: Boolean = true,
    ): SiriDialogOutcome = start(
        channel = MessagingChannel.WHATSAPP,
        recipientRaw = recipientRaw,
        subjectRaw = "",
        messageRaw = messageRaw,
        requireConfirmation = requireConfirmation,
    )

    fun startSms(
        recipientRaw: String,
        messageRaw: String,
        requireConfirmation: Boolean = true,
    ): SiriDialogOutcome = start(
        channel = MessagingChannel.SMS,
        recipientRaw = recipientRaw,
        subjectRaw = "",
        messageRaw = messageRaw,
        requireConfirmation = requireConfirmation,
    )

    fun startGmail(
        recipientRaw: String,
        subjectRaw: String,
        bodyRaw: String,
        requireConfirmation: Boolean = true,
    ): SiriDialogOutcome = start(
        channel = MessagingChannel.GMAIL,
        recipientRaw = recipientRaw,
        subjectRaw = subjectRaw,
        messageRaw = bodyRaw,
        requireConfirmation = requireConfirmation,
    )

    fun startCall(recipientRaw: String): SiriDialogOutcome = start(
        channel = MessagingChannel.CALL,
        recipientRaw = recipientRaw,
        subjectRaw = "",
        messageRaw = "",
        requireConfirmation = false,
    )

    private fun start(
        channel: MessagingChannel,
        recipientRaw: String,
        subjectRaw: String,
        messageRaw: String,
        requireConfirmation: Boolean,
    ): SiriDialogOutcome {
        val cleanRecipient = LocalContactActions.normalizeRecipientQuery(recipientRaw)
        val cleanMsg = messageRaw.trim()
        val session = Session(
            channel = channel,
            step = Step.NEED_RECIPIENT,
            subject = subjectRaw.trim().ifBlank { "Mesaj de la XILON" },
            message = cleanMsg,
            requireConfirmation = requireConfirmation,
        )
        activeSession = session

        if (cleanRecipient.isBlank()) {
            val prompt = when (channel) {
                MessagingChannel.WHATSAPP -> "Cui vrei să îi trimit mesajul pe WhatsApp?"
                MessagingChannel.SMS -> "Cui vrei să îi trimit SMS-ul?"
                MessagingChannel.GMAIL -> "Cui vrei să îi trimit emailul pe Gmail?"
                MessagingChannel.CALL -> "Pe cine vrei să sun?"
            }
            return SiriDialogOutcome.Prompt(prompt)
        }

        return resolveRecipientAndAdvance(session, cleanRecipient)
    }

    /**
     * Handles the next spoken/typed reply while a Siri messaging dialog is active.
     */
    fun handleTurn(rawInput: String): SiriDialogOutcome {
        val session = activeSession ?: return SiriDialogOutcome.Completed("Nu există un mesaj în curs.")
        val nowMs = SystemClock.elapsedRealtime()
        if (nowMs - session.updatedAtMs > SESSION_TIMEOUT_MS) {
            activeSession = null
            return SiriDialogOutcome.Completed("Dialogul a expirat. Repetă comanda dacă vrei să trimiți mesajul.")
        }
        session.updatedAtMs = nowMs

        val text = rawInput.trim()
        val norm = LocalSovereignBrain.normalizeDiacritics(text.lowercase(Locale.ROOT))
            .replace(Regex("[?!.,;:]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

        if (isCancelPhrase(norm)) {
            activeSession = null
            return SiriDialogOutcome.Completed(
                if (session.channel == MessagingChannel.CALL) "Am anulat apelul." else "Am anulat mesajul."
            )
        }

        return when (session.step) {
            Step.NEED_RECIPIENT -> {
                val query = LocalContactActions.normalizeRecipientQuery(text)
                if (query.isBlank()) {
                    SiriDialogOutcome.Prompt("Nu am înțeles numele contactului. Spune din nou cui vrei să îi scrii, sau spune anulează.")
                } else {
                    resolveRecipientAndAdvance(session, query)
                }
            }

            Step.DISAMBIGUATE_CONTACT -> {
                val chosen = pickCandidate(session.candidates, text, norm)
                if (chosen == null) {
                    val names = session.candidates.joinToString(" sau ") { it.displayName }
                    SiriDialogOutcome.Prompt("Nu am recunoscut alegerea. Spune numele complet sau «primul» ori «al doilea»: $names.")
                } else {
                    session.contact = chosen
                    session.candidates = emptyList()
                    advanceAfterContactResolved(session)
                }
            }

            Step.NEED_MESSAGE -> {
                if (text.isBlank()) {
                    SiriDialogOutcome.Prompt("Spune mesajul pe care vrei să îl trimit lui ${session.contact?.displayName.orEmpty()}.")
                } else {
                    session.message = text
                    advanceAfterMessageReady(session)
                }
            }

            Step.CONFIRM_SEND -> {
                when {
                    isChangeMessagePhrase(norm) -> {
                        session.step = Step.NEED_MESSAGE
                        session.message = ""
                        SiriDialogOutcome.Prompt("Bine, ce mesaj nou vrei să îi trimit lui ${session.contact?.displayName.orEmpty()}?")
                    }
                    isChangeRecipientPhrase(norm) -> {
                        session.step = Step.NEED_RECIPIENT
                        session.contact = null
                        SiriDialogOutcome.Prompt("Bine, cui vrei să îi trimit mesajul?")
                    }
                    isNegativePhrase(norm) -> {
                        activeSession = null
                        SiriDialogOutcome.Completed("Am anulat trimiterea mesajului.")
                    }
                    isAffirmativePhrase(norm) -> {
                        dispatchNow(session)
                    }
                    else -> {
                        // User directly dictated something ambiguous — never send silently!
                        SiriDialogOutcome.Prompt(
                            "Spune «da» ca să trimit, «schimbă mesajul» ca să îl modifici, sau «anulează»."
                        )
                    }
                }
            }
        }
    }

    private fun resolveRecipientAndAdvance(session: Session, cleanRecipient: String): SiriDialogOutcome {
        val isDirectTarget = if (session.channel.requiresEmail) {
            LocalContactActions.looksLikeEmail(cleanRecipient)
        } else {
            LocalContactActions.looksLikePhoneNumber(cleanRecipient)
        }

        if (isDirectTarget) {
            session.contact = if (session.channel.requiresEmail) {
                ResolvedContact(displayName = cleanRecipient, email = cleanRecipient)
            } else {
                ResolvedContact(displayName = cleanRecipient, phone = cleanRecipient)
            }
            return advanceAfterContactResolved(session)
        }

        val matches = LocalContactActions.findMatchingContacts(
            context = context,
            rawName = cleanRecipient,
            memory = memory,
            requireEmail = session.channel.requiresEmail,
            maxResults = 4,
        )

        if (matches.isEmpty()) {
            if (!LocalContactActions.hasContactsPermission(context)) {
                activeSession = null
                return SiriDialogOutcome.NeedContactsPermission(cleanRecipient)
            }
            session.step = Step.NEED_RECIPIENT
            return SiriDialogOutcome.Prompt(
                "Nu am găsit contactul „$cleanRecipient” în agendă. Spune alt nume sau un număr, ori spune «anulează»."
            )
        }

        if (matches.size == 1) {
            session.contact = matches.first()
            return advanceAfterContactResolved(session)
        }

        // Multiple contacts matched (e.g. 2 people with the same first name) -> Siri disambiguation!
        session.candidates = matches.take(3)
        session.step = Step.DISAMBIGUATE_CONTACT
        val listText = session.candidates.joinToString(", ") { it.displayName }
        return SiriDialogOutcome.Prompt("Am găsit mai multe contacte: $listText. Pe care îl alegi?")
    }

    private fun advanceAfterContactResolved(session: Session): SiriDialogOutcome {
        val contact = session.contact ?: return SiriDialogOutcome.Completed("Contact indisponibil.")
        if (session.channel == MessagingChannel.CALL) {
            session.step = Step.CONFIRM_SEND
            return SiriDialogOutcome.Prompt("Apel pentru ${contact.displayName} (${contact.phone.orEmpty()}). Confirmi apelul?")
        }
        if (session.message.isBlank()) {
            session.step = Step.NEED_MESSAGE
            val prompt = when (session.channel) {
                MessagingChannel.WHATSAPP -> "Ce mesaj vrei să îi trimit lui ${contact.displayName} pe WhatsApp?"
                MessagingChannel.SMS -> "Ce mesaj vrei să îi trimit lui ${contact.displayName} prin SMS?"
                MessagingChannel.GMAIL -> "Ce mesaj vrei să scriu în emailul pentru ${contact.displayName}?"
                MessagingChannel.CALL -> ""
            }
            return SiriDialogOutcome.Prompt(prompt)
        }
        return advanceAfterMessageReady(session)
    }

    private fun advanceAfterMessageReady(session: Session): SiriDialogOutcome {
        val contact = session.contact ?: return SiriDialogOutcome.Completed("Contact indisponibil.")
        session.step = Step.CONFIRM_SEND
        val channelText = when (session.channel) {
            MessagingChannel.WHATSAPP -> "Mesaj pe WhatsApp"
            MessagingChannel.SMS -> "SMS"
            MessagingChannel.GMAIL -> "Email pe Gmail"
            MessagingChannel.CALL -> "Apel"
        }
        return SiriDialogOutcome.Prompt(
            "$channelText pentru ${contact.displayName} (${if (session.channel.requiresEmail) contact.email.orEmpty() else contact.phone.orEmpty()}): «${session.message}». Îl trimit?"
        )
    }

    private fun dispatchNow(session: Session): SiriDialogOutcome {
        val contact = session.contact
        activeSession = null
        if (contact == null) {
            return SiriDialogOutcome.Completed("Nu am putut identifica destinatarul.")
        }
        val reply = when (session.channel) {
            MessagingChannel.WHATSAPP -> LocalContactActions.sendWhatsAppToResolved(context, contact, session.message)
            MessagingChannel.SMS -> LocalContactActions.sendSmsToResolved(context, contact, session.message)
            MessagingChannel.GMAIL -> LocalContactActions.sendGmailToResolved(context, contact, session.subject, session.message)
            MessagingChannel.CALL -> LocalContactActions.dialResolved(context, contact)
        }
        return SiriDialogOutcome.Completed(reply)
    }

    companion object {
        private const val SESSION_TIMEOUT_MS = 65_000L

        internal fun pickCandidate(
            candidates: List<ResolvedContact>,
            raw: String,
            norm: String,
        ): ResolvedContact? {
            if (candidates.isEmpty()) return null
            if (norm in setOf("1", "unu", "primul", "prima", "cel dintai", "cel dintii")) {
                return candidates.getOrNull(0)
            }
            if (norm in setOf("2", "doi", "al doilea", "a doua")) {
                return candidates.getOrNull(1)
            }
            if (norm in setOf("3", "trei", "al treilea", "a treia")) {
                return candidates.getOrNull(2)
            }
            val cleaned = LocalContactActions.normalizeRecipientQuery(raw)
            val qNorm = LocalSovereignBrain.normalizeDiacritics(cleaned.lowercase(Locale.ROOT))
            val stem = LocalContactActions.stripRomanianInflection(qNorm)
            return candidates
                .map { c -> c to LocalContactActions.matchContactScore(qNorm, stem, c.displayName) }
                .filter { it.second >= 45 }
                .sortedByDescending { it.second }
                .let { ranked ->
                    ranked.firstOrNull()?.takeIf { ranked.size == 1 || it.second > ranked[1].second }?.first
                }
        }

        private val AFFIRMATIVE_BLOCKERS = listOf(
            "nu ", "dar", "insa", "schimb", "modific", "alt ", "alta ", "altcineva",
            "corect", "rescri", "stai", "asteapta", "anule", "renunt",
        )

        internal fun isAffirmativePhrase(norm: String): Boolean {
            val clean = norm.trim()
            if (clean.isEmpty()) return false
            if (clean in setOf(
                    "da", "da trimite", "da trimite l", "da trimitel", "trimite", "trimite l",
                    "ok", "okay", "bine", "sigur", "desigur", "confirm", "confirma",
                    "perfect", "corect", "send", "yes", "da te rog", "trimite acum",
                )
            ) {
                return true
            }
            return false
        }

        internal fun isNegativePhrase(norm: String): Boolean =
            norm in setOf("nu", "nu trimite", "nu il trimite", "no", "stop", "lasa") ||
                norm.startsWith("nu ")

        internal fun isCancelPhrase(norm: String): Boolean =
            norm in setOf(
                "anuleaza", "anuleaza mesajul", "renunta", "renunt", "nu mai trimite",
                "opreste", "stop", "cancel", "lasa", "lasa asa", "nu mai vreau",
            )

        internal fun isChangeMessagePhrase(norm: String): Boolean =
            norm.contains("schimba mesaj") || norm.contains("modifica") ||
                norm.contains("alt mesaj") || norm.contains("rescrie") || norm.contains("corecteaza")

        internal fun isChangeRecipientPhrase(norm: String): Boolean =
            norm.contains("schimba contact") || norm.contains("schimba persoan") ||
                norm.contains("altcineva") || norm.contains("alt contact") || norm.contains("nu lui")
    }
}
