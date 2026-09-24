package de.ble1st.nachrichten.launch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ComposeIntentParserTest {

    @Test
    fun `einzelner Empfaenger ohne Text`() {
        val request = ComposeIntentParser.fromSendTo("smsto", "+4917012345", null, null)
        assertEquals(LaunchRequest.Compose(listOf("+4917012345"), ""), request)
    }

    @Test
    fun `plus bleibt erhalten und wird nicht zum Leerzeichen`() {
        val (recipients, _) = ComposeIntentParser.parseSmsSchemeSpecificPart("%2B49%20170%2012345")
        assertEquals(listOf("+49 170 12345"), recipients)
    }

    @Test
    fun `body aus der URI wird dekodiert`() {
        val request = ComposeIntentParser.fromSendTo("sms", "0301234?body=Hallo%20Welt%20%26%20mehr%3F", null, null)
        assertEquals(LaunchRequest.Compose(listOf("0301234"), "Hallo Welt & mehr?"), request)
    }

    @Test
    fun `mehrere Empfaenger mit Komma und Semikolon, Duplikate entfernt`() {
        val (recipients, body) = ComposeIntentParser.parseSmsSchemeSpecificPart("111,222;111 , ;333")
        assertEquals(listOf("111", "222", "333"), recipients)
        assertNull(body)
    }

    @Test
    fun `Schreibweise mit Doppelschraegstrich`() {
        val (recipients, _) = ComposeIntentParser.parseSmsSchemeSpecificPart("//+4917012345")
        assertEquals(listOf("+4917012345"), recipients)
    }

    @Test
    fun `sms_body-Extra wenn die URI keinen Text hat, danach EXTRA_TEXT`() {
        assertEquals("aus Extra", ComposeIntentParser.fromSendTo("sms", "123", "aus Extra", "aus Text")?.body)
        assertEquals("aus Text", ComposeIntentParser.fromSendTo("sms", "123", null, "aus Text")?.body)
        assertEquals("aus URI", ComposeIntentParser.fromSendTo("sms", "123?body=aus%20URI", "aus Extra", null)?.body)
    }

    @Test
    fun `leeres sms-Schema oeffnet leere Neue Nachricht`() {
        assertEquals(LaunchRequest.Compose(emptyList(), ""), ComposeIntentParser.fromSendTo("sms", "", null, null))
    }

    @Test
    fun `fremde Schemata werden ignoriert`() {
        assertNull(ComposeIntentParser.fromSendTo("tel", "123", null, null))
        assertNull(ComposeIntentParser.fromSendTo(null, "123", null, null))
        assertEquals(listOf("123"), ComposeIntentParser.fromSendTo("MMSTO", "123", null, null)?.recipients)
    }

    @Test
    fun `Obergrenzen fuer Empfaenger und Text`() {
        val many = (1..50).joinToString(",") { it.toString() }
        val request = ComposeIntentParser.fromSendTo("sms", many, "x".repeat(10_000), null)!!
        assertEquals(ComposeIntentParser.MAX_RECIPIENTS, request.recipients.size)
        assertEquals(ComposeIntentParser.MAX_BODY_CHARS, request.body.length)
    }

    @Test
    fun `ungueltige Escapes bleiben woertlich, UTF-8 und Emoji funktionieren`() {
        assertEquals("100%", ComposeIntentParser.percentDecode("100%"))
        assertEquals("%zz", ComposeIntentParser.percentDecode("%zz"))
        assertEquals("Grüße 😀", ComposeIntentParser.percentDecode("Gr%C3%BC%C3%9Fe 😀"))
    }

    @Test
    fun `SEND text-plain nur mit Text`() {
        assertNull(ComposeIntentParser.fromSend(null))
        assertNull(ComposeIntentParser.fromSend("   "))
        assertEquals(LaunchRequest.Compose(emptyList(), "Link"), ComposeIntentParser.fromSend("Link"))
    }
}
