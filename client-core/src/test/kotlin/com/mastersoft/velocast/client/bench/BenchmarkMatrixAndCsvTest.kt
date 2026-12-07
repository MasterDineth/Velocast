@file:Suppress("MagicNumber")

package com.mastersoft.velocast.client.bench

import com.mastersoft.velocast.protocol.Codec
import java.lang.management.ManagementFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BenchmarkMatrixAndCsvTest {
    private val threadMx = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean

    @Suppress("DEPRECATION")
    private fun allocatedBytes(): Long = threadMx.getThreadAllocatedBytes(Thread.currentThread().id)

    @Test
    fun `standard matrix covers CBR vs VBR, bitrate, scale, fps, and H265 at 60s default`() {
        val cells = BenchmarkMatrices.standardMatrix()
        assertEquals(10, cells.size)
        assertTrue(cells.all { it.durationSec == 60 })
        assertTrue(cells.any { it.bitrateMode == BenchmarkBitrateMode.CBR })
        assertTrue(cells.any { it.bitrateMode == BenchmarkBitrateMode.VBR })
        assertTrue(cells.any { it.codec == Codec.H264 })
        assertTrue(cells.any { it.codec == Codec.H265 })
        assertTrue(cells.any { it.scale == 0.75f && it.fps == 60 })
        assertTrue(cells.any { it.fps == 30 })

        val parsed = BenchmarkCellConfig.parseList(
            "CBR:8000000:1.0:60:H264,VBR:6000000:0.75:30:H265:15"
        )
        assertEquals(2, parsed.size)
        assertEquals(60, parsed[0].durationSec)
        assertEquals(Codec.H265, parsed[1].codec)
        assertEquals(15, parsed[1].durationSec)
    }

    @Test
    fun `frame logger records zero-alloc frames, percentiles, thermals, and kf latency`() {
        var depth = 1
        var drops = 2L
        val logger = BenchmarkFrameLogger(
            maxFrames = 500,
            queueDepthProvider = { depth },
            droppedFramesProvider = { drops }
        )
        logger.updateTelemetry(ThermalAndBatterySample(1_000L, 345, 1, "LIGHT"))
        for (i in 1..20) recordFakeFrame(logger, seq = i, endToEndUs = 20_000L + i * 100L)

        val before = allocatedBytes()
        for (i in 21..220) recordFakeFrame(logger, seq = i, endToEndUs = 30_000L)
        assertEquals(0L, ((allocatedBytes() - before).coerceAtLeast(0L)) / 200L)

        depth = 3
        drops = 4L
        logger.updateTelemetry(ThermalAndBatterySample(5_000L, 382, 2, "MODERATE"))
        logger.onKeyframeRequested(requestedAtUs = 100_000L)
        recordFakeFrame(logger, seq = 221, endToEndUs = 45_000L, renderedAtUs = 145_000L, kf = true)

        val cell = BenchmarkMatrices.standardMatrix(durationSec = 10).first()
        val summary = logger.summarize(
            config = cell,
            actualDurationMs = 10_000L,
            throughputMbps = 7.85f,
            skippedNonKeyframes = 1L,
            gcStart = GcAllocationStats(10, 10_000, 5, 4_000, 2, 10, 0, 0),
            gcEnd = GcAllocationStats(20, 10_000, 10, 8_000, 2, 10, 0, 0)
        )
        assertSummaryAndExports(summary, logger, cell.id)
    }

    private fun recordFakeFrame(
        logger: BenchmarkFrameLogger,
        seq: Int,
        endToEndUs: Long,
        renderedAtUs: Long = 7_000L,
        kf: Boolean = false
    ) {
        logger.onFrameRendered(
            seq = seq,
            ptsUs = seq * 16_666L,
            captureUs = 1_000L,
            receivedAtUs = 2_000L,
            dequeuedForDecodeUs = 3_000L,
            decodedAtUs = 6_000L,
            renderedAtUs = renderedAtUs,
            receiveQueueUs = 1_000L,
            decodeUs = 3_000L,
            renderUs = 1_000L,
            captureToReceiveUs = 10_000L,
            endToEndUs = endToEndUs,
            clockOffsetUs = 0L,
            isKeyframe = kf
        )
    }

    private fun assertSummaryAndExports(
        summary: BenchmarkCellSummary,
        logger: BenchmarkFrameLogger,
        cellId: String
    ) {
        assertEquals(221, summary.renderedFrames)
        assertEquals(3, summary.maxQueueDepth)
        assertEquals(2L, summary.droppedFrames)
        assertEquals(45_000L, summary.medianKeyframeLatencyUs)
        assertEquals(34.5f, summary.startBatteryTempC, 0.01f)
        assertEquals(38.2f, summary.peakBatteryTempC, 0.01f)
        assertEquals("LIGHT", summary.startThermalStatus)
        assertEquals("MODERATE", summary.peakThermalStatus)
        assertEquals(0L, summary.gcCountDelta)
        assertEquals(0L, summary.blockingGcCountDelta)

        val frameLines = buildString {
            BenchmarkExporter.writeFramesCsv(logger, cellId, this, includeHeader = true)
        }.trim().lines()
        assertEquals(222, frameLines.size)
        assertEquals(BenchmarkExporter.FRAMES_CSV_HEADER, frameLines.first())

        val summaryLines = buildString {
            BenchmarkExporter.writeSummaryCsv(listOf(summary), this)
        }.trim().lines()
        assertEquals(2, summaryLines.size)
        assertTrue(summaryLines[1].contains(cellId))

        val md = BenchmarkExporter.formatMarkdownTable(listOf(summary))
        assertTrue(md.contains("| cbr_h264_8m_1.0x_60fps |"))
        assertTrue(md.contains("MODERATE"))
    }
}
