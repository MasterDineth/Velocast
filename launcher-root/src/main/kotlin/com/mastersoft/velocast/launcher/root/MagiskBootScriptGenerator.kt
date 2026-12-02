package com.mastersoft.velocast.launcher.root

import com.mastersoft.velocast.protocol.ProtocolV2

/** Parameters controlling the generated Magisk `service.d` one-shot boot script. */
data class MagiskBootScriptConfig(
    val port: Int = ProtocolV2.DEFAULT_PORT,
    val hostPackageName: String = RootPaths.HOST_PACKAGE,
    val fallbackJarPath: String = RootPaths.PUSHED_JAR_PATH,
    val bootWaitTimeoutSec: Int = DEFAULT_BOOT_WAIT_TIMEOUT_SEC,
    val networkWaitTimeoutSec: Int = DEFAULT_NETWORK_WAIT_TIMEOUT_SEC,
    val pollIntervalSec: Int = DEFAULT_POLL_INTERVAL_SEC
) {
    init {
        require(port in MIN_PORT..MAX_PORT) { "port must be in $MIN_PORT..$MAX_PORT, got $port" }
        require(hostPackageName.isNotBlank() && SAFE_PACKAGE_REGEX.matches(hostPackageName)) {
            "Invalid hostPackageName: $hostPackageName"
        }
        RootServerCommandBuilder.validateSafePath(fallbackJarPath)
        require(bootWaitTimeoutSec > 0) { "bootWaitTimeoutSec must be positive" }
        require(networkWaitTimeoutSec > 0) { "networkWaitTimeoutSec must be positive" }
        require(pollIntervalSec > 0) { "pollIntervalSec must be positive" }
    }

    companion object {
        const val DEFAULT_BOOT_WAIT_TIMEOUT_SEC = 120
        const val DEFAULT_NETWORK_WAIT_TIMEOUT_SEC = 120
        const val DEFAULT_POLL_INTERVAL_SEC = 2
        private const val MIN_PORT = 1
        private const val MAX_PORT = 65_535
        private val SAFE_PACKAGE_REGEX = Regex("^[A-Za-z0-9._]+$")
    }
}

/**
 * Generates the Magisk `service.d` script (`/data/adb/service.d/velocast.sh`).
 *
 * The generated script:
 * - keeps all state, logs, lock, PID, and boot secret under `/data/adb/velocast` (`0700`/`0600`);
 * - waits for `sys.boot_completed=1` with a bounded timeout (no infinite loops);
 * - waits for an up global IPv4 interface with a bounded timeout (no infinite loops);
 * - dynamically resolves the Host APK path via `pm path` (with fallback to the pushed jar);
 * - enforces single-instance launch with `flock -n` and detaches with `setsid`;
 * - passes `PAIRING_SECRET` via stdin (`--secret-from-stdin`), starts the server once, and exits.
 */
object MagiskBootScriptGenerator {
    const val SCRIPT_VERSION = 2

    fun generate(config: MagiskBootScriptConfig = MagiskBootScriptConfig()): String = listOf(
        buildHeaderSection(config),
        buildWaitSection(),
        buildLaunchSection()
    ).joinToString("\n\n")

    private fun buildHeaderSection(config: MagiskBootScriptConfig): String = """
#!/system/bin/sh
# VeloCast Magisk service.d boot script (v$SCRIPT_VERSION)
# One-shot bounded boot launcher; no infinite loops.
umask 077

STATE_DIR="${RootPaths.STATE_DIR}"
LOG_FILE="${RootPaths.LOG_FILE}"
PROCESS_LOG_FILE="${RootPaths.PROCESS_LOG_FILE}"
PID_FILE="${RootPaths.PID_FILE}"
LOCK_FILE="${RootPaths.LOCK_FILE}"
SECRET_FILE="${RootPaths.BOOT_SECRET_FILE}"
HOST_PKG="${config.hostPackageName}"
FALLBACK_JAR="${config.fallbackJarPath}"
PORT="${config.port}"
BOOT_TIMEOUT_SEC="${config.bootWaitTimeoutSec}"
NET_TIMEOUT_SEC="${config.networkWaitTimeoutSec}"
POLL_SEC="${config.pollIntervalSec}"

mkdir -p "${'$'}STATE_DIR"
chmod 700 "${'$'}STATE_DIR"
: > "${'$'}PROCESS_LOG_FILE"
chmod 600 "${'$'}PROCESS_LOG_FILE"
touch "${'$'}LOCK_FILE"
chmod 600 "${'$'}LOCK_FILE"
    """.trimIndent()

    private fun buildWaitSection(): String = """
BOOT_WAITED=0
while [ "${'$'}(getprop sys.boot_completed)" != "1" ]; do
    if [ "${'$'}BOOT_WAITED" -ge "${'$'}BOOT_TIMEOUT_SEC" ]; then
        echo "[${'$'}(date)] Boot completion timed out after ${'$'}{BOOT_TIMEOUT_SEC}s; exiting." >> "${'$'}LOG_FILE"
        chmod 600 "${'$'}LOG_FILE"
        exit 1
    fi
    sleep "${'$'}POLL_SEC"
    BOOT_WAITED=${'$'}((BOOT_WAITED + POLL_SEC))
done

NET_WAITED=0
while ! ip -4 addr show up scope global 2>/dev/null | grep -q 'inet '; do
    if [ "${'$'}NET_WAITED" -ge "${'$'}NET_TIMEOUT_SEC" ]; then
        echo "[${'$'}(date)] Network wait timed out after ${'$'}{NET_TIMEOUT_SEC}s; exiting." >> "${'$'}LOG_FILE"
        chmod 600 "${'$'}LOG_FILE"
        exit 1
    fi
    sleep "${'$'}POLL_SEC"
    NET_WAITED=${'$'}((NET_WAITED + POLL_SEC))
done
    """.trimIndent()

    private fun buildLaunchSection(): String = """
CLASSPATH_TARGET="${'$'}(pm path "${'$'}HOST_PKG" 2>/dev/null | head -n 1 | cut -d: -f2 | tr -d '\r')"
if [ -z "${'$'}CLASSPATH_TARGET" ] || [ ! -f "${'$'}CLASSPATH_TARGET" ]; then
    CLASSPATH_TARGET="${'$'}FALLBACK_JAR"
fi

if [ -z "${'$'}CLASSPATH_TARGET" ] || [ ! -f "${'$'}CLASSPATH_TARGET" ] || [ ! -s "${'$'}SECRET_FILE" ]; then
    echo "[${'$'}(date)] VeloCast Host APK/jar or boot secret missing; exiting." >> "${'$'}LOG_FILE"
    chmod 600 "${'$'}LOG_FILE"
    exit 1
fi

exec 9>"${'$'}LOCK_FILE"
if command -v flock >/dev/null 2>&1; then
    if ! flock -n 9; then
        echo "[${'$'}(date)] VeloCast server lock already held; exiting." >> "${'$'}LOG_FILE"
        chmod 600 "${'$'}LOG_FILE"
        exit 0
    fi
fi

trap '' HUP
export CLASSPATH="${'$'}CLASSPATH_TARGET"
if command -v setsid >/dev/null 2>&1; then
    setsid ${RootPaths.APP_PROCESS_BIN} ${RootPaths.APP_PROCESS_DIR} ${RootPaths.MAIN_CLASS} --port "${'$'}PORT" --bind 0.0.0.0 --state-dir "${'$'}STATE_DIR" --secret-from-stdin --auth-mode pairing < "${'$'}SECRET_FILE" >> "${'$'}PROCESS_LOG_FILE" 2>&1 &
else
    ${RootPaths.APP_PROCESS_BIN} ${RootPaths.APP_PROCESS_DIR} ${RootPaths.MAIN_CLASS} --port "${'$'}PORT" --bind 0.0.0.0 --state-dir "${'$'}STATE_DIR" --secret-from-stdin --auth-mode pairing < "${'$'}SECRET_FILE" >> "${'$'}PROCESS_LOG_FILE" 2>&1 &
fi
echo "${'$'}!" > "${'$'}PID_FILE"
chmod 600 "${'$'}PID_FILE"
exit 0
    """.trimIndent()
}
