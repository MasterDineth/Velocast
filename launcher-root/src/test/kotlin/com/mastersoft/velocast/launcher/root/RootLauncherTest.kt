package com.mastersoft.velocast.launcher.root

import com.mastersoft.velocast.protocol.SessionSecrets
import com.mastersoft.velocast.server.HostServerLaunchConfig
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RootLauncherTest {

    @Test
    fun `uiMetadata exposes Optional Advanced and security warning flags`() {
        val launcher = RootLauncher(
            shell = FakePersistentRootShell(),
            targetProvider = { RootLaunchTarget.PushedJar() }
        )
        try {
            assertTrue(launcher.uiMetadata.isOptional)
            assertTrue(launcher.uiMetadata.isAdvanced)
            assertTrue(launcher.uiMetadata.requiresSecurityWarning)
        } finally {
            launcher.close()
        }
    }

    @Test
    fun `start uses persistent shell, stdin secret, flock, setsid, and zeros secret`() = runTest {
        val shell = FakePersistentRootShell().apply {
            rootGranted = true
            pidFileContent = null
            nextStartedPid = 4455
        }
        val statusCalls = AtomicInteger(0)
        var running = false
        val statusQuery = RootServerStatusQuery { port ->
            statusCalls.incrementAndGet()
            if (running) {
                RootServerStatus(isRunning = true, port = port, pid = 4455, method = "root")
            } else {
                RootServerStatus(isRunning = false)
            }
        }
        val launcher = RootLauncher(
            shell = shell,
            targetProvider = { RootLaunchTarget.InstalledApk("/data/app/velocast-host.apk") },
            statusQuery = statusQuery,
            clock = { testScheduler.currentTime },
            sleepFn = { ms -> delay(ms) },
            supervisorScope = this,
            ownsSupervisorScope = false
        )
        launcher.setSupervisionEnabled(false)

        val sourceSecret = SessionSecrets.generate()
        val secretHex = RootServerCommandBuilder.toLowerHex(sourceSecret)
        val passedCopy = sourceSecret.copyOf()
        try {
            shell.onStartExecuted = { running = true }
            val endpoint = launcher.start(
                config = HostServerLaunchConfig(port = 27183),
                pairingSecretProvider = { passedCopy }
            )

            assertEquals(27183, endpoint.port)
            assertEquals(4455, endpoint.pid)
            assertEquals(0, endpoint.uid)
            assertEquals("root", endpoint.launchMethod)
            // Secret passed to start must be zeroed in finally
            assertTrue(passedCopy.all { it == 0.toByte() })

            val startCmd = shell.executedCommands.first { it.contains("app_process") }
            assertTrue(startCmd.contains("flock -n 9"))
            assertTrue(startCmd.contains("setsid /system/bin/app_process"))
            assertTrue(startCmd.contains("/data/adb/velocast"))
            assertTrue(startCmd.contains("chmod 700 '/data/adb/velocast'"))
            assertTrue(startCmd.contains("--secret-from-stdin"))
            // Secret must not be passed in app_process argv flags
            val appProcessLine = startCmd.lines().first { it.contains("/system/bin/app_process") }
            assertFalse(appProcessLine.substringAfter("app_process").contains(secretHex))

            // isRunning uses statusQuery only, zero additional shell calls
            val execCountBeforeStatus = shell.executedCommands.size
            assertTrue(launcher.isRunning(27183))
            assertEquals(execCountBeforeStatus, shell.executedCommands.size)
            assertTrue(statusCalls.get() >= 2)
        } finally {
            sourceSecret.fill(0)
            launcher.close()
        }
    }

    @Test
    fun `stop verifies exact proc cmdline argv and refuses to kill mismatched PID`() = runTest {
        val shell = FakePersistentRootShell().apply {
            rootGranted = true
            pidFileContent = "8888"
            procCmdlineLines =
                listOf("sh", "-c", "sleep 60 && echo com.mastersoft.velocast.server.Main")
        }
        val launcher = RootLauncher(
            shell = shell,
            targetProvider = { RootLaunchTarget.PushedJar() },
            statusQuery = RootServerStatusQuery { RootServerStatus(isRunning = false) },
            clock = { testScheduler.currentTime },
            sleepFn = { ms -> delay(ms) },
            supervisorScope = this,
            ownsSupervisorScope = false
        )
        try {
            launcher.stop()
            assertFalse(shell.executedCommands.any { it.startsWith("kill ") })

            shell.executedCommands.clear()
            shell.pidFileContent = "9999"
            shell.procCmdlineLines = listOf(
                "/system/bin/app_process64",
                "/system/bin",
                "com.mastersoft.velocast.server.Main",
                "--port",
                "27183",
                "--state-dir",
                "/data/adb/velocast"
            )
            launcher.stop()
            assertTrue(shell.executedCommands.any { it.contains("kill -TERM 9999") })
        } finally {
            launcher.close()
        }
    }

    @Test
    fun `boot script install regenerate and remove use persistent shell`() = runTest {
        val shell = FakePersistentRootShell().apply {
            rootGranted = true
            bootScriptExists = false
        }
        val launcher = RootLauncher(
            shell = shell,
            targetProvider = { RootLaunchTarget.PushedJar() },
            supervisorScope = this,
            ownsSupervisorScope = false
        )
        val secret = SessionSecrets.generate()
        try {
            val skipped = launcher.bootScripts.regenerateIfInstalled(
                port = 27183,
                pairingSecretProvider = { secret.copyOf() }
            )
            assertEquals(Result.success(false), skipped)

            val installed = launcher.bootScripts.installOrUpdate(
                port = 27183,
                pairingSecretProvider = { secret.copyOf() }
            )
            assertTrue(installed.isSuccess)
            assertTrue(shell.bootScriptExists)
            assertTrue(shell.lastInstalledBootScript.orEmpty().contains("pm path"))
            assertTrue(shell.lastInstalledBootScript.orEmpty().contains("flock -n 9"))

            val regenerated = launcher.bootScripts.regenerateIfInstalled(
                port = 27185,
                pairingSecretProvider = { secret.copyOf() }
            )
            assertEquals(Result.success(true), regenerated)
            assertTrue(shell.lastInstalledBootScript.orEmpty().contains("PORT=\"27185\""))

            val removed = launcher.bootScripts.remove()
            assertTrue(removed.isSuccess)
            assertFalse(shell.bootScriptExists)
        } finally {
            secret.fill(0)
            launcher.close()
        }
    }

    private class FakePersistentRootShell : PersistentRootShell {
        var rootGranted = true
        var alive = true
        var pidFileContent: String? = null
        var procCmdlineLines: List<String> = emptyList()
        var nextStartedPid: Int = 1234
        var bootScriptExists: Boolean = false
        var lastInstalledBootScript: String? = null
        var onStartExecuted: (() -> Unit)? = null
        val executedCommands = mutableListOf<String>()

        override suspend fun isRootGranted(): Boolean = rootGranted

        override fun isAlive(): Boolean = alive

        override suspend fun exec(commands: List<String>): RootShellResult {
            val joined = commands.joinToString("\n")
            executedCommands += joined
            return when {
                joined.contains("cat '${RootPaths.PID_FILE}'") -> {
                    val pid = pidFileContent
                    RootShellResult(0, stdout = if (pid != null) listOf(pid) else emptyList())
                }

                joined.contains("/cmdline") -> {
                    RootShellResult(0, stdout = procCmdlineLines)
                }

                joined.contains("STARTED:") -> {
                    pidFileContent = nextStartedPid.toString()
                    onStartExecuted?.invoke()
                    RootShellResult(0, stdout = listOf("STARTED:$nextStartedPid"))
                }

                joined.contains("echo 'PRESENT'") -> {
                    RootShellResult(
                        0,
                        stdout = listOf(if (bootScriptExists) "PRESENT" else "ABSENT")
                    )
                }

                joined.contains("VELOCAST_MAGISK_EOF_") -> {
                    bootScriptExists = true
                    lastInstalledBootScript = joined
                    RootShellResult(0)
                }

                joined.startsWith("rm -f '${RootPaths.MAGISK_BOOT_SCRIPT}'") -> {
                    bootScriptExists = false
                    RootShellResult(0)
                }

                joined.startsWith("kill -") -> {
                    procCmdlineLines = emptyList()
                    RootShellResult(0)
                }

                else -> RootShellResult(0)
            }
        }

        override fun close() {
            alive = false
        }
    }
}
