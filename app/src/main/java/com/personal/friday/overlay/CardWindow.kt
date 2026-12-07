package com.personal.friday.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import com.personal.friday.FridayOverlayService
import com.personal.friday.R

/** The card for typing a question and reading the answer. */
internal class CardWindow(private val friday: FridayOverlayService) {

    private val params by lazy {
        overlayParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = 80
        }
    }
    private var view: View? = null

    @Volatile
    var isVisible = false
        private set

    @SuppressLint("ClickableViewAccessibility")
    fun add() {
        view = inflateOverlay(friday, R.layout.overlay_response_card)

        view?.findViewById<ImageButton>(R.id.btnCloseCard)?.setOnClickListener {
            hide()
        }

        view?.findViewById<ImageButton>(R.id.btnTypeInApp)?.setOnClickListener {
            val etInput = view?.findViewById<EditText>(R.id.etQuickQuestion)
            val currentInput = etInput?.text?.toString()?.trim() ?: ""
            val textToInject = when {
                currentInput.isNotBlank() -> {
                    etInput?.setText("")
                    currentInput
                }
                friday.queries.lastResponse.isNotBlank() -> friday.queries.lastResponse
                else -> ""
            }

            if (textToInject.isNotBlank()) {
                hide()
                friday.queries.type(textToInject)
            } else {
                friday.ttsManager.speak("Sir, pehle question box me likhiye ya koi query puchiye.")
            }
        }

        view?.findViewById<ImageButton>(R.id.btnTtsReplay)?.setOnClickListener {
            if (friday.queries.lastResponse.isNotBlank()) {
                friday.ttsManager.speak(friday.queries.lastResponse)
            }
        }

        view?.findViewById<ImageButton>(R.id.btnQuickMic)?.setOnClickListener {
            if (androidx.core.content.ContextCompat.checkSelfPermission(friday, android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                setStatus("Sir, Mic permission missing. Grant in main screen.")
                return@setOnClickListener
            }
            setStatus("Listening to Sir… (Boliye Sir)")
            friday.listen()
        }

        val etInput = view?.findViewById<EditText>(R.id.etQuickQuestion)
        val triggerSend = {
            val text = etInput?.text?.toString()?.trim() ?: ""
            if (text.isNotBlank()) {
                hideKeyboard()
                etInput?.setText("")
                friday.queries.handle(text)
            }
        }

        view?.findViewById<ImageButton>(R.id.btnQuickSend)?.setOnClickListener {
            triggerSend()
        }

        etInput?.setOnEditorActionListener { _, actionId, event ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEND ||
                (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)) {
                triggerSend()
                true
            } else {
                false
            }
        }

        // Tap outside anywhere to dismiss card and input field
        view?.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_OUTSIDE) {
                hide()
                true
            } else {
                false
            }
        }

        updateEdith()
        updateReels()

        view?.findViewById<View>(R.id.btnToggleOverwatch)?.setOnClickListener {
            friday.edith.isEnabled = !friday.edith.isEnabled
            friday.getSharedPreferences("friday_prefs", Context.MODE_PRIVATE)
                .edit()
                .putBoolean("overwatch_enabled", friday.edith.isEnabled)
                .apply()
            updateEdith()
            val promptMsg = if (friday.edith.isEnabled) "Edith active, Sir." else "Edith paused, Sir."
            friday.ttsManager.speak(promptMsg)
        }

        view?.findViewById<View>(R.id.layoutReelBadge)?.setOnClickListener {
            android.widget.Toast.makeText(
                friday,
                "${friday.reels.count} of 10 reels this session",
                android.widget.Toast.LENGTH_SHORT
            ).show()
        }

        view?.visibility = View.GONE
        try {
            friday.windowManager.addView(view, params)
        } catch (t: Throwable) {
            Log.e("CardWindow", "Failed to add the card", t)
        }
    }

    fun remove() {
        view?.let { friday.windowManager.removeView(it) }
    }

    /** Gone at once, so it is not in the screenshot. */
    fun vanish() {
        view?.animate()?.cancel()
        view?.visibility = View.GONE
    }

    fun show() {
        friday.whisper.hide()
        isVisible = true
        updateReels()

        // Enable focus and touch handling while card is active
        params.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        try {
            friday.windowManager.updateViewLayout(view, params)
        } catch (_: Exception) {}

        view?.visibility = View.VISIBLE
        view?.alpha = 0f
        view?.translationY = 80f
        view?.animate()
            ?.alpha(1f)
            ?.translationY(0f)
            ?.setDuration(220)
            ?.setInterpolator(DecelerateInterpolator())
            ?.start()
    }

    fun hide() {
        if (!isVisible) return
        isVisible = false
        friday.speechManager.stopListening()
        friday.ttsManager.stop()
        friday.bubble.setListening(false)

        hideKeyboard()

        // Make overlay completely unfocusable immediately so system focus snaps back to the target app
        params.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        try {
            friday.windowManager.updateViewLayout(view, params)
        } catch (_: Exception) {}

        view?.animate()
            ?.alpha(0f)
            ?.translationY(80f)
            ?.setDuration(180)
            ?.withEndAction {
                view?.visibility = View.GONE
            }
            ?.start()
    }

    fun hideKeyboard() {
        val imm = friday.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(view?.windowToken, 0)
    }

    fun setStatus(text: String) {
        view?.findViewById<TextView>(R.id.tvUserQuery)?.text = text
    }

    fun showBusy(query: String, message: String) {
        setStatus("Sir: \"$query\"")
        view?.findViewById<TextView>(R.id.tvResponseContent)?.text = message
        view?.findViewById<ProgressBar>(R.id.progressBar)?.visibility = View.VISIBLE
    }

    fun showAnswer(text: String) {
        view?.findViewById<ProgressBar>(R.id.progressBar)?.visibility = View.GONE
        view?.findViewById<TextView>(R.id.tvResponseContent)?.text = text
    }

    fun updateEdith() {
        val isOn = friday.edith.isEnabled
        val color = friday.getColor(if (isOn) R.color.friday_accent else R.color.friday_text_3)
        view?.findViewById<ImageView>(R.id.ivOverwatchStatus)?.imageTintList = android.content.res.ColorStateList.valueOf(color)
        view?.findViewById<TextView>(R.id.tvOverwatchBadge)?.text = if (isOn) "Edith on" else "Edith off"
    }

    fun updateReels(isInReelApp: Boolean = false) {
        val count = friday.reels.count
        val isShown = friday.reels.isEnabled && (isInReelApp || count > 0)
        view?.findViewById<View>(R.id.layoutReelBadge)?.visibility = if (isShown) View.VISIBLE else View.GONE
        if (isShown) view?.findViewById<TextView>(R.id.tvReelCounterBadge)?.text = "$count of 10 reels"
    }
}
