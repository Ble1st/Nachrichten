package de.ble1st.nachrichten.telephony.mmspdu

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

/**
 * Encoder/Decoder für die binären WSP-Grundbausteine, die das MMS-PDU-Format
 * (OMA-WAP-230-WSP, OMA-MMS-ENC) benutzt: Uintvar, Value-Length, Short-/Long-Integer,
 * Text-String und Encoded-String-Value. Bewusst reines Kotlin/JVM ohne Android-Import,
 * damit es ohne Instrumentierung als Unit-Test lauffähig ist.
 */
object WspCodec {
    /** IANA-MIBenum für UTF-8 – kein WAP-spezifischer Tabellenwert, sondern der offizielle,
     * stabile IANA-Charset-Code, den WSP für Char-Set-Felder direkt wiederverwendet. */
    const val CHARSET_UTF8 = 106

    const val LENGTH_QUOTE = 0x1F
    const val TEXT_QUOTE = 0x7F

    fun uintvar(value: Long): ByteArray {
        require(value >= 0)
        var v = value
        val groups = ArrayList<Int>()
        do {
            groups.add((v and 0x7F).toInt())
            v = v ushr 7
        } while (v != 0L)
        // groups wurde von niederwertigst nach höchstwertig gesammelt, MSB-first ausgeben.
        val out = ByteArray(groups.size)
        for (i in groups.indices) {
            val fromEnd = groups[groups.size - 1 - i]
            val continueBit = if (i != groups.size - 1) 0x80 else 0x00
            out[i] = (fromEnd or continueBit).toByte()
        }
        return out
    }

    fun valueLength(length: Int): ByteArray {
        require(length >= 0)
        return if (length <= 30) {
            byteArrayOf(length.toByte())
        } else {
            val uv = uintvar(length.toLong())
            ByteArrayOutputStream().apply {
                write(LENGTH_QUOTE)
                write(uv)
            }.toByteArray()
        }
    }

    fun shortInteger(value: Int): Byte {
        require(value in 0..127)
        return (0x80 or value).toByte()
    }

    fun longInteger(value: Long): ByteArray {
        require(value >= 0)
        var v = value
        val bytes = ArrayList<Byte>()
        do {
            bytes.add(0, (v and 0xFF).toByte())
            v = v ushr 8
        } while (v != 0L)
        require(bytes.size <= 30)
        val out = ByteArray(1 + bytes.size)
        out[0] = bytes.size.toByte()
        for (i in bytes.indices) out[i + 1] = bytes[i]
        return out
    }

    /** Text-String: NUL-terminierte Bytefolge; beginnt das erste Zeichen mit gesetztem
     * High-Bit, wird ein Quote-Oktett (127) vorangestellt, damit ein Decoder es nicht mit
     * einem einzelnen Short-Integer-Oktett verwechselt. */
    fun textString(value: String): ByteArray {
        val bytes = value.toByteArray(StandardCharsets.UTF_8)
        val needsQuote = bytes.isNotEmpty() && (bytes[0].toInt() and 0xFF) >= 128
        val out = ByteArrayOutputStream(bytes.size + 2)
        if (needsQuote) out.write(TEXT_QUOTE)
        out.write(bytes)
        out.write(0x00)
        return out.toByteArray()
    }

    /** Encoded-String-Value = Value-length Charset(Short-Integer) Text-String, immer mit
     * explizitem UTF-8-Charset – wichtig für Umlaute in Nachrichtentext/Anzeigenamen. */
    fun encodedStringValue(value: String): ByteArray {
        val text = textString(value)
        val body = ByteArrayOutputStream(text.size + 1).apply {
            write(shortInteger(CHARSET_UTF8).toInt())
            write(text)
        }.toByteArray()
        return ByteArrayOutputStream(body.size + 2).apply {
            write(valueLength(body.size))
            write(body)
        }.toByteArray()
    }

    /** Allgemeine Form für Werte ohne verlässlichen "well-known"-Zahlencode (z.B. Content-Type-
     * Strings): Value-length gefolgt vom Text-String selbst – laut Spezifikation gleichwertig
     * zur binären Kurzform und von jedem konformen Decoder zu akzeptieren. */
    fun generalFormText(value: String): ByteArray {
        val text = textString(value)
        return ByteArrayOutputStream(text.size + 2).apply {
            write(valueLength(text.size))
            write(text)
        }.toByteArray()
    }

    class Cursor(private val data: ByteArray, var pos: Int = 0) {
        fun hasRemaining(): Boolean = pos < data.size
        fun peek(): Int = data[pos].toInt() and 0xFF
        fun readByte(): Int = (data[pos++].toInt() and 0xFF)
        fun readBytes(n: Int): ByteArray {
            val out = data.copyOfRange(pos, pos + n)
            pos += n
            return out
        }
        fun remaining(): Int = data.size - pos
        fun slice(start: Int, end: Int): ByteArray = data.copyOfRange(start, end)
    }

    fun readUintvar(cursor: Cursor): Long {
        var result = 0L
        while (true) {
            val b = cursor.readByte()
            result = (result shl 7) or (b and 0x7F).toLong()
            if (b and 0x80 == 0) break
        }
        return result
    }

    /** Liest ein Value-Length-Feld und gibt die damit angekündigte Länge zurück; der Cursor
     * steht danach direkt hinter der Längenangabe (nicht hinter den Nutzdaten selbst). */
    fun readValueLength(cursor: Cursor): Int {
        val first = cursor.readByte()
        return if (first < LENGTH_QUOTE) {
            first
        } else {
            readUintvar(cursor).toInt()
        }
    }

    fun readTextString(cursor: Cursor): String {
        if (cursor.peek() == TEXT_QUOTE) {
            cursor.readByte()
        }
        val start = cursor.pos
        while (cursor.readByte() != 0x00) {
            // bis zum Terminator vorspulen
        }
        val end = cursor.pos - 1
        return String(cursor.slice(start, end), StandardCharsets.UTF_8)
    }

    fun readLongInteger(cursor: Cursor): Long {
        val len = cursor.readByte()
        var value = 0L
        repeat(len) { value = (value shl 8) or cursor.readByte().toLong() }
        return value
    }

    /**
     * Encoded-String-Value lesen: Grammatik ist "Text-String | Value-length Charset
     * Text-String". Ein Text-String beginnt nie mit einem Oktett <32 (Steuerzeichen sind dort
     * nicht als Text zulässig, 31 ist extra für Length-Quote reserviert), daher entscheidet der
     * erste Bytewert eindeutig, welche der beiden Formen vorliegt.
     */
    fun readEncodedStringValue(cursor: Cursor): String {
        return if (cursor.peek() < LENGTH_QUOTE + 1) {
            val len = readValueLength(cursor)
            val valueEnd = cursor.pos + len
            // Charset-Oktett (Short-Integer) überspringen, wir gehen von UTF-8 aus.
            cursor.readByte()
            val text = readTextString(cursor)
            cursor.pos = valueEnd
            text
        } else {
            readTextString(cursor)
        }
    }

    /**
     * Überspringt einen Header-Wert unbekannten Typs, ohne die Bedeutung zu kennen: Die
     * Kodierung ist bewusst so gestaltet, dass der erste Bytewert den Typ verrät (0-30 = kurze
     * Länge, 31 = Length-Quote + Uintvar-Länge, 32-127 = Text-String bis zum NUL-Byte, 128-255 =
     * einzelnes Short-Integer-Oktett). Ohne diese Regel würde ein unbekannter Header/eine neuere
     * Erweiterung das Parsen aller nachfolgenden Felder zerstören.
     */
    fun skipUnknownValue(cursor: Cursor) {
        val first = cursor.peek()
        when {
            first <= 30 -> {
                val len = readValueLength(cursor)
                cursor.readBytes(len)
            }
            first == LENGTH_QUOTE -> {
                val len = readValueLength(cursor)
                cursor.readBytes(len)
            }
            first < 128 -> {
                readTextString(cursor)
            }
            else -> {
                cursor.readByte()
            }
        }
    }
}
