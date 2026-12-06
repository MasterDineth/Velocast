package com.mastersoft.velocast.client.bench

import java.util.Locale

/** Serializes per-frame and summary benchmark data to CSV and Markdown tables (`S15`). */
object BenchmarkExporter {
    private const val DECI_PER_UNIT = 10f
    private const val US_PER_MS = 1_000.0

    const val FRAMES_CSV_HEADER =
        "cell_id,seq,pts_us,capture_us,queue_us,decode_us,render_us,net_us," +
            "e2e_us,clock_offset_us,queue_depth,drops_total,is_keyframe,battery_temp_c,thermal_status"

    const val SUMMARY_CSV_HEADER =
        "id,bitrate_mode,codec,bitrate_mbps,scale,fps,duration_s,rendered_frames,achieved_fps," +
            "throughput_mbps,med_queue_us,p95_queue_us,med_decode_us,p95_decode_us,med_render_us," +
            "p95_render_us,med_e2e_us,p95_e2e_us,p99_e2e_us,max_queue_depth,drops,skipped_non_kf," +
            "med_kf_ms,max_kf_ms,start_temp_c,end_temp_c,peak_temp_c,start_thermal,peak_thermal," +
            "gc_count_delta,blocking_gc_delta,alloc_b_per_frame"

    fun writeFramesCsv(
        logger: BenchmarkFrameLogger,
        cellId: String,
        writer: Appendable,
        includeHeader: Boolean = true
    ) {
        if (includeHeader) {
            writer.append(FRAMES_CSV_HEADER).append('\n')
        }
        logger.forEachRecordedFrame { i ->
            val tempC = logger.batteryTempDeciC[i] / DECI_PER_UNIT
            writer.append(cellId).append(',')
                .append(logger.seq[i].toString()).append(',')
                .append(logger.ptsUs[i].toString()).append(',')
                .append(logger.captureUs[i].toString()).append(',')
                .append(logger.queueUs[i].toString()).append(',')
                .append(logger.decodeUs[i].toString()).append(',')
                .append(logger.renderUs[i].toString()).append(',')
                .append(logger.netUs[i].toString()).append(',')
                .append(logger.e2eUs[i].toString()).append(',')
                .append(logger.offsetUs[i].toString()).append(',')
                .append(logger.queueDepth[i].toString()).append(',')
                .append(logger.dropsTotal[i].toString()).append(',')
                .append(logger.isKeyframe[i].toString()).append(',')
                .append(String.format(Locale.US, "%.1f", tempC)).append(',')
                .append(logger.thermalStatus[i].toString()).append('\n')
        }
    }

    fun writeSummaryCsv(summaries: List<BenchmarkCellSummary>, writer: Appendable) {
        writer.append(SUMMARY_CSV_HEADER).append('\n')
        for (row in summaries) {
            writer.append(formatSummaryCsvRow(row)).append('\n')
        }
    }

    fun formatMarkdownTable(summaries: List<BenchmarkCellSummary>): String = buildString {
        appendLine(
            "| Cell | Mode | Codec | Mbps | Scale | FPS | Ach. FPS | " +
                "Throughput | Q p50 (ms) | Dec p50 (ms) | Ren p50 (ms) | " +
                "E2E p50 (ms) | E2E p95 (ms) | Drops | KF p50 (ms) | Temp peak (°C) | Thermal |"
        )
        appendLine(
            "| :--- | :--- | :--- | ---: | ---: | ---: | ---: | " +
                "---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | :--- |"
        )
        for (s in summaries) {
            append("| ").append(s.config.id)
                .append(" | ").append(s.config.bitrateMode.name)
                .append(" | ").append(s.config.codec.name)
                .append(" | ").append(fmt1(s.config.bitrateMbps))
                .append(" | ").append(fmt2(s.config.scale))
                .append(" | ").append(s.config.fps)
                .append(" | ").append(fmt1(s.achievedFps))
                .append(" | ").append(fmt2(s.throughputMbps)).append(" Mbps")
                .append(" | ").append(fmtUsAsMs(s.medianQueueUs))
                .append(" | ").append(fmtUsAsMs(s.medianDecodeUs))
                .append(" | ").append(fmtUsAsMs(s.medianRenderUs))
                .append(" | ").append(s.medianE2eUs?.let(::fmtUsAsMs) ?: "n/a")
                .append(" | ").append(s.p95E2eUs?.let(::fmtUsAsMs) ?: "n/a")
                .append(" | ").append(s.droppedFrames)
                .append(" | ").append(s.medianKeyframeLatencyUs?.let(::fmtUsAsMs) ?: "n/a")
                .append(" | ").append(fmt1(s.peakBatteryTempC))
                .append(" | ").append(s.peakThermalStatus)
                .appendLine(" |")
        }
    }

    private fun formatSummaryCsvRow(s: BenchmarkCellSummary): String {
        val medKfMs = s.medianKeyframeLatencyUs?.let(::fmtUsAsMs).orEmpty()
        val maxKfMs = s.maxKeyframeLatencyUs?.let(::fmtUsAsMs).orEmpty()
        return listOf(
            s.config.id,
            s.config.bitrateMode.name,
            s.config.codec.name,
            fmt1(s.config.bitrateMbps),
            fmt2(s.config.scale),
            s.config.fps.toString(),
            s.config.durationSec.toString(),
            s.renderedFrames.toString(),
            fmt1(s.achievedFps),
            fmt2(s.throughputMbps),
            s.medianQueueUs.toString(),
            s.p95QueueUs.toString(),
            s.medianDecodeUs.toString(),
            s.p95DecodeUs.toString(),
            s.medianRenderUs.toString(),
            s.p95RenderUs.toString(),
            s.medianE2eUs?.toString().orEmpty(),
            s.p95E2eUs?.toString().orEmpty(),
            s.p99E2eUs?.toString().orEmpty(),
            s.maxQueueDepth.toString(),
            s.droppedFrames.toString(),
            s.skippedNonKeyframes.toString(),
            medKfMs,
            maxKfMs,
            fmt1(s.startBatteryTempC),
            fmt1(s.endBatteryTempC),
            fmt1(s.peakBatteryTempC),
            s.startThermalStatus,
            s.peakThermalStatus,
            s.gcCountDelta.toString(),
            s.blockingGcCountDelta.toString(),
            s.allocBytesPerFrame.toString()
        ).joinToString(",")
    }

    private fun fmt1(value: Float): String = String.format(Locale.US, "%.1f", value)

    private fun fmt2(value: Float): String = String.format(Locale.US, "%.2f", value)

    private fun fmtUsAsMs(us: Long): String = String.format(Locale.US, "%.2f", us / US_PER_MS)
}
