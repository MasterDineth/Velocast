@file:Suppress("MagicNumber", "TooManyFunctions")

package com.mastersoft.velocast.ui

import com.mastersoft.velocast.FeatureFlags
import com.mastersoft.velocast.R
import com.mastersoft.velocast.RecoveryTransferNotifier
import com.mastersoft.velocast.client.InMemoryDeviceStore
import com.mastersoft.velocast.designsystem.components.LogLevel
import com.mastersoft.velocast.launcher.adb.AdbClientException
import com.mastersoft.velocast.launcher.adb.AdbDirectoryUsage
import com.mastersoft.velocast.launcher.adb.AdbFailure
import com.mastersoft.velocast.launcher.adb.AdbShellResult
import com.mastersoft.velocast.launcher.adb.AdbSyncEntry
import com.mastersoft.velocast.launcher.adb.AdbSyncPullResult
import com.mastersoft.velocast.launcher.adb.AdbSyncVerificationStatus
import com.mastersoft.velocast.ui.error.ErrorFixAction
import com.mastersoft.velocast.ui.navigation.DoubleBackGuard
import com.mastersoft.velocast.ui.viewmodel.ContentQueryParser
import com.mastersoft.velocast.ui.viewmodel.DeviceBackupStatusUi
import com.mastersoft.velocast.ui.viewmodel.DeviceDataBackupKind
import com.mastersoft.velocast.ui.viewmodel.DeviceDataBackupRestrictedException
import com.mastersoft.velocast.ui.viewmodel.DeviceDataBackupResult
import com.mastersoft.velocast.ui.viewmodel.ExplorerEntry
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryAction
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryEvent
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryGateway
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryViewModel
import com.mastersoft.velocast.ui.viewmodel.MediaFolderSummary
import com.mastersoft.velocast.ui.viewmodel.RecoverableFileItem
import com.mastersoft.velocast.ui.viewmodel.RecoverableMediaKind
import com.mastersoft.velocast.ui.viewmodel.RecoveryMode
import com.mastersoft.velocast.ui.viewmodel.RecoverySortField
import com.mastersoft.velocast.ui.viewmodel.RecoveryTransferPhase
import com.mastersoft.velocast.ui.viewmodel.RecoveryViewMode
import com.mastersoft.velocast.ui.viewmodel.SettingsPreferenceAction
import com.mastersoft.velocast.ui.viewmodel.SettingsViewModel
import com.mastersoft.velocast.ui.viewmodel.SmsCallLogExporter
import com.mastersoft.velocast.ui.viewmodel.VCardExporter
import com.mastersoft.velocast.ui.viewmodel.groupMediaFolders
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FileRecoveryViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(StandardTestDispatcher())

    @Test
    fun `feature flag defaults to true and toggles via SettingsViewModel`() =
        runTest(mainDispatcherRule.dispatcher) {
            assertTrue(FeatureFlags.FILE_RECOVERY)
            val settingsGateway = FakeViewerSettingsGateway()
            val settingsVm = SettingsViewModel(InMemoryDeviceStore(), settingsGateway)
            runCurrent()

            assertTrue(settingsVm.uiState.value.fileRecoveryEnabled)
            settingsVm.onPreferenceAction(SettingsPreferenceAction.SetFileRecoveryEnabled(false))
            runCurrent()

            assertFalse(settingsVm.uiState.value.fileRecoveryEnabled)
            assertFalse(settingsGateway.preferencesFlow.value.fileRecoveryEnabled)

            settingsVm.onPreferenceAction(SettingsPreferenceAction.SetFileRecoveryEnabled(true))
            runCurrent()

            assertTrue(settingsVm.uiState.value.fileRecoveryEnabled)
            assertTrue(settingsGateway.preferencesFlow.value.fileRecoveryEnabled)
        }

    @Test
    fun `groupMediaFolders filters media files, omits empty folders, and computes totals`() {
        val regFile = AdbSyncEntry.S_IFREG or 0x1A4
        val dirMode = AdbSyncEntry.S_IFDIR or 0x1ED
        val entries = listOf(
            AdbSyncEntry("Camera", "/sdcard/DCIM/Camera", dirMode, 0L, 100L),
            AdbSyncEntry("IMG_01.jpg", "/sdcard/DCIM/Camera/IMG_01.jpg", regFile, 2_000L, 500L),
            AdbSyncEntry("VID_02.mp4", "/sdcard/DCIM/Camera/VID_02.mp4", regFile, 8_000L, 600L),
            AdbSyncEntry("invoice.pdf", "/sdcard/Download/invoice.pdf", regFile, 5_000L, 900L),
            AdbSyncEntry("meme.png", "/sdcard/Download/meme.png", regFile, 1_500L, 400L)
        )

        val folders = groupMediaFolders(entries)
        assertEquals(listOf("Camera", "Download"), folders.map { it.name })
        assertEquals(2, folders[0].itemCount)
        assertEquals(10_000L, folders[0].totalBytes)
        assertEquals(600L, folders[0].latestModifiedEpochSeconds)
        assertEquals("IMG_01.jpg", folders[0].coverItem.name)
        assertEquals(1, folders[1].itemCount)
        assertEquals(1_500L, folders[1].totalBytes)
    }

    @Test
    fun `sort order and explorer view mode survive ViewModel recreation`() =
        runTest(mainDispatcherRule.dispatcher) {
            val store = InMemoryDeviceStore().apply { upsert(sampleDevice(id = "dev-1")) }
            val gateway = FakeFileRecoveryGateway()
            val firstVm = FileRecoveryViewModel("dev-1", store, gateway)
            runCurrent()

            assertEquals(RecoverySortField.NAME, firstVm.uiState.value.sortField)
            assertTrue(firstVm.uiState.value.sortAscending)
            assertEquals(RecoveryViewMode.LIST, firstVm.uiState.value.explorerViewMode)

            firstVm.onAction(FileRecoveryAction.SetSortField(RecoverySortField.DATE))
            firstVm.onAction(FileRecoveryAction.SetSortAscending(false))
            firstVm.onAction(FileRecoveryAction.ToggleExplorerViewMode)
            assertEquals(RecoveryViewMode.GRID, firstVm.uiState.value.explorerViewMode)

            val recreatedVm = FileRecoveryViewModel("dev-1", store, gateway)
            runCurrent()

            assertEquals(RecoverySortField.DATE, recreatedVm.uiState.value.sortField)
            assertFalse(recreatedVm.uiState.value.sortAscending)
            assertEquals(RecoveryViewMode.GRID, recreatedVm.uiState.value.explorerViewMode)
        }

    @Test
    fun `loadFiles discovers albums, sorts, toggles layout, drills down, and saves`() =
        runTest(mainDispatcherRule.dispatcher) {
            val store = InMemoryDeviceStore().apply { upsert(sampleDevice(id = "dev-1")) }
            val (gateway, camVideo) = createMediaAlbumsGateway()
            val vm = FileRecoveryViewModel("dev-1", store, gateway)
            runCurrent()
            assertFalse(vm.uiState.value.hasLoadedMedia)

            vm.onAction(FileRecoveryAction.LoadFiles)
            advanceUntilIdle()
            assertEquals(2, vm.uiState.value.mediaFolders.size)
            assertEquals(3, vm.uiState.value.totalMediaItemCount)
            assertEquals(15_000L, vm.uiState.value.totalMediaBytes)
            assertEquals(listOf("Camera", "WhatsApp Images"), folderNames(vm))

            vm.onAction(FileRecoveryAction.SetSortField(RecoverySortField.SIZE))
            assertEquals(listOf("WhatsApp Images", "Camera"), folderNames(vm))
            vm.onAction(FileRecoveryAction.SetSortAscending(false))
            assertEquals(listOf("Camera", "WhatsApp Images"), folderNames(vm))
            vm.onAction(FileRecoveryAction.SetViewMode(RecoveryViewMode.LIST))
            assertEquals(RecoveryViewMode.LIST, vm.uiState.value.viewMode)

            vm.onAction(FileRecoveryAction.ToggleSelectAllFolders)
            assertEquals(2, vm.uiState.value.selectedFolderCount)
            vm.onAction(FileRecoveryAction.DiscardFolderSelection)
            assertEquals(0, vm.uiState.value.selectedFolderCount)

            vm.onAction(FileRecoveryAction.OpenAlbum("/sdcard/DCIM/Camera"))
            assertEquals("Camera", vm.uiState.value.openAlbumTitle)
            vm.onAction(FileRecoveryAction.OpenLightbox(camVideo))
            advanceUntilIdle()
            assertFalse(vm.uiState.value.lightbox!!.isLoading)
            assertNotNull(vm.uiState.value.lightbox!!.previewBytes)

            vm.onAction(FileRecoveryAction.SaveSingleFile(camVideo))
            advanceUntilIdle()
            assertNull(vm.uiState.value.lightbox)
            assertEquals(listOf(camVideo.remotePath), gateway.pulledPaths)
            assertEquals(RecoveryTransferPhase.COMPLETED, vm.uiState.value.transferPhase)
        }

    @Test
    fun `advanced explorer updates folder sizes live and copies folders recursively`() =
        runTest(mainDispatcherRule.dispatcher) {
            val store = InMemoryDeviceStore().apply { upsert(sampleDevice(id = "dev-1")) }
            val sizeGate = CompletableDeferred<Unit>()
            val (gateway, expectedPaths) = createExplorerGateway(sizeGate)
            val vm = FileRecoveryViewModel("dev-1", store, gateway)
            runCurrent()
            vm.onAction(FileRecoveryAction.SetMode(RecoveryMode.ADVANCED))
            runCurrent()

            assertTrue(
                vm.uiState.value.explorerEntries.first {
                    it.entry.name == "DCIM"
                }.isCalculatingSize
            )
            sizeGate.complete(Unit)
            advanceUntilIdle()
            val measured = vm.uiState.value.explorerEntries.first { it.entry.name == "DCIM" }
            assertFalse(measured.isCalculatingSize)
            assertEquals(4_128L, measured.calculatedSizeBytes)
            assertEquals(2, measured.calculatedItemCount)

            vm.onAction(FileRecoveryAction.ToggleExplorerSelection("/sdcard/DCIM"))
            vm.onAction(FileRecoveryAction.StartCopy)
            advanceUntilIdle()
            assertEquals(expectedPaths, gateway.pulledPaths)
            assertEquals(RecoveryTransferPhase.COMPLETED, vm.uiState.value.transferPhase)

            vm.onAction(FileRecoveryAction.OpenExplorerDir("/sdcard/DCIM"))
            advanceUntilIdle()
            assertEquals("/sdcard/DCIM", vm.uiState.value.explorerPath)
            vm.onAction(FileRecoveryAction.NavigateExplorerUp)
            advanceUntilIdle()
            assertEquals("/sdcard", vm.uiState.value.explorerPath)
        }

    @Test
    fun `vCard, SMS JSON, and Call Log CSV codecs parse content query and detect OEM blocks`() {
        val contactsOut = listOf(
            "Row: 0 contact_id=1, display_name=Alice, Smith, " +
                "mimetype=vnd.android.cursor.item/phone_v2, data1=+15550101, data2=2, data3=NULL",
            "Row: 1 contact_id=1, display_name=Alice, Smith, " +
                "mimetype=vnd.android.cursor.item/email_v2, data1=alice@example.com, data2=1"
        ).joinToString("\n")
        val (vcf, contactCount) = VCardExporter.buildVCard30(
            ContentQueryParser.parseRows(contactsOut)
        )
        assertEquals(1, contactCount)
        assertTrue(vcf.contains("VERSION:3.0"))
        assertTrue(vcf.contains("FN:Alice\\, Smith"))
        assertTrue(vcf.contains("TEL;TYPE=CELL:+15550101"))

        val smsOut = "Row: 0 _id=10, address=+15550199, date=1700000000000, type=1, " +
            "body=Line 1, hello\nLine 2 secret body"
        val (smsJson, smsCount) = SmsCallLogExporter.buildSmsJson(
            ContentQueryParser.parseRows(smsOut)
        )
        assertEquals(1, smsCount)
        assertTrue(smsJson.contains("\"direction\":\"received\""))
        assertTrue(smsJson.contains("Line 1, hello\\nLine 2 secret body"))

        val callsOut = "Row: 0 _id=5, number=+15550199, name=Bob, Inc, " +
            "date=1700000000000, duration=42, type=2\n"
        val (callsCsv, callCount) = SmsCallLogExporter.buildCallLogCsv(
            ContentQueryParser.parseRows(callsOut)
        )
        assertEquals(1, callCount)
        assertTrue(callsCsv.contains("\"Bob, Inc\""))
        assertTrue(callsCsv.contains(",outgoing,"))
        assertTrue(
            ContentQueryParser.isPermissionRestricted(
                AdbShellResult("", "java.lang.SecurityException: Permission Denial", 255)
            )
        )
    }

    @Test
    fun `device data backup handles OEM restriction cleanly without leaking PII`() =
        runTest(mainDispatcherRule.dispatcher) {
            val store = InMemoryDeviceStore().apply { upsert(sampleDevice(id = "dev-1")) }
            val gateway = FakeFileRecoveryGateway().apply {
                savedDestination = "content://tree/restore" to "Restore"
                backupResults[DeviceDataBackupKind.CONTACTS] =
                    DeviceDataBackupResult(DeviceDataBackupKind.CONTACTS, primaryCount = 12)
                restrictedBackupKinds += DeviceDataBackupKind.SMS_AND_CALLS
            }
            val logged = ArrayList<String>()
            val vm = FileRecoveryViewModel(
                deviceId = "dev-1",
                deviceStore = store,
                gateway = gateway,
                recordDiagnosticEvent = { _, msg, _ -> logged += msg }
            )
            vm.onAction(FileRecoveryAction.StartDeviceBackup(DeviceDataBackupKind.CONTACTS))
            advanceUntilIdle()
            assertTrue(vm.uiState.value.contactsBackupState is DeviceBackupStatusUi.Completed)

            vm.onAction(FileRecoveryAction.StartDeviceBackup(DeviceDataBackupKind.SMS_AND_CALLS))
            advanceUntilIdle()
            assertEquals(DeviceBackupStatusUi.Restricted, vm.uiState.value.smsCallsBackupState)
            assertEquals(DeviceDataBackupKind.SMS_AND_CALLS, vm.uiState.value.backupBannerKind)
            assertTrue(logged.none { it.contains("Alice") || it.contains("+1555") })
        }

    @Test
    fun `device picker switches target and prompts OpenDocumentTree when destination unset`() =
        runTest(mainDispatcherRule.dispatcher) {
            val dev1 =
                sampleDevice(id = "dev-1", displayName = "REDMI Note 10 Pro", lastSeen = 2_000L)
            val dev2 = sampleDevice(id = "dev-2", displayName = "Pixel 7a", lastSeen = 1_000L)
            val store = InMemoryDeviceStore().apply {
                upsert(dev1)
                upsert(dev2)
            }
            val gateway = FakeFileRecoveryGateway()
            val item2 = sampleMediaItem("/sdcard/DCIM/Camera/pixel7a.jpg", 2_000L)
            gateway.foldersByDevice["dev-1"] = listOf(
                MediaFolderSummary(
                    "Camera",
                    "/sdcard/DCIM/Camera",
                    1,
                    1_000L,
                    100L,
                    sampleMediaItem("/sdcard/DCIM/Camera/redmi.jpg", 1_000L)
                )
            )
            gateway.foldersByDevice["dev-2"] = listOf(
                MediaFolderSummary(
                    "Camera",
                    "/sdcard/DCIM/Camera",
                    1,
                    2_000L,
                    200L,
                    item2,
                    listOf(item2)
                )
            )

            val vm = FileRecoveryViewModel(deviceId = "", deviceStore = store, gateway = gateway)
            runCurrent()
            assertEquals("dev-1", vm.uiState.value.deviceId)
            vm.onAction(FileRecoveryAction.LoadFiles)
            advanceUntilIdle()

            vm.onAction(FileRecoveryAction.OpenDevicePicker)
            assertTrue(vm.uiState.value.isDevicePickerOpen)
            vm.onAction(FileRecoveryAction.SelectDevice("dev-2"))
            advanceUntilIdle()

            assertFalse(vm.uiState.value.isDevicePickerOpen)
            assertEquals("dev-2", vm.uiState.value.deviceId)
            vm.onAction(FileRecoveryAction.ToggleFolderSelection("/sdcard/DCIM/Camera"))

            vm.onAction(FileRecoveryAction.StartCopy)
            runCurrent()
            assertEquals(FileRecoveryEvent.LaunchOpenDocumentTree, vm.events.first())

            vm.onAction(FileRecoveryAction.DestinationSelected("content://tree/backup", "Restore"))
            advanceUntilIdle()
            assertEquals(RecoveryTransferPhase.COMPLETED, vm.uiState.value.transferPhase)
            assertEquals(listOf(item2.remotePath), gateway.pulledPaths)
        }

    @Test
    fun `pause keeps sheet open and partial intact, resume skips completed, cancel cleans up`() =
        runTest(mainDispatcherRule.dispatcher) {
            val store = InMemoryDeviceStore().apply { upsert(sampleDevice(id = "dev-1")) }
            val gateway = FakeFileRecoveryGateway().apply {
                savedDestination = "content://tree/backup" to "Restore"
            }
            val item1 = sampleMediaItem("/sdcard/DCIM/Camera/A.jpg", 1_000L)
            val item2 = sampleMediaItem("/sdcard/DCIM/Camera/B.jpg", 2_000L)
            gateway.mediaFolders = listOf(
                MediaFolderSummary(
                    "Camera",
                    "/sdcard/DCIM/Camera",
                    2,
                    3_000L,
                    100L,
                    item1,
                    listOf(item1, item2)
                )
            )
            val gate = CompletableDeferred<Unit>()
            gateway.beforePull = { item, onProgress ->
                if (item.remotePath == item2.remotePath) {
                    onProgress(500L, item.sizeBytes)
                    gate.await()
                }
            }
            val vm = FileRecoveryViewModel("dev-1", store, gateway)
            vm.onAction(FileRecoveryAction.LoadFiles)
            advanceUntilIdle()
            vm.onAction(FileRecoveryAction.ToggleSelectAllFolders)
            vm.onAction(FileRecoveryAction.StartCopy)
            runCurrent()
            vm.onAction(FileRecoveryAction.PauseRecovery)
            runCurrent()
            assertEquals(RecoveryTransferPhase.PAUSED, vm.uiState.value.transferPhase)
            assertTrue(vm.uiState.value.isTransferSheetOpen)
            assertTrue(gateway.deletedPartials.isEmpty())

            gateway.beforePull = { _, _ -> }
            vm.onAction(FileRecoveryAction.ResumeRecovery)
            advanceUntilIdle()
            assertEquals(RecoveryTransferPhase.COMPLETED, vm.uiState.value.transferPhase)
            assertEquals(
                listOf(item1.remotePath, item2.remotePath, item2.remotePath),
                gateway.pulledPaths
            )

            val cancelGate = CompletableDeferred<Unit>()
            gateway.beforePull = { item, onProgress ->
                if (item.remotePath == item1.remotePath) {
                    onProgress(400L, item.sizeBytes)
                    cancelGate.await()
                }
            }
            vm.onAction(FileRecoveryAction.StartCopy)
            runCurrent()
            vm.onAction(FileRecoveryAction.CancelRecovery)
            advanceUntilIdle()
            assertFalse(vm.uiState.value.isTransferSheetOpen)
            assertEquals(RecoveryTransferPhase.IDLE, vm.uiState.value.transferPhase)
            assertFalse(vm.uiState.value.canResumeRecovery)
            assertTrue(item1.remotePath in gateway.deletedPartials)
        }

    @Test
    fun `pause immediately stops transfer and ignores late callbacks from cancelled job`() =
        runTest(mainDispatcherRule.dispatcher) {
            val store = InMemoryDeviceStore().apply { upsert(sampleDevice(id = "dev-1")) }
            val notifier = FakeRecoveryTransferNotifier()
            val gateway = FakeFileRecoveryGateway().apply {
                savedDestination = "content://tree/backup" to "Restore"
            }
            val item1 = sampleMediaItem("/sdcard/DCIM/Camera/BIG.mp4", 10_000L)
            gateway.mediaFolders = listOf(
                MediaFolderSummary(
                    "Camera",
                    "/sdcard/DCIM/Camera",
                    1,
                    10_000L,
                    100L,
                    item1,
                    listOf(item1)
                )
            )
            val gate = CompletableDeferred<Unit>()
            var capturedProgress: ((Long, Long) -> Unit)? = null
            gateway.beforePull = { _, onProgress ->
                onProgress(2_000L, 10_000L)
                capturedProgress = onProgress
                gate.await()
                onProgress(9_000L, 10_000L)
                throw IOException("Late socket failure after pause")
            }

            val vm = FileRecoveryViewModel(
                deviceId = "dev-1",
                deviceStore = store,
                gateway = gateway,
                notifier = notifier
            )
            vm.onAction(FileRecoveryAction.LoadFiles)
            advanceUntilIdle()
            vm.onAction(FileRecoveryAction.ToggleSelectAllFolders)
            vm.onAction(FileRecoveryAction.StartCopy)
            runCurrent()
            assertEquals(2_000L, vm.uiState.value.progress.overallBytesTransferred)

            vm.onAction(FileRecoveryAction.PauseRecovery)
            runCurrent()
            assertEquals(RecoveryTransferPhase.PAUSED, vm.uiState.value.transferPhase)

            // Late callback + late IOException from cancelled job must be ignored.
            capturedProgress?.invoke(8_500L, 10_000L)
            gate.complete(Unit)
            advanceUntilIdle()

            assertEquals(RecoveryTransferPhase.PAUSED, vm.uiState.value.transferPhase)
            assertEquals(2_000L, vm.uiState.value.progress.overallBytesTransferred)
            assertNull(vm.uiState.value.error)
            assertEquals(0, notifier.interruptedCalls.size)
            assertEquals(0, notifier.completedCalls.size)
        }

    @Test
    fun `progress percentage is strictly monotonic across oversize and dipped updates`() =
        runTest(mainDispatcherRule.dispatcher) {
            val store = InMemoryDeviceStore().apply { upsert(sampleDevice(id = "dev-1")) }
            val gateway = FakeFileRecoveryGateway().apply {
                savedDestination = "content://tree/backup" to "Restore"
            }
            val item1 = sampleMediaItem("/sdcard/DCIM/Camera/ONE.jpg", 1_000L)
            val item2 = sampleMediaItem("/sdcard/DCIM/Camera/TWO.jpg", 1_000L)
            gateway.mediaFolders = listOf(
                MediaFolderSummary(
                    "Camera",
                    "/sdcard/DCIM/Camera",
                    2,
                    2_000L,
                    100L,
                    item1,
                    listOf(item1, item2)
                )
            )
            var clockMs = 1_000L
            gateway.beforePull = { _, onProgress ->
                clockMs += 500L
                onProgress(800L, 1_000L)
                clockMs += 500L
                onProgress(1_500L, 1_000L)
                clockMs += 500L
                onProgress(600L, 1_000L)
            }
            val vm = FileRecoveryViewModel("dev-1", store, gateway, nowMs = { clockMs })
            val collected = ArrayList<Pair<Long, Int>>()
            val collector = launch {
                vm.uiState.collect { st ->
                    val tot = st.progress.overallTotalBytes
                    val pct = if (tot >
                        0L
                    ) {
                        ((st.progress.overallBytesTransferred * 100L) / tot).toInt()
                    } else {
                        0
                    }
                    collected += st.progress.overallBytesTransferred to pct
                }
            }
            vm.onAction(FileRecoveryAction.LoadFiles)
            advanceUntilIdle()
            vm.onAction(FileRecoveryAction.ToggleSelectAllFolders)
            vm.onAction(FileRecoveryAction.StartCopy)
            advanceUntilIdle()
            collector.cancel()

            assertEquals(RecoveryTransferPhase.COMPLETED, vm.uiState.value.transferPhase)
            assertEquals(2_000L, vm.uiState.value.progress.overallBytesTransferred)
            val nonZero = collected.filter { it.first > 0L }
            assertTrue(nonZero.isNotEmpty())
            for (idx in 1 until nonZero.size) {
                assertTrue(nonZero[idx].first >= nonZero[idx - 1].first)
                assertTrue(nonZero[idx].second >= nonZero[idx - 1].second)
            }
        }

    @Test
    fun `resume speed ignores prior bytes and EWMA throttles at 400ms`() =
        runTest(mainDispatcherRule.dispatcher) {
            val store = InMemoryDeviceStore().apply { upsert(sampleDevice(id = "dev-1")) }
            val gateway = FakeFileRecoveryGateway().apply {
                savedDestination = "content://tree/backup" to "Restore"
            }
            val item1 = sampleMediaItem("/sdcard/DCIM/Camera/ONE.jpg", 1_000L)
            val item2 = sampleMediaItem("/sdcard/DCIM/Camera/TWO.jpg", 1_000L)
            gateway.mediaFolders = listOf(
                MediaFolderSummary(
                    "Camera",
                    "/sdcard/DCIM/Camera",
                    2,
                    2_000L,
                    100L,
                    item1,
                    listOf(item1, item2)
                )
            )
            var clockMs = 1_000L
            val gate = CompletableDeferred<Unit>()
            gateway.beforePull =
                { item, _ -> if (item.remotePath == item2.remotePath) gate.await() }
            val vm = FileRecoveryViewModel("dev-1", store, gateway, nowMs = { clockMs })
            vm.onAction(FileRecoveryAction.LoadFiles)
            advanceUntilIdle()
            vm.onAction(FileRecoveryAction.ToggleSelectAllFolders)
            vm.onAction(FileRecoveryAction.StartCopy)
            runCurrent()
            vm.onAction(FileRecoveryAction.PauseRecovery)
            runCurrent()

            clockMs = 5_000L
            gateway.beforePull = { _, onProgress ->
                clockMs = 5_500L // +500ms, 200B -> 400 B/s (not 1200/0.5 = 2400)
                onProgress(200L, 1_000L)
                assertEquals(400L, vm.uiState.value.progress.bytesPerSecond)
                clockMs = 5_600L // < 400ms -> throttled
                onProgress(300L, 1_000L)
                assertEquals(1_200L, vm.uiState.value.progress.overallBytesTransferred)
                clockMs = 5_900L // +400ms -> 1000 B/s sample -> EWMA(0.25) = 550 B/s
                onProgress(600L, 1_000L)
                assertEquals(1_600L, vm.uiState.value.progress.overallBytesTransferred)
                assertEquals(550L, vm.uiState.value.progress.bytesPerSecond)
                clockMs = 5_950L // 100% always emits
                onProgress(1_000L, 1_000L)
            }
            vm.onAction(FileRecoveryAction.ResumeRecovery)
            advanceUntilIdle()
            assertEquals(RecoveryTransferPhase.COMPLETED, vm.uiState.value.transferPhase)
        }

    @Test
    fun `notifier is called for ongoing, completed, paused, and error states`() =
        runTest(mainDispatcherRule.dispatcher) {
            val store = InMemoryDeviceStore().apply { upsert(sampleDevice(id = "dev-1")) }
            val notifier = FakeRecoveryTransferNotifier()
            val gateway = FakeFileRecoveryGateway().apply {
                savedDestination = "content://tree/backup" to "Restore"
            }
            val item1 = sampleMediaItem("/sdcard/DCIM/Camera/IMG_1.jpg", 1_000L)
            val item2 = sampleMediaItem("/sdcard/DCIM/Camera/IMG_2.jpg", 1_000L)
            gateway.mediaFolders = listOf(
                MediaFolderSummary(
                    "Camera",
                    "/sdcard/DCIM/Camera",
                    2,
                    2_000L,
                    100L,
                    item1,
                    listOf(item1, item2)
                )
            )
            val gate = CompletableDeferred<Unit>()
            gateway.beforePull = { item, onProgress ->
                if (item.remotePath == item2.remotePath) {
                    onProgress(500L, 1_000L)
                    gate.await()
                }
            }

            val vm = FileRecoveryViewModel(
                deviceId = "dev-1",
                deviceStore = store,
                gateway = gateway,
                notifier = notifier
            )
            vm.onAction(FileRecoveryAction.LoadFiles)
            advanceUntilIdle()
            vm.onAction(FileRecoveryAction.ToggleSelectAllFolders)
            vm.onAction(FileRecoveryAction.StartCopy)
            runCurrent()

            assertTrue(notifier.ongoingCalls.isNotEmpty())
            assertDismissAndReopen(vm, RecoveryTransferPhase.TRANSFERRING)

            vm.onAction(FileRecoveryAction.PauseRecovery)
            runCurrent()
            assertEquals(listOf(1 to 2), notifier.pausedCalls)
            assertDismissAndReopen(vm, RecoveryTransferPhase.PAUSED)

            gateway.beforePull = { _, _ -> }
            vm.onAction(FileRecoveryAction.ResumeRecovery)
            advanceUntilIdle()
            assertEquals(listOf(2 to "Restore"), notifier.completedCalls)
            assertDismissAndReopen(vm, RecoveryTransferPhase.COMPLETED)

            // Error state triggers interrupted notification.
            gateway.beforePull = { _, _ -> throw IOException("Wi-Fi dropped") }
            vm.onAction(FileRecoveryAction.StartCopy)
            advanceUntilIdle()
            assertEquals(listOf(0 to 2), notifier.interruptedCalls)
            assertDismissAndReopen(vm, RecoveryTransferPhase.ERROR)

            vm.onAction(FileRecoveryAction.CancelRecovery)
            assertTrue(notifier.cancelCalls >= 1)
        }

    @Test
    fun `error mapping redacts user media paths from diagnostics and UI details`() =
        runTest(mainDispatcherRule.dispatcher) {
            val store = InMemoryDeviceStore().apply { upsert(sampleDevice(id = "dev-1")) }
            val gateway = FakeFileRecoveryGateway().apply {
                savedDestination = "content://tree/backup" to "Backup"
            }
            val secretItem = sampleMediaItem(
                "/sdcard/Android/media/com.whatsapp/WhatsApp/Media/private_passport_scan.jpg",
                3_000L
            )
            gateway.mediaFolders = listOf(
                MediaFolderSummary(
                    "WhatsApp Media",
                    "/sdcard/Android/media/com.whatsapp/WhatsApp/Media",
                    1,
                    3_000L,
                    100L,
                    secretItem,
                    listOf(secretItem)
                )
            )
            gateway.beforePull = { _, _ ->
                throw AdbClientException(
                    AdbFailure.TransportError(
                        "Failed on /sdcard/Android/media/com.whatsapp/WhatsApp/Media/" +
                            "private_passport_scan.jpg"
                    )
                )
            }
            val logged = ArrayList<Triple<String, String, LogLevel>>()
            val vm = FileRecoveryViewModel(
                deviceId = "dev-1",
                deviceStore = store,
                gateway = gateway,
                recordDiagnosticEvent = { cat, msg, lvl -> logged += Triple(cat, msg, lvl) }
            )

            vm.onAction(FileRecoveryAction.LoadFiles)
            advanceUntilIdle()
            vm.onAction(FileRecoveryAction.ToggleSelectAllFolders)
            vm.onAction(FileRecoveryAction.StartCopy)
            advanceUntilIdle()

            val details = vm.uiState.value.error?.details.orEmpty()
            assertFalse("Filename leaked: $details", details.contains("private_passport_scan.jpg"))
            assertTrue(logged.isNotEmpty())
            logged.forEach { (_, msg, _) ->
                assertFalse("Filename leaked: $msg", msg.contains("private_passport_scan.jpg"))
                assertFalse("Path leaked: $msg", msg.contains("com.whatsapp"))
            }

            gateway.scanFailure = IOException("Connection reset by peer")
            vm.onAction(FileRecoveryAction.Refresh)
            advanceUntilIdle()
            assertNotNull(vm.uiState.value.error)

            gateway.scanFailure = null
            vm.onAction(FileRecoveryAction.ErrorFix(ErrorFixAction.Retry))
            advanceUntilIdle()
            assertNull(vm.uiState.value.error)
        }
}

@OptIn(ExperimentalCoroutinesApi::class)
class FileRecoveryExplorerMediaTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `advanced explorer fetches media thumbnails lazily and opens lightbox with fallback`() =
        runTest(mainDispatcherRule.dispatcher) {
            val store = InMemoryDeviceStore().apply { upsert(sampleDevice(id = "dev-1")) }
            val imgPath = "/sdcard/DCIM/photo.jpg"
            val vidPath = "/sdcard/DCIM/clip.mp4"
            val docPath = "/sdcard/DCIM/notes.txt"
            val dirPath = "/sdcard/DCIM/Sub"
            val gateway = FakeFileRecoveryGateway().apply {
                directoryEntries["/sdcard"] = listOf(
                    ExplorerEntry("photo.jpg", imgPath, false, 4_000L, 500L),
                    ExplorerEntry("clip.mp4", vidPath, false, 9_000L, 400L),
                    ExplorerEntry("notes.txt", docPath, false, 200L, 300L),
                    ExplorerEntry("Sub", dirPath, true, 0L, 200L)
                )
                thumbnails[imgPath] = byteArrayOf(1, 2, 3)
                thumbnails[vidPath] = byteArrayOf(4, 5, 6)
                fullPreviews[imgPath] = byteArrayOf(9, 8, 7)
            }
            val vm = FileRecoveryViewModel("dev-1", store, gateway)

            vm.onAction(FileRecoveryAction.SetMode(RecoveryMode.ADVANCED))
            advanceUntilIdle()

            vm.onThumbnailRequested(imgPath)
            vm.onThumbnailRequested(vidPath)
            vm.onThumbnailRequested(docPath)
            vm.onThumbnailRequested(dirPath)
            advanceUntilIdle()

            val entries = vm.uiState.value.explorerEntries.associateBy { it.entry.remotePath }
            assertEquals(
                listOf(1.toByte(), 2.toByte(), 3.toByte()),
                entries[imgPath]?.thumbnail?.bytes?.toList()
            )
            assertEquals(
                listOf(4.toByte(), 5.toByte(), 6.toByte()),
                entries[vidPath]?.thumbnail?.bytes?.toList()
            )
            assertNull(entries[docPath]?.thumbnail)
            assertNull(entries[dirPath]?.thumbnail)

            val imgItem = entries.getValue(imgPath).mediaItemOrNull()!!
            vm.onAction(FileRecoveryAction.OpenLightbox(imgItem))
            runCurrent()
            assertEquals(
                listOf(1.toByte(), 2.toByte(), 3.toByte()),
                vm.uiState.value.lightbox?.fallbackThumbnail?.bytes?.toList()
            )
            advanceUntilIdle()
            assertEquals(
                listOf(9.toByte(), 8.toByte(), 7.toByte()),
                vm.uiState.value.lightbox?.previewBytes?.bytes?.toList()
            )
            assertFalse(vm.uiState.value.lightbox?.isLoading ?: true)
        }

    @Test
    fun `thumbnail cache hydrates on album re-entry, retries failed fetches, and cleans up`() =
        runTest(mainDispatcherRule.dispatcher) {
            val cacheDir = Files.createTempDirectory("velocast_thumb_test").toFile()
            try {
                val (vm, gateway, photos) = createThumbnailCacheHarness(
                    cacheDir = cacheDir,
                    ioDispatcher = mainDispatcherRule.dispatcher
                )
                val (photo1, photo2) = photos
                advanceUntilIdle()
                vm.onAction(FileRecoveryAction.LoadFiles)
                advanceUntilIdle()
                vm.onAction(FileRecoveryAction.OpenAlbum("/sdcard/DCIM/Camera"))

                vm.onThumbnailRequested(photo1.remotePath)
                vm.onThumbnailRequested(photo2.remotePath)
                advanceUntilIdle()
                assertEquals(1, gateway.thumbFetchCounts[photo1.remotePath])
                assertEquals(1, gateway.thumbFetchCounts[photo2.remotePath])
                assertNotNull(vm.uiState.value.albumItems.first { it.item == photo1 }.thumbnail)
                assertNull(vm.uiState.value.albumItems.first { it.item == photo2 }.thumbnail)
                assertTrue(cacheDir.listFiles().orEmpty().isNotEmpty())

                // Failed fetch can retry once available
                gateway.thumbnails[photo2.remotePath] = byteArrayOf(5, 6, 7, 8)
                vm.onThumbnailRequested(photo2.remotePath)
                advanceUntilIdle()
                assertEquals(2, gateway.thumbFetchCounts[photo2.remotePath])
                assertNotNull(vm.uiState.value.albumItems.first { it.item == photo2 }.thumbnail)

                // Re-open album: thumbnails immediately hydrated with zero gateway reload
                vm.onAction(FileRecoveryAction.CloseAlbum)
                vm.onAction(FileRecoveryAction.OpenAlbum("/sdcard/DCIM/Camera"))
                assertNotNull(vm.uiState.value.albumItems.first { it.item == photo1 }.thumbnail)
                assertNotNull(vm.uiState.value.albumItems.first { it.item == photo2 }.thumbnail)
                vm.onThumbnailRequested(photo1.remotePath)
                advanceUntilIdle()
                assertEquals(1, gateway.thumbFetchCounts[photo1.remotePath])

                // Explicit Refresh and device switch clear cache and delete disk files
                vm.onAction(FileRecoveryAction.Refresh)
                advanceUntilIdle()
                assertFalse(cacheDir.exists())
                vm.onAction(FileRecoveryAction.OpenAlbum("/sdcard/DCIM/Camera"))
                assertNull(vm.uiState.value.albumItems.first { it.item == photo1 }.thumbnail)
                vm.onThumbnailRequested(photo1.remotePath)
                advanceUntilIdle()
                assertEquals(2, gateway.thumbFetchCounts[photo1.remotePath])

                vm.onAction(FileRecoveryAction.SelectDevice("dev-2"))
                advanceUntilIdle()
                assertFalse(cacheDir.exists())
            } finally {
                cacheDir.deleteRecursively()
            }
        }

    @Test
    fun `directory size cache hydrates explorer re-entry and clears on refresh`() =
        runTest(mainDispatcherRule.dispatcher) {
            val store = InMemoryDeviceStore().apply { upsert(sampleDevice(id = "dev-1")) }
            val gateway = FakeFileRecoveryGateway().apply {
                directoryEntries["/sdcard"] = listOf(
                    ExplorerEntry("DCIM", "/sdcard/DCIM", true, 0L, 500L),
                    ExplorerEntry("photo.jpg", "/sdcard/photo.jpg", false, 512L, 400L)
                )
                directoryEntries["/sdcard/DCIM"] = listOf(
                    ExplorerEntry("Camera", "/sdcard/DCIM/Camera", true, 0L, 500L)
                )
                directoryUsage["/sdcard/DCIM"] = AdbDirectoryUsage(4_096L, 3)
                directoryUsage["/sdcard/DCIM/Camera"] = AdbDirectoryUsage(2_048L, 2)
                thumbnails["/sdcard/photo.jpg"] = byteArrayOf(9, 8, 7)
            }
            val vm = FileRecoveryViewModel("dev-1", store, gateway)
            advanceUntilIdle()

            vm.onAction(FileRecoveryAction.SetMode(RecoveryMode.ADVANCED))
            advanceUntilIdle()
            assertEquals(1, gateway.measureDirCounts["/sdcard/DCIM"])
            vm.onThumbnailRequested("/sdcard/photo.jpg")
            advanceUntilIdle()
            assertEquals(1, gateway.thumbFetchCounts["/sdcard/photo.jpg"])

            // Navigate into DCIM, then back up to /sdcard: both size and thumbnail come from cache
            vm.onAction(FileRecoveryAction.OpenExplorerDir("/sdcard/DCIM"))
            advanceUntilIdle()
            vm.onAction(FileRecoveryAction.NavigateExplorerUp)
            advanceUntilIdle()

            val dcimRow = vm.uiState.value.explorerEntries.first { it.entry.name == "DCIM" }
            val photoRow = vm.uiState.value.explorerEntries.first { it.entry.name == "photo.jpg" }
            assertFalse(dcimRow.isCalculatingSize)
            assertEquals(4_096L, dcimRow.calculatedSizeBytes)
            assertEquals(3, dcimRow.calculatedItemCount)
            assertNotNull(photoRow.thumbnail)
            assertEquals(1, gateway.measureDirCounts["/sdcard/DCIM"])
            assertEquals(1, gateway.thumbFetchCounts["/sdcard/photo.jpg"])

            // Explicit Refresh clears both caches and re-measures
            vm.onAction(FileRecoveryAction.Refresh)
            advanceUntilIdle()
            assertEquals(2, gateway.measureDirCounts["/sdcard/DCIM"])
            assertNull(
                vm.uiState.value.explorerEntries.first { it.entry.name == "photo.jpg" }.thumbnail
            )
        }

    @Test
    fun `cross-album photo selection persists across CloseAlbum and deduplicates batch copy`() =
        runTest(mainDispatcherRule.dispatcher) {
            val (vm, gateway, items) = createCrossAlbumHarness()
            val (cam1, cam2, dl1) = items
            advanceUntilIdle()
            vm.onAction(FileRecoveryAction.LoadFiles)
            advanceUntilIdle()

            // Select cam1 inside Camera, back out, selection is preserved
            vm.onAction(FileRecoveryAction.OpenAlbum("/sdcard/DCIM/Camera"))
            vm.onAction(FileRecoveryAction.TogglePhotoSelection(cam1.remotePath))
            vm.onAction(FileRecoveryAction.CloseAlbum)
            assertNull(vm.uiState.value.openAlbumPath)
            assertEquals(1, vm.uiState.value.selectedPhotoCount)
            assertEquals(1_000L, vm.uiState.value.selectedPhotoBytes)
            assertEquals(1, vm.uiState.value.activeSelectionCount)

            // Open Download, select dl1, back out, re-open Camera and verify cam1 still selected
            vm.onAction(FileRecoveryAction.OpenAlbum("/sdcard/Download"))
            vm.onAction(FileRecoveryAction.TogglePhotoSelection(dl1.remotePath))
            vm.onAction(FileRecoveryAction.CloseAlbum)
            assertEquals(2, vm.uiState.value.selectedPhotoCount)
            assertEquals(4_000L, vm.uiState.value.selectedPhotoBytes)

            vm.onAction(FileRecoveryAction.OpenAlbum("/sdcard/DCIM/Camera"))
            assertTrue(vm.uiState.value.albumItems.first { it.item == cam1 }.isSelected)
            assertFalse(vm.uiState.value.albumItems.first { it.item == cam2 }.isSelected)
            vm.onAction(FileRecoveryAction.CloseAlbum)

            // Also select whole Camera folder; StartCopy deduplicates cam1
            vm.onAction(FileRecoveryAction.ToggleFolderSelection("/sdcard/DCIM/Camera"))
            vm.onAction(FileRecoveryAction.StartCopy)
            advanceUntilIdle()
            assertEquals(
                listOf(cam1.remotePath, cam2.remotePath, dl1.remotePath),
                gateway.pulledPaths
            )
            assertEquals(RecoveryTransferPhase.COMPLETED, vm.uiState.value.transferPhase)

            // Discard at root clears both selected folders and cross-album photos
            vm.onAction(FileRecoveryAction.DiscardFolderSelection)
            assertEquals(0, vm.uiState.value.selectedFolderCount)
            assertEquals(0, vm.uiState.value.selectedPhotoCount)
            assertTrue(vm.uiState.value.selectedMediaItems.isEmpty())
        }

    @Test
    fun `device backup requires confirmation before exporting`() =
        runTest(mainDispatcherRule.dispatcher) {
            val store = InMemoryDeviceStore().apply { upsert(sampleDevice(id = "dev-1")) }
            val gateway = FakeFileRecoveryGateway().apply {
                savedDestination = "content://tree/backup" to "Backup"
                backupResults[DeviceDataBackupKind.CONTACTS] =
                    DeviceDataBackupResult(DeviceDataBackupKind.CONTACTS, primaryCount = 42)
            }
            val vm = FileRecoveryViewModel("dev-1", store, gateway)
            advanceUntilIdle()

            vm.onAction(FileRecoveryAction.RequestDeviceBackup(DeviceDataBackupKind.CONTACTS))
            assertEquals(
                DeviceDataBackupKind.CONTACTS,
                vm.uiState.value.pendingBackupConfirmation
            )
            assertEquals(DeviceBackupStatusUi.Idle, vm.uiState.value.contactsBackupState)

            vm.onAction(FileRecoveryAction.DismissBackupConfirmation)
            assertNull(vm.uiState.value.pendingBackupConfirmation)
            assertEquals(DeviceBackupStatusUi.Idle, vm.uiState.value.contactsBackupState)

            vm.onAction(FileRecoveryAction.RequestDeviceBackup(DeviceDataBackupKind.CONTACTS))
            vm.onAction(FileRecoveryAction.ConfirmDeviceBackup)
            advanceUntilIdle()

            assertNull(vm.uiState.value.pendingBackupConfirmation)
            val completed = vm.uiState.value.contactsBackupState as DeviceBackupStatusUi.Completed
            assertEquals(42, completed.result.primaryCount)
        }

    @Test
    fun `double back guard requires second press within 2000ms window`() {
        var now = 10_000L
        val guard = DoubleBackGuard(nowMs = { now })

        assertFalse(guard.onBackPressed())
        now += 2_001L
        assertFalse(guard.onBackPressed())
        now += 1_999L
        assertTrue(guard.onBackPressed())
        now += 500L
        assertFalse(guard.onBackPressed())
    }

    @Test
    fun `retry scanMediaFolders preserves thumbnail cache while explicit refresh clears it`() =
        runTest(mainDispatcherRule.dispatcher) {
            val cacheDir = Files.createTempDirectory("velocast_retry_scan_test").toFile()
            try {
                val (vm, gateway, photos) = createThumbnailCacheHarness(
                    cacheDir = cacheDir,
                    ioDispatcher = mainDispatcherRule.dispatcher
                )
                val (photo1, _) = photos
                advanceUntilIdle()
                vm.onAction(FileRecoveryAction.LoadFiles)
                advanceUntilIdle()
                vm.onThumbnailRequested(photo1.remotePath)
                advanceUntilIdle()
                assertEquals(1, gateway.thumbFetchCounts[photo1.remotePath])
                assertNotNull(vm.uiState.value.mediaFolders.first().coverThumbnail)

                // Re-running LoadFiles (e.g., retry scan) must NOT wipe cached thumbnails.
                vm.onAction(FileRecoveryAction.LoadFiles)
                advanceUntilIdle()
                assertNotNull(vm.uiState.value.mediaFolders.first().coverThumbnail)
                vm.onThumbnailRequested(photo1.remotePath)
                advanceUntilIdle()
                assertEquals(1, gateway.thumbFetchCounts[photo1.remotePath])
            } finally {
                cacheDir.deleteRecursively()
            }
        }

    @Test
    fun `thumbnail coordinator pauses during active lightbox preview and media scan`() =
        runTest(mainDispatcherRule.dispatcher) {
            val store = InMemoryDeviceStore().apply { upsert(sampleDevice(id = "dev-1")) }
            val photo1 = sampleMediaItem("/sdcard/DCIM/Camera/IMG_1.jpg", 1_000L)
            val photo2 = sampleMediaItem("/sdcard/DCIM/Camera/IMG_2.jpg", 2_000L)
            val previewGate = CompletableDeferred<Unit>()
            val scanGate = CompletableDeferred<Unit>()
            val gateway = FakeFileRecoveryGateway().apply {
                mediaFolders = listOf(
                    MediaFolderSummary(
                        name = "Camera",
                        remotePath = "/sdcard/DCIM/Camera",
                        itemCount = 2,
                        totalBytes = 3_000L,
                        latestModifiedEpochSeconds = 1_700_000_000L,
                        coverItem = photo1,
                        items = listOf(photo1, photo2)
                    )
                )
                thumbnails[photo1.remotePath] = byteArrayOf(1, 2, 3)
                thumbnails[photo2.remotePath] = byteArrayOf(4, 5, 6)
                fullPreviews[photo1.remotePath] = byteArrayOf(9, 8, 7)
                beforeFullPreview = { previewGate.await() }
            }
            val vm = FileRecoveryViewModel(
                deviceId = "dev-1",
                deviceStore = store,
                gateway = gateway,
                ioDispatcher = mainDispatcherRule.dispatcher
            )
            advanceUntilIdle()
            vm.onAction(FileRecoveryAction.LoadFiles)
            advanceUntilIdle()
            vm.onAction(FileRecoveryAction.OpenAlbum("/sdcard/DCIM/Camera"))

            // While Lightbox full preview is loading, background thumbnail fetches must be paused.
            vm.onAction(FileRecoveryAction.OpenLightbox(photo1))
            runCurrent()
            assertTrue(vm.uiState.value.lightbox?.isLoading == true)
            vm.onThumbnailRequested(photo2.remotePath)
            runCurrent()
            assertEquals(null, gateway.thumbFetchCounts[photo2.remotePath])

            // Complete Lightbox preview -> background thumbnails resume on next request.
            previewGate.complete(Unit)
            advanceUntilIdle()
            assertFalse(vm.uiState.value.lightbox?.isLoading ?: true)
            vm.onAction(FileRecoveryAction.DismissLightbox)

            // While a media scan is active, background thumbnail fetches must also be paused.
            gateway.beforeScan = { scanGate.await() }
            vm.onAction(FileRecoveryAction.LoadFiles)
            runCurrent()
            assertTrue(vm.uiState.value.isScanningMedia)
            vm.onThumbnailRequested(photo2.remotePath)
            runCurrent()
            assertEquals(null, gateway.thumbFetchCounts[photo2.remotePath])

            scanGate.complete(Unit)
            advanceUntilIdle()
            vm.onAction(FileRecoveryAction.OpenAlbum("/sdcard/DCIM/Camera"))
            vm.onThumbnailRequested(photo2.remotePath)
            advanceUntilIdle()
            assertEquals(1, gateway.thumbFetchCounts[photo2.remotePath])
        }

    @Test
    fun `session-scoped keep-alive pings only while Files screen is active`() =
        runTest(mainDispatcherRule.dispatcher) {
            val store = InMemoryDeviceStore().apply { upsert(sampleDevice(id = "dev-1")) }
            val gateway = FakeFileRecoveryGateway()
            val vm = FileRecoveryViewModel(
                deviceId = "dev-1",
                deviceStore = store,
                gateway = gateway,
                keepAliveIntervalMs = 8_000L,
                ioDispatcher = mainDispatcherRule.dispatcher
            )
            runCurrent()

            advanceTimeBy(16_500L)
            runCurrent()
            assertEquals(0, gateway.keepAlivePingCount)

            vm.setScreenActive(true)
            advanceTimeBy(8_000L)
            runCurrent()
            assertEquals(1, gateway.keepAlivePingCount)

            advanceTimeBy(8_000L)
            runCurrent()
            assertEquals(2, gateway.keepAlivePingCount)

            // Leaving Files cancels the heartbeat immediately.
            vm.setScreenActive(false)
            advanceTimeBy(24_000L)
            runCurrent()
            assertEquals(2, gateway.keepAlivePingCount)
        }

    @Test
    fun `refresh clears old thumbnails and writes new refreshed thumbnails without disk race`() =
        runTest(mainDispatcherRule.dispatcher) {
            val cacheDir = Files.createTempDirectory("velocast_thumb_refresh_race").toFile()
            try {
                val (vm, gateway, photos) = createThumbnailCacheHarness(
                    cacheDir = cacheDir,
                    ioDispatcher = mainDispatcherRule.dispatcher
                )
                val (photo1, photo2) = photos
                gateway.thumbnails[photo2.remotePath] = byteArrayOf(9, 9, 9, 9)
                advanceUntilIdle()
                vm.onAction(FileRecoveryAction.LoadFiles)
                advanceUntilIdle()
                vm.onAction(FileRecoveryAction.OpenAlbum("/sdcard/DCIM/Camera"))

                // Seed disk cache with old photo1 thumbnail.
                vm.onThumbnailRequested(photo1.remotePath)
                advanceUntilIdle()
                assertEquals(1, cacheDir.listFiles().orEmpty().size)

                // Start an in-flight fetch for photo2 that stalls until after Refresh.
                val staleGate = CompletableDeferred<Unit>()
                gateway.beforeFetchThumbnail = { item ->
                    if (item.remotePath == photo2.remotePath) {
                        staleGate.await()
                    }
                }
                vm.onThumbnailRequested(photo2.remotePath)
                runCurrent()

                // Update backend thumbnails and trigger explicit Refresh, then immediately request photo1.
                gateway.thumbnails[photo1.remotePath] = byteArrayOf(7, 7, 7, 7)
                gateway.thumbnails[photo2.remotePath] = byteArrayOf(8, 8, 8, 8)
                vm.onAction(FileRecoveryAction.Refresh)
                runCurrent()
                vm.onAction(FileRecoveryAction.OpenAlbum("/sdcard/DCIM/Camera"))
                vm.onThumbnailRequested(photo1.remotePath)

                // Release the pre-refresh in-flight fetch; it must be dropped.
                staleGate.complete(Unit)
                advanceUntilIdle()

                val refreshedPhoto1 = vm.uiState.value.albumItems.first { it.item == photo1 }
                val stalePhoto2 = vm.uiState.value.albumItems.first { it.item == photo2 }
                assertEquals(listOf<Byte>(7, 7, 7, 7), refreshedPhoto1.thumbnail?.bytes?.toList())
                assertNull(stalePhoto2.thumbnail)
                assertTrue(cacheDir.exists())
                assertEquals(1, cacheDir.listFiles().orEmpty().size)

                // Subsequent request for photo2 fetches the fresh thumbnail cleanly.
                gateway.beforeFetchThumbnail = {}
                vm.onThumbnailRequested(photo2.remotePath)
                advanceUntilIdle()
                val refreshedPhoto2 = vm.uiState.value.albumItems.first { it.item == photo2 }
                assertEquals(listOf<Byte>(8, 8, 8, 8), refreshedPhoto2.thumbnail?.bytes?.toList())
            } finally {
                cacheDir.deleteRecursively()
            }
        }

    @Test
    fun `access revoked in file recovery shows repair and remove and remove deletes device`() =
        runTest(mainDispatcherRule.dispatcher) {
            val store = InMemoryDeviceStore().apply {
                upsert(sampleDevice(id = "dev-revoked", displayName = "Pixel 4a"))
            }
            val gateway = FakeFileRecoveryGateway().apply {
                scanFailure = AdbClientException(
                    AdbFailure.AccessRevoked("Access was revoked on the host device.")
                )
            }
            var disconnectCalls = 0
            val vm = FileRecoveryViewModel(
                deviceId = "dev-revoked",
                deviceStore = store,
                gateway = gateway,
                disconnectSessionAction = { disconnectCalls += 1 }
            )
            runCurrent()

            vm.onAction(FileRecoveryAction.LoadFiles)
            advanceUntilIdle()

            val error = vm.uiState.value.error
            assertNotNull(error)
            assertEquals(R.string.error_cause_access_revoked, error?.causeMessageRes)
            assertEquals(ErrorFixAction.OpenAddDevice, error?.fixAction)
            assertEquals(ErrorFixAction.RemoveDevice, error?.companionAction)
            assertNotNull(
                "Device must never be auto-deleted on revocation",
                store.get("dev-revoked")
            )

            vm.onAction(FileRecoveryAction.ErrorFix(ErrorFixAction.RemoveDevice))
            advanceUntilIdle()

            assertEquals(1, disconnectCalls)
            assertNull(store.get("dev-revoked"))
            assertNull(vm.uiState.value.error)
            assertEquals(FileRecoveryEvent.DeviceRemoved, vm.events.first())
        }
}

private fun createThumbnailCacheHarness(
    cacheDir: java.io.File,
    ioDispatcher: CoroutineDispatcher = kotlinx.coroutines.Dispatchers.IO
): Triple<
    FileRecoveryViewModel,
    FakeFileRecoveryGateway,
    Pair<RecoverableFileItem, RecoverableFileItem>
    > {
    val store = InMemoryDeviceStore().apply {
        upsert(sampleDevice(id = "dev-1"))
        upsert(sampleDevice(id = "dev-2"))
    }
    val photo1 = sampleMediaItem("/sdcard/DCIM/Camera/IMG_1.jpg", 1_000L)
    val photo2 = sampleMediaItem("/sdcard/DCIM/Camera/IMG_2.jpg", 2_000L)
    val gateway = FakeFileRecoveryGateway().apply {
        mediaFolders = listOf(
            MediaFolderSummary(
                name = "Camera",
                remotePath = "/sdcard/DCIM/Camera",
                itemCount = 2,
                totalBytes = 3_000L,
                latestModifiedEpochSeconds = 1_700_000_000L,
                coverItem = photo1,
                items = listOf(photo1, photo2)
            )
        )
        thumbnails[photo1.remotePath] = byteArrayOf(1, 2, 3, 4)
    }
    val vm = FileRecoveryViewModel(
        deviceId = "dev-1",
        deviceStore = store,
        gateway = gateway,
        thumbnailCacheDir = cacheDir,
        ioDispatcher = ioDispatcher
    )
    return Triple(vm, gateway, photo1 to photo2)
}

private fun createCrossAlbumHarness(): Triple<
    FileRecoveryViewModel,
    FakeFileRecoveryGateway,
    Triple<RecoverableFileItem, RecoverableFileItem, RecoverableFileItem>
    > {
    val store = InMemoryDeviceStore().apply { upsert(sampleDevice(id = "dev-1")) }
    val cam1 = sampleMediaItem("/sdcard/DCIM/Camera/IMG_1.jpg", 1_000L)
    val cam2 = sampleMediaItem("/sdcard/DCIM/Camera/IMG_2.jpg", 2_000L)
    val dl1 = sampleMediaItem("/sdcard/Download/MEME_1.png", 3_000L)
    val gateway = FakeFileRecoveryGateway().apply {
        savedDestination = "content://tree/backup" to "Backup"
        mediaFolders = listOf(
            MediaFolderSummary(
                "Camera",
                "/sdcard/DCIM/Camera",
                2,
                3_000L,
                1_700_000_000L,
                cam1,
                listOf(cam1, cam2)
            ),
            MediaFolderSummary(
                "Download",
                "/sdcard/Download",
                1,
                3_000L,
                1_700_000_100L,
                dl1,
                listOf(dl1)
            )
        )
    }
    return Triple(FileRecoveryViewModel("dev-1", store, gateway), gateway, Triple(cam1, cam2, dl1))
}

private fun folderNames(vm: FileRecoveryViewModel): List<String> =
    vm.uiState.value.mediaFolders.map { it.summary.name }

private fun assertDismissAndReopen(
    vm: FileRecoveryViewModel,
    expectedPhase: RecoveryTransferPhase
) {
    assertEquals(expectedPhase, vm.uiState.value.transferPhase)
    vm.onAction(FileRecoveryAction.DismissTransferSheet)
    assertFalse(vm.uiState.value.isTransferSheetOpen)
    assertEquals(expectedPhase, vm.uiState.value.transferPhase)
    vm.onAction(FileRecoveryAction.OpenTransferSheet)
    assertTrue(vm.uiState.value.isTransferSheetOpen)
}

private fun createMediaAlbumsGateway(): Pair<FakeFileRecoveryGateway, RecoverableFileItem> {
    val camPhoto = sampleMediaItem("/sdcard/DCIM/Camera/IMG_01.jpg", 2_000L, mtime = 300L)
    val camVideo = sampleMediaItem(
        "/sdcard/DCIM/Camera/VID_02.mp4",
        9_000L,
        RecoverableMediaKind.VIDEO,
        mtime = 500L
    )
    val waPhoto = sampleMediaItem(
        "/sdcard/WhatsApp/Media/WhatsApp Images/WA_01.jpg",
        4_000L,
        mtime = 800L
    )
    val gateway = FakeFileRecoveryGateway().apply {
        savedDestination = "content://tree/restore" to "Restore"
        mediaFolders = listOf(
            MediaFolderSummary(
                "Camera",
                "/sdcard/DCIM/Camera",
                2,
                11_000L,
                500L,
                camPhoto,
                listOf(camVideo, camPhoto)
            ),
            MediaFolderSummary(
                "WhatsApp Images",
                "/sdcard/WhatsApp/Media/WhatsApp Images",
                1,
                4_000L,
                800L,
                waPhoto,
                listOf(waPhoto)
            )
        )
        thumbnails[camPhoto.remotePath] = byteArrayOf(1, 2, 3)
        fullPreviews[camVideo.remotePath] = byteArrayOf(9, 8, 7, 6)
    }
    return gateway to camVideo
}

private fun createExplorerGateway(
    sizeGate: CompletableDeferred<Unit>
): Pair<FakeFileRecoveryGateway, List<String>> {
    val subPhoto = sampleMediaItem("/sdcard/DCIM/Camera/IMG_10.jpg", 4_000L)
    val subDoc = sampleMediaItem("/sdcard/DCIM/readme.txt", 128L, RecoverableMediaKind.DOCUMENT)
    val gateway = FakeFileRecoveryGateway().apply {
        savedDestination = "content://tree/restore" to "Restore"
        directoryEntries["/sdcard"] = listOf(
            ExplorerEntry("DCIM", "/sdcard/DCIM", true, 0L, 500L),
            ExplorerEntry("notes.txt", "/sdcard/notes.txt", false, 256L, 400L)
        )
        directoryEntries["/sdcard/DCIM"] = listOf(
            ExplorerEntry("Camera", "/sdcard/DCIM/Camera", true, 0L, 500L)
        )
        recursiveFolderItems["/sdcard/DCIM"] = listOf(subPhoto, subDoc)
        beforeMeasureDir = { path -> if (path == "/sdcard/DCIM") sizeGate.await() }
        directoryUsage["/sdcard/DCIM"] = AdbDirectoryUsage(4_128L, 2)
    }
    return gateway to listOf(subPhoto.remotePath, subDoc.remotePath)
}

private fun sampleMediaItem(
    remotePath: String,
    sizeBytes: Long,
    kind: RecoverableMediaKind = RecoverableMediaKind.IMAGE,
    mtime: Long = 1_700_000_000L
): RecoverableFileItem = RecoverableFileItem(
    remotePath = remotePath,
    name = remotePath.substringAfterLast('/'),
    parentFolder = remotePath.substringBeforeLast('/').substringAfterLast('/'),
    relativePath = remotePath.removePrefix("/sdcard/"),
    sizeBytes = sizeBytes,
    modifiedEpochSeconds = mtime,
    mediaKind = kind
)

private class FakeFileRecoveryGateway : FileRecoveryGateway {
    var mediaFolders: List<MediaFolderSummary> = emptyList()
    val foldersByDevice = LinkedHashMap<String, List<MediaFolderSummary>>()
    val directoryEntries = LinkedHashMap<String, List<ExplorerEntry>>()
    val directoryUsage = LinkedHashMap<String, AdbDirectoryUsage>()
    val recursiveFolderItems = LinkedHashMap<String, List<RecoverableFileItem>>()
    val thumbnails = LinkedHashMap<String, ByteArray>()
    val fullPreviews = LinkedHashMap<String, ByteArray>()
    val backupResults = LinkedHashMap<DeviceDataBackupKind, DeviceDataBackupResult>()
    val restrictedBackupKinds = HashSet<DeviceDataBackupKind>()
    val pulledPaths = ArrayList<String>()
    val deletedPartials = ArrayList<String>()
    val thumbFetchCounts = HashMap<String, Int>()
    val measureDirCounts = HashMap<String, Int>()
    var savedDestination: Pair<String, String>? = null
    var savedSortPreference: Pair<RecoverySortField, Boolean>? = null
    var savedExplorerViewMode: RecoveryViewMode? = null
    var scanFailure: Throwable? = null
    var beforeScan: suspend () -> Unit = {}
    var beforeFullPreview: suspend () -> Unit = {}
    var beforePull: suspend (RecoverableFileItem, (Long, Long) -> Unit) -> Unit = { _, _ -> }
    var beforeMeasureDir: suspend (String) -> Unit = {}
    var beforeFetchThumbnail: suspend (RecoverableFileItem) -> Unit = {}
    var keepAlivePingCount: Int = 0

    override suspend fun scanMediaFolders(deviceId: String): List<MediaFolderSummary> {
        beforeScan()
        scanFailure?.let { throw it }
        return foldersByDevice[deviceId] ?: mediaFolders
    }

    override suspend fun listDirectory(deviceId: String, remoteDir: String): List<ExplorerEntry> {
        scanFailure?.let { throw it }
        return directoryEntries[remoteDir].orEmpty()
    }

    override suspend fun measureDirectory(deviceId: String, remoteDir: String): AdbDirectoryUsage {
        measureDirCounts[remoteDir] = (measureDirCounts[remoteDir] ?: 0) + 1
        beforeMeasureDir(remoteDir)
        return directoryUsage[remoteDir] ?: AdbDirectoryUsage(sizeBytes = 0L, itemCount = 0)
    }

    override suspend fun listFolderFilesRecursive(
        deviceId: String,
        remoteDir: String
    ): List<RecoverableFileItem> = recursiveFolderItems[remoteDir].orEmpty()

    override suspend fun fetchThumbnail(deviceId: String, item: RecoverableFileItem): ByteArray? {
        beforeFetchThumbnail(item)
        thumbFetchCounts[item.remotePath] = (thumbFetchCounts[item.remotePath] ?: 0) + 1
        return thumbnails[item.remotePath]
    }

    override suspend fun fetchFullPreview(deviceId: String, item: RecoverableFileItem): ByteArray? {
        beforeFullPreview()
        return fullPreviews[item.remotePath]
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

    override suspend fun exportDeviceBackup(
        deviceId: String,
        kind: DeviceDataBackupKind,
        destinationTreeUri: String
    ): DeviceDataBackupResult {
        if (kind in restrictedBackupKinds) throw DeviceDataBackupRestrictedException(kind)
        return backupResults[kind] ?: DeviceDataBackupResult(kind, primaryCount = 0)
    }

    override fun readSavedDestination(): Pair<String, String>? = savedDestination

    override fun saveDestination(treeUri: String, displayName: String) {
        savedDestination = treeUri to displayName
    }

    override fun loadSavedSortPreference(): Pair<RecoverySortField, Boolean>? = savedSortPreference

    override fun saveSortPreference(field: RecoverySortField, ascending: Boolean) {
        savedSortPreference = field to ascending
    }

    override fun loadSavedExplorerViewMode(): RecoveryViewMode? = savedExplorerViewMode

    override fun saveExplorerViewMode(mode: RecoveryViewMode) {
        savedExplorerViewMode = mode
    }

    override suspend fun deletePartialFile(item: RecoverableFileItem, destinationTreeUri: String) {
        deletedPartials += item.remotePath
    }

    override suspend fun sendKeepAlivePing(deviceId: String): Boolean {
        keepAlivePingCount += 1
        return true
    }
}

private class FakeRecoveryTransferNotifier : RecoveryTransferNotifier {
    val ongoingCalls = ArrayList<Triple<Int, Int, Int>>()
    val completedCalls = ArrayList<Pair<Int, String>>()
    val pausedCalls = ArrayList<Pair<Int, Int>>()
    val interruptedCalls = ArrayList<Pair<Int, Int>>()
    var cancelCalls: Int = 0

    override fun showOngoing(completedFiles: Int, totalFiles: Int, percent: Int) {
        ongoingCalls += Triple(completedFiles, totalFiles, percent)
    }

    override fun showCompleted(savedCount: Int, destinationLabel: String) {
        completedCalls += savedCount to destinationLabel
    }

    override fun showPaused(completedFiles: Int, totalFiles: Int) {
        pausedCalls += completedFiles to totalFiles
    }

    override fun showInterrupted(completedFiles: Int, totalFiles: Int) {
        interruptedCalls += completedFiles to totalFiles
    }

    override fun cancel() {
        cancelCalls += 1
    }
}
