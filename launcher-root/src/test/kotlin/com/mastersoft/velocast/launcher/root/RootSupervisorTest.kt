package com.mastersoft.velocast.launcher.root

import com.mastersoft.velocast.server.LaunchedServerEndpoint
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RootSupervisorTest {

    @Test
    fun `exponential backoff doubles up to 60 second cap`() {
        var nowMs = 10_000L
        val supervisor = RootSupervisor(
            policy = RootSupervisionPolicy(
                initialBackoffMs = 1_000L,
                maxBackoffMs = 60_000L,
                backoffMultiplier = 2L,
                maxFailuresInWindow = 10,
                failureWindowMs = 600_000L
            ),
            clock = { nowMs }
        )

        val expectedDelays =
            listOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L, 32_000L, 60_000L, 60_000L)
        val actualDelays = mutableListOf<Long>()
        for (i in expectedDelays.indices) {
            nowMs += 500L
            val state = supervisor.recordFailure("crash $i", nowMs)
            assertTrue(state is RootSupervisorState.BackingOff)
            actualDelays += (state as RootSupervisorState.BackingOff).nextRetryDelayMs
        }
        assertEquals(expectedDelays, actualDelays)
    }

    @Test
    fun `stops supervising after N failures within window and reports reason`() = runTest {
        val supervisor = RootSupervisor(
            policy = RootSupervisionPolicy(
                initialBackoffMs = 1_000L,
                maxBackoffMs = 60_000L,
                backoffMultiplier = 2L,
                maxFailuresInWindow = 3,
                failureWindowMs = 60_000L,
                healthCheckIntervalMs = 5_000L
            ),
            clock = { testScheduler.currentTime },
            sleepFn = { ms -> delay(ms) }
        )

        val initial = LaunchedServerEndpoint(
            bindAddress = "0.0.0.0",
            port = 27183,
            pid = 100,
            uid = 0,
            launchMethod = RootPaths.LAUNCH_METHOD_ROOT
        )
        var restartsAttempted = 0
        val job = supervisor.launchSupervision(
            scope = this,
            initialEndpoint = initial,
            isAlive = { false },
            restartAction = {
                restartsAttempted += 1
                if (restartsAttempted == 1) {
                    LaunchedServerEndpoint(
                        "0.0.0.0",
                        27183,
                        pid = 101,
                        uid = 0,
                        launchMethod = "root"
                    )
                } else {
                    throw RootLauncherException("bind failed")
                }
            }
        )
        job.join()

        val state = supervisor.state.value
        assertTrue(state is RootSupervisorState.StoppedAfterCrashLoop)
        val stopped = state as RootSupervisorState.StoppedAfterCrashLoop
        assertEquals(3, stopped.failureCount)
        assertEquals(60_000L, stopped.windowMs)
        assertTrue(stopped.reason.contains("Stopped after 3 failures within 60s"))
        assertEquals(2, restartsAttempted)
    }

    @Test
    fun `failures outside sliding window expire and do not trigger crash loop`() {
        var nowMs = 1_000L
        val supervisor = RootSupervisor(
            policy = RootSupervisionPolicy(
                initialBackoffMs = 1_000L,
                maxBackoffMs = 60_000L,
                maxFailuresInWindow = 3,
                failureWindowMs = 30_000L,
                stableRunResetMs = 20_000L
            ),
            clock = { nowMs }
        )

        assertTrue(supervisor.recordFailure("crash 1", nowMs) is RootSupervisorState.BackingOff)
        nowMs += 1_000L
        assertTrue(supervisor.recordFailure("crash 2", nowMs) is RootSupervisorState.BackingOff)

        // Advance past window (30s) so earlier 2 failures expire
        nowMs += 35_000L
        val third = supervisor.recordFailure("crash 3", nowMs)
        assertTrue(third is RootSupervisorState.BackingOff)
        assertEquals(1, (third as RootSupervisorState.BackingOff).failureCountInWindow)
    }
}
