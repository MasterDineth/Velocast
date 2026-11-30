package com.mastersoft.velocast.host.boot

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.mastersoft.velocast.host.HostSecretStore
import com.mastersoft.velocast.host.status.HostAppServices
import com.mastersoft.velocast.launcher.root.RootLauncher
import com.mastersoft.velocast.protocol.KeyStoreSecurityException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Pure helper that regenerates `/data/adb/service.d/velocast.sh` when `:app-host` is updated so
 * the boot script stays current (and continues dynamically resolving the APK path via `pm path`).
 */
object RootBootScriptUpdater {
    suspend fun onAppUpdated(
        rootLauncher: RootLauncher,
        port: Int,
        pairingSecretProvider: () -> ByteArray?
    ): Result<Boolean> {
        if (!rootLauncher.bootScripts.isInstalled()) {
            return Result.success(false)
        }
        val secretResult = try {
            pairingSecretProvider()?.let { Result.success(it) }
                ?: Result.failure(
                    IllegalStateException("No pairing secret stored in Keystore on app update")
                )
        } catch (e: KeyStoreSecurityException) {
            Result.failure(
                IllegalStateException("Unable to read Keystore pairing secret on app update", e)
            )
        }
        return secretResult.fold(
            onFailure = { Result.failure(it) },
            onSuccess = { secret ->
                try {
                    rootLauncher.bootScripts.regenerateIfInstalled(
                        port = port,
                        pairingSecretProvider = { secret.copyOf() }
                    )
                } finally {
                    secret.fill(0)
                }
            }
        )
    }
}

/**
 * Receives `MY_PACKAGE_REPLACED` when VeloCast Host updates and regenerates the Magisk
 * `service.d` script if root boot auto-start is enabled.
 */
class PackageReplacedReceiver(private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO) :
    BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val appContext = context.applicationContext
        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + ioDispatcher).launch {
            try {
                val (_, port) = HostAppServices.bootStatusStore(appContext)
                    .loadConfiguredLauncher()
                val rootLauncher = HostAppServices.rootLauncher(appContext)
                RootBootScriptUpdater.onAppUpdated(
                    rootLauncher = rootLauncher,
                    port = port,
                    pairingSecretProvider = {
                        HostSecretStore(appContext).getSecret(HostSecretStore.PAIRING_SECRET_ALIAS)
                    }
                ).onFailure { err ->
                    Log.w(TAG, "Failed regenerating Magisk boot script after app update", err)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private companion object {
        const val TAG = "PackageReplacedReceiver"
    }
}
