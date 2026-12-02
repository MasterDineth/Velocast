package com.mastersoft.velocast.host.boot

import com.mastersoft.velocast.host.status.HostLaunchMethod
import com.mastersoft.velocast.host.status.ServerProcessState
import com.mastersoft.velocast.host.status.ServerStatusClient
import com.mastersoft.velocast.launcher.root.RootLauncher
import com.mastersoft.velocast.launcher.root.RootLauncherException
import com.mastersoft.velocast.launcher.shizuku.ShizukuBootStatus
import com.mastersoft.velocast.launcher.shizuku.ShizukuLauncher
import com.mastersoft.velocast.protocol.KeyStoreSecurityException
import com.mastersoft.velocast.server.HostServerLaunchConfig

/**
 * Post-boot [BootLauncherStarter] supporting Shizuku (`S09`) and supervised Root (`S10`)
 * alongside the default ADB behavior.
 */
class ShizukuBootLauncherStarter(
    private val serverStatusClient: ServerStatusClient,
    private val shizukuLauncher: ShizukuLauncher,
    private val pairingSecretProvider: () -> ByteArray?,
    private val waitTimeoutMs: Long = ShizukuLauncher.DEFAULT_BOOT_WAIT_TIMEOUT_MS,
    private val initialBackoffMs: Long = ShizukuLauncher.DEFAULT_BOOT_INITIAL_BACKOFF_MS,
    private val maxBackoffMs: Long = ShizukuLauncher.DEFAULT_BOOT_MAX_BACKOFF_MS,
    private val rootLauncher: RootLauncher? = null
) : BootLauncherStarter {

    private val defaultStarter = DefaultBootLauncherStarter(serverStatusClient)

    override suspend fun startLauncher(
        method: HostLaunchMethod,
        port: Int
    ): Pair<LauncherBootResult, String> = when (method) {
        HostLaunchMethod.SHIZUKU -> startShizukuAfterBoot(port)
        HostLaunchMethod.ROOT -> startRootAfterBoot(port)
        else -> defaultStarter.startLauncher(method, port)
    }

    private suspend fun startRootAfterBoot(port: Int): Pair<LauncherBootResult, String> {
        val currentStatus = serverStatusClient.queryStatus(port)
        val launcher = rootLauncher
        return when {
            currentStatus is ServerProcessState.Running ->
                LauncherBootResult.STARTED to
                    "Root server already running on port ${currentStatus.port}."

            launcher == null -> defaultStarter.startLauncher(HostLaunchMethod.ROOT, port)

            else -> launchRootWithSecret(launcher, port)
        }
    }

    private suspend fun launchRootWithSecret(
        launcher: RootLauncher,
        port: Int
    ): Pair<LauncherBootResult, String> {
        val secretResult: Pair<ByteArray?, String?> = try {
            pairingSecretProvider() to null
        } catch (e: KeyStoreSecurityException) {
            null to "Unable to read Host Keystore pairing secret after boot: ${e.message}"
        }
        val secret = secretResult.first
        val readError = secretResult.second
        return when {
            readError != null -> LauncherBootResult.FAILED to readError

            secret == null ->
                LauncherBootResult.FAILED to
                    "No pairing secret stored; pair and run Prepare from the viewer first."

            else -> try {
                val endpoint = launcher.start(
                    config = HostServerLaunchConfig(port = port),
                    pairingSecretProvider = { secret.copyOf() }
                )
                LauncherBootResult.STARTED to
                    "Started supervised root server on port ${endpoint.port}."
            } catch (e: RootLauncherException) {
                LauncherBootResult.FAILED to (e.message ?: "Root server boot start failed")
            } finally {
                secret.fill(0)
            }
        }
    }

    private suspend fun startShizukuAfterBoot(port: Int): Pair<LauncherBootResult, String> {
        val currentStatus = serverStatusClient.queryStatus(port)
        return if (currentStatus is ServerProcessState.Running) {
            LauncherBootResult.STARTED to
                "Shizuku server already running on port ${currentStatus.port}."
        } else {
            readSecretAndRunBootWait(port)
        }
    }

    private suspend fun readSecretAndRunBootWait(port: Int): Pair<LauncherBootResult, String> {
        val secretResult: Pair<ByteArray?, String?> = try {
            pairingSecretProvider() to null
        } catch (e: KeyStoreSecurityException) {
            null to "Unable to read Host Keystore pairing secret after boot: ${e.message}"
        }
        val secret = secretResult.first
        val readError = secretResult.second
        return when {
            readError != null -> LauncherBootResult.FAILED to readError

            secret == null ->
                LauncherBootResult.FAILED to
                    "No pairing secret stored; pair and run Prepare from the viewer first."

            else -> runShizukuBootWait(port, secret)
        }
    }

    private suspend fun runShizukuBootWait(
        port: Int,
        secret: ByteArray
    ): Pair<LauncherBootResult, String> = try {
        val outcome = shizukuLauncher.waitForBinderAndStart(
            config = HostServerLaunchConfig(port = port),
            pairingSecretProvider = { secret.copyOf() },
            timeoutMs = waitTimeoutMs,
            initialBackoffMs = initialBackoffMs,
            maxBackoffMs = maxBackoffMs
        )
        val result = when (outcome.status) {
            ShizukuBootStatus.STARTED -> LauncherBootResult.STARTED

            ShizukuBootStatus.NOT_INSTALLED,
            ShizukuBootStatus.PERMISSION_NEEDED,
            ShizukuBootStatus.TIMED_OUT,
            ShizukuBootStatus.START_FAILED -> LauncherBootResult.FAILED
        }
        result to outcome.detail
    } finally {
        secret.fill(0)
    }
}
