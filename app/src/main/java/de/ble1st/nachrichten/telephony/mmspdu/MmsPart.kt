package de.ble1st.nachrichten.telephony.mmspdu

/** Ein Teil (Part) einer MMS-Nachricht, sowohl für ausgehende als auch eingehende PDUs. */
data class MmsPart(
    val contentType: String,
    val fileName: String,
    val data: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MmsPart) return false
        return contentType == other.contentType && fileName == other.fileName && data.contentEquals(other.data)
    }

    override fun hashCode(): Int {
        var result = contentType.hashCode()
        result = 31 * result + fileName.hashCode()
        result = 31 * result + data.contentHashCode()
        return result
    }
}

/** Ergebnis des Decodierens einer m-notification-ind-PDU (WAP-Push-Benachrichtigung). */
data class MmsNotificationIndication(
    val transactionId: String,
    val contentLocation: String,
    val from: String? = null,
)

/** Ergebnis des Decodierens einer m-retrieve-conf-PDU (heruntergeladene MMS-Nachricht). */
data class MmsRetrieveConf(
    val from: String?,
    val to: List<String> = emptyList(),
    val cc: List<String> = emptyList(),
    val subject: String?,
    val date: Long?,
    val parts: List<MmsPart>,
) {
    val text: String
        get() = parts.filter { it.contentType.startsWith("text/") }
            .joinToString("\n") { String(it.data, Charsets.UTF_8) }

    val attachments: List<MmsPart>
        get() = parts.filterNot { it.contentType.startsWith("text/") || it.contentType == "application/smil" }
}
