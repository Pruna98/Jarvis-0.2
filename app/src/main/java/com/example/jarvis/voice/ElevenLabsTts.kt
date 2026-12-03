
package com.example.jarvis.voice

import android.content.Context
import android.media.MediaPlayer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.example.jarvis.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

class ElevenLabsTts(
    context: Context
) {

    private val appContext = context.applicationContext

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private val apiKey = BuildConfig.ELEVENLABS_API_KEY
    private val voiceId = BuildConfig.ELEVENLABS_VOICE_ID

    @Volatile
    private var textToSpeech: TextToSpeech? = null

    @Volatile
    private var ttsReady = false

    @Volatile
    private var mediaPlayer: MediaPlayer? = null

    init {
        textToSpeech = TextToSpeech(appContext) { status ->
            ttsReady = status == TextToSpeech.SUCCESS

            if (ttsReady) {
                textToSpeech?.language = Locale("ru", "RU")
            }
        }
    }

    fun configurationStatus(): String = when {
        apiKey.isBlank() -> "ElevenLabs: ключ не задан; будет использован системный синтез речи."
        voiceId.isBlank() -> "ElevenLabs: Voice ID не задан; будет использован системный синтез речи."
        else -> "ElevenLabs: ключ и Voice ID заданы. Фактический запрос проверяется во время озвучивания; системный синтез доступен как резерв."
    }

    suspend fun speak(text: String): Boolean {
        val value = text.trim()

        if (value.isBlank()) return false

        val cloudSuccess = try {
            speakWithElevenLabs(value)
        } catch (_: Exception) {
            false
        }

        if (cloudSuccess) return true

        return speakWithAndroid(value)
    }

    private suspend fun speakWithElevenLabs(
        text: String
    ): Boolean = withContext(Dispatchers.IO) {

        if (apiKey.isBlank() || voiceId.isBlank()) {
            return@withContext false
        }

        val escapedText = org.json.JSONObject()
            .put("text", text)
            .put("model_id", "eleven_multilingual_v2")
            .put(
                "voice_settings",
                org.json.JSONObject()
                    .put("stability", 0.5)
                    .put("similarity_boost", 0.75)
            )
            .toString()

        val body = okhttp3.RequestBody.create(
            "application/json; charset=utf-8".toMediaType(),
            escapedText
        )

        val request = Request.Builder()
            .url(
                "https://api.elevenlabs.io/v1/text-to-speech/$voiceId"
            )
            .header("xi-api-key", apiKey)
            .header("Accept", "audio/mpeg")
            .post(body)
            .build()

        val audioFile = File(
            appContext.cacheDir,
            "jarvis_speech_${System.nanoTime()}.mp3"
        )

        try {
            client.newCall(request).execute().use { response ->

                if (!response.isSuccessful) {
                    return@withContext false
                }

                val responseBody = response.body
                    ?: return@withContext false

                audioFile.outputStream().use { output ->
                    responseBody.byteStream().use { input ->
                        input.copyTo(output)
                    }
                }
            }

            if (!audioFile.exists() || audioFile.length() == 0L) {
                return@withContext false
            }

            playAudioFile(audioFile)
        } catch (_: Exception) {
            false
        } finally {
            audioFile.delete()
        }
    }

    private suspend fun playAudioFile(
        file: File
    ): Boolean = suspendCancellableCoroutine { continuation ->

        val player = MediaPlayer()

        try {
            player.setDataSource(file.absolutePath)

            player.setOnPreparedListener {
                mediaPlayer = player
                player.start()
            }

            player.setOnCompletionListener {
                if (mediaPlayer === player) {
                    mediaPlayer = null
                }

                player.release()

                if (continuation.isActive) {
                    continuation.resume(true)
                }
            }

            player.setOnErrorListener { mp, _, _ ->
                if (mediaPlayer === mp) {
                    mediaPlayer = null
                }

                mp.release()

                if (continuation.isActive) {
                    continuation.resume(false)
                }

                true
            }

            continuation.invokeOnCancellation {
                if (mediaPlayer === player) {
                    mediaPlayer = null
                }

                try {
                    player.stop()
                } catch (_: Exception) {
                }

                player.release()
            }

            player.prepareAsync()
        } catch (_: Exception) {
            player.release()

            if (continuation.isActive) {
                continuation.resume(false)
            }
        }
    }

    private suspend fun speakWithAndroid(
        text: String
    ): Boolean = suspendCancellableCoroutine { continuation ->

        val engine = textToSpeech

        if (!ttsReady || engine == null) {
            continuation.resume(false)
            return@suspendCancellableCoroutine
        }

        val utteranceId = "jarvis_${System.nanoTime()}"

        engine.setOnUtteranceProgressListener(
            object : UtteranceProgressListener() {

                override fun onStart(id: String?) {
                }

                override fun onDone(id: String?) {
                    if (id == utteranceId && continuation.isActive) {
                        continuation.resume(true)
                    }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(id: String?) {
                    if (id == utteranceId && continuation.isActive) {
                        continuation.resume(false)
                    }
                }

                override fun onError(
                    id: String?,
                    errorCode: Int
                ) {
                    if (id == utteranceId && continuation.isActive) {
                        continuation.resume(false)
                    }
                }
            }
        )

        val result = engine.speak(
            text,
            TextToSpeech.QUEUE_FLUSH,
            null,
            utteranceId
        )

        if (result == TextToSpeech.ERROR && continuation.isActive) {
            continuation.resume(false)
        }

        continuation.invokeOnCancellation {
            engine.stop()
        }
    }

    fun shutdown() {
        try {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        } catch (_: Exception) {
        }

        mediaPlayer = null

        textToSpeech?.stop()
        textToSpeech?.shutdown()
        textToSpeech = null

        client.dispatcher.cancelAll()
        client.connectionPool.evictAll()
    }
}
