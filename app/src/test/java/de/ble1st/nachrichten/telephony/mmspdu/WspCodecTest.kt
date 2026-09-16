package de.ble1st.nachrichten.telephony.mmspdu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertArrayEquals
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
}
