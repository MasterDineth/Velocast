package com.mastersoft.velocast.launcher.root

/** Expected exact argv elements for a VeloCast server process (`SEC-07`). */
data class ExpectedServerArgv(
    val mainClass: String = RootPaths.MAIN_CLASS,
    val stateDir: String = RootPaths.STATE_DIR,
    val port: Int? = null
)

/**
 * Exact `/proc/<pid>/cmdline` argv matcher (`SEC-07`).
 *
 * Never uses substring matching and never approves killing PIDs <= 1 or wrapper shells whose argv
 * merely mentions the main class name inside `-c` or `grep`.
 */
object ProcessMatcher {
    private val ALLOWED_APP_PROCESS_ARGV0 = setOf(
        "/system/bin/app_process",
        "/system/bin/app_process64",
        "/system/bin/app_process32",
        "app_process",
        "app_process64",
        "app_process32"
    )

    private const val MIN_USER_PID = 2
    private const val INDEX_ARGV0 = 0
    private const val INDEX_NICE_NAME_DIR = 1
    private const val INDEX_MAIN_CLASS = 2
    private const val REQUIRED_PREFIX_SIZE = 3

    /** Parses raw NUL-delimited `/proc/<pid>/cmdline` bytes into exact argv elements. */
    fun parseProcCmdline(rawBytes: ByteArray): List<String> {
        if (rawBytes.isEmpty()) return emptyList()
        val args = ArrayList<String>()
        var start = 0
        for (i in rawBytes.indices) {
            if (rawBytes[i] == 0.toByte()) {
                if (i > start) {
                    args += String(rawBytes, start, i - start, Charsets.UTF_8)
                } else if (args.isNotEmpty()) {
                    // Preserve empty interior args, skip trailing NUL padding below.
                    args += ""
                }
                start = i + 1
            }
        }
        if (start < rawBytes.size) {
            args += String(rawBytes, start, rawBytes.size - start, Charsets.UTF_8)
        }
        while (args.isNotEmpty() && args.last().isEmpty()) {
            args.removeAt(args.lastIndex)
        }
        return args
    }

    /** Parses newline-split output of `tr '\0' '\n' < /proc/<pid>/cmdline`. */
    fun parseProcCmdlineLines(lines: List<String>): List<String> {
        val cleaned = lines.toMutableList()
        while (cleaned.isNotEmpty() && cleaned.last().isEmpty()) {
            cleaned.removeAt(cleaned.lastIndex)
        }
        return cleaned
    }

    /**
     * Returns `true` iff [argv] exactly starts with an `app_process` binary, `/system/bin`,
     * [ExpectedServerArgv.mainClass], and carries exact `--state-dir` (and optional `--port`) flags.
     */
    fun matchesServerArgv(
        argv: List<String>,
        expected: ExpectedServerArgv = ExpectedServerArgv()
    ): Boolean {
        val hasExpectedPrefix = argv.size >= REQUIRED_PREFIX_SIZE &&
            argv[INDEX_ARGV0] in ALLOWED_APP_PROCESS_ARGV0 &&
            argv[INDEX_NICE_NAME_DIR] == RootPaths.APP_PROCESS_DIR &&
            argv[INDEX_MAIN_CLASS] == expected.mainClass
        if (!hasExpectedPrefix) return false

        val flags = argv.subList(REQUIRED_PREFIX_SIZE, argv.size)
        val hasStateDir = hasExactFlagValue(flags, "--state-dir", expected.stateDir)
        val hasPort = expected.port == null ||
            hasExactFlagValue(flags, "--port", expected.port.toString())
        return hasStateDir && hasPort
    }

    fun verifyPidBeforeKill(
        pid: Int,
        procCmdlineBytes: ByteArray?,
        expected: ExpectedServerArgv = ExpectedServerArgv()
    ): Boolean {
        if (pid < MIN_USER_PID || procCmdlineBytes == null) return false
        val argv = parseProcCmdline(procCmdlineBytes)
        return matchesServerArgv(argv, expected)
    }

    fun verifyPidLinesBeforeKill(
        pid: Int,
        procCmdlineLines: List<String>?,
        expected: ExpectedServerArgv = ExpectedServerArgv()
    ): Boolean {
        if (pid < MIN_USER_PID || procCmdlineLines == null) return false
        val argv = parseProcCmdlineLines(procCmdlineLines)
        return matchesServerArgv(argv, expected)
    }

    private fun hasExactFlagValue(
        flags: List<String>,
        flagName: String,
        expectedValue: String
    ): Boolean {
        var i = 0
        while (i < flags.size) {
            when (flags[i]) {
                flagName -> {
                    return i + 1 < flags.size && flags[i + 1] == expectedValue
                }

                "--port", "--bind", "--state-dir", "--auth-mode",
                "--log-level", "--bitrate-mode", "--send-buffer-bytes" -> {
                    i += 2
                }

                else -> i += 1
            }
        }
        return false
    }
}
