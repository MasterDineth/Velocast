package com.mastersoft.velocast.host.checklist

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import java.io.File
import java.io.IOException
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Locale

/** Result of reading a system setting from `Settings.Global`. */
sealed interface SettingReadResult<out T> {
    data class Found<T>(val value: T) : SettingReadResult<T>

    data object NotSet : SettingReadResult<Nothing>

    data object Unreadable : SettingReadResult<Nothing>
}

/** Current battery level and charging status snapshot. */
data class BatterySnapshot(val levelPercent: Int?, val isCharging: Boolean)

/** Current Wi-Fi connectivity and IPv4 address snapshot. */
data class WifiSnapshot(val isConnected: Boolean?, val ipv4Address: String?)

/** Detected optional privileged launcher availability on the device (checked without spawning `su`). */
enum class OptionalLauncherAvailability {
    SHIZUKU,
    ROOT,
    BOTH,
    NONE,
    UNKNOWN
}

/**
 * Abstraction over system settings, permissions, connectivity, battery, and optional launcher
 * checks so [ChecklistEngine] can be unit-tested on the JVM with a fake reader.
 */
interface SettingsReader {
    fun readGlobalInt(name: String): SettingReadResult<Int>

    fun readGlobalLong(name: String): SettingReadResult<Long>

    fun writeGlobalInt(name: String, value: Int): Boolean

    fun writeGlobalLong(name: String, value: Long): Boolean

    fun hasWriteSecureSettings(): Boolean?

    fun isIgnoringBatteryOptimizations(): Boolean?

    fun areNotificationsEnabled(): Boolean?

    fun isBootReceiverReady(): Boolean?

    fun readWifiState(): WifiSnapshot

    fun readBatteryState(): BatterySnapshot?

    fun readOptionalLauncherAvailability(): OptionalLauncherAvailability
}

/** Production [SettingsReader] backed by Android system services with zero shell spawns. */
class AndroidSettingsReader(context: Context) : SettingsReader {
    private val appContext = context.applicationContext

    override fun readGlobalInt(name: String): SettingReadResult<Int> = try {
        val raw = Settings.Global.getString(appContext.contentResolver, name)
        when {
            raw == null -> SettingReadResult.NotSet

            else -> raw.trim().toIntOrNull()?.let { SettingReadResult.Found(it) }
                ?: SettingReadResult.Unreadable
        }
    } catch (e: SecurityException) {
        Log.w(TAG, "Unable to read global int setting: $name", e)
        SettingReadResult.Unreadable
    }

    override fun readGlobalLong(name: String): SettingReadResult<Long> = try {
        val raw = Settings.Global.getString(appContext.contentResolver, name)
        when {
            raw == null -> SettingReadResult.NotSet

            else -> raw.trim().toLongOrNull()?.let { SettingReadResult.Found(it) }
                ?: SettingReadResult.Unreadable
        }
    } catch (e: SecurityException) {
        Log.w(TAG, "Unable to read global long setting: $name", e)
        SettingReadResult.Unreadable
    }

    override fun writeGlobalInt(name: String, value: Int): Boolean = try {
        Settings.Global.putInt(appContext.contentResolver, name, value)
    } catch (e: SecurityException) {
        Log.w(TAG, "SecurityException writing global int setting: $name", e)
        false
    } catch (e: IllegalArgumentException) {
        Log.w(TAG, "IllegalArgumentException writing global int setting: $name", e)
        false
    }

    override fun writeGlobalLong(name: String, value: Long): Boolean = try {
        Settings.Global.putLong(appContext.contentResolver, name, value)
    } catch (e: SecurityException) {
        Log.w(TAG, "SecurityException writing global long setting: $name", e)
        false
    } catch (e: IllegalArgumentException) {
        Log.w(TAG, "IllegalArgumentException writing global long setting: $name", e)
        false
    }

    override fun hasWriteSecureSettings(): Boolean? = try {
        ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.WRITE_SECURE_SETTINGS
        ) == PackageManager.PERMISSION_GRANTED
    } catch (e: SecurityException) {
        Log.w(TAG, "Unable to check WRITE_SECURE_SETTINGS permission", e)
        null
    }

    override fun isIgnoringBatteryOptimizations(): Boolean? = try {
        val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
        powerManager?.isIgnoringBatteryOptimizations(appContext.packageName)
    } catch (e: SecurityException) {
        Log.w(TAG, "Unable to query battery optimization exemption", e)
        null
    }

    override fun areNotificationsEnabled(): Boolean? = try {
        NotificationManagerCompat.from(appContext).areNotificationsEnabled()
    } catch (e: SecurityException) {
        Log.w(TAG, "Unable to query notification status", e)
        null
    }

    override fun isBootReceiverReady(): Boolean? = try {
        val pm = appContext.packageManager
        val intent = Intent(Intent.ACTION_BOOT_COMPLETED).setPackage(appContext.packageName)

        @Suppress("DEPRECATION")
        val receivers = pm.queryBroadcastReceivers(intent, PackageManager.MATCH_DISABLED_COMPONENTS)
        receivers.any { info ->
            val activityInfo = info.activityInfo ?: return@any false
            val component = android.content.ComponentName(
                activityInfo.packageName,
                activityInfo.name
            )
            when (pm.getComponentEnabledSetting(component)) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
                PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> activityInfo.enabled
                else -> false
            }
        }
    } catch (e: SecurityException) {
        Log.w(TAG, "Unable to query boot receiver status", e)
        null
    }

    override fun readWifiState(): WifiSnapshot = WifiSnapshot(
        isConnected = AndroidSystemQueries.isWifiConnected(appContext),
        ipv4Address = AndroidSystemQueries.findWifiIp(appContext)
    )

    override fun readBatteryState(): BatterySnapshot? = try {
        val batteryIntent = appContext.registerReceiver(
            null,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        )
        if (batteryIntent == null) {
            null
        } else {
            val level = batteryIntent.getIntExtra(BatteryManager.EXTRA_LEVEL, MISSING_INT)
            val scale = batteryIntent.getIntExtra(BatteryManager.EXTRA_SCALE, MISSING_INT)
            val percent = if (level >= 0 && scale > 0) {
                (level * PERCENT_MAX) / scale
            } else {
                null
            }
            val plugged = batteryIntent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
            val status = batteryIntent.getIntExtra(
                BatteryManager.EXTRA_STATUS,
                BatteryManager.BATTERY_STATUS_UNKNOWN
            )
            val charging = plugged != 0 ||
                status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
            BatterySnapshot(levelPercent = percent, isCharging = charging)
        }
    } catch (e: SecurityException) {
        Log.w(TAG, "Unable to read battery state", e)
        null
    }

    override fun readOptionalLauncherAvailability(): OptionalLauncherAvailability {
        val hasShizuku = AndroidSystemQueries.isPackageInstalled(appContext, SHIZUKU_PACKAGE)
        val hasRoot = ROOT_INDICATOR_PATHS.any { path ->
            try {
                File(path).exists()
            } catch (e: SecurityException) {
                Log.d(TAG, "Stat denied for $path", e)
                false
            }
        }
        return when {
            hasShizuku && hasRoot -> OptionalLauncherAvailability.BOTH
            hasShizuku -> OptionalLauncherAvailability.SHIZUKU
            hasRoot -> OptionalLauncherAvailability.ROOT
            else -> OptionalLauncherAvailability.NONE
        }
    }

    companion object {
        private const val TAG = "AndroidSettingsReader"
        private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        private const val MISSING_INT = -1
        private const val PERCENT_MAX = 100
        private val ROOT_INDICATOR_PATHS = listOf(
            "/system/bin/su",
            "/system/xbin/su",
            "/sbin/su",
            "/data/adb/magisk",
            "/data/adb/ksu",
            "/data/adb/ap"
        )
    }
}

private object AndroidSystemQueries {
    private const val TAG = "AndroidSystemQueries"
    private const val WLAN_PREFIX = "wlan"
    private const val WIFI_PREFIX = "wifi"
    private val IGNORED_INTERFACE_PREFIXES = listOf(
        "rmnet",
        "ccmni",
        "tun",
        "tap",
        "dummy",
        "p2p"
    )

    fun isWifiConnected(appContext: Context): Boolean? {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return null
        return try {
            @Suppress("DEPRECATION")
            cm.allNetworks.any { network ->
                cm.getNetworkCapabilities(network)
                    ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "ConnectivityManager Wi-Fi check denied", e)
            null
        } catch (e: IllegalStateException) {
            Log.w(TAG, "ConnectivityManager Wi-Fi check failed", e)
            null
        }
    }

    fun findWifiIp(appContext: Context): String? =
        findWifiIpFromConnectivityManager(appContext) ?: findWifiIpFromNetworkInterfaces()

    fun isPackageInstalled(appContext: Context, packageName: String): Boolean = try {
        @Suppress("DEPRECATION")
        appContext.packageManager.getPackageInfo(packageName, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    } catch (e: SecurityException) {
        Log.w(TAG, "Unable to inspect package $packageName", e)
        false
    }

    private fun findWifiIpFromConnectivityManager(appContext: Context): String? {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return null
        return try {
            @Suppress("DEPRECATION")
            cm.allNetworks.firstNotNullOfOrNull { network ->
                val caps = cm.getNetworkCapabilities(network)
                if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true) {
                    null
                } else {
                    cm.getLinkProperties(network)?.linkAddresses
                        ?.map { it.address }
                        ?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
                        ?.hostAddress
                }
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "ConnectivityManager IP query denied", e)
            null
        } catch (e: IllegalStateException) {
            Log.w(TAG, "ConnectivityManager IP query failed", e)
            null
        }
    }

    private fun findWifiIpFromNetworkInterfaces(): String? = try {
        val activeCandidates = NetworkInterface.getNetworkInterfaces()
            ?.toList()
            .orEmpty()
            .asSequence()
            .filter { it.isUp && !it.isLoopback }
            .mapNotNull { nif ->
                val name = nif.name.lowercase(Locale.ROOT)
                if (IGNORED_INTERFACE_PREFIXES.any { name.startsWith(it) }) {
                    null
                } else {
                    firstNonLoopbackIpv4(nif)?.let { ip -> name to ip }
                }
            }
            .toList()

        activeCandidates.firstOrNull { (name, _) ->
            name.startsWith(WLAN_PREFIX) || name.startsWith(WIFI_PREFIX)
        }?.second ?: activeCandidates.firstOrNull { (_, ip) ->
            isPrivateLanIpv4(ip)
        }?.second
    } catch (e: IOException) {
        Log.w(TAG, "NetworkInterface enumeration failed", e)
        null
    } catch (e: SecurityException) {
        Log.w(TAG, "NetworkInterface enumeration denied", e)
        null
    }

    private fun firstNonLoopbackIpv4(nif: NetworkInterface): String? = nif.inetAddresses
        .toList()
        .firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
        ?.hostAddress

    private fun isPrivateLanIpv4(ip: String): Boolean =
        ip.startsWith("192.168.") || ip.startsWith("10.")
}
