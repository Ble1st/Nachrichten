package de.ble1st.nachrichten.launch

import de.ble1st.nachrichten.launch.ThreadLaunchPolicy.Decision
import org.junit.Assert.assertEquals
import org.junit.Test

class ThreadLaunchPolicyTest {
    @Test
    fun `Thread-ID ueber den Alias wird angenommen`() {
        assertEquals(Decision.Accept(42L), ThreadLaunchPolicy.decide(ThreadLaunchPolicy.OPEN_THREAD_ALIAS, 42L))
    }

    @Test
    fun `Thread-ID ueber die exportierte MainActivity wird verworfen`() {
        val decision = ThreadLaunchPolicy.decide("de.ble1st.nachrichten.MainActivity", 1L)
        assertEquals(Decision.Rejected("de.ble1st.nachrichten.MainActivity"), decision)
    }

    @Test
    fun `Thread-ID ohne Komponente (impliziter Intent) wird verworfen`() {
        assertEquals(Decision.Rejected(null), ThreadLaunchPolicy.decide(null, 7L))
    }

    @Test
    fun `fremder Klassenname mit gleichem Suffix wird verworfen`() {
        val decision = ThreadLaunchPolicy.decide("com.evil.de.ble1st.nachrichten.OpenThreadAlias", 7L)
        assertEquals(Decision.Rejected("com.evil.de.ble1st.nachrichten.OpenThreadAlias"), decision)
    }

    @Test
    fun `ohne oder mit negativem Extra gibt es keinen Thread-Auftrag`() {
        assertEquals(Decision.NoThread, ThreadLaunchPolicy.decide(ThreadLaunchPolicy.OPEN_THREAD_ALIAS, null))
        assertEquals(Decision.NoThread, ThreadLaunchPolicy.decide("de.ble1st.nachrichten.MainActivity", -1L))
    }
}
