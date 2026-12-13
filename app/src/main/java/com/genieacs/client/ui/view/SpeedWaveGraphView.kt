package com.genieacs.client.ui.view

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import kotlin.math.max

class SpeedWaveGraphView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * resources.displayMetrics.density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val linePath = Path()
    private val fillPath = Path()

    private val points = mutableListOf<Float>()
    private var isUpload: Boolean = false
    private var maxSpeed: Float = 20f

    // Theme colors
    private val cyanColor = Color.parseColor("#54B9E8")
    private val purpleColor = Color.parseColor("#B779E5")

    init {
        updateTheme()
    }

    fun resetGraph(upload: Boolean) {
        isUpload = upload
        points.clear()
        maxSpeed = 20f
        updateTheme()
        postInvalidate()
    }

    private fun updateTheme() {
        val activeColor = if (isUpload) purpleColor else cyanColor
        strokePaint.color = activeColor
    }

    fun addSpeedPoint(speed: Float) {
        points.add(speed)
        if (points.size > 60) {
            points.removeAt(0)
        }
        maxSpeed = max(maxSpeed, speed * 1.15f)
        postInvalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0 || h <= 0 || points.isEmpty()) return

        linePath.reset()
        fillPath.reset()

        val activeColor = if (isUpload) purpleColor else cyanColor
        strokePaint.color = activeColor

        // Linear gradient from top of wave to bottom
        val startAlphaColor = Color.argb(110, Color.red(activeColor), Color.green(activeColor), Color.blue(activeColor))
        val endAlphaColor = Color.argb(0, Color.red(activeColor), Color.green(activeColor), Color.blue(activeColor))
        fillPaint.shader = LinearGradient(0f, 0f, 0f, h, startAlphaColor, endAlphaColor, Shader.TileMode.CLAMP)

        val stepX = if (points.size > 1) w / (points.size - 1) else w
        val coordinates = mutableListOf<Pair<Float, Float>>()

        for (i in points.indices) {
            val px = i * stepX
            val normalized = (points[i] / maxSpeed).coerceIn(0f, 1f)
            // Leave 10% padding on top and bottom
            val py = h - (normalized * (h * 0.85f)) - (h * 0.05f)
            coordinates.add(Pair(px, py))
        }

        // Draw cubic Bezier curve
        linePath.moveTo(coordinates[0].first, coordinates[0].second)
        fillPath.moveTo(0f, h)
        fillPath.lineTo(coordinates[0].first, coordinates[0].second)

        for (i in 0 until coordinates.size - 1) {
            val p0 = coordinates[i]
            val p1 = coordinates[i + 1]
            val controlX1 = (p0.first + p1.first) / 2f
            val controlY1 = p0.second
            val controlX2 = (p0.first + p1.first) / 2f
            val controlY2 = p1.second

            linePath.cubicTo(controlX1, controlY1, controlX2, controlY2, p1.first, p1.second)
            fillPath.cubicTo(controlX1, controlY1, controlX2, controlY2, p1.first, p1.second)
        }

        // Complete the fill path to the bottom right and back to bottom left
        val lastPoint = coordinates.last()
        fillPath.lineTo(lastPoint.first, h)
        fillPath.lineTo(0f, h)
        fillPath.close()

        // Draw gradient fill first, then stroke line
        canvas.drawPath(fillPath, fillPaint)
        canvas.drawPath(linePath, strokePaint)
    }
}
