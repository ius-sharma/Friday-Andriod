package com.personal.friday.overlay

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import com.personal.friday.FridayBubbleReactorView
import com.personal.friday.FridayOverlayService
import com.personal.friday.R
import kotlin.math.abs

/** The floating ball of fire: dragging, snapping to an edge and its moods. */
internal class BubbleWindow(
    private val friday: FridayOverlayService,
    private val onClick: () -> Unit,
    private val onMoved: () -> Unit
) {
    private val params by lazy {
        overlayParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 20
            y = friday.screenSize.y / 3
        }
    }
    private var view: View? = null
    private val fire get() = view?.findViewById<FridayBubbleReactorView>(R.id.bubbleReactor)

    val x get() = params.x
    val y get() = params.y
    val width get() = view?.width?.takeIf { it > 0 } ?: dp(FALLBACK_SIZE_DP)
    val height get() = view?.height?.takeIf { it > 0 } ?: dp(FALLBACK_SIZE_DP)

    @SuppressLint("ClickableViewAccessibility")
    fun add() {
        val bubble = inflateOverlay(friday, R.layout.overlay_bubble)
        view = bubble

        var initialX = 0
        var initialY = 0
        var touchStartX = 0f
        var touchStartY = 0f
        var isClick = false
        bubble.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchStartX = event.rawX
                    touchStartY = event.rawY
                    isClick = true
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchStartX).toInt()
                    val dy = (event.rawY - touchStartY).toInt()
                    if (abs(dx) > 10 || abs(dy) > 10) isClick = false
                    moveTo(initialX + dx, initialY + dy)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (isClick) onClick() else snapToEdge()
                    true
                }
                else -> false
            }
        }

        try {
            friday.windowManager.addView(bubble, params)
        } catch (t: Throwable) {
            Log.e("BubbleWindow", "Failed to add the bubble", t)
        }
    }

    fun remove() {
        view?.let { friday.windowManager.removeView(it) }
    }

    fun setListening(listening: Boolean) = fire?.setListening(listening)
    fun setSpeaking(speaking: Boolean) = fire?.setSpeaking(speaking)
    fun pulse() = fire?.triggerPulse()
    fun pause() = fire?.pauseAnimationLoop()
    fun resume() = fire?.resumeAnimationLoop()

    fun setVisible(visible: Boolean) {
        view?.visibility = if (visible) View.VISIBLE else View.INVISIBLE
    }

    /** Whether a point of a screenshot lies under the bubble. */
    fun covers(px: Float, py: Float): Boolean {
        val density = friday.resources.displayMetrics.density
        val size = FALLBACK_SIZE_DP * density
        // Overlay coordinates may start below the status bar, so allow more room vertically.
        return px >= x - 8 * density && px <= x + size + 8 * density &&
            py >= y - 8 * density && py <= y + size + 56 * density
    }

    private fun moveTo(newX: Int, newY: Int) {
        params.x = newX
        params.y = newY
        try {
            friday.windowManager.updateViewLayout(view, params)
        } catch (_: Exception) {}
        onMoved()
    }

    private fun snapToEdge() {
        val targetX = if (params.x >= friday.screenSize.x / 2) friday.screenSize.x - width - 10 else 10
        if (params.x == targetX) return
        ValueAnimator.ofInt(params.x, targetX).apply {
            duration = 200L
            interpolator = DecelerateInterpolator()
            addUpdateListener { moveTo(it.animatedValue as Int, params.y) }
            start()
        }
    }

    private fun dp(value: Int) = (value * friday.resources.displayMetrics.density).toInt()

    private companion object {
        const val FALLBACK_SIZE_DP = 40
    }
}
