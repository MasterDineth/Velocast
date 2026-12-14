package com.mastersoft.velocast.host.ui

import android.content.Intent
import com.mastersoft.velocast.designsystem.components.DiagnosticLogEntry
import com.mastersoft.velocast.designsystem.components.LogLevel
import com.mastersoft.velocast.host.FakeGuideIntentFactory
import com.mastersoft.velocast.host.FakeRegressionNotifier
import com.mastersoft.velocast.host.FakeServerStatusClient
import com.mastersoft.velocast.host.FakeSettingsReader
import com.mastersoft.velocast.host.checklist.ChecklistEngine
import com.mastersoft.velocast.host.checklist.ChecklistItem
import com.mastersoft.velocast.host.checklist.ChecklistItemId
import com.mastersoft.velocast.host.checklist.FixResult
import com.mastersoft.velocast.host.checklist.GuideTarget
import com.mastersoft.velocast.host.checklist.ItemState
import com.mastersoft.velocast.host.checklist.SettingReadResult
import com.mastersoft.velocast.host.pairing.PairingWindowController
import com.mastersoft.velocast.host.status.HostLaunchMethod
import com.mastersoft.velocast.host.status.HostStatus
import com.mastersoft.velocast.host.status.HostStatusRepository
import com.mastersoft.velocast.host.status.InMemoryHostStatusStore
import com.mastersoft.velocast.host.ui.viewmodel.HostLauncherGateway
import com.mastersoft.velocast.host.ui.viewmodel.HostPairingGateway
import com.mastersoft.velocast.host.ui.viewmodel.HostPrefsGateway
import com.mastersoft.velocast.host.ui.viewmodel.HostStatusGateway
import com.mastersoft.velocast.host.ui.viewmodel.HostTrustAndDiagnosticsGateway
import com.mastersoft.velocast.host.ui.viewmodel.ShizukuActionOutcome
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.rules.TestWatcher
import org.junit.runner.Description

@OptIn(ExperimentalCoroutinesApi::class)
class MainDispatcherRule(val dispatcher: TestDispatcher = UnconfinedTestDispatcher()) :
    TestWatcher() {
    override fun starting(description: Description) {
        Dispatchers.setMain(dispatcher)
    }

    override fun finished(description: Description) {
        Dispatchers.resetMain()
    }
}

class FakeHostPrefsGateway(
    override var firstRunCompleted: Boolean = false,
    override var pairedAtEpochMs: Long? = null,
    override var pairedViewerName: String? = null
) : HostPrefsGateway {
    var markCompletedCalls = 0
    var clearCalls = 0

    override fun markFirstRunCompleted() {
        firstRunCompleted = true
        markCompletedCalls += 1
    }

    override fun recordPairedNow(epochMs: Long) {
        pairedAtEpochMs = epochMs
    }

    override fun clearAll() {
        firstRunCompleted = false
        pairedAtEpochMs = null
        pairedViewerName = null
        clearCalls += 1
    }
}

class FakeHostStatusGateway(
    val reader: FakeSettingsReader = FakeSettingsReader(),
    val serverStatusClient: FakeServerStatusClient = FakeServerStatusClient(),
    private val intentMap: MutableMap<GuideTarget, Intent?> = mutableMapOf(),
    clock: () -> Long = System::currentTimeMillis
) : HostStatusGateway {
    private val guideFactory = object : com.mastersoft.velocast.host.checklist.GuideIntentFactory {
        override fun createIntent(target: GuideTarget): Intent? = intentMap[target]
    }
    val repository = HostStatusRepository(
        engine = ChecklistEngine(reader, guideFactory),
        settingsReader = reader,
        serverStatusClient = serverStatusClient,
        statusStore = InMemoryHostStatusStore(),
        regressionNotifier = FakeRegressionNotifier(),
        clock = clock,
        ioDispatcher = Dispatchers.Unconfined
    )
    var stayAwakeToggleResult: FixResult? = null
    var startAfterRebootToggleResult: FixResult? = null

    fun setGuideIntent(target: GuideTarget, intent: Intent) {
        intentMap[target] = intent
    }

    override val status: StateFlow<HostStatus>
        get() = repository.status

    override val checklistItems: List<ChecklistItem>
        get() = repository.engine.items

    override suspend fun refresh(): HostStatus = repository.refresh()

    override suspend fun fixItem(id: ChecklistItemId): FixResult = repository.fixItem(id)

    override fun guideFor(id: ChecklistItemId): Intent? = repository.engine.guideFor(id)

    override fun nextActionableItem(states: Map<ChecklistItemId, ItemState>): ChecklistItem? =
        repository.engine.nextActionableItem(
            com.mastersoft.velocast.host.checklist.ChecklistSnapshot(states, 0L)
        )

    override suspend fun setStayAwakeWhileCharging(enabled: Boolean): FixResult {
        stayAwakeToggleResult?.let { return it }
        val targetValue = if (enabled) ChecklistEngine.STAY_AWAKE_ALL_PLUGGED_TYPES else 0
        reader.globalInts[ChecklistEngine.SETTING_STAY_ON_WHILE_PLUGGED_IN] =
            SettingReadResult.Found(targetValue)
        repository.refresh()
        return FixResult.Fixed
    }

    override suspend fun setStartAfterReboot(enabled: Boolean): FixResult {
        startAfterRebootToggleResult?.let { return it }
        reader.bootReceiverReady = enabled
        repository.refresh()
        return FixResult.Fixed
    }
}

class FakeHostPairingGateway(
    private val controller: PairingWindowController = PairingWindowController { elapsedMs },
    var storedSecret: Boolean = false,
    var wirelessIntent: Intent? = Intent("android.settings.APPLICATION_DEVELOPMENT_SETTINGS")
) : HostPairingGateway {
    var openCalls = 0
    var closeCalls = 0

    override val pairingCompletedCount: StateFlow<Long>
        get() = controller.pairingCompletedCount

    override fun openPairingWindow() {
        openCalls += 1
        controller.openWindow()
    }

    override fun closePairingWindow() {
        closeCalls += 1
        controller.closeWindow()
    }

    override fun hasStoredPairingSecret(): Boolean = storedSecret

    override fun wirelessDebuggingIntent(): Intent? = wirelessIntent

    fun simulatePairingComplete() {
        storedSecret = true
        controller.markPairingCompleted()
    }

    companion object {
        var elapsedMs = 1_000L
    }
}

class FakeHostLauncherGateway(private val repository: HostStatusRepository) : HostLauncherGateway {
    val selectedMethods = mutableListOf<Pair<HostLaunchMethod, Int>>()
    var shizukuOutcome: ShizukuActionOutcome = ShizukuActionOutcome.None
    var shizukuActionCalls = 0
    var rootAvailable = true
    var rootToggleResult: Result<Unit> = Result.success(Unit)
    var rootAutoStartResult: Result<Unit> = Result.success(Unit)
    var rootRunningAfterToggle = true

    override suspend fun selectLaunchMethod(method: HostLaunchMethod, port: Int) {
        selectedMethods += method to port
        repository.updateConfig(port, method)
    }

    override suspend fun performShizukuAction(port: Int): ShizukuActionOutcome {
        shizukuActionCalls += 1
        return shizukuOutcome
    }

    override suspend fun checkRootAccess(): Boolean = rootAvailable

    override suspend fun toggleRootServer(port: Int): Result<Unit> = rootToggleResult.also {
        if (it.isSuccess) {
            repository.updateConfig(port, HostLaunchMethod.ROOT)
        }
    }

    override suspend fun setRootAutoStart(enabled: Boolean, port: Int): Result<Unit> =
        rootAutoStartResult.also {
            if (it.isSuccess) {
                repository.updateRootSupervisorState(
                    state = repository.status.value.rootSupervisorState,
                    autoStartEnabled = enabled
                )
            }
        }
}

class FakeHostTrustGateway(
    var paired: Boolean = true,
    var id: String = "12345678-abcd",
    var diagnosticsEntries: List<DiagnosticLogEntry> = listOf(
        DiagnosticLogEntry("1", "12:00:00", LogLevel.Info, "Readiness=READY secret=<redacted>")
    )
) : HostTrustAndDiagnosticsGateway {
    var revokeCalls = 0
    var clearLogsCalls = 0
    var resetCalls = 0
    var revokeResult: Result<Unit> = Result.success(Unit)
    var resetResult: Result<Unit> = Result.success(Unit)

    override fun hasPairedViewer(): Boolean = paired

    override fun deviceId(): String = id

    override suspend fun revokePairedViewer(): Result<Unit> {
        revokeCalls += 1
        if (revokeResult.isSuccess) {
            paired = false
        }
        return revokeResult
    }

    override suspend fun readRedactedDiagnostics(
        includeRootLogs: Boolean
    ): List<DiagnosticLogEntry> = diagnosticsEntries

    override suspend fun clearLogs(): Result<Unit> {
        clearLogsCalls += 1
        diagnosticsEntries = emptyList()
        return Result.success(Unit)
    }

    override suspend fun resetAll(): Result<Unit> {
        resetCalls += 1
        if (resetResult.isSuccess) {
            paired = false
        }
        return resetResult
    }
}
