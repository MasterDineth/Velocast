package com.mastersoft.velocast.ui.viewmodel

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mastersoft.velocast.BuildConfig
import com.mastersoft.velocast.FeatureFlags
import com.mastersoft.velocast.HudBitrateUnit
import com.mastersoft.velocast.R
import com.mastersoft.velocast.StreamCodecPreference
import com.mastersoft.velocast.StreamQualityPreset
import com.mastersoft.velocast.client.DeviceStore
import com.mastersoft.velocast.client.LaunchMethod
import com.mastersoft.velocast.client.PinAuthenticationRequiredException
import com.mastersoft.velocast.client.UnlockPinAuthPolicy
import com.mastersoft.velocast.client.UnlockPinStore
import com.mastersoft.velocast.designsystem.components.HudCorner
import com.mastersoft.velocast.designsystem.components.ToolboxAction
import com.mastersoft.velocast.protocol.KeyStoreSecurityException
import com.mastersoft.velocast.recording.MediaStoreRecordingOutput
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Paired device summary rendered in Settings Hub, Unlock helper, and Paired devices sections. */
@Immutable
data class PairedDeviceSettingsItem(
    val id: String,
    val displayName: String,
    val modelName: String?,
    val method: LaunchMethod,
    val hasUnlockPin: Boolean,
    val unlockPinEnabled: Boolean,
    val requireUserAuth: Boolean,
    val lastSeen: Long = 0L
)

/** Dialog state for Unlock helper setup/removal (`S13B`). */
sealed interface UnlockSetupDialogState {
    val deviceId: String
    val deviceName: String

    data class Warning(
        override val deviceId: String,
        override val deviceName: String,
        val requireUserAuth: Boolean = false
    ) : UnlockSetupDialogState

    data class PinEntry(
        override val deviceId: String,
        override val deviceName: String,
        val enteredLength: Int = 0,
        val requireUserAuth: Boolean = false,
        @StringRes val errorRes: Int? = null
    ) : UnlockSetupDialogState

    data class ConfirmRemove(override val deviceId: String, override val deviceName: String) :
        UnlockSetupDialogState
}

/** Immutable UI state for `SettingsScreen` (`S13B`). */
@Immutable
data class SettingsUiState(
    val autoConnectEnabled: Boolean = true,
    val keepOldPhoneAwake: Boolean = true,
    val qualityPreset: StreamQualityPreset = StreamQualityPreset.AUTO,
    val streamCodecPreference: StreamCodecPreference = StreamCodecPreference.AUTO,
    val customBitrateMbps: Int? = null,
    val streamResolutionScale: Float = 1.0f,
    val recordingIncludeAudio: Boolean = true,
    val recordingSubfolder: String = MediaStoreRecordingOutput.DEFAULT_SUBFOLDER,
    val streamAndRecordingExpanded: Boolean = false,
    val hudEnabled: Boolean = false,
    val hudCorner: HudCorner = HudCorner.TopEnd,
    val hudShowFps: Boolean = true,
    val hudShowLatency: Boolean = true,
    val hudShowBitrate: Boolean = true,
    val hudBitrateUnit: HudBitrateUnit = HudBitrateUnit.MBPS,
    val clipboardHostToViewerEnabled: Boolean = false,
    val fileRecoveryEnabled: Boolean = FeatureFlags.FILE_RECOVERY,
    val audioForwardingEnabled: Boolean = FeatureFlags.AUDIO_FORWARDING,
    val enabledToolboxActions: Set<ToolboxAction> = ToolboxAction.entries.toSet(),
    val toolboxExpanded: Boolean = false,
    val telemetry: SettingsTelemetryUi = SettingsTelemetryUi(),
    val pairedDevices: List<PairedDeviceSettingsItem> = emptyList(),
    val advancedExpanded: Boolean = false,
    val revokeDialogDevice: PairedDeviceSettingsItem? = null,
    val unlockSetupDialog: UnlockSetupDialogState? = null,
    val appVersion: String = BuildConfig.VERSION_NAME
) {
    val primaryPairedDevice: PairedDeviceSettingsItem?
        get() = pairedDevices.maxByOrNull { it.lastSeen }
}

/** Preference toggles and choices grouped for concise ViewModel dispatch. */
sealed interface SettingsPreferenceAction {
    data class SetAutoConnect(val enabled: Boolean) : SettingsPreferenceAction
    data class SetKeepOldPhoneAwake(val enabled: Boolean) : SettingsPreferenceAction
    data class SetQualityPreset(val preset: StreamQualityPreset) : SettingsPreferenceAction
    data class SetHudEnabled(val enabled: Boolean) : SettingsPreferenceAction
    data class SetHudCorner(val corner: HudCorner) : SettingsPreferenceAction
    data class SetHudShowFps(val enabled: Boolean) : SettingsPreferenceAction
    data class SetHudShowLatency(val enabled: Boolean) : SettingsPreferenceAction
    data class SetHudShowBitrate(val enabled: Boolean) : SettingsPreferenceAction
    data class SetHudBitrateUnit(val unit: HudBitrateUnit) : SettingsPreferenceAction
    data class SetClipboardHostToViewer(val enabled: Boolean) : SettingsPreferenceAction
    data class SetFileRecoveryEnabled(val enabled: Boolean) : SettingsPreferenceAction
    data class SetAudioForwardingEnabled(val enabled: Boolean) : SettingsPreferenceAction
    data class SetToolboxActionEnabled(val action: ToolboxAction, val enabled: Boolean) :
        SettingsPreferenceAction
    data object ResetToolboxActions : SettingsPreferenceAction
    data object ToggleToolboxSection : SettingsPreferenceAction
    data class SetStreamCodecPreference(val preference: StreamCodecPreference) :
        SettingsPreferenceAction
    data class SetCustomBitrateMbps(val bitrateMbps: Int?) : SettingsPreferenceAction
    data class SetStreamResolutionScale(val scale: Float) : SettingsPreferenceAction
    data class SetRecordingIncludeAudio(val enabled: Boolean) : SettingsPreferenceAction
    data class SetRecordingSubfolder(val subfolder: String) : SettingsPreferenceAction
    data object ToggleStreamAndRecordingSection : SettingsPreferenceAction
    data object ToggleAdvanced : SettingsPreferenceAction
}

/** Unlock helper setup/removal interactions grouped for concise ViewModel dispatch. */
sealed interface SettingsUnlockAction {
    data class StartSetup(val deviceId: String) : SettingsUnlockAction
    data class ToggleRequireAuth(val required: Boolean) : SettingsUnlockAction
    data object AcknowledgeWarning : SettingsUnlockAction
    data class AppendDigit(val digit: Int) : SettingsUnlockAction
    data object Backspace : SettingsUnlockAction
    data object ConfirmPin : SettingsUnlockAction
    data class TogglePinEnabled(val deviceId: String, val enabled: Boolean) : SettingsUnlockAction
    data class RequestRemovePin(val deviceId: String) : SettingsUnlockAction
    data object ConfirmRemovePin : SettingsUnlockAction
    data object DismissDialog : SettingsUnlockAction
}

/** One-shot navigation events emitted by [SettingsViewModel]. */
sealed interface SettingsEvent {
    data object NavigateToOnboarding : SettingsEvent
    data object NavigateToDiagnostics : SettingsEvent
    data object NavigateToPrivacyAndLicences : SettingsEvent
}

/**
 * ViewModel for Viewer Settings (`S13B`, `S18C`), managing preferences, honest telemetry/preview
 * (`FUN-12`), Keystore-backed Unlock helper `PinPad` setup (with zeroized `CharArray` buffer),
 * paired-device revocation, and About/licences.
 */
class SettingsViewModel(
    private val deviceStore: DeviceStore,
    private val settingsGateway: ViewerSettingsGateway,
    private val appVersion: String = BuildConfig.VERSION_NAME
) : ViewModel() {
    private val mutableUiExtras = MutableStateFlow(SettingsUiExtras())
    private val unlockCoordinator = UnlockPinSetupCoordinator(
        deviceStore = deviceStore,
        unlockPinStore = settingsGateway.unlockPinStore,
        onDialogChanged = { dialog ->
            mutableUiExtras.update {
                it.copy(unlockDialog = dialog, refreshTick = it.refreshTick + 1)
            }
        }
    )

    private val mutableState = MutableStateFlow(SettingsUiState(appVersion = appVersion))
    val uiState: StateFlow<SettingsUiState> = mutableState.asStateFlow()

    private val eventChannel = Channel<SettingsEvent>(Channel.BUFFERED)
    val events: Flow<SettingsEvent> = eventChannel.receiveAsFlow()

    init {
        viewModelScope.launch {
            combine(
                settingsGateway.preferencesFlow,
                settingsGateway.telemetryFlow,
                deviceStore.devices,
                mutableUiExtras
            ) { prefs, telemetry, devices, extras ->
                val paired = mapPairedDevices(devices, settingsGateway.unlockPinStore)
                SettingsUiState(
                    autoConnectEnabled = prefs.autoConnectEnabled,
                    keepOldPhoneAwake = prefs.keepOldPhoneAwake,
                    qualityPreset = prefs.qualityPreset,
                    streamCodecPreference = prefs.streamCodecPreference,
                    customBitrateMbps = prefs.customBitrateMbps,
                    streamResolutionScale = prefs.streamResolutionScale,
                    recordingIncludeAudio = prefs.recordingIncludeAudio,
                    recordingSubfolder = prefs.recordingSubfolder,
                    streamAndRecordingExpanded = extras.streamAndRecordingExpanded,
                    hudEnabled = prefs.hudEnabled,
                    hudCorner = prefs.hudCorner,
                    hudShowFps = prefs.hudShowFps,
                    hudShowLatency = prefs.hudShowLatency,
                    hudShowBitrate = prefs.hudShowBitrate,
                    hudBitrateUnit = prefs.hudBitrateUnit,
                    clipboardHostToViewerEnabled = prefs.clipboardHostToViewerEnabled,
                    fileRecoveryEnabled = prefs.fileRecoveryEnabled,
                    audioForwardingEnabled = prefs.audioForwardingEnabled,
                    enabledToolboxActions = prefs.enabledToolboxActions,
                    toolboxExpanded = extras.toolboxExpanded,
                    telemetry = telemetry,
                    pairedDevices = paired,
                    advancedExpanded = extras.advancedExpanded,
                    revokeDialogDevice = extras.revokeDeviceId?.let { id ->
                        paired.firstOrNull { it.id == id }
                    },
                    unlockSetupDialog = extras.unlockDialog,
                    appVersion = appVersion
                )
            }.collect { state ->
                mutableState.value = state
            }
        }
    }

    fun onPreferenceAction(action: SettingsPreferenceAction) {
        when (action) {
            is SettingsPreferenceAction.SetAutoConnect ->
                settingsGateway.setAutoConnectEnabled(action.enabled)

            is SettingsPreferenceAction.SetKeepOldPhoneAwake ->
                settingsGateway.setKeepOldPhoneAwake(action.enabled)

            is SettingsPreferenceAction.SetQualityPreset ->
                settingsGateway.setQualityPreset(action.preset)

            is SettingsPreferenceAction.SetClipboardHostToViewer ->
                settingsGateway.setClipboardHostToViewerEnabled(action.enabled)

            is SettingsPreferenceAction.SetFileRecoveryEnabled ->
                settingsGateway.featureFlags.setFileRecoveryEnabled(action.enabled)

            is SettingsPreferenceAction.SetAudioForwardingEnabled ->
                settingsGateway.featureFlags.setAudioForwardingEnabled(action.enabled)

            is SettingsPreferenceAction.SetToolboxActionEnabled ->
                settingsGateway.toolboxCustomization.setActionEnabled(action.action, action.enabled)

            SettingsPreferenceAction.ResetToolboxActions ->
                settingsGateway.toolboxCustomization.resetToDefaults()

            SettingsPreferenceAction.ToggleToolboxSection ->
                mutableUiExtras.update { it.copy(toolboxExpanded = !it.toolboxExpanded) }

            SettingsPreferenceAction.ToggleStreamAndRecordingSection ->
                mutableUiExtras.update {
                    it.copy(streamAndRecordingExpanded = !it.streamAndRecordingExpanded)
                }

            SettingsPreferenceAction.ToggleAdvanced ->
                mutableUiExtras.update { it.copy(advancedExpanded = !it.advancedExpanded) }

            else -> {
                applyHudPreferenceAction(action)
                applyStreamAndRecordingAction(action)
            }
        }
    }

    private fun applyStreamAndRecordingAction(action: SettingsPreferenceAction) {
        when (action) {
            is SettingsPreferenceAction.SetStreamCodecPreference ->
                settingsGateway.streamAndRecording.setStreamCodecPreference(action.preference)

            is SettingsPreferenceAction.SetCustomBitrateMbps ->
                settingsGateway.streamAndRecording.setCustomBitrateMbps(action.bitrateMbps)

            is SettingsPreferenceAction.SetStreamResolutionScale ->
                settingsGateway.streamAndRecording.setStreamResolutionScale(action.scale)

            is SettingsPreferenceAction.SetRecordingIncludeAudio ->
                settingsGateway.streamAndRecording.setRecordingIncludeAudio(action.enabled)

            is SettingsPreferenceAction.SetRecordingSubfolder ->
                settingsGateway.streamAndRecording.setRecordingSubfolder(action.subfolder)

            else -> Unit
        }
    }

    private fun applyHudPreferenceAction(action: SettingsPreferenceAction) {
        when (action) {
            is SettingsPreferenceAction.SetHudEnabled ->
                settingsGateway.setHudEnabled(action.enabled)

            is SettingsPreferenceAction.SetHudCorner ->
                settingsGateway.setHudCorner(action.corner)

            is SettingsPreferenceAction.SetHudShowFps ->
                settingsGateway.setHudShowFps(action.enabled)

            is SettingsPreferenceAction.SetHudShowLatency ->
                settingsGateway.setHudShowLatency(action.enabled)

            is SettingsPreferenceAction.SetHudShowBitrate ->
                settingsGateway.setHudShowBitrate(action.enabled)

            is SettingsPreferenceAction.SetHudBitrateUnit ->
                settingsGateway.setHudBitrateUnit(action.unit)

            else -> Unit
        }
    }

    fun onUnlockAction(action: SettingsUnlockAction) {
        unlockCoordinator.handle(action, mutableUiExtras.value.unlockDialog)
    }

    fun onRequestRevoke(deviceId: String?) {
        mutableUiExtras.update { it.copy(revokeDeviceId = deviceId) }
    }

    fun onConfirmRevoke() {
        val targetId = mutableUiExtras.value.revokeDeviceId ?: return
        mutableUiExtras.update {
            it.copy(revokeDeviceId = null, refreshTick = it.refreshTick + 1)
        }
        viewModelScope.launch {
            settingsGateway.disconnectIfActive(targetId)
            settingsGateway.unlockPinStore.removePin(targetId)
            deviceStore.delete(targetId)
            mutableUiExtras.update { it.copy(refreshTick = it.refreshTick + 1) }
        }
    }

    fun onOpenOnboarding() {
        eventChannel.trySend(SettingsEvent.NavigateToOnboarding)
    }

    fun onOpenDiagnostics() {
        eventChannel.trySend(SettingsEvent.NavigateToDiagnostics)
    }

    fun onOpenPrivacyAndLicences() {
        eventChannel.trySend(SettingsEvent.NavigateToPrivacyAndLicences)
    }

    override fun onCleared() {
        unlockCoordinator.clearBuffer()
        super.onCleared()
    }

    private fun mapPairedDevices(
        devices: List<com.mastersoft.velocast.client.Device>,
        pinStore: UnlockPinStore
    ): List<PairedDeviceSettingsItem> = devices.map { device ->
        val hasPin = pinStore.hasPin(device.id)
        val enabled = hasPin && pinStore.isEnabled(device.id)
        val authPolicy = if (hasPin) pinStore.getAuthPolicy(device.id) else null
        PairedDeviceSettingsItem(
            id = device.id,
            displayName = device.displayName,
            modelName = device.model,
            method = device.method,
            hasUnlockPin = hasPin,
            unlockPinEnabled = enabled,
            requireUserAuth = authPolicy is UnlockPinAuthPolicy.RequireUserAuthentication,
            lastSeen = device.lastSeen
        )
    }

    private data class SettingsUiExtras(
        val advancedExpanded: Boolean = false,
        val toolboxExpanded: Boolean = false,
        val streamAndRecordingExpanded: Boolean = false,
        val revokeDeviceId: String? = null,
        val unlockDialog: UnlockSetupDialogState? = null,
        val refreshTick: Int = 0
    )

    companion object {
        const val MIN_PIN_LENGTH = 4
        const val MAX_PIN_LENGTH = 8
    }
}

private class UnlockPinSetupCoordinator(
    private val deviceStore: DeviceStore,
    private val unlockPinStore: UnlockPinStore,
    private val onDialogChanged: (UnlockSetupDialogState?) -> Unit
) {
    private val pinBuffer = CharArray(SettingsViewModel.MAX_PIN_LENGTH)
    private var pinLength = 0
    private var warningAcknowledged = false

    fun handle(action: SettingsUnlockAction, activeDialog: UnlockSetupDialogState?) {
        when (action) {
            is SettingsUnlockAction.StartSetup -> startSetup(action.deviceId)

            is SettingsUnlockAction.ToggleRequireAuth ->
                (activeDialog as? UnlockSetupDialogState.Warning)?.let { warning ->
                    onDialogChanged(warning.copy(requireUserAuth = action.required))
                }

            SettingsUnlockAction.AcknowledgeWarning -> acknowledgeWarning(activeDialog)

            is SettingsUnlockAction.AppendDigit -> appendDigit(action.digit, activeDialog)

            SettingsUnlockAction.Backspace -> backspaceDigit(activeDialog)

            SettingsUnlockAction.ConfirmPin -> savePin(activeDialog)

            is SettingsUnlockAction.TogglePinEnabled -> {
                unlockPinStore.setEnabled(action.deviceId, action.enabled)
                onDialogChanged(activeDialog)
            }

            is SettingsUnlockAction.RequestRemovePin -> requestRemove(action.deviceId)

            SettingsUnlockAction.ConfirmRemovePin -> confirmRemove(activeDialog)

            SettingsUnlockAction.DismissDialog -> dismiss()
        }
    }

    private fun startSetup(deviceId: String) {
        val device = deviceStore.get(deviceId) ?: return
        clearBuffer()
        warningAcknowledged = false
        onDialogChanged(UnlockSetupDialogState.Warning(device.id, device.displayName))
    }

    private fun acknowledgeWarning(activeDialog: UnlockSetupDialogState?) {
        val warning = activeDialog as? UnlockSetupDialogState.Warning ?: return
        clearBuffer()
        warningAcknowledged = true
        onDialogChanged(
            UnlockSetupDialogState.PinEntry(
                deviceId = warning.deviceId,
                deviceName = warning.deviceName,
                enteredLength = 0,
                requireUserAuth = warning.requireUserAuth
            )
        )
    }

    private fun requestRemove(deviceId: String) {
        val device = deviceStore.get(deviceId) ?: return
        onDialogChanged(UnlockSetupDialogState.ConfirmRemove(device.id, device.displayName))
    }

    private fun confirmRemove(activeDialog: UnlockSetupDialogState?) {
        val confirm = activeDialog as? UnlockSetupDialogState.ConfirmRemove ?: return
        unlockPinStore.removePin(confirm.deviceId)
        dismiss()
    }

    fun clearBuffer() {
        pinBuffer.fill('\u0000')
        pinLength = 0
    }

    private fun appendDigit(digit: Int, activeDialog: UnlockSetupDialogState?) {
        val entry = activeDialog as? UnlockSetupDialogState.PinEntry ?: return
        if (digit !in 0..MAX_DIGIT || pinLength >= SettingsViewModel.MAX_PIN_LENGTH) return
        pinBuffer[pinLength] = ('0'.code + digit).toChar()
        pinLength += 1
        onDialogChanged(entry.copy(enteredLength = pinLength, errorRes = null))
    }

    private fun backspaceDigit(activeDialog: UnlockSetupDialogState?) {
        val entry = activeDialog as? UnlockSetupDialogState.PinEntry ?: return
        if (pinLength <= 0) return
        pinLength -= 1
        pinBuffer[pinLength] = '\u0000'
        onDialogChanged(entry.copy(enteredLength = pinLength, errorRes = null))
    }

    private fun savePin(activeDialog: UnlockSetupDialogState?) {
        val entry = activeDialog as? UnlockSetupDialogState.PinEntry ?: return
        if (pinLength < SettingsViewModel.MIN_PIN_LENGTH) return
        val copy = pinBuffer.copyOfRange(0, pinLength)
        val policy = if (entry.requireUserAuth) {
            UnlockPinAuthPolicy.RequireUserAuthentication()
        } else {
            UnlockPinAuthPolicy.KeystoreOnly
        }
        try {
            unlockPinStore.savePin(
                deviceId = entry.deviceId,
                pinDigits = copy,
                authPolicy = policy,
                securityWarningAcknowledged = warningAcknowledged
            )
            dismiss()
        } catch (_: PinAuthenticationRequiredException) {
            onDialogChanged(
                entry.copy(enteredLength = 0, errorRes = R.string.settings_unlock_save_failed)
            )
        } catch (_: KeyStoreSecurityException) {
            onDialogChanged(
                entry.copy(enteredLength = 0, errorRes = R.string.settings_unlock_save_failed)
            )
        } finally {
            copy.fill('\u0000')
            clearBuffer()
        }
    }

    private fun dismiss() {
        clearBuffer()
        warningAcknowledged = false
        onDialogChanged(null)
    }

    private companion object {
        const val MAX_DIGIT = 9
    }
}
