package com.personal.friday.overlay

import android.graphics.Point
import android.text.TextUtils
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import com.personal.friday.FridayOverlayService
import com.personal.friday.R

/** The short message beside the bubble, with buttons for calls, meals and questions. */
internal class WhisperWindow(private val friday: FridayOverlayService, private val bubble: BubbleWindow) {

    class Choice(val label: String, val isMain: Boolean, val onPick: () -> Unit)

    private val params by lazy {
        overlayParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        ).apply { gravity = Gravity.TOP or Gravity.START }
    }
    private var view: View? = null
    private val size = Point()
    private var isVisible = false
    private val dismiss = Runnable { hide() }
    private var onQuestionDismissed: (() -> Unit)? = null

    /** Someone's message is on screen, so Edith must not photograph it for Gemini. */
    @Volatile
    var showsPrivate = false
        private set

    val isAsking get() = onQuestionDismissed != null

    fun add() {
        val whisper = inflateOverlay(friday, R.layout.overlay_whisper)
        view = whisper
        whisper.findViewById<View>(R.id.btnDismissWhisper).setOnClickListener {
            friday.speechManager.stopListening()
            bubble.setListening(false)
            if (friday.ttsManager.isSpeaking) friday.ttsManager.stop()
            hide()
        }
        onTap(R.id.btnWhisperProxyCall) { friday.answerCallByMessage() }
        onTap(R.id.btnWhisperAnswerCall) { com.personal.friday.telephony.FridayTelephonyManager.acceptCall(friday) }
        onTap(R.id.btnWhisperMealDone) { friday.finishMeal() }
        onTap(R.id.btnWhisperMealSnooze) { friday.snoozeMeal() }
        whisper.setOnClickListener {
            hide()
            friday.card.show()
        }

        whisper.visibility = View.GONE
        try {
            friday.windowManager.addView(whisper, params)
        } catch (t: Throwable) {
            Log.e("WhisperWindow", "Failed to add the whisper", t)
        }
    }

    private fun onTap(id: Int, action: () -> Unit) {
        view?.findViewById<View>(id)?.setOnClickListener {
            hide()
            action()
        }
    }

    fun remove() {
        friday.handler.removeCallbacks(dismiss)
        view?.let { friday.windowManager.removeView(it) }
    }

    /** Gone at once, so it is not in the screenshot. */
    fun vanish() {
        view?.animate()?.cancel()
        view?.visibility = View.GONE
    }

    fun show(
        remark: String,
        durationMs: Long = 6500L,
        showCallActions: Boolean = false,
        showMealActions: Boolean = false,
        isPrivate: Boolean = false
    ) {
        // An open question stays on screen; only an incoming call may replace it.
        if (isAsking) {
            if (!showCallActions) return
            dropQuestion()
        }
        present(remark, showCallActions, showMealActions)
        showsPrivate = isPrivate
        friday.handler.postDelayed(dismiss, durationMs)
    }

    /**
     * Shows a question that stays until a choice is tapped, [closeQuestion] is called or [durationMs] is over.
     * [onDismiss] runs when it goes away any other way.
     */
    fun ask(question: String, choices: List<Choice>, durationMs: Long? = null, isPrivate: Boolean = false, onDismiss: () -> Unit) {
        onQuestionDismissed = null
        val layout = view?.findViewById<LinearLayout>(R.id.layoutWhisperChoices) ?: return
        layout.removeAllViews()
        layout.orientation = if (choices.size > 2) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        choices.forEachIndexed { i, choice -> layout.addView(choiceButton(choice, layout.orientation, isFirst = i == 0)) }
        present(question, showCallActions = false, showMealActions = false, showChoices = true)
        showsPrivate = isPrivate
        onQuestionDismissed = onDismiss
        durationMs?.let { friday.handler.postDelayed(dismiss, it) }
    }

    fun closeQuestion() {
        if (!isAsking) return
        onQuestionDismissed = null
        hide()
    }

    private fun dropQuestion() {
        val onDismiss = onQuestionDismissed
        onQuestionDismissed = null
        onDismiss?.invoke()
    }

    private fun choiceButton(choice: Choice, orientation: Int, isFirst: Boolean): View {
        val density = friday.resources.displayMetrics.density
        return TextView(view!!.context, null, 0, R.style.Friday_Text_Action).apply {
            text = choice.label
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = (220 * density).toInt()
            setPadding((16 * density).toInt(), 0, (16 * density).toInt(), 0)
            setBackgroundResource(if (choice.isMain) R.drawable.bg_btn_light else R.drawable.bg_btn_raised)
            setTextColor(friday.getColor(if (choice.isMain) R.color.friday_bg else R.color.friday_text))
            setOnClickListener { choice.onPick() }
            val isColumn = orientation == LinearLayout.VERTICAL
            val width = if (isColumn) LinearLayout.LayoutParams.MATCH_PARENT else LinearLayout.LayoutParams.WRAP_CONTENT
            layoutParams = LinearLayout.LayoutParams(width, (40 * density).toInt()).apply {
                val gap = if (isFirst) 0 else (8 * density).toInt()
                if (isColumn) topMargin = gap else marginStart = gap
            }
        }
    }

    private fun present(remark: String, showCallActions: Boolean, showMealActions: Boolean, showChoices: Boolean = false) {
        val tvWhisper = view?.findViewById<TextView>(R.id.tvWhisperContent)
        tvWhisper?.text = remark

        val callActions = view?.findViewById<View>(R.id.layoutWhisperCallActions)
        callActions?.visibility = if (showCallActions) View.VISIBLE else View.GONE

        val mealActions = view?.findViewById<View>(R.id.layoutWhisperMealActions)
        mealActions?.visibility = if (showMealActions) View.VISIBLE else View.GONE

        view?.findViewById<View>(R.id.layoutWhisperChoices)?.visibility = if (showChoices) View.VISIBLE else View.GONE

        val unbounded = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        view?.measure(unbounded, unbounded)
        size.set(view?.measuredWidth ?: 0, view?.measuredHeight ?: 0)
        position()

        view?.visibility = View.VISIBLE
        view?.alpha = 0f
        view?.scaleX = 0.96f
        view?.scaleY = 0.96f
        view?.animate()
            ?.alpha(1f)
            ?.scaleX(1f)
            ?.scaleY(1f)
            ?.setDuration(240)
            ?.setInterpolator(DecelerateInterpolator())
            ?.start()

        isVisible = true

        friday.handler.removeCallbacks(dismiss)
    }

    fun followBubble() {
        if (isVisible) position()
    }

    /** Places the whisper beside the bubble, centred on it, on whichever side has room. */
    private fun position() {
        val whisper = view ?: return
        val density = friday.resources.displayMetrics.density
        val gap = (GAP_DP * density).toInt()
        val bubbleWidth = bubble.width
        val bubbleHeight = bubble.height
        val bubbleOnRight = bubble.x + bubbleWidth / 2 >= friday.screenSize.x / 2

        params.x = if (bubbleOnRight) {
            (bubble.x - gap - size.x).coerceAtLeast(gap)
        } else {
            bubble.x + bubbleWidth + gap
        }
        val lowest = (friday.screenSize.y - size.y - gap).coerceAtLeast(gap)
        params.y = (bubble.y + (bubbleHeight - size.y) / 2).coerceIn(gap, lowest)

        // Grow out of the bubble, not out of the middle of the message.
        whisper.pivotX = if (bubbleOnRight) size.x.toFloat() else 0f
        whisper.pivotY = size.y / 2f
        try {
            friday.windowManager.updateViewLayout(whisper, params)
        } catch (_: Exception) {}
    }

    fun hide() {
        if (!isVisible) return
        isVisible = false
        friday.handler.removeCallbacks(dismiss)
        // The buttons go with it, so a call that is being asked about is dropped too.
        dropQuestion()
        view?.findViewById<View>(R.id.layoutWhisperCallActions)?.visibility = View.GONE
        view?.findViewById<View>(R.id.layoutWhisperMealActions)?.visibility = View.GONE
        view?.animate()
            ?.alpha(0f)
            ?.scaleX(0.96f)
            ?.scaleY(0.96f)
            ?.setDuration(180)
            ?.withEndAction {
                view?.visibility = View.GONE
                showsPrivate = false
            }
            ?.start()
    }

    private companion object {
        const val GAP_DP = 8
    }
}
