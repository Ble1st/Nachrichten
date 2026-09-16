package de.ble1st.nachrichten.telephony.mmspdu

import java.io.ByteArrayOutputStream

/**
 * Baut eine m-send-req-PDU (OMA-MMS-ENC-v1.3, Abschnitt 6.3) für Text + optional wenige
 * Anhänge. Bewusst schlank: keine SMIL-Präsentation, sondern "application/vnd.wap.multipart.mixed"
 * (jeder Part wird einfach nacheinander dargestellt) – das ist eine deutlich kleinere
 * Angriffs-/Fehlerfläche als eine eigene SMIL-Erzeugung und wird von MMS-Clients seit jeher
 * unterstützt (klassische, nicht-slideshow-basierte MMS).
 */
object MmsPduWriter {
    fun buildSendReq(
        transactionId: String,
        recipients: List<String>,
        text: String,
        attachments: List<MmsPart>,
    ): ByteArray {
        require(recipients.isNotEmpty())

        val out = ByteArrayOutputStream()
        fun header(fieldCode: Int) = out.write(WspCodec.shortInteger(fieldCode).toInt())

        // TYPE_SEND_REQ/VERSION_1_2 sind bereits vollständige Short-Integer-Oktette (High-Bit
        // inklusive), siehe Kommentar an MmsHeaders – deshalb direkt schreiben statt nochmal
        // durch shortInteger() zu kodieren.
        header(MmsHeaders.FIELD_MESSAGE_TYPE)
        out.write(MmsHeaders.TYPE_SEND_REQ)

        header(MmsHeaders.FIELD_TRANSACTION_ID)
        out.write(WspCodec.textString(transactionId))

        header(MmsHeaders.FIELD_VERSION)
        out.write(MmsHeaders.VERSION_1_2)

        header(MmsHeaders.FIELD_DATE)
        out.write(WspCodec.longInteger(System.currentTimeMillis() / 1000))

        // From = Insert-address-token: der MMSC trägt die verifizierte Absenderadresse selbst
        // ein. Das ist der übliche, sichere Weg und spart uns, unsere eigene Nummer selbst in
        // das erwartete "/TYPE=PLMN"-Adressformat bringen zu müssen.
        header(MmsHeaders.FIELD_FROM)
        out.write(WspCodec.valueLength(1))
        out.write(MmsHeaders.ADDRESS_INSERT_TOKEN)

        recipients.forEach { recipient ->
            header(MmsHeaders.FIELD_TO)
            out.write(WspCodec.encodedStringValue(toPlmnAddress(recipient)))
        }

        val body = buildMultipartMixedBody(text, attachments)

        header(MmsHeaders.FIELD_CONTENT_TYPE)
        out.write(WspCodec.generalFormText("application/vnd.wap.multipart.mixed"))

        out.write(body)
        return out.toByteArray()
    }

    private fun toPlmnAddress(recipient: String): String {
        val trimmed = recipient.trim()
        return if (trimmed.contains("@") || trimmed.contains("/TYPE=")) {
            trimmed
        } else {
            "$trimmed/TYPE=PLMN"
        }
    }

    /**
     * Multipart-Body nach WAP-230-WSP 8.5.2: Uintvar(Anzahl Teile), dann je Teil
     * HeadersLen(uintvar) DataLen(uintvar) ContentType+Headers Data.
     */
    private fun buildMultipartMixedBody(text: String, attachments: List<MmsPart>): ByteArray {
        val parts = ArrayList<MmsPart>()
        parts.add(MmsPart("text/plain; charset=utf-8", "text_0.txt", text.toByteArray(Charsets.UTF_8)))
        parts.addAll(attachments)

        val out = ByteArrayOutputStream()
        out.write(WspCodec.uintvar(parts.size.toLong()))
        parts.forEach { part -> out.write(buildEntry(part)) }
        return out.toByteArray()
    }

    private fun buildEntry(part: MmsPart): ByteArray {
        val contentTypeAndHeaders = ByteArrayOutputStream().apply {
            write(WspCodec.generalFormText(part.contentType))
            write(WspCodec.shortInteger(MmsHeaders.FIELD_CONTENT_LOCATION).toInt())
            write(WspCodec.textString(part.fileName))
        }.toByteArray()

        val out = ByteArrayOutputStream()
        out.write(WspCodec.uintvar(contentTypeAndHeaders.size.toLong()))
        out.write(WspCodec.uintvar(part.data.size.toLong()))
        out.write(contentTypeAndHeaders)
        out.write(part.data)
        return out.toByteArray()
    }
}
