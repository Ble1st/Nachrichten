package de.ble1st.nachrichten.data.address

/**
 * Bildet aus Roh-Adressen (Telefonnummern, Kurzwahlen, alphanumerische Absender wie "DHL",
 * E-Mail-Adressen) stabile Thread-Schlüssel und vergleicht Nummern tolerant. Reines Kotlin, damit
 * die Logik ohne Gerät testbar ist; die länderabhängige E.164-Formatierung wird als Funktion
 * hereingereicht (siehe [PhoneNumberE164Formatter]).
 */
object AddressKeys {
    const val PENDING_PREFIX = "pending:"
    private const val SEPARATOR = ","
    private const val MIN_E164_DIGITS = 7
    private const val MIN_LOOSE_DIGITS = 7
    private const val MAX_COUNTRY_CODE_DIGITS = 3

    fun addressKey(raw: String, toE164: (String) -> String?): String {
        val trimmed = raw.trim().substringBefore("/TYPE=").trim()
        if (trimmed.isEmpty()) return ""
        if ('@' in trimmed) return trimmed.lowercase()
        if (trimmed.any { it.isLetter() }) {
            return trimmed.replace(SEPARATOR, " ").replace(Regex("\\s+"), " ")
        }
        val digits = trimmed.filter { it.isDigit() }
        if (digits.isEmpty()) return trimmed.replace(SEPARATOR, " ")
        if (digits.length < MIN_E164_DIGITS) return digits
        val plain = if (trimmed.startsWith("+")) "+$digits" else digits
        toE164(plain)?.takeIf { it.isNotBlank() }?.let { return it }
        return if (plain.startsWith("00")) "+" + plain.drop(2) else plain
    }

    fun isPhoneKey(key: String): Boolean =
        key.isNotEmpty() && key.any { it.isDigit() } && key.all { it.isDigit() || it == '+' }

    fun isAlphanumericKey(key: String): Boolean = key.isNotEmpty() && !isPhoneKey(key) && '@' !in key

    fun participantsKey(keys: Collection<String>): String =
        keys.filter { it.isNotEmpty() }.distinct().sorted().joinToString(SEPARATOR)

    fun splitParticipants(participants: String): List<String> =
        participants.split(SEPARATOR).map { it.trim() }.filter { it.isNotEmpty() }

    /** Wie PhoneNumberUtils.compare: "+49170…", "0049170…" und "0170…" gelten als gleich, zwei
     * vollständig internationale Nummern aber nur bei identischen Ziffern (sonst würden gleiche
     * Teilnehmernummern verschiedener Länder zusammenfallen). */
    fun sameAddressLoosely(a: String, b: String): Boolean {
        if (a == b) return true
        if (!isPhoneKey(a) || !isPhoneKey(b)) return false
        val aInternational = isInternational(a)
        val bInternational = isInternational(b)
        val na = significantDigits(a)
        val nb = significantDigits(b)
        if (aInternational && bInternational) return na == nb
        if (na.length < MIN_LOOSE_DIGITS || nb.length < MIN_LOOSE_DIGITS) return false
        val (longer, shorter) = if (na.length >= nb.length) na to nb else nb to na
        return longer.endsWith(shorter) && longer.length - shorter.length <= MAX_COUNTRY_CODE_DIGITS
    }

    fun sameParticipantsLoosely(a: String, b: String): Boolean {
        if (a == b) return true
        val left = splitParticipants(a)
        val right = splitParticipants(b).toMutableList()
        if (left.size != right.size) return false
        for (address in left) {
            val index = right.indexOfFirst { sameAddressLoosely(address, it) }
            if (index < 0) return false
            right.removeAt(index)
        }
        return true
    }

    fun distinctLoosely(keys: List<String>): List<String> {
        val result = ArrayList<String>()
        keys.filter { it.isNotEmpty() }.forEach { key ->
            if (result.none { sameAddressLoosely(it, key) }) result.add(key)
        }
        return result
    }

    /**
     * Teilnehmer einer eingehenden MMS ohne uns selbst. Der Absender bleibt immer enthalten.
     * Ein einziger Empfänger ist bei einer zugestellten MMS zwangsläufig dieses Gerät; bei
     * mehreren werden die eigenen Nummern entfernt, soweit sie bekannt sind.
     */
    fun incomingParticipants(
        fromKey: String?,
        recipientKeys: List<String>,
        ownKeys: Collection<String>,
    ): List<String> {
        val sender = fromKey?.takeIf { it.isNotEmpty() }
        val recipients = distinctLoosely(recipientKeys)
            .filterNot { sender != null && sameAddressLoosely(it, sender) }
        val others = if (recipients.size <= 1) {
            emptyList()
        } else {
            recipients.filterNot { recipient -> ownKeys.any { sameAddressLoosely(recipient, it) } }
        }
        return listOfNotNull(sender) + others
    }

    private fun isInternational(key: String) = key.startsWith("+") || key.startsWith("00")

    private fun significantDigits(key: String): String {
        val digits = key.filter { it.isDigit() }
        return when {
            key.startsWith("+") -> digits
            key.startsWith("00") -> digits.drop(2)
            digits.startsWith("0") -> digits.drop(1)
            else -> digits
        }
    }
}

class AddressNormalizer(private val toE164: (String) -> String?) {
    fun key(raw: String): String = AddressKeys.addressKey(raw, toE164)

    fun keys(raw: Collection<String>): List<String> =
        AddressKeys.distinctLoosely(raw.map { key(it) })
}
