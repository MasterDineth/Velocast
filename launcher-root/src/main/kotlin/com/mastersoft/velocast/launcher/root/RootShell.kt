package com.mastersoft.velocast.launcher.root

import com.topjohnwu.superuser.Shell
import java.io.Closeable
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Output of executing one command batch inside a persistent root shell. */
data class RootShellResult(
    val exitCode: Int,
    val stdout: List<String> = emptyList(),
    val stderr: List<String> = emptyList()
) {
    val isSuccess: Boolean
        get() = exitCode == 0

    val combinedOutput: String
        get() = (stdout + stderr).joinToString("\n").trim()
}

/**
 * Abstraction over a long-lived root shell session so `:launcher-root` does not spawn a new `su`
 * process per command (`PERF-06`).
 */
interface PersistentRootShell : Closeable {
    suspend fun isRootGranted(): Boolean

    suspend fun exec(commands: List<String>): RootShellResult

    fun isAlive(): Boolean
}

/**
 * [PersistentRootShell] backed by `topjohnwu/libsu` (`Shell.Builder`) reusing one root shell
 * instance across start, stop, log reads, and Magisk script management.
 */
class LibsuPersistentRootShell internal constructor(
    private val timeoutSeconds: Long,
    private val ioDispatcher: CoroutineDispatcher,
    private val shellFactory: (Long) -> Shell?
) : PersistentRootShell {
    constructor(
        timeoutSeconds: Long = DEFAULT_TIMEOUT_SECONDS,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ) : this(
        timeoutSeconds = timeoutSeconds,
        ioDispatcher = ioDispatcher,
        shellFactory = { timeout ->
            Shell.enableVerboseLogging = false
            Shell.Builder.create()
                .setFlags(Shell.FLAG_MOUNT_MASTER)
                .setTimeout(timeout)
                .build()
        }
    )

    private val shellMutex = Mutex()
    private var shell: Shell? = null
    private var closed = false

    override suspend fun isRootGranted(): Boolean = shellMutex.withLock {
        withContext(ioDispatcher) {
            if (closed) return@withContext false
            val active = getOrCreateShellLocked() ?: return@withContext false
            active.isRoot
        }
    }

    override suspend fun exec(commands: List<String>): RootShellResult = shellMutex.withLock {
        withContext(ioDispatcher) {
            if (closed) {
                return@withContext RootShellResult(
                    exitCode = -1,
                    stderr = listOf("Persistent root shell is closed")
                )
            }
            if (commands.isEmpty()) {
                return@withContext RootShellResult(exitCode = 0)
            }
            val active = getOrCreateShellLocked()
                ?: return@withContext RootShellResult(
                    exitCode = -1,
                    stderr = listOf("Unable to acquire root shell")
                )
            if (!active.isRoot) {
                return@withContext RootShellResult(
                    exitCode = 1,
                    stderr = listOf("Root access denied (uid != 0)")
                )
            }
            val stdout = ArrayList<String>()
            val stderr = ArrayList<String>()
            val result = active.newJob()
                .add(*commands.toTypedArray())
                .to(stdout, stderr)
                .exec()
            RootShellResult(
                exitCode = result.code,
                stdout = stdout,
                stderr = stderr
            )
        }
    }

    override fun isAlive(): Boolean {
        val current = shell
        return !closed && current != null && current.isAlive
    }

    override fun close() {
        closed = true
        val existing = shell
        shell = null
        if (existing != null) {
            closeQuietly(existing)
        }
    }

    private fun getOrCreateShellLocked(): Shell? {
        val existing = shell
        if (existing != null && existing.isAlive && existing.isRoot) {
            return existing
        }
        if (existing != null) {
            closeQuietly(existing)
            shell = null
        }
        val created = try {
            shellFactory(timeoutSeconds)
        } catch (_: RuntimeException) {
            null
        }
        val rootShell = if (created != null && created.isRoot) {
            created
        } else {
            if (created != null) {
                closeQuietly(created)
            }
            null
        }
        shell = rootShell
        return rootShell
    }

    private fun closeQuietly(target: Shell) {
        try {
            target.close()
        } catch (_: IOException) {
            // Best-effort close on shutdown or stale/non-root shell.
        }
    }

    companion object {
        const val DEFAULT_TIMEOUT_SECONDS = 10L
    }
}
