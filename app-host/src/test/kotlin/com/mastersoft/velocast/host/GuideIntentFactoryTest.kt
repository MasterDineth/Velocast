package com.mastersoft.velocast.host

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import com.mastersoft.velocast.host.checklist.AndroidGuideIntentFactory
import com.mastersoft.velocast.host.checklist.GuideTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GuideIntentFactoryTest {
    private val packageName = "com.mastersoft.velocast.host"
    private val factory = AndroidGuideIntentFactory(packageName)

    @Test
    fun `developer options targets include Settings preference highlight extras`() {
        val expectedKeys = mapOf(
            GuideTarget.USB_DEBUGGING to "enable_adb",
            GuideTarget.WIRELESS_DEBUGGING to "toggle_adb_wireless",
            GuideTarget.ADB_AUTH_TIMEOUT to "adb_authorization_timeout",
            GuideTarget.STAY_AWAKE to "keep_screen_on"
        )

        for ((target, key) in expectedKeys) {
            val intent = requireNotNull(factory.createIntent(target))
            assertEquals(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS, intent.action)
            assertHighlightExtra(intent, key)
            assertTrue((intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)
        }
    }

    @Test
    fun `device info target highlights build_number`() {
        val intent = requireNotNull(factory.createIntent(GuideTarget.DEVICE_INFO))
        assertEquals(Settings.ACTION_DEVICE_INFO_SETTINGS, intent.action)
        assertHighlightExtra(intent, "build_number")
    }

    @Test
    fun `battery optimisation target opens app details with battery highlight`() {
        val intent = requireNotNull(factory.createIntent(GuideTarget.BATTERY_OPTIMISATION))
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, intent.action)
        assertEquals("package:$packageName", intent.dataString)
        assertHighlightExtra(intent, "battery")
    }

    @Test
    fun `app notifications app details wifi and none targets preserve expected intents`() {
        val notif = requireNotNull(factory.createIntent(GuideTarget.APP_NOTIFICATIONS))
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, notif.action)
        assertEquals(packageName, notif.getStringExtra(Settings.EXTRA_APP_PACKAGE))

        val details = requireNotNull(factory.createIntent(GuideTarget.APP_DETAILS))
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, details.action)
        assertEquals("package:$packageName", details.dataString)

        val wifi = requireNotNull(factory.createIntent(GuideTarget.WIFI_SETTINGS))
        assertEquals(Settings.ACTION_WIFI_SETTINGS, wifi.action)

        val devFallback = requireNotNull(factory.createIntent(GuideTarget.DEVELOPER_OPTIONS))
        assertEquals(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS, devFallback.action)
        assertNull(devFallback.getStringExtra(EXTRA_FRAGMENT_ARG_KEY))

        assertNull(factory.createIntent(GuideTarget.NONE))
    }

    private fun assertHighlightExtra(intent: Intent, expectedKey: String) {
        assertEquals(expectedKey, intent.getStringExtra(EXTRA_FRAGMENT_ARG_KEY))
        @Suppress("DEPRECATION")
        val args: Bundle? = intent.getBundleExtra(EXTRA_SHOW_FRAGMENT_ARGS)
        assertNotNull(args)
        assertEquals(expectedKey, args?.getString(EXTRA_FRAGMENT_ARG_KEY))
    }

    private companion object {
        const val EXTRA_FRAGMENT_ARG_KEY = ":settings:fragment_args_key"
        const val EXTRA_SHOW_FRAGMENT_ARGS = ":settings:show_fragment_args"
    }
}
