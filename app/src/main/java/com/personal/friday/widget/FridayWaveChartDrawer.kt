package com.personal.friday.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface

/** Temperature for the next hours: one line, the warmest hour marked. */
object FridayWaveChartDrawer {

    private val LINE = Color.rgb(161, 161, 166)
    private val TEXT = Color.rgb(237, 237, 237)
    private val ACCENT = Color.rgb(255, 109, 0)

    fun drawWaveChart(hourlyList: List<HourlyForecastItem>, width: Int, height: Int, density: Float): Bitmap {
        val bitmap = Bitmap.createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        if (hourlyList.size < 2) return bitmap
        val canvas = Canvas(bitmap)

        val side = 12f * density
        val top = 22f * density
        val bottom = height - 20f * density
        val plotHeight = (bottom - top).coerceAtLeast(4f * density)

        val min = hourlyList.minOf { it.tempValue }
        val max = hourlyList.maxOf { it.tempValue }
        val range = (max - min).coerceAtLeast(2f)
        fun x(i: Int) = side + i * (width - 2 * side) / (hourlyList.size - 1)
        fun y(i: Int) = top + plotHeight * (1f - (hourlyList[i].tempValue - min) / range)

        val path = Path().apply {
            moveTo(x(0), y(0))
            for (i in 1 until hourlyList.size) {
                val mid = (x(i - 1) + x(i)) / 2f
                cubicTo(mid, y(i - 1), mid, y(i), x(i), y(i))
            }
        }
        canvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = LINE
            style = Paint.Style.STROKE
            strokeWidth = 1.75f * density
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        })

        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = 12f * density
        }
        val peak = hourlyList.indices.maxByOrNull { hourlyList[it].tempValue } ?: 0
        canvas.drawCircle(x(peak), y(peak), 3.5f * density, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ACCENT })
        text.color = TEXT
        text.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        canvas.drawText("${hourlyList[peak].tempValue.toInt()}°", x(peak), y(peak) - 8f * density, text)

        text.color = LINE
        text.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        text.textSize = 11f * density
        for (i in listOf(0, hourlyList.size / 2, hourlyList.size - 1).distinct()) {
            val label = hourlyList[i].timeLabel
            val half = text.measureText(label) / 2f
            canvas.drawText(label, x(i).coerceIn(half, width - half), height - 3f * density, text)
        }
        return bitmap
    }
}
