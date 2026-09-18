package de.ble1st.nachrichten.telephony

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class AttachmentLimitsTest {
    @Test
    fun `missing carrier value falls back to a conservative default`() {
        assertEquals(AttachmentLimits.DEFAULT_MAX_MESSAGE_BYTES, AttachmentLimits.effectiveMaxMessageBytes(0))
        assertEquals(1_048_576, AttachmentLimits.effectiveMaxMessageBytes(1_048_576))
    }

    @Test
    fun `budget is shared between attachments and never negative`() {
        val one = AttachmentLimits.perAttachmentBudget(300_000, 100, 1)
        val two = AttachmentLimits.perAttachmentBudget(300_000, 100, 2)
        assertTrue(one in 290_000 until 300_000)
        assertTrue(two < one / 2 + 1)
        assertEquals(0, AttachmentLimits.perAttachmentBudget(1_000, 5_000, 1))
    }

    @Test
    fun `sample size keeps the longest edge at or above the target`() {
        assertEquals(1, AttachmentLimits.sampleSize(1000, 800, 1024))
        assertEquals(2, AttachmentLimits.sampleSize(4000, 3000, 1600))
        assertEquals(4, AttachmentLimits.sampleSize(4000, 3000, 1000))
    }

    @Test
    fun `bounded read stops as soon as the limit is exceeded`() {
        val data = ByteArray(50_000) { it.toByte() }
        assertArrayEquals(data, AttachmentLimits.readBounded(ByteArrayInputStream(data), 50_000))
        assertNull(AttachmentLimits.readBounded(ByteArrayInputStream(data), 49_999))
    }
}
