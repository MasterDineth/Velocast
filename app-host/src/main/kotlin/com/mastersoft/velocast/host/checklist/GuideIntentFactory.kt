package com.mastersoft.velocast.host.checklist

import android.content.Intent
import android.net.Uri
import android.provider.Settings

/** Logical destinations for system Settings guide intents returned by [ChecklistItem.guide]. */
enum class GuideTarget {
    DEVICE_INFO,
    DEVELOPER_OPTIONS,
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

        GuideTarget.DEVELOPER_OPTIONS -> Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)

        GuideTarget.BATTERY_OPTIMISATION ->
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)

        GuideTarget.APP_NOTIFICATIONS -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)

        GuideTarget.APP_DETAILS -> Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts(PACKAGE_URI_SCHEME, packageName, null)
        )

        GuideTarget.WIFI_SETTINGS -> Intent(Settings.ACTION_WIFI_SETTINGS)

        GuideTarget.NONE -> null
    }?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private companion object {
        const val PACKAGE_URI_SCHEME = "package"
    }
}
