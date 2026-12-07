@file:Suppress("MagicNumber", "TooManyFunctions")

package com.mastersoft.velocast.ui

import com.mastersoft.velocast.FeatureFlags
import com.mastersoft.velocast.client.InMemoryDeviceStore
import com.mastersoft.velocast.designsystem.components.LogLevel
import com.mastersoft.velocast.launcher.adb.AdbClientException
import com.mastersoft.velocast.launcher.adb.AdbFailure
import com.mastersoft.velocast.launcher.adb.AdbSyncPullResult
import com.mastersoft.velocast.launcher.adb.AdbSyncVerificationStatus
import com.mastersoft.velocast.ui.error.ErrorFixAction
import com.mastersoft.velocast.ui.viewmodel.FileItemTransferStatus
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryAction
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryEvent
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryGateway
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryViewModel
import com.mastersoft.velocast.ui.viewmodel.RecoverableFileItem
import com.mastersoft.velocast.ui.viewmodel.RecoverableMediaKind
import com.mastersoft.velocast.ui.viewmodel.RecoveryDateGroup
import com.mastersoft.velocast.ui.viewmodel.RecoveryMediaFilter
import com.mastersoft.velocast.ui.viewmodel.RecoverySortOrder
import com.mastersoft.velocast.ui.viewmodel.RecoveryTransferPhase
import com.mastersoft.velocast.ui.viewmodel.RecoveryViewMode
import com.mastersoft.velocast.ui.viewmodel.RescuePreset
import com.mastersoft.velocast.ui.viewmodel.SettingsPreferenceAction
import com.mastersoft.velocast.ui.viewmodel.SettingsViewModel
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FileRecoveryViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(StandardTestDispatcher())

    private val fixedToday: LocalDate = LocalDate.of(2026, 12, 7)

    private fun epochForDate(date: LocalDate, hour: Int = 12): Long =
        date.atTime(hour, 0).atZone(ZoneId.systemDefault()).toEpochSecond()

    @Test
    fun `feature flag defaults to false and toggles via SettingsViewModel`() =
        runTest(mainDispatcherRule.dispatcher) {
            assertFalse(FeatureFlags.FILE_RECOVERY)
            val settingsGateway = FakeViewerSettingsGateway()
            val settingsVm = SettingsViewModel(InMemoryDeviceStore(), settingsGateway)
            runCurrent()

            assertFalse(settingsVm.uiState.value.fileRecoveryEnabled)
            settingsVm.onPreferenceAction(SettingsPreferenceAction.SetFileRecoveryEnabled(true))
            runCurrent()

            assertTrue(settingsVm.uiState.value.fileRecoveryEnabled)
            assertTrue(settingsGateway.preferencesFlow.value.fileRecoveryEnabled)
        }

    @Test
    fun `preset scans start with zero selected, populate preset size, view mode, and thumbnails`() =
        runTest(mainDispatcherRule.dispatcher) {
            val store = InMemoryDeviceStore().apply { upsert(sampleDevice(id = "dev-1")) }
            val gateway = FakeFileRecoveryGateway()
            val photo = sampleMediaItem(
                remotePath = "/sdcard/DCIM/Camera/IMG_01.jpg",
                sizeBytes = 2_500L,
                modifiedEpochSeconds = epochForDate(fixedToday, 14)
            )
            val video = sampleMediaItem(
                remotePath = "/sdcard/DCIM/Camera/VID_02.mp4",
                sizeBytes = 7_500L,
                kind = RecoverableMediaKind.VIDEO,
                modifiedEpochSeconds = epochForDate(fixedToday.minusDays(1), 11)
            )
            gateway.presetItems[RescuePreset.PHOTOS_AND_VIDEOS] = listOf(photo, video)
            gateway.thumbnails[photo.remotePath] = byteArrayOf(1, 2, 3, 4)

            val vm = FileRecoveryViewModel(
                deviceId = "dev-1",
                deviceStore = store,
                gateway = gateway,
                todayProvider = { fixedToday }
            )
            vm.onAction(FileRecoveryAction.SelectPreset(RescuePreset.PHOTOS_AND_VIDEOS))
            advanceUntilIdle()

            val state = vm.uiState.value
            assertEquals(RescuePreset.PHOTOS_AND_VIDEOS, state.activePreset)
            assertEquals(RecoveryViewMode.GRID, state.viewMode)
            assertEquals(2, state.items.size)
            assertEquals(0, state.selectedCount)
            assertEquals(0L, state.totalSelectedSizeBytes)
            assertFalse(state.canStartRecovery)
            assertEquals(10_000L, state.presetTotalBytes[RescuePreset.PHOTOS_AND_VIDEOS])
            assertEquals(
                listOf(RecoveryDateGroup.TODAY, RecoveryDateGroup.YESTERDAY),
                state.visibleSections.map { it.group }
            )

            vm.onThumbnailRequested(photo.remotePath)
            vm.onThumbnailRequested(photo.remotePath)
            advanceUntilIdle()
            assertEquals(1, gateway.thumbnailFetches[photo.remotePath])
            assertNotNull(vm.uiState.value.items.first().thumbnail)

            vm.onAction(FileRecoveryAction.ToggleSelection(video.remotePath))
            assertEquals(1, vm.uiState.value.selectedCount)
            assertEquals(7_500L, vm.uiState.value.totalSelectedSizeBytes)
            assertTrue(vm.uiState.value.canStartRecovery)

            vm.onAction(FileRecoveryAction.ToggleGroupSelection(RecoveryDateGroup.TODAY))
            assertEquals(2, vm.uiState.value.selectedCount)
            assertEquals(10_000L, vm.uiState.value.totalSelectedSizeBytes)

            vm.onAction(FileRecoveryAction.ClearSelection)
            assertEquals(0, vm.uiState.value.selectedCount)

            vm.onAction(FileRecoveryAction.SelectPreset(RescuePreset.DOWNLOADS_AND_DOCUMENTS))
            advanceUntilIdle()
            assertEquals(RecoveryViewMode.LIST, vm.uiState.value.viewMode)
        }

    @Test
    fun `search, media filter, sort cycler, and date groups update visible sections`() =
        runTest(mainDispatcherRule.dispatcher) {
            val store = InMemoryDeviceStore().apply { upsert(sampleDevice(id = "dev-1")) }
            val gateway = FakeFileRecoveryGateway()
            val todaySmall = sampleMediaItem(
                "/sdcard/DCIM/Camera/B_small.jpg",
                1_000L,
                modifiedEpochSeconds = epochForDate(fixedToday, 10)
            )
            val todayLarge = sampleMediaItem(
                "/sdcard/DCIM/Camera/A_large.mp4",
                50_000L,
                RecoverableMediaKind.VIDEO,
                epochForDate(fixedToday, 15)
            )
            val earlierDoc = sampleMediaItem(
                "/sdcard/DCIM/Invoice.pdf",
                4_000L,
                RecoverableMediaKind.DOCUMENT,
                epochForDate(fixedToday.minusDays(5), 9)
            )
            gateway.presetItems[RescuePreset.PHOTOS_AND_VIDEOS] =
                listOf(todaySmall, todayLarge, earlierDoc)

            val vm = FileRecoveryViewModel("dev-1", store, gateway, todayProvider = { fixedToday })
            vm.onAction(FileRecoveryAction.SelectPreset(RescuePreset.PHOTOS_AND_VIDEOS))
            advanceUntilIdle()

            assertEquals(
                listOf(RecoveryDateGroup.TODAY, RecoveryDateGroup.EARLIER),
                vm.uiState.value.visibleSections.map { it.group }
            )
            assertEquals(
                listOf("A_large.mp4", "B_small.jpg"),
                vm.uiState.value.visibleSections.first().items.map { it.item.name }
            )

            vm.onAction(FileRecoveryAction.CycleSortOrder)
            assertEquals(RecoverySortOrder.LARGEST, vm.uiState.value.sortOrder)
            vm.onAction(FileRecoveryAction.CycleSortOrder)
            assertEquals(RecoverySortOrder.NAME_ASC, vm.uiState.value.sortOrder)
            assertEquals(
                listOf("A_large.mp4", "B_small.jpg"),
                vm.uiState.value.visibleSections.first().items.map { it.item.name }
            )

            vm.onAction(FileRecoveryAction.SetMediaFilter(RecoveryMediaFilter.DOCS))
            assertEquals(1, vm.uiState.value.visibleItemCount)
            assertEquals(
                "Invoice.pdf",
                vm.uiState.value.visibleSections.first().items.first().item.name
            )

            vm.onAction(FileRecoveryAction.ResetFilters)
            assertEquals(3, vm.uiState.value.visibleItemCount)
            vm.onAction(FileRecoveryAction.SearchQueryChanged("small"))
            assertEquals(1, vm.uiState.value.visibleItemCount)
            assertEquals(
                "B_small.jpg",
                vm.uiState.value.visibleSections.first().items.first().item.name
            )
        }

    @Test
    fun `device picker resolves default device and switches active scan target`() =
        runTest(mainDispatcherRule.dispatcher) {
            val dev1 = sampleDevice(
                id = "dev-1",
                displayName = "REDMI Note 10 Pro",
                lastSeen = 2_000L
            )
            val dev2 = sampleDevice(
                id = "dev-2",
                displayName = "Pixel 7a",
                lastSeen = 1_000L
            )
            val store = InMemoryDeviceStore().apply {
                upsert(dev1)
                upsert(dev2)
            }
            val gateway = FakeFileRecoveryGateway()
            gateway.itemsByDeviceAndPreset["dev-1" to RescuePreset.PHOTOS_AND_VIDEOS] = listOf(
                sampleMediaItem("/sdcard/DCIM/Camera/redmi.jpg", 1_000L)
            )
            gateway.itemsByDeviceAndPreset["dev-2" to RescuePreset.PHOTOS_AND_VIDEOS] = listOf(
                sampleMediaItem("/sdcard/DCIM/Camera/pixel7a.jpg", 2_000L)
            )

            val vm = FileRecoveryViewModel(
                deviceId = "",
                deviceStore = store,
                gateway = gateway,
                todayProvider = { fixedToday }
            )
            runCurrent()
            assertEquals("dev-1", vm.uiState.value.deviceId)
            assertEquals("REDMI Note 10 Pro", vm.uiState.value.deviceName)
            assertEquals(2, vm.uiState.value.pairedDevices.size)

            vm.onAction(FileRecoveryAction.SelectPreset(RescuePreset.PHOTOS_AND_VIDEOS))
            advanceUntilIdle()
            assertEquals("redmi.jpg", vm.uiState.value.items.single().item.name)

            vm.onAction(FileRecoveryAction.OpenDevicePicker)
            assertTrue(vm.uiState.value.isDevicePickerOpen)

            vm.onAction(FileRecoveryAction.SelectDevice("dev-2"))
            advanceUntilIdle()
            assertFalse(vm.uiState.value.isDevicePickerOpen)
            assertEquals("dev-2", vm.uiState.value.deviceId)
            assertEquals("Pixel 7a", vm.uiState.value.deviceName)
            assertEquals("pixel7a.jpg", vm.uiState.value.items.single().item.name)
        }

    @Test
    fun `prompts OpenDocumentTree when destination unset and completes verified pull`() =
        runTest(mainDispatcherRule.dispatcher) {
            val store = InMemoryDeviceStore().apply { upsert(sampleDevice(id = "dev-1")) }
            val gateway = FakeFileRecoveryGateway()
            val doc = sampleMediaItem(
                "/sdcard/Documents/passport.pdf",
                4_096L,
                RecoverableMediaKind.DOCUMENT
            )
            gateway.presetItems[RescuePreset.DOWNLOADS_AND_DOCUMENTS] = listOf(doc)

            var now = 1_000L
            val vm = FileRecoveryViewModel(
                deviceId = "dev-1",
                deviceStore = store,
                gateway = gateway,
                nowMs = { now },
                todayProvider = { fixedToday }
            )
            vm.onAction(FileRecoveryAction.SelectPreset(RescuePreset.DOWNLOADS_AND_DOCUMENTS))
            advanceUntilIdle()
            vm.onAction(FileRecoveryAction.SelectAll)

            vm.onAction(FileRecoveryAction.StartRecovery)
            runCurrent()
            assertEquals(FileRecoveryEvent.LaunchOpenDocumentTree, vm.events.first())

            now = 2_000L
            vm.onAction(
                FileRecoveryAction.DestinationSelected("content://tree/backup", "Restore")
            )
            advanceUntilIdle()

            val state = vm.uiState.value
            assertTrue(state.isTransferSheetOpen)
            assertEquals(RecoveryTransferPhase.COMPLETED, state.transferPhase)
            assertEquals(1, state.progress.completedFiles)
            assertEquals(1, state.progress.verifiedFiles)
            assertEquals("Restore", state.destinationLabel)
            assertTrue(
                state.items.first().transferStatus is FileItemTransferStatus.Completed
            )

            vm.onAction(FileRecoveryAction.DismissTransferSheet)
            assertFalse(vm.uiState.value.isTransferSheetOpen)
        }

    @Test
    fun `pause keeps sheet open, cancel closes sheet, and resume skips completed files`() =
        runTest(mainDispatcherRule.dispatcher) {
            val store = InMemoryDeviceStore().apply { upsert(sampleDevice(id = "dev-1")) }
            val gateway = FakeFileRecoveryGateway().apply {
                savedDestination = "content://tree/backup" to "Restore"
            }
            val item1 = sampleMediaItem("/sdcard/DCIM/Camera/A.jpg", 1_000L)
            val item2 = sampleMediaItem("/sdcard/DCIM/Camera/B.jpg", 2_000L)
            gateway.presetItems[RescuePreset.PHOTOS_AND_VIDEOS] = listOf(item1, item2)
            val secondGate = CompletableDeferred<Unit>()
            gateway.beforePull = { item, onProgress ->
                if (item.remotePath == item2.remotePath) {
                    onProgress(500L, item.sizeBytes)
                    secondGate.await()
                }
            }

            val vm = FileRecoveryViewModel("dev-1", store, gateway, todayProvider = { fixedToday })
            vm.onAction(FileRecoveryAction.SelectPreset(RescuePreset.PHOTOS_AND_VIDEOS))
            advanceUntilIdle()
            vm.onAction(FileRecoveryAction.SelectAll)

            vm.onAction(FileRecoveryAction.StartRecovery)
            runCurrent()

            assertEquals(RecoveryTransferPhase.TRANSFERRING, vm.uiState.value.transferPhase)
            assertTrue(vm.uiState.value.isTransferSheetOpen)
            vm.onAction(FileRecoveryAction.PauseRecovery)
            runCurrent()

            assertEquals(RecoveryTransferPhase.PAUSED, vm.uiState.value.transferPhase)
            assertTrue(vm.uiState.value.isTransferSheetOpen)
            assertTrue(vm.uiState.value.canResumeRecovery)
            val pausedItem2 = vm.uiState.value.items[1].transferStatus
            assertTrue(pausedItem2 is FileItemTransferStatus.PausedPartial)

            vm.onAction(FileRecoveryAction.CancelRecovery)
            assertFalse(vm.uiState.value.isTransferSheetOpen)

            gateway.beforePull = { _, _ -> }
            vm.onAction(FileRecoveryAction.ResumeRecovery)
            advanceUntilIdle()

            assertEquals(RecoveryTransferPhase.COMPLETED, vm.uiState.value.transferPhase)
            assertEquals(
                listOf(item1.remotePath, item2.remotePath, item2.remotePath),
                gateway.pulledPaths
            )
        }

    @Test
    fun `error mapping redacts user media filenames and paths from diagnostics and ui details`() =
        runTest(mainDispatcherRule.dispatcher) {
            val store = InMemoryDeviceStore().apply { upsert(sampleDevice(id = "dev-1")) }
            val gateway = FakeFileRecoveryGateway().apply {
                savedDestination = "content://tree/backup" to "Backup"
            }
            val secretItem = sampleMediaItem(
                "/sdcard/Android/media/com.whatsapp/WhatsApp/Media/private_passport_scan.jpg",
                3_000L
            )
            gateway.presetItems[RescuePreset.MESSAGING_MEDIA] = listOf(secretItem)
            gateway.beforePull = { _, _ ->
                throw AdbClientException(
                    AdbFailure.TransportError(
                        "Failed on /sdcard/Android/media/com.whatsapp/WhatsApp/Media/private_passport_scan.jpg"
                    )
                )
            }
            val logged = ArrayList<Triple<String, String, LogLevel>>()
            val vm = FileRecoveryViewModel(
                deviceId = "dev-1",
                deviceStore = store,
                gateway = gateway,
                recordDiagnosticEvent = { cat, msg, lvl -> logged += Triple(cat, msg, lvl) },
                todayProvider = { fixedToday }
            )

            vm.onAction(FileRecoveryAction.SelectPreset(RescuePreset.MESSAGING_MEDIA))
            advanceUntilIdle()
            vm.onAction(FileRecoveryAction.SelectAll)
            vm.onAction(FileRecoveryAction.StartRecovery)
            advanceUntilIdle()

            val state = vm.uiState.value
            assertEquals(RecoveryTransferPhase.ERROR, state.transferPhase)
            val details = state.error?.details.orEmpty()
            assertFalse(
                "Media filename leaked in UI details: $details",
                details.contains("private_passport_scan.jpg")
            )
            assertTrue(logged.isNotEmpty())
            logged.forEach { (_, msg, _) ->
                assertFalse(
                    "Media filename leaked in diagnostics: $msg",
                    msg.contains("private_passport_scan.jpg")
                )
                assertFalse("Media path leaked in diagnostics: $msg", msg.contains("com.whatsapp"))
            }

            gateway.beforePull = { _, _ -> }
            vm.onAction(FileRecoveryAction.ErrorFix(ErrorFixAction.Retry))
            advanceUntilIdle()
            assertEquals(RecoveryTransferPhase.COMPLETED, vm.uiState.value.transferPhase)
        }

    @Test
    fun `scan failure maps IOException cleanly and Retry rescans`() =
        runTest(mainDispatcherRule.dispatcher) {
            val store = InMemoryDeviceStore().apply { upsert(sampleDevice(id = "dev-1")) }
            val gateway = FakeFileRecoveryGateway().apply {
                scanFailure = IOException("Connection reset by peer")
            }
            val vm = FileRecoveryViewModel("dev-1", store, gateway, todayProvider = { fixedToday })
            vm.onAction(FileRecoveryAction.SelectPreset(RescuePreset.PHOTOS_AND_VIDEOS))
            advanceUntilIdle()

            assertEquals(RecoveryTransferPhase.ERROR, vm.uiState.value.transferPhase)
            assertNotNull(vm.uiState.value.error)

            gateway.scanFailure = null
            gateway.presetItems[RescuePreset.PHOTOS_AND_VIDEOS] = listOf(
                sampleMediaItem("/sdcard/DCIM/Camera/IMG_99.jpg", 512L)
            )
            vm.onAction(FileRecoveryAction.ErrorFix(ErrorFixAction.Retry))
            advanceUntilIdle()

            assertEquals(1, vm.uiState.value.items.size)
            assertEquals(null, vm.uiState.value.error)
        }
}

private fun sampleMediaItem(
    remotePath: String,
    sizeBytes: Long,
    kind: RecoverableMediaKind = RecoverableMediaKind.IMAGE,
    modifiedEpochSeconds: Long = 1_700_000_000L
): RecoverableFileItem = RecoverableFileItem(
    remotePath = remotePath,
    name = remotePath.substringAfterLast('/'),
    parentFolder = remotePath.substringBeforeLast('/').substringAfterLast('/'),
    relativePath = remotePath.removePrefix("/sdcard/"),
    sizeBytes = sizeBytes,
    modifiedEpochSeconds = modifiedEpochSeconds,
    mediaKind = kind
)

private class FakeFileRecoveryGateway : FileRecoveryGateway {
    val presetItems = LinkedHashMap<RescuePreset, List<RecoverableFileItem>>()
    val itemsByDeviceAndPreset =
        LinkedHashMap<Pair<String, RescuePreset>, List<RecoverableFileItem>>()
    val thumbnails = LinkedHashMap<String, ByteArray>()
    val thumbnailFetches = LinkedHashMap<String, Int>()
    val pulledPaths = ArrayList<String>()
    var savedDestination: Pair<String, String>? = null
    var scanFailure: Throwable? = null
    var beforePull: suspend (RecoverableFileItem, (Long, Long) -> Unit) -> Unit = { _, _ -> }

    override suspend fun scanPreset(
        deviceId: String,
        preset: RescuePreset
    ): List<RecoverableFileItem> {
        scanFailure?.let { throw it }
        return itemsByDeviceAndPreset[deviceId to preset] ?: presetItems[preset].orEmpty()
    }

    override suspend fun fetchThumbnail(deviceId: String, item: RecoverableFileItem): ByteArray? {
        thumbnailFetches[item.remotePath] = (thumbnailFetches[item.remotePath] ?: 0) + 1
        return thumbnails[item.remotePath]
    }

    override suspend fun pullFile(
        deviceId: String,
        item: RecoverableFileItem,
        destinationTreeUri: String,
        onProgress: (bytesTransferred: Long, totalBytes: Long) -> Unit
    ): AdbSyncPullResult {
        pulledPaths += item.remotePath
        beforePull(item, onProgress)
        onProgress(item.sizeBytes, item.sizeBytes)
        return AdbSyncPullResult(
            remotePath = item.remotePath,
            bytesTransferred = item.sizeBytes,
            totalBytes = item.sizeBytes,
            resumedFromByte = 0L,
            localSha256Hex = "a".repeat(64),
            remoteSha256Hex = "a".repeat(64),
            verificationStatus = AdbSyncVerificationStatus.VERIFIED
        )
    }

    override fun readSavedDestination(): Pair<String, String>? = savedDestination

    override fun saveDestination(treeUri: String, displayName: String) {
        savedDestination = treeUri to displayName
    }
}
