package com.mastersoft.velocast.host.ui.viewmodel

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.mastersoft.velocast.host.HostPreferences
import com.mastersoft.velocast.host.HostSecretStore
import com.mastersoft.velocast.host.boot.BootReceiver
import com.mastersoft.velocast.host.checklist.AndroidGuideIntentFactory
import com.mastersoft.velocast.host.checklist.AndroidSettingsReader
import com.mastersoft.velocast.host.checklist.ChecklistEngine
import com.mastersoft.velocast.host.checklist.ChecklistItem
import com.mastersoft.velocast.host.checklist.ChecklistItemId
import com.mastersoft.velocast.host.checklist.FixResult
import com.mastersoft.velocast.host.checklist.GuideTarget
import com.mastersoft.velocast.host.checklist.ItemState
import com.mastersoft.velocast.host.checklist.SettingsReader
import com.mastersoft.velocast.host.pairing.PairingWindowController
import com.mastersoft.velocast.host.status.HostAppServices
import com.mastersoft.velocast.host.status.HostStatus
import com.mastersoft.velocast.host.status.HostStatusRepository
import java.io.IOException
import java.security.GeneralSecurityException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/** Production [HostPrefsGateway] backed by [HostPreferences]. */
class PreferencesHostPrefsGateway(private val prefs: HostPreferences) : HostPrefsGateway {
    override val firstRunCompleted: Boolean
        get() = prefs.firstRunCompleted

    override val pairedAtEpochMs: Long?
        get() = prefs.pairedAtEpochMs

    override val pairedViewerName: String?
        get() = prefs.pairedViewerName

    override fun markFirstRunCompleted() {
        prefs.firstRunCompleted = true
    }

    override fun recordPairedNow(epochMs: Long) {
        prefs.pairedAtEpochMs = epochMs
    }

    override fun clearAll() {
        prefs.clearAll()
    }
}

/** Production [HostStatusGateway] backed by [HostStatusRepository] and [SettingsReader]. */
class RepositoryHostStatusGateway(
    private val context: Context,
    private val repository: HostStatusRepository,
    private val settingsReader: SettingsReader = AndroidSettingsReader(context.applicationContext)
) : HostStatusGateway {
    private val appContext = context.applicationContext

    override val status: StateFlow<HostStatus>
        get() = repository.status

    override val checklistItems: List<ChecklistItem>
        get() = repository.engine.items

    override suspend fun refresh(): HostStatus = repository.refresh()

    override suspend fun fixItem(id: ChecklistItemId): FixResult = repository.fixItem(id)

    override fun guideFor(id: ChecklistItemId): Intent? = repository.engine.guideFor(id)

    override fun nextActionableItem(states: Map<ChecklistItemId, ItemState>): ChecklistItem? =
        checklistItems.firstOrNull { item ->
            item.isRequired && states[item.id] == ItemState.NeedsAction
        } ?: checklistItems.firstOrNull { item ->
            item.isRequired && states[item.id] == ItemState.Unknown
        }

    override suspend fun setStayAwakeWhileCharging(enabled: Boolean): FixResult {
        if (enabled) {
            return repository.fixItem(ChecklistItemId.STAY_AWAKE_WHILE_CHARGING)
        }
        val canWrite = withContext(Dispatchers.IO) {
            settingsReader.hasWriteSecureSettings() == true
        }
        return if (!canWrite) {
            FixResult.NeedsUserAction(
                guideIntent = guideFor(ChecklistItemId.STAY_AWAKE_WHILE_CHARGING),
                reason = "Open Developer options to change Stay awake."
            )
        } else {
            val wrote = withContext(Dispatchers.IO) {
                settingsReader.writeGlobalInt(ChecklistEngine.SETTING_STAY_ON_WHILE_PLUGGED_IN, 0)
            }
            repository.refresh()
            if (wrote) {
                FixResult.Fixed
            } else {
                FixResult.Failed("Could not update stay-awake setting.", ItemState.Unknown)
            }
        }
    }

    override suspend fun setStartAfterReboot(enabled: Boolean): FixResult {
        val component = ComponentName(appContext, BootReceiver::class.java)
        val newState = if (enabled) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        return try {
            withContext(Dispatchers.IO) {
                appContext.packageManager.setComponentEnabledSetting(
                    component,
                    newState,
                    PackageManager.DONT_KILL_APP
                )
            }
            repository.refresh()
            FixResult.Fixed
        } catch (e: SecurityException) {
            FixResult.NeedsUserAction(
                guideIntent = guideFor(ChecklistItemId.BOOT_RECEIVER_READY),
                reason = e.message ?: "Open App info to update startup setting."
            )
        }
    }
}

/** Production [HostPairingGateway] backed by [PairingWindowController] and [HostSecretStore]. */
class AndroidHostPairingGateway(
    context: Context,
    private val pairingWindow: PairingWindowController = HostAppServices.pairingWindowController
) : HostPairingGateway {
    private val appContext = context.applicationContext
    private val guideFactory = AndroidGuideIntentFactory(appContext.packageName)

    override val pairingCompletedCount: StateFlow<Long>
        get() = pairingWindow.pairingCompletedCount

    override fun openPairingWindow() {
        pairingWindow.openWindow()
    }

    override fun closePairingWindow() {
        pairingWindow.closeWindow()
    }

    override fun hasStoredPairingSecret(): Boolean = try {
        HostSecretStore(appContext).hasSecret(HostSecretStore.PAIRING_SECRET_ALIAS)
    } catch (_: GeneralSecurityException) {
        false
    } catch (_: IOException) {
        false
    }

    override fun wirelessDebuggingIntent(): Intent? =
        guideFactory.createIntent(GuideTarget.WIRELESS_DEBUGGING)
}
