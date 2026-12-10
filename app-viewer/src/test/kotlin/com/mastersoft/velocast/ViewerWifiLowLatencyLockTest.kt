package com.mastersoft.velocast

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ViewerWifiLowLatencyLockTest {
    @Test
    fun `holds lock while streaming or file recovery is active and releases when both stop`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val wifiLock = ViewerWifiLowLatencyLock(context)

        assertFalse(wifiLock.isHeld)

        wifiLock.setFileRecoveryActive(true)
        assertTrue(wifiLock.isHeld)

        wifiLock.setStreamingActive(true)
        assertTrue(wifiLock.isHeld)

        // Ending streaming alone must keep the lock held while Files is still open.
        wifiLock.setStreamingActive(false)
        assertTrue(wifiLock.isHeld)

        // Exiting Files releases the lock immediately once both flags are false.
        wifiLock.setFileRecoveryActive(false)
        assertFalse(wifiLock.isHeld)

        // Streaming alone acquires and releases independently.
        wifiLock.setStreamingActive(true)
        assertTrue(wifiLock.isHeld)
        wifiLock.setStreamingActive(false)
        assertFalse(wifiLock.isHeld)
    }
}
