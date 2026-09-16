package de.ble1st.nachrichten.telephony.mmspdu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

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

    private fun assertArrayEqualsBytes(expected: ByteArray, actual: ByteArray) {
        assertEquals(expected.size, actual.size)
        expected.indices.forEach { i -> assertEquals(expected[i], actual[i]) }
    }
}
