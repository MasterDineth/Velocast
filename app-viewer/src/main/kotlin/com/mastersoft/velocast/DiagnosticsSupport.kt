package com.mastersoft.velocast

import androidx.compose.runtime.Immutable
import com.mastersoft.velocast.client.ClientMediaSession
import com.mastersoft.velocast.client.CoordinatorState
import com.mastersoft.velocast.client.SessionError
import com.mastersoft.velocast.client.SessionMetricsSnapshot
import com.mastersoft.velocast.client.SessionState
import com.mastersoft.velocast.designsystem.components.DiagnosticLogEntry
import com.mastersoft.velocast.designsystem.components.LogLevel
import com.mastersoft.velocast.protocol.SecretRedactor
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Aggregated viewer session diagnostics snapshot retained across disconnects/failures (`S13B`).
 */
@Immutable
data class ViewerDiagnosticsSnapshot(
    val timeline: List<DiagnosticLogEntry> = emptyList(),
    val lastError: SessionError? = null,
    val serverCapabilities: Map<String, Boolean> = emptyMap(),
    val degradedCapabilities: Set<String> = emptySet(),
    val metrics: SessionMetricsSnapshot = SessionMetricsSnapshot(),
    val hasLiveTelemetry: Boolean = false,
    val liveLatencyMs: Int? = null,
    val liveBitrateMbps: Float? = null,
    val liveFps: Int? = null
)

/**
 * Observes [ConnectionCoordinator] state and the active [ClientMediaSession] metrics/logs,
 * appending redacted session timeline events and retaining the last session's report post-mortem.
 */
class ViewerDiagnosticsTracker(
    private val scope: CoroutineScope,
    private val activeSessionProvider: () -> ClientMediaSession?,
    private val nowWallMs: () -> Long = { System.currentTimeMillis() }
) {
    private val mutableSnapshot = MutableStateFlow(ViewerDiagnosticsSnapshot())
    val snapshot: StateFlow<ViewerDiagnosticsSnapshot> = mutableSnapshot.asStateFlow()

    private val timelineLock = Any()
    private val sessionTimeline = ArrayDeque<DiagnosticLogEntry>(MAX_TIMELINE_ENTRIES)
    private var nextEventId = 0L
    private var lastObservedSessionSummary: String? = null
    private var observedMetricsSession: ClientMediaSession? = null
    private var metricsCollectorJob: Job? = null

    fun observeCoordinator(stateFlow: StateFlow<CoordinatorState>) {
        scope.launch {
            stateFlow.collect { state ->
                onCoordinatorState(state)
            }
        }
    }

    fun onCoordinatorState(state: CoordinatorState) {
        val activeSession = activeSessionProvider()
        if (activeSession != null && activeSession !== observedMetricsSession) {
            bindMetricsSession(activeSession)
        }

        val active = state as? CoordinatorState.Active
        val sessionState = active?.sessionState
        recordTransitionIfChanged(active, sessionState)

        val mergedTimeline = mergeTimelineWithRing(activeSession)

        mutableSnapshot.update { current ->
            updateSnapshotFromState(current, sessionState, mergedTimeline)
        }
    }

    fun recordEvent(
        category: String,
        message: String,
        level: LogLevel = LogLevel.Info,
        error: SessionError? = null
    ) {
        val redactedMessage = SecretRedactor.redact("[$category] $message")
        synchronized(timelineLock) {
            if (sessionTimeline.size >= MAX_TIMELINE_ENTRIES) {
                sessionTimeline.removeFirst()
            }
            sessionTimeline.addLast(
                DiagnosticLogEntry(
                    id = "timeline_${nextEventId++}",
                    timestamp = formatTime(nowWallMs()),
                    level = level,
                    message = redactedMessage
                )
            )
        }
        val mergedTimeline = mergeTimelineWithRing(activeSessionProvider())
        mutableSnapshot.update { current ->
            current.copy(
                timeline = mergedTimeline,
                lastError = error ?: current.lastError
            )
        }
    }

    fun refreshSnapshot() {
        val mergedTimeline = mergeTimelineWithRing(activeSessionProvider())
        mutableSnapshot.update { it.copy(timeline = mergedTimeline) }
    }

    private fun mergeTimelineWithRing(
        activeSession: ClientMediaSession?
    ): List<DiagnosticLogEntry> {
        val ringEntries = activeSession?.metrics?.diagnosticsLog?.snapshot().orEmpty()
            .mapIndexed { idx, entry ->
                DiagnosticLogEntry(
                    id = "ring_${entry.timestampMs}_$idx",
                    timestamp = formatTime(entry.timestampMs),
                    level = levelFor(entry.category, entry.message),
                    message = SecretRedactor.redact("[${entry.category}] ${entry.message}")
                )
            }
        return synchronized(timelineLock) {
            (sessionTimeline.toList() + ringEntries).takeLast(MAX_TIMELINE_ENTRIES)
        }
    }

    private fun bindMetricsSession(session: ClientMediaSession) {
        metricsCollectorJob?.cancel()
        observedMetricsSession = session
        metricsCollectorJob = scope.launch {
            session.metricsState.collect { metrics ->
                mutableSnapshot.update { current ->
                    val latencyMs = metrics.latestRttUs?.let { (it / MICROS_PER_MILLI).toInt() }
                        ?: current.liveLatencyMs
                    val fps = if (metrics.fps > 0f) metrics.fps.toInt() else current.liveFps
                    current.copy(
                        metrics = metrics,
                        hasLiveTelemetry = current.hasLiveTelemetry ||
                            metrics.renderedFrames > 0L ||
                            metrics.latestRttUs != null,
                        liveLatencyMs = latencyMs,
                        liveFps = fps
                    )
                }
            }
        }
    }

    private fun recordTransitionIfChanged(
        active: CoordinatorState.Active?,
        sessionState: SessionState?
    ) {
        val summary = describeTransition(active, sessionState) ?: return
        val level = when (sessionState) {
            is SessionState.Failed -> LogLevel.Error
            is SessionState.Reconnecting -> LogLevel.Warning
            else -> LogLevel.Info
        }
        synchronized(timelineLock) {
            if (summary == lastObservedSessionSummary) return
            lastObservedSessionSummary = summary
            if (sessionTimeline.size >= MAX_TIMELINE_ENTRIES) {
                sessionTimeline.removeFirst()
            }
            sessionTimeline.addLast(
                DiagnosticLogEntry(
                    id = "timeline_${nextEventId++}",
                    timestamp = formatTime(nowWallMs()),
                    level = level,
                    message = SecretRedactor.redact(summary)
                )
            )
        }
    }

    private fun describeTransition(
        active: CoordinatorState.Active?,
        sessionState: SessionState?
    ): String? {
        if (active == null || sessionState == null) return null
        val name = active.device.displayName
        return when (sessionState) {
            SessionState.Idle -> "Session idle for $name"

            is SessionState.Discovering -> "Discovering $name"

            is SessionState.Connecting -> "Connecting to $name"

            is SessionState.StartingServer -> "Starting mirror service on $name"

            is SessionState.Handshaking ->
                "Handshaking with $name (attempt ${sessionState.attempt})"

            is SessionState.Streaming ->
                "Streaming from $name (${sessionState.endpoint.dataChannelMode.name})"

            is SessionState.Paused -> "Mirror paused for $name"

            is SessionState.Reconnecting ->
                "Reconnecting to $name (attempt ${sessionState.attempt}, " +
                    "${sessionState.lastError.code.name})"

            is SessionState.Failed ->
                "Session failed for $name (${sessionState.error.code.name})"
        }
    }

    private fun updateSnapshotFromState(
        current: ViewerDiagnosticsSnapshot,
        sessionState: SessionState?,
        timeline: List<DiagnosticLogEntry>
    ): ViewerDiagnosticsSnapshot = when (sessionState) {
        is SessionState.Streaming -> {
            val bitrateMbps = sessionState.bitrateBps?.let { it / BPS_PER_MBPS }
                ?: current.liveBitrateMbps
            val latencyMs = sessionState.rttMs?.toInt() ?: current.liveLatencyMs
            val fps = sessionState.fps ?: current.liveFps
            current.copy(
                timeline = timeline,
                lastError = sessionState.nonFatalError ?: current.lastError,
                serverCapabilities = sessionState.serverCapabilities.ifEmpty {
                    current.serverCapabilities
                },
                degradedCapabilities = sessionState.degradedCapabilities.ifEmpty {
                    current.degradedCapabilities
                },
                hasLiveTelemetry = true,
                liveLatencyMs = latencyMs,
                liveBitrateMbps = bitrateMbps,
                liveFps = fps
            )
        }

        is SessionState.Reconnecting -> current.copy(
            timeline = timeline,
            lastError = sessionState.lastError,
            hasLiveTelemetry = false
        )

        is SessionState.Failed -> current.copy(
            timeline = timeline,
            lastError = sessionState.error,
            hasLiveTelemetry = false
        )

        null -> current.copy(
            timeline = timeline,
            hasLiveTelemetry = false
        )

        else -> current.copy(timeline = timeline)
    }

    private fun levelFor(category: String, message: String): LogLevel = when {
        "ERROR" in category || "FAILED" in message -> LogLevel.Error
        "DROP" in category || "RECOVER" in category || "RECONNECT" in category -> LogLevel.Warning
        else -> LogLevel.Info
    }

    private fun formatTime(timestampMs: Long): String {
        val formatter = SimpleDateFormat("HH:mm:ss", Locale.US)
        return formatter.format(Date(timestampMs))
    }

    private companion object {
        const val MAX_TIMELINE_ENTRIES = 128
        const val MICROS_PER_MILLI = 1_000L
        const val BPS_PER_MBPS = 1_000_000f
    }
}

/**
 * Formats diagnostics reports for Copy and Share, always scrubbing secrets via [SecretRedactor]
 * and optionally scrubbing IPv4/IPv6 addresses.
 */
object DiagnosticsExporter {
    const val IP_REDACTED_MARKER = "<ip-redacted>"

    private val IPV4_REGEX = Regex(
        "\\b(?:25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)" +
            "(?:\\.(?:25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)){3}\\b"
    )
    private val IPV6_REGEX = Regex(
        "(?<![0-9a-fA-F:])(?:" +
            "(?:[0-9a-fA-F]{1,4}:){7}[0-9a-fA-F]{1,4}|" +
            "(?:[0-9a-fA-F]{1,4}:){1,6}:[0-9a-fA-F]{1,4}(?::[0-9a-fA-F]{1,4}){0,5}|" +
            "(?:[0-9a-fA-F]{1,4}:){1,7}:|" +
            "::(?:[0-9a-fA-F]{1,4}:){0,6}[0-9a-fA-F]{1,4}" +
            ")(?![0-9a-fA-F:])"
    )

    fun redact(text: String, redactIpAddresses: Boolean): String {
        val secretScrubbed = SecretRedactor.redact(text)
        return if (redactIpAddresses) {
            val noV4 = IPV4_REGEX.replace(secretScrubbed, IP_REDACTED_MARKER)
            IPV6_REGEX.replace(noV4, IP_REDACTED_MARKER)
        } else {
            secretScrubbed
        }
    }

    fun formatReport(
        snapshot: ViewerDiagnosticsSnapshot,
        entries: List<DiagnosticLogEntry>,
        redactIpAddresses: Boolean
    ): String {
        val sb = StringBuilder()
        sb.appendLine("VeloCast Diagnostics")
        sb.appendLine("Last error: ${snapshot.lastError?.let { formatError(it) } ?: "None"}")
        sb.appendLine(formatMetricsLine(snapshot.metrics))
        if (snapshot.serverCapabilities.isNotEmpty()) {
            val caps = snapshot.serverCapabilities.entries.joinToString(", ") { (k, supported) ->
                val state = when {
                    !supported -> "unsupported"
                    k in snapshot.degradedCapabilities -> "degraded"
                    else -> "supported"
                }
                "$k=$state"
            }
            sb.appendLine("Capabilities: $caps")
        }
        sb.appendLine("Timeline (${entries.size} entries):")
        entries.forEach { entry ->
            sb.appendLine("${entry.timestamp} [${entry.level.name}] ${entry.message}")
        }
        return redact(sb.toString().trimEnd(), redactIpAddresses)
    }

    private fun formatError(error: SessionError): String {
        val detail = error.detail?.takeIf(String::isNotBlank)?.let { ": $it" }.orEmpty()
        return "${error.code.name}$detail"
    }

    private fun formatMetricsLine(metrics: SessionMetricsSnapshot): String {
        val e2e = metrics.medianEndToEndUs?.let { "${it / MICROS_PER_MILLI} ms" } ?: "--"
        val p95 = metrics.p95EndToEndUs?.let { "${it / MICROS_PER_MILLI} ms" } ?: "--"
        val rtt = metrics.minRttUs?.let { "${it / MICROS_PER_MILLI} ms" } ?: "--"
        val fps = if (metrics.fps > 0f) String.format(Locale.US, "%.1f", metrics.fps) else "--"
        return "Latency: medianE2E=$e2e p95E2E=$p95 minRtt=$rtt fps=$fps " +
            "rendered=${metrics.renderedFrames} dropped=${metrics.droppedFrames} " +
            "channel=${metrics.dataChannelMode?.name ?: "none"}"
    }

    private const val MICROS_PER_MILLI = 1_000L
}
