package de.ble1st.nachrichten.data.db

import de.ble1st.nachrichten.data.address.AddressNormalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThreadRekeyPlannerTest {
    private val key: (String) -> String = AddressNormalizer { number ->
        when {
            number.startsWith("+") -> number
            number.startsWith("0") -> "+49" + number.drop(1)
            else -> null
        }
    }::key

    private fun ThreadRekeyPlan.threadOf(messageId: Long): PlannedThread = threads[messageTargets.getValue(messageId)]

    @Test
    fun `merged empty-key thread is split by the stored sender of each message`() {
        val threads = listOf(RekeyThread(1, "", "DHL", unreadCount = 3))
        val messages = listOf(
            RekeyMessage(10, 1, "DHL"),
            RekeyMessage(11, 1, "PayPal"),
            RekeyMessage(12, 1, "DHL"),
        )

        val plan = ThreadRekeyPlanner.plan(threads, messages, key)

        assertEquals("DHL", plan.threadOf(10).participants)
        assertEquals("PayPal", plan.threadOf(11).participants)
        assertEquals(plan.messageTargets[10], plan.messageTargets[12])
        assertEquals(setOf(1L), plan.deleteThreadIds)
    }

    @Test
    fun `national and international duplicates are merged into the oldest thread`() {
        val threads = listOf(
            RekeyThread(1, "01701234567", "Anna", unreadCount = 1),
            RekeyThread(2, "+491701234567", "Anna", unreadCount = 2),
        )
        val messages = listOf(RekeyMessage(10, 1, "01701234567"), RekeyMessage(11, 2, "+491701234567"))

        val plan = ThreadRekeyPlanner.plan(threads, messages, key)

        val merged = plan.threadOf(10)
        assertEquals(merged, plan.threadOf(11))
        assertEquals(1L, merged.existingId)
        assertEquals("+491701234567", merged.participants)
        assertEquals(3, merged.unreadCount)
        assertEquals(setOf(2L), plan.deleteThreadIds)
    }

    @Test
    fun `messages without any usable address stay in their legacy thread`() {
        val threads = listOf(RekeyThread(1, "", "Unbekannt", unreadCount = 0))
        val messages = listOf(RekeyMessage(10, 1, ""), RekeyMessage(11, 1, "DHL"))

        val plan = ThreadRekeyPlanner.plan(threads, messages, key)

        assertEquals(1L, plan.threadOf(10).existingId)
        assertEquals("", plan.threadOf(10).participants)
        assertEquals("DHL", plan.threadOf(11).participants)
        assertTrue(plan.deleteThreadIds.isEmpty())
    }

    @Test
    fun `pending mms placeholder threads are left untouched`() {
        val threads = listOf(RekeyThread(1, "pending:http://mmsc/1", "", unreadCount = 0))
        val messages = listOf(RekeyMessage(10, 1, ""))

        val plan = ThreadRekeyPlanner.plan(threads, messages, key)

        assertTrue(plan.threads.isEmpty())
        assertTrue(plan.messageTargets.isEmpty())
        assertTrue(plan.deleteThreadIds.isEmpty())
    }
}
