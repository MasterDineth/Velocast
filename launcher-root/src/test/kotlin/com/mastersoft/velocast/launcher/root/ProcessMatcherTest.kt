package com.mastersoft.velocast.launcher.root

import com.mastersoft.velocast.server.LaunchedServerEndpoint
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ProcessMatcherTest {

    @Test
    fun `matches exact app_process argv from NUL-delimited proc cmdline`() {
        val raw = listOf(
            "/system/bin/app_process64",
            "/system/bin",
            "com.mastersoft.velocast.server.Main",
            "--port",
            "27183",
            "--bind",
            "0.0.0.0",
            "--state-dir",
            "/data/adb/velocast",
            "--secret-from-stdin"
        ).joinToString(separator = "\u0000", postfix = "\u0000").toByteArray(Charsets.UTF_8)

        val parsed = ProcessMatcher.parseProcCmdline(raw)
        assertEquals(10, parsed.size)
        assertTrue(
            ProcessMatcher.verifyPidBeforeKill(
                pid = 4321,
                procCmdlineBytes = raw,
                expected = ExpectedServerArgv(port = 27183)
            )
        )
    }

    @Test
    fun `rejects substring matches in shell wrappers and grep commands`() {
        val shellWrapper = listOf(
            "/system/bin/sh",
            "-c",
            "ps | grep com.mastersoft.velocast.server.Main --state-dir /data/adb/velocast"
        )
        val suWrapper = listOf(
            "su",
            "-c",
            "/system/bin/app_process /system/bin com.mastersoft.velocast.server.Main"
        )
        val wrongStateDir = listOf(
            "/system/bin/app_process",
            "/system/bin",
            "com.mastersoft.velocast.server.Main",
            "--state-dir",
            "/data/local/tmp"
        )
        val wrongPort = listOf(
            "/system/bin/app_process",
            "/system/bin",
            "com.mastersoft.velocast.server.Main",
            "--port",
            "27184",
            "--state-dir",
            "/data/adb/velocast"
        )

        assertFalse(ProcessMatcher.matchesServerArgv(shellWrapper))
        assertFalse(ProcessMatcher.matchesServerArgv(suWrapper))
        assertFalse(ProcessMatcher.matchesServerArgv(wrongStateDir))
        assertFalse(
            ProcessMatcher.matchesServerArgv(
                wrongPort,
                ExpectedServerArgv(port = 27183)
            )
        )
    }

    @Test
    fun `rejects pid zero or one and empty or missing cmdline`() {
        val validBytes = listOf(
            "/system/bin/app_process",
            "/system/bin",
            "com.mastersoft.velocast.server.Main",
            "--state-dir",
            "/data/adb/velocast"
        ).joinToString("\u0000").toByteArray(Charsets.UTF_8)

        assertFalse(ProcessMatcher.verifyPidBeforeKill(0, validBytes))
        assertFalse(ProcessMatcher.verifyPidBeforeKill(1, validBytes))
        assertFalse(ProcessMatcher.verifyPidBeforeKill(-5, validBytes))
        assertFalse(ProcessMatcher.verifyPidBeforeKill(2500, null))
        assertFalse(ProcessMatcher.verifyPidBeforeKill(2500, ByteArray(0)))
        assertFalse(ProcessMatcher.verifyPidLinesBeforeKill(2500, emptyList()))
    }

    @Test
    fun `matches newline-delimited proc cmdline lines with trailing blank lines`() {
        val lines = listOf(
            "/system/bin/app_process32",
            "/system/bin",
            "com.mastersoft.velocast.server.Main",
            "--port",
            "27183",
            "--state-dir",
            "/data/adb/velocast",
            "",
            ""
        )
        assertTrue(
            ProcessMatcher.verifyPidLinesBeforeKill(
                pid = 999,
                procCmdlineLines = lines,
                expected = ExpectedServerArgv(port = 27183)
            )
        )
    }
}
