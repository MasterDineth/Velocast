package com.mastersoft.velocast.launcher.root

/**
 * Root-owned filesystem paths and process identifiers used by `:launcher-root`.
 *
 * All runtime state, PID, lock, secret, and log files stay under [STATE_DIR] (`0700` dir, `0600`
 * files), never in `/data/local/tmp` (`SEC-06`).
 */
object RootPaths {
    const val STATE_DIR = "/data/adb/velocast"
    const val PID_FILE = "$STATE_DIR/server.pid"
    const val LOCK_FILE = "$STATE_DIR/server.lock"
    const val LOG_FILE = "$STATE_DIR/server.log"
    const val PROCESS_LOG_FILE = "$STATE_DIR/process.log"
    const val BOOT_SECRET_FILE = "$STATE_DIR/pairing_secret.hex"
    const val LEGACY_SECRET_FILE = "$STATE_DIR/secret.hex"
    const val PUSHED_JAR_PATH = "$STATE_DIR/velocast-server.jar"

    const val MAGISK_SERVICE_D_DIR = "/data/adb/service.d"
    const val MAGISK_BOOT_SCRIPT = "$MAGISK_SERVICE_D_DIR/velocast.sh"

    const val APP_PROCESS_BIN = "/system/bin/app_process"
    const val APP_PROCESS_DIR = "/system/bin"
    const val MAIN_CLASS = "com.mastersoft.velocast.server.Main"
    const val HOST_PACKAGE = "com.mastersoft.velocast.host"
    const val LAUNCH_METHOD_ROOT = "root"
}
