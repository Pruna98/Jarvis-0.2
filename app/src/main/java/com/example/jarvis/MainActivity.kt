
package com.example.jarvis

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.example.jarvis.core.PendingJarvisAction
import com.example.jarvis.voice.JarvisVoiceService
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private lateinit var jarvis: JarvisApplication

    private val chatMessages = mutableStateListOf<ChatMessage>()

    private var inputText by mutableStateOf("")
    private var isBusy by mutableStateOf(false)
    private var voiceRunning by mutableStateOf(false)
    private var pendingPlan by mutableStateOf<List<PendingJarvisAction>>(emptyList())

    private val microphonePermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                startVoiceService()
            } else {
                chatMessages.add(
                    ChatMessage(
                        role = "Джарвис",
                        content = "Для голосового управления необходимо разрешить доступ к микрофону."
                    )
                )
            }
        }

    private val voiceCommandReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != JarvisVoiceService.ACTION_COMMAND) {
                return
            }

            val command = intent.getStringExtra(JarvisVoiceService.EXTRA_COMMAND)
                ?.trim()
                .orEmpty()

            if (command.isNotBlank()) {
                lifecycleScope.launch {
                    processMessage(command)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        jarvis = application as JarvisApplication

        setContent {
            MaterialTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp)
                    ) {
                        Text(
                            text = "JarvisAgent",
                            style = MaterialTheme.typography.headlineMedium
                        )

                        Spacer(modifier = Modifier.height(12.dp))

                        Text(
                            text = if (voiceRunning) {
                                "Голосовой сервис активен"
                            } else {
                                "Голосовой сервис остановлен"
                            },
                            style = MaterialTheme.typography.bodyMedium
                        )

                        Spacer(modifier = Modifier.height(12.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = {
                                    if (voiceRunning) {
                                        stopVoiceService()
                                    } else {
                                        requestMicrophoneAndStart()
                                    }
                                },
                                enabled = !isBusy
                            ) {
                                Text(
                                    if (voiceRunning) {
                                        "Остановить голос"
                                    } else {
                                        "Включить голос"
                                    }
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        LazyColumn(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(chatMessages) { message ->
                                Column {
                                    Text(
                                        text = message.role,
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                    Text(
                                        text = message.content,
                                        style = MaterialTheme.typography.bodyLarge
                                    )
                                }
                            }
                        }

                        if (isBusy) {
                            Text("Джарвис обрабатывает запрос…")
                            Spacer(modifier = Modifier.height(8.dp))
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            BasicTextField(
                                value = inputText,
                                onValueChange = { inputText = it },
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(12.dp),
                                enabled = !isBusy,
                                decorationBox = { innerTextField ->
                                    if (inputText.isEmpty()) {
                                        Text("Введите команду…")
                                    }
                                    innerTextField()
                                }
                            )

                            Button(
                                onClick = {
                                    val message = inputText.trim()
                                    if (message.isNotBlank()) {
                                        inputText = ""
                                        lifecycleScope.launch {
                                            processMessage(message)
                                        }
                                    }
                                },
                                enabled = !isBusy && inputText.isNotBlank()
                            ) {
                                Text("Отправить")
                            }
                        }
                    }

                    if (pendingPlan.isNotEmpty()) {
                        AlertDialog(
                            onDismissRequest = {
                                pendingPlan = emptyList()
                            },
                            title = {
                                Text("Подтверждение сценария")
                            },
                            text = {
                                Text(pendingPlan.mapIndexed { index, item -> "${index + 1}. ${item.description}" }.joinToString("\n"))
                            },
                            confirmButton = {
                                TextButton(
                                    onClick = {
                                        val approvedPlan = pendingPlan
                                        pendingPlan = emptyList()
                                        lifecycleScope.launch {
                                            executePlan(approvedPlan)
                                        }
                                    }
                                ) {
                                    Text("Подтвердить")
                                }
                            },
                            dismissButton = {
                                TextButton(
                                    onClick = {
                                        pendingPlan = emptyList()
                                        chatMessages.add(
                                            ChatMessage(
                                                role = "Джарвис",
                                                content = "Действие отменено."
                                            )
                                        )
                                    }
                                ) {
                                    Text("Отмена")
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()

        val filter = IntentFilter(JarvisVoiceService.ACTION_COMMAND)

        ContextCompat.registerReceiver(
            this,
            voiceCommandReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    override fun onStop() {
        try {
            unregisterReceiver(voiceCommandReceiver)
        } catch (_: IllegalArgumentException) {
        }

        super.onStop()
    }

    private fun requestMicrophoneAndStart() {
        val permissionGranted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (permissionGranted) {
            startVoiceService()
        } else {
            microphonePermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun startVoiceService() {
        val intent = Intent(this, JarvisVoiceService::class.java).apply {
            action = JarvisVoiceService.ACTION_START
        }

        try {
            ContextCompat.startForegroundService(this, intent)
            voiceRunning = true
        } catch (exception: Exception) {
            voiceRunning = false
            chatMessages.add(
                ChatMessage(
                    role = "Джарвис",
                    content = "Не удалось запустить голосовой сервис: ${exception.message ?: "неизвестная ошибка"}"
                )
            )
        }
    }

    private fun stopVoiceService() {
        val intent = Intent(this, JarvisVoiceService::class.java).apply {
            action = JarvisVoiceService.ACTION_STOP
        }

        try {
            startService(intent)
        } catch (_: Exception) {
        }

        voiceRunning = false
    }

    private suspend fun processMessage(message: String) {
        if (isBusy) return

        isBusy = true
        chatMessages.add(ChatMessage("Вы", message))

        try {
            val response = jarvis.engine.handleUserMessage(message)

            if (response.message.isNotBlank()) {
                chatMessages.add(ChatMessage("Джарвис", response.message))
                // Голосовой ответ: ElevenLabs с системным Android TTS как резервом.
                jarvis.tts.speak(response.message)
            }

            if (response.pendingActions.isNotEmpty()) {
                pendingPlan = response.pendingActions
            }
        } catch (exception: Exception) {
            chatMessages.add(
                ChatMessage(
                    role = "Джарвис",
                    content = "Ошибка обработки команды: ${exception.message ?: "неизвестная ошибка"}"
                )
            )
        } finally {
            isBusy = false
        }
    }

    private suspend fun executePlan(actions: List<PendingJarvisAction>) {
        if (actions.isEmpty()) return
        isBusy = true
        try {
            for ((index, pending) in actions.withIndex()) {
                chatMessages.add(ChatMessage("Джарвис", "Выполняю шаг ${index + 1} из ${actions.size}: ${pending.description}"))
                val result = jarvis.engine.executeApprovedAction(pending.action)
                chatMessages.add(ChatMessage("Джарвис", result))
                val failed = result.contains("не удалось", ignoreCase = true) ||
                    result.contains("не разрешён", ignoreCase = true) ||
                    result.contains("не запущена", ignoreCase = true) ||
                    result.contains("не установлено", ignoreCase = true)
                if (failed) {
                    chatMessages.add(ChatMessage("Джарвис", "Остановил сценарий на безопасной точке: предыдущий шаг не подтвердился."))
                    break
                }
            }
            chatMessages.add(ChatMessage("Джарвис", "Пожалуйста, проверьте конечный результат и оцените сценарий командой «Оценка 1–5»."))
        } catch (exception: Exception) {
            chatMessages.add(ChatMessage("Джарвис", "Сценарий остановлен из-за ошибки: ${exception.message ?: "неизвестная ошибка"}"))
        } finally {
            isBusy = false
        }
    }
}

private data class ChatMessage(
    val role: String,
    val content: String
)
