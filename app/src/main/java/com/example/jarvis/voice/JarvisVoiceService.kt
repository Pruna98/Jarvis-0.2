
package com.example.jarvis.voice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.Locale

class JarvisVoiceService : Service() {

    companion object {
        const val ACTION_START = "com.example.jarvis.voice.START"
        const val ACTION_STOP = "com.example.jarvis.voice.STOP"
        const val ACTION_COMMAND = "com.example.jarvis.voice.COMMAND"

        const val EXTRA_COMMAND = "command"

        private const val CHANNEL_ID = "jarvis_voice_channel"
        private const val NOTIFICATION_ID = 1001

        private const val WAKE_WORD = "джарвис"
    }

    private var speechRecognizer: SpeechRecognizer? = null
    private var isListening = false
    private var isStopping = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {

        when (intent?.action) {
            ACTION_STOP -> {
                stopVoiceService()
                return START_NOT_STICKY
            }

            ACTION_START, null -> {
                isStopping = false

                if (!hasMicrophonePermission()) {
                    stopSelf()
                    return START_NOT_STICKY
                }

                createNotificationChannel()

                val notification = createNotification()

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                    )
                } else {
                    startForeground(
                        NOTIFICATION_ID,
                        notification
                    )
                }

                initializeSpeechRecognizer()
                startListening()
            }
        }

        return START_NOT_STICKY
    }

    private fun hasMicrophonePermission(): Boolean {
        return checkSelfPermission(
            android.Manifest.permission.RECORD_AUDIO
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return

        val channel = NotificationChannel(
            CHANNEL_ID,
            "Голосовой помощник Jarvis",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Уведомление активного голосового помощника"
        }

        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(channel)
    }

    private fun createNotification(): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        return builder
            .setContentTitle("JarvisAgent")
            .setContentText("Голосовой помощник активен")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .build()
    }

    private fun initializeSpeechRecognizer() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            stopVoiceService()
            return
        }

        speechRecognizer?.destroy()

        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this)

        speechRecognizer?.setRecognitionListener(
            object : RecognitionListener {

                override fun onReadyForSpeech(params: android.os.Bundle?) {
                    isListening = true
                }

                override fun onBeginningOfSpeech() {
                }

                override fun onRmsChanged(rmsdB: Float) {
                }

                override fun onBufferReceived(buffer: ByteArray?) {
                }

                override fun onEndOfSpeech() {
                    isListening = false
                }

                override fun onError(error: Int) {
                    isListening = false

                    // Не запускаем бесконечные циклы повторного
                    // распознавания после системной ошибки.
                }

                override fun onResults(results: android.os.Bundle?) {
                    isListening = false

                    val phrases = results?.getStringArrayList(
                        SpeechRecognizer.RESULTS_RECOGNITION
                    )

                    val recognized = phrases
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()

                    processRecognizedSpeech(recognized)

                    if (!isStopping) {
                        startListening()
                    }
                }

                override fun onPartialResults(
                    partialResults: android.os.Bundle?
                ) {
                }

                override fun onEvent(
                    eventType: Int,
                    params: android.os.Bundle?
                ) {
                }
            }
        )
    }

    private fun startListening() {
        if (isStopping || isListening) return

        val recognizer = speechRecognizer ?: return

        if (!hasMicrophonePermission()) {
            stopVoiceService()
            return
        }

        val intent = Intent(
            RecognizerIntent.ACTION_RECOGNIZE_SPEECH
        ).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )

            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE,
                Locale("ru", "RU").toLanguageTag()
            )

            putExtra(
                RecognizerIntent.EXTRA_MAX_RESULTS,
                3
            )

            putExtra(
                RecognizerIntent.EXTRA_PARTIAL_RESULTS,
                false
            )
        }

        try {
            recognizer.startListening(intent)
            isListening = true
        } catch (_: Exception) {
            isListening = false
        }
    }

    private fun processRecognizedSpeech(
        recognizedText: String
    ) {
        val normalized = recognizedText
            .lowercase(Locale("ru", "RU"))
            .trim()

        if (!normalized.startsWith(WAKE_WORD)) return

        val command = normalized
            .removePrefix(WAKE_WORD)
            .trim()
            .trimStart(',', '.', '!', '?', ':')

        if (command.isBlank()) return

        val broadcast = Intent(ACTION_COMMAND).apply {
            setPackage(packageName)
            putExtra(EXTRA_COMMAND, command)
        }

        sendBroadcast(broadcast)
    }

    private fun stopVoiceService() {
        isStopping = true
        isListening = false

        speechRecognizer?.cancel()
        speechRecognizer?.destroy()
        speechRecognizer = null

        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        isStopping = true

        speechRecognizer?.cancel()
        speechRecognizer?.destroy()
        speechRecognizer = null

        super.onDestroy()
    }
}
