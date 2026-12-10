package com.mastersoft.velocast.host.checklist

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings

/** Logical destinations for system Settings guide intents returned by [ChecklistItem.guide]. */
enum class GuideTarget {
    DEVICE_INFO,
    DEVELOPER_OPTIONS,
    USB_DEBUGGING,
    WIRELESS_DEBUGGING,
    ADB_AUTH_TIMEOUT,
    STAY_AWAKE,
    BATTERY_OPTIMISATION,
    APP_NOTIFICATIONS,
    APP_DETAILS,
    WIFI_SETTINGS,
    NONE
}

/** Produces Android Settings [Intent] instances for a [GuideTarget]. */
interface GuideIntentFactory {
    fun createIntent(target: GuideTarget): Intent?
}

/** Production [GuideIntentFactory] mapping [GuideTarget] values to system Settings actions. */
class AndroidGuideIntentFactory(private val packageName: String) : GuideIntentFactory {
    override fun createIntent(target: GuideTarget): Intent? = when (target) {
        GuideTarget.DEVICE_INFO -> Intent(Settings.ACTION_DEVICE_INFO_SETTINGS)
            .withHighlightedPreference(PREF_BUILD_NUMBER)

        GuideTarget.DEVELOPER_OPTIONS -> Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)

        GuideTarget.USB_DEBUGGING -> Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
            .withHighlightedPreference(PREF_ENABLE_ADB)

        GuideTarget.WIRELESS_DEBUGGING -> Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
            .withHighlightedPreference(PREF_TOGGLE_ADB_WIRELESS)

        GuideTarget.ADB_AUTH_TIMEOUT -> Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
            .withHighlightedPreference(PREF_ADB_AUTHORIZATION_TIMEOUT)

        GuideTarget.STAY_AWAKE -> Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
            .withHighlightedPreference(PREF_KEEP_SCREEN_ON)

        GuideTarget.BATTERY_OPTIMISATION -> Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts(PACKAGE_URI_SCHEME, packageName, null)
        ).withHighlightedPreference(PREF_BATTERY)

        GuideTarget.APP_NOTIFICATIONS -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)

        GuideTarget.APP_DETAILS -> Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts(PACKAGE_URI_SCHEME, packageName, null)
        )

        GuideTarget.WIFI_SETTINGS -> Intent(Settings.ACTION_WIFI_SETTINGS)

        GuideTarget.NONE -> null
    }?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun Intent.withHighlightedPreference(prefKey: String): Intent = apply {
        putExtra(EXTRA_FRAGMENT_ARG_KEY, prefKey)
        putExtra(
            EXTRA_SHOW_FRAGMENT_ARGS,
            Bundle().apply { putString(EXTRA_FRAGMENT_ARG_KEY, prefKey) }
        )
    }

    private companion object {
        const val PACKAGE_URI_SCHEME = "package"
        const val EXTRA_FRAGMENT_ARG_KEY = ":settings:fragment_args_key"
        const val EXTRA_SHOW_FRAGMENT_ARGS = ":settings:show_fragment_args"
        const val PREF_BUILD_NUMBER = "build_number"
        const val PREF_ENABLE_ADB = "enable_adb"
        const val PREF_TOGGLE_ADB_WIRELESS = "toggle_adb_wireless"
        const val PREF_ADB_AUTHORIZATION_TIMEOUT = "adb_authorization_timeout"
        const val PREF_KEEP_SCREEN_ON = "keep_screen_on"
        const val PREF_BATTERY = "battery"
    }
}
