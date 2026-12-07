package com.personal.friday

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.util.AttributeSet
import android.view.View
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min

/**
 * The floating bubble: a black glass ball with fire inside.
 * Smouldering while idle, awake while listening, flaring while speaking.
 *
 * The fire is pre-rendered as looping frame sheets, loaded when needed. Idle redraws only as
 * often as its sheet has frames, and nothing is drawn while the screen is off.
 */
class FridayBubbleReactorView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private class Fire(val sheetRes: Int, val frameSize: Int, val frames: Int, val fps: Int, var strength: Float = 0f) {
        var sheet: Bitmap? = null
    }

    private val smoulder = Fire(R.drawable.angaar_smoulder, frameSize = 128, frames = 80, fps = 15, strength = 1f)
    private val listeningFire = Fire(R.drawable.angaar_listening, frameSize = 160, frames = 50, fps = 20)
    private val speakingFire = Fire(R.drawable.angaar_speaking, frameSize = 160, frames = 50, fps = 20)

    @Volatile private var speaking = false
    @Volatile private var listening = false
    private var paused = false
    private var pulseUntil = 0L

    private var time = 0f
    private var lastFrame = 0L

    private val unscaled = BitmapFactory.Options().apply { inScaled = false }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val source = Rect()
    private val target = Rect()

    private val redrawAfterPulse = Runnable { wake() }
    private val nextIdleFrame = Runnable { invalidate() }

    fun setSpeaking(value: Boolean) {
        if (speaking == value) return
        speaking = value
        wake()
    }

    fun setListening(value: Boolean) {
        if (listening == value) return
        listening = value
        wake()
    }

    /** Wakes the fire for a moment when Friday has something to show. */
    fun triggerPulse() {
        pulseUntil = System.currentTimeMillis() + PULSE_MS
        wake()
        removeCallbacks(redrawAfterPulse)
        postDelayed(redrawAfterPulse, PULSE_MS + 20)
    }

    fun pauseAnimationLoop() {
        paused = true
        removeCallbacks(nextIdleFrame)
    }

    fun resumeAnimationLoop() {
        paused = false
        wake()
    }

    private fun wake() {
        postInvalidateOnAnimation()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val size = min(w, h)
        target.set((w - size) / 2, (h - size) / 2, (w + size) / 2, (h + size) / 2)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val now = System.nanoTime()
        // After a pause the gap is large, so a long step counts as one normal frame.
        val elapsed = (now - lastFrame) / 1e9f
        val dt = if (elapsed > 0.25f) 0.016f else elapsed
        lastFrame = now
        time = (time + dt) % LOOP_SECONDS

        val awake = listening || System.currentTimeMillis() < pulseUntil
        val step = 1f - exp(-9f * dt)
        approach(speakingFire, if (speaking) 1f else 0f, step)
        approach(listeningFire, if (awake && !speaking) 1f else 0f, step)

        drawFire(canvas, smoulder)
        drawFire(canvas, listeningFire)
        drawFire(canvas, speakingFire)

        removeCallbacks(nextIdleFrame)
        if (paused) return
        if (listeningFire.strength > 0f || speakingFire.strength > 0f) {
            postInvalidateOnAnimation()
        } else {
            postDelayed(nextIdleFrame, 1000L / smoulder.fps)
        }
    }

    private fun approach(fire: Fire, goal: Float, step: Float) {
        fire.strength += (goal - fire.strength) * step
        if (abs(goal - fire.strength) < 0.02f) fire.strength = goal
    }

    private fun drawFire(canvas: Canvas, fire: Fire) {
        if (fire.strength <= 0f) {
            fire.sheet = null
            return
        }
        val sheet = fire.sheet
            ?: BitmapFactory.decodeResource(resources, fire.sheetRes, unscaled)?.also { fire.sheet = it }
            ?: return
        val frame = (time * fire.fps).toInt() % fire.frames
        val left = frame % COLUMNS * fire.frameSize
        val top = frame / COLUMNS * fire.frameSize
        source.set(left, top, left + fire.frameSize, top + fire.frameSize)
        paint.alpha = (fire.strength * 255).toInt()
        canvas.drawBitmap(sheet, source, target, paint)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(redrawAfterPulse)
        removeCallbacks(nextIdleFrame)
        listOf(smoulder, listeningFire, speakingFire).forEach { it.sheet = null }
        super.onDetachedFromWindow()
    }

    private companion object {
        const val COLUMNS = 10
        /** A whole number of every sheet's loops, so wrapping the clock never shows. */
        const val LOOP_SECONDS = 80f
        const val PULSE_MS = 1200L
    }
}
