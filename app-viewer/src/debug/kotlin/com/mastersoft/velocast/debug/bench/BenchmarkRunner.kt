package com.mastersoft.velocast.debug.bench

import android.content.Context
import android.view.Surface
import com.mastersoft.velocast.client.ClientCodecPreference
import com.mastersoft.velocast.client.ClientMediaSession
import com.mastersoft.velocast.client.LaunchPhase
import com.mastersoft.velocast.client.ServerEndpoint
import com.mastersoft.velocast.client.ServerLauncher
import com.mastersoft.velocast.client.SessionConfig
import com.mastersoft.velocast.client.SessionState
import com.mastersoft.velocast.client.StreamConfig
import com.mastersoft.velocast.client.bench.BenchmarkCellConfig
import com.mastersoft.velocast.client.bench.BenchmarkCellSummary
import com.mastersoft.velocast.client.bench.BenchmarkExporter
import com.mastersoft.velocast.client.bench.BenchmarkFrameLogger
import com.mastersoft.velocast.client.bench.GcAllocationStats
import com.mastersoft.velocast.protocol.Codec
import com.mastersoft.velocast.protocol.HkdfAuthenticator
import com.mastersoft.velocast.protocol.ProtocolV2
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal data class BenchmarkRunRequest(
    val host: String,
    val port: Int,
    val runId: String,
    val cells: List<BenchmarkCellConfig>,
    val secretHexOverride: String? = null
)

internal data class BenchmarkProgress(
    val cellIndex: Int,
    val totalCells: Int,
    val activeCellId: String,
    val outputDirPath: String
)

/**
 * Executes a matrix of streaming cells against a target VeloCast host server, sampling
 * per-frame stage timings, thermal status, battery temperature, and ART GC stats (`S15`).
 */
internal class BenchmarkRunner(private val context: Context) {
    private val appContext = context.applicationContext
    private val telemetry = AndroidDeviceTelemetryReader(appContext)

    suspend fun run(
        request: BenchmarkRunRequest,
        surfaceFlow: StateFlow<Surface?>,
        onProgress: (BenchmarkProgress) -> Unit
    ): Pair<File, List<BenchmarkCellSummary>> = withContext(Dispatchers.IO) {
        val outputDir = prepareOutputDir(request.runId)
        val framesFile = File(outputDir, "frames.csv")
        val summaryFile = File(outputDir, "summary.csv")
        val mdFile = File(outputDir, "summary.md")
        val gcFile = File(outputDir, "gc.json")
        val doneFile = File(outputDir, "done.json")

        val secretBytes = loadAndScrubSecret(request.secretHexOverride)
        val summaries = mutableListOf<BenchmarkCellSummary>()
        val gcRecords = mutableListOf<String>()
        try {
            executeMatrix(
                request = request,
                secretBytes = secretBytes,
                surfaceFlow = surfaceFlow,
                outputDir = outputDir,
                framesFile = framesFile,
                summaryFile = summaryFile,
                mdFile = mdFile,
                summaries = summaries,
                gcRecords = gcRecords,
                onProgress = onProgress
            )
            gcFile.writeText(
                gcRecords.joinToString(prefix = "[\n", postfix = "\n]", separator = ",\n")
            )
            doneFile.writeText("""{"status":"ok","cells":${summaries.size}}""")
            outputDir to summaries.toList()
        } catch (e: CancellationException) {
            doneFile.writeText("""{"status":"error","reason":"cancelled"}""")
            throw e
        } catch (e: IOException) {
            doneFile.writeText(errorJson(e.message ?: "io error"))
            throw e
        } catch (e: IllegalStateException) {
            doneFile.writeText(errorJson(e.message ?: "illegal state"))
            throw e
        } finally {
            secretBytes.fill(0)
        }
    }

    @Suppress("LongParameterList")
    private suspend fun executeMatrix(
        request: BenchmarkRunRequest,
        secretBytes: ByteArray,
        surfaceFlow: StateFlow<Surface?>,
        outputDir: File,
        framesFile: File,
        summaryFile: File,
        mdFile: File,
        summaries: MutableList<BenchmarkCellSummary>,
        gcRecords: MutableList<String>,
        onProgress: (BenchmarkProgress) -> Unit
    ) {
        var activeCodec: Codec? = null
        var activeScope: CoroutineScope? = null
        var activeSession: ClientMediaSession? = null
        var activeAuth: HkdfAuthenticator? = null
        try {
            request.cells.forEachIndexed { index, cell ->
                onProgress(
                    BenchmarkProgress(
                        cellIndex = index + 1,
                        totalCells = request.cells.size,
                        activeCellId = cell.id,
                        outputDirPath = outputDir.absolutePath
                    )
                )
                if (activeSession == null || activeCodec != cell.codec) {
                    closeSession(activeSession, activeScope, activeAuth)
                    val started = openSession(
                        host = request.host,
                        port = request.port,
                        secretBytes = secretBytes,
                        firstCell = cell,
                        surfaceFlow = surfaceFlow
                    )
                    activeScope = started.first
                    activeSession = started.second
                    activeAuth = started.third
                    activeCodec = cell.codec
                } else {
                    activeSession.reconfigureStream(
                        StreamConfig(cell.bitrateBps, cell.fps, cell.scale)
                    )
                }
                delay(SETTLE_WARMUP_MS)
                val cellResult = measureSingleCell(
                    session = checkNotNull(activeSession),
                    cell = cell,
                    framesFile = framesFile,
                    writeHeader = index == 0
                )
                summaries.add(cellResult.first)
                gcRecords.add(cellResult.second)
                summaryFile.writeText(
                    buildString { BenchmarkExporter.writeSummaryCsv(summaries, this) }
                )
                mdFile.writeText(BenchmarkExporter.formatMarkdownTable(summaries))
            }
        } finally {
            closeSession(activeSession, activeScope, activeAuth)
        }
    }

    private suspend fun openSession(
        host: String,
        port: Int,
        secretBytes: ByteArray,
        firstCell: BenchmarkCellConfig,
        surfaceFlow: StateFlow<Surface?>
    ): Triple<CoroutineScope, ClientMediaSession, HkdfAuthenticator> {
        val readySurface = withTimeoutOrNull(SURFACE_READY_TIMEOUT_MS) {
            surfaceFlow.first { candidate -> candidate != null && candidate.isValid }
        } ?: error("Viewer SurfaceView did not become ready within timeout")
        val auth = HkdfAuthenticator(secretBytes)
        val endpoint = ServerEndpoint(host = host, port = port, authenticator = auth)
        val launcher = object : ServerLauncher {
            override suspend fun start(onPhase: (LaunchPhase) -> Unit): ServerEndpoint = endpoint
            override suspend fun stop() = Unit
        }
        val pref = if (firstCell.codec == Codec.H265) {
            ClientCodecPreference.AUTO
        } else {
            ClientCodecPreference.H264_ONLY
        }
        val config = SessionConfig(
            heartbeatIntervalMs = BENCH_HEARTBEAT_MS,
            wantedFeatures = SessionConfig.defaultWantedFeatures(pref),
            initialStreamConfig = StreamConfig(firstCell.bitrateBps, firstCell.fps, firstCell.scale)
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val session = ClientMediaSession(serverLauncher = launcher, scope = scope, config = config)
        session.bindSurface(readySurface)
        session.connect()
        val finalState = withTimeoutOrNull(CONNECT_TIMEOUT_MS) {
            session.state.first { state ->
                state is SessionState.Streaming || state is SessionState.Failed
            }
        }
        if (finalState !is SessionState.Streaming) {
            closeSession(session, scope, auth)
            throw IllegalStateException("Session failed to stream within timeout: $finalState")
        }
        return Triple(scope, session, auth)
    }

    private suspend fun measureSingleCell(
        session: ClientMediaSession,
        cell: BenchmarkCellConfig,
        framesFile: File,
        writeHeader: Boolean
    ): Pair<BenchmarkCellSummary, String> {
        val capacity = (cell.durationSec + FRAME_HEADROOM_SEC) * MAX_EXPECTED_FPS
        val logger = BenchmarkFrameLogger(
            maxFrames = capacity,
            queueDepthProvider = { session.frameQueue.approximateDepth },
            droppedFramesProvider = { session.metrics.state.value.droppedFrames }
        )
        logger.updateTelemetry(telemetry.readThermalAndBattery())
        val gcStart = telemetry.readGcStats()
        val startSkipped = session.metrics.state.value.skippedNonKeyframes
        val throughputSamples = mutableListOf<Float>()

        session.metrics.keyframeRequestCallback = logger::onKeyframeRequested
        session.metrics.frameTimingCallback = logger
        val startMs = System.currentTimeMillis()
        for (sec in 1..cell.durationSec) {
            delay(ONE_SECOND_MS)
            logger.updateTelemetry(telemetry.readThermalAndBattery())
            val mbps = session.metrics.state.value.throughputMbps
            if (mbps > 0f) throughputSamples.add(mbps)
            if (sec % KEYFRAME_PROBE_INTERVAL_SEC == 0 && sec < cell.durationSec) {
                session.requestKeyframe("bench_probe")
            }
        }
        val actualDurationMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
        session.metrics.frameTimingCallback = null
        session.metrics.keyframeRequestCallback = null

        val gcEnd = telemetry.readGcStats()
        val endSkipped =
            (session.metrics.state.value.skippedNonKeyframes - startSkipped).coerceAtLeast(0L)
        val avgMbps = if (throughputSamples.isNotEmpty()) {
            throughputSamples.sum() / throughputSamples.size.toFloat()
        } else {
            session.metrics.state.value.throughputMbps
        }
        val summary = logger.summarize(
            config = cell,
            actualDurationMs = actualDurationMs,
            throughputMbps = avgMbps,
            skippedNonKeyframes = endSkipped,
            gcStart = gcStart,
            gcEnd = gcEnd
        )
        BufferedWriter(FileWriter(framesFile, !writeHeader)).use { out ->
            BenchmarkExporter.writeFramesCsv(logger, cell.id, out, includeHeader = writeHeader)
        }
        return summary to formatGcJson(cell.id, summary, gcStart, gcEnd)
    }

    private fun closeSession(
        session: ClientMediaSession?,
        scope: CoroutineScope?,
        auth: HkdfAuthenticator?
    ) {
        session?.close()
        (scope?.coroutineContext?.get(Job))?.cancel()
        scope?.cancel()
        auth?.close()
    }

    private fun prepareOutputDir(runId: String): File {
        val safeId = runId.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "manual" }
        val base = appContext.getExternalFilesDir("bench") ?: File(appContext.filesDir, "bench")
        val dir = File(base, safeId)
        dir.mkdirs()
        return dir
    }

    private fun loadAndScrubSecret(secretHexOverride: String?): ByteArray {
        val secretFile = File(appContext.filesDir, SECRET_FILE_NAME)
        val rawText = try {
            secretHexOverride ?: if (secretFile.exists()) {
                secretFile.readText()
            } else {
                error("Missing $SECRET_FILE_NAME and no secret override supplied")
            }
        } finally {
            if (secretFile.exists()) {
                secretFile.delete()
            }
        }
        val clean = rawText.trim()
        require(clean.length == ProtocolV2.SECRET_SIZE * 2) {
            "Expected ${ProtocolV2.SECRET_SIZE * 2} hex chars for secret"
        }
        val out = ByteArray(ProtocolV2.SECRET_SIZE)
        for (i in 0 until ProtocolV2.SECRET_SIZE) {
            val hi = clean[i * 2].digitToInt(HEX_RADIX)
            val lo = clean[i * 2 + 1].digitToInt(HEX_RADIX)
            out[i] = ((hi shl NIBBLE_BITS) or lo).toByte()
        }
        return out
    }

    private fun formatGcJson(
        cellId: String,
        summary: BenchmarkCellSummary,
        start: GcAllocationStats,
        end: GcAllocationStats
    ): String {
        val bytesDelta = (end.allocBytes - start.allocBytes).coerceAtLeast(0L)
        val objDelta = (end.allocCount - start.allocCount).coerceAtLeast(0L)
        val gcTimeDelta = (end.gcTimeMs - start.gcTimeMs).coerceAtLeast(0L)
        val jsonFmt = "  {\"cell_id\":\"%s\",\"rendered_frames\":%d,\"alloc_bytes_delta\":%d," +
            "\"alloc_objects_delta\":%d,\"alloc_bytes_per_frame\":%d,\"gc_count_delta\":%d," +
            "\"gc_time_ms_delta\":%d,\"blocking_gc_delta\":%d}"
        return String.format(
            Locale.US,
            jsonFmt,
            cellId,
            summary.renderedFrames,
            bytesDelta,
            objDelta,
            summary.allocBytesPerFrame,
            summary.gcCountDelta,
            gcTimeDelta,
            summary.blockingGcCountDelta
        )
    }

    private fun errorJson(reason: String): String {
        val escaped = reason.replace('"', '\'').replace('\n', ' ')
        return """{"status":"error","reason":"$escaped"}"""
    }

    companion object {
        private const val SECRET_FILE_NAME = "bench_secret.hex"
        private const val SURFACE_READY_TIMEOUT_MS = 5_000L
        private const val CONNECT_TIMEOUT_MS = 12_000L
        private const val BENCH_HEARTBEAT_MS = 1_000L
        private const val SETTLE_WARMUP_MS = 2_500L
        private const val ONE_SECOND_MS = 1_000L
        private const val KEYFRAME_PROBE_INTERVAL_SEC = 10
        private const val FRAME_HEADROOM_SEC = 15
        private const val MAX_EXPECTED_FPS = 120
        private const val HEX_RADIX = 16
        private const val NIBBLE_BITS = 4
    }
}
