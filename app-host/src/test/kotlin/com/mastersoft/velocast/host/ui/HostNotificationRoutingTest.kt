package com.mastersoft.velocast.host.ui

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.mastersoft.velocast.host.R
import com.mastersoft.velocast.host.checklist.ChecklistItemId
import com.mastersoft.velocast.host.keepalive.KeepAliveNotificationState
import com.mastersoft.velocast.host.keepalive.KeepAliveNotifications
import com.mastersoft.velocast.host.notification.AndroidRegressionNotifier
import com.mastersoft.velocast.host.ui.navigation.HostNavigationContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HostNotificationRoutingTest {

    @Test
    fun `keep alive notification opens Status for ready and streaming states`() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        val readyStates = listOf(
            KeepAliveNotificationState.CHARGING_READY,
            KeepAliveNotificationState.ACTIVE_STREAMING,
            KeepAliveNotificationState.IDLE_STANDBY
        )
        readyStates.forEach { state ->
            val notification = KeepAliveNotifications.build(context, state)
            val contentIntent = shadowOf(notification.contentIntent).savedIntent
            assertEquals(
                HostNavigationContract.TARGET_STATUS,
                contentIntent.getStringExtra(HostNavigationContract.EXTRA_TARGET_SCREEN)
            )
            assertEquals(2, notification.actions.size)
            assertEquals(
                context.getString(R.string.keepalive_action_open_status),
                notification.actions[0].title.toString()
            )
            val actionIntent = shadowOf(notification.actions[0].actionIntent).savedIntent
            assertEquals(
                HostNavigationContract.TARGET_STATUS,
                actionIntent.getStringExtra(HostNavigationContract.EXTRA_TARGET_SCREEN)
            )
        }
    }

    @Test
    fun `keep alive notification opens Prepare for Needs attention state`() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        val notification = KeepAliveNotifications.build(
            context,
            KeepAliveNotificationState.NEEDS_ATTENTION
        )
        val contentIntent = shadowOf(notification.contentIntent).savedIntent
        assertEquals(
            HostNavigationContract.TARGET_PREPARE,
            contentIntent.getStringExtra(HostNavigationContract.EXTRA_TARGET_SCREEN)
        )
        assertEquals(
            context.getString(R.string.keepalive_action_fix_now),
            notification.actions[0].title.toString()
        )
        val actionIntent = shadowOf(notification.actions[0].actionIntent).savedIntent
        assertEquals(
            HostNavigationContract.TARGET_PREPARE,
            actionIntent.getStringExtra(HostNavigationContract.EXTRA_TARGET_SCREEN)
        )
    }

    @Test
    fun `regression notification creates high importance channel and opens Prepare`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val shadowNm = shadowOf(nm)
        shadowNm.setNotificationsEnabled(true)

        val notifier = AndroidRegressionNotifier(context) { id ->
            when (id) {
                ChecklistItemId.WIRELESS_DEBUGGING ->
                    R.string.checklist_wireless_debugging_title to
                        R.string.checklist_wireless_debugging_reason

                else ->
                    R.string.checklist_dev_options_title to R.string.checklist_dev_options_reason
            }
        }
        notifier.ensureChannel()
        val channel = nm.getNotificationChannel(AndroidRegressionNotifier.CHANNEL_ID)
        assertNotNull(channel)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, channel.importance)

        val launchIntent = HostNavigationContract.createLaunchIntent(
            context = context,
            targetScreen = HostNavigationContract.TARGET_PREPARE,
            focusItemId = ChecklistItemId.WIRELESS_DEBUGGING.storageKey
        )
        val parsed = HostNavigationContract.parseTarget(launchIntent)
        assertNotNull(parsed)
        assertEquals(HostNavigationContract.TARGET_PREPARE, parsed?.screen)
        assertEquals(ChecklistItemId.WIRELESS_DEBUGGING.storageKey, parsed?.focusItemId)
        assertEquals(
            Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP,
            launchIntent.flags
        )
    }
}
