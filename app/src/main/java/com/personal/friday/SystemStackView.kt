package com.personal.friday

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * A phone drawn as a stack of sheets, one per Friday system. A sheet lifts while its system
 * is working and rests on the phone while it is not. Touching a sheet singles it out.
 *
 * Layer 0 is the top sheet, matching the order of the rows on the home screen.
 */
class SystemStackView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    /** Called with the touched layer, or null once nothing is selected. */
    var onLayerSelected: ((Int?) -> Unit)? = null

    private val active = BooleanArray(LAYERS)
    private val lift = FloatArray(LAYERS)
    private val focus = FloatArray(LAYERS)
    private val heights = FloatArray(LAYERS)
    private var selected: Int? = null
    private var lastFrame = 0L

    private val outline = roundRect(-LENGTH / 2, -WIDTH / 2, LENGTH / 2, WIDTH / 2, 17f)
    private val bezel = roundRect(-LENGTH / 2 + 5, -WIDTH / 2 + 5, LENGTH / 2 - 5, WIDTH / 2 - 5, 13f)
    private val reelFrames = listOf(-58f, 0f, 58f).map { roundRect(it - 20, -34f, it + 20, 34f, 6f) }
    private val dial = (0..48).map {
        val t = Math.toRadians(-90.0 + it * 270.0 / 48)
        PointF((34 * cos(t)).toFloat(), (34 * sin(t)).toFloat())
    }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val path = Path()
    private val accent = context.getColor(R.color.friday_accent)

    private var originX = 0f
    private var originY = 0f
    private var unit = 1f

    private val clearSelection = Runnable { select(null) }

    init {
        isClickable = true
    }

    fun setActive(states: BooleanArray) {
        if (states.contentEquals(active)) return
        states.copyInto(active)
        startMoving()
    }

    private fun select(layer: Int?) {
        if (selected == layer) return
        selected = layer
        onLayerSelected?.invoke(layer)
        startMoving()
    }

    private fun startMoving() {
        lastFrame = 0L
        postInvalidateOnAnimation()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                removeCallbacks(clearSelection)
                select(layerAt(event.y))
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> postDelayed(clearSelection, 1600L)
        }
        return super.onTouchEvent(event)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(clearSelection)
        super.onDetachedFromWindow()
    }

    /** Picks against the settled pose, so a sheet never moves out from under the finger. */
    private fun layerAt(y: Float): Int? {
        if (active.none { it } || unit <= 0f) return null
        val rest = FloatArray(LAYERS)
        val top = stackHeights(rest) { i -> if (active[i]) 1f else 0f }
        val scale = scaleFor()
        val centre = height / 2f + top * scale / 2f
        return (0 until LAYERS).filter { active[it] }
            .minByOrNull { abs(centre - rest[it] * scale - y) }
    }

    /** Resting sheets lie on the phone; working ones float above all of them, in row order. */
    private inline fun stackHeights(into: FloatArray, lifted: (Int) -> Float): Float {
        var liftedBelow = 0f
        var top = 0f
        for (i in LAYERS - 1 downTo 0) {
            val own = lifted(i)
            liftedBelow += own
            into[i] = PHONE_THICKNESS + 1f + CLOSED_GAP * (LAYERS - i) + (OPEN_GAP - CLOSED_GAP) * liftedBelow * own
            top = max(top, into[i])
        }
        return top
    }

    private fun scaleFor(): Float = min(width / 240f, height / 280f)

    private fun advance(): Boolean {
        val now = System.nanoTime()
        val dt = if (lastFrame == 0L) 0.016f else min((now - lastFrame) / 1e9f, 0.05f)
        lastFrame = now
        val step = if (ValueAnimator.areAnimatorsEnabled()) 1f - exp(-9f * dt) else 1f
        var moving = false
        for (i in 0 until LAYERS) {
            val liftTarget = if (active[i]) 1f else 0f
            val focusTarget = if (selected == i) 1f else 0f
            lift[i] += (liftTarget - lift[i]) * step
            focus[i] += (focusTarget - focus[i]) * step
            if (abs(liftTarget - lift[i]) < 0.002f) lift[i] = liftTarget else moving = true
            if (abs(focusTarget - focus[i]) < 0.002f) focus[i] = focusTarget else moving = true
        }
        return moving
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val moving = advance()

        unit = scaleFor()
        val top = stackHeights(heights) { lift[it] }
        originX = width / 2f
        originY = height / 2f + top * unit / 2f

        drawSlab(canvas, 0f, PHONE_THICKNESS, 0f, PHONE_FILL, PHONE_LINE, 1.3f)
        stroke(canvas, bezel, PHONE_THICKNESS, 0f, BEZEL_LINE, 1f, close = true)

        for (i in (LAYERS - 1 downTo 0).sortedBy { heights[it] }) {
            val z = heights[i]
            val slide = focus[i] * 12f
            val edge = blend(blend(SHEET_OFF, SHEET_ON, lift[i]), Color.WHITE, focus[i])
            drawSlab(canvas, z - 2f, z, slide, SHEET_FILL, edge, 1.2f + 0.3f * focus[i])
            drawMark(canvas, i, z, slide, blend(SHEET_OFF, accent, lift[i]))
        }

        if (moving) postInvalidateOnAnimation()
    }

    private fun drawMark(canvas: Canvas, layer: Int, z: Float, slide: Float, color: Int) {
        fun draw(points: List<PointF>, close: Boolean = false) =
            stroke(canvas, points, z, slide, color, 1.7f, close)

        when (layer) {
            VOICE -> WAVE.forEachIndexed { k, h ->
                val u = -72f + k * 16f
                draw(listOf(PointF(u, -h / 2), PointF(u, h / 2)))
            }
            EDITH -> {
                for (s in SIGNS) for (t in SIGNS) {
                    draw(listOf(PointF(s * 66, t * 34), PointF(s * 82, t * 34), PointF(s * 82, t * 18)))
                }
                draw(listOf(PointF(0f, -26f), PointF(0f, 26f)))
            }
            REELS -> reelFrames.forEach { draw(it, close = true) }
            DETOX -> {
                draw(dial)
                draw(listOf(PointF(0f, -20f), PointF(0f, 0f), PointF(14f, 0f)))
            }
        }
    }

    private fun projectX(p: PointF, slide: Float) = originX + (p.x + p.y + slide) * ISO * unit
    private fun projectY(p: PointF, z: Float, slide: Float) =
        originY + ((p.x - p.y - slide) * ISO * 0.5f - z) * unit

    private fun stroke(
        canvas: Canvas, points: List<PointF>, z: Float, slide: Float,
        color: Int, widthUnits: Float, close: Boolean
    ) {
        path.rewind()
        points.forEachIndexed { i, p ->
            val x = projectX(p, slide)
            val y = projectY(p, z, slide)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        if (close) path.close()
        line.color = color
        line.strokeWidth = widthUnits * unit
        canvas.drawPath(path, line)
    }

    /** A solid is the hull of its top and bottom outlines, so no inner corners are drawn. */
    private fun drawSlab(
        canvas: Canvas, z0: Float, z1: Float, slide: Float,
        fillColor: Int, lineColor: Int, widthUnits: Float
    ) {
        val points = ArrayList<PointF>(outline.size * 2)
        for (p in outline) {
            points.add(PointF(projectX(p, slide), projectY(p, z0, slide)))
            points.add(PointF(projectX(p, slide), projectY(p, z1, slide)))
        }
        path.rewind()
        hull(points).forEachIndexed { i, p -> if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y) }
        path.close()
        fill.color = fillColor
        canvas.drawPath(path, fill)
        line.color = lineColor
        line.strokeWidth = widthUnits * unit
        canvas.drawPath(path, line)
    }

    private fun hull(points: List<PointF>): List<PointF> {
        val sorted = points.sortedWith(compareBy<PointF> { it.x }.thenBy { it.y })
        fun half(list: List<PointF>): List<PointF> {
            val out = ArrayList<PointF>()
            for (p in list) {
                while (out.size > 1 && cross(out[out.size - 2], out[out.size - 1], p) <= 0f) out.removeAt(out.size - 1)
                out.add(p)
            }
            out.removeAt(out.size - 1)
            return out
        }
        return half(sorted) + half(sorted.reversed())
    }

    private fun cross(o: PointF, a: PointF, b: PointF) =
        (a.x - o.x) * (b.y - o.y) - (a.y - o.y) * (b.x - o.x)

    private fun roundRect(x0: Float, y0: Float, x1: Float, y1: Float, r: Float): List<PointF> {
        val out = ArrayList<PointF>(36)
        fun corner(cx: Float, cy: Float, start: Int) {
            for (k in 0..8) {
                val t = Math.toRadians(start + k * 90.0 / 8)
                out.add(PointF(cx + r * cos(t).toFloat(), cy + r * sin(t).toFloat()))
            }
        }
        corner(x1 - r, y1 - r, 0)
        corner(x0 + r, y1 - r, 90)
        corner(x0 + r, y0 + r, 180)
        corner(x1 - r, y0 + r, 270)
        return out
    }

    private fun blend(a: Int, b: Int, t: Float): Int {
        fun mix(x: Int, y: Int) = (x + (y - x) * t).toInt().coerceIn(0, 255)
        return Color.rgb(
            mix(Color.red(a), Color.red(b)),
            mix(Color.green(a), Color.green(b)),
            mix(Color.blue(a), Color.blue(b))
        )
    }

    companion object {
        const val VOICE = 0
        const val EDITH = 1
        const val REELS = 2
        const val DETOX = 3
        const val LAYERS = 4

        private const val LENGTH = 204f
        private const val WIDTH = 104f
        private const val PHONE_THICKNESS = 9f
        private const val OPEN_GAP = 33f
        private const val CLOSED_GAP = 4f
        private const val ISO = 0.70710677f

        private val SIGNS = floatArrayOf(-1f, 1f)
        private val WAVE = floatArrayOf(14f, 30f, 18f, 44f, 62f, 36f, 50f, 22f, 34f, 12f)

        private val PHONE_FILL = Color.rgb(22, 22, 23)
        private val PHONE_LINE = Color.rgb(185, 185, 190)
        private val BEZEL_LINE = Color.rgb(75, 75, 80)
        private val SHEET_FILL = Color.argb(230, 22, 22, 23)
        private val SHEET_ON = Color.rgb(169, 169, 174)
        private val SHEET_OFF = Color.rgb(85, 85, 90)
    }
}
