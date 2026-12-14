package com.example.jarvis.voice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.example.jarvis.JarvisApplication
import com.example.jarvis.archive.JarvisDayNightStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.min

internal fun extractCommandAfterWakeWord(recognizedText: String): String? {
    val wakeWord = Regex("(?<![\\p{L}\\p{N}])джарвис(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)
    val match = wakeWord.find(recognizedText) ?: return null
    val before = recognizedText.substring(0, match.range.first).trim()
    val after = recognizedText.substring(match.range.last + 1).trim()
    val punctuation = charArrayOf(',', '.', '!', '?', ':', ';', '—', '-')
    val command = when {
        before.isBlank() -> after.trimStart(*punctuation).trim()
        after.isBlank() -> before.trimEnd(*punctuation).trim()
        else -> before.trimEnd(*punctuation).trim() + " " + after.trimStart(*punctuation).trim()
    }.replace(Regex("\\s+"), " ")
        .trim()
        .lowercase(Locale.ROOT)
        .trim(*punctuation)
        .trim()
    return command.takeIf { it.isNotBlank() }
}

class JarvisVoiceService : Service() {

    companion object {
        const val ACTION_START = "com.example.jarvis.voice.START"
        const val ACTION_STOP = "com.example.jarvis.voice.STOP"
        const val ACTION_RESPONSE = "com.example.jarvis.voice.RESPONSE"
        const val ACTION_OPEN_ARCHIVE = "com.example.jarvis.voice.OPEN_ARCHIVE"
        const val ACTION_MODE_CHANGED = "com.example.jarvis.voice.MODE_CHANGED"
        const val ACTION_STOPPED = "com.example.jarvis.voice.STOPPED"
        const val EXTRA_RESPONSE = "response"
        private const val CHANNEL_ID = "jarvis_voice_channel"
        private const val NOTIFICATION_ID = 1001
        private const val WAKE_WORD = "джарвис"
        private const val RETRY_BASE_MS = 900L
        private const val RETRY_MAX_MS = 12_000L
    }

    private val handler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var speechRecognizer: SpeechRecognizer? = null
    private var isListening = false
    private var isStopping = false
    private var retryAttempt = 0
    private var isProcessingCommand = false

    private val restartRunnable = Runnable {
        if (!isStopping && !isProcessingCommand) startListening()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopVoiceService()
                return START_NOT_STICKY
            }
            ACTION_START, null -> {
                if (isStopping || speechRecognizer == null) {
                    isStopping = false
                    retryAttempt = 0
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
                        startForeground(NOTIFICATION_ID, notification)
                    }
                    initializeSpeechRecognizer()
                    startListening()
                }
            }
        }
        // Let Android recreate an explicitly started foreground listener after process reclaim.
        // A recreated service receives a null Intent and re-enters the ACTION_START branch.
        return if (intent?.action == ACTION_START || intent == null) START_STICKY else START_NOT_STICKY
    }

    private fun hasMicrophonePermission(): Boolean =
        checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            CHANNEL_ID, "Голосовой помощник Джарвис", NotificationManager.IMPORTANCE_LOW
        ).apply { description = "Уведомление активного голосового помощника" }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun createNotification(): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val mode = JarvisDayNightStore(this).getMode()
        return builder.setContentTitle("Джарвис · $mode")
            .setContentText("Микрофон включён · ожидание обращения «Джарвис»")
            .setSmallIcon(com.example.jarvis.R.drawable.ic_jarvis_stat)
            .setOngoing(true)
            .build()
    }

    private fun initializeSpeechRecognizer() {
        // Fail closed: never fall back to a cloud speech recognizer.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            !SpeechRecognizer.isOnDeviceRecognitionAvailable(this)
        ) {
            publishResponse("Локальное распознавание речи недоступно. Облачное распознавание отключено ради конфиденциальности.")
            stopVoiceService()
            return
        }
        speechRecognizer?.destroy()
        speechRecognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(this)
        speechRecognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: android.os.Bundle?) { isListening = true }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { isListening = false }
            override fun onError(error: Int) {
                isListening = false
                scheduleRestart()
            }
            override fun onResults(results: android.os.Bundle?) {
                isListening = false
                val recognized = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()?.trim().orEmpty()
                processRecognizedSpeech(recognized)
            }
            override fun onPartialResults(partialResults: android.os.Bundle?) {}
            override fun onEvent(eventType: Int, params: android.os.Bundle?) {}
        })
    }

    private fun scheduleRestart(delay: Long? = null) {
        if (isStopping || isProcessingCommand) return
        handler.removeCallbacks(restartRunnable)
        val backoff = delay ?: min(
            RETRY_BASE_MS * (1L shl retryAttempt.coerceAtMost(4)), RETRY_MAX_MS
        )
        retryAttempt = (retryAttempt + 1).coerceAtMost(5)
        handler.postDelayed(restartRunnable, backoff)
    }

    private fun startListening() {
        if (isStopping || isListening || isProcessingCommand) return
        val recognizer = speechRecognizer ?: return
        if (!hasMicrophonePermission()) {
            stopVoiceService()
            return
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale("ru", "RU").toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
        }
        try {
            recognizer.startListening(intent)
            isListening = true
        } catch (_: Exception) {
            isListening = false
            scheduleRestart()
        }
    }

    private fun processRecognizedSpeech(recognizedText: String) {
        val command = extractCommandAfterWakeWord(recognizedText)
        if (command == null) {
            scheduleRestart(RETRY_BASE_MS)
            return
        }
        processCommandInService(command)
    }

    private fun processCommandInService(command: String) {
        if (isProcessingCommand) return
        isProcessingCommand = true
        handler.removeCallbacks(restartRunnable)
        serviceScope.launch {
            var answer = ""
            try {
                val app = application as JarvisApplication
                if (isArchiveCommand(command)) {
                    sendBroadcast(Intent(ACTION_OPEN_ARCHIVE).setPackage(packageName))
                    answer = "Открываю архив."
                    publishResponse(answer)
                    app.tts.speak(answer)
                    return@launch
                }
                if (isSleepCommand(command)) {
                    JarvisDayNightStore(this@JarvisVoiceService).setMode("Ночь")
                    app.repository.addArchiveEntry(
                        category = "NIGHT",
                        title = "Начало ночного режима",
                        content = "Пользовательская команда: «Джарвис, я спать». Ночной анализ может быть запущен отдельным модулем.",
                        important = true
                    )
                    sendBroadcast(Intent(ACTION_MODE_CHANGED).setPackage(packageName))
                    app.startNightArchiveAnalysis()
                    answer = "Ночной режим включён. Запускаю пакетный анализ локального архива."
                    publishResponse(answer)
                    app.tts.speak(answer)
                    return@launch
                }
                val result = app.engine.handleVoiceMessage(command)
                answer = result.message
                val automatic = result.pendingActions.filter { app.engine.isPreapprovedSafeAction(it.action) }
                val needsConfirmation = result.pendingActions - automatic.toSet()
                automatic.forEach { action ->
                    val actionResult = app.engine.executeApprovedAction(action.action, action.originatingTaskId, action.id)
                    answer += "\n\n" + actionResult
                }
                if (needsConfirmation.isNotEmpty()) {
                    answer += "\n\nОстались действия, требующие подтверждения. Откройте приложение, чтобы просмотреть и подтвердить их."
                }
                publishResponse(answer)
                if (answer.isNotBlank()) app.tts.speak(answer)
            } catch (error: Exception) {
                answer = "Не удалось обработать голосовую команду: ${error.message ?: "ошибка"}"
                publishResponse(answer)
            } finally {
                isProcessingCommand = false
                retryAttempt = 0
                scheduleRestart(RETRY_BASE_MS)
            }
        }
    }

    private fun isSleepCommand(command: String): Boolean {
        val text = command.trim().lowercase(Locale.ROOT).replace(Regex("[.!?,]+$"), "")
        return text == "я спать" || text == "я пошёл спать" || text == "я пошла спать" ||
            text == "пора спать" || text == "отправляюсь спать"
    }

    private fun isArchiveCommand(command: String): Boolean = command.trim().lowercase(Locale.ROOT).let { text ->
        listOf("открой архив", "покажи архив", "перейти в архив", "архив дня", "архив ночи", "архив звонков")
            .any { text == it || text.startsWith("$it ") }
    }

    private fun publishResponse(text: String) {
        sendBroadcast(Intent(ACTION_RESPONSE).apply {
            setPackage(packageName)
            putExtra(EXTRA_RESPONSE, text)
        })
    }

    private fun stopVoiceService() {
        if (isStopping) return
        isStopping = true
        isListening = false
        handler.removeCallbacksAndMessages(null)
        speechRecognizer?.cancel()
        speechRecognizer?.destroy()
        speechRecognizer = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        sendBroadcast(Intent(ACTION_STOPPED).apply {
            setPackage(packageName)
        })
        stopSelf()
    }

    override fun onDestroy() {
        isStopping = true
        handler.removeCallbacksAndMessages(null)
        speechRecognizer?.cancel()
        speechRecognizer?.destroy()
        speechRecognizer = null
        serviceScope.cancel()
        super.onDestroy()
    }
}
