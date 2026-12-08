package com.mastersoft.velocast.ui.navigation

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.mastersoft.velocast.NoOpRecoveryTransferNotifier
import com.mastersoft.velocast.R
import com.mastersoft.velocast.RecoveryTransferNotifier
import com.mastersoft.velocast.client.DeviceStore
import com.mastersoft.velocast.designsystem.theme.VeloCastIcons
import com.mastersoft.velocast.launcher.adb.AdbDirectoryUsage
import com.mastersoft.velocast.launcher.adb.AdbSyncPullResult
import com.mastersoft.velocast.ui.viewmodel.DeviceDataBackupKind
import com.mastersoft.velocast.ui.viewmodel.DeviceDataBackupResult
import com.mastersoft.velocast.ui.viewmodel.ExplorerEntry
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryGateway
import com.mastersoft.velocast.ui.viewmodel.MediaFolderSummary
import com.mastersoft.velocast.ui.viewmodel.OnboardingGateway
import com.mastersoft.velocast.ui.viewmodel.RecoverableFileItem
import com.mastersoft.velocast.ui.viewmodel.ViewerDiagnosticsGateway
import com.mastersoft.velocast.ui.viewmodel.ViewerMirrorGateway
import com.mastersoft.velocast.ui.viewmodel.ViewerPairingGateway
import com.mastersoft.velocast.ui.viewmodel.ViewerPrepareGateway
import com.mastersoft.velocast.ui.viewmodel.ViewerSessionGateway
import com.mastersoft.velocast.ui.viewmodel.ViewerSettingsGateway
import kotlinx.serialization.Serializable

/** Pairing method choices presented inside the Add Old Phone wizard. */
enum class PairingOption {
    QR,
    CODE,
    USB
}

/** Type-safe Compose Navigation destinations for `:app-viewer` (`S13A`, `S13B`). */
@Serializable
data object OnboardingRoute

@Serializable
data object DevicesRoute

@Serializable
data class AddDeviceRoute(val initialOption: String = PairingOption.QR.name)

@Serializable
data class PrepareCheckRoute(val deviceId: String)

@Serializable
data class DeviceDetailsRoute(val deviceId: String)

@Serializable
data class ConnectingRoute(val deviceId: String)

@Serializable
data class ViewerRoute(val deviceId: String)

@Serializable
data class FileRecoveryRoute(val deviceId: String = "")

@Serializable
data object RescueGuideRoute

@Serializable
data object SettingsRoute

@Serializable
data object DiagnosticsRoute

@Serializable
data object PrivacyAndLicencesRoute

/** Top-level destinations hosted in the bottom NavigationBar / NavigationRail. */
enum class TopLevelTab(
    val route: Any,
    @StringRes val labelRes: Int,
    @DrawableRes val iconRes: Int
) {
    Devices(
        route = DevicesRoute,
        labelRes = R.string.nav_tab_devices,
        iconRes = VeloCastIcons.PhoneRescue
    ),
    Rescue(
        route = FileRecoveryRoute(),
        labelRes = R.string.nav_tab_rescue,
        iconRes = R.drawable.ic_rescue
    ),
    Guide(
        route = RescueGuideRoute,
        labelRes = R.string.nav_tab_guide,
        iconRes = VeloCastIcons.Info
    ),
    Settings(
        route = SettingsRoute,
        labelRes = R.string.nav_tab_settings,
        iconRes = R.drawable.ic_settings
    )
}

/** Dependency container injected into [ViewerNavHost] for production and Compose UI tests. */
data class ViewerAppDependencies(
    val deviceStore: DeviceStore,
    val onboardingGateway: OnboardingGateway,
    val sessionGateway: ViewerSessionGateway,
    val pairingGateway: ViewerPairingGateway,
    val prepareGateway: ViewerPrepareGateway,
    val mirrorGateway: ViewerMirrorGateway,
    val settingsGateway: ViewerSettingsGateway,
    val diagnosticsGateway: ViewerDiagnosticsGateway,
    val fileRecoveryGateway: FileRecoveryGateway = NoOpFileRecoveryGateway,
    val recoveryTransferNotifier: RecoveryTransferNotifier = NoOpRecoveryTransferNotifier,
    val appVersion: String = "2.0.0"
)

private object NoOpFileRecoveryGateway : FileRecoveryGateway {
    override suspend fun scanMediaFolders(deviceId: String): List<MediaFolderSummary> = emptyList()

    override suspend fun listDirectory(deviceId: String, remoteDir: String): List<ExplorerEntry> =
        emptyList()

    override suspend fun measureDirectory(deviceId: String, remoteDir: String): AdbDirectoryUsage =
        AdbDirectoryUsage(sizeBytes = 0L, itemCount = 0)

    override suspend fun listFolderFilesRecursive(
        deviceId: String,
        remoteDir: String
    ): List<RecoverableFileItem> = emptyList()

    override suspend fun fetchThumbnail(deviceId: String, item: RecoverableFileItem): ByteArray? =
        null

    override suspend fun fetchFullPreview(deviceId: String, item: RecoverableFileItem): ByteArray? =
        null

    override suspend fun pullFile(
        deviceId: String,
        item: RecoverableFileItem,
        destinationTreeUri: String,
        onProgress: (bytesTransferred: Long, totalBytes: Long) -> Unit
    ): AdbSyncPullResult = error("FileRecoveryGateway not configured")

    override suspend fun exportDeviceBackup(
        deviceId: String,
        kind: DeviceDataBackupKind,
        destinationTreeUri: String
    ): DeviceDataBackupResult = error("FileRecoveryGateway not configured")

    override fun readSavedDestination(): Pair<String, String>? = null

    override fun saveDestination(treeUri: String, displayName: String) = Unit
}
