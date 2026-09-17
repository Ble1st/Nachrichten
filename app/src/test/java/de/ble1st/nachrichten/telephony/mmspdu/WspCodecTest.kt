package de.ble1st.nachrichten.telephony.mmspdu

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class WspCodecTest {
    @Test
    fun `uintvar encodes single byte values under 128 unchanged`() {
        assertArrayEquals(byteArrayOf(0x00), WspCodec.uintvar(0))
        assertArrayEquals(byteArrayOf(0x7F), WspCodec.uintvar(127))
    }

    @Test
    fun `uintvar encodes 128 as two bytes with continuation bit`() {
        // 128 = 0b10000000 -> Gruppen [1, 0] (7-Bit), MSB-first mit Fortsetzungsbit auf dem ersten Byte
        assertArrayEquals(byteArrayOf(0x81.toByte(), 0x00), WspCodec.uintvar(128))
    }

    @Test
    fun `uintvar round trips through decoder`() {
        listOf(0L, 1L, 127L, 128L, 300L, 16384L, 2_000_000L).forEach { value ->
            val encoded = WspCodec.uintvar(value)
            val cursor = WspCodec.Cursor(encoded)
            assertEquals(value, WspCodec.readUintvar(cursor))
        }
    }

    @Test
    fun `valueLength uses short form up to 30 and length-quote above`() {
        assertArrayEquals(byteArrayOf(30), WspCodec.valueLength(30))
        val long = WspCodec.valueLength(31)
        assertEquals(WspCodec.LENGTH_QUOTE, long[0].toInt() and 0xFF)
    }

    @Test
    fun `shortInteger sets the high bit`() {
        assertEquals(0x80, WspCodec.shortInteger(0).toInt() and 0xFF)
        assertEquals(0xFF, WspCodec.shortInteger(127).toInt() and 0xFF)
    }

    @Test
    fun `longInteger round trips`() {
        listOf(0L, 1L, 255L, 65536L, System.currentTimeMillis() / 1000).forEach { value ->
            val encoded = WspCodec.longInteger(value)
            val cursor = WspCodec.Cursor(encoded)
            assertEquals(value, WspCodec.readLongInteger(cursor))
        }
    }

    @Test
    fun `textString round trips plain ascii`() {
        val encoded = WspCodec.textString("hallo")
        val cursor = WspCodec.Cursor(encoded)
        assertEquals("hallo", WspCodec.readTextString(cursor))
        assertEquals(encoded.size, cursor.pos)
    }

    @Test
    fun `textString round trips utf8 umlauts`() {
        val encoded = WspCodec.textString("ä ö ü ß")
        val cursor = WspCodec.Cursor(encoded)
        assertEquals("ä ö ü ß", WspCodec.readTextString(cursor))
    }

    @Test
    fun `encodedStringValue round trips`() {
        val encoded = WspCodec.encodedStringValue("+491701234567/TYPE=PLMN")
        val cursor = WspCodec.Cursor(encoded)
        assertEquals("+491701234567/TYPE=PLMN", WspCodec.readEncodedStringValue(cursor))
    }

    @Test
    fun `generalFormText round trips via readEncodedStringValue path`() {
        val value = "application/vnd.wap.multipart.mixed"
        val encoded = WspCodec.generalFormText(value)
        val cursor = WspCodec.Cursor(encoded)
        val len = WspCodec.readValueLength(cursor)
        val text = WspCodec.readTextString(cursor)
        assertEquals(value, text)
        // Value-Length zählt nur den Text-String selbst (Textbytes + NUL-Terminator), nicht die
        // Länge des Value-Length-Felds davor.
        assertEquals(value.length + 1, len)
        assertEquals(encoded.size, cursor.pos)
    }

    @Test
    fun `skipUnknownValue advances past general form value`() {
        val encoded = WspCodec.generalFormText("unbekannt")
        val out = java.io.ByteArrayOutputStream()
        out.write(encoded)
        out.write(WspCodec.shortInteger(5).toInt())
        val cursor = WspCodec.Cursor(out.toByteArray())
        WspCodec.skipUnknownValue(cursor)
        assertEquals(encoded.size, cursor.pos)
        assertEquals(5, WspCodec.shortInteger(5).toInt() and 0x7F)
    }

    @Test
    fun `skipUnknownValue advances past short integer value`() {
        val cursor = WspCodec.Cursor(byteArrayOf(WspCodec.shortInteger(42), 0x01))
        WspCodec.skipUnknownValue(cursor)
        assertEquals(1, cursor.pos)
    }

    // --- Robustheit gegen kaputte/böswillige PDUs (Audit-Punkte 4 und 7) ---

    @Test
    fun `readByte past the end of the buffer throws a parse exception instead of a raw runtime exception`() {
        val cursor = WspCodec.Cursor(byteArrayOf(0x01))
        cursor.readByte()
        assertThrows(MmsPduParseException::class.java) { cursor.readByte() }
    }

    @Test
    fun `readBytes with a length exceeding the remaining buffer throws a parse exception`() {
        val cursor = WspCodec.Cursor(byteArrayOf(0x01, 0x02))
        assertThrows(MmsPduParseException::class.java) { cursor.readBytes(100) }
    }

    @Test
    fun `hasRemaining is false and stays safe once pos is pushed past the end`() {
        val cursor = WspCodec.Cursor(byteArrayOf(0x01, 0x02), pos = 50)
        assertFalse(cursor.hasRemaining())
    }

    @Test
    fun `hasRemaining is false and stays safe for a negative pos`() {
        // Ein korrupter/böswilliger Längenwert an anderer Stelle könnte pos rechnerisch negativ
        // werden lassen (z.B. "cursor.pos = cursor.pos + laenge" mit negativer Länge).
        val cursor = WspCodec.Cursor(byteArrayOf(0x01, 0x02), pos = -5)
        assertFalse(cursor.hasRemaining())
        assertThrows(MmsPduParseException::class.java) { cursor.readByte() }
    }

    @Test
    fun `readValueLength rejects a length quote announcing more bytes than remain in the buffer`() {
        // Length-Quote (0x1F) gefolgt von einem Uintvar, der eine absurd große Länge behauptet.
        val cursor = WspCodec.Cursor(byteArrayOf(WspCodec.LENGTH_QUOTE.toByte(), 0x7F, 0x01, 0x02))
        assertThrows(MmsPduParseException::class.java) { WspCodec.readValueLength(cursor) }
    }

    @Test
    fun `readLongInteger with an oversized length byte throws a parse exception instead of crashing`() {
        // Erstes Byte kündigt 255 Längen-Oktette an, der Puffer hat aber nur 2 weitere Bytes.
        val cursor = WspCodec.Cursor(byteArrayOf(0xFF.toByte(), 0x01, 0x02))
        assertThrows(MmsPduParseException::class.java) { WspCodec.readLongInteger(cursor) }
    }

    @Test
    fun `slice with an out-of-range end throws a parse exception`() {
        assertThrows(MmsPduParseException::class.java) { WspCodec.Cursor(byteArrayOf(0x01)).slice(0, 5) }
    }

    @Test
    fun `valid reads still succeed after bounds checks were added`() {
        val cursor = WspCodec.Cursor(byteArrayOf(0x01, 0x02, 0x03))
        assertTrue(cursor.hasRemaining())
        assertArrayEquals(byteArrayOf(0x01, 0x02, 0x03), cursor.readBytes(3))
        assertFalse(cursor.hasRemaining())
    }
}
