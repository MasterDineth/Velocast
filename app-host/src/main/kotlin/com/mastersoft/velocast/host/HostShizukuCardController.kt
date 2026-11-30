package com.mastersoft.velocast.host

import android.content.ActivityNotFoundException
import android.content.Context
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.AppCompatButton
import com.mastersoft.velocast.host.boot.BootPhase
import com.mastersoft.velocast.host.boot.BootStatus
import com.mastersoft.velocast.host.status.HostLaunchMethod
import com.mastersoft.velocast.host.status.HostStatus
import com.mastersoft.velocast.host.status.HostStatusRepository
import com.mastersoft.velocast.host.status.ServerProcessState
import com.mastersoft.velocast.launcher.shizuku.ShizukuGuidance
import com.mastersoft.velocast.launcher.shizuku.ShizukuLauncher
import com.mastersoft.velocast.launcher.shizuku.ShizukuLauncherException
import com.mastersoft.velocast.launcher.shizuku.ShizukuNextAction
import com.mastersoft.velocast.launcher.shizuku.ShizukuState
import com.mastersoft.velocast.protocol.KeyStoreSecurityException
import com.mastersoft.velocast.server.HostServerLaunchConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Coordinates the optional Shizuku Launcher status card and boot-recovery summary inside
 * [HostMainActivity] without cluttering the activity or blocking ADB routes.
 */
internal class HostShizukuCardController(
    private val context: Context,
    private val uiScope: CoroutineScope,
    private val statusRepository: HostStatusRepository,
    private val shizukuLauncher: ShizukuLauncher,
    private val txtShizukuState: TextView,
    private val txtShizukuNextAction: TextView,
    private val txtBootStatusSummary: TextView,
    private val btnShizukuAction: AppCompatButton,
    private val portReader: () -> Int?
) {

    fun render(status: HostStatus) {
        val shizukuRunning = (status.serverState as? ServerProcessState.Running)
            ?.takeIf { it.method == HostLaunchMethod.SHIZUKU }
        val stateLabel = resolveShizukuStateLabel(context, status.shizukuState, shizukuRunning)
        val suffix = if (status.isMdnsAdvertising) {
            context.getString(R.string.shizuku_mdns_advertising_suffix)
        } else {
            ""
        }
        txtShizukuState.text = "$stateLabel$suffix"
        txtShizukuNextAction.text = resolveNextActionHint(context, status.shizukuNextAction)
        btnShizukuAction.text = resolveActionButtonText(
            context = context,
            nextAction = status.shizukuNextAction,
            isRunningViaShizuku = shizukuRunning != null
        )
        renderBootStatusSummary(status.bootStatus)
    }

    fun onActionClicked() {
        val status = statusRepository.status.value
        val runningViaShizuku = (status.serverState as? ServerProcessState.Running)
            ?.method == HostLaunchMethod.SHIZUKU
        if (runningViaShizuku) {
            toggleServer(stopOnly = true)
            return
        }
        when (shizukuLauncher.refreshState()) {
            ShizukuState.NotInstalled -> openUrl(ShizukuGuidance.DOWNLOAD_URL)
            ShizukuState.NotRunning -> openShizukuOrSetupGuide()
            ShizukuState.PermissionNeeded -> shizukuLauncher.requestPermission()
            ShizukuState.Ready -> toggleServer(stopOnly = false)
        }
    }

    fun showGuidanceDialog() {
        AlertDialog.Builder(context)
            .setTitle(R.string.shizuku_guide_dialog_title)
            .setMessage(R.string.shizuku_guide_dialog_body)
            .setPositiveButton(R.string.shizuku_guide_open_setup) { _, _ ->
                openUrl(ShizukuGuidance.SETUP_GUIDE_URL)
            }
            .setNeutralButton(R.string.shizuku_guide_open_download) { _, _ ->
                openUrl(ShizukuGuidance.DOWNLOAD_URL)
            }
            .setNegativeButton(R.string.shizuku_guide_close, null)
            .show()
    }

    private fun renderBootStatusSummary(bootStatus: BootStatus) {
        if (bootStatus.phase == BootPhase.NONE && bootStatus.attempts.isEmpty()) {
            txtBootStatusSummary.text = context.getString(R.string.boot_status_empty)
            return
        }
        val detail = bootStatus.launcherDetail
            ?: bootStatus.failureDetail
            ?: bootStatus.attempts.lastOrNull()?.outcomeDetail
            ?: ""
        txtBootStatusSummary.text = context.getString(
            R.string.boot_status_summary,
            bootStatus.phase.name,
            bootStatus.launcherResult.name,
            detail
        )
    }

    private fun openShizukuOrSetupGuide() {
        val launchIntent = ShizukuGuidance.createLaunchShizukuIntent(context)
        if (launchIntent == null) {
            openUrl(ShizukuGuidance.SETUP_GUIDE_URL)
            return
        }
        try {
            context.startActivity(launchIntent)
        } catch (_: ActivityNotFoundException) {
            openUrl(ShizukuGuidance.SETUP_GUIDE_URL)
        }
    }

    private fun toggleServer(stopOnly: Boolean) {
        val port = portReader()
        if (port == null || port !in MIN_TCP_PORT..MAX_TCP_PORT) {
            Toast.makeText(context, "Enter a valid TCP port (1-65535)", Toast.LENGTH_SHORT).show()
            return
        }
        btnShizukuAction.isEnabled = false
        uiScope.launch {
            val errorMsg = withContext(Dispatchers.IO) {
                if (stopOnly) {
                    shizukuLauncher.stop()
                    null
                } else {
                    startShizukuOnIo(context, shizukuLauncher, port)
                }
            }
            btnShizukuAction.isEnabled = true
            if (errorMsg != null) {
                Toast.makeText(context, errorMsg, Toast.LENGTH_LONG).show()
            } else if (!stopOnly) {
                statusRepository.updateConfig(port, HostLaunchMethod.SHIZUKU)
            }
            statusRepository.refresh(port)
        }
    }

    private fun openUrl(url: String) {
        try {
            context.startActivity(ShizukuGuidance.createViewUrlIntent(url))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, R.string.shizuku_no_browser, Toast.LENGTH_SHORT).show()
        }
    }

    private companion object {
        const val MIN_TCP_PORT = 1
        const val MAX_TCP_PORT = 65_535
    }
}

private fun resolveShizukuStateLabel(
    context: Context,
    shizukuState: ShizukuState,
    shizukuRunning: ServerProcessState.Running?
): String = if (shizukuRunning != null) {
    context.getString(R.string.shizuku_state_running_port, shizukuRunning.port)
} else {
    when (shizukuState) {
        ShizukuState.NotInstalled -> context.getString(R.string.shizuku_state_not_installed)

        ShizukuState.NotRunning -> context.getString(R.string.shizuku_state_not_running)

        ShizukuState.PermissionNeeded ->
            context.getString(R.string.shizuku_state_permission_needed)

        ShizukuState.Ready -> context.getString(R.string.shizuku_state_ready)
    }
}

private fun resolveNextActionHint(context: Context, nextAction: ShizukuNextAction): String =
    when (nextAction) {
        ShizukuNextAction.INSTALL_SHIZUKU ->
            context.getString(R.string.shizuku_action_hint_not_installed)

        ShizukuNextAction.START_SHIZUKU ->
            context.getString(R.string.shizuku_action_hint_not_running)

        ShizukuNextAction.REQUEST_PERMISSION ->
            context.getString(R.string.shizuku_action_hint_permission_needed)

        ShizukuNextAction.NONE -> context.getString(R.string.shizuku_action_hint_ready)
    }

private fun resolveActionButtonText(
    context: Context,
    nextAction: ShizukuNextAction,
    isRunningViaShizuku: Boolean
): String = if (isRunningViaShizuku) {
    context.getString(R.string.shizuku_btn_stop_server)
} else {
    when (nextAction) {
        ShizukuNextAction.INSTALL_SHIZUKU -> context.getString(R.string.shizuku_btn_install)

        ShizukuNextAction.START_SHIZUKU -> context.getString(R.string.shizuku_btn_open)

        ShizukuNextAction.REQUEST_PERMISSION ->
            context.getString(R.string.shizuku_btn_grant_permission)

        ShizukuNextAction.NONE -> context.getString(R.string.shizuku_btn_start_server)
    }
}

private suspend fun startShizukuOnIo(
    context: Context,
    shizukuLauncher: ShizukuLauncher,
    port: Int
): String? {
    var secret: ByteArray? = null
    return try {
        secret = HostSecretStore(context.applicationContext)
            .getSecret(HostSecretStore.PAIRING_SECRET_ALIAS)
        if (secret == null) {
            context.getString(R.string.shizuku_missing_pairing_secret)
        } else {
            shizukuLauncher.start(
                config = HostServerLaunchConfig(port = port),
                pairingSecretProvider = { secret.copyOf() }
            )
            null
        }
    } catch (e: KeyStoreSecurityException) {
        e.message ?: context.getString(R.string.shizuku_missing_pairing_secret)
    } catch (e: ShizukuLauncherException) {
        e.message ?: "Shizuku start failed"
    } finally {
        secret?.fill(0)
    }
}
