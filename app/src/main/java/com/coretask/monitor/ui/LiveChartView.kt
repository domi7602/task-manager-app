package com.coretask.monitor.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.View

/**
 * Eigener 120-Hz-Canvas-Verlaufsgraph für CPU-/RAM-Livewerte (null externe Chart-Libs).
 */
class SparklineChartView(
    context: Context,
    private val lineColor: Int = CoreTheme.ACCENT,
    private val maxSamples: Int = 50
) : View(context) {

    private val values = ArrayDeque<Float>(maxSamples)
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1D2534")
        strokeWidth = CoreTheme.dpF(context, 1f)
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = lineColor
        style = Paint.Style.STROKE
        strokeWidth = CoreTheme.dpF(context, 2f)
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val linePath = Path()
    private val fillPath = Path()

    fun addSample(percent: Float) {
        if (values.size >= maxSamples) values.removeFirst()
        values.addLast(percent.coerceIn(0f, 100f))
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        fillPaint.shader = LinearGradient(
            0f, 0f, 0f, h.toFloat(),
            Color.argb(95, Color.red(lineColor), Color.green(lineColor), Color.blue(lineColor)),
            Color.argb(0, Color.red(lineColor), Color.green(lineColor), Color.blue(lineColor)),
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // Dezente horizontale Hilfslinien (25 %, 50 %, 75 %)
        for (i in 1..3) {
            val y = h * (i / 4f)
            canvas.drawLine(0f, y, w, y, gridPaint)
        }

        if (values.size < 2) return
        linePath.reset()
        fillPath.reset()

        val padY = CoreTheme.dpF(context, 3f)
        val usableH = (h - padY * 2f).coerceAtLeast(1f)
        val stepX = w / (maxSamples - 1).coerceAtLeast(1)
        val startOffset = (maxSamples - values.size) * stepX

        values.forEachIndexed { idx, v ->
            val x = startOffset + idx * stepX
            val y = padY + usableH * (1f - v / 100f)
            if (idx == 0) {
                linePath.moveTo(x, y)
                fillPath.moveTo(x, h)
                fillPath.lineTo(x, y)
            } else {
                linePath.lineTo(x, y)
                fillPath.lineTo(x, y)
            }
            if (idx == values.size - 1) {
                fillPath.lineTo(x, h)
                fillPath.close()
            }
        }

        canvas.drawPath(fillPath, fillPaint)
        canvas.drawPath(linePath, linePaint)
    }
}

/**
 * Schlanker abgerundeter Fortschrittsbalken für CPU-Kerne, RAM, ZRAM und Speicher.
 */
class HorizontalMeterView(context: Context) : View(context) {
    private var progress: Float = 0f
    private var barColor: Int = CoreTheme.ACCENT
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1D2534")
    }
    private val fgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = barColor
    }
    private val rect = RectF()

    fun setProgress(percent: Float, color: Int = CoreTheme.loadColor(percent)) {
        progress = percent.coerceIn(0f, 100f)
        barColor = color
        fgPaint.color = color
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val r = height / 2f
        rect.set(0f, 0f, width.toFloat(), height.toFloat())
        canvas.drawRoundRect(rect, r, r, bgPaint)

        val fillW = (width * (progress / 100f)).coerceAtLeast(if (progress > 0f) height.toFloat() else 0f)
        if (fillW > 0f) {
            rect.set(0f, 0f, fillW.coerceAtMost(width.toFloat()), height.toFloat())
            canvas.drawRoundRect(rect, r, r, fgPaint)
        }
    }
}
