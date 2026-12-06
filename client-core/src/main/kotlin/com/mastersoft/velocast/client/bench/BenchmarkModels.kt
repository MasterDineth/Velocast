package com.mastersoft.velocast.client.bench

import com.mastersoft.velocast.protocol.Codec
import java.util.Locale

/** Rate-control mode tested in the Step S15 benchmark matrix (`CBR` vs `VBR`). */
enum class BenchmarkBitrateMode {
    CBR,
    VBR
}

/** Single matrix cell configuration for automated or interactive benchmarks. */
data class BenchmarkCellConfig(
    val id: String,
    val bitrateMode: BenchmarkBitrateMode,
    val bitrateBps: Int,
    val scale: Float,
    val fps: Int,
    val codec: Codec = Codec.H264,
    val durationSec: Int = DEFAULT_DURATION_SEC
) {
    val bitrateMbps: Float
        get() = bitrateBps / BITS_PER_MEGABIT_F

    companion object {
        const val DEFAULT_DURATION_SEC = 60
        private const val BITS_PER_MEGABIT_F = 1_000_000f
        private const val MIN_PARTS = 5
        private const val IDX_MODE = 0
        private const val IDX_BITRATE = 1
        private const val IDX_SCALE = 2
        private const val IDX_FPS = 3
        private const val IDX_CODEC = 4
        private const val IDX_DURATION = 5

        /** Parses `MODE:BITRATE_BPS:SCALE:FPS:CODEC[:DURATION_SEC]`. */
        fun parseSpec(spec: String, defaultDurationSec: Int = DEFAULT_DURATION_SEC): BenchmarkCellConfig {
            val parts = spec.trim().split(':')
            require(parts.size >= MIN_PARTS) { "Invalid cell spec '$spec'" }
            val mode = BenchmarkBitrateMode.valueOf(parts[IDX_MODE].uppercase(Locale.US))
            val bitrateBps = parts[IDX_BITRATE].toInt()
            val scale = parts[IDX_SCALE].toFloat()
            val fps = parts[IDX_FPS].toInt()
            val codec = Codec.valueOf(parts[IDX_CODEC].uppercase(Locale.US))
            val durationSec = parts.getOrNull(IDX_DURATION)?.toIntOrNull() ?: defaultDurationSec
            val mbpsLabel = if (bitrateBps % 1_000_000 == 0) {
                "${bitrateBps / 1_000_000}m"
            } else {
                String.format(Locale.US, "%.1fm", bitrateBps / BITS_PER_MEGABIT_F)
            }
            val codecLabel = codec.name.lowercase(Locale.US)
            val id = "${mode.name.lowercase(Locale.US)}_${codecLabel}_${mbpsLabel}_" +
                "${scale}x_${fps}fps"
            return BenchmarkCellConfig(
                id = id,
                bitrateMode = mode,
                bitrateBps = bitrateBps,
                scale = scale,
                fps = fps,
                codec = codec,
                durationSec = durationSec
            )
        }

        fun parseList(
            specList: String,
            defaultDurationSec: Int = DEFAULT_DURATION_SEC
        ): List<BenchmarkCellConfig> = specList
            .split(',')
            .mapNotNull { token ->
                val trimmed = token.trim()
                if (trimmed.isEmpty()) null else parseSpec(trimmed, defaultDurationSec)
            }
    }
}

/** Orthogonal S15 benchmark matrices (`CBR`/`VBR`, bitrate, scale, FPS, `H.264`/`H.265`). */
object BenchmarkMatrices {
    private const val BITRATE_4M = 4_000_000
    private const val BITRATE_6M = 6_000_000
    private const val BITRATE_8M = 8_000_000
    private const val BITRATE_12M = 12_000_000
    private const val BITRATE_16M = 16_000_000
    private const val SCALE_FULL = 1.0f
    private const val SCALE_THREE_QUARTER = 0.75f
    private const val SCALE_HALF = 0.5f
    private const val FPS_30 = 30
    private const val FPS_60 = 60

    fun standardMatrix(durationSec: Int = BenchmarkCellConfig.DEFAULT_DURATION_SEC): List<BenchmarkCellConfig> =
        listOf(
            BenchmarkCellConfig(
                id = "cbr_h264_8m_1.0x_60fps",
                bitrateMode = BenchmarkBitrateMode.CBR,
                bitrateBps = BITRATE_8M,
                scale = SCALE_FULL,
                fps = FPS_60,
                codec = Codec.H264,
                durationSec = durationSec
            ),
            BenchmarkCellConfig(
                id = "vbr_h264_8m_1.0x_60fps",
                bitrateMode = BenchmarkBitrateMode.VBR,
                bitrateBps = BITRATE_8M,
                scale = SCALE_FULL,
                fps = FPS_60,
                codec = Codec.H264,
                durationSec = durationSec
            ),
            BenchmarkCellConfig(
                id = "cbr_h264_4m_1.0x_60fps",
                bitrateMode = BenchmarkBitrateMode.CBR,
                bitrateBps = BITRATE_4M,
                scale = SCALE_FULL,
                fps = FPS_60,
                codec = Codec.H264,
                durationSec = durationSec
            ),
            BenchmarkCellConfig(
                id = "cbr_h264_12m_1.0x_60fps",
                bitrateMode = BenchmarkBitrateMode.CBR,
                bitrateBps = BITRATE_12M,
                scale = SCALE_FULL,
                fps = FPS_60,
                codec = Codec.H264,
                durationSec = durationSec
            ),
            BenchmarkCellConfig(
                id = "cbr_h264_16m_1.0x_60fps",
                bitrateMode = BenchmarkBitrateMode.CBR,
                bitrateBps = BITRATE_16M,
                scale = SCALE_FULL,
                fps = FPS_60,
                codec = Codec.H264,
                durationSec = durationSec
            ),
            BenchmarkCellConfig(
                id = "cbr_h264_8m_0.75x_60fps",
                bitrateMode = BenchmarkBitrateMode.CBR,
                bitrateBps = BITRATE_8M,
                scale = SCALE_THREE_QUARTER,
                fps = FPS_60,
                codec = Codec.H264,
                durationSec = durationSec
            ),
            BenchmarkCellConfig(
                id = "cbr_h264_6m_0.75x_30fps",
                bitrateMode = BenchmarkBitrateMode.CBR,
                bitrateBps = BITRATE_6M,
                scale = SCALE_THREE_QUARTER,
                fps = FPS_30,
                codec = Codec.H264,
                durationSec = durationSec
            ),
            BenchmarkCellConfig(
                id = "cbr_h264_4m_0.5x_30fps",
                bitrateMode = BenchmarkBitrateMode.CBR,
                bitrateBps = BITRATE_4M,
                scale = SCALE_HALF,
                fps = FPS_30,
                codec = Codec.H264,
                durationSec = durationSec
            ),
            BenchmarkCellConfig(
                id = "cbr_h265_8m_1.0x_60fps",
                bitrateMode = BenchmarkBitrateMode.CBR,
                bitrateBps = BITRATE_8M,
                scale = SCALE_FULL,
                fps = FPS_60,
                codec = Codec.H265,
                durationSec = durationSec
            ),
            BenchmarkCellConfig(
                id = "cbr_h265_6m_1.0x_60fps",
                bitrateMode = BenchmarkBitrateMode.CBR,
                bitrateBps = BITRATE_6M,
                scale = SCALE_FULL,
                fps = FPS_60,
                codec = Codec.H265,
                durationSec = durationSec
            )
        )
}

/** Battery temperature and `PowerManager` thermal status sample captured periodically. */
data class ThermalAndBatterySample(
    val timestampMs: Long,
    val batteryTempDeciC: Int,
    val thermalStatus: Int,
    val thermalStatusName: String
) {
    val batteryTempC: Float
        get() = batteryTempDeciC / DECI_PER_UNIT

    companion object {
        private const val DECI_PER_UNIT = 10f
        val UNKNOWN = ThermalAndBatterySample(
            timestampMs = 0L,
            batteryTempDeciC = 0,
            thermalStatus = -1,
            thermalStatusName = "UNKNOWN"
        )
    }
}

/** ART GC and allocation snapshot read via `android.os.Debug.getRuntimeStats()`. */
data class GcAllocationStats(
    val allocCount: Long,
    val allocBytes: Long,
    val freedCount: Long,
    val freedBytes: Long,
    val gcCount: Long,
    val gcTimeMs: Long,
    val blockingGcCount: Long,
    val blockingGcTimeMs: Long
)

/** Summary statistics computed across one completed benchmark cell. */
data class BenchmarkCellSummary(
    val config: BenchmarkCellConfig,
    val actualDurationMs: Long,
    val renderedFrames: Int,
    val achievedFps: Float,
    val throughputMbps: Float,
    val medianQueueUs: Long,
    val p95QueueUs: Long,
    val medianDecodeUs: Long,
    val p95DecodeUs: Long,
    val medianRenderUs: Long,
    val p95RenderUs: Long,
    val medianE2eUs: Long?,
    val p95E2eUs: Long?,
    val p99E2eUs: Long?,
    val maxQueueDepth: Int,
    val droppedFrames: Long,
    val skippedNonKeyframes: Long,
    val medianKeyframeLatencyUs: Long?,
    val maxKeyframeLatencyUs: Long?,
    val startBatteryTempC: Float,
    val endBatteryTempC: Float,
    val peakBatteryTempC: Float,
    val startThermalStatus: String,
    val peakThermalStatus: String,
    val gcCountDelta: Long,
    val blockingGcCountDelta: Long,
    val allocBytesPerFrame: Long
)
