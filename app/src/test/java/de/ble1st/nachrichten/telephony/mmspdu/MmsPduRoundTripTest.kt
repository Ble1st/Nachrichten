package de.ble1st.nachrichten.telephony.mmspdu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class MmsPduRoundTripTest {
    @Test
    fun `send-req with only text can be parsed back as a single multipart entry`() {
        // Wir haben keinen eigenen Parser für m-send-req (den bekommen wir nie zurück, den baut
        // nur unsere App selbst), aber der Multipart-Body ist strukturell identisch zu
        // m-retrieve-conf. Für den Test biegen wir den Message-Type-Wert (immer das allererste
        // Byte-Paar der PDU, siehe MmsPduWriter) auf TYPE_RETRIEVE_CONF um, damit wir den echten
        // Produktions-Reader Ende-zu-Ende gegen den Writer prüfen können.
        val pdu = MmsPduWriter.buildSendReq(
            transactionId = "T-1",
            recipients = listOf("+491701234567"),
            text = "Hallo, wie geht's?",
            attachments = emptyList(),
        )
        val patched = pdu.copyOf()
        patched[1] = MmsHeaders.TYPE_RETRIEVE_CONF.toByte()

        val parsed = MmsPduReader.parseRetrieveConf(patched)

        assertEquals("Hallo, wie geht's?", parsed.text)
        assertTrue(parsed.attachments.isEmpty())
    }

    @Test
    fun `send-req with text and attachment round trips through decoder as retrieve-conf shape`() {
        val attachment = MmsPart(
            contentType = "image/jpeg",
            fileName = "photo.jpg",
            data = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x01, 0x02, 0x03),
        )
        val pdu = MmsPduWriter.buildSendReq(
            transactionId = "T-2",
            recipients = listOf("+491701234567", "+491709876543"),
            text = "Schau mal!",
            attachments = listOf(attachment),
        )

        // m-send-req und m-retrieve-conf tragen ihren Multipart-Body identisch, nur der
        // Message-Type-Wert unterscheidet sich (immer das allererste Byte-Paar, siehe
        // MmsPduWriter). Für den Test biegen wir ihn auf TYPE_RETRIEVE_CONF um, damit wir den
        // echten Produktions-Reader (parseRetrieveConf) Ende-zu-Ende gegen den Writer prüfen.
        val patched = pdu.copyOf()
        patched[1] = MmsHeaders.TYPE_RETRIEVE_CONF.toByte()

        val parsed = MmsPduReader.parseRetrieveConf(patched)

        assertEquals("Schau mal!", parsed.text)
        assertEquals(listOf("+491701234567", "+491709876543"), parsed.to)
        assertEquals(1, parsed.attachments.size)
        assertEquals("image/jpeg", parsed.attachments[0].contentType)
        assertEquals("photo.jpg", parsed.attachments[0].fileName)
        assertArrayEqualsBytes(attachment.data, parsed.attachments[0].data)
    }

    @Test
    fun `notification-ind round trips transaction id and content location`() {
        // m-notification-ind wird nie von uns selbst geschrieben (das tut die MMSC), daher bauen
        // wir hier eine minimale, spezifikationskonforme PDU von Hand zusammen statt den
        // (nicht existierenden) Writer zu benutzen.
        val out = java.io.ByteArrayOutputStream()
        out.write(WspCodec.shortInteger(MmsHeaders.FIELD_MESSAGE_TYPE).toInt())
        out.write(MmsHeaders.TYPE_NOTIFICATION_IND)
        out.write(WspCodec.shortInteger(MmsHeaders.FIELD_TRANSACTION_ID).toInt())
        out.write(WspCodec.textString("abc-123"))
        out.write(WspCodec.shortInteger(MmsHeaders.FIELD_CONTENT_LOCATION).toInt())
        out.write(WspCodec.textString("http://mmsc.example/msg/abc123"))

        val parsed = MmsPduReader.parseNotificationInd(out.toByteArray())
        assertEquals("abc-123", parsed.transactionId)
        assertEquals("http://mmsc.example/msg/abc123", parsed.contentLocation)
    }

    @Test
    fun `notification-ind exposes the sender so the placeholder can go to the right thread`() {
        val out = java.io.ByteArrayOutputStream()
        out.write(WspCodec.shortInteger(MmsHeaders.FIELD_MESSAGE_TYPE).toInt())
        out.write(MmsHeaders.TYPE_NOTIFICATION_IND)
        out.write(WspCodec.shortInteger(MmsHeaders.FIELD_FROM).toInt())
        val address = WspCodec.encodedStringValue("+491701234567/TYPE=PLMN")
        out.write(WspCodec.valueLength(address.size + 1))
        out.write(MmsHeaders.ADDRESS_PRESENT_TOKEN)
        out.write(address)
        out.write(WspCodec.shortInteger(MmsHeaders.FIELD_CONTENT_LOCATION).toInt())
        out.write(WspCodec.textString("http://mmsc.example/msg/1"))

        val parsed = MmsPduReader.parseNotificationInd(out.toByteArray())
        assertEquals("+491701234567", parsed.from)
    }

    @Test
    fun `retrieve-conf keeps cc recipients separately for group threads`() {
        val out = ByteArrayOutputStream()
        out.write(WspCodec.shortInteger(MmsHeaders.FIELD_MESSAGE_TYPE).toInt())
        out.write(MmsHeaders.TYPE_RETRIEVE_CONF)
        out.write(WspCodec.shortInteger(MmsHeaders.FIELD_TO).toInt())
        out.write(WspCodec.encodedStringValue("+491701111111/TYPE=PLMN"))
        out.write(WspCodec.shortInteger(MmsHeaders.FIELD_CC).toInt())
        out.write(WspCodec.encodedStringValue("+491702222222/TYPE=PLMN"))

        val parsed = MmsPduReader.parseRetrieveConf(out.toByteArray())
        assertEquals(listOf("+491701111111"), parsed.to)
        assertEquals(listOf("+491702222222"), parsed.cc)
    }

    private fun assertArrayEqualsBytes(expected: ByteArray, actual: ByteArray) {
        assertEquals(expected.size, actual.size)
        expected.indices.forEach { i -> assertEquals(expected[i], actual[i]) }
    }

    // --- Robustheit gegen kaputte/böswillige m-retrieve-conf-PDUs (Audit-Punkte 1, 3, 4, 6) ---

    /** Baut eine minimale m-retrieve-conf-PDU mit genau einem Multipart-Eintrag von Hand
     * zusammen, damit die Header/Data-Bytes des Eintrags gezielt manipuliert werden können
     * (MmsPduWriter erzeugt Content-Type immer in Value-Length-Form und kann daher die
     * Text-String-Form nicht abdecken). */
    private fun buildRetrieveConfWithSingleEntry(entryBytes: ByteArray, partCount: ByteArray = WspCodec.uintvar(1)): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(WspCodec.shortInteger(MmsHeaders.FIELD_MESSAGE_TYPE).toInt())
        out.write(MmsHeaders.TYPE_RETRIEVE_CONF)
        out.write(WspCodec.shortInteger(MmsHeaders.FIELD_CONTENT_TYPE).toInt())
        out.write(WspCodec.generalFormText("application/vnd.wap.multipart.mixed"))
        out.write(partCount)
        out.write(entryBytes)
        return out.toByteArray()
    }

    private fun buildMultipartEntry(contentTypeBytes: ByteArray, fileName: String, data: ByteArray): ByteArray {
        val headers = ByteArrayOutputStream().apply {
            write(contentTypeBytes)
            write(WspCodec.shortInteger(MmsHeaders.FIELD_CONTENT_LOCATION).toInt())
            write(WspCodec.textString(fileName))
        }.toByteArray()

        val out = ByteArrayOutputStream()
        out.write(WspCodec.uintvar(headers.size.toLong()))
        out.write(WspCodec.uintvar(data.size.toLong()))
        out.write(headers)
        out.write(data)
        return out.toByteArray()
    }

    @Test
    fun `content-type in text-string form is decoded correctly instead of falling back to octet-stream`() {
        // Erstes Byte von "image/jpeg" (0x69) liegt im Bereich 32-127 -> Text-String-Form ohne
        // vorangestellte Value-Length, siehe WSP-Spezifikation.
        val contentTypeBytes = WspCodec.textString("image/jpeg")
        val entry = buildMultipartEntry(contentTypeBytes, "photo.jpg", byteArrayOf(0xFF.toByte(), 0xD8.toByte()))
        val pdu = buildRetrieveConfWithSingleEntry(entry)

        val parsed = MmsPduReader.parseRetrieveConf(pdu)

        assertEquals(1, parsed.parts.size)
        assertEquals("image/jpeg", parsed.parts[0].contentType)
        assertEquals("photo.jpg", parsed.parts[0].fileName)
    }

    @Test
    fun `path traversal attempt in content-location survives the reader unmodified`() {
        // Der Reader selbst sanitisiert den Dateinamen bewusst nicht (das übernimmt
        // MessageRepository.sanitizeAttachmentFileName vor dem Anlegen der Datei) - dieser Test
        // dokumentiert, dass ein böswilliger Content-Location-Wert unverändert bei MmsPart
        // ankommt und die Absicherung tatsächlich auf der Speicher-Seite passieren muss.
        val maliciousFileName = "../../../data/data/de.ble1st.nachrichten/databases/nachrichten.db"
        val contentTypeBytes = WspCodec.generalFormText("application/octet-stream")
        val entry = buildMultipartEntry(contentTypeBytes, maliciousFileName, byteArrayOf(0x01))
        val pdu = buildRetrieveConfWithSingleEntry(entry)

        val parsed = MmsPduReader.parseRetrieveConf(pdu)

        assertEquals(maliciousFileName, parsed.parts[0].fileName)
    }

    @Test
    fun `absurdly large multipart count throws a parse exception instead of pre-allocating an oversized list`() {
        val hugeCount = WspCodec.uintvar((Int.MAX_VALUE - 1).toLong())
        // Es folgt kaum noch Puffer - die Anzahl steht in keinem Verhältnis zu den verbleibenden
        // Bytes und muss abgelehnt werden, statt eine riesige ArrayList vorzuallozieren.
        val pdu = buildRetrieveConfWithSingleEntry(entryBytes = byteArrayOf(0x00, 0x00), partCount = hugeCount)

        assertThrows(MmsPduParseException::class.java) { MmsPduReader.parseRetrieveConf(pdu) }
    }

    @Test
    fun `oversized data length in a multipart entry throws a parse exception instead of crashing`() {
        val contentTypeBytes = WspCodec.generalFormText("application/octet-stream")
        val headers = ByteArrayOutputStream().apply {
            write(contentTypeBytes)
            write(WspCodec.shortInteger(MmsHeaders.FIELD_CONTENT_LOCATION).toInt())
            write(WspCodec.textString("a.bin"))
        }.toByteArray()

        val entry = ByteArrayOutputStream().apply {
            write(WspCodec.uintvar(headers.size.toLong()))
            // dataLen behauptet weit mehr Bytes, als überhaupt im Puffer folgen.
            write(WspCodec.uintvar(50_000_000L))
            write(headers)
            write(byteArrayOf(0x01, 0x02, 0x03))
        }.toByteArray()
        val pdu = buildRetrieveConfWithSingleEntry(entry)

        assertThrows(MmsPduParseException::class.java) { MmsPduReader.parseRetrieveConf(pdu) }
    }
}
