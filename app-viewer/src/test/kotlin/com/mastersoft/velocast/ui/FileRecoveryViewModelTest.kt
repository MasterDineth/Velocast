@file:Suppress("MagicNumber", "TooManyFunctions")

package com.mastersoft.velocast.ui

import com.mastersoft.velocast.FeatureFlags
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FileRecoveryViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(StandardTestDispatcher())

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
            assertEquals(listOf("WhatsApp Images", "Camera"), folderNames(vm))

            vm.onAction(FileRecoveryAction.SetSortField(RecoverySortField.SIZE))
            assertEquals(listOf("Camera", "WhatsApp Images"), folderNames(vm))
            vm.onAction(FileRecoveryAction.SetSortAscending(true))
            assertEquals(listOf("WhatsApp Images", "Camera"), folderNames(vm))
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

    private fun folderNames(vm: FileRecoveryViewModel): List<String> =
        vm.uiState.value.mediaFolders.map { it.summary.name }

    private fun createMediaAlbumsGateway(): Pair<FakeFileRecoveryGateway, RecoverableFileItem> {
        val camPhoto = sampleMediaItem("/sdcard/DCIM/Camera/IMG_01.jpg", 2_000L, mtime = 300L)
        val camVideo = sampleMediaItem(
            "/sdcard/DCIM/Camera/VID_02.mp4",
            9_000L,
            RecoverableMediaKind.VIDEO,
            mtime = 500L
        )
        val waPhoto =
            sampleMediaItem(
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
    fun `pause keeps sheet open, cancel closes sheet, and resume skips completed files`() =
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
            val secondGate = CompletableDeferred<Unit>()
            gateway.beforePull = { item, onProgress ->
                if (item.remotePath == item2.remotePath) {
                    onProgress(500L, item.sizeBytes)
                    secondGate.await()
                }
            }

            val vm = FileRecoveryViewModel("dev-1", store, gateway)
            vm.onAction(FileRecoveryAction.LoadFiles)
            advanceUntilIdle()
            vm.onAction(FileRecoveryAction.ToggleSelectAllFolders)
            vm.onAction(FileRecoveryAction.StartCopy)
            runCurrent()

            assertEquals(RecoveryTransferPhase.TRANSFERRING, vm.uiState.value.transferPhase)
            vm.onAction(FileRecoveryAction.PauseRecovery)
            runCurrent()
            assertEquals(RecoveryTransferPhase.PAUSED, vm.uiState.value.transferPhase)
            assertTrue(vm.uiState.value.isTransferSheetOpen)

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
    var savedDestination: Pair<String, String>? = null
    var scanFailure: Throwable? = null
    var beforePull: suspend (RecoverableFileItem, (Long, Long) -> Unit) -> Unit = { _, _ -> }
    var beforeMeasureDir: suspend (String) -> Unit = {}

    override suspend fun scanMediaFolders(deviceId: String): List<MediaFolderSummary> {
        scanFailure?.let { throw it }
        return foldersByDevice[deviceId] ?: mediaFolders
    }

    override suspend fun listDirectory(deviceId: String, remoteDir: String): List<ExplorerEntry> {
        scanFailure?.let { throw it }
        return directoryEntries[remoteDir].orEmpty()
    }

    override suspend fun measureDirectory(deviceId: String, remoteDir: String): AdbDirectoryUsage {
        beforeMeasureDir(remoteDir)
        return directoryUsage[remoteDir] ?: AdbDirectoryUsage(sizeBytes = 0L, itemCount = 0)
    }

    override suspend fun listFolderFilesRecursive(
        deviceId: String,
        remoteDir: String
    ): List<RecoverableFileItem> = recursiveFolderItems[remoteDir].orEmpty()

    override suspend fun fetchThumbnail(deviceId: String, item: RecoverableFileItem): ByteArray? =
        thumbnails[item.remotePath]

    override suspend fun fetchFullPreview(deviceId: String, item: RecoverableFileItem): ByteArray? =
        fullPreviews[item.remotePath]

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
}
