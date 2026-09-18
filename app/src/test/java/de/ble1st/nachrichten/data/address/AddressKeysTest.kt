package de.ble1st.nachrichten.data.address

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AddressKeysTest {
    /** Nachbildung von PhoneNumberUtils.formatNumberToE164 mit SIM-Land Deutschland. */
    private val germanE164: (String) -> String? = { number ->
        when {
            number.startsWith("+") -> number
            number.startsWith("00") -> "+" + number.drop(2)
            number.startsWith("0") -> "+49" + number.drop(1)
            else -> null
        }
    }
    private val noCountry: (String) -> String? = { null }
    private val normalizer = AddressNormalizer(germanE164)

    @Test
    fun `alphanumeric senders get their own non-empty keys`() {
        val dhl = normalizer.key("DHL")
        val paypal = normalizer.key("PayPal")
        assertEquals("DHL", dhl)
        assertEquals("PayPal", paypal)
        assertNotEquals(dhl, paypal)
        assertTrue(AddressKeys.isAlphanumericKey(dhl))
    }

    @Test
    fun `short codes keep their digits`() {
        assertEquals("22222", normalizer.key("22222"))
        assertTrue(AddressKeys.isPhoneKey(normalizer.key("22222")))
    }

    @Test
    fun `national and international formats map to the same key`() {
        val expected = "+491701234567"
        assertEquals(expected, normalizer.key("+49 170 1234567"))
        assertEquals(expected, normalizer.key("0170 1234567"))
        assertEquals(expected, normalizer.key("0049-170-1234567"))
        assertEquals(expected, normalizer.key("+491701234567/TYPE=PLMN"))
    }

    @Test
    fun `without country information numbers still match loosely`() {
        val national = AddressKeys.addressKey("0170 1234567", noCountry)
        val international = AddressKeys.addressKey("+491701234567", noCountry)
        assertNotEquals(national, international)
        assertTrue(AddressKeys.sameAddressLoosely(national, international))
    }

    @Test
    fun `different countries with the same subscriber number do not match`() {
        assertFalse(AddressKeys.sameAddressLoosely("+441701234567", "+491701234567"))
        assertFalse(AddressKeys.sameAddressLoosely("1234567", "+491701234567"))
        assertFalse(AddressKeys.sameAddressLoosely("DHL", "dhl"))
    }

    @Test
    fun `participants key is order independent and deduplicated`() {
        val a = AddressKeys.participantsKey(listOf("+491702222222", "+491701111111", "+491701111111"))
        val b = AddressKeys.participantsKey(listOf("+491701111111", "+491702222222"))
        assertEquals(a, b)
        assertEquals(listOf("+491701111111", "+491702222222"), AddressKeys.splitParticipants(a))
    }

    @Test
    fun `group participants compare loosely member by member`() {
        assertTrue(AddressKeys.sameParticipantsLoosely("+491701111111,01702222222", "01701111111,+491702222222"))
        assertFalse(AddressKeys.sameParticipantsLoosely("+491701111111", "+491701111111,+491702222222"))
    }

    @Test
    fun `single recipient of an incoming mms is this device`() {
        val participants = AddressKeys.incomingParticipants("+491701111111", listOf("+491709999999"), ownKeys = emptyList())
        assertEquals(listOf("+491701111111"), participants)
    }

    @Test
    fun `group mms removes own number but keeps the other recipients`() {
        val participants = AddressKeys.incomingParticipants(
            fromKey = "+491701111111",
            recipientKeys = listOf("+491709999999", "+491702222222"),
            ownKeys = listOf("01709999999"),
        )
        assertEquals(listOf("+491701111111", "+491702222222"), participants)
    }

    @Test
    fun `sender is never removed even if it claims to be an own number`() {
        val participants = AddressKeys.incomingParticipants(
            fromKey = "+491709999999",
            recipientKeys = listOf("+491709999999", "+491702222222"),
            ownKeys = listOf("+491709999999"),
        )
        assertEquals(listOf("+491709999999"), participants)
    }
}
