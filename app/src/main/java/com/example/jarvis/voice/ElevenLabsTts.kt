package com.example.jarvis.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.Locale
import kotlin.coroutines.resume

/**
 * Локальный системный синтез речи Android.
 * Никакие аудиоданные или тексты не отправляются в ElevenLabs либо другие облачные TTS.
 */
class ElevenLabsTts(context: Context) {
    private val appContext = context.applicationContext

    @Volatile
    private var engine: TextToSpeech? = null

    @Volatile
    private var ready = false

    @Volatile
    private var initializationFailed = false

    init {
        engine = TextToSpeech(appContext) { status ->
            ready = status == TextToSpeech.SUCCESS
            initializationFailed = !ready
            if (ready) {
                // Use only an already installed offline Russian voice.
                val offlineRussianVoice = engine?.voices
                    ?.firstOrNull {
                        it.locale.language == "ru" && !it.isNetworkConnectionRequired
                    }
                if (offlineRussianVoice == null) {
                    initializationFailed = true
                    ready = false
                } else {
                    engine?.voice = offlineRussianVoice
                    val result = engine?.setLanguage(Locale("ru", "RU"))
                    if (result == TextToSpeech.LANG_MISSING_DATA ||
                        result == TextToSpeech.LANG_NOT_SUPPORTED
                    ) {
                        initializationFailed = true
                        ready = false
                    }
                }
            }
        }
    }

    fun configurationStatus(): String = when {
        ready -> "Локальный синтез речи Android готов."
        initializationFailed -> "Локальный синтез речи не готов. Проверьте установленный русский голос в настройках Android."
        else -> "Локальный синтез речи Android инициализируется."
    }

    suspend fun speak(text: String): Boolean {
        val value = text.trim()
        if (value.isBlank() || !ready) return false
        val tts = engine ?: return false

        return suspendCancellableCoroutine { continuation ->
            val utteranceId = "jarvis-${System.nanoTime()}"
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) = Unit
                override fun onDone(id: String?) {
                    if (id == utteranceId && continuation.isActive) continuation.resume(true)
                }
                @Deprecated("Deprecated in Java")
                override fun onError(id: String?) {
                    if (id == utteranceId && continuation.isActive) continuation.resume(false)
                }
                override fun onError(id: String?, errorCode: Int) {
                    if (id == utteranceId && continuation.isActive) continuation.resume(false)
                }
            })
            val result = tts.speak(value, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
            if (result == TextToSpeech.ERROR && continuation.isActive) {
                continuation.resume(false)
            }
            continuation.invokeOnCancellation { tts.stop() }
        }
    }

    fun shutdown() {
        try {
            engine?.stop()
            engine?.shutdown()
        } catch (_: Exception) {
        }
        engine = null
        ready = false
    }
}
