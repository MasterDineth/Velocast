package com.mastersoft.velocast.server

import com.mastersoft.velocast.protocol.DeviceAction
import com.mastersoft.velocast.protocol.Status
import com.mastersoft.velocast.protocol.StatusKind
import com.mastersoft.velocast.server.platform.DeviceStateController
import com.mastersoft.velocast.server.platform.KeepAwakeController
import com.mastersoft.velocast.server.platform.KeyguardBackend
import com.mastersoft.velocast.server.platform.SavedDeviceState
import com.mastersoft.velocast.server.platform.ServerCapabilities

/**
 * Coordinates wake-on-connect (`KEYCODE_WAKEUP`), stream keep-awake acquisition/release,
 * display panel power toggling, and `SCREEN_OFF` / `SCREEN_LOCKED` `STATUS` transitions for a
 * single [ServerSession] (`RQ-03`, `RQ-04`, `RQ-09`).
 */
internal class SessionRescueCoordinator(
    private val sessionId: Long,
    private val injector: InputInjector,
    private val controller: DeviceStateController?,
    private val keepAwake: KeepAwakeController?,
    private val keyguard: KeyguardBackend?,
    private val environment: SessionEnvironment,
    private val frameSink: SessionFrameSink,
    private val logger: Logger
) {
    private var lastReportedScreenOff: Boolean = false
    private var lastReportedLocked: Boolean = false
    private var currentPanelPowerOn: Boolean = true

    /**
     * Wakes a sleeping display via `KEYCODE_WAKEUP` (never `KEYCODE_POWER`) before capturing the
     * session baseline state. Records whether the display stayed off despite the wake attempt.
     */
    fun wakeOnConnectIfNeeded(): Boolean {
        val interactiveBefore = controller?.isScreenInteractive() ?: true
        if (!interactiveBefore) {
            val injected = RescuePollingHelpers.tryWakeKeyInjection(sessionId, injector, logger)
            if (injected) {
                RescuePollingHelpers.pollUntilInteractive(controller, environment)
            }
        }
        val screenOff = !(controller?.isScreenInteractive() ?: true)
        lastReportedScreenOff = screenOff
        return screenOff
    }

    fun captureAndActivateKeepAwake(): SavedDeviceState? {
        val baseState = controller?.captureState()
        if (baseState != null) {
            currentPanelPowerOn = baseState.displayPowerOn
        }
        val keepAwakeAcquired = keepAwake?.acquire() == true
        if (!keepAwakeAcquired && keepAwake != null) {
            logger.warn(TAG, "Session $sessionId unable to acquire stream keep-awake hold")
        }
        val stayOnBaseline = keepAwake?.fallbackStayOnBaseline
        return if (baseState != null && stayOnBaseline != null) {
            baseState.copy(stayOnWhilePluggedIn = stayOnBaseline)
        } else {
            baseState
        }
    }

    fun reportInitialRescueStatuses() {
        if (lastReportedScreenOff) {
            frameSink.enqueuePriority(Status(StatusKind.SCREEN_OFF, 1))
        }
        val locked = keyguard?.isKeyguardLocked() == true
        lastReportedLocked = locked
        if (locked) {
            frameSink.enqueuePriority(Status(StatusKind.SCREEN_LOCKED, 1))
        }
    }

    fun onSessionPaused() {
        keepAwake?.release()
    }

    fun onSessionResumed() {
        keepAwake?.acquire()
        pollAndReportRescueStatus()
    }

    fun handleDisplayPowerAction(turnOn: Boolean) {
        val ok = controller != null &&
            controller.displayPowerSupported &&
            controller.setDisplayPowerOn(turnOn)
        if (ok) {
            currentPanelPowerOn = turnOn
            frameSink.enqueuePriority(Status(StatusKind.DISPLAY_POWER, if (turnOn) 1 else 0))
        } else {
            frameSink.enqueuePriority(
                Status(
                    StatusKind.DEGRADED,
                    ServerCapabilities.BIT_DISPLAY_POWER,
                    ServerCapabilities.CAP_DISPLAY_POWER
                )
            )
        }
    }

    fun handleWakeAction(onInjectionDenied: (InjectionDeniedException) -> Unit) {
        var injected = false
        try {
            injector.performAction(DeviceAction.WAKE)
            injected = true
        } catch (e: InjectionDeniedException) {
            onInjectionDenied(e)
        }
        if (!currentPanelPowerOn && controller != null && controller.displayPowerSupported) {
            if (controller.setDisplayPowerOn(true)) {
                currentPanelPowerOn = true
                frameSink.enqueuePriority(Status(StatusKind.DISPLAY_POWER, 1))
            }
        }
        if (injected && controller != null && !controller.isScreenInteractive()) {
            RescuePollingHelpers.pollUntilInteractive(controller, environment)
        }
        val screenOff = !(controller?.isScreenInteractive() ?: true)
        if (screenOff) {
            lastReportedScreenOff = true
            frameSink.enqueuePriority(Status(StatusKind.SCREEN_OFF, 1))
        } else if (lastReportedScreenOff) {
            lastReportedScreenOff = false
            frameSink.enqueuePriority(Status(StatusKind.SCREEN_OFF, 0))
        }
        pollLockedState()
    }

    fun onEnterKeyReleased() {
        val wasLocked = lastReportedLocked
        if (keyguard != null && wasLocked && keyguard.isKeyguardLocked()) {
            environment.sleepWakePoll(UNLOCK_SETTLE_POLL_MS)
        }
        pollAndReportRescueStatus()
        if (wasLocked && lastReportedLocked) {
            frameSink.enqueuePriority(Status(StatusKind.SCREEN_LOCKED, 1))
        }
    }

    fun pollOnInputReleased() {
        if (lastReportedLocked || lastReportedScreenOff) {
            pollAndReportRescueStatus()
        }
    }

    fun pollAndReportRescueStatus() {
        if (controller != null) {
            val screenOff = !controller.isScreenInteractive()
            if (screenOff != lastReportedScreenOff) {
                lastReportedScreenOff = screenOff
                frameSink.enqueuePriority(Status(StatusKind.SCREEN_OFF, if (screenOff) 1 else 0))
            }
        }
        pollLockedState()
    }

    private fun pollLockedState() {
        val updated = RescuePollingHelpers.reportLockedIfChanged(
            keyguard = keyguard,
            lastReportedLocked = lastReportedLocked,
            frameSink = frameSink
        )
        lastReportedLocked = updated
    }

    private companion object {
        const val TAG = "SessionRescue"
        const val UNLOCK_SETTLE_POLL_MS = 100L
    }
}

private object RescuePollingHelpers {
    private const val TAG = "SessionRescue"
    private const val WAKE_POLL_ATTEMPTS = 5
    private const val WAKE_POLL_INTERVAL_MS = 50L

    fun tryWakeKeyInjection(sessionId: Long, injector: InputInjector, logger: Logger): Boolean =
        try {
            injector.performAction(DeviceAction.WAKE)
            true
        } catch (e: InjectionDeniedException) {
            logger.warn(TAG, "Session $sessionId wake-on-connect injection denied", e)
            false
        }

    fun pollUntilInteractive(controller: DeviceStateController, environment: SessionEnvironment) {
        var attempt = 0
        while (attempt < WAKE_POLL_ATTEMPTS && !controller.isScreenInteractive()) {
            environment.sleepWakePoll(WAKE_POLL_INTERVAL_MS)
            attempt++
        }
    }

    fun reportLockedIfChanged(
        keyguard: KeyguardBackend?,
        lastReportedLocked: Boolean,
        frameSink: SessionFrameSink
    ): Boolean {
        if (keyguard == null) return lastReportedLocked
        val locked = keyguard.isKeyguardLocked()
        if (locked != lastReportedLocked) {
            frameSink.enqueuePriority(Status(StatusKind.SCREEN_LOCKED, if (locked) 1 else 0))
        }
        return locked
    }
}
