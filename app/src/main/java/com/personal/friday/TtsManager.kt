package com.personal.friday

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import java.util.Locale

class TtsManager(context: Context) {
    private var tts: TextToSpeech? = null
    private var isInitialized = false
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("friday_prefs", Context.MODE_PRIVATE)
    private val mainHandler = Handler(Looper.getMainLooper())

    var onSpeakingListener: ((Boolean) -> Unit)? = null
    var onReadyListener: (() -> Unit)? = null

    /** Friday stays silent while this is true; her words still show on screen. */
    var isMuted: () -> Boolean = { false }

    val isSpeaking: Boolean
        get() = tts?.isSpeaking == true

    init {
        // Explicitly initialize with Google Speech Services (Google TTS) for natural human voice
        tts = TextToSpeech(appContext, { status ->
            if (status == TextToSpeech.SUCCESS) {
                configureVoice()
                setupUtteranceListener()
                isInitialized = true
                onReadyListener?.invoke()
            } else {
                Log.w("TtsManager", "Google TTS engine failed to initialize, retrying default engine...")
                fallbackInit()
            }
        }, "com.google.android.tts")
    }

    private fun fallbackInit() {
        tts = TextToSpeech(appContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                configureVoice()
                setupUtteranceListener()
                isInitialized = true
                onReadyListener?.invoke()
            }
        }
    }

    private fun setupUtteranceListener() {
        try {
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    mainHandler.post { onSpeakingListener?.invoke(true) }
                }

                override fun onDone(utteranceId: String?) {
                    mainHandler.post { onSpeakingListener?.invoke(false) }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    mainHandler.post { onSpeakingListener?.invoke(false) }
                }

                override fun onError(utteranceId: String?, errorCode: Int) {
                    mainHandler.post { onSpeakingListener?.invoke(false) }
                }
            })
        } catch (e: Exception) {
            Log.e("TtsManager", "Error setting UtteranceProgressListener", e)
        }
    }

    private fun configureVoice() {
        val engine = tts ?: return
        try {
            val saved = prefs.getString(PREF_VOICE, null)
            val voice = voices().let { all -> all.find { it.name == saved } ?: all.firstOrNull() }
            if (voice != null) engine.voice = voice else engine.language = Locale("hi", "IN")
            // Close to the calm recorded voice.
            engine.setPitch(1.0f)
            engine.setSpeechRate(0.97f)
        } catch (e: Exception) {
            Log.e("TtsManager", "Error configuring voice", e)
            engine.language = Locale.ENGLISH
        }
        // The engine plays the recording whenever it is asked for exactly this line.
        VoiceLines.find(appContext).forEach { (line, recording) -> engine.addSpeech(line, appContext.packageName, recording) }
    }

    /**
     * Indian voices that are on this phone, best first. Voices that need the network are left out,
     * because what Friday reads aloud can be private.
     */
    fun voices(): List<Voice> = try {
        tts?.voices.orEmpty()
            .filter { it.locale.country.equals("IN", ignoreCase = true) && it.locale.language in setOf("hi", "en") }
            .filter { !it.isNetworkConnectionRequired && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty() }
            .sortedWith(
                compareBy<Voice> { voice -> FEMALE.none { it in voice.name.lowercase(Locale.ROOT) } }
                    .thenBy { it.locale.language != "hi" }.thenByDescending { it.quality }.thenBy { it.name }
            )
    } catch (e: Exception) {
        emptyList()
    }

    fun currentVoice(): String? = tts?.voice?.name

    fun chooseVoice(name: String) {
        prefs.edit().putString(PREF_VOICE, name).apply()
        configureVoice()
    }

    fun speak(text: String, queueMode: Int = TextToSpeech.QUEUE_FLUSH) {
        if (!isInitialized || tts == null) return

        // Clean out markdown, URLs, and code blocks for smooth conversational vocal delivery
        val cleanText = cleanForSpeech(text)
        if (cleanText.isBlank()) return
        if (isMuted()) {
            // As if she had finished, so that a question still opens the microphone.
            mainHandler.post { onSpeakingListener?.invoke(false) }
            return
        }

        tts?.speak(cleanText, queueMode, null, "FridayVoiceID")
    }

    private fun cleanForSpeech(raw: String): String {
        return raw
            // Remove code blocks
            .replace(Regex("```[\\s\\S]*?```"), "Code check karein Sir.")
            // Phonetic pronunciation normalization: ensure F.R.I.D.A.Y. is always spoken as the whole word "Friday", never spelled letter-by-letter
            .replace(Regex("""[Ff]\.[Rr]\.[Ii]\.[Dd]\.[Aa]\.[Yy]\.?"""), "Friday")
            .replace(Regex("""\bF\.R\.I\.D\.A\.Y\b""", RegexOption.IGNORE_CASE), "Friday")
            .replace(Regex("""\bFRIDAY\b"""), "Friday")
            // Remove inline code ticks
            .replace(Regex("`([^`]+)`"), "$1")
            // Remove markdown links [text](url) -> text
            .replace(Regex("\\[(.*?)\\]\\(.*?\\)"), "$1")
            // Remove formatting symbols: *, #, _, ~, >, -
            .replace(Regex("[*#_~>]"), "")
            .replace(Regex("^[-•]\\s*", RegexOption.MULTILINE), "")
            // Normalize spaces
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    fun stop() {
        tts?.stop()
        mainHandler.post { onSpeakingListener?.invoke(false) }
    }

    fun release() {
        tts?.stop()
        tts?.shutdown()
        tts = null
        isInitialized = false
        mainHandler.post { onSpeakingListener?.invoke(false) }
    }

    private companion object {
        const val PREF_VOICE = "tts_voice"

        /** How Google names its female Indian voices. */
        val FEMALE = listOf("-hia-", "-hic-", "-ena-", "-enc-", "female")
    }
}
