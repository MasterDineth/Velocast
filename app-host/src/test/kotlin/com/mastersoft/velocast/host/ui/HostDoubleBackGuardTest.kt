@file:Suppress("MagicNumber")

package com.mastersoft.velocast.host.ui

import com.mastersoft.velocast.host.ui.navigation.HOST_DOUBLE_BACK_EXIT_WINDOW_MS
import com.mastersoft.velocast.host.ui.navigation.HostDoubleBackGuard
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HostDoubleBackGuardTest {

    @Test
    fun `first press returns false and second press within window returns true`() {
        var now = 1_000L
        val guard = HostDoubleBackGuard(nowMs = { now })

        assertFalse(guard.onBackPressed())
        now += HOST_DOUBLE_BACK_EXIT_WINDOW_MS
        assertTrue(guard.onBackPressed())
        assertFalse(guard.onBackPressed())
    }

    @Test
    fun `second press after window expires returns false`() {
        var now = 1_000L
        val guard = HostDoubleBackGuard(nowMs = { now })

        assertFalse(guard.onBackPressed())
        now += HOST_DOUBLE_BACK_EXIT_WINDOW_MS + 1L
        assertFalse(guard.onBackPressed())
        now += 500L
        assertTrue(guard.onBackPressed())
    }
}
