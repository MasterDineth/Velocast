package com.mastersoft.velocast.launcher.root

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MagiskBootScriptGeneratorTest {

    @Test
    fun `default Magisk boot script matches golden output`() {
        assertEquals(GOLDEN_DEFAULT_SCRIPT, MagiskBootScriptGenerator.generate())
    }

    private companion object {
        val GOLDEN_DEFAULT_SCRIPT = """
#!/system/bin/sh
# VeloCast Magisk service.d boot script (v2)
# One-shot bounded boot launcher; no infinite loops.
umask 077

STATE_DIR="/data/adb/velocast"
LOG_FILE="/data/adb/velocast/server.log"
PROCESS_LOG_FILE="/data/adb/velocast/process.log"
PID_FILE="/data/adb/velocast/server.pid"
LOCK_FILE="/data/adb/velocast/server.lock"
SECRET_FILE="/data/adb/velocast/pairing_secret.hex"
HOST_PKG="com.mastersoft.velocast.host"
FALLBACK_JAR="/data/adb/velocast/velocast-server.jar"
PORT="27183"
BOOT_TIMEOUT_SEC="120"
NET_TIMEOUT_SEC="120"
POLL_SEC="2"

mkdir -p "${'$'}STATE_DIR"
chmod 700 "${'$'}STATE_DIR"
: > "${'$'}PROCESS_LOG_FILE"
chmod 600 "${'$'}PROCESS_LOG_FILE"
touch "${'$'}LOCK_FILE"
chmod 600 "${'$'}LOCK_FILE"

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
    setsid /system/bin/app_process /system/bin com.mastersoft.velocast.server.Main --port "${'$'}PORT" --bind 0.0.0.0 --state-dir "${'$'}STATE_DIR" --secret-from-stdin --auth-mode pairing < "${'$'}SECRET_FILE" >> "${'$'}PROCESS_LOG_FILE" 2>&1 &
else
    /system/bin/app_process /system/bin com.mastersoft.velocast.server.Main --port "${'$'}PORT" --bind 0.0.0.0 --state-dir "${'$'}STATE_DIR" --secret-from-stdin --auth-mode pairing < "${'$'}SECRET_FILE" >> "${'$'}PROCESS_LOG_FILE" 2>&1 &
fi
echo "${'$'}!" > "${'$'}PID_FILE"
chmod 600 "${'$'}PID_FILE"
exit 0
        """.trimIndent()
    }

    @Test
    fun `custom config reflects port timeouts and security invariants`() {
        val script = MagiskBootScriptGenerator.generate(
            MagiskBootScriptConfig(
                port = 28000,
                hostPackageName = "com.example.host",
                fallbackJarPath = "/data/adb/velocast/custom-server.jar",
                bootWaitTimeoutSec = 60,
                networkWaitTimeoutSec = 90,
                pollIntervalSec = 3
            )
        )

        assertTrue(script.contains("PORT=\"28000\""))
        assertTrue(script.contains("HOST_PKG=\"com.example.host\""))
        assertTrue(script.contains("FALLBACK_JAR=\"/data/adb/velocast/custom-server.jar\""))
        assertTrue(script.contains("BOOT_TIMEOUT_SEC=\"60\""))
        assertTrue(script.contains("NET_TIMEOUT_SEC=\"90\""))
        assertTrue(script.contains("POLL_SEC=\"3\""))
        assertFalse(script.contains("/data/local/tmp"))
        assertFalse(script.contains("while true"))
        assertFalse(script.contains("while :"))
        assertTrue(script.contains("flock -n 9"))
        assertTrue(script.contains("setsid /system/bin/app_process"))
        assertTrue(script.contains("--secret-from-stdin"))
        assertTrue(script.endsWith("exit 0"))
    }
}
