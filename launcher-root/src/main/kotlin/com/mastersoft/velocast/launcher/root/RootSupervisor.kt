package com.mastersoft.velocast.launcher.root

import com.mastersoft.velocast.server.LaunchedServerEndpoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Configuration for [RootSupervisor] crash-restart back-off and crash-loop protection. */
data class RootSupervisionPolicy(
    val initialBackoffMs: Long = DEFAULT_INITIAL_BACKOFF_MS,
    val maxBackoffMs: Long = DEFAULT_MAX_BACKOFF_MS,
    val backoffMultiplier: Long = DEFAULT_BACKOFF_MULTIPLIER,
    val maxFailuresInWindow: Int = DEFAULT_MAX_FAILURES_IN_WINDOW,
    val failureWindowMs: Long = DEFAULT_FAILURE_WINDOW_MS,
    val healthCheckIntervalMs: Long = DEFAULT_HEALTH_CHECK_INTERVAL_MS,
    val stableRunResetMs: Long = DEFAULT_STABLE_RUN_RESET_MS
) {
    init {
        require(initialBackoffMs > 0L) { "initialBackoffMs must be positive" }
        require(maxBackoffMs >= initialBackoffMs) { "maxBackoffMs must be >= initialBackoffMs" }
        require(backoffMultiplier >= 1L) { "backoffMultiplier must be >= 1" }
        require(maxFailuresInWindow >= 1) { "maxFailuresInWindow must be >= 1" }
        require(failureWindowMs > 0L) { "failureWindowMs must be positive" }
        require(healthCheckIntervalMs > 0L) { "healthCheckIntervalMs must be positive" }
        require(stableRunResetMs >= 0L) { "stableRunResetMs must be >= 0" }
    }

    companion object {
        const val DEFAULT_INITIAL_BACKOFF_MS = 1_000L
        const val DEFAULT_MAX_BACKOFF_MS = 60_000L
        const val DEFAULT_BACKOFF_MULTIPLIER = 2L
        const val DEFAULT_MAX_FAILURES_IN_WINDOW = 5
        const val DEFAULT_FAILURE_WINDOW_MS = 300_000L
        const val DEFAULT_HEALTH_CHECK_INTERVAL_MS = 5_000L
        const val DEFAULT_STABLE_RUN_RESET_MS = 60_000L
    }
}

/** Observable supervision state surfaced to `:app-host` and the status model. */
sealed interface RootSupervisorState {
    data object Idle : RootSupervisorState

    data class Starting(val attempt: Int) : RootSupervisorState

    data class Running(val endpoint: LaunchedServerEndpoint, val restartCount: Int) :
        RootSupervisorState

    data class BackingOff(
        val attempt: Int,
        val nextRetryDelayMs: Long,
        val failureCountInWindow: Int,
        val lastFailureReason: String
    ) : RootSupervisorState

    data class StoppedAfterCrashLoop(
        val failureCount: Int,
        val windowMs: Long,
        val reason: String
    ) : RootSupervisorState

    data class Failed(val reason: String) : RootSupervisorState
}

/**
 * Supervises the root-launched server process:
 * - restarts on unexpected exit with exponential back-off capped at [RootSupervisionPolicy.maxBackoffMs]
 *   (default 60 s);
 * - stops restarting after [RootSupervisionPolicy.maxFailuresInWindow] failures inside
 *   [RootSupervisionPolicy.failureWindowMs] and reports the reason via [state].
 */
class RootSupervisor(
    private val policy: RootSupervisionPolicy = RootSupervisionPolicy(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val sleepFn: suspend (Long) -> Unit = { ms -> delay(ms) }
) {
    private val lock = Any()
    private val failureTimestamps = ArrayDeque<Long>()
    private var nextBackoffMs: Long = policy.initialBackoffMs
    private var restartCount: Int = 0
    private var lastStartedAtMs: Long = 0L

    private val _state = MutableStateFlow<RootSupervisorState>(RootSupervisorState.Idle)
    val state: StateFlow<RootSupervisorState> = _state.asStateFlow()

    fun reset() {
        synchronized(lock) {
            failureTimestamps.clear()
            nextBackoffMs = policy.initialBackoffMs
            restartCount = 0
            lastStartedAtMs = 0L
        }
        _state.value = RootSupervisorState.Idle
    }

    fun markStarting(attempt: Int) {
        _state.value = RootSupervisorState.Starting(attempt = attempt)
    }

    fun markRunning(endpoint: LaunchedServerEndpoint) {
        val currentRestartCount = synchronized(lock) {
            lastStartedAtMs = clock()
            restartCount
        }
        _state.value = RootSupervisorState.Running(
            endpoint = endpoint,
            restartCount = currentRestartCount
        )
    }

    fun markFailed(reason: String) {
        _state.value = RootSupervisorState.Failed(reason)
    }

    /**
     * Records a crash/failure at [nowMs], pruning failures outside [RootSupervisionPolicy.failureWindowMs].
     * Transitions either to [RootSupervisorState.BackingOff] or [RootSupervisorState.StoppedAfterCrashLoop].
     */
    fun recordFailure(reason: String, nowMs: Long = clock()): RootSupervisorState =
        synchronized(lock) {
            val windowStart = nowMs - policy.failureWindowMs
            while (failureTimestamps.isNotEmpty() && failureTimestamps.first() < windowStart) {
                failureTimestamps.removeFirst()
            }
            if (lastStartedAtMs > 0L && (nowMs - lastStartedAtMs) >= policy.stableRunResetMs) {
                nextBackoffMs = policy.initialBackoffMs
            }
            failureTimestamps.addLast(nowMs)
            val count = failureTimestamps.size
            val nextState = if (count >= policy.maxFailuresInWindow) {
                RootSupervisorState.StoppedAfterCrashLoop(
                    failureCount = count,
                    windowMs = policy.failureWindowMs,
                    reason = "Stopped after $count failures within " +
                        "${policy.failureWindowMs / MS_PER_SECOND}s: $reason"
                )
            } else {
                val delayMs = nextBackoffMs
                nextBackoffMs = (nextBackoffMs * policy.backoffMultiplier)
                    .coerceAtMost(policy.maxBackoffMs)
                restartCount += 1
                RootSupervisorState.BackingOff(
                    attempt = count,
                    nextRetryDelayMs = delayMs,
                    failureCountInWindow = count,
                    lastFailureReason = reason
                )
            }
            _state.value = nextState
            nextState
        }

    /**
     * Monitors an already-running [initialEndpoint] via [isAlive] (using the shared status channel,
     * never `/proc`) and restarts via [restartAction] when it exits unexpectedly.
     */
    fun launchSupervision(
        scope: CoroutineScope,
        initialEndpoint: LaunchedServerEndpoint,
        isAlive: suspend (LaunchedServerEndpoint) -> Boolean,
        restartAction: suspend () -> LaunchedServerEndpoint
    ): Job = scope.launch {
        var currentEndpoint = initialEndpoint
        markRunning(currentEndpoint)
        var keepSupervising = true

        while (isActive && keepSupervising) {
            sleepFn(policy.healthCheckIntervalMs)
            if (!isActive) {
                keepSupervising = false
            } else if (isAlive(currentEndpoint)) {
                val now = clock()
                synchronized(lock) {
                    if (lastStartedAtMs > 0L &&
                        (now - lastStartedAtMs) >= policy.stableRunResetMs
                    ) {
                        nextBackoffMs = policy.initialBackoffMs
                    }
                }
            } else {
                val restarted = attemptRestartLoop(restartAction)
                if (restarted == null) {
                    keepSupervising = false
                } else {
                    currentEndpoint = restarted
                }
            }
        }
    }

    private suspend fun CoroutineScope.attemptRestartLoop(
        restartAction: suspend () -> LaunchedServerEndpoint
    ): LaunchedServerEndpoint? {
        var reason = "Root server exited unexpectedly"
        var result: LaunchedServerEndpoint? = null
        var keepRetrying = true

        while (isActive && keepRetrying) {
            when (val failureState = recordFailure(reason)) {
                is RootSupervisorState.BackingOff -> {
                    sleepFn(failureState.nextRetryDelayMs)
                    if (!isActive) {
                        keepRetrying = false
                    } else {
                        markStarting(failureState.attempt + 1)
                        try {
                            val endpoint = restartAction()
                            markRunning(endpoint)
                            result = endpoint
                            keepRetrying = false
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: IllegalStateException) {
                            reason = e.message ?: "Restart failed"
                        }
                    }
                }

                else -> keepRetrying = false
            }
        }
        return result
    }

    private companion object {
        const val MS_PER_SECOND = 1_000L
    }
}
