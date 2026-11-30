package com.mastersoft.velocast.launcher.root

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Manages `/data/adb/service.d/velocast.sh` and `/data/adb/velocast/pairing_secret.hex`. */
class RootBootScriptManager internal constructor(
    private val shell: PersistentRootShell,
    private val lifecycleMutex: Mutex
) {
    suspend fun isInstalled(): Boolean = lifecycleMutex.withLock {
        checkBootScriptInstalled(shell)
    }

    suspend fun installOrUpdate(
        port: Int,
        pairingSecretProvider: () -> ByteArray,
        hostPackageName: String = RootPaths.HOST_PACKAGE
    ): Result<Unit> = lifecycleMutex.withLock {
        installBootScriptInternal(shell, port, pairingSecretProvider, hostPackageName)
    }

    suspend fun remove(): Result<Unit> = lifecycleMutex.withLock {
        removeBootScriptInternal(shell)
    }

    suspend fun regenerateIfInstalled(
        port: Int,
        pairingSecretProvider: () -> ByteArray,
        hostPackageName: String = RootPaths.HOST_PACKAGE
    ): Result<Boolean> {
        if (!isInstalled()) {
            return Result.success(false)
        }
        return installOrUpdate(port, pairingSecretProvider, hostPackageName).map { true }
    }
}

private suspend fun checkBootScriptInstalled(shell: PersistentRootShell): Boolean {
    if (!shell.isRootGranted()) return false
    val res = shell.exec(
        listOf(RootMaintenanceCommandBuilder.buildCheckBootScriptExistsCommand())
    )
    return res.isSuccess && res.stdout.any { it.trim() == "PRESENT" }
}

private suspend fun installBootScriptInternal(
    shell: PersistentRootShell,
    port: Int,
    pairingSecretProvider: () -> ByteArray,
    hostPackageName: String
): Result<Unit> = runCatching {
    if (!shell.isRootGranted()) {
        throw RootLauncherException("Root access is required to manage Magisk boot script")
    }
    val secretHex = readValidatedSecretHex(pairingSecretProvider)
    val syncRes = shell.exec(
        listOf(RootMaintenanceCommandBuilder.buildSyncBootSecretCommand(secretHex))
    )
    if (!syncRes.isSuccess) {
        throw RootLauncherException("Failed to sync root boot secret: ${syncRes.combinedOutput}")
    }
    val script = MagiskBootScriptGenerator.generate(
        MagiskBootScriptConfig(port = port, hostPackageName = hostPackageName)
    )
    val installRes = shell.exec(
        listOf(RootMaintenanceCommandBuilder.buildInstallBootScriptCommand(script))
    )
    if (!installRes.isSuccess) {
        throw RootLauncherException(
            "Failed to write Magisk boot script: ${installRes.combinedOutput}"
        )
    }
}

private suspend fun removeBootScriptInternal(shell: PersistentRootShell): Result<Unit> {
    if (!shell.isRootGranted()) {
        return Result.failure(
            RootLauncherException("Root access is required to remove Magisk boot script")
        )
    }
    val res = shell.exec(listOf(RootMaintenanceCommandBuilder.buildRemoveBootScriptCommand()))
    return if (res.isSuccess) {
        Result.success(Unit)
    } else {
        Result.failure(
            RootLauncherException("Failed to remove Magisk boot script: ${res.combinedOutput}")
        )
    }
}
