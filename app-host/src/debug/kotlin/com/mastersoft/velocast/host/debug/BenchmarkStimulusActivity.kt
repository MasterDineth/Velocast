package com.mastersoft.velocast.host.debug

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentActivity
import com.mastersoft.velocast.host.R

/**
 * High-contrast animated VSYNC stimulus pattern + monospace [SystemClock.elapsedRealtime] counter
 * used on the old phone during `tools/bench` runs and external 240 fps camera latency tests.
 */
class BenchmarkStimulusActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        setContentView(StimulusCanvasView(this))
    }
}

private class StimulusCanvasView(context: Context) : View(context) {
    private val headerLabel = context.getString(R.string.bench_stimulus_subtitle)
    private var frameCount = 0L

    private val bgPaint = Paint().apply {
        color = COLOR_BG
        style = Paint.Style.FILL
    }
    private val barPaint = Paint().apply { style = Paint.Style.FILL }
    private val gridPaint = Paint().apply {
        color = COLOR_GRID
        strokeWidth = GRID_STROKE_PX
        style = Paint.Style.STROKE
    }
    private val boxPaint = Paint().apply {
        color = COLOR_CLOCK_BOX
        style = Paint.Style.FILL
    }
    private val clockPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.MONOSPACE
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = COLOR_ACCENT
        typeface = Typeface.MONOSPACE
        textAlign = Paint.Align.CENTER
    }
    private val barColors = intArrayOf(
        Color.RED,
        Color.GREEN,
        Color.BLUE,
        Color.CYAN,
        Color.MAGENTA,
        Color.YELLOW
    )

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val nowMs = SystemClock.elapsedRealtime()
        frameCount++

        canvas.drawRect(0f, 0f, w, h, bgPaint)
        drawMovingColorBars(canvas, w, h)
        drawScrollingGrid(canvas, w, h)
        drawClockOverlay(canvas, w, h, nowMs)
        postInvalidateOnAnimation()
    }

    private fun drawMovingColorBars(canvas: Canvas, w: Float, h: Float) {
        val barH = h / barColors.size.toFloat()
        val phase = ((frameCount * BAR_SPEED_PX) % w.toInt().coerceAtLeast(1)).toFloat()
        for (i in barColors.indices) {
            barPaint.color = barColors[i]
            val top = i * barH
            val barW = w * BAR_WIDTH_FRACTION
            val left = ((phase + i * STAGGER_PX) % w)
            canvas.drawRect(left, top, left + barW, top + barH, barPaint)
            if (left + barW > w) {
                canvas.drawRect(0f, top, (left + barW) - w, top + barH, barPaint)
            }
        }
    }

    private fun drawScrollingGrid(canvas: Canvas, w: Float, h: Float) {
        val shift = (frameCount * GRID_SPEED_PX) % GRID_STEP_PX
        var y = shift
        while (y < h) {
            canvas.drawLine(0f, y, w, y + DIAGONAL_OFFSET_PX, gridPaint)
            y += GRID_STEP_PX
        }
        var x = shift
        while (x < w) {
            canvas.drawLine(x, 0f, x, h, gridPaint)
            x += GRID_STEP_PX
        }
    }

    private fun drawClockOverlay(canvas: Canvas, w: Float, h: Float, nowMs: Long) {
        val centerY = h * CENTER_FRACTION
        val boxHalfH = h * BOX_HALF_HEIGHT_FRACTION
        canvas.drawRect(0f, centerY - boxHalfH, w, centerY + boxHalfH, boxPaint)

        clockPaint.textSize = w * CLOCK_TEXT_WIDTH_FRACTION
        subPaint.textSize = w * SUB_TEXT_WIDTH_FRACTION

        val secs = nowMs / MILLIS_PER_SEC
        val msPart = nowMs % MILLIS_PER_SEC
        val clockText = "$secs.${msPart.toString().padStart(MS_DIGITS, '0')} s"
        canvas.drawText(clockText, w * CENTER_FRACTION, centerY, clockPaint)
        canvas.drawText(
            "ms=$nowMs  f=$frameCount",
            w * CENTER_FRACTION,
            centerY + clockPaint.textSize * LINE_GAP_FACTOR,
            subPaint
        )
        canvas.drawText(
            headerLabel,
            w * CENTER_FRACTION,
            centerY - clockPaint.textSize * HEADER_GAP_FACTOR,
            subPaint
        )
    }

    private companion object {
        const val COLOR_BG = -0xefeff0
        const val COLOR_GRID = 0x55FFFFFF
        const val COLOR_CLOCK_BOX = -0x34000000
        const val COLOR_ACCENT = -0xff1a66
        const val GRID_STROKE_PX = 2f
        const val GRID_STEP_PX = 96f
        const val BAR_SPEED_PX = 14L
        const val GRID_SPEED_PX = 6L
        const val BAR_WIDTH_FRACTION = 0.28f
        const val STAGGER_PX = 120f
        const val DIAGONAL_OFFSET_PX = 48f
        const val CENTER_FRACTION = 0.5f
        const val BOX_HALF_HEIGHT_FRACTION = 0.16f
        const val CLOCK_TEXT_WIDTH_FRACTION = 0.11f
        const val SUB_TEXT_WIDTH_FRACTION = 0.045f
        const val LINE_GAP_FACTOR = 0.95f
        const val HEADER_GAP_FACTOR = 1.15f
        const val MILLIS_PER_SEC = 1_000L
        const val MS_DIGITS = 3
    }
}
