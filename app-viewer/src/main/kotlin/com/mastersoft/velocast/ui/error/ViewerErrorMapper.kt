package com.mastersoft.velocast.ui.error

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import com.mastersoft.velocast.R
import com.mastersoft.velocast.client.SessionError
import com.mastersoft.velocast.launcher.adb.AdbFailure
import com.mastersoft.velocast.protocol.ErrorCode
import com.mastersoft.velocast.protocol.SecretRedactor

/** Concrete navigation or recovery action triggered by an [ErrorPanel] primary/secondary button. */
enum class ErrorFixAction {
    OpenRescueGuide,
    ConnectUsb,
    Retry,
    OpenAddDevice,
    RemoveDevice,
    CopyDiagnostics,
    WakeDevice,
    OpenUnlockHelper,
    GiveUp
}

/** UI model rendered inside `:designsystem`'s `ErrorPanel`. */
@Immutable
data class ViewerErrorUiModel(
    @StringRes val causeMessageRes: Int,
    @StringRes val fixLabelRes: Int,
    val fixAction: ErrorFixAction,
    @StringRes val companionLabelRes: Int? = null,
    val companionAction: ErrorFixAction? = null,
    @StringRes val secondaryLabelRes: Int? = null,
    val secondaryAction: ErrorFixAction? = null,
    val details: String? = null
)

private data class ErrorCatalogSpec(
    @StringRes val causeRes: Int,
    @StringRes val fixRes: Int,
    val action: ErrorFixAction,
    @StringRes val companionRes: Int? = null,
    val companionAction: ErrorFixAction? = null,
    @StringRes val secondaryRes: Int? = null,
    val secondaryAction: ErrorFixAction? = null
)

private val ErrorCatalogByCode: Map<ErrorCode, ErrorCatalogSpec> = mapOf(
    ErrorCode.DEBUGGING_OFF to ErrorCatalogSpec(
        causeRes = R.string.error_cause_debugging_off,
        fixRes = R.string.error_fix_debugging_off,
        action = ErrorFixAction.OpenRescueGuide,
        companionRes = R.string.error_fix_retry,
        companionAction = ErrorFixAction.Retry,
        secondaryRes = R.string.error_fix_connect_usb,
        secondaryAction = ErrorFixAction.ConnectUsb
    ),
    ErrorCode.WIRELESS_OFF_AFTER_REBOOT to ErrorCatalogSpec(
        causeRes = R.string.error_cause_wireless_off_after_reboot,
        fixRes = R.string.error_fix_debugging_off,
        action = ErrorFixAction.OpenRescueGuide,
        companionRes = R.string.error_fix_retry,
        companionAction = ErrorFixAction.Retry,
        secondaryRes = R.string.error_fix_wireless_off_after_reboot,
        secondaryAction = ErrorFixAction.ConnectUsb
    ),
    ErrorCode.DIFFERENT_NETWORK to ErrorCatalogSpec(
        R.string.error_cause_different_network,
        R.string.error_fix_different_network,
        ErrorFixAction.Retry
    ),
    ErrorCode.AUTH_EXPIRED to ErrorCatalogSpec(
        R.string.error_cause_auth_expired,
        R.string.error_fix_auth_expired,
        ErrorFixAction.OpenRescueGuide
    ),
    ErrorCode.NOT_PAIRED to ErrorCatalogSpec(
        R.string.error_cause_not_paired,
        R.string.error_fix_not_paired,
        ErrorFixAction.OpenAddDevice
    ),
    ErrorCode.SERVER_START_FAILED to ErrorCatalogSpec(
        R.string.error_cause_server_start_failed,
        R.string.error_fix_server_start_failed,
        ErrorFixAction.CopyDiagnostics
    ),
    ErrorCode.INJECTION_DENIED to ErrorCatalogSpec(
        R.string.error_cause_injection_denied,
        R.string.error_fix_injection_denied,
        ErrorFixAction.OpenRescueGuide
    ),
    ErrorCode.SCREEN_OFF to ErrorCatalogSpec(
        R.string.error_cause_screen_off,
        R.string.error_fix_screen_off,
        ErrorFixAction.WakeDevice
    ),
    ErrorCode.LOCKED to ErrorCatalogSpec(
        R.string.error_cause_locked,
        R.string.error_fix_locked,
        ErrorFixAction.OpenUnlockHelper
    ),
    ErrorCode.VERSION_MISMATCH to ErrorCatalogSpec(
        R.string.error_cause_version_mismatch,
        R.string.error_fix_version_mismatch,
        ErrorFixAction.Retry
    ),
    ErrorCode.LINK_LOST to ErrorCatalogSpec(
        causeRes = R.string.error_cause_link_lost,
        fixRes = R.string.error_fix_link_lost,
        action = ErrorFixAction.Retry,
        secondaryRes = R.string.error_secondary_give_up,
        secondaryAction = ErrorFixAction.GiveUp
    )
)

private val AccessRevokedSpec = ErrorCatalogSpec(
    causeRes = R.string.error_cause_access_revoked,
    fixRes = R.string.error_fix_repair_device,
    action = ErrorFixAction.OpenAddDevice,
    companionRes = R.string.error_fix_remove_device,
    companionAction = ErrorFixAction.RemoveDevice
)

private val FallbackProtocolSpec = ErrorCatalogSpec(
    causeRes = R.string.error_cause_protocol_violation,
    fixRes = R.string.error_fix_protocol_violation,
    action = ErrorFixAction.CopyDiagnostics
)

/**
 * Maps every typed [SessionError] and [AdbFailure] to the `docs/design-spec.md` error catalogue
 * with plain-language copy and redacted technical details.
 */
object ViewerErrorMapper {
    fun map(error: SessionError): ViewerErrorUiModel {
        val spec = when (error) {
            is SessionError.AccessRevoked -> AccessRevokedSpec
            else -> ErrorCatalogByCode[error.code] ?: FallbackProtocolSpec
        }
        return ViewerErrorUiModel(
            causeMessageRes = spec.causeRes,
            fixLabelRes = spec.fixRes,
            fixAction = spec.action,
            companionLabelRes = spec.companionRes,
            companionAction = spec.companionAction,
            secondaryLabelRes = spec.secondaryRes,
            secondaryAction = spec.secondaryAction,
            details = formatDetails(error.code.name, error.detail)
        )
    }

    fun map(failure: AdbFailure): ViewerErrorUiModel = when (failure) {
        is AdbFailure.WrongPairingCode -> ViewerErrorUiModel(
            causeMessageRes = R.string.error_cause_wrong_pairing_code,
            fixLabelRes = R.string.error_fix_wrong_pairing_code,
            fixAction = ErrorFixAction.Retry,
            details = formatDetails(failure.errorCode.name, failure.detail)
        )

        else -> map(failure.toSessionError())
    }

    private fun formatDetails(codeName: String, rawDetail: String?): String {
        val redacted = rawDetail
            ?.takeIf(String::isNotBlank)
            ?.let { SecretRedactor.redact(it) }
        return if (redacted != null) "$codeName: $redacted" else codeName
    }
}
