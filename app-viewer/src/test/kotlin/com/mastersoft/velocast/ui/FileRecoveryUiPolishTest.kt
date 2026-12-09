@file:Suppress("MagicNumber")

package com.mastersoft.velocast.ui

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Surface
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.client.InMemoryDeviceStore
import com.mastersoft.velocast.designsystem.components.DeviceStatus
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.ui.navigation.DevicesRoute
import com.mastersoft.velocast.ui.navigation.ViewerAppDependencies
import com.mastersoft.velocast.ui.navigation.ViewerNavHost
import com.mastersoft.velocast.ui.navigation.topLevelTabIndex
import com.mastersoft.velocast.ui.screens.FileRecoveryContent
import com.mastersoft.velocast.ui.screens.FileRecoveryScreen
import com.mastersoft.velocast.ui.screens.RecoveryModeSwitch
import com.mastersoft.velocast.ui.viewmodel.DeviceBackupStatusUi
import com.mastersoft.velocast.ui.viewmodel.DeviceDataBackupKind
import com.mastersoft.velocast.ui.viewmodel.DeviceDataBackupResult
import com.mastersoft.velocast.ui.viewmodel.ExplorerEntry
import com.mastersoft.velocast.ui.viewmodel.ExplorerEntryUi
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryAction
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryGateway
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryUiState
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryViewModel
import com.mastersoft.velocast.ui.viewmodel.MediaFolderSummary
import com.mastersoft.velocast.ui.viewmodel.MediaFolderUi
import com.mastersoft.velocast.ui.viewmodel.RecoverableFileItem
import com.mastersoft.velocast.ui.viewmodel.RecoverableMediaKind
import com.mastersoft.velocast.ui.viewmodel.RecoveryMode
import com.mastersoft.velocast.ui.viewmodel.RecoveryViewMode
import com.mastersoft.velocast.ui.viewmodel.resolveRecoveryBackAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
@OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
class FileRecoveryUiPolishTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun modeSwitchHidesWhenScrollingDownAndRevealsOnScrollUpInMediaMode() {
        val folders = (1..20).map { idx ->
            sampleMediaFolder(
                name = "Album $idx",
                path = "/sdcard/Pictures/Album$idx",
                count = 10 + idx
            )
        }
        composeRule.setContent {
            VeloCastTheme(darkTheme = false, reduceMotion = true) {
                Surface(modifier = Modifier.size(412.dp, 915.dp)) {
                    Box {
                        FileRecoveryContent(
                            state = FileRecoveryUiState(
                                deviceId = "dev-1",
                                deviceName = "Pixel 4a",
                                deviceStatus = DeviceStatus.Ready,
                                mode = RecoveryMode.MEDIA,
                                viewMode = RecoveryViewMode.LIST,
                                hasLoadedMedia = true,
                                mediaFolders = folders,
                                totalMediaItemCount = folders.sumOf { it.summary.itemCount },
                                totalMediaBytes = folders.sumOf { it.summary.totalBytes }
                            ),
                            onAction = {},
                            onThumbnailRequested = {}
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Photos & Videos").assertIsDisplayed()

        composeRule.onNode(hasScrollToNodeAction()).performTouchInput {
            swipeUp(startY = bottom * 0.8f, endY = top + 120f)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Photos & Videos").assertDoesNotExist()

        composeRule.onNode(hasScrollToNodeAction()).performTouchInput {
            swipeDown(startY = top + 120f, endY = bottom * 0.8f)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Photos & Videos").assertIsDisplayed()
    }

    @Test
    fun modeSwitchHidesWhenScrollingDownAndRevealsOnScrollUpInAdvancedMode() {
        val entries = (1..24).map { idx ->
            ExplorerEntryUi(
                entry = ExplorerEntry(
                    name = "Folder$idx",
                    remotePath = "/sdcard/Folder$idx",
                    isDirectory = true,
                    sizeBytes = 0L,
                    modifiedEpochSeconds = 1_796_640_000L
                ),
                calculatedSizeBytes = 2_048L * idx,
                calculatedItemCount = idx
            )
        }
        composeRule.setContent {
            VeloCastTheme(darkTheme = false, reduceMotion = true) {
                Surface(modifier = Modifier.size(412.dp, 915.dp)) {
                    Box {
                        FileRecoveryContent(
                            state = FileRecoveryUiState(
                                deviceId = "dev-1",
                                deviceName = "Pixel 4a",
                                deviceStatus = DeviceStatus.Ready,
                                mode = RecoveryMode.ADVANCED,
                                hasLoadedExplorer = true,
                                explorerEntries = entries
                            ),
                            onAction = {},
                            onThumbnailRequested = {}
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Advanced").assertIsDisplayed()

        composeRule.onNode(hasScrollToNodeAction()).performTouchInput {
            swipeUp(startY = bottom * 0.8f, endY = top + 120f)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Advanced").assertDoesNotExist()

        composeRule.onNode(hasScrollToNodeAction()).performTouchInput {
            swipeDown(startY = top + 120f, endY = bottom * 0.8f)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Advanced").assertIsDisplayed()
    }

    @Test
    fun backupCardsHaveIdenticalHeightAndExplorerFormatsDateItemsSize() {
        val sampleDateSeconds = 1_796_640_000L
        val entry = ExplorerEntryUi(
            entry = ExplorerEntry(
                name = "Documents",
                remotePath = "/sdcard/Documents",
                isDirectory = true,
                sizeBytes = 0L,
                modifiedEpochSeconds = sampleDateSeconds
            ),
            calculatedSizeBytes = 1_048_576L,
            calculatedItemCount = 12
        )
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = 1.6f)
            ) {
                VeloCastTheme(darkTheme = false, reduceMotion = true) {
                    Surface(modifier = Modifier.size(360.dp, 915.dp)) {
                        Box {
                            FileRecoveryContent(
                                state = FileRecoveryUiState(
                                    deviceId = "dev-1",
                                    deviceName = "Pixel 4a",
                                    deviceStatus = DeviceStatus.Ready,
                                    mode = RecoveryMode.ADVANCED,
                                    hasLoadedExplorer = true,
                                    explorerEntries = listOf(entry),
                                    contactsBackupState = DeviceBackupStatusUi.Idle,
                                    smsCallsBackupState = DeviceBackupStatusUi.Completed(
                                        DeviceDataBackupResult(
                                            kind = DeviceDataBackupKind.SMS_AND_CALLS,
                                            primaryCount = 1240,
                                            secondaryCount = 87
                                        )
                                    )
                                ),
                                onAction = {},
                                onThumbnailRequested = {}
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val contactsCard = composeRule.onNodeWithText("Contacts", useUnmergedTree = false)
            .getUnclippedBoundsInRoot()
        val smsCard = composeRule.onNodeWithText("SMS & Calls", useUnmergedTree = false)
            .getUnclippedBoundsInRoot()
        assertEquals(
            contactsCard.bottom - contactsCard.top,
            smsCard.bottom - smsCard.top
        )
        val expectedDate = com.mastersoft.velocast.ui.viewmodel.formatShortTimestamp(
            sampleDateSeconds
        )
        composeRule.onNodeWithText("$expectedDate · 12 items · 1.0 MB").assertIsDisplayed()
    }

    @Test
    fun settingsLastButtonScrollsClearlyAboveFloatingNavPill() {
        val deps = ViewerAppDependencies(
            deviceStore = InMemoryDeviceStore(),
            onboardingGateway = FakeOnboardingGateway(),
            sessionGateway = FakeViewerSessionGateway(),
            pairingGateway = FakeViewerPairingGateway(),
            prepareGateway = FakeViewerPrepareGateway(),
            mirrorGateway = FakeViewerMirrorGateway(FakeViewerSessionGateway()),
            settingsGateway = FakeViewerSettingsGateway(),
            diagnosticsGateway = FakeViewerDiagnosticsGateway()
        )
        val compactSize = WindowSizeClass.calculateFromSize(DpSize(412.dp, 915.dp))
        composeRule.setContent {
            VeloCastTheme(reduceMotion = true) {
                ViewerNavHost(
                    windowSizeClass = compactSize,
                    dependencies = deps,
                    startDestination = DevicesRoute
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Settings").performClick()
        composeRule.waitForIdle()

        composeRule.onNode(hasScrollAction()).performTouchInput {
            swipeUp()
            swipeUp()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Privacy & licences").assertIsDisplayed()
        val buttonBounds = composeRule.onNodeWithText("Privacy & licences")
            .getUnclippedBoundsInRoot()
        val navTabBounds = composeRule.onNode(
            hasText("Settings") and
                SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
        ).getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Privacy & licences bottom (${buttonBounds.bottom}) above nav tab (${navTabBounds.top})",
            buttonBounds.bottom < navTabBounds.top
        )
    }

    @Test
    fun animatedModeSwitchAndDirectionalTabTransitionsWorkWithMotionEnabled() {
        val deps = ViewerAppDependencies(
            deviceStore = InMemoryDeviceStore(),
            onboardingGateway = FakeOnboardingGateway(),
            sessionGateway = FakeViewerSessionGateway(),
            pairingGateway = FakeViewerPairingGateway(),
            prepareGateway = FakeViewerPrepareGateway(),
            mirrorGateway = FakeViewerMirrorGateway(FakeViewerSessionGateway()),
            settingsGateway = FakeViewerSettingsGateway().apply {
                featureFlags.setFileRecoveryEnabled(true)
            },
            diagnosticsGateway = FakeViewerDiagnosticsGateway()
        )
        val compactSize = WindowSizeClass.calculateFromSize(DpSize(412.dp, 915.dp))
        composeRule.setContent {
            VeloCastTheme(reduceMotion = false) {
                ViewerNavHost(
                    windowSizeClass = compactSize,
                    dependencies = deps,
                    startDestination = DevicesRoute
                )
            }
        }
        composeRule.waitForIdle()
        assertEquals(null, topLevelTabIndex(null))

        composeRule.onNodeWithText("Files").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Advanced").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Settings").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Auto-connect on launch").assertIsDisplayed()
    }

    @Test
    fun recoveryModeSwitchTogglesBetweenMediaAndAdvancedWithSlidingPill() {
        val modeState = androidx.compose.runtime.mutableStateOf(RecoveryMode.MEDIA)
        composeRule.setContent {
            VeloCastTheme(reduceMotion = false) {
                RecoveryModeSwitch(
                    mode = modeState.value,
                    onSelectMode = { modeState.value = it }
                )
            }
        }
        composeRule.onNodeWithText("Advanced").performClick()
        composeRule.waitForIdle()
        assertEquals(RecoveryMode.ADVANCED, modeState.value)

        composeRule.onNodeWithText("Photos & Videos").performClick()
        composeRule.waitForIdle()
        assertEquals(RecoveryMode.MEDIA, modeState.value)
    }

    @Test
    fun explorerNormalModeHidesCheckboxesAndDispatchesTapAndHoldActions() {
        val actions = mutableListOf<FileRecoveryAction>()
        val entries = sampleExplorerEntries()
        composeRule.setContent {
            VeloCastTheme(darkTheme = false, reduceMotion = true) {
                Surface(modifier = Modifier.size(412.dp, 915.dp)) {
                    FileRecoveryContent(
                        state = FileRecoveryUiState(
                            deviceId = "dev-1",
                            deviceName = "Pixel 4a",
                            deviceStatus = DeviceStatus.Ready,
                            mode = RecoveryMode.ADVANCED,
                            explorerViewMode = RecoveryViewMode.LIST,
                            hasLoadedExplorer = true,
                            explorerEntries = entries
                        ),
                        onAction = { actions += it },
                        onThumbnailRequested = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val checkboxNodes = composeRule.onAllNodes(
            SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox),
            useUnmergedTree = true
        ).fetchSemanticsNodes()
        assertEquals(0, checkboxNodes.size)

        composeRule.onNodeWithText("Docs").performClick()
        composeRule.onNodeWithText("photo.jpg").performClick()
        composeRule.onNodeWithText("notes.txt").performClick()
        composeRule.onNodeWithText("Docs").performTouchInput { longClick() }
        composeRule.waitForIdle()

        assertEquals(
            listOf(
                FileRecoveryAction.OpenExplorerDir("/sdcard/Docs"),
                FileRecoveryAction.OpenLightbox(
                    entries[1].mediaItemOrNull() ?: error("Expected media item")
                ),
                FileRecoveryAction.ToggleExplorerSelection("/sdcard/notes.txt"),
                FileRecoveryAction.ToggleExplorerSelection("/sdcard/Docs")
            ),
            actions
        )
    }

    @Test
    fun explorerSelectionModeShowsTrailingCheckboxesAndTogglesOnTap() {
        val actions = mutableListOf<FileRecoveryAction>()
        val entries = sampleExplorerEntries().mapIndexed { index, item ->
            if (index == 0) item.copy(isSelected = true) else item
        }
        composeRule.setContent {
            VeloCastTheme(darkTheme = false, reduceMotion = true) {
                Surface(modifier = Modifier.size(412.dp, 915.dp)) {
                    FileRecoveryContent(
                        state = FileRecoveryUiState(
                            deviceId = "dev-1",
                            deviceName = "Pixel 4a",
                            deviceStatus = DeviceStatus.Ready,
                            mode = RecoveryMode.ADVANCED,
                            explorerViewMode = RecoveryViewMode.LIST,
                            hasLoadedExplorer = true,
                            explorerEntries = entries,
                            selectedExplorerPaths = setOf("/sdcard/Docs")
                        ),
                        onAction = { actions += it },
                        onThumbnailRequested = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val checkboxNodes = composeRule.onAllNodes(
            SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox),
            useUnmergedTree = true
        ).fetchSemanticsNodes()
        assertEquals(3, checkboxNodes.size)

        composeRule.onNodeWithText("Docs").performClick()
        composeRule.onNodeWithText("photo.jpg").performClick()
        composeRule.waitForIdle()

        assertEquals(
            listOf(
                FileRecoveryAction.ToggleExplorerSelection("/sdcard/Docs"),
                FileRecoveryAction.ToggleExplorerSelection("/sdcard/photo.jpg")
            ),
            actions
        )
    }

    @Test
    fun explorerGridModeMatchesHoldToSelectModel() {
        val actions = mutableListOf<FileRecoveryAction>()
        val entries = sampleExplorerEntries()
        val selectedState = androidx.compose.runtime.mutableStateOf(emptySet<String>())
        composeRule.setContent {
            VeloCastTheme(darkTheme = false, reduceMotion = true) {
                Surface(modifier = Modifier.size(412.dp, 915.dp)) {
                    val selected = selectedState.value
                    FileRecoveryContent(
                        state = FileRecoveryUiState(
                            deviceId = "dev-1",
                            deviceName = "Pixel 4a",
                            deviceStatus = DeviceStatus.Ready,
                            mode = RecoveryMode.ADVANCED,
                            explorerViewMode = RecoveryViewMode.GRID,
                            hasLoadedExplorer = true,
                            explorerEntries = entries.map {
                                it.copy(isSelected = it.entry.remotePath in selected)
                            },
                            selectedExplorerPaths = selected
                        ),
                        onAction = { actions += it },
                        onThumbnailRequested = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val checkboxMatcher = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox)
        assertEquals(0, composeRule.onAllNodes(checkboxMatcher).fetchSemanticsNodes().size)

        composeRule.onNodeWithText("Docs").performClick()
        composeRule.onNodeWithText("photo.jpg").performClick()
        composeRule.onNodeWithText("Docs").performTouchInput { longClick() }
        composeRule.waitForIdle()
        assertEquals(
            listOf(
                FileRecoveryAction.OpenExplorerDir("/sdcard/Docs"),
                FileRecoveryAction.OpenLightbox(entries[1].mediaItemOrNull()!!),
                FileRecoveryAction.ToggleExplorerSelection("/sdcard/Docs")
            ),
            actions
        )

        actions.clear()
        selectedState.value = setOf("/sdcard/Docs")
        composeRule.waitForIdle()
        assertEquals(3, composeRule.onAllNodes(checkboxMatcher).fetchSemanticsNodes().size)
        composeRule.onNodeWithText("photo.jpg").performClick()
        composeRule.waitForIdle()
        assertEquals(
            listOf(FileRecoveryAction.ToggleExplorerSelection("/sdcard/photo.jpg")),
            actions
        )
    }

    @Test
    fun resolveRecoveryBackActionClearsExplorerSelectionBeforeNavigatingUp() {
        val withSelectionInSubdir = FileRecoveryUiState(
            deviceId = "dev-1",
            mode = RecoveryMode.ADVANCED,
            explorerPath = "/sdcard/DCIM",
            selectedExplorerPaths = setOf("/sdcard/DCIM/photo.jpg")
        )
        assertEquals(
            FileRecoveryAction.DiscardExplorerSelection,
            resolveRecoveryBackAction(withSelectionInSubdir)
        )
        assertEquals(
            FileRecoveryAction.NavigateExplorerUp,
            resolveRecoveryBackAction(
                withSelectionInSubdir.copy(selectedExplorerPaths = emptySet())
            )
        )
        assertEquals(
            null,
            resolveRecoveryBackAction(
                FileRecoveryUiState(
                    deviceId = "dev-1",
                    mode = RecoveryMode.ADVANCED,
                    explorerPath = "/sdcard"
                )
            )
        )
    }

    @Test
    fun tappingBackupCardShowsConfirmationDialogBeforeStartingBackup() {
        val actions = ArrayList<FileRecoveryAction>()
        val pendingKind = androidx.compose.runtime.mutableStateOf<DeviceDataBackupKind?>(null)
        composeRule.setContent {
            VeloCastTheme(darkTheme = false, reduceMotion = true) {
                Surface(modifier = Modifier.size(412.dp, 915.dp)) {
                    FileRecoveryContent(
                        state = FileRecoveryUiState(
                            deviceId = "dev-1",
                            deviceName = "Pixel 4a",
                            deviceStatus = DeviceStatus.Ready,
                            mode = RecoveryMode.ADVANCED,
                            hasLoadedExplorer = true,
                            destinationLabel = "Backup",
                            pendingBackupConfirmation = pendingKind.value
                        ),
                        onAction = { action ->
                            actions += action
                            when (action) {
                                is FileRecoveryAction.RequestDeviceBackup ->
                                    pendingKind.value = action.kind

                                FileRecoveryAction.DismissBackupConfirmation,
                                FileRecoveryAction.ConfirmDeviceBackup ->
                                    pendingKind.value = null

                                else -> Unit
                            }
                        },
                        onThumbnailRequested = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Contacts").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Back up contacts?").assertIsDisplayed()
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Back up contacts?").assertDoesNotExist()

        composeRule.onNodeWithText("SMS & Calls").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Back up SMS & call logs?").assertIsDisplayed()
        composeRule.onNodeWithText("Back up").performClick()
        composeRule.waitForIdle()

        assertEquals(
            listOf(
                FileRecoveryAction.RequestDeviceBackup(DeviceDataBackupKind.CONTACTS),
                FileRecoveryAction.DismissBackupConfirmation,
                FileRecoveryAction.RequestDeviceBackup(DeviceDataBackupKind.SMS_AND_CALLS),
                FileRecoveryAction.ConfirmDeviceBackup
            ),
            actions
        )
    }

    @Test
    fun backPressWithActiveSelectionShowsDiscardWarningDialogAndAlbumBackClosesCleanly() {
        val (vm, photo) = createBackWarningTestViewModel()
        var backDispatcher: OnBackPressedDispatcher? = null

        composeRule.setContent {
            backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            VeloCastTheme(darkTheme = false, reduceMotion = true) {
                Surface(modifier = Modifier.size(412.dp, 915.dp)) {
                    FileRecoveryScreen(
                        viewModel = vm,
                        onNavigateToRescueGuide = {},
                        onNavigateToAddDevice = {},
                        onShowDiagnosticsCopied = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()
        vm.onAction(FileRecoveryAction.LoadFiles)
        composeRule.waitForIdle()
        vm.onAction(FileRecoveryAction.OpenAlbum("/sdcard/DCIM/Camera"))
        vm.onAction(FileRecoveryAction.TogglePhotoSelection(photo.remotePath))
        composeRule.waitForIdle()

        // Back inside album closes album cleanly with NO warning dialog and preserves selection
        composeRule.runOnUiThread { backDispatcher?.onBackPressed() }
        composeRule.waitForIdle()
        assertEquals(null, vm.uiState.value.openAlbumPath)
        assertEquals(1, vm.uiState.value.selectedPhotoCount)
        composeRule.onNodeWithText("Discard selection?").assertDoesNotExist()

        // Back at Photos & Videos root shows warning dialog; Keep preserves, Discard clears
        composeRule.runOnUiThread { backDispatcher?.onBackPressed() }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Discard selection?").assertIsDisplayed()
        composeRule.onNodeWithText("Keep").performClick()
        composeRule.waitForIdle()
        assertEquals(1, vm.uiState.value.selectedPhotoCount)

        composeRule.runOnUiThread { backDispatcher?.onBackPressed() }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Discard").performClick()
        composeRule.waitForIdle()
        assertEquals(0, vm.uiState.value.selectedPhotoCount)

        // Advanced mode with selection shows warning dialog on Back
        vm.onAction(FileRecoveryAction.SetMode(RecoveryMode.ADVANCED))
        composeRule.waitForIdle()
        vm.onAction(FileRecoveryAction.ToggleExplorerSelection("/sdcard/notes.txt"))
        composeRule.waitForIdle()
        composeRule.runOnUiThread { backDispatcher?.onBackPressed() }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Discard selection?").assertIsDisplayed()
        composeRule.onNodeWithText("Discard").performClick()
        composeRule.waitForIdle()
        assertTrue(vm.uiState.value.selectedExplorerPaths.isEmpty())
    }
}

private fun createBackWarningTestViewModel(): Pair<FileRecoveryViewModel, RecoverableFileItem> {
    val store = InMemoryDeviceStore().apply { upsert(sampleDevice(id = "dev-1")) }
    val photo = RecoverableFileItem(
        remotePath = "/sdcard/DCIM/Camera/IMG_1.jpg",
        name = "IMG_1.jpg",
        parentFolder = "Camera",
        relativePath = "DCIM/Camera/IMG_1.jpg",
        sizeBytes = 500_000L,
        modifiedEpochSeconds = 1_796_640_000L,
        mediaKind = RecoverableMediaKind.IMAGE
    )
    val folder = MediaFolderSummary(
        name = "Camera",
        remotePath = "/sdcard/DCIM/Camera",
        itemCount = 1,
        totalBytes = 500_000L,
        latestModifiedEpochSeconds = 1_796_640_000L,
        coverItem = photo,
        items = listOf(photo)
    )
    val gateway = StubFileRecoveryGateway(
        folders = listOf(folder),
        explorerEntries = listOf(
            ExplorerEntry("notes.txt", "/sdcard/notes.txt", false, 100L, 1_796_640_000L)
        )
    )
    return FileRecoveryViewModel("dev-1", store, gateway) to photo
}

private class StubFileRecoveryGateway(
    private val folders: List<MediaFolderSummary>,
    private val explorerEntries: List<ExplorerEntry>
) : FileRecoveryGateway {
    override suspend fun scanMediaFolders(deviceId: String): List<MediaFolderSummary> = folders

    override suspend fun listDirectory(deviceId: String, remoteDir: String): List<ExplorerEntry> =
        explorerEntries

    override suspend fun measureDirectory(
        deviceId: String,
        remoteDir: String
    ): com.mastersoft.velocast.launcher.adb.AdbDirectoryUsage =
        com.mastersoft.velocast.launcher.adb.AdbDirectoryUsage(0L, 0)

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
    ): com.mastersoft.velocast.launcher.adb.AdbSyncPullResult = error("unused")

    override suspend fun exportDeviceBackup(
        deviceId: String,
        kind: DeviceDataBackupKind,
        destinationTreeUri: String
    ): DeviceDataBackupResult = error("unused")

    override fun readSavedDestination(): Pair<String, String>? = null

    override fun saveDestination(treeUri: String, displayName: String) = Unit
}

private fun sampleExplorerEntries(): List<ExplorerEntryUi> = listOf(
    ExplorerEntryUi(
        entry = ExplorerEntry(
            name = "Docs",
            remotePath = "/sdcard/Docs",
            isDirectory = true,
            sizeBytes = 0L,
            modifiedEpochSeconds = 1_796_640_000L
        ),
        calculatedSizeBytes = 2_048L,
        calculatedItemCount = 3
    ),
    ExplorerEntryUi(
        entry = ExplorerEntry(
            name = "photo.jpg",
            remotePath = "/sdcard/photo.jpg",
            isDirectory = false,
            sizeBytes = 500_000L,
            modifiedEpochSeconds = 1_796_640_000L
        )
    ),
    ExplorerEntryUi(
        entry = ExplorerEntry(
            name = "notes.txt",
            remotePath = "/sdcard/notes.txt",
            isDirectory = false,
            sizeBytes = 1_024L,
            modifiedEpochSeconds = 1_796_640_000L
        )
    )
)

private fun sampleMediaFolder(name: String, path: String, count: Int): MediaFolderUi {
    val cover = RecoverableFileItem(
        remotePath = "$path/IMG_001.jpg",
        name = "IMG_001.jpg",
        parentFolder = name,
        relativePath = "$name/IMG_001.jpg",
        sizeBytes = 500_000L,
        modifiedEpochSeconds = 1_796_640_000L,
        mediaKind = RecoverableMediaKind.IMAGE
    )
    return MediaFolderUi(
        summary = MediaFolderSummary(
            name = name,
            remotePath = path,
            itemCount = count,
            totalBytes = count * 500_000L,
            latestModifiedEpochSeconds = 1_796_640_000L,
            coverItem = cover
        )
    )
}
