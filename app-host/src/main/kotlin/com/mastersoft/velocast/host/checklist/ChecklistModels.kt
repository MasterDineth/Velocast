package com.mastersoft.velocast.host.checklist

import android.content.Intent
import androidx.annotation.StringRes

/** Stable identifier for each Host prerequisite item evaluated by [ChecklistEngine]. */
enum class ChecklistItemId(val storageKey: String) {
    DEV_OPTIONS_ENABLED("dev_options_enabled"),
    USB_DEBUGGING("usb_debugging"),
    WIRELESS_DEBUGGING("wireless_debugging"),
    NO_AUTH_TIMEOUT("no_auth_timeout"),
    STAY_AWAKE_WHILE_CHARGING("stay_awake_while_charging"),
    BATTERY_OPTIMISATION_OFF("battery_optimisation_off"),
    NOTIFICATIONS_ALLOWED("notifications_allowed"),
    SECURE_SETTINGS_GRANTED("secure_settings_granted"),
    BOOT_RECEIVER_READY("boot_receiver_ready"),
    WIFI_CONNECTED("wifi_connected"),
    CHARGING_STATE("charging_state"),
    OPTIONAL_LAUNCHER_AVAILABLE("optional_launcher_available")
}

/** Evaluation state of a single [ChecklistItem]. */
enum class ItemState {
    Done,
    NeedsAction,
    Optional,
    Unknown
}

/** Result of attempting to repair a [ChecklistItem] via [ChecklistItem.fix]. */
sealed interface FixResult {
    data object Fixed : FixResult

    data class NeedsUserAction(val guideIntent: Intent?, val reason: String) : FixResult

    data class Failed(val reason: String, val stateAfterCheck: ItemState) : FixResult
}

/**
 * Single Host readiness prerequisite with resource-backed copy and explicit check, fix, and
 * Settings-guide actions.
 */
class ChecklistItem(
    val id: ChecklistItemId,
    @param:StringRes val titleRes: Int,
    @param:StringRes val reasonRes: Int,
    val isRequired: Boolean,
    private val checkAction: () -> ItemState,
    private val fixAction: () -> FixResult,
    private val guideAction: () -> Intent?
) {
    fun check(): ItemState = checkAction()

    fun fix(): FixResult = fixAction()

    fun guide(): Intent? = guideAction()
}

/** Point-in-time evaluation of all checklist items. */
data class ChecklistSnapshot(
    val states: Map<ChecklistItemId, ItemState>,
    val checkedAtEpochMs: Long
)
