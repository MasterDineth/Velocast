@file:Suppress("MagicNumber")

package com.mastersoft.velocast.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.mastersoft.velocast.client.LaunchMethod
import com.mastersoft.velocast.designsystem.components.DeviceStatus
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.ui.screens.DevicePickerSheetContent
import com.mastersoft.velocast.ui.screens.FileRecoveryContent
import com.mastersoft.velocast.ui.screens.LiveTransferSheetContent
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryUiState
import com.mastersoft.velocast.ui.viewmodel.MediaFolderSummary
import com.mastersoft.velocast.ui.viewmodel.MediaFolderUi
import com.mastersoft.velocast.ui.viewmodel.RecoverableFileItem
import com.mastersoft.velocast.ui.viewmodel.RecoverableMediaKind
import com.mastersoft.velocast.ui.viewmodel.RecoveryDeviceOptionUi
import com.mastersoft.velocast.ui.viewmodel.RecoveryProgressUi
import com.mastersoft.velocast.ui.viewmodel.RecoveryTransferPhase
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class FileRecoveryScreenshotTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun captureScreen(name: String, content: @Composable () -> Unit) {
        composeRule.setContent {
            VeloCastTheme(darkTheme = false, reduceMotion = true) {
                Surface(modifier = Modifier.size(412.dp, 915.dp)) {
                    Box { content() }
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage(filePath = "src/test/snapshots/$name.png")
    }

    @Test
    fun fileRecoveryGalleryScreenshot() {
        captureScreen("FileRecovery_gallery") {
            FileRecoveryContent(
                state = sampleGalleryState(),
                onAction = {},
                onThumbnailRequested = {}
            )
        }
    }

    @Test
    fun fileRecoveryDevicePickerScreenshot() {
        captureScreen("FileRecovery_device_picker") {
            DevicePickerSheetContent(
                devices = listOf(
                    RecoveryDeviceOptionUi(
                        id = "dev-1",
                        displayName = "REDMI Note 10 Pro",
                        modelName = "M2101K6G",
                        method = LaunchMethod.ADB_WIFI,
                        status = DeviceStatus.Ready,
                        isSelected = true
                    ),
                    RecoveryDeviceOptionUi(
                        id = "dev-2",
                        displayName = "Pixel 7a (Cracked)",
                        modelName = "GWKK3",
                        method = LaunchMethod.ADB_USB,
                        status = DeviceStatus.Ready,
                        isSelected = false
                    ),
                    RecoveryDeviceOptionUi(
                        id = "dev-3",
                        displayName = "Galaxy S21 FE",
                        modelName = "SM-G990E",
                        method = LaunchMethod.ADB_WIFI,
                        status = DeviceStatus.Offline,
                        isSelected = false
                    )
                ),
                onSelectDevice = {}
            )
        }
    }

    @Test
    fun fileRecoveryTransferSheetScreenshot() {
        captureScreen("FileRecovery_transfer_sheet") {
            LiveTransferSheetContent(
                state = sampleGalleryState().copy(
                    transferPhase = RecoveryTransferPhase.TRANSFERRING,
                    progress = RecoveryProgressUi(
                        completedFiles = 74,
                        totalFiles = 120,
                        verifiedFiles = 74,
                        activeFileName = "VID-20261207-WA0004.mp4",
                        activeFileBytes = 15_000_000L,
                        activeFileTotalBytes = 24_600_000L,
                        overallBytesTransferred = 620_000_000L,
                        overallTotalBytes = 1_000_000_000L,
                        bytesPerSecond = 27_000_000L,
                        estimatedSecondsRemaining = 14L
                    )
                ),
                onAction = {}
            )
        }
    }
}

private fun sampleGalleryState(): FileRecoveryUiState {
    val folders = sampleFolders()
    return FileRecoveryUiState(
        deviceId = "dev-1",
        deviceName = "REDMI Note 10 Pro",
        deviceStatus = DeviceStatus.Ready,
        hasLoadedMedia = true,
        destinationTreeUri = "content://tree/restore",
        destinationLabel = "Restore",
        mediaFolders = folders,
        totalMediaItemCount = folders.sumOf { it.summary.itemCount },
        totalMediaBytes = folders.sumOf { it.summary.totalBytes },
        selectedFolderCount = 1,
        selectedFolderItemCount = folders[1].summary.itemCount,
        selectedFolderBytes = folders[1].summary.totalBytes
    )
}

private fun sampleFolders(): List<MediaFolderUi> {
    val waRoot = "/sdcard/Android/media/com.whatsapp/WhatsApp/Media"
    return listOf(
        sampleFolderUi(
            name = "Camera",
            folderPath = "/sdcard/DCIM/Camera",
            coverPath = "/sdcard/DCIM/Camera/PXL_20261208_101502.jpg",
            count = 1_120,
            bytes = 6_893_422_592L,
            mtime = 1_796_640_000L,
            selected = false
        ),
        sampleFolderUi(
            name = "WhatsApp Images",
            folderPath = "$waRoot/WhatsApp Images",
            coverPath = "$waRoot/WhatsApp Images/IMG-20261208-WA0018.jpg",
            count = 3_420,
            bytes = 1_589_137_899L,
            mtime = 1_796_635_000L,
            selected = true
        ),
        sampleFolderUi(
            name = "Telegram",
            folderPath = "/sdcard/Pictures/Telegram",
            coverPath = "/sdcard/Pictures/Telegram/IMG-20261206-TG0091.png",
            count = 884,
            bytes = 463_470_592L,
            mtime = 1_796_550_000L,
            selected = false
        )
    )
}

private fun sampleFolderUi(
    name: String,
    folderPath: String,
    coverPath: String,
    count: Int,
    bytes: Long,
    mtime: Long,
    selected: Boolean
): MediaFolderUi {
    val cover = RecoverableFileItem(
        remotePath = coverPath,
        name = coverPath.substringAfterLast('/'),
        parentFolder = name,
        relativePath = coverPath.removePrefix("/sdcard/"),
        sizeBytes = 500_000L,
        modifiedEpochSeconds = mtime,
        mediaKind = RecoverableMediaKind.IMAGE
    )
    return MediaFolderUi(
        summary = MediaFolderSummary(name, folderPath, count, bytes, mtime, cover),
        isSelected = selected
    )
}
