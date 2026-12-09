package com.example.jarvis

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.net.Uri
import android.os.Environment
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.example.jarvis.core.PendingJarvisAction
import com.example.jarvis.ai.ModelSettingsStore
import androidx.compose.ui.platform.LocalContext
import com.example.jarvis.voice.JarvisVoiceService
import com.example.jarvis.device.DeviceStateMonitor
import com.example.jarvis.archive.CallLogArchiveSync
import com.example.jarvis.ai.GemmaModelStore
import com.example.jarvis.ai.GemmaBenchmarkRunner
import com.example.jarvis.ai.GemmaVariant
import com.example.jarvis.ai.CloudModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import com.google.android.filament.Engine
import io.github.sceneview.loaders.ModelLoader
import io.github.sceneview.rememberEngine
import io.github.sceneview.rememberModelLoader

private val Night = Color(0xFF03090D)
private val Panel = Color(0xCC071820)
private val Cyan = Color(0xFF55E6F2)
private val Muted = Color(0xFF8BAAB3)

class MainActivity : ComponentActivity() {
    private lateinit var jarvis: JarvisApplication
    private val chatMessages = mutableStateListOf<ChatMessage>()
    private var inputText by mutableStateOf("")
    private var isBusy by mutableStateOf(false)
    private var voiceRunning by mutableStateOf(false)
    private var archiveVisible by mutableStateOf(false)
    private var pendingPlan by mutableStateOf<List<PendingJarvisAction>>(emptyList())
    private var setupVisible by mutableStateOf(false)
    private var micGranted by mutableStateOf(false)
    private var notificationsGranted by mutableStateOf(true)
    private var accessibilityGranted by mutableStateOf(false)
    private var accessibilitySetupStep by mutableIntStateOf(0)
    private var diagnosticsText by mutableStateOf("Диагностика ещё не запускалась.")
    private var diagnosticsRunning by mutableStateOf(false)
    private var startupVoiceCheckDone = false
    private var callLogSyncRunning = false
    private val voicePreferences by lazy { getSharedPreferences("jarvis_voice_preferences", MODE_PRIVATE) }

    private val microphonePermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            micGranted = granted
            auditPermissionResult(Manifest.permission.RECORD_AUDIO, granted)
            if (granted) startVoiceService()
            setupVisible = !micGranted || !accessibilityGranted || !notificationsGranted
        }

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            notificationsGranted = granted
            auditPermissionResult(Manifest.permission.POST_NOTIFICATIONS, granted)
            setupVisible = !micGranted || !accessibilityGranted || !notificationsGranted
        }

    private val extendedPermissionsLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            results.forEach { (permission, granted) -> auditPermissionResult(permission, granted) }
            refreshReadiness()
            syncCallLogArchive()
            val denied = results.filterValues { granted -> !granted }.keys
            if (denied.isNotEmpty()) {
                chatMessages.add(ChatMessage("Джарвис", "Некоторые дополнительные разрешения не выданы: " +
                    denied.joinToString { permission -> permission.substringAfterLast('.') } +
                    ". Основной интерфейс остаётся доступен; соответствующие функции будут ограничены."))
            } else {
                chatMessages.add(ChatMessage("Джарвис", "Дополнительные разрешения получены."))
            }
        }

    private val voiceResponseReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == JarvisVoiceService.ACTION_OPEN_ARCHIVE) {
                archiveVisible = true
                return
            }
            if (intent?.action == JarvisVoiceService.ACTION_STOPPED) {
                voiceRunning = false
                voicePreferences.edit().putBoolean("enabled", false).apply()
                chatMessages.add(ChatMessage("Джарвис", "Голосовой режим остановлен. Для повторного запуска потребуется ваше действие."))
                return
            }
            if (intent?.action == JarvisVoiceService.ACTION_MODE_CHANGED) {
                val mode = com.example.jarvis.archive.JarvisDayNightStore(this@MainActivity).getMode()
                chatMessages.add(ChatMessage("Джарвис", "Текущий режим: $mode."))
                return
            }
            if (intent?.action != JarvisVoiceService.ACTION_RESPONSE) return
            val response = intent.getStringExtra(JarvisVoiceService.EXTRA_RESPONSE).orEmpty()
            if (response.isNotBlank()) {
                chatMessages.add(ChatMessage("Джарвис", response))
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        jarvis = application as JarvisApplication
        refreshReadiness()
        setupVisible = !micGranted || !accessibilityGranted || !notificationsGranted
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                background = Night, surface = Panel, primary = Cyan,
                onBackground = Color(0xFFE7F8FA), onSurface = Color(0xFFE7F8FA)
            )) {
                JarvisDashboard(
                    messages = chatMessages,
                    input = inputText,
                    onInputChange = { inputText = it },
                    busy = isBusy,
                    voiceRunning = voiceRunning,
                    micGranted = micGranted,
                    notificationsGranted = notificationsGranted,
                    accessibilityGranted = accessibilityGranted,
                    setupVisible = setupVisible,
                    onSetupDismiss = { setupVisible = false },
                    onRequestMic = { requestMicrophoneAndStart() },
                    onRequestNotifications = { requestNotificationPermission() },
                    onOpenAccessibility = { openAccessibilitySettings() },
                    accessibilitySetupStep = accessibilitySetupStep,
                    onRequestExtendedPermissions = { requestExtendedPermissions() },
                    onRequestAllFiles = { openAllFilesAccessSettings() },
                    onRefresh = { refreshReadiness() },
                    diagnosticsText = diagnosticsText,
                    diagnosticsRunning = diagnosticsRunning,
                    onRunDiagnostics = { runDiagnostics() },
                    onVoiceToggle = {
                        if (voiceRunning) stopVoiceService() else requestMicrophoneAndStart()
                    },
                    onSend = { sendCurrentMessage() },
                    onRate = { score -> sendMessage("Оценка $score") },
                    modelPerformance = jarvis.llmClient.performanceSummary(),
                    archiveVisible = archiveVisible,
                    onArchiveDismiss = { archiveVisible = false },
                    onOpenArchive = { archiveVisible = true }
                )
                if (pendingPlan.isNotEmpty()) {
                    AlertDialog(
                        onDismissRequest = {
                            val rejectedCount = pendingPlan.size
                            val originatingTaskId = pendingPlan.firstOrNull()?.originatingTaskId
                            pendingPlan = emptyList()
                            lifecycleScope.launch {
                                jarvis.repository.recordAuditEvent(
                                    taskId = originatingTaskId ?: "plan-declined-${System.currentTimeMillis()}",
                                    eventType = "ACTION_PLAN_DECLINED",
                                    actor = "User",
                                    detail = "Пользователь отклонил план. Число действий: $rejectedCount",
                                    success = false
                                )
                            }
                        },
                        title = { Text("Подтверждение сценария") },
                        text = { Text(pendingPlan.mapIndexed { i, a -> "${i + 1}. ${a.description}" }.joinToString("\n")) },
                        confirmButton = {
                            TextButton(onClick = {
                                val approved = pendingPlan
                                val originatingTaskId = approved.firstOrNull()?.originatingTaskId
                                pendingPlan = emptyList()
                                lifecycleScope.launch {
                                    jarvis.repository.recordAuditEvent(
                                        taskId = originatingTaskId ?: "plan-approved-${System.currentTimeMillis()}",
                                        eventType = "ACTION_PLAN_APPROVED",
                                        actor = "User",
                                        detail = "Пользователь подтвердил план. Число действий: ${approved.size}",
                                        success = true
                                    )
                                    executePlan(approved)
                                }
                            }) { Text("Подтвердить") }
                        },
                        dismissButton = {
                            TextButton(onClick = {
                                val rejectedCount = pendingPlan.size
                                val originatingTaskId = pendingPlan.firstOrNull()?.originatingTaskId
                                pendingPlan = emptyList()
                                lifecycleScope.launch {
                                    jarvis.repository.recordAuditEvent(
                                        taskId = originatingTaskId ?: "plan-declined-${System.currentTimeMillis()}",
                                        eventType = "ACTION_PLAN_DECLINED",
                                        actor = "User",
                                        detail = "Пользователь отменил план. Число действий: $rejectedCount",
                                        success = false
                                    )
                                }
                            }) { Text("Отмена") }
                        }
                    )
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        refreshReadiness()
        syncCallLogArchive()
        val voiceFilter = IntentFilter().apply {
            addAction(JarvisVoiceService.ACTION_RESPONSE)
            addAction(JarvisVoiceService.ACTION_OPEN_ARCHIVE)
            addAction(JarvisVoiceService.ACTION_MODE_CHANGED)
            addAction(JarvisVoiceService.ACTION_STOPPED)
        }
        ContextCompat.registerReceiver(
            this, voiceResponseReceiver, voiceFilter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    override fun onResume() {
        super.onResume()
        refreshReadiness()
        auditSpecialAccessState()
        if (!startupVoiceCheckDone) {
            startupVoiceCheckDone = true
            if (micGranted && voicePreferences.getBoolean("enabled", false) && !voiceRunning) startVoiceService()
        }
        setupVisible = !micGranted || !accessibilityGranted || !notificationsGranted
    }

    override fun onStop() {
        try { unregisterReceiver(voiceResponseReceiver) } catch (_: IllegalArgumentException) {}
        super.onStop()
    }

    private fun runDiagnostics() {
        if (diagnosticsRunning) return
        lifecycleScope.launch {
            diagnosticsRunning = true
            val results = mutableListOf<String>()
            try {
                refreshReadiness()
                results += "Микрофон: ${if (micGranted) "OK — разрешение выдано" else "ОШИБКА — нет разрешения"}"
                results += "Распознавание речи: ${if (android.speech.SpeechRecognizer.isRecognitionAvailable(this@MainActivity)) "доступно" else "ОШИБКА — сервис распознавания не найден"}"
                results += "Уведомления: ${if (notificationsGranted) "OK" else "нет разрешения"}"
                results += "Accessibility: ${if (accessibilityGranted) "OK — служба включена" else "ОШИБКА — служба выключена"}"
                results += "LLM config:\n${jarvis.llmClient.configurationStatus()}"
                results += "Gemma E2B: ${jarvis.localModel.diagnosticStatus(GemmaVariant.E2B)}"
                results += "Gemma E4B: ${jarvis.localModel.diagnosticStatus(GemmaVariant.E4B)}"
                results += "Голосовой маршрут: только локальная Gemma; облачные модели отключены по политике конфиденциальности."
                results += "Cloud API test: ${jarvis.llmClient.testConnection()}"
                val marker = "JARVIS_DIAGNOSTIC_${System.currentTimeMillis()}"
                jarvis.repository.rememberInteraction("diagnostic", marker)
                val found = jarvis.repository.getRecentInteractions(50).any { it.content == marker }
                results += "Room: ${if (found) "OK — запись и чтение подтверждены" else "ОШИБКА — запись не найдена"}"
                results += "Локальный синтез речи: ${jarvis.tts.configurationStatus()}"
                diagnosticsText = results.joinToString("\n\n")
                jarvis.repository.rememberInteraction("diagnostic", diagnosticsText)
            } catch (error: Exception) {
                results += "Ошибка тестера: ${error.message ?: error.javaClass.simpleName}"
                diagnosticsText = results.joinToString("\n")
            } finally {
                diagnosticsRunning = false
            }
        }
    }

    private fun syncCallLogArchive() {
        if (callLogSyncRunning ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED
        ) return
        callLogSyncRunning = true
        lifecycleScope.launch {
            try {
                val imported = CallLogArchiveSync(this@MainActivity, jarvis.repository).sync()
                if (imported > 0) {
                    jarvis.repository.recordAuditEvent(
                        taskId = "call-log-sync-${System.currentTimeMillis()}",
                        eventType = "CALL_LOG_ARCHIVE_SYNC_COMPLETED",
                        actor = "Jarvis",
                        detail = "В локальный архив добавлено записей: $imported. Содержимое звонков в журнал не записывается.",
                        success = true
                    )
                    chatMessages.add(ChatMessage("Джарвис", "В локальный архив звонков добавлено записей: $imported."))
                }
            } catch (error: Exception) {
                chatMessages.add(ChatMessage("Джарвис", "Не удалось обновить архив звонков: ${error.message ?: error.javaClass.simpleName}"))
                runCatching {
                    jarvis.repository.recordAuditEvent(
                        taskId = "call-log-sync-error-${System.currentTimeMillis()}",
                        eventType = "CALL_LOG_SYNC_FAILED",
                        actor = "Jarvis",
                        detail = error.message ?: error.javaClass.simpleName,
                        success = false
                    )
                }
            } finally {
                callLogSyncRunning = false
            }
        }
    }

    private fun auditPermissionResult(permission: String, granted: Boolean) {
        lifecycleScope.launch {
            runCatching {
                jarvis.repository.recordAuditEvent(
                    taskId = "permission-${System.currentTimeMillis()}",
                    eventType = "permission_result",
                    actor = "Android",
                    detail = "${permission.substringAfterLast('.')} = ${if (granted) "granted" else "denied"}",
                    success = granted
                )
            }
        }
    }

    private fun auditSpecialAccessState() {
        val states = linkedMapOf(
            "accessibility_service" to accessibilityGranted
        )
        if (Build.VERSION.SDK_INT >= 30) {
            states["all_files_access"] = Environment.isExternalStorageManager()
        }

        val preferences = getSharedPreferences("jarvis_permission_audit", MODE_PRIVATE)
        val editor = preferences.edit()
        val changed = mutableListOf<Pair<String, Boolean>>()
        states.forEach { (key, enabled) ->
            if (preferences.contains(key)) {
                val previous = preferences.getBoolean(key, false)
                if (previous != enabled) changed += key to enabled
            }
            editor.putBoolean(key, enabled)
        }
        editor.apply()

        changed.forEach { (permission, enabled) ->
            lifecycleScope.launch {
                runCatching {
                    jarvis.repository.recordAuditEvent(
                        taskId = "special-permission-$permission-${System.currentTimeMillis()}",
                        eventType = "special_permission_state_changed",
                        actor = "Android Settings",
                        detail = "$permission = ${if (enabled) "enabled" else "disabled"}",
                        success = enabled
                    )
                }
            }
        }
    }

    private fun refreshReadiness() {
        micGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        notificationsGranted = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        accessibilityGranted = isJarvisAccessibilityEnabled()
        if (accessibilityGranted) accessibilitySetupStep = 0
    }

    private fun isJarvisAccessibilityEnabled(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        val expected = "$packageName/com.example.jarvis.JarvisAccessibilityService"
        return enabled.split(':').any { it.equals(expected, ignoreCase = true) }
    }

    private fun requestMicrophoneAndStart() {
        if (micGranted) startVoiceService()
        else microphonePermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 && !notificationsGranted) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun openAccessibilitySettings() {
        try {
            if (accessibilitySetupStep == 0) {
                accessibilitySetupStep = 1
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.parse("package:$packageName")
                })
            } else {
                accessibilitySetupStep = 2
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        } catch (_: Exception) {
            chatMessages.add(ChatMessage("Джарвис", "Не удалось открыть системные настройки. Откройте настройки Android вручную: Приложения → Джарвис."))
        }
    }

    private fun requestExtendedPermissions() {
        val permissions = mutableListOf(
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.READ_CALL_LOG,
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.READ_PHONE_NUMBERS
        )
        if (Build.VERSION.SDK_INT >= 33) {
            permissions += listOf(
                Manifest.permission.READ_MEDIA_AUDIO,
                Manifest.permission.READ_MEDIA_VIDEO,
                Manifest.permission.READ_MEDIA_IMAGES
            )
            if (Build.VERSION.SDK_INT >= 34) {
                permissions += Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
            }
        } else {
            permissions += Manifest.permission.READ_EXTERNAL_STORAGE
        }
        val missing = permissions.distinct().filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            chatMessages.add(ChatMessage("Джарвис", "Все запрошенные дополнительные разрешения уже выданы."))
        } else {
            extendedPermissionsLauncher.launch(missing.toTypedArray())
        }
    }

    private fun openAllFilesAccessSettings() {
        if (Build.VERSION.SDK_INT < 30) return
        if (Environment.isExternalStorageManager()) {
            chatMessages.add(ChatMessage("Джарвис", "Доступ ко всем общим файлам уже разрешён."))
            return
        }
        try {
            startActivity(
                Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                    data = Uri.parse("package:$packageName")
                }
            )
        } catch (_: Exception) {
            try { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
            catch (error: Exception) {
                chatMessages.add(ChatMessage("Джарвис", "Не удалось открыть настройки доступа к файлам: ${error.message}"))
            }
        }
    }

    private fun startVoiceService() {
        if (!micGranted) {
            voicePreferences.edit().putBoolean("enabled", false).apply()
            return
        }
        try {
            ContextCompat.startForegroundService(this, Intent(this, JarvisVoiceService::class.java).setAction(JarvisVoiceService.ACTION_START))
            voicePreferences.edit().putBoolean("enabled", true).apply()
            voiceRunning = true
        } catch (e: Exception) {
            voicePreferences.edit().putBoolean("enabled", false).apply()
            voiceRunning = false
            chatMessages.add(ChatMessage("Джарвис", "Не удалось запустить голосовой режим: ${e.message ?: "ошибка Android"}"))
        }
    }

    private fun stopVoiceService() {
        voicePreferences.edit().putBoolean("enabled", false).apply()
        try { startService(Intent(this, JarvisVoiceService::class.java).setAction(JarvisVoiceService.ACTION_STOP)) } catch (_: Exception) {}
        voiceRunning = false
    }

    private fun sendCurrentMessage() {
        val message = inputText.trim()
        if (message.isNotBlank()) {
            inputText = ""
            sendMessage(message)
        }
    }

    private fun sendMessage(message: String) {
        lifecycleScope.launch { processMessage(message) }
    }

    private fun isArchiveCommand(message: String): Boolean = message.trim().lowercase(java.util.Locale.ROOT).let { text ->
        listOf("открой архив", "покажи архив", "перейти в архив", "архив дня", "архив ночи", "архив звонков")
            .any { text == it || text.startsWith("джарвис, $it") || text.startsWith("джарвис $it") }
    }

    private suspend fun processMessage(message: String) {
        if (isBusy) return
        if (isArchiveCommand(message)) {
            archiveVisible = true
            jarvis.repository.recordAuditEvent(
                taskId = "archive-open-${System.currentTimeMillis()}",
                eventType = "ARCHIVE_OPENED",
                actor = "Jarvis",
                detail = "Архив открыт по явной команде пользователя.",
                success = true
            )
            return
        }
        isBusy = true
        chatMessages.add(ChatMessage("Вы", message))
        try {
            val response = jarvis.engine.handleUserMessage(message)
            if (response.message.isNotBlank()) {
                chatMessages.add(ChatMessage("Джарвис", response.message))
                jarvis.tts.speak(response.message)
            }
            if (response.pendingActions.isNotEmpty()) {
                val automatic = response.pendingActions.filter { item ->
                    jarvis.engine.isPreapprovedSafeAction(item.action)
                }
                val needsConfirmation = response.pendingActions - automatic.toSet()
                if (automatic.isNotEmpty()) {
                    chatMessages.add(ChatMessage("Джарвис", "Выполняю заранее разрешённые безопасные действия."))
                    executePlan(automatic)
                }
                if (needsConfirmation.isNotEmpty()) {
                    pendingPlan = needsConfirmation
                    jarvis.repository.recordAuditEvent(
                        taskId = needsConfirmation.firstOrNull()?.originatingTaskId ?: "plan-proposed-${System.currentTimeMillis()}",
                        eventType = "ACTION_PLAN_PROPOSED",
                        actor = "Jarvis",
                        detail = "Подготовлен план действий, ожидающий подтверждения. Число действий: ${needsConfirmation.size}",
                        success = null
                    )
                }
            }
        } catch (e: Exception) {
            chatMessages.add(ChatMessage("Джарвис", "Ошибка обработки: ${e.message ?: "неизвестная ошибка"}"))
        } finally { isBusy = false }
    }

    private suspend fun executePlan(actions: List<PendingJarvisAction>) {
        if (actions.isEmpty()) return
        isBusy = true
        try {
            for ((index, item) in actions.withIndex()) {
                chatMessages.add(ChatMessage("Джарвис", "Шаг ${index + 1}/${actions.size}: ${item.description}"))
                val result = jarvis.engine.executeApprovedAction(item.action, item.originatingTaskId, item.id)
                chatMessages.add(ChatMessage("Джарвис", result))
                if (result.contains("не удалось", true) || result.contains("не разрешён", true) ||
                    result.contains("не запущена", true) || result.contains("не установлено", true)) break
            }
            chatMessages.add(ChatMessage("Джарвис", "Проверьте результат и оцените сценарий командой «Оценка 1–5»."))
        } finally { isBusy = false }
    }
}

internal data class ChatMessage(val role: String, val content: String)

@Composable
private fun JarvisDashboard(
    messages: List<ChatMessage>,
    input: String,
    onInputChange: (String) -> Unit,
    busy: Boolean,
    voiceRunning: Boolean,
    micGranted: Boolean,
    notificationsGranted: Boolean,
    accessibilityGranted: Boolean,
    accessibilitySetupStep: Int,
    setupVisible: Boolean,
    onSetupDismiss: () -> Unit,
    onRequestMic: () -> Unit,
    onRequestNotifications: () -> Unit,
    onOpenAccessibility: () -> Unit,
    onRequestExtendedPermissions: () -> Unit,
    onRequestAllFiles: () -> Unit,
    onRefresh: () -> Unit,
    onVoiceToggle: () -> Unit,
    onSend: () -> Unit,
    onRate: (Int) -> Unit,
    modelPerformance: String,
    archiveVisible: Boolean,
    onArchiveDismiss: () -> Unit,
    onOpenArchive: () -> Unit,
    diagnosticsText: String,
    diagnosticsRunning: Boolean,
    onRunDiagnostics: () -> Unit
) {
    val sceneEngine = rememberEngine()
    val sceneModelLoader = rememberModelLoader(sceneEngine)
    val pager = rememberPagerState(initialPage = 2, pageCount = { 4 })
    LaunchedEffect(archiveVisible) {
        if (archiveVisible) pager.animateScrollToPage(1)
        else if (pager.currentPage == 1) pager.animateScrollToPage(2)
    }
    var pulse by remember { mutableFloatStateOf(0f) }
    var archiveSection by remember(archiveVisible) { mutableStateOf<String?>(null) }
    var archiveCallTab by remember(archiveVisible) { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(125)
            pulse = (pulse + 0.08f) % 6.28f
        }
    }
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars).imePadding().background(
        Color.Black
    )) {
        HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { page ->
            Box(
                Modifier.fillMaxSize().graphicsLayer {
                    val cameraOffset = (pager.currentPage - page) + pager.currentPageOffsetFraction
                    rotationY = cameraOffset * 18f
                    cameraDistance = 24f * density
                    alpha = 1f - abs(cameraOffset).coerceIn(0f, 1f) * .18f
                }
            ) {
                when (page) {
                    0 -> StatusPage(micGranted, notificationsGranted, accessibilityGranted, voiceRunning, modelPerformance, onRefresh, onRequestMic, onRequestNotifications, onOpenAccessibility, onRequestExtendedPermissions, onRequestAllFiles, diagnosticsText, diagnosticsRunning, onRunDiagnostics, sceneEngine, sceneModelLoader)
                    1 -> {
                        val context = LocalContext.current
                        ArchiveBrowserDialog(
                            app = context.applicationContext as JarvisApplication,
                            initialSection = "DAY",
                            onDismiss = onArchiveDismiss,
                            sceneEngine = sceneEngine,
                            sceneModelLoader = sceneModelLoader
                        )
                    }
                    2 -> MainPage(messages, input, onInputChange, busy, pulse, voiceRunning, onSend, onOpenArchive, sceneEngine, sceneModelLoader)
                    else -> AnalyticsPage(messages, onRate, sceneEngine, sceneModelLoader)
                }
            }
        }
        if (setupVisible) {
            AlertDialog(
                onDismissRequest = onSetupDismiss,
                title = { Text("Первоначальная настройка") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            when (accessibilitySetupStep) {
                                1 -> "В настройках приложения «Джарвис» откройте меню ⋮ в правом верхнем углу и выберите «Разрешить ограниченные настройки» (Allow restricted settings). Вернитесь сюда и нажмите «Перейти к специальным возможностям»."
                                2 -> "В разделе «Специальные возможности» найдите список «Скачанные приложения» или «Установленные приложения», откройте «Джарвис» и включите службу. Названия пунктов могут немного отличаться в зависимости от версии Android."
                                else -> "Настройте доступы. Для специальной возможности сначала потребуется разрешить ограниченные настройки в карточке приложения «Джарвис», затем включить службу в списке скачанных приложений."
                            }
                        )
                        ReadinessLine("Микрофон", micGranted)
                        ReadinessLine("Уведомления", notificationsGranted)
                        ReadinessLine("Специальные возможности", accessibilityGranted)
                        TextButton(onClick = onRequestMic) { Text("Запросить доступ к микрофону") }
                        TextButton(onClick = onRequestNotifications) { Text("Разрешить уведомления") }
                        TextButton(onClick = onOpenAccessibility) {
                            Text(if (accessibilitySetupStep == 1) "Перейти к специальным возможностям" else "Шаг 1: настройки приложения Джарвис")
                        }
                        TextButton(onClick = onRequestExtendedPermissions) { Text("Запросить контакты, журнал звонков и медиаданные") }
                        TextButton(onClick = onRequestAllFiles) { Text("Открыть настройку доступа ко всем файлам") }
                    }
                },
                confirmButton = {
                    TextButton(onClick = onRequestMic) { Text("Разрешить микрофон") }
                },
                dismissButton = {
                    TextButton(onClick = onSetupDismiss) { Text("Позже") }
                }
            )
        }
    }
}


@Composable
private fun RoomFloorEnvironment(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val horizon = size.height * .76f
        val centerX = size.width * .5f
        drawRect(Brush.verticalGradient(
            0f to Color.Transparent,
            .68f to Color.Transparent,
            .82f to Color(0xB8000A10),
            1f to Color(0xF5000306)
        ))
        for (index in -12..12) {
            val bottomX = centerX + index * size.width / 12f
            drawLine(Color(0xFF08758A).copy(alpha = .30f),
                Offset(centerX + (bottomX - centerX) * .035f, horizon),
                Offset(bottomX, size.height), 1.dp.toPx())
        }
        for (index in 1..9) {
            val progress = index / 9f
            val y = horizon + (size.height - horizon) * progress * progress
            drawLine(Color(0xFF08758A).copy(alpha = .25f * progress),
                Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
        }
        drawLine(Brush.horizontalGradient(listOf(Color.Transparent, Cyan.copy(alpha = .5f), Color.Transparent)),
            Offset(0f, horizon), Offset(size.width, horizon), 1.dp.toPx())
    }
}

@Composable
internal fun MainPage(
    messages: List<ChatMessage>, input: String, onInputChange: (String) -> Unit,
    busy: Boolean, pulse: Float, voiceRunning: Boolean, onSend: () -> Unit,
    onOpenArchive: () -> Unit,
    sceneEngine: Engine, sceneModelLoader: ModelLoader
) {
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val landscape = maxWidth > maxHeight
        Jarvis3DScene(kind = JarvisSceneKind.CORE, engine = sceneEngine, modelLoader = sceneModelLoader, modifier = Modifier.fillMaxSize(), fallback = { MainBackgroundVisual(pulse, Modifier.fillMaxSize()) })
        RoomFloorEnvironment(Modifier.fillMaxSize())
        Column(
            Modifier.fillMaxSize()
                .padding(horizontal = 22.dp)
                .padding(top = if (landscape) 8.dp else 12.dp, bottom = if (landscape) 10.dp else 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.weight(if (landscape) .28f else 1f))
            VoiceWaveform(pulse, voiceRunning, Modifier.width(if (landscape) 170.dp else 190.dp).height(if (landscape) 28.dp else 34.dp))
            VoiceStatusHud(voiceRunning)
            Spacer(Modifier.weight(if (landscape) .22f else .7f))
            if (messages.isNotEmpty() || busy) {
                LazyColumn(
                    Modifier.fillMaxWidth().widthIn(max = 680.dp).heightIn(max = if (landscape) 104.dp else 210.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(messages) { msg ->
                        val speaker = if (msg.role == "Вы") "Ты" else msg.role
                        Text(
                            "$speaker: ${msg.content}",
                            color = Color(0xFFF3F8FC),
                            fontSize = if (landscape) 13.sp else 15.sp,
                            lineHeight = if (landscape) 18.sp else 21.sp
                        )
                    }
                    if (busy) item { Text("Джарвис обрабатывает запрос…", color = Cyan, fontSize = 12.sp) }
                }
                Spacer(Modifier.height(if (landscape) 8.dp else 14.dp))
            }
            MainCommandInput(input, onInputChange, busy, onSend, !landscape)
        }
    }
}

@Composable
private fun VoiceStatusHud(voiceRunning: Boolean) {
    Row(
        Modifier.padding(top = 8.dp).clip(RoundedCornerShape(24.dp))
            .background(Color(0xCC020A10)).border(1.dp, Cyan.copy(alpha = .8f), RoundedCornerShape(24.dp))
            .padding(horizontal = 18.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("●", color = if (voiceRunning) Color(0xFF42E69A) else Color(0xFFFFB45C), fontSize = 10.sp)
        Text(
            if (voiceRunning) "Слушаю · ожидание «Джарвис»" else "Голосовой сервис остановлен",
            color = Color(0xFFD8F8FC), fontSize = 11.sp
        )
    }
}

@Composable
private fun VoiceWaveform(pulse: Float, active: Boolean, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val count = 27
        val gap = size.width * .018f
        val barWidth = (size.width - gap * (count - 1)) / count
        repeat(count) { index ->
            val wave = kotlin.math.abs(kotlin.math.sin(index * .48f + pulse * 1.8f))
            val envelope = 0.22f + 0.78f * wave
            val barHeight = size.height * envelope * if (active) 1f else .38f
            val x = index * (barWidth + gap)
            drawRoundRect(
                color = Cyan.copy(alpha = if (active) .55f + .4f * envelope else .22f),
                topLeft = Offset(x, (size.height - barHeight) / 2f),
                size = Size(barWidth, barHeight),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(barWidth / 2f)
            )
        }
    }
}

@Composable
private fun MainCommandInput(
    input: String,
    onInputChange: (String) -> Unit,
    busy: Boolean,
    onSend: () -> Unit,
    portrait: Boolean
) {
    Surface(
        modifier = Modifier.fillMaxWidth().widthIn(max = if (portrait) 680.dp else 760.dp)
            .heightIn(min = if (portrait) 58.dp else 52.dp),
        color = Color.Black.copy(alpha = .84f),
        shape = RoundedCornerShape(30.dp),
        border = androidx.compose.foundation.BorderStroke(1.5.dp, Cyan)
    ) {
        Row(
            Modifier.padding(start = 16.dp, end = 7.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BasicTextField(
                value = input,
                onValueChange = onInputChange,
                modifier = Modifier.weight(1f).padding(vertical = 9.dp),
                enabled = !busy,
                singleLine = true,
                textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = if (portrait) 16.sp else 14.sp),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(Color.White),
                decorationBox = { inner ->
                    if (input.isBlank()) Text("Введите команду...", color = Color(0xFFB8C6D0), fontSize = if (portrait) 16.sp else 14.sp)
                    inner()
                }
            )
            IconButton(onClick = onSend, enabled = !busy && input.isNotBlank()) {
                Text("➤", color = if (!busy && input.isNotBlank()) Cyan else Color(0xFF65747B), fontSize = 24.sp)
            }
        }
    }
}

@Composable
private fun MainBackgroundVisual(pulse: Float, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val cx = w * .5f
        val coreX = cx
        val shortSide = minOf(w, h)
        val cy = h * .255f
        val r = shortSide * .285f
        drawRect(Color.Black)
        drawRect(
            brush = Brush.verticalGradient(
                0f to Color.Transparent, .52f to Color(0xFF02080D),
                .72f to Color(0xFF07131B), 1f to Color.Black,
                startY = h * .52f, endY = h
            ),
            topLeft = Offset(0f, h * .52f), size = Size(w, h * .48f)
        )
        // Atmospheric bloom behind the core.
        drawCircle(Brush.radialGradient(listOf(Color(0x9900CFFF), Color(0x33006DAD), Color.Transparent), Offset(coreX, cy), r * 2.0f), r * 2f, Offset(coreX, cy))
        // Spherical shell: dark glass body, rim light and directional specular highlight.
        drawCircle(Brush.radialGradient(
            0f to Color(0xFF123C58), .46f to Color(0xFF061B2C),
            .82f to Color(0xFF020A12), 1f to Color(0xFF001018),
            center = Offset(coreX - r * .24f, cy - r * .3f), radius = r * 1.18f
        ), r, Offset(coreX, cy))
        drawCircle(Brush.radialGradient(listOf(Color(0xAA19CFFF), Color(0x3320AFFF), Color.Transparent), Offset(coreX - r * .22f, cy - r * .28f), r * .92f), r * .92f, Offset(coreX, cy))
        drawCircle(Color(0xFF39DFFF).copy(alpha = .72f), r * .985f, Offset(coreX, cy), style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx()))
        drawCircle(Color(0xFFB7F8FF).copy(alpha = .38f), r * .94f, Offset(coreX, cy), style = androidx.compose.ui.graphics.drawscope.Stroke(.8.dp.toPx()))
        // Hexagonal surface mesh follows the sphere contour.
        val hexSize = r * .105f
        for (row in -10..10) for (col in -10..10) {
            val x = coreX + col * hexSize * 1.72f + (if (row % 2 == 0) 0f else hexSize * .86f)
            val y = cy + row * hexSize * 1.5f
            val dx = (x - coreX) / r
            val dy = (y - cy) / r
            val d2 = dx * dx + dy * dy
            if (d2 < .94f) {
                val path = androidx.compose.ui.graphics.Path()
                repeat(6) { i ->
                    val a = Math.PI / 3.0 * i - Math.PI / 6.0
                    val px = x + (kotlin.math.cos(a) * hexSize).toFloat()
                    val py = y + (kotlin.math.sin(a) * hexSize).toFloat()
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                path.close()
                val alpha = (.18f + (1f - d2) * .32f).coerceIn(.18f, .52f)
                drawPath(path, Color(0xFF55E9FF).copy(alpha = alpha), style = androidx.compose.ui.graphics.drawscope.Stroke(.85.dp.toPx()))
            }
        }
        // Three orbital rings, with a brighter near-side arc.
        listOf(-12f, 18f, 72f).forEachIndexed { index, angle ->
            rotate(angle + if (index == 1) pulse * 1.5f else 0f, Offset(coreX, cy)) {
                drawOval(Color(0xFF56E9FF).copy(alpha = .12f), Offset(coreX - r * 1.32f, cy - r * .36f), Size(r * 2.64f, r * .72f), style = androidx.compose.ui.graphics.drawscope.Stroke(6.dp.toPx()))
                drawOval(Color(0xFF67ECFF).copy(alpha = .96f), Offset(coreX - r * 1.28f, cy - r * .34f), Size(r * 2.56f, r * .68f), style = androidx.compose.ui.graphics.drawscope.Stroke((2.3f + index * .35f).dp.toPx()))
            }
        }
        drawCircle(Brush.radialGradient(listOf(Color.White, Color(0xFFBDFBFF), Color(0xFF19CFFF).copy(alpha = .35f), Color.Transparent), Offset(coreX, cy), r * .42f), r * .42f, Offset(coreX, cy))
        drawCircle(Color.White, r * .055f, Offset(coreX, cy))
        // Perspective floor and horizon.
        val horizon = h * .62f
        drawLine(Color(0xFF0B536C).copy(alpha = .5f), Offset(0f, horizon), Offset(w, horizon), 1.dp.toPx())
        drawLine(Color(0xFF0B536C).copy(alpha = .22f), Offset(0f, horizon + 8.dp.toPx()), Offset(w, horizon + 8.dp.toPx()), .7.dp.toPx())
        for (i in 0..16) {
            val x = w * i / 16f
            drawLine(Color(0xFF123747).copy(alpha = if (i % 4 == 0) .5f else .3f),
                Offset(cx + (x - cx) * .10f, horizon), Offset(x, h), if (i % 4 == 0) 1.1.dp.toPx() else .65.dp.toPx())
        }
        for (i in 1..8) {
            val t = i / 8f
            val y = horizon + (h - horizon) * t * t
            drawLine(Color(0xFF123747).copy(alpha = .34f), Offset(0f, y), Offset(w, y), .7.dp.toPx())
        }
        drawLine(Color(0xFF00CFFF).copy(alpha = .75f), Offset(w * .06f, horizon + 16.dp.toPx()), Offset(w * .095f, horizon + 38.dp.toPx()), 2.dp.toPx())
        drawLine(Color(0xFF00CFFF).copy(alpha = .75f), Offset(w * .94f, horizon + 16.dp.toPx()), Offset(w * .905f, horizon + 38.dp.toPx()), 2.dp.toPx())
    }
}

@Composable
internal fun JarvisFigure(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "jarvis-figure-rotation")
    val rotation by transition.animateFloat(
        initialValue = -4f, targetValue = 4f,
        animationSpec = infiniteRepeatable(animation = tween(9000, easing = FastOutSlowInEasing), repeatMode = RepeatMode.Reverse),
        label = "rotation-y"
    )
    val pulse by transition.animateFloat(
        initialValue = .96f, targetValue = 1.04f,
        animationSpec = infiniteRepeatable(tween(1800, easing = FastOutSlowInEasing), repeatMode = RepeatMode.Reverse),
        label = "head-pulse"
    )
    Canvas(modifier.graphicsLayer {
        rotationY = rotation
        cameraDistance = 24f * density
    }) {
        val cx = size.width / 2f
        val unit = minOf(size.width / 130f, size.height / 270f)
        val top = size.height * .045f
        val glow = Color(0xFF28DFFF)
        val headCenter = Offset(cx, top + 31f * unit)
        val headR = 28f * unit * pulse

        // Ground halo and platform.
        drawCircle(Color(0xFF00CFFF).copy(alpha = .07f), size.minDimension * .34f, Offset(cx, size.height * .78f))
        drawOval(glow.copy(alpha = .16f), Offset(cx - 65f * unit, top + 249f * unit), Size(130f * unit, 20f * unit))
        drawOval(glow.copy(alpha = .85f), Offset(cx - 62f * unit, top + 246f * unit), Size(124f * unit, 13f * unit), style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))

        // Luminous spherical head: honeycomb shell, orbital rings and central light.
        drawCircle(Color(0xFF006E9D).copy(alpha = .28f), headR * 2.25f, headCenter)
        drawCircle(
            brush = Brush.radialGradient(listOf(Color(0xFFBDFBFF), Color(0xFF537F91), Color(0xFF102E42), Color(0xFF020A13)), Offset(headCenter.x - headR * .28f, headCenter.y - headR * .3f), headR * 1.25f),
            radius = headR, center = headCenter
        )
        drawCircle(glow.copy(alpha=.85f), headR, headCenter, style = androidx.compose.ui.graphics.drawscope.Stroke(1.3.dp.toPx()))
        val hex = 5.2f * unit
        for (row in -4..4) for (col in -4..4) {
            val x = headCenter.x + col * hex * 1.72f + (if (row % 2 == 0) 0f else hex * .86f)
            val y = headCenter.y + row * hex * 1.5f
            val dx = x - headCenter.x
            val dy = y - headCenter.y
            if (dx * dx + dy * dy < headR * headR * .78f) {
                val path = androidx.compose.ui.graphics.Path()
                repeat(6) { i ->
                    val a = Math.PI / 3.0 * i - Math.PI / 6.0
                    val px = x + (kotlin.math.cos(a) * hex).toFloat()
                    val py = y + (kotlin.math.sin(a) * hex).toFloat()
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                path.close()
                drawPath(path, Color(0xFF8AF6FF).copy(alpha = .55f), style = androidx.compose.ui.graphics.drawscope.Stroke(.7.dp.toPx()))
            }
        }
        listOf(-22f, 62f).forEachIndexed { index, angle ->
            rotate(angle + rotation * (if (index == 0) .08f else -.05f), headCenter) {
                drawOval(glow.copy(alpha = .9f), Offset(headCenter.x - headR * 1.62f, headCenter.y - headR * .38f),
                    Size(headR * 3.24f, headR * .76f), style = androidx.compose.ui.graphics.drawscope.Stroke(1.6.dp.toPx()))
            }
        }
        drawCircle(Color.White, headR * .17f, headCenter)
        drawCircle(Color(0xFFB8FAFF).copy(alpha = .75f), headR * .34f, headCenter, style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))

        // Neck, armored shoulders and torso are drawn in front of the head's lower edge.
        drawRoundRect(Color(0xFF0A2638), Offset(cx - 9f * unit, top + 54f * unit), Size(18f * unit, 18f * unit), androidx.compose.ui.geometry.CornerRadius(4f * unit))
        val torso = androidx.compose.ui.graphics.Path().apply {
            moveTo(cx - 12f * unit, top + 66f * unit)
            lineTo(cx - 42f * unit, top + 79f * unit)
            lineTo(cx - 34f * unit, top + 145f * unit)
            lineTo(cx - 20f * unit, top + 166f * unit)
            lineTo(cx + 20f * unit, top + 166f * unit)
            lineTo(cx + 34f * unit, top + 145f * unit)
            lineTo(cx + 42f * unit, top + 79f * unit)
            lineTo(cx + 12f * unit, top + 66f * unit)
            close()
        }
        drawPath(torso, Brush.linearGradient(listOf(Color(0xFF9ABBC4), Color(0xFF31596A), Color(0xFF0B2434), Color(0xFF020A12)), Offset(cx - 48f * unit, top + 68f * unit), Offset(cx + 48f * unit, top + 168f * unit)))
        drawPath(torso, glow.copy(alpha = .95f), style = androidx.compose.ui.graphics.drawscope.Stroke(1.8.dp.toPx()))
        val leftArmor = androidx.compose.ui.graphics.Path().apply {
            moveTo(cx - 11f * unit, top + 76f * unit); lineTo(cx - 36f * unit, top + 84f * unit)
            lineTo(cx - 29f * unit, top + 116f * unit); lineTo(cx - 5f * unit, top + 128f * unit); close()
        }
        val rightArmor = androidx.compose.ui.graphics.Path().apply {
            moveTo(cx + 11f * unit, top + 76f * unit); lineTo(cx + 36f * unit, top + 84f * unit)
            lineTo(cx + 29f * unit, top + 116f * unit); lineTo(cx + 5f * unit, top + 128f * unit); close()
        }
        drawPath(leftArmor, Brush.linearGradient(listOf(Color(0xFFB6DCE2), Color(0xFF315C6B), Color(0xFF071722)), Offset(cx-38f*unit,top+80f*unit),Offset(cx-4f*unit,top+130f*unit)))
        drawPath(rightArmor, Brush.linearGradient(listOf(Color(0xFFB6DCE2), Color(0xFF315C6B), Color(0xFF071722)), Offset(cx+4f*unit,top+80f*unit),Offset(cx+38f*unit,top+130f*unit)))
        drawCircle(Color(0xFFBDFBFF), 4.5f * unit, Offset(cx, top + 111f * unit))
        drawCircle(glow.copy(alpha=.8f), 9f * unit, Offset(cx, top + 111f * unit), style = androidx.compose.ui.graphics.drawscope.Stroke(1.1.dp.toPx()))
        drawLine(glow.copy(alpha = .75f), Offset(cx, top + 72f * unit), Offset(cx, top + 157f * unit), 1.5.dp.toPx())
        drawLine(glow.copy(alpha = .55f), Offset(cx - 30f * unit, top + 103f * unit), Offset(cx + 30f * unit, top + 103f * unit), 1.dp.toPx())
        drawLine(glow.copy(alpha = .5f), Offset(cx - 22f * unit, top + 133f * unit), Offset(cx + 22f * unit, top + 133f * unit), 1.dp.toPx())

        // Arms with shoulder plates.
        drawLine(Color(0xFF5C8794), Offset(cx - 36f * unit, top + 82f * unit), Offset(cx - 54f * unit, top + 139f * unit), 15f * unit)
        drawLine(Color(0xFF5C8794), Offset(cx + 36f * unit, top + 82f * unit), Offset(cx + 54f * unit, top + 139f * unit), 15f * unit)
        drawLine(Color(0xFF0A2535), Offset(cx - 36f * unit, top + 82f * unit), Offset(cx - 54f * unit, top + 139f * unit), 10f * unit)
        drawLine(Color(0xFF0A2535), Offset(cx + 36f * unit, top + 82f * unit), Offset(cx + 54f * unit, top + 139f * unit), 10f * unit)
        drawLine(glow, Offset(cx - 36f * unit, top + 82f * unit), Offset(cx - 54f * unit, top + 139f * unit), 1.dp.toPx())
        drawLine(glow, Offset(cx + 36f * unit, top + 82f * unit), Offset(cx + 54f * unit, top + 139f * unit), 1.dp.toPx())
        drawCircle(glow, 3f * unit, Offset(cx - 54f * unit, top + 139f * unit))
        drawCircle(glow, 3f * unit, Offset(cx + 54f * unit, top + 139f * unit))

        // Legs and illuminated feet.
        drawLine(Color(0xFF597D8A), Offset(cx - 16f * unit, top + 158f * unit), Offset(cx - 22f * unit, top + 239f * unit), 18f * unit)
        drawLine(Color(0xFF597D8A), Offset(cx + 16f * unit, top + 158f * unit), Offset(cx + 22f * unit, top + 239f * unit), 18f * unit)
        drawLine(Color(0xFF081C2A), Offset(cx - 16f * unit, top + 158f * unit), Offset(cx - 22f * unit, top + 239f * unit), 12f * unit)
        drawLine(Color(0xFF081C2A), Offset(cx + 16f * unit, top + 158f * unit), Offset(cx + 22f * unit, top + 239f * unit), 12f * unit)
        drawLine(glow, Offset(cx - 16f * unit, top + 158f * unit), Offset(cx - 22f * unit, top + 239f * unit), 1.dp.toPx())
        drawLine(glow, Offset(cx + 16f * unit, top + 158f * unit), Offset(cx + 22f * unit, top + 239f * unit), 1.dp.toPx())
        drawOval(Color(0xFF0B2A3D), Offset(cx - 38f * unit, top + 235f * unit), Size(33f * unit, 12f * unit))
        drawOval(Color(0xFF0B2A3D), Offset(cx + 5f * unit, top + 235f * unit), Size(33f * unit, 12f * unit))
        drawOval(glow.copy(alpha = .75f), Offset(cx - 38f * unit, top + 235f * unit), Size(33f * unit, 12f * unit), style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
        drawOval(glow.copy(alpha = .75f), Offset(cx + 5f * unit, top + 235f * unit), Size(33f * unit, 12f * unit), style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
    }
}
@Composable
internal fun JarvisCoreOrb(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "core-pulse")
    val pulse by transition.animateFloat(.97f, 1.035f, infiniteRepeatable(tween(2200, easing = FastOutSlowInEasing), repeatMode = RepeatMode.Reverse), label = "pulse")
    Canvas(modifier) {
        val c = Offset(size.width / 2f, size.height * .48f)
        val r = size.minDimension * .29f * pulse
        drawCircle(Color(0xFF00CFFF).copy(alpha = .09f), r * 1.95f, c)
        drawCircle(Brush.radialGradient(
            0f to Color(0xFF0A4565), .55f to Color(0xFF061B2C), .86f to Color(0xFF020912), 1f to Color(0xFF00070C),
            center = Offset(c.x - r * .25f, c.y - r * .3f), radius = r * 1.18f
        ), r, c)
        drawCircle(Cyan.copy(alpha = .95f), r * .99f, c, style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
        drawCircle(Color(0xFFBDFBFF).copy(alpha = .42f), r * .92f, c, style = androidx.compose.ui.graphics.drawscope.Stroke(.8.dp.toPx()))
        val hex = r * .105f
        for (row in -9..9) for (col in -9..9) {
            val x = c.x + col * hex * 1.72f + (if (row % 2 == 0) 0f else hex * .86f)
            val y = c.y + row * hex * 1.5f
            val dx = (x - c.x) / r; val dy = (y - c.y) / r
            if (dx * dx + dy * dy < .9f) {
                val path = androidx.compose.ui.graphics.Path()
                repeat(6) { i ->
                    val a = Math.PI / 3.0 * i - Math.PI / 6.0
                    val px = x + (kotlin.math.cos(a) * hex).toFloat()
                    val py = y + (kotlin.math.sin(a) * hex).toFloat()
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                path.close()
                drawPath(path, Color(0xFF7AEFFF).copy(alpha = .42f), style = androidx.compose.ui.graphics.drawscope.Stroke(.8.dp.toPx()))
            }
        }
        listOf(-24f, 65f, 0f).forEachIndexed { i, angle ->
            rotate(angle, c) {
                drawOval(Color(0xFF54E9FF).copy(alpha = .13f), Offset(c.x - r * 1.62f, c.y - r * .34f), Size(r * 3.24f, r * .68f), style = androidx.compose.ui.graphics.drawscope.Stroke(5.dp.toPx()))
                drawOval(Cyan.copy(alpha = .9f), Offset(c.x - r * 1.62f, c.y - r * .34f), Size(r * 3.24f, r * .68f), style = androidx.compose.ui.graphics.drawscope.Stroke((1.4f + i * .35f).dp.toPx()))
            }
        }
        drawCircle(Brush.radialGradient(listOf(Color.White, Color(0xFFBDFBFF), Color(0xFF00BFFF).copy(alpha = .25f), Color.Transparent), c, r * .42f), r * .42f, c)
        drawCircle(Color.White, r * .065f, c)
    }
}

@Composable
private fun CoreVisual(pulse: Float, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val cx = size.width / 2f
        val cy = size.height * .36f
        val radius = size.minDimension * .19f
        drawCircle(Cyan.copy(alpha = .045f), radius * 2.8f, Offset(cx, cy))
        drawCircle(Color(0xFF1689C9).copy(alpha = .08f), radius * 1.8f, Offset(cx, cy))
        listOf(-28f, 28f, 88f).forEachIndexed { index, angle ->
            rotate(angle + (if (index == 1) pulse * 1.5f else 0f), Offset(cx, cy)) {
                drawOval(
                    color = Cyan.copy(alpha = .25f + index * .035f),
                    topLeft = Offset(cx - radius * 1.9f, cy - radius * .62f),
                    size = Size(radius * 3.8f, radius * 1.24f),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = (1.1f + index * .25f).dp.toPx())
                )
            }
        }
        drawCircle(Color(0xFF5ADFFF).copy(alpha = .18f), radius * .42f, Offset(cx, cy))
        drawCircle(Color(0xFFBDF8FF).copy(alpha = .72f), radius * .12f, Offset(cx, cy))
    }
}

@Composable
private fun StatusPage(
    mic: Boolean, notifications: Boolean, accessibility: Boolean, voice: Boolean, modelPerformance: String,
    refresh: () -> Unit, requestMic: () -> Unit, requestNotifications: () -> Unit, openAccessibility: () -> Unit,
    requestExtendedPermissions: () -> Unit, requestAllFiles: () -> Unit,
    diagnosticsText: String, diagnosticsRunning: Boolean, onRunDiagnostics: () -> Unit,
    sceneEngine: Engine, sceneModelLoader: ModelLoader
) {
    val context = LocalContext.current
    val monitor = remember { DeviceStateMonitor(context) }
    val modelStore = remember { GemmaModelStore(context) }
    val scope = rememberCoroutineScope()
    var e2bInstalled by remember { mutableStateOf(modelStore.isInstalled(GemmaVariant.E2B)) }
    var e4bInstalled by remember { mutableStateOf(modelStore.isInstalled(GemmaVariant.E4B)) }
    var downloading by remember { mutableStateOf<GemmaVariant?>(null) }
    var downloadProgress by remember { mutableFloatStateOf(0f) }
    var downloadMessage by remember { mutableStateOf("") }
    var device by remember { mutableStateOf(monitor.snapshot()) }
    var showTestPanel by remember { mutableStateOf(false) }
    var showBatteryDetails by remember { mutableStateOf(false) }
    var showModelPerformance by remember { mutableStateOf(false) }
    var benchmarkRunning by remember { mutableStateOf(false) }
    var benchmarkText by remember { mutableStateOf("Сравнительный тест Gemma ещё не запускался.") }
    val app = context.applicationContext as JarvisApplication
    val benchmarkRunner = remember { GemmaBenchmarkRunner(context, app.localModel) }
    var paidEnabled by remember { mutableStateOf(app.llmClient.isPaidEnabled()) }
    var enabledCloud by remember { mutableStateOf(app.llmClient.enabledCloudModels()) }
    var dayArchiveCount by remember { mutableIntStateOf(0) }
    var nightArchiveCount by remember { mutableIntStateOf(0) }
    var callArchiveCount by remember { mutableIntStateOf(0) }
    var noteArchiveCount by remember { mutableIntStateOf(0) }

    LaunchedEffect(app) {
        try {
            val counts = withContext(Dispatchers.IO) {
                listOf(
                    app.repository.getArchiveByCategory("DAY", 2000).size,
                    app.repository.getArchiveByCategory("NIGHT", 2000).size,
                    app.repository.getArchiveByCategory("CALL", 2000).size,
                    app.repository.getArchiveByCategory("NOTE", 2000).size
                )
            }
            dayArchiveCount = counts[0]
            nightArchiveCount = counts[1]
            callArchiveCount = counts[2]
            noteArchiveCount = counts[3]
        } catch (_: Exception) {
            dayArchiveCount = 0
            nightArchiveCount = 0
            callArchiveCount = 0
            noteArchiveCount = 0
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            delay(8_000)
            device = monitor.snapshot()
            paidEnabled = app.llmClient.isPaidEnabled()
            enabledCloud = app.llmClient.enabledCloudModels()
        }
    }

    fun startModelDownload(variant: GemmaVariant) {
        if (downloading != null) return
        scope.launch {
            downloading = variant
            downloadProgress = 0f
            downloadMessage = "Подготовка загрузки ${variant.title}…"
            try {
                modelStore.download(variant) { downloaded, total ->
                    scope.launch {
                        downloadProgress = if (total > 0L) downloaded.toFloat() / total else 0f
                        downloadMessage = "${variant.title}: загружено ${downloaded / (1024L * 1024L)} МБ"
                    }
                }
                e2bInstalled = modelStore.isInstalled(GemmaVariant.E2B)
                e4bInstalled = modelStore.isInstalled(GemmaVariant.E4B)
                downloadProgress = 1f
                downloadMessage = "${variant.title}: файл загружен, размер и SHA-256 проверены."
            } catch (error: Exception) {
                downloadMessage = "Ошибка загрузки ${variant.title}: ${error.message ?: error.javaClass.simpleName}"
            } finally {
                downloading = null
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val portrait = maxHeight > maxWidth
        Jarvis3DScene(kind = JarvisSceneKind.HUD, engine = sceneEngine, modelLoader = sceneModelLoader, modifier = Modifier.fillMaxSize())
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 10.dp).padding(top = 18.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Статистика", color = Color.White, fontSize = 29.sp, fontWeight = FontWeight.Bold)
                val hot = device.thermalStatus in listOf("Высокая температура", "Критическая температура", "Аварийный уровень", "Защита от перегрева")
                val ready = mic && notifications && accessibility && voice
                Text(
                    when {
                        hot -> "● Есть предупреждение"
                        ready -> "● Система стабильна"
                        else -> "● Требуется настройка"
                    },
                    color = if (hot || !ready) Color(0xFFFFB45C) else Color(0xFF42E69A),
                    fontSize = 11.sp
                )
            }
            if (portrait) {
                Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Box(
                        Modifier.fillMaxWidth()
                            .shadow(24.dp, RoundedCornerShape(22.dp))
                            .clip(RoundedCornerShape(22.dp))
                            .background(Brush.verticalGradient(listOf(Color(0xB8142B38), Color(0xB806131D), Color(0xB802070C))))
                            .border(1.5.dp, Cyan.copy(alpha = .92f), RoundedCornerShape(22.dp))
                            .padding(8.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.weight(1f).height(2.dp).background(Brush.horizontalGradient(listOf(Color.Transparent, Cyan, Color.Transparent))))
                                Text("ДЖАРВИС", color = Color(0xFFBDFBFF), fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp, modifier = Modifier.padding(horizontal = 8.dp))
                                Box(Modifier.weight(1f).height(2.dp).background(Brush.horizontalGradient(listOf(Color.Transparent, Cyan, Color.Transparent))))
                            }
                            Row(
                                Modifier.fillMaxWidth().height(500.dp),
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(.92f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                    StatsPanel("Сост. устройства") {
                                        BatteryMetricTile(device.batteryPercent, device.charging, { showBatteryDetails = true }, Modifier.fillMaxWidth())
                                        InfoLine("Температура", device.batteryTemperatureC?.let { String.format(java.util.Locale.US, "%.1f °C", it) } ?: "—")
                                        InfoLine("Нагрузка процесса", device.processCpuPercent?.let { "$it%" } ?: "—")
                                    }
                                    StatsPanel("Память") {
                                        InfoLine("ОЗУ · свободно / всего", "${device.availableRamMb} / ${device.totalRamMb} МБ")
                                        InfoLine("Хранилище · свободно / всего", String.format(java.util.Locale.US, "%.1f / %.1f ГБ", device.freeStorageGb, device.totalStorageGb))
                                    }
                                }
                                Jarvis3DScene(
                                    kind = JarvisSceneKind.ANDROID,
                                    engine = sceneEngine,
                                    modelLoader = sceneModelLoader,
                                    modifier = Modifier.weight(1.08f).fillMaxHeight(),
                                    fallback = { JarvisFigure(Modifier.fillMaxSize()) }
                                )
                                Column(Modifier.weight(.92f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                    StatsPanel("Модели AI") {
                                        ModelStateRow("Gemma E2B", if (e2bInstalled) "Установлена" else "Не установлена")
                                        ModelStateRow("Gemma E4B", if (e4bInstalled) "Установлена" else "Не установлена")
                                        ModelStateRow("Gemini", if (CloudModel.GEMINI in enabledCloud) "Включена" else "Выключена")
                                        ModelStateRow("Groq", if (CloudModel.GROQ in enabledCloud) "Включён" else "Выключен")
                                        ModelStateRow("GPT", if (paidEnabled && CloudModel.GPT in enabledCloud) "Включён" else "Выключен")
                                        if (showModelPerformance) {
                                            Divider(color = Cyan.copy(alpha = .25f))
                                            Text(modelPerformance, color = Muted, fontSize = 8.sp)
                                        }
                                        TextButton(onClick = { showModelPerformance = !showModelPerformance }, contentPadding = PaddingValues(0.dp)) {
                                            Text(if (showModelPerformance) "Скрыть" else "Производительность", color = Cyan, fontSize = 8.sp)
                                        }
                                    }
                                    StatsPanel("Архив") {
                                        ModelStateRow("Основной", (dayArchiveCount + nightArchiveCount + callArchiveCount + noteArchiveCount).toString() + " записей")
                                        ModelStateRow("День", "${dayArchiveCount} записей")
                                        ModelStateRow("Ночь", nightArchiveCount.toString() + " записей")
                                        ModelStateRow("Заметки", noteArchiveCount.toString() + " записей")
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatsPanel("Сост. устройства") {
                            BatteryMetricTile(device.batteryPercent, device.charging, { showBatteryDetails = true }, Modifier.fillMaxWidth())
                            InfoLine("Температура", device.batteryTemperatureC?.let { String.format(java.util.Locale.US, "%.1f °C", it) } ?: "—")
                            InfoLine("Нагрузка процесса", device.processCpuPercent?.let { "$it%" } ?: "—")
                        }
                        StatsPanel("Память") {
                            InfoLine("ОЗУ · свободно / всего", device.availableRamMb.toString() + " / " + device.totalRamMb + " МБ")
                            InfoLine("Хранилище · свободно / всего", String.format(java.util.Locale.US, "%.1f / %.1f ГБ", device.freeStorageGb, device.totalStorageGb))
                        }
                    }
                    Jarvis3DScene(
                        kind = JarvisSceneKind.CORE,
                        engine = sceneEngine,
                        modelLoader = sceneModelLoader,
                        modifier = Modifier.weight(.9f).height(340.dp),
                        fallback = { JarvisCoreOrb(Modifier.fillMaxSize()) }
                    )
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatsPanel("Модели AI") {
                            ModelStateRow("Gemma E2B", if (e2bInstalled) "Установлена" else "Не установлена")
                            ModelStateRow("Gemma E4B", if (e4bInstalled) "Установлена" else "Не установлена")
                            ModelStateRow("Gemini", if (CloudModel.GEMINI in enabledCloud) "Включена" else "Выключена")
                            ModelStateRow("Groq", if (CloudModel.GROQ in enabledCloud) "Включён" else "Выключен")
                            ModelStateRow("GPT", if (paidEnabled && CloudModel.GPT in enabledCloud) "Включён" else "Выключен")
                            if (showModelPerformance) {
                                Divider(color = Cyan.copy(alpha = .25f))
                                Text(modelPerformance, color = Muted, fontSize = 8.sp)
                            }
                            TextButton(onClick = { showModelPerformance = !showModelPerformance }, contentPadding = PaddingValues(0.dp)) {
                                Text(if (showModelPerformance) "Скрыть" else "Производительность", color = Cyan, fontSize = 8.sp)
                            }
                        }
                        StatsPanel("Архив") {
                            ModelStateRow("Основной", (dayArchiveCount + nightArchiveCount + callArchiveCount + noteArchiveCount).toString() + " записей")
                            ModelStateRow("День", dayArchiveCount.toString() + " записей")
                            ModelStateRow("Ночь", nightArchiveCount.toString() + " записей")
                            ModelStateRow("Заметки", noteArchiveCount.toString() + " записей")
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                HudStatusTile("СЕТЬ", if (device.internetConnected) "ОНЛАЙН" else "НЕТ СЕТИ", device.internetConnected, Modifier.weight(1f))
                HudStatusTile("ГОЛОС", if (voice) "АКТИВЕН" else "ОСТАНОВЛЕН", voice, Modifier.weight(1f))
                HudStatusTile("ДОСТУП", if (accessibility) "РАЗРЕШЁН" else "ОТКЛЮЧЁН", accessibility, Modifier.weight(1f))
            }
            StatsPanel("Доступ и запуск") {
                ModelStateRow("Голосовой сервис", if (voice) "Активен" else "Остановлен")
                ModelStateRow("Микрофон", if (mic) "Доступен" else "Нет доступа")
                ModelStateRow("Специальные возможности", if (accessibility) "Включены" else "Отключены")
                ModelStateRow("Уведомления", if (notifications) "Разрешены" else "Нет разрешения")
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = requestMic, modifier = Modifier.weight(1f)) {
                        Text(if (mic) "Запустить голос" else "Разрешить микрофон", color = Cyan, fontSize = 9.sp)
                    }
                    TextButton(onClick = requestNotifications, modifier = Modifier.weight(1f)) {
                        Text("Уведомления", color = Cyan, fontSize = 9.sp)
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = openAccessibility, modifier = Modifier.weight(1f)) {
                        Text("Спец. доступ", color = Cyan, fontSize = 9.sp)
                    }
                    TextButton(onClick = requestExtendedPermissions, modifier = Modifier.weight(1f)) {
                        Text("Доп. доступы", color = Cyan, fontSize = 9.sp)
                    }
                    TextButton(onClick = requestAllFiles, modifier = Modifier.weight(1f)) {
                        Text("Файлы", color = Cyan, fontSize = 9.sp)
                    }
                }
            }
            StatsPanel("Установка локальных моделей") {
                GemmaModelCard(
                    GemmaVariant.E2B,
                    e2bInstalled,
                    downloading == GemmaVariant.E2B,
                    if (downloading == GemmaVariant.E2B) downloadProgress else 0f
                ) { startModelDownload(GemmaVariant.E2B) }
                Divider(color = Cyan.copy(alpha = .25f))
                GemmaModelCard(
                    GemmaVariant.E4B,
                    e4bInstalled,
                    downloading == GemmaVariant.E4B,
                    if (downloading == GemmaVariant.E4B) downloadProgress else 0f
                ) { startModelDownload(GemmaVariant.E4B) }
            }
            if (device.thermalStatus in listOf("Повышенная температура", "Высокая температура", "Критическая температура", "Аварийный уровень", "Защита от перегрева")) {
                Surface(color = Color(0xFF321B12), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                    Text("Телефон сообщает: " + device.thermalStatus.lowercase() + ". Джарвис предупреждает о нагреве; охлаждение остаётся под вашим контролем.", color = Color(0xFFFFC08A), modifier = Modifier.padding(12.dp), fontSize = 12.sp)
                }
            }
            if (downloadMessage.isNotBlank()) Text(downloadMessage, color = Muted, fontSize = 10.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Обновление показателей каждые 8 секунд", color = Muted, fontSize = 10.sp)
                TextButton(onClick = { device = monitor.snapshot(); paidEnabled = app.llmClient.isPaidEnabled(); enabledCloud = app.llmClient.enabledCloudModels(); refresh() }) { Text("Обновить", color = Cyan) }
            }
            OutlinedButton(onClick = { showTestPanel = true; onRunDiagnostics() }, modifier = Modifier.fillMaxWidth(), enabled = !diagnosticsRunning) {
                Text(if (diagnosticsRunning) "Проверка…" else "Тест", color = Cyan)
            }
        }
    }
    if (showBatteryDetails) {
        AlertDialog(onDismissRequest = { showBatteryDetails = false }, title = { Text("Батарея") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                InfoLine("Заряд", device.batteryPercent?.let { "$it%" } ?: "Нет данных")
                InfoLine("Состояние", if (device.charging) "Заряжается" else "Не заряжается")
                InfoLine("Температура", device.batteryTemperatureC?.let { String.format(java.util.Locale.US, "%.1f °C", it) } ?: "Нет данных")
            } },
            confirmButton = { TextButton(onClick = { showBatteryDetails = false }) { Text("Закрыть") } })
    }
    if (showTestPanel) {
        AlertDialog(onDismissRequest = { showTestPanel = false }, title = { Text("Тестирование Джарвиса") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(diagnosticsText, color = Color.White)
                Text(benchmarkText, color = Muted, fontSize = 11.sp)
            } },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(enabled = !benchmarkRunning, onClick = {
                        scope.launch {
                            benchmarkRunning = true
                            benchmarkText = "Тестирую E2B и E4B по очереди. Не закрывайте приложение."
                            try {
                                val results = benchmarkRunner.run(GemmaBenchmarkRunner.DEFAULT_TEST_PROMPT)
                                benchmarkText = results.joinToString("\n\n") { result ->
                                    val duration = result.elapsedMs?.let { (it / 1000.0).toString() + " с" } ?: "нет ответа"
                                    result.variant.title + ": " + duration +
                                        "\nRAM до/после: " + result.availableRamBeforeMb + " / " + result.availableRamAfterMb + " МБ" +
                                        (result.failure?.let { "\nПричина: " + it } ?: "") +
                                        (result.answer?.let { "\nОтвет: " + it.take(500) } ?: "")
                                }
                            } catch (error: Exception) {
                                benchmarkText = "Ошибка тестирования: " + (error.message ?: error.javaClass.simpleName)
                            } finally { benchmarkRunning = false }
                        }
                    }) { Text(if (benchmarkRunning) "Тест…" else "Сравнить Gemma") }
                    TextButton(onClick = { showTestPanel = false }) { Text("Закрыть") }
                }
            })
    }
}

@Composable
private fun BatteryMetricTile(
    percent: Int?,
    charging: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.clickable(onClick = onClick),
        color = Color(0xFF102631),
        shape = RoundedCornerShape(18.dp),
        shadowElevation = 20.dp,
        border = androidx.compose.foundation.BorderStroke(1.6.dp, Color(0xFF38CFEA).copy(alpha = .9f))
    ) {
        Row(
            Modifier.padding(horizontal = 6.dp, vertical = 8.dp).heightIn(min = 58.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text("⚡", color = if (charging) Color(0xFF42E69A) else Muted, fontSize = 18.sp, maxLines = 1)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(percent?.let { "$it%" } ?: "—", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                Text(if (charging) "Зарядка" else "Батарея", color = Muted, fontSize = 8.sp, maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Clip)
            }
        }
    }
}

@Composable
internal fun MetricTile(title: String, value: String, subtitle: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        color = Color(0xFF102631),
        shape = RoundedCornerShape(18.dp),
        shadowElevation = 12.dp,
        border = androidx.compose.foundation.BorderStroke(1.2.dp, Color(0xFF38CFEA).copy(alpha = .72f))
    ) {
        Column(Modifier.background(Brush.verticalGradient(listOf(Color(0xFF35515D), Color(0xFF102631), Color(0xFF07141B))))
            .border(1.dp, Color.White.copy(alpha=.08f), RoundedCornerShape(18.dp))
            .padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(title, color = Cyan, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Text(value, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text(subtitle, color = Muted, fontSize = 9.sp, maxLines = 2)
        }
    }
}

@Composable
internal fun StatsPanel(title: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        color = Color(0xCC071722),
        shape = RoundedCornerShape(12.dp),
        shadowElevation = 15.dp,
        border = androidx.compose.foundation.BorderStroke(1.15.dp, Color(0xFF38DFF3).copy(alpha = .72f)),
        modifier = modifier.fillMaxWidth().shadow(10.dp, RoundedCornerShape(12.dp))
    ) {
        Column(
            Modifier.fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color(0xD9284652), Color(0xD90B202B), Color(0xD9030A10))))
                .border(.7.dp, Color.White.copy(alpha = .13f), RoundedCornerShape(12.dp))
                .padding(horizontal = 8.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text(title, color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold, maxLines = 2, softWrap = true)
            content()
        }
    }
}

@Composable
private fun HudStatusTile(title: String, value: String, ok: Boolean, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.height(58.dp),
        color = Color(0xFF06141E),
        shape = RoundedCornerShape(9.dp),
        shadowElevation = 12.dp,
        border = androidx.compose.foundation.BorderStroke(1.dp, (if (ok) Color(0xFF31E98B) else Cyan).copy(alpha = .82f))
    ) {
        Column(
            Modifier.background(Brush.verticalGradient(listOf(Color(0xFF203C49), Color(0xFF06141E), Color(0xFF02070B))))
                .padding(horizontal = 4.dp, vertical = 7.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(title, color = Cyan, fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = .7.sp)
            Text(value, color = if (ok) Color(0xFF42E69A) else Color(0xFFFFB45C), fontSize = 8.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

@Composable
private fun GemmaModelCard(
    variant: GemmaVariant,
    installed: Boolean,
    downloading: Boolean,
    progress: Float,
    onDownload: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(variant.title, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        Text(
            when {
                downloading -> "Загрузка: ${(progress * 100).toInt()}%"
                installed -> "Установлена · файл проверен"
                variant == GemmaVariant.E4B -> "3,66 ГБ · минимум 12 ГБ RAM; запуск зависит от свободной памяти"
                else -> "2,59 ГБ · компактная модель"
            },
            color = Muted,
            fontSize = 9.sp
        )
        if (downloading) {
            LinearProgressIndicator(progress = progress, modifier = Modifier.fillMaxWidth(), color = Cyan)
        } else if (!installed) {
            TextButton(onClick = onDownload, contentPadding = PaddingValues(0.dp)) {
                Text("Загрузить модель", color = Cyan, fontSize = 10.sp)
            }
        } else {
            Text("Готова к запуску по запросу", color = Color(0xFF42E69A), fontSize = 9.sp)
        }
    }
}

@Composable
private fun ModelStateRow(name: String, state: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(name, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        Text(state, color = Muted, fontSize = 9.sp)
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, color = Muted, fontSize = 8.sp, maxLines = 2, softWrap = true)
        Text(value, color = Color.White, fontSize = 9.sp, maxLines = 2, softWrap = true)
    }
}

@Composable
private fun StatusCard(title: String, ok: Boolean, detail: String, action: () -> Unit) {
    Surface(color = Color(0xFF102631), shape = RoundedCornerShape(14.dp), shadowElevation = 10.dp, modifier = Modifier.fillMaxWidth().border(1.dp, Cyan.copy(alpha = .42f), RoundedCornerShape(14.dp))) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, color = Color.White, fontWeight = FontWeight.SemiBold)
                Text(detail, color = Muted, fontSize = 12.sp)
            }
            Text(if (ok) "●" else "○", color = if (ok) Cyan else Color(0xFFFFB45C), fontSize = 18.sp)
            TextButton(onClick = action) { Text("Открыть", fontSize = 11.sp) }
        }
    }
}

@Composable
private fun ReadinessLine(title: String, ready: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(if (ready) "✓" else "○", color = if (ready) Cyan else Color(0xFFFFB45C))
        Spacer(Modifier.width(8.dp))
        Text(title)
    }
}

@Composable
private fun AnalyticsPage(messages: List<ChatMessage>, onRate: (Int) -> Unit, sceneEngine: Engine, sceneModelLoader: ModelLoader) {
    val context = LocalContext.current
    val app = context.applicationContext as JarvisApplication
    var experiences by remember { mutableStateOf(emptyList<com.example.jarvis.database.ScenarioExperienceEntity>()) }
    var skills by remember { mutableStateOf(emptyList<com.example.jarvis.database.SkillEntity>()) }
    var audits by remember { mutableStateOf(emptyList<com.example.jarvis.database.AuditEventEntity>()) }
    LaunchedEffect(Unit) {
        runCatching {
            experiences = app.repository.getRecentScenarioExperiences(100)
            skills = app.repository.observeSkills().first()
            audits = app.repository.getRecentAuditEvents(300)
        }
    }
    val rated = experiences.filter { it.userRating > 0 }
    val average = rated.takeIf { it.isNotEmpty() }?.map { it.userRating }?.average()
    val successful = experiences.count { it.successful }
    val failed = audits.count { it.success == false }
    val enabledSkills = skills.count { it.enabled }
    val strengths = buildList {
        if (rated.any { it.userRating >= 4 }) add("Есть задачи с высокой пользовательской оценкой")
        if (enabledSkills > 0) add("Активных навыков: " + enabledSkills)
        if (audits.any { it.eventType == "model_selection" }) add("Координатор фиксирует выбор моделей")
        if (successful > 0) add("Успешно завершённых сценариев: " + successful)
    }
    val weaknesses = buildList {
        val unresolved = experiences.count { !it.successful && it.userRating == 0 }
        if (unresolved > 0) add("Сценарии без успешного завершения и оценки: " + unresolved)
        if (failed > 0) add("События с ошибками: " + failed)
        if (rated.isEmpty()) add("Пока нет пользовательских оценок")
    }
    val recentRatings = rated.take(5)
    val dailyProgress = remember(experiences) {
        val today = java.util.Calendar.getInstance()
        (6 downTo 0).map { offset ->
            val day = java.util.Calendar.getInstance().apply {
                timeInMillis = today.timeInMillis
                add(java.util.Calendar.DAY_OF_YEAR, -offset)
                set(java.util.Calendar.HOUR_OF_DAY, 0)
                set(java.util.Calendar.MINUTE, 0)
                set(java.util.Calendar.SECOND, 0)
                set(java.util.Calendar.MILLISECOND, 0)
            }
            val from = day.timeInMillis
            val to = from + 24L * 60L * 60L * 1000L
            val items = experiences.filter { it.createdAt >= from && it.createdAt < to }
            val percent = if (items.isEmpty()) 0 else items.count { it.successful } * 100 / items.size
            val label = listOf("Вс", "Пн", "Вт", "Ср", "Чт", "Пт", "Сб")[day.get(java.util.Calendar.DAY_OF_WEEK) - 1]
            Triple(label, percent, items.size)
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val portrait = maxHeight > maxWidth
        Jarvis3DScene(kind = JarvisSceneKind.HUD, engine = sceneEngine, modelLoader = sceneModelLoader, modifier = Modifier.fillMaxSize())
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp).padding(top = 20.dp, bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Аналитика", color = Color.White, fontSize = 29.sp, fontWeight = FontWeight.Bold)
            Text("Качество работы и развитие Джарвиса", color = Muted, fontSize = 12.sp)
            if (portrait) {
                Box(
                    Modifier.fillMaxWidth()
                        .shadow(22.dp, RoundedCornerShape(22.dp))
                        .clip(RoundedCornerShape(22.dp))
                        .background(Brush.verticalGradient(listOf(Color(0xB8102631), Color(0xB8040C13), Color(0xB8000000))))
                        .border(1.5.dp, Cyan.copy(alpha = .9f), RoundedCornerShape(22.dp))
                        .padding(8.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.weight(1f).height(2.dp).background(Brush.horizontalGradient(listOf(Color.Transparent, Cyan, Color.Transparent))))
                            Text("АНАЛИЗ И РАЗВИТИЕ", color = Color(0xFFBDFBFF), fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp, modifier = Modifier.padding(horizontal = 7.dp))
                            Box(Modifier.weight(1f).height(2.dp).background(Brush.horizontalGradient(listOf(Color.Transparent, Cyan, Color.Transparent))))
                        }
                        Row(
                            Modifier.fillMaxWidth().height(290.dp),
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(.92f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                AnalyticsMiniPanel("Прогресс задач", if (experiences.isEmpty()) "—" else successful.toString() + " / " + experiences.size, "выполнено")
                                AnalyticsMiniPanel("Сильные стороны", strengths.size.toString(), "подтверждено")
                            }
                            Jarvis3DScene(
                                kind = JarvisSceneKind.ANDROID_BUST,
                                engine = sceneEngine,
                                modelLoader = sceneModelLoader,
                                modifier = Modifier.weight(1.2f).fillMaxHeight(),
                                fallback = { JarvisAnalyticsBust(Modifier.fillMaxSize()) }
                            )
                            Column(Modifier.weight(.92f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                AnalyticsMiniPanel("Предложения", skills.count { !it.enabled }.toString(), "по навыкам")
                                AnalyticsMiniPanel("Слабые стороны", weaknesses.size.toString(), "обнаружено")
                            }
                        }
                    }
                }
            } else {
                Row(Modifier.fillMaxWidth().height(235.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        AnalyticsProgressPanel(dailyProgress, experiences.size, successful)
                        AnalyticsListPanel("Сильные стороны", strengths)
                    }
                    JarvisCoreOrb(Modifier.weight(.85f).fillMaxHeight())
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        AnalyticsListPanel("Предложения по навыкам", skills.filter { !it.enabled }.take(4).map { it.name }.ifEmpty { listOf("Пока нет предложений") })
                        AnalyticsListPanel("Слабые стороны", weaknesses.ifEmpty { listOf("Пока нет выявленных проблем") })
                    }
                }
                StatsPanel("Прогресс задач") {
                    AnalyticsProgressPanel(dailyProgress, experiences.size, successful)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AnalyticsListPanel("Сильные стороны", strengths.ifEmpty { listOf("Данные появятся после выполнения и оценки задач") }, Modifier.weight(1f))
                    AnalyticsListPanel("Слабые стороны", weaknesses.ifEmpty { listOf("Пока нет выявленных проблем") }, Modifier.weight(1f))
                }
            }
            if (!portrait) {
                StatsPanel("Навыки и предложения по разрешениям") {
                    if (skills.isEmpty()) Text("Новых навыков пока нет.", color = Muted, fontSize = 11.sp)
                    else skills.take(5).forEach {
                        ModelStateRow(it.name, if (it.enabled) "Активен" else "Ожидает включения")
                        Text(it.description, color = Muted, fontSize = 10.sp)
                    }
                    Divider(color = Cyan.copy(alpha = .25f))
                    Text("Предложений по разрешениям: нет данных.", color = Muted, fontSize = 11.sp)
                }
            }
            StatsPanel("Оценка задачи") {
                val referenceTasks = listOf(
                    "Анализ переписки",
                    "Подготовка отчёта",
                    "Оптимизация моделей",
                    "Проверка архива",
                    "Новый навык: архив"
                )
                val displayedTasks = if (recentRatings.isEmpty()) {
                    referenceTasks.map { it to 0 }
                } else {
                    recentRatings.take(5).map { it.goal to it.userRating }
                }
                displayedTasks.forEach { (taskName, rating) ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(taskName.take(34), color = Color.White, fontSize = 10.sp, modifier = Modifier.weight(1f))
                        Text("★".repeat(rating) + "☆".repeat(5 - rating), color = Cyan, fontSize = 12.sp)
                    }
                }
                if (recentRatings.isEmpty()) {
                    Text("Оценки появятся после выполнения задач и вашей оценки.", color = Muted, fontSize = 10.sp)
                }
                Divider(color = Cyan.copy(alpha = .25f))
                Text("Оценить последнюю выполненную задачу", color = Muted, fontSize = 10.sp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    (1..5).forEach { score ->
                        TextButton(onClick = { onRate(score) }, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)) {
                            Text("★".repeat(score), color = Cyan, fontSize = 12.sp)
                        }
                    }
                }
                val avgText = average?.let { String.format(java.util.Locale.US, "%.1f / 5", it) } ?: "пока нет данных"
                Text("Средняя оценка: " + avgText + " · Завершено: " + successful + " · Ошибок: " + failed, color = Muted, fontSize = 10.sp)
            }
            Text("Сообщений в текущем сеансе: " + messages.size, color = Muted, fontSize = 10.sp)
        }
    }
}

@Composable
internal fun AnalyticsMiniPanel(title: String, value: String, detail: String) {
    Surface(
        color = Color(0xFF06141E),
        shape = RoundedCornerShape(12.dp),
        shadowElevation = 16.dp,
        border = androidx.compose.foundation.BorderStroke(1.35.dp, Cyan.copy(alpha = .9f)),
        modifier = Modifier.fillMaxWidth().height(112.dp).shadow(9.dp, RoundedCornerShape(12.dp))
    ) {
        Column(
            Modifier.background(Brush.verticalGradient(listOf(Color(0xFF284B58), Color(0xFF0B202B), Color(0xFF030A10))))
                .border(.8.dp, Color.White.copy(alpha=.12f), RoundedCornerShape(12.dp))
                .padding(7.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(title, color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.SemiBold, textAlign = androidx.compose.ui.text.style.TextAlign.Center, lineHeight = 11.sp)
            Text(value, color = Cyan, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text(detail, color = Muted, fontSize = 8.sp)
        }
    }
}

@Composable
internal fun JarvisAnalyticsBust(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "analytics-bust")
    val pulse by transition.animateFloat(.96f, 1.04f, infiniteRepeatable(tween(1900, easing = FastOutSlowInEasing), repeatMode = RepeatMode.Reverse), label = "bust-pulse")
    Canvas(modifier) {
        val cx = size.width * .5f
        val top = size.height * .08f
        val unit = size.minDimension / 250f
        val cyan = Color(0xFF3DE5FF)
        val head = Offset(cx, top + 43f * unit)
        val hr = 35f * unit * pulse
        val core = Offset(cx, top + 7f * unit)
        val coreRadius = 13f * unit
        drawCircle(cyan.copy(alpha = .12f), coreRadius * 3.2f, core)
        drawOval(cyan.copy(alpha = .68f), Offset(core.x - coreRadius * 2.3f, core.y - coreRadius * .55f), Size(coreRadius * 4.6f, coreRadius * 1.1f), style = androidx.compose.ui.graphics.drawscope.Stroke(1.2.dp.toPx()))
        drawOval(cyan.copy(alpha = .42f), Offset(core.x - coreRadius * 1.8f, core.y - coreRadius * .42f), Size(coreRadius * 3.6f, coreRadius * .84f), style = androidx.compose.ui.graphics.drawscope.Stroke(.8.dp.toPx()))
        drawCircle(Brush.radialGradient(listOf(Color.White, Color(0xFFBDFBFF), cyan.copy(alpha = .55f), Color.Transparent), core, coreRadius * 1.6f), coreRadius * 1.6f, core)
        drawCircle(Color.White, coreRadius * .12f, core)
        drawLine(cyan.copy(alpha = .42f), Offset(core.x, core.y + coreRadius * 1.5f), Offset(head.x, head.y - hr * .95f), 1.dp.toPx())
        drawCircle(Color(0xFF00BFFF).copy(alpha=.13f), hr*2.7f, head)
        drawCircle(Brush.radialGradient(listOf(Color(0xFF527E8C), Color(0xFF122B3B), Color(0xFF020911)), Offset(head.x-hr*.25f,head.y-hr*.3f),hr*1.35f),hr*1.12f,head)
        drawCircle(cyan.copy(alpha=.75f),hr*1.12f,head,style=androidx.compose.ui.graphics.drawscope.Stroke(1.2.dp.toPx()))
        // Helmet brow and faceplate.
        drawArc(Color(0xFF9AF7FF), 205f, 130f, false, Offset(cx-hr*.83f,head.y-hr*.8f), Size(hr*1.66f,hr*1.55f),style=androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
        drawRoundRect(Brush.horizontalGradient(listOf(Color(0xFF04101A),Color(0xFF2C6678),Color(0xFF06131E))),Offset(cx-hr*.58f,head.y-hr*.02f),Size(hr*1.16f,hr*.48f),androidx.compose.ui.geometry.CornerRadius(7f*unit))
        drawRoundRect(cyan.copy(alpha=.95f),Offset(cx-hr*.42f,head.y+hr*.12f),Size(hr*.26f,2.4f*unit),androidx.compose.ui.geometry.CornerRadius(2f*unit))
        drawRoundRect(cyan.copy(alpha=.95f),Offset(cx+hr*.16f,head.y+hr*.12f),Size(hr*.26f,2.4f*unit),androidx.compose.ui.geometry.CornerRadius(2f*unit))
        // Neck and armored chest.
        drawRoundRect(Color(0xFF173B4C),Offset(cx-10f*unit,head.y+hr*.85f),Size(20f*unit,23f*unit),androidx.compose.ui.geometry.CornerRadius(4f*unit))
        val chest=androidx.compose.ui.graphics.Path().apply{
            moveTo(cx-10f*unit,head.y+hr*1.18f);lineTo(cx-48f*unit,head.y+hr*1.52f)
            lineTo(cx-78f*unit,head.y+hr*2.75f);lineTo(cx-65f*unit,size.height)
            lineTo(cx+65f*unit,size.height);lineTo(cx+78f*unit,head.y+hr*2.75f)
            lineTo(cx+48f*unit,head.y+hr*1.52f);lineTo(cx+10f*unit,head.y+hr*1.18f);close()
        }
        drawPath(chest,Brush.linearGradient(listOf(Color(0xFF8DAFB8),Color(0xFF183C4E),Color(0xFF030B14)),Offset(cx-size.width*.45f,0f),Offset(cx+size.width*.45f,size.height)))
        drawPath(chest,cyan.copy(alpha=.85f),style=androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx()))
        val left=androidx.compose.ui.graphics.Path().apply{moveTo(cx-9f*unit,head.y+hr*1.2f);lineTo(cx-43f*unit,head.y+hr*1.55f);lineTo(cx-30f*unit,head.y+hr*2.3f);lineTo(cx-5f*unit,head.y+hr*2.12f);close()}
        val right=androidx.compose.ui.graphics.Path().apply{moveTo(cx+9f*unit,head.y+hr*1.2f);lineTo(cx+43f*unit,head.y+hr*1.55f);lineTo(cx+30f*unit,head.y+hr*2.3f);lineTo(cx+5f*unit,head.y+hr*2.12f);close()}
        drawPath(left,Brush.linearGradient(listOf(Color(0xFFB6DCE2),Color(0xFF214C5D),Color(0xFF06111A))))
        drawPath(right,Brush.linearGradient(listOf(Color(0xFFB6DCE2),Color(0xFF214C5D),Color(0xFF06111A))))
        drawCircle(Color(0xFFBDFBFF),4f*unit,Offset(cx,head.y+hr*1.8f))
        drawCircle(Color(0xFF00DFFF).copy(alpha=.7f),11f*unit,Offset(cx,head.y+hr*1.8f),style=androidx.compose.ui.graphics.drawscope.Stroke(1.2.dp.toPx()))
        drawLine(cyan.copy(alpha=.6f),Offset(cx,head.y+hr*2.35f),Offset(cx,size.height),1.dp.toPx())
        // Orbit halo behind shoulders.
        drawOval(cyan.copy(alpha=.16f),Offset(cx-size.width*.48f,size.height*.68f),Size(size.width*.96f,size.height*.32f),style=androidx.compose.ui.graphics.drawscope.Stroke(8.dp.toPx()))
        drawOval(cyan.copy(alpha=.85f),Offset(cx-size.width*.48f,size.height*.68f),Size(size.width*.96f,size.height*.32f),style=androidx.compose.ui.graphics.drawscope.Stroke(1.2.dp.toPx()))
    }
}

@Composable
internal fun AnalyticsProgressPanel(days: List<Triple<String, Int, Int>>, total: Int, successful: Int) {
    StatsPanel("Прогресс задач") {
        Text(if (total == 0) "Пока нет завершённых сценариев" else "Успешно: " + successful + " из " + total, color = Color.White, fontSize = 11.sp)
        Text(if (total == 0) "Прогресс появится после первых выполненных задач" else "Показатель успеха за 7 дней", color = Muted, fontSize = 10.sp)
        Row(Modifier.fillMaxWidth().height(86.dp), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.Bottom) {
            days.forEach { (label, percent, count) ->
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
                    Text(if (count == 0) "—" else percent.toString() + "%", color = Cyan, fontSize = 8.sp)
                    val barHeight = if (count == 0) 3.dp else (percent.coerceAtLeast(8) * .48f).dp
                    Box(Modifier.fillMaxWidth().height(barHeight).shadow(6.dp, RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp))
                        .background(Brush.verticalGradient(listOf(Color(0xFFBDFBFF), Cyan.copy(alpha=if(count==0).18f else .95f), Color(0xFF087B9A))), RoundedCornerShape(topStart=3.dp,topEnd=3.dp))
                        .border(.6.dp, Color.White.copy(alpha=.28f), RoundedCornerShape(topStart=3.dp,topEnd=3.dp)))
                    Text(label, color = Muted, fontSize = 8.sp)
                }
            }
        }
    }
}

@Composable
private fun AnalyticsListPanel(title: String, items: List<String>, modifier: Modifier = Modifier) {
    StatsPanel(title, modifier) {
        items.take(4).forEach { item ->
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("•", color = Cyan, fontSize = 12.sp)
                Text(item, color = Color.White, fontSize = 10.sp)
            }
        }
    }
}

@Composable
private fun AnalyticsCountTile(title: String, count: Int, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        color = Panel, shape = RoundedCornerShape(14.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, Cyan.copy(alpha = .7f)),
        modifier = modifier.clickable(onClick = onClick)
    ) {
        Column(Modifier.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(count.toString(), color = Cyan, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Text(title, color = Color.White, fontSize = 11.sp)
        }
    }
}

@Composable
private fun AnalyticsSuggestion(title: String, description: String) {
    Surface(
        color = Color(0xB80A1B2A), shape = RoundedCornerShape(16.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF1B5B80).copy(alpha = .5f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(title, color = Cyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Text(description, color = Color.White, fontSize = 12.sp)
        }
    }
}
