package com.mastersoft.velocast.launcher.root

import com.mastersoft.velocast.protocol.AuthMode
import com.mastersoft.velocast.server.HostServerLaunchConfig

/** Code source used as `CLASSPATH` when launching `:server-core` via `app_process`. */
sealed interface RootLaunchTarget {
    val classpath: String

    data class InstalledApk(val apkPath: String) : RootLaunchTarget {
        override val classpath: String
            get() = apkPath
    }

    data class PushedJar(val jarPath: String = RootPaths.PUSHED_JAR_PATH) : RootLaunchTarget {
        override val classpath: String
            get() = jarPath
    }
}

/**
 * Builds root shell commands for starting, verifying, stopping, and reading logs from `:server-core`
 * under `/data/adb/velocast` (`0700` dir, `0600` files) with `flock` + `setsid` + stdin secret
 * delivery (`SEC-06`, `SEC-07`).
 */
object RootServerCommandBuilder {
    private const val BYTE_MASK = 0xFF
    private const val HIGH_NIBBLE_SHIFT = 4
    private const val LOW_NIBBLE_MASK = 0x0F
    private val HEX_DIGITS = "0123456789abcdef".toCharArray()
    private val SAFE_PATH_REGEX = Regex("^[A-Za-z0-9._/@:+~=-]+$")
    private val SAFE_HEX_REGEX = Regex("^[0-9a-fA-F]+$")
    private val SAFE_SIGNAL_SET = setOf("TERM", "KILL", "INT")

    fun toLowerHex(bytes: ByteArray): String {
        val out = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and BYTE_MASK
            out[i * 2] = HEX_DIGITS[v ushr HIGH_NIBBLE_SHIFT]
            out[i * 2 + 1] = HEX_DIGITS[v and LOW_NIBBLE_MASK]
        }
        return String(out)
    }

    fun validateSafePath(path: String): String {
        require(path.isNotBlank() && SAFE_PATH_REGEX.matches(path)) {
            "Unsafe filesystem path: $path"
        }
        return path
    }

    fun validateHexSecret(secretHex: String): String {
        require(secretHex.isNotEmpty() && SAFE_HEX_REGEX.matches(secretHex)) {
            "Secret hex must be non-empty hexadecimal"
        }
        return secretHex
    }

    /**
     * Builds the start script fed over the persistent root shell's stdin.
     *
     * Uses `flock -n` on [RootPaths.LOCK_FILE] for single-instance enforcement, `setsid` to detach
     * `app_process`, and a shell builtin (`printf`) piped into `--secret-from-stdin` so the pairing
     * secret never appears in any process argv.
     */
    fun buildStartScript(
        target: RootLaunchTarget,
        config: HostServerLaunchConfig,
        secretHex: String
    ): String {
        val classpath = validateSafePath(target.classpath)
        val bindAddress = validateSafePath(config.bindAddress)
        val validatedHex = validateHexSecret(secretHex)
        val authModeArg = when (config.authMode) {
            AuthMode.SESSION_SECRET -> "session"
            AuthMode.PAIRING_SECRET -> "pairing"
        }
        val serverArgs = buildString {
            append(RootPaths.APP_PROCESS_BIN)
            append(' ')
            append(RootPaths.APP_PROCESS_DIR)
            append(' ')
            append(RootPaths.MAIN_CLASS)
            append(" --port ").append(config.port)
            append(" --bind '").append(bindAddress).append('\'')
            append(" --state-dir '").append(RootPaths.STATE_DIR).append('\'')
            append(" --secret-from-stdin")
            append(" --auth-mode ").append(authModeArg)
            append(" --log-level ").append(config.logLevel.name)
            append(" --bitrate-mode ").append(config.bitrateMode.wireName)
            append(" --send-buffer-bytes ").append(config.sendBufferBytes)
        }
        return """
            (
            umask 077
            mkdir -p '${RootPaths.STATE_DIR}'
            chmod 700 '${RootPaths.STATE_DIR}'
            rm -f '${RootPaths.LEGACY_SECRET_FILE}'
            : > '${RootPaths.LOG_FILE}'
            chmod 600 '${RootPaths.LOG_FILE}'
            : > '${RootPaths.PROCESS_LOG_FILE}'
            chmod 600 '${RootPaths.PROCESS_LOG_FILE}'
            touch '${RootPaths.LOCK_FILE}'
            chmod 600 '${RootPaths.LOCK_FILE}'
            if [ ! -f '$classpath' ]; then
                echo 'MISSING_CLASSPATH:$classpath' >&2
                exit 12
            fi
            exec 9>'${RootPaths.LOCK_FILE}'
            if command -v flock >/dev/null 2>&1; then
                if ! flock -n 9; then
                    echo 'ALREADY_LOCKED' >&2
                    exit 11
                fi
            fi
            trap '' HUP
            export CLASSPATH='$classpath'
            if command -v setsid >/dev/null 2>&1; then
                { printf '%s\n' '$validatedHex'; } | setsid $serverArgs >> '${RootPaths.PROCESS_LOG_FILE}' 2>&1 &
            else
                { printf '%s\n' '$validatedHex'; } | $serverArgs >> '${RootPaths.PROCESS_LOG_FILE}' 2>&1 &
            fi
            DAEMON_PID=${'$'}!
            printf '%s\n' "${'$'}DAEMON_PID" > '${RootPaths.PID_FILE}'
            chmod 600 '${RootPaths.PID_FILE}'
            echo "STARTED:${'$'}DAEMON_PID"
            )
        """.trimIndent()
    }

    fun buildReadPidCommand(): String =
        "if [ -r '${RootPaths.PID_FILE}' ]; then cat '${RootPaths.PID_FILE}' 2>/dev/null; fi"

    fun buildReadProcCmdlineCommand(pid: Int): String {
        require(pid > 0) { "pid must be positive, got $pid" }
        return "if [ -r '/proc/$pid/cmdline' ]; then tr '\\0' '\\n' < '/proc/$pid/cmdline'; fi"
    }

    fun buildKillVerifiedPidCommand(pid: Int, signal: String = "TERM"): String {
        require(pid > 1) { "Refusing to build kill command for pid <= 1: $pid" }
        require(signal in SAFE_SIGNAL_SET) { "Unsupported signal: $signal" }
        return "kill -$signal $pid 2>/dev/null || true"
    }

    fun buildClearPidAndLockCommand(): String = "rm -f '${RootPaths.PID_FILE}'"
}

/** Root shell commands for managing the Magisk `service.d` script and `/data/adb/velocast` logs. */
object RootMaintenanceCommandBuilder {
    private const val MAX_LOG_LINES = 500

    fun buildSyncBootSecretCommand(secretHex: String): String {
        val validatedHex = RootServerCommandBuilder.validateHexSecret(secretHex)
        return """
            (
            umask 077
            mkdir -p '${RootPaths.STATE_DIR}'
            chmod 700 '${RootPaths.STATE_DIR}'
            rm -f '${RootPaths.LEGACY_SECRET_FILE}'
            printf '%s\n' '$validatedHex' > '${RootPaths.BOOT_SECRET_FILE}'
            chmod 600 '${RootPaths.BOOT_SECRET_FILE}'
            )
        """.trimIndent()
    }

    fun buildInstallBootScriptCommand(scriptContent: String): String {
        val delimiter = "VELOCAST_MAGISK_EOF_${scriptContent.length}"
        require(!scriptContent.contains(delimiter)) { "Unexpected script delimiter collision" }
        return """
            (
            umask 077
            mkdir -p '${RootPaths.MAGISK_SERVICE_D_DIR}'
            cat <<'$delimiter' > '${RootPaths.MAGISK_BOOT_SCRIPT}'
$scriptContent
$delimiter
            chmod 700 '${RootPaths.MAGISK_BOOT_SCRIPT}'
            )
        """.trimIndent()
    }

    fun buildRemoveBootScriptCommand(): String =
        "rm -f '${RootPaths.MAGISK_BOOT_SCRIPT}' '${RootPaths.BOOT_SECRET_FILE}' " +
            "'${RootPaths.LEGACY_SECRET_FILE}'"

    fun buildCheckBootScriptExistsCommand(): String =
        "[ -f '${RootPaths.MAGISK_BOOT_SCRIPT}' ] && echo 'PRESENT' || echo 'ABSENT'"

    fun buildReadLogsCommand(maxLines: Int): String {
        val bounded = maxLines.coerceIn(1, MAX_LOG_LINES)
        return """
            if [ -s '${RootPaths.LOG_FILE}' ]; then
                tail -n $bounded '${RootPaths.LOG_FILE}'
            elif [ -s '${RootPaths.PROCESS_LOG_FILE}' ]; then
                tail -n $bounded '${RootPaths.PROCESS_LOG_FILE}'
            fi
        """.trimIndent()
    }

    fun buildClearLogsCommand(): String = "if [ -d '${RootPaths.STATE_DIR}' ]; then " +
        ": > '${RootPaths.LOG_FILE}' && chmod 600 '${RootPaths.LOG_FILE}' && " +
        ": > '${RootPaths.PROCESS_LOG_FILE}' && chmod 600 '${RootPaths.PROCESS_LOG_FILE}'; fi"
}
