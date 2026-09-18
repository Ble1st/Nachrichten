package de.ble1st.nachrichten.data

import org.junit.Assert.assertEquals
import org.junit.Test

class SmsPartOutcomesTest {
    @Test
    fun `stays pending until every part has reported`() {
        assertEquals(PartsOutcome.PENDING, SmsPartOutcomes.evaluate(3, mapOf(0 to true, 2 to true)))
    }

    @Test
    fun `succeeds only when all parts succeeded`() {
        assertEquals(PartsOutcome.SUCCEEDED, SmsPartOutcomes.evaluate(3, mapOf(0 to true, 1 to true, 2 to true)))
    }

    @Test
    fun `one failed part fails the whole message but only after all reported`() {
        assertEquals(PartsOutcome.PENDING, SmsPartOutcomes.evaluate(3, mapOf(1 to false)))
        assertEquals(PartsOutcome.FAILED, SmsPartOutcomes.evaluate(3, mapOf(0 to true, 1 to false, 2 to true)))
    }

    @Test
    fun `reports for unknown part indices are ignored`() {
        assertEquals(PartsOutcome.PENDING, SmsPartOutcomes.evaluate(2, mapOf(0 to true, 5 to true)))
        assertEquals(PartsOutcome.SUCCEEDED, SmsPartOutcomes.evaluate(1, mapOf(0 to true, 7 to false)))
    }

    @Test
    fun `gsm tp-status is classified per 3GPP 23 040`() {
        assertEquals(DeliveryReportResult.DELIVERED, SmsPartOutcomes.classifyDeliveryStatus("3gpp", 0x00))
        assertEquals(DeliveryReportResult.PENDING, SmsPartOutcomes.classifyDeliveryStatus("3gpp", 0x20))
        assertEquals(DeliveryReportResult.FAILED, SmsPartOutcomes.classifyDeliveryStatus("3gpp", 0x41))
    }

    @Test
    fun `cdma error class is taken from the upper word`() {
        assertEquals(DeliveryReportResult.DELIVERED, SmsPartOutcomes.classifyDeliveryStatus("3gpp2", 0))
        assertEquals(DeliveryReportResult.PENDING, SmsPartOutcomes.classifyDeliveryStatus("3gpp2", 2 shl 16))
        assertEquals(DeliveryReportResult.FAILED, SmsPartOutcomes.classifyDeliveryStatus("3gpp2", 3 shl 16))
    }
}
