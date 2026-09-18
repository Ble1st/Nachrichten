package de.ble1st.nachrichten.telephony.mmspdu

import de.ble1st.nachrichten.telephony.mmspdu.WspCodec.Cursor

/**
 * Liest m-notification-ind- (WAP-Push) und m-retrieve-conf-PDUs (heruntergeladene MMS).
 *
 * Für Header, die uns nicht interessieren, wird [WspCodec.skipUnknownValue] verwendet – das
 * funktioniert unabhängig davon, welchen MMSC/welches Absendegerät die Nachricht erzeugt hat,
 * weil die Kodierung selbstbeschreibend ist (siehe Kommentar dort). Für den Content-Type
 * einzelner Multipart-Teile gilt: kennen wir keinen kompakten "well-known"-Code für den
 * konkreten Zahlenwert, geben wir "application/octet-stream" zurück statt einen falschen
 * MIME-Typ zu raten; die aufrufende Seite kann Bildformate anhand der ersten Bytes erkennen.
 */
object MmsPduReader {
    fun parseNotificationInd(bytes: ByteArray): MmsNotificationIndication {
        val cursor = Cursor(bytes)
        var transactionId: String? = null
        var contentLocation: String? = null
        var from: String? = null

        while (cursor.hasRemaining()) {
            val fieldByte = cursor.peek()
            if (fieldByte >= 0x80) {
                cursor.readByte()
                when (fieldByte and 0x7F) {
                    MmsHeaders.FIELD_MESSAGE_TYPE -> cursor.readByte()
                    MmsHeaders.FIELD_TRANSACTION_ID -> transactionId = WspCodec.readTextString(cursor)
                    MmsHeaders.FIELD_CONTENT_LOCATION -> contentLocation = WspCodec.readTextString(cursor)
                    MmsHeaders.FIELD_FROM -> from = readFromAddress(cursor)
                    else -> WspCodec.skipUnknownValue(cursor)
                }
            } else {
                WspCodec.readTextString(cursor)
                WspCodec.skipUnknownValue(cursor)
            }
        }

        return MmsNotificationIndication(
            transactionId = transactionId.orEmpty(),
            contentLocation = requireNotNull(contentLocation) { "m-notification-ind ohne Content-Location" },
            from = from,
        )
    }

    fun parseRetrieveConf(bytes: ByteArray): MmsRetrieveConf {
        val cursor = Cursor(bytes)
        var from: String? = null
        val to = ArrayList<String>()
        val cc = ArrayList<String>()
        var subject: String? = null
        var date: Long? = null

        while (cursor.hasRemaining()) {
            val fieldByte = cursor.peek()
            if (fieldByte < 0x80) {
                WspCodec.readTextString(cursor)
                WspCodec.skipUnknownValue(cursor)
                continue
            }
            cursor.readByte()
            val code = fieldByte and 0x7F
            if (code == MmsHeaders.FIELD_CONTENT_TYPE) {
                WspCodec.skipUnknownValue(cursor)
                break
            }
            when (code) {
                MmsHeaders.FIELD_MESSAGE_TYPE -> cursor.readByte()
                MmsHeaders.FIELD_FROM -> from = readFromAddress(cursor)
                MmsHeaders.FIELD_TO -> to.add(stripAddressType(WspCodec.readEncodedStringValue(cursor)))
                MmsHeaders.FIELD_CC -> cc.add(stripAddressType(WspCodec.readEncodedStringValue(cursor)))
                MmsHeaders.FIELD_SUBJECT -> subject = WspCodec.readEncodedStringValue(cursor)
                MmsHeaders.FIELD_DATE -> date = WspCodec.readLongInteger(cursor)
                else -> WspCodec.skipUnknownValue(cursor)
            }
        }

        val parts = if (cursor.hasRemaining()) decodeMultipartEntries(cursor) else emptyList()
        return MmsRetrieveConf(from = from, to = to, cc = cc, subject = subject, date = date, parts = parts)
    }

    private fun readFromAddress(cursor: Cursor): String? {
        val len = WspCodec.readValueLength(cursor)
        val end = cursor.pos + len
        val token = cursor.readByte()
        val value = if (token == MmsHeaders.ADDRESS_PRESENT_TOKEN) {
            WspCodec.readEncodedStringValue(cursor)
        } else {
            null
        }
        cursor.pos = end
        return value?.let(::stripAddressType)
    }

    private fun stripAddressType(address: String): String = address.substringBefore("/TYPE=")

    /** Jeder Multipart-Eintrag braucht mindestens HeadersLen + DataLen + ein Content-Type-Byte. */
    private const val MIN_BYTES_PER_MULTIPART_ENTRY = 3

    private fun decodeMultipartEntries(cursor: Cursor): List<MmsPart> {
        val count = WspCodec.readUintvar(cursor).toInt()
        // Ohne diese Plausibilitätsprüfung könnte eine böswillige PDU einen riesigen count
        // vortäuschen und die ArrayList-Vorallokation direkt in einen OutOfMemoryError laufen
        // lassen, bevor überhaupt ein einziger Part gelesen wurde.
        val maxPossibleParts = cursor.remaining() / MIN_BYTES_PER_MULTIPART_ENTRY
        if (count < 0 || count > maxPossibleParts) {
            throw MmsPduParseException("Unplausible Multipart-Anzahl: $count")
        }
        val parts = ArrayList<MmsPart>(count)
        repeat(count) {
            val headersLen = WspCodec.readUintvar(cursor).toInt()
            val dataLen = WspCodec.readUintvar(cursor).toInt()
            if (headersLen < 0 || dataLen < 0) {
                throw MmsPduParseException("Negative Länge in Multipart-Eintrag (headersLen=$headersLen, dataLen=$dataLen)")
            }
            val headersEnd = cursor.pos + headersLen
            val contentType = readEntryContentType(cursor)
            var fileName = ""
            while (cursor.pos < headersEnd) {
                val fieldByte = cursor.peek()
                if (fieldByte >= 0x80) {
                    cursor.readByte()
                    if ((fieldByte and 0x7F) == MmsHeaders.FIELD_CONTENT_LOCATION) {
                        fileName = WspCodec.readTextString(cursor)
                    } else {
                        WspCodec.skipUnknownValue(cursor)
                    }
                } else {
                    WspCodec.readTextString(cursor)
                    WspCodec.skipUnknownValue(cursor)
                }
            }
            cursor.pos = headersEnd
            val data = cursor.readBytes(dataLen)
            parts.add(MmsPart(contentType, fileName, data))
        }
        return parts
    }

    /** WSP kennt für Content-Type drei Kodierungsformen, unterscheidbar am ersten Byte:
     * 0-31 = Value-Length-Form (Länge, dann i.d.R. ein Text-String als Media-Type), 32-127 =
     * Text-String-Form (NUL-terminierter Media-Type ohne vorangestellte Länge), 128-255 =
     * Short-Integer-Form (ein einzelnes Byte, well-known Media-Type-Code). */
    private fun readEntryContentType(cursor: Cursor): String {
        val marker = cursor.peek()
        return when {
            marker <= 31 -> {
                val len = WspCodec.readValueLength(cursor)
                val end = cursor.pos + len
                val text = WspCodec.readTextString(cursor)
                cursor.pos = end
                text.substringBefore(";").trim()
            }
            marker < 128 -> WspCodec.readTextString(cursor).substringBefore(";").trim()
            else -> {
                cursor.readByte()
                "application/octet-stream"
            }
        }
    }
}
