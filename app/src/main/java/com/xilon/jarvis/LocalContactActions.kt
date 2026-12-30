package com.xilon.jarvis

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import java.util.Locale

data class ResolvedContact(
    val displayName: String,
    val phone: String? = null,
    val email: String? = null,
)

/**
 * 100% Local Contact Resolver + WhatsApp / Gmail / SMS / Call dispatcher (zero cloud, zero GGUF needed).
 * Dynamically matches ANY contact in the device address book, including Romanian dative/genitive inflection,
 * via diacritic normalization and Levenshtein fuzzy matching.
 */
object LocalContactActions {

    fun hasContactsPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    fun looksLikePhoneNumber(input: String): Boolean {
        val cleaned = input.replace(Regex("[\\s\\-().]"), "")
        return Regex("[+]?[0-9]{4,15}").matches(cleaned)
    }

    fun looksLikeEmail(input: String): Boolean =
        Regex("[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}").matches(input.trim())

    /**
     * Normalizes Romanian/international phone numbers into WhatsApp E.164 digits (without leading '+').
     * Automatically prefixes Romanian 10-digit mobile numbers (`07xxxxxxxx` -> `407xxxxxxxx`).
     */
    fun normalizeForWhatsApp(rawPhone: String): String {
        val digits = rawPhone.replace(Regex("[^0-9+]"), "")
        return when {
            digits.startsWith("+") -> digits.substring(1)
            digits.startsWith("00") -> digits.substring(2)
            digits.length == 10 && digits.startsWith("07") -> "4$digits"
            digits.length == 10 && digits.startsWith("02") -> "4$digits"
            digits.length == 10 && digits.startsWith("03") -> "4$digits"
            digits.length == 9 && digits.startsWith("7") -> "40$digits"
            else -> digits
        }
    }

    /**
     * Cleans spoken Romanian recipient phrases ("lui <nume>", "pe <nume>", "către <nume>")
     * into candidate search tokens.
     */
    fun normalizeRecipientQuery(raw: String): String {
        var s = raw.trim()
            .trim(',', '.', ':', ';', '!', '?')
        val prefixes = listOf(
            "catre ", "către ", "pentru ", "lui ", "pe ", "la ", "cu ", "de la ",
        )
        var changed = true
        while (changed) {
            changed = false
            val lower = s.lowercase(Locale.ROOT)
            for (p in prefixes) {
                if (lower.startsWith(p)) {
                    s = s.substring(p.length).trim()
                    changed = true
                    break
                }
            }
        }
        return s
    }

    /**
     * Dynamically searches the device's Android Contacts and LocalMemory and returns top ranked matches
     * (used for Siri-style disambiguation when multiple contacts share a first name).
     */
    fun findMatchingContacts(
        context: Context,
        rawName: String,
        memory: LocalMemory? = null,
        requireEmail: Boolean = false,
        maxResults: Int = 4,
    ): List<ResolvedContact> {
        val cleanedName = normalizeRecipientQuery(rawName)
        if (cleanedName.isBlank()) return emptyList()

        val queryNorm = LocalSovereignBrain.normalizeDiacritics(cleanedName.lowercase(Locale.ROOT))
        val stemNorm = stripRomanianInflection(queryNorm)
        val scored = mutableListOf<Pair<ResolvedContact, Int>>()

        // 1. Query Android ContactsContract if READ_CONTACTS is granted
        if (hasContactsPermission(context)) {
            val candidates = linkedMapOf<String, MutableContactBuilder>()
            runCatching {
                context.contentResolver.query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    arrayOf(
                        ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                        ContactsContract.CommonDataKinds.Phone.NUMBER,
                    ),
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    while (cursor.moveToNext()) {
                        val id = cursor.getString(0) ?: continue
                        val name = cursor.getString(1)?.trim().orEmpty()
                        val number = cursor.getString(2)?.trim().orEmpty()
                        if (name.isBlank()) continue
                        val entry = candidates.getOrPut(id) { MutableContactBuilder(name) }
                        if (entry.phone == null && number.isNotBlank()) entry.phone = number
                    }
                }
            }
            runCatching {
                context.contentResolver.query(
                    ContactsContract.CommonDataKinds.Email.CONTENT_URI,
                    arrayOf(
                        ContactsContract.CommonDataKinds.Email.CONTACT_ID,
                        ContactsContract.CommonDataKinds.Email.DISPLAY_NAME,
                        ContactsContract.CommonDataKinds.Email.ADDRESS,
                    ),
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    while (cursor.moveToNext()) {
                        val id = cursor.getString(0) ?: continue
                        val name = cursor.getString(1)?.trim().orEmpty()
                        val email = cursor.getString(2)?.trim().orEmpty()
                        if (name.isBlank()) continue
                        val entry = candidates.getOrPut(id) { MutableContactBuilder(name) }
                        if (entry.email == null && email.isNotBlank()) entry.email = email
                    }
                }
            }

            candidates.values.forEach { c ->
                val hasRequiredField = if (requireEmail) c.email != null else c.phone != null
                if (!hasRequiredField) return@forEach
                val score = matchContactScore(queryNorm, stemNorm, c.name)
                if (score > 0) {
                    scored.add(
                        ResolvedContact(
                            displayName = c.name,
                            phone = c.phone,
                            email = c.email,
                        ) to score
                    )
                }
            }
        }

        // 2. Fallback to LocalMemory (e.g. "memorează <nume>=+407..." or "<nume>=adresa@gmail.com")
        if (memory != null) {
            val memEntries = memory.allEntries()
            memEntries.entries.forEach { (k, rawVal) ->
                val v = rawVal.trim()
                val isPhone = looksLikePhoneNumber(v)
                val isMail = looksLikeEmail(v)
                if (requireEmail && !isMail) return@forEach
                if (!requireEmail && !isPhone) return@forEach
                val score = matchContactScore(queryNorm, stemNorm, k)
                if (score > 0) {
                    scored.add(
                        ResolvedContact(
                            displayName = k,
                            phone = if (isPhone) v else null,
                            email = if (isMail) v else null,
                        ) to score
                    )
                }
            }
        }

        if (scored.isEmpty()) return emptyList()
        val sorted = scored.sortedByDescending { it.second }
        val topScore = sorted.first().second

        // If there's an exact full-name match (score 100), return it first;
        // otherwise return close top candidates (within 10 points) so Siri disambiguation can ask which one.
        val filtered = if (topScore == 100 && sorted.count { it.second == 100 } == 1) {
            listOf(sorted.first().first)
        } else {
            sorted.filter { it.second >= (topScore - 10).coerceAtLeast(45) }
                .map { it.first }
        }
        return filtered
            .distinctBy { "${it.displayName.lowercase(Locale.ROOT)}|${it.phone}|${it.email}" }
            .take(maxResults)
    }

    fun findContactByName(context: Context, rawName: String, memory: LocalMemory? = null): ResolvedContact? {
        return findMatchingContacts(context, rawName, memory, requireEmail = false, maxResults = 1).firstOrNull()
            ?: findMatchingContacts(context, rawName, memory, requireEmail = true, maxResults = 1).firstOrNull()
    }

    fun sendWhatsAppToResolved(
        context: Context,
        contact: ResolvedContact,
        message: String,
    ): String {
        val cleanMsg = message.trim()
        if (cleanMsg.isBlank()) return "Spune-mi ce mesaj vrei să îi trimit lui ${contact.displayName} pe WhatsApp."

        // 1. TRUE LOCKSCREEN-SAFE BACKGROUND SEND via NotificationListener RemoteInput
        XilonNotificationListener.tryDirectReply(
            context = context,
            senderQuery = contact.displayName,
            message = cleanMsg,
            packageHint = "whatsapp",
        )?.let { return it }

        val rawPhone = contact.phone
            ?: return "Nu am un număr de telefon salvat pentru ${contact.displayName}."
        val phone = normalizeForWhatsApp(rawPhone)
        if (phone.length < 6) {
            return "Numărul de telefon salvat pentru ${contact.displayName} nu este valid pentru WhatsApp."
        }
        val displayLabel = contact.displayName

        val launchWhatsApp: () -> String = {
            val pm = context.packageManager
            val waPkg = listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull { pkg ->
                runCatching { pm.getPackageInfo(pkg, 0) }.isSuccess
            }

            // 1. Prefer native whatsapp://send deep link — jumps directly into chat composer with text prefilled
            //    without triggering api.whatsapp.com web redirect or "Continue to Chat" interstitials!
            val nativeUri = Uri.parse("whatsapp://send")
                .buildUpon()
                .appendQueryParameter("phone", phone)
                .appendQueryParameter("text", cleanMsg)
                .build()
            val nativeIntent = Intent(Intent.ACTION_VIEW, nativeUri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                if (waPkg != null) setPackage(waPkg)
            }

            val webUri = Uri.parse("https://api.whatsapp.com/send")
                .buildUpon()
                .appendQueryParameter("phone", phone)
                .appendQueryParameter("text", cleanMsg)
                .build()
            val webIntent = Intent(Intent.ACTION_VIEW, webUri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (waPkg != null) setPackage(waPkg)
            }

            val opened = LocalScreen.startActivitySafe(context, nativeIntent) ||
                LocalScreen.startActivitySafe(context, webIntent)

            if (opened) {
                if (LocalScreen.isConnected()) {
                    LocalScreen.scheduleAutoSend(delayMs = 1100L, pendingMessage = cleanMsg)
                    "Trimit pe WhatsApp către $displayLabel: „$cleanMsg”."
                } else {
                    "Am deschis conversația WhatsApp cu $displayLabel și am pregătit mesajul „$cleanMsg”. Apasă Trimite (sau activează Serviciul de Accesibilitate XILON Holo din Sistem pentru trimitere 100% automată)."
                }
            } else {
                "Nu am putut deschide WhatsApp. Verifică dacă aplicația este instalată."
            }
        }

        if (LockscreenActionQueue.isDeviceLocked(context)) {
            return LockscreenActionQueue.enqueue(
                context = context,
                label = "WhatsApp către $displayLabel: $cleanMsg",
                action = launchWhatsApp,
            )
        }

        return launchWhatsApp()
    }

    fun sendWhatsApp(
        context: Context,
        recipientRaw: String,
        message: String,
        memory: LocalMemory? = null,
    ): String {
        val cleanRecipient = normalizeRecipientQuery(recipientRaw)
        val cleanMsg = message.trim()
        if (cleanRecipient.isBlank()) return "Cui vrei să îi trimit mesajul pe WhatsApp?"
        if (cleanMsg.isBlank()) return "Ce mesaj vrei să îi trimit lui $cleanRecipient pe WhatsApp?"

        // 1. TRUE LOCKSCREEN-SAFE BACKGROUND SEND via NotificationListener RemoteInput (works even with PIN lock!)
        XilonNotificationListener.tryDirectReply(
            context = context,
            senderQuery = cleanRecipient,
            message = cleanMsg,
            packageHint = "whatsapp",
        )?.let { return it }

        val resolved = if (looksLikePhoneNumber(cleanRecipient)) {
            ResolvedContact(displayName = cleanRecipient, phone = cleanRecipient)
        } else {
            val contact = findMatchingContacts(context, cleanRecipient, memory, requireEmail = false, maxResults = 1).firstOrNull()
            if (contact?.phone == null) {
                return if (!hasContactsPermission(context)) {
                    "Nu am permisiunea pentru Agendă. Acordă accesul la Contacte ca să găsesc persoana $cleanRecipient."
                } else {
                    "Nu am găsit un număr de telefon pentru „$cleanRecipient” în agendă. Poți salva și local cu: memorează $cleanRecipient=07..."
                }
            }
            contact
        }
        return sendWhatsAppToResolved(context, resolved, cleanMsg)
    }

    fun sendGmailToResolved(
        context: Context,
        contact: ResolvedContact,
        subject: String,
        body: String,
    ): String {
        val email = contact.email
            ?: return "Nu am o adresă de email pentru ${contact.displayName}."
        val displayLabel = if (contact.displayName == email) email else "${contact.displayName} ($email)"
        val finalSubject = subject.trim().ifBlank { "Mesaj de la XILON" }
        val finalBody = body.trim()

        val launchGmail: () -> String = {
            val pm = context.packageManager
            val hasGmail = runCatching { pm.getPackageInfo("com.google.android.gm", 0) }.isSuccess

            val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")).apply {
                putExtra(Intent.EXTRA_EMAIL, arrayOf(email))
                putExtra(Intent.EXTRA_SUBJECT, finalSubject)
                if (finalBody.isNotEmpty()) putExtra(Intent.EXTRA_TEXT, finalBody)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (hasGmail) setPackage("com.google.android.gm")
            }

            if (LocalScreen.startActivitySafe(context, intent)) {
                if (LocalScreen.isConnected() && finalBody.isNotEmpty()) {
                    LocalScreen.scheduleAutoSend(delayMs = 1800L, pendingMessage = null)
                    "Trimit emailul în Gmail către $displayLabel (subiect: $finalSubject)."
                } else {
                    "Am deschis Gmail către $displayLabel cu mesajul pregătit. Apasă Trimite (sau activează Accesibilitate XILON Holo pentru trimitere hands-free)."
                }
            } else {
                "Nu am putut deschide Gmail."
            }
        }

        if (LockscreenActionQueue.isDeviceLocked(context)) {
            return LockscreenActionQueue.enqueue(
                context = context,
                label = "Gmail către $displayLabel ($finalSubject)",
                action = launchGmail,
            )
        }

        return launchGmail()
    }

    fun sendGmail(
        context: Context,
        recipientRaw: String,
        subject: String,
        body: String,
        memory: LocalMemory? = null,
    ): String {
        val cleanRecipient = normalizeRecipientQuery(recipientRaw)
        if (cleanRecipient.isBlank()) return "Cui vrei să îi trimit emailul pe Gmail?"

        val resolved = if (looksLikeEmail(cleanRecipient)) {
            ResolvedContact(displayName = cleanRecipient, email = cleanRecipient)
        } else {
            val contact = findMatchingContacts(context, cleanRecipient, memory, requireEmail = true, maxResults = 1).firstOrNull()
            if (contact?.email == null) {
                return if (!hasContactsPermission(context)) {
                    "Nu am permisiunea pentru Agendă ca să caut adresa de email pentru $cleanRecipient."
                } else {
                    "Nu am găsit o adresă de email pentru „$cleanRecipient” în agendă. Spune adresa completă sau salveaz-o cu: memorează $cleanRecipient=adresa@gmail.com"
                }
            }
            contact
        }
        return sendGmailToResolved(context, resolved, subject, body)
    }

    fun sendSmsToResolved(
        context: Context,
        contact: ResolvedContact,
        message: String,
    ): String {
        val cleanMsg = message.trim()
        if (cleanMsg.isNotBlank()) {
            XilonNotificationListener.tryDirectReply(
                context = context,
                senderQuery = contact.displayName,
                message = cleanMsg,
                packageHint = "messaging",
            )?.let { return it }
        }

        val phone = contact.phone?.replace(Regex("[\\s\\-()]"), "")
            ?: return "Nu am un număr de telefon pentru ${contact.displayName}."
        val displayLabel = contact.displayName

        val launchSms: () -> String = {
            val smsIntent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$phone")).apply {
                if (cleanMsg.isNotEmpty()) putExtra("sms_body", cleanMsg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (LocalScreen.startActivitySafe(context, smsIntent)) {
                if (LocalScreen.isConnected() && cleanMsg.isNotEmpty()) {
                    LocalScreen.scheduleAutoSend(delayMs = 1500L, pendingMessage = cleanMsg)
                    "Trimit SMS către $displayLabel: „$cleanMsg”."
                } else {
                    "Am deschis aplicația SMS pentru $displayLabel cu mesajul pregătit."
                }
            } else {
                "Nu am putut deschide SMS."
            }
        }

        if (LockscreenActionQueue.isDeviceLocked(context)) {
            return LockscreenActionQueue.enqueue(
                context = context,
                label = "SMS către $displayLabel",
                action = launchSms,
            )
        }

        return launchSms()
    }

    fun sendSms(
        context: Context,
        recipientRaw: String,
        message: String,
        memory: LocalMemory? = null,
    ): String {
        val cleanRecipient = normalizeRecipientQuery(recipientRaw)
        if (cleanRecipient.isBlank()) return "Cui vrei să îi trimit SMS-ul?"
        val resolved = if (looksLikePhoneNumber(cleanRecipient)) {
            ResolvedContact(displayName = cleanRecipient, phone = cleanRecipient)
        } else {
            val contact = findMatchingContacts(context, cleanRecipient, memory, requireEmail = false, maxResults = 1).firstOrNull()
            if (contact?.phone == null) {
                return "Nu am găsit numărul pentru „$cleanRecipient” în agendă."
            }
            contact
        }
        return sendSmsToResolved(context, resolved, message)
    }

    fun dialResolved(
        context: Context,
        contact: ResolvedContact,
    ): String {
        val phone = contact.phone?.replace(Regex("[\\s\\-()]"), "")
            ?: return "Nu am un număr de telefon pentru ${contact.displayName}."
        val displayLabel = contact.displayName

        val launchDial: () -> String = {
            val dialIntent = Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", phone, null)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (LocalScreen.startActivitySafe(context, dialIntent)) {
                "Am deschis apelatorul pentru $displayLabel ($phone)."
            } else {
                "Nu am putut iniția apelul din fundal."
            }
        }

        if (LockscreenActionQueue.isDeviceLocked(context)) {
            return LockscreenActionQueue.enqueue(
                context = context,
                label = "Apel către $displayLabel ($phone)",
                action = launchDial,
            )
        }

        return launchDial()
    }

    fun dialContact(
        context: Context,
        recipientRaw: String,
        memory: LocalMemory? = null,
    ): String {
        val cleanRecipient = normalizeRecipientQuery(recipientRaw)
        if (cleanRecipient.isBlank()) return "Pe cine vrei să sun?"
        val resolved = if (looksLikePhoneNumber(cleanRecipient)) {
            ResolvedContact(displayName = cleanRecipient, phone = cleanRecipient)
        } else {
            val contact = findMatchingContacts(context, cleanRecipient, memory, requireEmail = false, maxResults = 1).firstOrNull()
            if (contact?.phone == null) {
                return "Nu am găsit numărul de telefon pentru „$cleanRecipient” în agendă."
            }
            contact
        }
        return dialResolved(context, resolved)
    }

    internal fun stripRomanianInflection(normLower: String): String = when {
        normLower.endsWith("iei") && normLower.length > 4 -> normLower.dropLast(2) + "a" // mariei -> maria, ioanei -> ioana
        normLower.endsWith("ei") && normLower.length > 4 -> normLower.dropLast(2) + "a" // anei -> ana, elenei -> elena
        normLower.endsWith("lui") && normLower.length > 5 -> normLower.dropLast(3)
        else -> normLower
    }

    internal fun matchContactScore(queryNorm: String, stemNorm: String, contactDisplayName: String): Int {
        val nameNorm = LocalSovereignBrain.normalizeDiacritics(contactDisplayName.lowercase(Locale.ROOT)).trim()
        if (nameNorm == queryNorm || nameNorm == stemNorm) return 100
        val parts = nameNorm.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (parts.any { it == queryNorm || it == stemNorm }) return 90
        if (nameNorm.startsWith(queryNorm) || nameNorm.startsWith(stemNorm)) return 80
        if (nameNorm.contains(queryNorm) || nameNorm.contains(stemNorm)) return 70
        val minDist = parts.minOfOrNull { p ->
            minOf(
                GraphifyAnalyzer.levenshtein(p, queryNorm),
                GraphifyAnalyzer.levenshtein(p, stemNorm),
            )
        } ?: 99
        return when {
            minDist == 1 && queryNorm.length >= 3 -> 60
            minDist == 2 && queryNorm.length >= 5 -> 45
            else -> 0
        }
    }

    private data class MutableContactBuilder(
        val name: String,
        var phone: String? = null,
        var email: String? = null,
    )
}
