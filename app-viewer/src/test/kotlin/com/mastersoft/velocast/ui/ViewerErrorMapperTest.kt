package com.mastersoft.velocast.ui

import com.mastersoft.velocast.R
import com.mastersoft.velocast.client.SessionError
import com.mastersoft.velocast.launcher.adb.AdbFailure
import com.mastersoft.velocast.protocol.ErrorCode
import com.mastersoft.velocast.ui.error.ErrorFixAction
import com.mastersoft.velocast.ui.error.ViewerErrorMapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewerErrorMapperTest {
    @Test
    fun mapsAllElevenCataloguedSessionErrors() {
        expectedErrorMappings().forEach { (error, expected) ->
            val mapped = ViewerErrorMapper.map(error)
            assertEquals(expected.first, mapped.causeMessageRes)
            assertEquals(expected.second, mapped.fixLabelRes)
            assertEquals(expected.third, mapped.fixAction)
        }
    }

    @Test
    fun mapsDebuggingOffAndWirelessOffAfterRebootWithRetryCompanionAndUsbSecondary() {
        val debuggingOff = ViewerErrorMapper.map(SessionError.DebuggingOff())
        assertEquals(R.string.error_cause_debugging_off, debuggingOff.causeMessageRes)
        assertEquals(R.string.error_fix_debugging_off, debuggingOff.fixLabelRes)
        assertEquals(ErrorFixAction.OpenRescueGuide, debuggingOff.fixAction)
        assertEquals(R.string.error_fix_retry, debuggingOff.companionLabelRes)
        assertEquals(ErrorFixAction.Retry, debuggingOff.companionAction)
        assertEquals(R.string.error_fix_connect_usb, debuggingOff.secondaryLabelRes)
        assertEquals(ErrorFixAction.ConnectUsb, debuggingOff.secondaryAction)

        val wirelessOff = ViewerErrorMapper.map(SessionError.WirelessOffAfterReboot())
        assertEquals(R.string.error_cause_wireless_off_after_reboot, wirelessOff.causeMessageRes)
        assertEquals(R.string.error_fix_debugging_off, wirelessOff.fixLabelRes)
        assertEquals(ErrorFixAction.OpenRescueGuide, wirelessOff.fixAction)
        assertEquals(R.string.error_fix_retry, wirelessOff.companionLabelRes)
        assertEquals(ErrorFixAction.Retry, wirelessOff.companionAction)
        assertEquals(R.string.error_fix_wireless_off_after_reboot, wirelessOff.secondaryLabelRes)
        assertEquals(ErrorFixAction.ConnectUsb, wirelessOff.secondaryAction)
    }

    @Test
    fun mapsLinkLostSecondaryGiveUpAndProtocolViolation() {
        val linkLost = ViewerErrorMapper.map(SessionError.LinkLost())
        assertEquals(ErrorFixAction.GiveUp, linkLost.secondaryAction)
        assertEquals(R.string.error_secondary_give_up, linkLost.secondaryLabelRes)

        val proto = ViewerErrorMapper.map(
            SessionError.ProtocolViolation(ErrorCode.BAD_MAGIC, "unexpected header")
        )
        assertEquals(R.string.error_cause_protocol_violation, proto.causeMessageRes)
        assertEquals(ErrorFixAction.CopyDiagnostics, proto.fixAction)
        assertTrue(proto.details?.contains("BAD_MAGIC") == true)
    }

    @Test
    fun mapsWrongPairingCodeAndRedactsSecretsInDetails() {
        val wrongCode = ViewerErrorMapper.map(AdbFailure.WrongPairingCode("code=123456 failed"))
        assertEquals(R.string.error_cause_wrong_pairing_code, wrongCode.causeMessageRes)
        assertEquals(ErrorFixAction.Retry, wrongCode.fixAction)

        val secretHex = "a".repeat(64)
        val mapped = ViewerErrorMapper.map(
            SessionError.ServerStartFailed("PAIRING_SECRET=$secretHex")
        )
        val details = mapped.details
        assertNotNull(details)
        assertFalse(details!!.contains(secretHex))
    }

    @Test
    fun mapsAccessRevokedWithRepairAndRemoveDeviceOnlyForExplicitRevocation() {
        val fromSession = ViewerErrorMapper.map(SessionError.AccessRevoked("revoked on host"))
        assertEquals(R.string.error_cause_access_revoked, fromSession.causeMessageRes)
        assertEquals(R.string.error_fix_repair_device, fromSession.fixLabelRes)
        assertEquals(ErrorFixAction.OpenAddDevice, fromSession.fixAction)
        assertEquals(R.string.error_fix_remove_device, fromSession.companionLabelRes)
        assertEquals(ErrorFixAction.RemoveDevice, fromSession.companionAction)
        assertTrue(fromSession.details?.contains("NOT_PAIRED") == true)

        val fromAdb = ViewerErrorMapper.map(AdbFailure.AccessRevoked("revoked on host"))
        assertEquals(fromSession, fromAdb)

        val notPaired = ViewerErrorMapper.map(SessionError.NotPaired())
        assertEquals(R.string.error_cause_not_paired, notPaired.causeMessageRes)
        assertEquals(R.string.error_fix_not_paired, notPaired.fixLabelRes)
        assertEquals(ErrorFixAction.OpenAddDevice, notPaired.fixAction)
        assertEquals(null, notPaired.companionAction)
        assertEquals(null, notPaired.secondaryAction)

        val notPairedAdb = ViewerErrorMapper.map(AdbFailure.NotPaired("never paired"))
        assertEquals(R.string.error_cause_not_paired, notPairedAdb.causeMessageRes)
        assertEquals(null, notPairedAdb.companionAction)

        val debuggingOff = ViewerErrorMapper.map(SessionError.DebuggingOff())
        assertFalse(debuggingOff.fixAction == ErrorFixAction.RemoveDevice)
        assertFalse(debuggingOff.companionAction == ErrorFixAction.RemoveDevice)
        assertFalse(debuggingOff.secondaryAction == ErrorFixAction.RemoveDevice)
    }
}

private fun expectedErrorMappings(): List<Pair<SessionError, Triple<Int, Int, ErrorFixAction>>> =
    listOf(
        SessionError.DebuggingOff() to Triple(
            R.string.error_cause_debugging_off,
            R.string.error_fix_debugging_off,
            ErrorFixAction.OpenRescueGuide
        ),
        SessionError.WirelessOffAfterReboot() to Triple(
            R.string.error_cause_wireless_off_after_reboot,
            R.string.error_fix_debugging_off,
            ErrorFixAction.OpenRescueGuide
        ),
        SessionError.DifferentNetwork() to Triple(
            R.string.error_cause_different_network,
            R.string.error_fix_different_network,
            ErrorFixAction.Retry
        ),
        SessionError.AuthExpired() to Triple(
            R.string.error_cause_auth_expired,
            R.string.error_fix_auth_expired,
            ErrorFixAction.OpenRescueGuide
        ),
        SessionError.NotPaired() to Triple(
            R.string.error_cause_not_paired,
            R.string.error_fix_not_paired,
            ErrorFixAction.OpenAddDevice
        ),
        SessionError.ServerStartFailed() to Triple(
            R.string.error_cause_server_start_failed,
            R.string.error_fix_server_start_failed,
            ErrorFixAction.CopyDiagnostics
        ),
        SessionError.InjectionDenied() to Triple(
            R.string.error_cause_injection_denied,
            R.string.error_fix_injection_denied,
            ErrorFixAction.OpenRescueGuide
        ),
        SessionError.ScreenOff() to Triple(
            R.string.error_cause_screen_off,
            R.string.error_fix_screen_off,
            ErrorFixAction.WakeDevice
        ),
        SessionError.Locked() to Triple(
            R.string.error_cause_locked,
            R.string.error_fix_locked,
            ErrorFixAction.OpenUnlockHelper
        ),
        SessionError.VersionMismatch() to Triple(
            R.string.error_cause_version_mismatch,
            R.string.error_fix_version_mismatch,
            ErrorFixAction.Retry
        ),
        SessionError.LinkLost() to Triple(
            R.string.error_cause_link_lost,
            R.string.error_fix_link_lost,
            ErrorFixAction.Retry
        )
    )
