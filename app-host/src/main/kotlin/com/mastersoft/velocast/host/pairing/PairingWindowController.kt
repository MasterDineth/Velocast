package com.mastersoft.velocast.host.pairing

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Tracks whether the user explicitly opened a pairing window on the old phone (`S08B`).
 *
 * When a pairing window is open (default 5 minutes) OR no `PAIRING_SECRET` is stored yet,
 * [PairingProvider] accepts a `setPairing` call from ADB shell (`uid 2000`) or root (`uid 0`).
 */
class PairingWindowController(
    private val elapsedClockMs: () -> Long = SystemClock::elapsedRealtime
) {
    private val lock = Any()
    private var openUntilElapsedMs: Long = CLOSED_SENTINEL
    private val _pairingCompletedCount = MutableStateFlow(0L)
    val pairingCompletedCount: StateFlow<Long> = _pairingCompletedCount.asStateFlow()

    fun openWindow(durationMs: Long = DEFAULT_WINDOW_DURATION_MS) {
        require(durationMs > 0L) { "durationMs must be positive" }
        synchronized(lock) {
            openUntilElapsedMs = elapsedClockMs() + durationMs
        }
    }

    fun closeWindow() {
        synchronized(lock) {
            openUntilElapsedMs = CLOSED_SENTINEL
        }
    }

    fun markPairingCompleted() {
        synchronized(lock) {
            openUntilElapsedMs = CLOSED_SENTINEL
            _pairingCompletedCount.value += 1L
        }
    }

    fun isOpen(): Boolean = synchronized(lock) {
        openUntilElapsedMs != CLOSED_SENTINEL && elapsedClockMs() < openUntilElapsedMs
    }

    fun remainingMs(): Long = synchronized(lock) {
        if (openUntilElapsedMs == CLOSED_SENTINEL) {
            0L
        } else {
            (openUntilElapsedMs - elapsedClockMs()).coerceAtLeast(0L)
        }
    }

    companion object {
        const val DEFAULT_WINDOW_DURATION_MS = 5 * 60 * 1_000L
        private const val CLOSED_SENTINEL = Long.MIN_VALUE
    }
}
