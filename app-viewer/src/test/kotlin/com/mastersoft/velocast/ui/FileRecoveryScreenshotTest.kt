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
import com.mastersoft.velocast.ui.viewmodel.RecoverableFileItem
import com.mastersoft.velocast.ui.viewmodel.RecoverableItemUi
import com.mastersoft.velocast.ui.viewmodel.RecoverableMediaKind
import com.mastersoft.velocast.ui.viewmodel.RecoveryDateGroup
import com.mastersoft.velocast.ui.viewmodel.RecoveryDateSectionUi
import com.mastersoft.velocast.ui.viewmodel.RecoveryDeviceOptionUi
import com.mastersoft.velocast.ui.viewmodel.RecoveryProgressUi
import com.mastersoft.velocast.ui.viewmodel.RecoveryTransferPhase
import com.mastersoft.velocast.ui.viewmodel.RescuePreset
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
                        completedFiles = 2,
                        totalFiles = 3,
                        verifiedFiles = 2,
                        activeFileName = "VID-20261207-WA0004.mp4",
                        activeFileBytes = 15_000_000L,
                        activeFileTotalBytes = 24_600_000L,
                        overallBytesTransferred = 16_000_000L,
                        overallTotalBytes = 25_000_000L,
                        bytesPerSecond = 29_400_000L
                    )
                ),
                onAction = {}
            )
        }
    }
}

private fun sampleGalleryState(): FileRecoveryUiState {
    val todayItems = sampleTodayItems()
    val yesterdayItems = sampleYesterdayItems()
    val sections = listOf(
        RecoveryDateSectionUi(RecoveryDateGroup.TODAY, todayItems, allSelectedInGroup = true),
        RecoveryDateSectionUi(
            RecoveryDateGroup.YESTERDAY,
            yesterdayItems,
            allSelectedInGroup = false
        )
    )
    return FileRecoveryUiState(
        deviceId = "dev-1",
        deviceName = "REDMI Note 10 Pro",
        deviceStatus = DeviceStatus.Ready,
        activePreset = RescuePreset.MESSAGING_MEDIA,
        presetTotalBytes = mapOf(RescuePreset.MESSAGING_MEDIA to 2_544_767_795L),
        destinationTreeUri = "content://tree/restore",
        destinationLabel = "Restore",
        items = todayItems + yesterdayItems,
        visibleSections = sections,
        visibleItemCount = 5,
        selectedCount = 3,
        totalSelectedSizeBytes = 26_087_628L
    )
}

private fun sampleTodayItems(): List<RecoverableItemUi> {
    val waRoot = "/sdcard/Android/media/com.whatsapp/WhatsApp/Media"
    return listOf(
        RecoverableItemUi(
            item = RecoverableFileItem(
                remotePath = "$waRoot/WhatsApp Images/IMG-20261207-WA0018.jpg",
                name = "IMG-20261207-WA0018.jpg",
                parentFolder = "WhatsApp Images",
                relativePath = "WhatsApp/Media/WhatsApp Images/IMG-20261207-WA0018.jpg",
                sizeBytes = 109_363L,
                modifiedEpochSeconds = 1_796_640_000L,
                mediaKind = RecoverableMediaKind.IMAGE
            ),
            isSelected = true
        ),
        RecoverableItemUi(
            item = RecoverableFileItem(
                remotePath = "$waRoot/WhatsApp Images/IMG-20261207-WA0012.jpg",
                name = "IMG-20261207-WA0012.jpg",
                parentFolder = "WhatsApp Images",
                relativePath = "WhatsApp/Media/WhatsApp Images/IMG-20261207-WA0012.jpg",
                sizeBytes = 183_296L,
                modifiedEpochSeconds = 1_796_630_000L,
                mediaKind = RecoverableMediaKind.IMAGE
            ),
            isSelected = true
        ),
        RecoverableItemUi(
            item = RecoverableFileItem(
                remotePath = "$waRoot/WhatsApp Video/VID-20261207-WA0004.mp4",
                name = "VID-20261207-WA0004.mp4",
                parentFolder = "WhatsApp Video",
                relativePath = "WhatsApp/Media/WhatsApp Video/VID-20261207-WA0004.mp4",
                sizeBytes = 25_794_969L,
                modifiedEpochSeconds = 1_796_620_000L,
                mediaKind = RecoverableMediaKind.VIDEO,
                durationSeconds = 48L
            ),
            isSelected = true
        )
    )
}

private fun sampleYesterdayItems(): List<RecoverableItemUi> = listOf(
    RecoverableItemUi(
        item = RecoverableFileItem(
            remotePath = "/sdcard/Pictures/Telegram/IMG-20261206-TG0091.png",
            name = "IMG-20261206-TG0091.png",
            parentFolder = "Telegram",
            relativePath = "Telegram/IMG-20261206-TG0091.png",
            sizeBytes = 438_272L,
            modifiedEpochSeconds = 1_796_550_000L,
            mediaKind = RecoverableMediaKind.IMAGE
        ),
        isSelected = false
    ),
    RecoverableItemUi(
        item = RecoverableFileItem(
            remotePath = "/sdcard/Documents/Invoice_Dec_2026.pdf",
            name = "Invoice_Dec_2026.pdf",
            parentFolder = "Documents",
            relativePath = "Documents/Invoice_Dec_2026.pdf",
            sizeBytes = 1_468_006L,
            modifiedEpochSeconds = 1_796_540_000L,
            mediaKind = RecoverableMediaKind.DOCUMENT
        ),
        isSelected = false
    )
)
