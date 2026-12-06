package com.mastersoft.velocast.launcher.root

import com.topjohnwu.superuser.Shell
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RootShellTest {

    @Test
    fun `non-root shell is closed and not cached across calls when root is later granted`() =
        runTest {
            val nonRootShell = FakeShell(root = false)
            val rootShell = FakeShell(root = true)
            var factoryCalls = 0

            val persistentShell = LibsuPersistentRootShell(
                timeoutSeconds = 5L,
                ioDispatcher = UnconfinedTestDispatcher(testScheduler),
                shellFactory = {
                    factoryCalls += 1
                    if (factoryCalls == 1) nonRootShell else rootShell
                }
            )

            try {
                assertFalse(persistentShell.isRootGranted())
                assertTrue(nonRootShell.closed)
                assertFalse(persistentShell.isAlive())
                assertEquals(1, factoryCalls)

                assertTrue(persistentShell.isRootGranted())
                assertFalse(rootShell.closed)
                assertTrue(persistentShell.isAlive())
                assertEquals(2, factoryCalls)

                // Subsequent check reuses the cached alive root shell without re-invoking factory.
                assertTrue(persistentShell.isRootGranted())
                assertEquals(2, factoryCalls)
            } finally {
                persistentShell.close()
            }
        }

    private class FakeShell(private val root: Boolean) : Shell() {
        var closed: Boolean = false
        private var alive: Boolean = true

        override fun getStatus(): Int = if (root) ROOT_SHELL else NON_ROOT_SHELL

        override fun isAlive(): Boolean = alive

        override fun waitAndClose(timeout: Long, unit: TimeUnit): Boolean {
            close()
            return true
        }

        override fun close() {
            closed = true
            alive = false
        }

        override fun newJob(): Job = throw UnsupportedOperationException("Not needed for this test")

        override fun execTask(task: Task): Unit =
            throw UnsupportedOperationException("Not needed for this test")

        override fun submitTask(task: Task): Unit =
            throw UnsupportedOperationException("Not needed for this test")
    }
}
