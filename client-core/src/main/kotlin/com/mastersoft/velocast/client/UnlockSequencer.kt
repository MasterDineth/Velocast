package com.mastersoft.velocast.client

import com.mastersoft.velocast.protocol.DeviceAction
import com.mastersoft.velocast.protocol.Features
import com.mastersoft.velocast.protocol.KeyAction
import com.mastersoft.velocast.protocol.KeyCodes
import com.mastersoft.velocast.protocol.KeyStoreSecurityException
import com.mastersoft.velocast.protocol.ProtocolV2
import com.mastersoft.velocast.protocol.TouchAction
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Current state of the opt-in Unlock Helper for a session (`RQ-04`).
 */
enum class UnlockAttemptState {
    Idle,
    InProgress,
    Submitted,
    Succeeded,
    LockedAfterAttempt,
    BlockedUnencrypted,
    CredentialAuthRequired,
    Failed
}

/**
 * Outcome of a single [UnlockSequencer.attemptOnce] call.
 */
sealed interface UnlockAttemptResult {
    data object Submitted : UnlockAttemptResult
    data object AlreadyAttempted : UnlockAttemptResult
    data object BlockedUnencrypted : UnlockAttemptResult
    data object NoPinConfigured : UnlockAttemptResult
    data object CredentialAuthRequired : UnlockAttemptResult
    data class Failed(val reason: String) : UnlockAttemptResult
}

/**
 * Configurable step delays for [UnlockSequencer] so unit tests can run deterministically under
 * virtual time.
 */
data class UnlockTimings(
    val afterWakeDelayMs: Long = DEFAULT_AFTER_WAKE_DELAY_MS,
    val swipeStepDelayMs: Long = DEFAULT_SWIPE_STEP_DELAY_MS,
    val afterSwipeDelayMs: Long = DEFAULT_AFTER_SWIPE_DELAY_MS,
    val betweenDigitsDelayMs: Long = DEFAULT_BETWEEN_DIGITS_DELAY_MS,
    val swipeSteps: Int = DEFAULT_SWIPE_STEPS
) {
    init {
        require(afterWakeDelayMs >= 0L) { "afterWakeDelayMs must be >= 0" }
        require(swipeStepDelayMs >= 0L) { "swipeStepDelayMs must be >= 0" }
        require(afterSwipeDelayMs >= 0L) { "afterSwipeDelayMs must be >= 0" }
        require(betweenDigitsDelayMs >= 0L) { "betweenDigitsDelayMs must be >= 0" }
        require(swipeSteps >= 1) { "swipeSteps must be >= 1" }
    }

    companion object {
        const val DEFAULT_AFTER_WAKE_DELAY_MS = 250L
        const val DEFAULT_SWIPE_STEP_DELAY_MS = 25L
        const val DEFAULT_AFTER_SWIPE_DELAY_MS = 300L
        const val DEFAULT_BETWEEN_DIGITS_DELAY_MS = 25L
        const val DEFAULT_SWIPE_STEPS = 5
    }
}

/**
 * Target command sink for [UnlockSequencer] (real encrypted [StreamTransport] or unit-test fake).
 */
interface UnlockInjector {
    val isEncryptedChannel: Boolean

    suspend fun wake()

    suspend fun swipeUp(
        pointerId: Int,
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        steps: Int,
        stepDelayMs: Long
    )

    suspend fun pressKey(keyCode: Int)
}

/**
 * [UnlockInjector] backed by an authenticated, AEAD-encrypted [StreamTransport].
 */
internal class TransportUnlockInjector(
    private val transport: StreamTransport,
    private val negotiatedFeatures: Int,
    private val delayFn: suspend (Long) -> Unit = { delay(it) }
) : UnlockInjector {
    override val isEncryptedChannel: Boolean
        get() = (negotiatedFeatures and Features.SECURE_CHANNEL) != 0 &&
            transport.isSessionEncrypted

    override suspend fun wake() {
        transport.writeControl(ControlCommand.Action(DeviceAction.WAKE))
    }

    override suspend fun swipeUp(
        pointerId: Int,
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        steps: Int,
        stepDelayMs: Long
    ) {
        transport.writeControl(ControlCommand.Touch(pointerId, TouchAction.DOWN, startX, startY))
        for (step in 1..steps) {
            if (stepDelayMs > 0L) {
                delayFn(stepDelayMs)
            }
            val fraction = step.toFloat() / steps.toFloat()
            val x = startX + (endX - startX) * fraction
            val y = startY + (endY - startY) * fraction
            transport.writeControl(ControlCommand.Touch(pointerId, TouchAction.MOVE, x, y))
        }
        transport.writeControl(ControlCommand.Touch(pointerId, TouchAction.UP, endX, endY))
    }

    override suspend fun pressKey(keyCode: Int) {
        transport.writeControl(ControlCommand.Key(keyCode, KeyAction.DOWN))
        transport.writeControl(ControlCommand.Key(keyCode, KeyAction.UP))
    }
}

/**
 * Executes the opt-in unlock sequence (`WAKE -> swipe up -> PIN digits -> ENTER`) at most **once**
 * per connect attempt, only over an AEAD-encrypted channel, without ever logging digits or retrying
 * automatically (`RQ-04`).
 */
class UnlockSequencer(
    private val timings: UnlockTimings = UnlockTimings(),
    private val delayFn: suspend (Long) -> Unit = { delay(it) },
    private val onDiagnostics: (String) -> Unit = {}
) {
    private val attempted = AtomicBoolean(false)

    val hasAttempted: Boolean
        get() = attempted.get()

    suspend fun attemptOnce(
        pinProvider: () -> CharArray?,
        injector: UnlockInjector
    ): UnlockAttemptResult {
        var result: UnlockAttemptResult
        if (attempted.get()) {
            result = UnlockAttemptResult.AlreadyAttempted
        } else if (!injector.isEncryptedChannel) {
            onDiagnostics("outcome=blocked_unencrypted pin=****")
            result = UnlockAttemptResult.BlockedUnencrypted
        } else {
            result = executeWithProvider(pinProvider, injector)
        }
        return result
    }

    private suspend fun executeWithProvider(
        pinProvider: () -> CharArray?,
        injector: UnlockInjector
    ): UnlockAttemptResult {
        var loadedPin: CharArray? = null
        var earlyResult: UnlockAttemptResult? = null
        try {
            loadedPin = pinProvider()
        } catch (_: PinAuthenticationRequiredException) {
            onDiagnostics("outcome=auth_required pin=****")
            earlyResult = UnlockAttemptResult.CredentialAuthRequired
        } catch (_: KeyStoreSecurityException) {
            onDiagnostics("outcome=pin_store_error pin=****")
            earlyResult = UnlockAttemptResult.Failed("pin_store_error")
        } catch (_: IllegalStateException) {
            onDiagnostics("outcome=pin_store_error pin=****")
            earlyResult = UnlockAttemptResult.Failed("pin_store_error")
        }
        val pin = loadedPin
        return when {
            earlyResult != null -> earlyResult

            pin == null -> {
                onDiagnostics("outcome=no_pin_configured")
                UnlockAttemptResult.NoPinConfigured
            }

            else -> executePinSequence(pin, injector)
        }
    }

    private suspend fun executePinSequence(
        pin: CharArray,
        injector: UnlockInjector
    ): UnlockAttemptResult {
        if (!attempted.compareAndSet(false, true)) {
            pin.fill('\u0000')
            return UnlockAttemptResult.AlreadyAttempted
        }
        return try {
            UnlockPinRules.validatePinDigits(pin)
            runUnlockSequence(pin, injector)
            onDiagnostics("outcome=submitted pin=****")
            UnlockAttemptResult.Submitted
        } catch (_: IllegalArgumentException) {
            onDiagnostics("outcome=invalid_pin_format pin=****")
            UnlockAttemptResult.Failed("invalid_pin_format")
        } catch (_: IOException) {
            onDiagnostics("outcome=transport_error pin=****")
            UnlockAttemptResult.Failed("transport_error")
        } finally {
            pin.fill('\u0000')
        }
    }

    private suspend fun runUnlockSequence(pin: CharArray, injector: UnlockInjector) {
        injector.wake()
        if (timings.afterWakeDelayMs > 0L) {
            delayFn(timings.afterWakeDelayMs)
        }
        injector.swipeUp(
            pointerId = UNLOCK_SWIPE_POINTER_ID,
            startX = SWIPE_START_X,
            startY = SWIPE_START_Y,
            endX = SWIPE_END_X,
            endY = SWIPE_END_Y,
            steps = timings.swipeSteps,
            stepDelayMs = timings.swipeStepDelayMs
        )
        if (timings.afterSwipeDelayMs > 0L) {
            delayFn(timings.afterSwipeDelayMs)
        }
        for (digit in pin) {
            injector.pressKey(KeyCodes.forDigit(digit))
            if (timings.betweenDigitsDelayMs > 0L) {
                delayFn(timings.betweenDigitsDelayMs)
            }
        }
        injector.pressKey(KeyCodes.ENTER)
    }

    companion object {
        const val UNLOCK_SWIPE_POINTER_ID = ProtocolV2.MAX_POINTER_ID
        private const val SWIPE_START_X = 0.5f
        private const val SWIPE_START_Y = 0.80f
        private const val SWIPE_END_X = 0.5f
        private const val SWIPE_END_Y = 0.20f
    }
}

/**
 * Coordinates the opt-in Unlock Helper for a single `connect()` invocation so reconnects and
 * repeated `LOCKED` statuses never perform a second PIN attempt (`RQ-04`).
 */
internal class ActiveUnlockHelper(
    private val targetId: String?,
    private val pinStore: UnlockPinStore?,
    private val sequencer: UnlockSequencer,
    private val delayFn: suspend (Long) -> Unit = { delay(it) },
    private val onDiagnostics: (String) -> Unit = {}
) {
    @Volatile
    var currentState: UnlockAttemptState = UnlockAttemptState.Idle
        private set

    @Volatile
    private var activeJob: Job? = null

    fun handleLockStatus(
        scope: CoroutineScope,
        locked: Boolean,
        binding: ActiveUnlockSessionBinding
    ) {
        if (!locked) {
            markUnlockedIfPending(binding.stateHolder)
        } else if (targetId != null && pinStore?.isEnabled(targetId) == true) {
            if (sequencer.hasAttempted) {
                markStillLockedIfSubmitted(binding.stateHolder)
            } else if (activeJob?.isActive != true) {
                launchUnlockAttempt(scope, targetId, pinStore, binding)
            }
        }
    }

    private fun markUnlockedIfPending(stateHolder: SessionStateHolder) {
        val state = currentState
        if (state == UnlockAttemptState.InProgress ||
            state == UnlockAttemptState.Submitted ||
            state == UnlockAttemptState.LockedAfterAttempt
        ) {
            updateState(stateHolder, UnlockAttemptState.Succeeded)
            onDiagnostics("outcome=unlocked")
        }
    }

    private fun markStillLockedIfSubmitted(stateHolder: SessionStateHolder) {
        if (activeJob?.isActive != true &&
            (
                currentState == UnlockAttemptState.Submitted ||
                    currentState == UnlockAttemptState.InProgress
                )
        ) {
            updateState(stateHolder, UnlockAttemptState.LockedAfterAttempt)
            onDiagnostics("outcome=still_locked_no_retry pin=****")
        }
    }

    private fun launchUnlockAttempt(
        scope: CoroutineScope,
        deviceId: String,
        store: UnlockPinStore,
        binding: ActiveUnlockSessionBinding
    ) {
        updateState(binding.stateHolder, UnlockAttemptState.InProgress)
        activeJob = scope.launch {
            var completed = false
            try {
                val injector = TransportUnlockInjector(
                    transport = binding.transport,
                    negotiatedFeatures = binding.negotiatedFeatures,
                    delayFn = delayFn
                )
                val result = sequencer.attemptOnce({ store.loadPin(deviceId) }, injector)
                val mapped = mapOutcome(result, binding.stateHolder)
                updateState(binding.stateHolder, mapped)
                completed = true
            } finally {
                if (!completed && currentState == UnlockAttemptState.InProgress) {
                    updateState(binding.stateHolder, UnlockAttemptState.Failed)
                }
            }
        }
    }

    private fun mapOutcome(
        result: UnlockAttemptResult,
        stateHolder: SessionStateHolder
    ): UnlockAttemptState = when (result) {
        UnlockAttemptResult.Submitted -> {
            val streaming = stateHolder.current as? SessionState.Streaming
            if (streaming?.isScreenLocked == false) {
                UnlockAttemptState.Succeeded
            } else {
                UnlockAttemptState.Submitted
            }
        }

        UnlockAttemptResult.BlockedUnencrypted -> UnlockAttemptState.BlockedUnencrypted

        UnlockAttemptResult.CredentialAuthRequired -> UnlockAttemptState.CredentialAuthRequired

        UnlockAttemptResult.NoPinConfigured -> UnlockAttemptState.Idle

        is UnlockAttemptResult.Failed -> UnlockAttemptState.Failed

        UnlockAttemptResult.AlreadyAttempted -> currentState
    }

    private fun updateState(stateHolder: SessionStateHolder, nextState: UnlockAttemptState) {
        currentState = nextState
        stateHolder.lastUnlockAttemptState = nextState
        stateHolder.updateStreaming { it.copy(unlockAttemptState = nextState) }
    }
}

internal class ActiveUnlockSessionBinding(
    private val helper: ActiveUnlockHelper,
    val transport: StreamTransport,
    val negotiatedFeatures: Int,
    val stateHolder: SessionStateHolder
) {
    fun onLockStatus(scope: CoroutineScope, locked: Boolean) {
        helper.handleLockStatus(scope, locked, this)
    }
}
