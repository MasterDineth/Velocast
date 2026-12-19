@file:Suppress("MagicNumber")

package com.mastersoft.velocast.ui

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.mastersoft.velocast.client.ConnectionLaunchSource
import com.mastersoft.velocast.client.CoordinatorState
import com.mastersoft.velocast.client.Device
import com.mastersoft.velocast.client.InMemoryDeviceStore
import com.mastersoft.velocast.client.ServerEndpoint
import com.mastersoft.velocast.client.SessionState
import com.mastersoft.velocast.designsystem.theme.VeloCastTheme
import com.mastersoft.velocast.launcher.adb.AdbByteStream
import com.mastersoft.velocast.launcher.adb.AdbClient
import com.mastersoft.velocast.launcher.adb.AdbClientException
import com.mastersoft.velocast.launcher.adb.AdbConnectedDevice
import com.mastersoft.velocast.launcher.adb.AdbDiscovery
import com.mastersoft.velocast.launcher.adb.AdbFailure
import com.mastersoft.velocast.launcher.adb.AdbKeyIdentity
import com.mastersoft.velocast.launcher.adb.AdbPairingResult
import com.mastersoft.velocast.launcher.adb.AdbQrPayload
import com.mastersoft.velocast.launcher.adb.AdbShellResult
import com.mastersoft.velocast.protocol.Features
import com.mastersoft.velocast.protocol.HkdfAuthenticator
import com.mastersoft.velocast.protocol.ProtocolV2
import com.mastersoft.velocast.protocol.SessionSecrets
import com.mastersoft.velocast.ui.navigation.DeviceDetailsRoute
import com.mastersoft.velocast.ui.navigation.DevicesRoute
import com.mastersoft.velocast.ui.navigation.OnboardingRoute
import com.mastersoft.velocast.ui.navigation.ViewerAppDependencies
import com.mastersoft.velocast.ui.navigation.ViewerNavHost
import com.mastersoft.velocast.ui.navigation.ViewerRoute
import com.mastersoft.velocast.ui.screens.FileRecoveryContent
import com.mastersoft.velocast.ui.viewmodel.AdbViewerPairingGateway
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryAction
import com.mastersoft.velocast.ui.viewmodel.FileRecoveryUiState
import com.mastersoft.velocast.ui.viewmodel.RecoveryProgressUi
import com.mastersoft.velocast.ui.viewmodel.RecoveryTransferPhase
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest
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
class ViewerNavigationTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun testDependencies(
        store: InMemoryDeviceStore = InMemoryDeviceStore(),
        onboardingGateway: FakeOnboardingGateway = FakeOnboardingGateway(),
        sessionGateway: FakeViewerSessionGateway = FakeViewerSessionGateway(),
        pairingGateway: FakeViewerPairingGateway = FakeViewerPairingGateway(),
        prepareGateway: FakeViewerPrepareGateway = FakeViewerPrepareGateway(),
        mirrorGateway: FakeViewerMirrorGateway = FakeViewerMirrorGateway(sessionGateway),
        settingsGateway: FakeViewerSettingsGateway = FakeViewerSettingsGateway(),
        diagnosticsGateway: FakeViewerDiagnosticsGateway = FakeViewerDiagnosticsGateway()
    ): ViewerAppDependencies = ViewerAppDependencies(
        deviceStore = store,
        onboardingGateway = onboardingGateway,
        sessionGateway = sessionGateway,
        pairingGateway = pairingGateway,
        prepareGateway = prepareGateway,
        mirrorGateway = mirrorGateway,
        settingsGateway = settingsGateway,
        diagnosticsGateway = diagnosticsGateway
    )

    @Test
    fun onboardingSkipNavigatesToDevicesEmptyState() {
        val onboardingGateway = FakeOnboardingGateway()
        val deps = testDependencies(onboardingGateway = onboardingGateway)
        val compactSize = WindowSizeClass.calculateFromSize(DpSize(412.dp, 915.dp))

        composeRule.setContent {
            VeloCastTheme(reduceMotion = true) {
                ViewerNavHost(
                    windowSizeClass = compactSize,
                    dependencies = deps,
                    startDestination = OnboardingRoute
                )
            }
        }

        composeRule.onNodeWithText("Control your devices from here").assertIsDisplayed()
        composeRule.onNodeWithText("Skip").performClick()
        composeRule.waitForIdle()

        assertEquals(1, onboardingGateway.completedCalls)
        composeRule.onNodeWithText("No paired devices yet").assertIsDisplayed()
    }

    @Test
    fun bottomBarSwitchesBetweenDevicesGuideAndSettings() {
        val deps = testDependencies()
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

        composeRule.onNodeWithText("Guide").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Find your situation").assertIsDisplayed()

        composeRule.onNodeWithText("Settings").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Connection & Stream").assertIsDisplayed()

        composeRule.onNodeWithText("Devices").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("No paired devices yet").assertIsDisplayed()
    }

    @Test
    fun rescueGuideIsReachableFromHomeEmptyStateAndAddDevice() {
        val pairingGateway = FakeViewerPairingGateway().apply {
            qrHandler = { CompletableDeferred<Device>().await() }
        }
        val deps = testDependencies(pairingGateway = pairingGateway)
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

        composeRule.onNodeWithText("Broken screen? Open Rescue guide").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Find your situation").assertIsDisplayed()

        composeRule.onNodeWithText("Devices").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Pair new device").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Screen broken on that device? Open Rescue guide")
            .performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Find your situation").assertIsDisplayed()
    }

    @Test
    fun addDeviceCodeFlowNavigatesThroughPrepareCheckToDeviceDetails() {
        val store = InMemoryDeviceStore()
        val pairingGateway = FakeViewerPairingGateway()
        pairingGateway.qrHandler = { onQr ->
            onQr(AdbQrPayload("studio-wait123456", "WaitPass1234"))
            CompletableDeferred<Device>().await()
        }
        pairingGateway.codeHandler = { host, port, _ ->
            val created = sampleDevice(
                id = "paired-pixel",
                displayName = "Bedroom Pixel",
                lastAddress = "$host:$port",
                preparedItems = emptySet()
            )
            store.upsert(created)
            created
        }
        val deps = testDependencies(store = store, pairingGateway = pairingGateway)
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

        composeRule.onNodeWithText("Pair new device").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Code").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("IP address").performTextInput("192.168.1.42")
        composeRule.onNodeWithText("Port").performTextInput("37123")
        composeRule.onNodeWithText("Pairing code").performTextInput("123456")
        composeRule.onNodeWithText("Pair").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Device setup").assertIsDisplayed()
        composeRule.onNodeWithText("Continue").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Bedroom Pixel").assertIsDisplayed()
        composeRule.onNodeWithText("Rename").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = "w960dp-h800dp-xxhdpi")
    fun expandedWindowSizeRendersListDetailTogether() {
        val store = InMemoryDeviceStore()
        store.upsert(
            sampleDevice(
                id = "dev-tablet",
                displayName = "Spare Pixel 5",
                model = "Pixel 5"
            )
        )
        val deps = testDependencies(store = store)
        val expandedSize = WindowSizeClass.calculateFromSize(DpSize(960.dp, 800.dp))

        composeRule.setContent {
            VeloCastTheme(reduceMotion = true) {
                ViewerNavHost(
                    windowSizeClass = expandedSize,
                    dependencies = deps,
                    startDestination = DevicesRoute
                )
            }
        }

        composeRule.waitForIdle()
        assertEquals(2, composeRule.onAllNodesWithText("Spare Pixel 5").fetchSemanticsNodes().size)
        composeRule.onNodeWithText("Rename").assertIsDisplayed()
    }

    @Test
    fun activeCoordinatorStateNavigatesFromConnectingToViewerAndDisconnects() {
        val store = InMemoryDeviceStore()
        val device = sampleDevice(id = "dev-qs", displayName = "Tile Pixel")
        store.upsert(device)
        val sessionGateway = FakeViewerSessionGateway()
        val deps = testDependencies(store = store, sessionGateway = sessionGateway)
        val compactSize = WindowSizeClass.calculateFromSize(DpSize(412.dp, 915.dp))
        val secret = SessionSecrets.generate()
        val auth = HkdfAuthenticator(secret)
        val endpoint = ServerEndpoint("127.0.0.1", ProtocolV2.DEFAULT_PORT, auth)

        try {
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
            sessionGateway.mutableCoordinatorState.value = CoordinatorState.Active(
                device = device,
                sessionState = SessionState.Connecting(targetId = device.id),
                launchSource = ConnectionLaunchSource.QUICK_SETTINGS_TILE
            )
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Connecting to Tile Pixel").assertIsDisplayed()

            sessionGateway.mutableCoordinatorState.value = CoordinatorState.Active(
                device = device,
                sessionState = SessionState.Streaming(
                    endpoint = endpoint,
                    negotiatedVersion = ProtocolV2.VERSION,
                    negotiatedFeatures = Features.SECURE_CHANNEL
                ),
                launchSource = ConnectionLaunchSource.QUICK_SETTINGS_TILE
            )
            composeRule.waitForIdle()
            composeRule.onNodeWithContentDescription("Toggle mirror controls")
                .assertIsDisplayed()
                .performClick()
            composeRule.onNodeWithContentDescription("Disconnect").performClick()
            composeRule.waitForIdle()

            composeRule.onNodeWithText("Tile Pixel").assertIsDisplayed()
        } finally {
            secret.fill(0)
            auth.close()
        }
    }

    @Test
    fun disconnectFromDirectViewerRouteReturnsToDevicesRoute() {
        val store = InMemoryDeviceStore()
        val device = sampleDevice(id = "dev-direct", displayName = "Direct Pixel")
        store.upsert(device)
        val sessionGateway = FakeViewerSessionGateway()
        val deps = testDependencies(store = store, sessionGateway = sessionGateway)
        val compactSize = WindowSizeClass.calculateFromSize(DpSize(412.dp, 915.dp))
        val secret = SessionSecrets.generate()
        val auth = HkdfAuthenticator(secret)
        val endpoint = ServerEndpoint("127.0.0.1", ProtocolV2.DEFAULT_PORT, auth)

        try {
            sessionGateway.mutableCoordinatorState.value = CoordinatorState.Active(
                device = device,
                sessionState = SessionState.Streaming(
                    endpoint = endpoint,
                    negotiatedVersion = ProtocolV2.VERSION,
                    negotiatedFeatures = Features.SECURE_CHANNEL
                ),
                launchSource = ConnectionLaunchSource.QUICK_SETTINGS_TILE
            )

            composeRule.setContent {
                VeloCastTheme(reduceMotion = true) {
                    ViewerNavHost(
                        windowSizeClass = compactSize,
                        dependencies = deps,
                        startDestination = ViewerRoute(device.id)
                    )
                }
            }

            composeRule.waitForIdle()
            composeRule.onNodeWithContentDescription("Toggle mirror controls")
                .assertIsDisplayed()
                .performClick()
            composeRule.onNodeWithContentDescription("Disconnect").performClick()
            composeRule.waitForIdle()

            composeRule.onNodeWithText("Direct Pixel").assertIsDisplayed()
        } finally {
            secret.fill(0)
            auth.close()
        }
    }

    @Test
    fun backPressFromViewerRouteDisconnectsAndReturnsToDevicesRoute() {
        val store = InMemoryDeviceStore()
        val device = sampleDevice(id = "dev-back", displayName = "Back Pixel")
        store.upsert(device)
        val sessionGateway = FakeViewerSessionGateway()
        val deps = testDependencies(store = store, sessionGateway = sessionGateway)
        val compactSize = WindowSizeClass.calculateFromSize(DpSize(412.dp, 915.dp))
        val secret = SessionSecrets.generate()
        val auth = HkdfAuthenticator(secret)
        val endpoint = ServerEndpoint("127.0.0.1", ProtocolV2.DEFAULT_PORT, auth)
        var backDispatcher: OnBackPressedDispatcher? = null

        try {
            composeRule.setContent {
                backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
                VeloCastTheme(reduceMotion = true) {
                    ViewerNavHost(compactSize, deps, startDestination = DevicesRoute)
                }
            }
            composeRule.waitForIdle()
            sessionGateway.mutableCoordinatorState.value = CoordinatorState.Active(
                device = device,
                sessionState = SessionState.Connecting(targetId = device.id),
                launchSource = ConnectionLaunchSource.QUICK_SETTINGS_TILE
            )
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Connecting to Back Pixel").assertIsDisplayed()

            sessionGateway.mutableCoordinatorState.value = CoordinatorState.Active(
                device = device,
                sessionState = SessionState.Streaming(
                    endpoint = endpoint,
                    negotiatedVersion = ProtocolV2.VERSION,
                    negotiatedFeatures = Features.SECURE_CHANNEL
                ),
                launchSource = ConnectionLaunchSource.QUICK_SETTINGS_TILE
            )
            composeRule.waitForIdle()
            composeRule.onNodeWithContentDescription("Toggle mirror controls").assertIsDisplayed()

            composeRule.runOnUiThread { backDispatcher?.onBackPressed() }
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Press back again to disconnect").assertIsDisplayed()

            composeRule.runOnUiThread { backDispatcher?.onBackPressed() }
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Back Pixel").assertIsDisplayed()
            assertEquals(
                0,
                composeRule.onAllNodesWithText("Connecting to Back Pixel")
                    .fetchSemanticsNodes()
                    .size
            )
        } finally {
            secret.fill(0)
            auth.close()
        }
    }

    @Test
    fun adbViewerPairingGatewaySavesBareHostWhenPostPairConnectFails() = runTest {
        val store = InMemoryDeviceStore()
        val gateway = AdbViewerPairingGateway(
            adbClient = StubPairingOnlyAdbClient(),
            deviceStore = store,
            nowMs = { 1_000L }
        )

        val saved = gateway.pairWithCode(host = "192.168.1.77", port = 43211, code = "123456")

        assertEquals("192.168.1.77", saved.lastAddress)
    }

    @Test
    fun settingsOpensPrivacyAndLicencesScreen() {
        val deps = testDependencies()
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

        composeRule.onNodeWithText("Settings").performClick()
        composeRule.waitForIdle()

        composeRule.onNode(hasScrollAction()).performTouchInput {
            swipeUp()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("App & Legal").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Privacy & licences").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Privacy guarantees").assertIsDisplayed()
        composeRule.onNodeWithText("No accounts, analytics, or cloud").assertIsDisplayed()
        composeRule.onNodeWithText(
            "Conscrypt Android (2.10.0)"
        ).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Bouncy Castle Provider & PKIX (1.87)")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun rescueTabAppearsWhenEnabledAndDeviceDetailsDeepLinkPreselectsDevice() {
        val device = sampleDevice(id = "dev-rec", displayName = "Rescue Pixel")
        val store = InMemoryDeviceStore().apply { upsert(device) }
        val settingsGateway = FakeViewerSettingsGateway()
        val sessionGateway = FakeViewerSessionGateway()
        val deps = testDependencies(
            store,
            sessionGateway = sessionGateway,
            settingsGateway = settingsGateway
        )
        val compactSize = WindowSizeClass.calculateFromSize(DpSize(412.dp, 915.dp))

        composeRule.setContent {
            VeloCastTheme(reduceMotion = true) {
                ViewerNavHost(compactSize, deps, startDestination = DevicesRoute)
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Files").assertIsDisplayed()
        settingsGateway.featureFlags.setFileRecoveryEnabled(false)
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodesWithText("Files").fetchSemanticsNodes().size)
        settingsGateway.featureFlags.setFileRecoveryEnabled(true)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Files").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Rescue Pixel").assertIsDisplayed()
        composeRule.onNodeWithText("Photos & Videos").assertIsDisplayed()
        composeRule.onNodeWithText("Advanced").assertIsDisplayed()
        val loadText = "Load files"
        composeRule.onNodeWithText(loadText).performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithText("Devices").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("More options for Rescue Pixel").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Details").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Browse files").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Rescue Pixel").assertIsDisplayed()

        val secret = SessionSecrets.generate()
        val auth = HkdfAuthenticator(secret)
        val endpoint = ServerEndpoint("127.0.0.1", ProtocolV2.DEFAULT_PORT, auth)
        try {
            sessionGateway.mutableCoordinatorState.value = CoordinatorState.Active(
                device = device,
                sessionState = SessionState.Streaming(
                    endpoint,
                    ProtocolV2.VERSION,
                    Features.SECURE_CHANNEL
                ),
                launchSource = ConnectionLaunchSource.USER_SELECTION
            )
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Photos & Videos").assertIsDisplayed()
        } finally {
            secret.fill(0)
            auth.close()
        }
    }

    @Test
    fun mirrorViewerToolboxOmitsFileRecoveryWhenEnabled() {
        val store = InMemoryDeviceStore()
        val device = sampleDevice(id = "dev-mir", displayName = "Mirror Pixel")
        store.upsert(device)
        val settingsGateway = FakeViewerSettingsGateway().apply {
            featureFlags.setFileRecoveryEnabled(true)
        }
        val sessionGateway = FakeViewerSessionGateway()
        val deps = testDependencies(
            store = store,
            sessionGateway = sessionGateway,
            settingsGateway = settingsGateway
        )
        val compactSize = WindowSizeClass.calculateFromSize(DpSize(412.dp, 915.dp))
        val secret = SessionSecrets.generate()
        val auth = HkdfAuthenticator(secret)
        val endpoint = ServerEndpoint("127.0.0.1", ProtocolV2.DEFAULT_PORT, auth)

        try {
            sessionGateway.mutableCoordinatorState.value = CoordinatorState.Active(
                device = device,
                sessionState = SessionState.Streaming(
                    endpoint = endpoint,
                    negotiatedVersion = ProtocolV2.VERSION,
                    negotiatedFeatures = Features.SECURE_CHANNEL
                ),
                launchSource = ConnectionLaunchSource.USER_SELECTION
            )
            composeRule.setContent {
                VeloCastTheme(reduceMotion = true) {
                    ViewerNavHost(
                        windowSizeClass = compactSize,
                        dependencies = deps,
                        startDestination = ViewerRoute(device.id)
                    )
                }
            }

            composeRule.waitForIdle()
            composeRule.onNodeWithContentDescription("Toggle mirror controls")
                .assertIsDisplayed()
                .performClick()
            composeRule.waitForIdle()
            assertEquals(
                0,
                composeRule.onAllNodesWithText("Browse files").fetchSemanticsNodes().size
            )
        } finally {
            secret.fill(0)
            auth.close()
        }
    }

    @Test
    fun fileRecoveryTopBarTransferIndicatorShowsAllPhasesAndReopensSheet() {
        val phase = androidx.compose.runtime.mutableStateOf(RecoveryTransferPhase.TRANSFERRING)
        var reopenedCount = 0
        composeRule.setContent {
            VeloCastTheme(reduceMotion = true) {
                FileRecoveryContent(
                    state = FileRecoveryUiState(
                        deviceId = "dev-1",
                        deviceName = "Pixel 4a",
                        transferPhase = phase.value,
                        progress = RecoveryProgressUi(
                            completedFiles = 1,
                            totalFiles = 2,
                            overallBytesTransferred = 500L,
                            overallTotalBytes = 1_000L
                        )
                    ),
                    onAction = { action ->
                        if (action == FileRecoveryAction.OpenTransferSheet) reopenedCount += 1
                    },
                    onThumbnailRequested = {}
                )
            }
        }

        composeRule.onNodeWithContentDescription("Transfer in progress, 50%. Tap to view.")
            .assertIsDisplayed()
            .performClick()
        assertEquals(1, reopenedCount)

        phase.value = RecoveryTransferPhase.PAUSED
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Transfer paused at 50%. Tap to resume.")
            .assertIsDisplayed()
            .performClick()
        assertEquals(2, reopenedCount)

        phase.value = RecoveryTransferPhase.COMPLETED
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Transfer complete. Tap to view summary.")
            .assertIsDisplayed()
            .performClick()
        assertEquals(3, reopenedCount)

        phase.value = RecoveryTransferPhase.ERROR
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription(
            "Transfer interrupted. Tap to retry."
        ).assertIsDisplayed().performClick()
        assertEquals(4, reopenedCount)
    }

    @Test
    fun rootDevicesRouteRequiresDoubleBackWithinTwoSecondsToExit() {
        val deps = testDependencies()
        val compactSize = WindowSizeClass.calculateFromSize(DpSize(412.dp, 915.dp))
        var now = 1_000L
        var exitCalls = 0
        var backDispatcher: OnBackPressedDispatcher? = null

        composeRule.setContent {
            backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            VeloCastTheme(reduceMotion = true) {
                ViewerNavHost(
                    windowSizeClass = compactSize,
                    dependencies = deps,
                    startDestination = DevicesRoute,
                    nowMs = { now },
                    onExitApp = { exitCalls += 1 }
                )
            }
        }
        composeRule.waitForIdle()

        // First press shows hint and does not exit.
        composeRule.runOnUiThread { backDispatcher?.onBackPressed() }
        composeRule.waitForIdle()
        assertEquals(0, exitCalls)
        composeRule.onNodeWithText("Press back again to exit").assertIsDisplayed()

        // Press after 2000ms window expired resets timer instead of exiting.
        now += 2_500L
        composeRule.runOnUiThread { backDispatcher?.onBackPressed() }
        composeRule.waitForIdle()
        assertEquals(0, exitCalls)

        // Second press within 2000ms triggers exit.
        now += 1_000L
        composeRule.runOnUiThread { backDispatcher?.onBackPressed() }
        composeRule.waitForIdle()
        assertEquals(1, exitCalls)
    }
}

private class StubPairingOnlyAdbClient : AdbClient {
    override val connectedDevice: AdbConnectedDevice? = null
    override val discovery: AdbDiscovery
        get() = error("Unused in test")

    override fun ensureKeyIdentity(alias: String): AdbKeyIdentity = error("Unused in test")
    override fun recordKnownPairedHost(host: String) = Unit

    override suspend fun pair(
        host: String,
        port: Int,
        code: String,
        keyAlias: String
    ): AdbPairingResult = AdbPairingResult(host = host, port = port, peerGuid = "guid-1")

    override suspend fun pairWithQr(
        keyAlias: String,
        timeoutMs: Long,
        onQrPayload: (AdbQrPayload) -> Unit
    ): AdbPairingResult = AdbPairingResult(host = "192.168.1.77", port = 43211, peerGuid = "guid-1")

    override suspend fun connect(host: String?, port: Int?, keyAlias: String): AdbConnectedDevice =
        throw AdbClientException(AdbFailure.DebuggingOff("connect unavailable"))

    override suspend fun shell(command: String): AdbShellResult = error("Unused in test")
    override suspend fun push(file: File, remotePath: String, mode: Int) = Unit
    override suspend fun openStream(service: String): AdbByteStream = error("Unused in test")
    override suspend fun disconnect() = Unit
    override fun close() = Unit
}
