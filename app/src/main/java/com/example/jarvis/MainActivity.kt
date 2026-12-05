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
import kotlin.math.cos
import kotlin.math.sin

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
                    onArchiveDismiss = { archiveVisible = false }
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
                results += "LLM config:\\n${jarvis.llmClient.configurationStatus()}"
                results += "LLM request: ${jarvis.llmClient.testConnection()}"
                val marker = "JARVIS_DIAGNOSTIC_${System.currentTimeMillis()}"
                jarvis.repository.rememberInteraction("diagnostic", marker)
                val found = jarvis.repository.getRecentInteractions(50).any { it.content == marker }
                results += "Room: ${if (found) "OK — запись и чтение подтверждены" else "ОШИБКА — запись не найдена"}"
                results += "Локальный синтез речи: ${jarvis.tts.configurationStatus()}"
                diagnosticsText = results.joinToString("\\n\\n")
                jarvis.repository.rememberInteraction("diagnostic", diagnosticsText)
            } catch (error: Exception) {
                results += "Ошибка тестера: ${error.message ?: error.javaClass.simpleName}"
                diagnosticsText = results.joinToString("\\n")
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
        try { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } catch (_: Exception) {}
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

private data class ChatMessage(val role: String, val content: String)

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
    diagnosticsText: String,
    diagnosticsRunning: Boolean,
    onRunDiagnostics: () -> Unit
) {
    val pager = rememberPagerState(initialPage = 1, pageCount = { 3 })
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
            when (page) {
                0 -> StatusPage(micGranted, notificationsGranted, accessibilityGranted, voiceRunning, onRefresh, onRequestMic, onRequestNotifications, onOpenAccessibility, onRequestExtendedPermissions, onRequestAllFiles, diagnosticsText, diagnosticsRunning, onRunDiagnostics)
                1 -> MainPage(messages, input, onInputChange, busy, voiceRunning, pulse, onVoiceToggle, onSend)
                else -> AnalyticsPage(messages, modelPerformance, onRate)
            }
        }
        if (archiveVisible) {
            val context = LocalContext.current
            ArchivePassage(
                app = context.applicationContext as JarvisApplication,
                onDay = { archiveSection = "DAY" },
                onNight = { archiveSection = "NIGHT" },
                onCalls = { tab -> archiveSection = "CALL"; archiveCallTab = tab },
                onDismiss = onArchiveDismiss
            )
            archiveSection?.let { section ->
                ArchiveBrowserDialog(
                    app = context.applicationContext as JarvisApplication,
                    initialSection = section,
                    initialCallTab = archiveCallTab,
                    onDismiss = { archiveSection = null }
                )
            }
        }
        if (setupVisible) {
            AlertDialog(
                onDismissRequest = onSetupDismiss,
                title = { Text("Первоначальная настройка") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Настройте доступы. Разрешения запрашиваются только для соответствующих функций. Отказ от дополнительных разрешений не блокирует запуск приложения. Android не позволяет приложению самостоятельно включить специальные возможности.")
                        ReadinessLine("Микрофон", micGranted)
                        ReadinessLine("Уведомления", notificationsGranted)
                        ReadinessLine("Специальные возможности", accessibilityGranted)
                        TextButton(onClick = onRequestMic) { Text("Запросить доступ к микрофону") }
                        TextButton(onClick = onRequestNotifications) { Text("Разрешить уведомления") }
                        TextButton(onClick = onOpenAccessibility) { Text("Включить специальные возможности") }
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
private fun MainPage(
    messages: List<ChatMessage>, input: String, onInputChange: (String) -> Unit,
    busy: Boolean, voiceRunning: Boolean, pulse: Float, onVoiceToggle: () -> Unit,
    onSend: () -> Unit
) {
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        CoreVisual(pulse, Modifier.fillMaxSize())
        Column(
            Modifier.fillMaxSize()
                .padding(horizontal = 18.dp)
                .padding(top = 18.dp, bottom = 8.dp)
        ) {
            Spacer(Modifier.weight(.28f))
            LazyColumn(
                Modifier.weight(.58f).fillMaxWidth().padding(horizontal = 4.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                if (messages.isEmpty()) {
                    item {
                        Text(
                            "Я на связи. Скажите «Джарвис» или введите команду.",
                            color = Color(0xFFB7CDD4),
                            fontSize = 15.sp
                        )
                    }
                }
                items(messages) { msg ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            msg.role,
                            color = if (msg.role == "Вы") Muted else Cyan,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(msg.content, color = Color(0xFFF0FAFC), fontSize = 15.sp)
                    }
                }
                if (busy) item { Text("Джарвис обрабатывает запрос…", color = Cyan, fontSize = 12.sp) }
            }
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                BasicTextField(
                    value = input,
                    onValueChange = onInputChange,
                    modifier = Modifier.weight(1f)
                        .background(Color(0xCC08151C), RoundedCornerShape(22.dp))
                        .padding(horizontal = 18.dp, vertical = 15.dp),
                    enabled = !busy,
                    singleLine = true,
                    decorationBox = { inner ->
                        if (input.isBlank()) Text("Сообщение Джарвису…", color = Muted)
                        inner()
                    }
                )
                Button(
                    onClick = onSend,
                    enabled = !busy && input.isNotBlank(),
                    shape = CircleShape,
                    contentPadding = PaddingValues(14.dp)
                ) { Text("➤") }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                TextButton(onClick = onVoiceToggle) {
                    Text(if (voiceRunning) "Голос активен · выключить" else "Включить голос", color = Cyan)
                }

            }
        }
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
    mic: Boolean, notifications: Boolean, accessibility: Boolean, voice: Boolean,
    refresh: () -> Unit, requestMic: () -> Unit, requestNotifications: () -> Unit, openAccessibility: () -> Unit,
    requestExtendedPermissions: () -> Unit, requestAllFiles: () -> Unit,
    diagnosticsText: String, diagnosticsRunning: Boolean, onRunDiagnostics: () -> Unit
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
    var benchmarkRunning by remember { mutableStateOf(false) }
    var benchmarkText by remember { mutableStateOf("Сравнительный тест Gemma ещё не запускался.") }
    val app = context.applicationContext as JarvisApplication
    val benchmarkRunner = remember { GemmaBenchmarkRunner(context, app.localModel) }
    var paidEnabled by remember { mutableStateOf(app.llmClient.isPaidEnabled()) }
    var enabledCloud by remember { mutableStateOf(app.llmClient.enabledCloudModels()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(8_000)
            device = monitor.snapshot()
            paidEnabled = app.llmClient.isPaidEnabled()
            enabledCloud = app.llmClient.enabledCloudModels()
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        CoreVisual(0f, Modifier.fillMaxSize())
        Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp)
            .padding(top = 30.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Column {
                Text("Статистика", color = Color.White, fontSize = 29.sp, fontWeight = FontWeight.Bold)
                Text("Текущее состояние системы", color = Muted, fontSize = 12.sp)
            }
            Text(if (device.thermalStatus in listOf("Высокая температура", "Критическая температура", "Аварийный уровень", "Защита от перегрева")) "● Есть предупреждение" else "● Система стабильна", color = if (device.thermalStatus in listOf("Высокая температура", "Критическая температура", "Аварийный уровень", "Защита от перегрева")) Color(0xFFFFB45C) else Color(0xFF42E69A), fontSize = 11.sp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MetricTile("CPU", device.processCpuPercent?.let { "$it%" } ?: "—", "Процесс Джарвиса", Modifier.weight(1f))
            MetricTile("ОЗУ", "${String.format(java.util.Locale.US, "%.1f", device.availableRamMb / 1024.0)} / ${String.format(java.util.Locale.US, "%.1f", device.totalRamMb / 1024.0)} ГБ", "Свободно / всего", Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BatteryMetricTile(
                percent = device.batteryPercent,
                charging = device.charging,
                onClick = { showBatteryDetails = true },
                modifier = Modifier.weight(1f)
            )
            MetricTile("Температура", device.batteryTemperatureC?.let { String.format(java.util.Locale.US, "%.1f °C", it) } ?: "—", "Батарея · Android: ${device.thermalStatus}", Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                StatsPanel("Локальные модели") {
                    GemmaModelCard(GemmaVariant.E2B, e2bInstalled, downloading == GemmaVariant.E2B, downloadProgress, onDownload = {
                        if (downloading == null) scope.launch {
                            downloading = GemmaVariant.E2B; downloadProgress = 0f; downloadMessage = ""
                            try {
                                modelStore.download(GemmaVariant.E2B) { done, total ->
                                    scope.launch(Dispatchers.Main.immediate) { downloadProgress = done.toFloat() / total.coerceAtLeast(1L) }
                                }
                                e2bInstalled = true
                                downloadMessage = "Gemma E2B установлена и проверена."
                            } catch (error: Exception) { downloadMessage = error.message ?: "Ошибка загрузки E2B" }
                            finally { downloading = null }
                        }
                    })
                    GemmaModelCard(GemmaVariant.E4B, e4bInstalled, downloading == GemmaVariant.E4B, downloadProgress, onDownload = {
                        if (downloading == null) scope.launch {
                            downloading = GemmaVariant.E4B; downloadProgress = 0f; downloadMessage = ""
                            try {
                                modelStore.download(GemmaVariant.E4B) { done, total ->
                                    scope.launch(Dispatchers.Main.immediate) { downloadProgress = done.toFloat() / total.coerceAtLeast(1L) }
                                }
                                e4bInstalled = true
                                downloadMessage = "Gemma E4B установлена и проверена."
                            } catch (error: Exception) { downloadMessage = error.message ?: "Ошибка загрузки E4B" }
                            finally { downloading = null }
                        }
                    })
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                StatsPanel("Облачные модели") {
                    ModelStateRow("Gemini", if (CloudModel.GEMINI in enabledCloud) if (device.internetConnected) "Включена · сеть есть" else "Включена · нет сети" else "Выключена / нет ключа")
                    ModelStateRow("Groq", if (CloudModel.GROQ in enabledCloud) if (device.internetConnected) "Включён · сеть есть" else "Включён · нет сети" else "Выключен / нет ключа")
                    ModelStateRow("GPT", if (paidEnabled && CloudModel.GPT in enabledCloud) if (device.internetConnected) "Включён · сеть есть" else "Включён · нет сети" else "Выключен")
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) {
                StatsPanel("Устройство") {
                    InfoLine("Память", "${String.format(java.util.Locale.US, "%.1f", device.freeStorageGb)} / ${String.format(java.util.Locale.US, "%.1f", device.totalStorageGb)} ГБ свободно / всего")
                    InfoLine("Интернет", if (device.internetConnected) "Подключён" else "Нет подключения")
                    InfoLine("Микрофон", if (mic) "Доступен" else "Нет доступа")
                    InfoLine("Спец. возможности", if (accessibility) "Включены" else "Выключены")
                    InfoLine("Уведомления", if (notifications) "Разрешены" else "Нет разрешения")
                    TextButton(onClick = requestExtendedPermissions) { Text("Настроить контакты, звонки и медиа", color = Cyan) }
                    TextButton(onClick = requestAllFiles) { Text("Настроить доступ ко всем файлам", color = Cyan) }
                }
            }
            Column(Modifier.weight(1f)) {
                StatsPanel("Активность") {
                    InfoLine("Голосовой сервис", if (voice) "Работает" else "Остановлен")
                    InfoLine("Тепловой статус", device.thermalStatus)
                    InfoLine("Свободная RAM", "${device.availableRamMb} МБ")
                }
            }
        }
        if (device.thermalStatus in listOf("Повышенная температура", "Высокая температура", "Критическая температура", "Аварийный уровень", "Защита от перегрева")) {
            Surface(color = Color(0xFF321B12), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                Text("Телефон сообщает: ${device.thermalStatus.lowercase()}. Джарвис предупреждает о нагреве; охлаждение остаётся под вашим контролем.", color = Color(0xFFFFC08A), modifier = Modifier.padding(12.dp), fontSize = 12.sp)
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
        AlertDialog(
            onDismissRequest = { showBatteryDetails = false },
            title = { Text("Батарея") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    InfoLine("Заряд", device.batteryPercent?.let { "$it%" } ?: "Нет данных")
                    InfoLine("Состояние", if (device.charging) "Заряжается" else "Не заряжается")
                    InfoLine("Здоровье батареи", device.batteryHealth)
                    InfoLine("Температура", device.batteryTemperatureC?.let {
                        String.format(java.util.Locale.US, "%.1f °C", it)
                    } ?: "Нет данных")
                    Text(
                        "Процент износа: недоступен через стандартный интерфейс Android. Джарвис не будет подставлять приблизительное значение.",
                        color = Muted,
                        fontSize = 11.sp
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showBatteryDetails = false }) { Text("Закрыть") }
            }
        )
    }
    if (showTestPanel) {
        AlertDialog(
            onDismissRequest = { showTestPanel = false },
            title = { Text("Тестирование Джарвиса") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(diagnosticsText, color = Color.White)
                    Text(benchmarkText, color = Muted, fontSize = 11.sp)
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(
                        enabled = !benchmarkRunning,
                        onClick = {
                            scope.launch {
                                benchmarkRunning = true
                                benchmarkText = "Тестирую E2B и E4B по очереди. Не закрывайте приложение."
                                try {
                                    val results = benchmarkRunner.run(GemmaBenchmarkRunner.DEFAULT_TEST_PROMPT)
                                    benchmarkText = results.joinToString("\\n\\n") { result ->
                                        val duration = result.elapsedMs?.let { (it / 1000.0).toString() + " с" } ?: "нет ответа"
                                        result.variant.title + ": " + duration +
                                            "\\nRAM до/после: " + result.availableRamBeforeMb + " / " + result.availableRamAfterMb + " МБ" +
                                            (result.failure?.let { "\\nПричина: " + it } ?: "") +
                                            (result.answer?.let { "\\nОтвет: " + it.take(500) } ?: "")
                                    }
                                } catch (error: Exception) {
                                    benchmarkText = "Ошибка тестирования: " + (error.message ?: error.javaClass.simpleName)
                                } finally { benchmarkRunning = false }
                            }
                        }
                    ) { Text(if (benchmarkRunning) "Тест…" else "Сравнить Gemma") }
                    TextButton(onClick = { showTestPanel = false }) { Text("Закрыть") }
                }
            }
        )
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
        color = Color(0xB80B1C2B),
        shape = RoundedCornerShape(18.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF1B5B80).copy(alpha = .55f))
    ) {
        Row(
            Modifier.padding(12.dp).heightIn(min = 70.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("⚡", color = if (charging) Color(0xFF42E69A) else Muted, fontSize = 25.sp)
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(percent?.let { "$it%" } ?: "—", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text(if (charging) "Зарядка" else "Батарея", color = Muted, fontSize = 10.sp)
            }
        }
    }
}

@Composable
private fun MetricTile(title: String, value: String, subtitle: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        color = Color(0xB80B1C2B),
        shape = RoundedCornerShape(18.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF1B5B80).copy(alpha = .55f))
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(title, color = Cyan, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Text(value, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text(subtitle, color = Muted, fontSize = 9.sp, maxLines = 2)
        }
    }
}

@Composable
private fun StatsPanel(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        color = Color(0xB80A1B2A),
        shape = RoundedCornerShape(16.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF1B5B80).copy(alpha = .5f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            content()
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
        Text(label, color = Muted, fontSize = 9.sp)
        Text(value, color = Color.White, fontSize = 10.sp)
    }
}

@Composable
private fun StatusCard(title: String, ok: Boolean, detail: String, action: () -> Unit) {
    Surface(color = Panel, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().border(1.dp, Cyan.copy(alpha = .18f), RoundedCornerShape(14.dp))) {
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
private fun AnalyticsPage(messages: List<ChatMessage>, modelPerformance: String, onRate: (Int) -> Unit) {
    val context = LocalContext.current
    val settings = remember { ModelSettingsStore(context) }
    val initial = remember { settings.snapshot() }
    var paidEnabled by remember { mutableStateOf(initial.paidEnabled) }
    var apiKey by remember { mutableStateOf(initial.apiKey) }
    var draftKey by remember { mutableStateOf(initial.apiKey) }
    var editingKey by remember { mutableStateOf(initial.apiKey.isBlank()) }
    var geminiEnabled by remember { mutableStateOf(initial.geminiEnabled) }
    var geminiKey by remember { mutableStateOf(initial.geminiApiKey) }
    var groqEnabled by remember { mutableStateOf(initial.groqEnabled) }
    var groqKey by remember { mutableStateOf(initial.groqApiKey) }
    var providerDialog by remember { mutableStateOf<String?>(null) }
    var providerDraft by remember { mutableStateOf("") }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .background(Color.Black).padding(horizontal = 16.dp)
            .padding(top = 34.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Аналитика", color = Color.White, fontSize = 29.sp, fontWeight = FontWeight.Bold)
        Text("Оценка работы и развитие Джарвиса", color = Muted, fontSize = 12.sp)

        Surface(
            color = Color(0xB80A1B2A), shape = RoundedCornerShape(16.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF1B5B80).copy(alpha = .5f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("ОЦЕНКА ВЫПОЛНЕННЫХ ЗАДАЧ", color = Cyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Text("Оцените последнюю выполненную задачу. Оценка сохраняется локально.", color = Color.White, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    (1..5).forEach { score ->
                        TextButton(onClick = { onRate(score) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                            Text(score.toString(), color = Cyan, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                Text("Сообщений в текущем сеансе: ${messages.size}", color = Muted, fontSize = 10.sp)
            }
        }
        AnalyticsSuggestion("НОВЫЕ НАВЫКИ", "Предложения появятся после анализа повторяющихся задач и выявления полезных автоматизаций.")
        AnalyticsSuggestion("РАСШИРЕНИЕ ВОЗМОЖНОСТЕЙ", "Джарвис сможет предложить новые разрешения, если для конкретной задачи обнаружит реальную необходимость. Самостоятельно их не включает.")
        AnalyticsSuggestion("ОШИБКИ И НЕРЕШЁННЫЕ ВОПРОСЫ", "Здесь будут собираться повторяющиеся сбои, ограничения моделей и задачи, требующие вашего решения.")
        Surface(
            color = Color(0xB80A1B2A), shape = RoundedCornerShape(16.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF1B5B80).copy(alpha = .5f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("БЕСПЛАТНЫЕ ОБЛАЧНЫЕ МОДЕЛИ", color = Cyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Gemini", color = Color.White, fontSize = 12.sp)
                        Text(if (geminiKey.isBlank()) "API-ключ не добавлен" else "Ключ сохранён зашифрованно", color = Muted, fontSize = 9.sp)
                    }
                    Switch(checked = geminiEnabled, onCheckedChange = { geminiEnabled = it; settings.setGeminiEnabled(it) }, enabled = geminiKey.isNotBlank())
                    TextButton(onClick = { providerDraft = geminiKey; providerDialog = "Gemini" }) { Text("Ключ", color = Cyan) }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Groq", color = Color.White, fontSize = 12.sp)
                        Text(if (groqKey.isBlank()) "API-ключ не добавлен" else "Ключ сохранён зашифрованно", color = Muted, fontSize = 9.sp)
                    }
                    Switch(checked = groqEnabled, onCheckedChange = { groqEnabled = it; settings.setGroqEnabled(it) }, enabled = groqKey.isNotBlank())
                    TextButton(onClick = { providerDraft = groqKey; providerDialog = "Groq" }) { Text("Ключ", color = Cyan) }
                }
            }
        }
        Surface(
            color = Color(0xB80A1B2A), shape = RoundedCornerShape(16.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF1B5B80).copy(alpha = .5f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)) {
                        Text("GPT · ПЛАТНАЯ МОДЕЛЬ", color = Cyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Text("Равноправная модель; по умолчанию выключена", color = Muted, fontSize = 10.sp)
                    }
                    Switch(
                        checked = paidEnabled,
                        onCheckedChange = { paidEnabled = it; settings.setPaidEnabled(it) },
                        enabled = apiKey.isNotBlank()
                    )
                }
                if (!editingKey) {
                    Text(if (apiKey.isBlank()) "Ключ не добавлен" else "Ключ сохранён локально · значение скрыто", color = Muted, fontSize = 11.sp)
                    TextButton(onClick = { draftKey = apiKey; editingKey = true }) {
                        Text(if (apiKey.isBlank()) "Добавить API-ключ" else "Изменить API-ключ", color = Cyan)
                    }
                } else {
                    OutlinedTextField(
                        value = draftKey,
                        onValueChange = { draftKey = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("OpenAI API key") },
                        singleLine = true,
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = {
                            apiKey = draftKey.trim()
                            settings.setApiKey(apiKey)
                            if (apiKey.isBlank()) { paidEnabled = false; settings.setPaidEnabled(false) }
                            editingKey = false
                        }) { Text("Сохранить", color = Cyan) }
                        TextButton(onClick = { draftKey = apiKey; editingKey = false }) { Text("Отмена", color = Muted) }
                    }
                }
            }
        }
        Text("Измерения производительности: $modelPerformance", color = Muted, fontSize = 10.sp)
    }
    if (providerDialog != null) {
        AlertDialog(
            onDismissRequest = { providerDialog = null },
            title = { Text("API-ключ " + providerDialog) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = providerDraft,
                        onValueChange = { providerDraft = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Ключ " + providerDialog) },
                        singleLine = true,
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation()
                    )
                    Text("Ключ будет храниться зашифрованно на этом устройстве. Бесплатные лимиты определяет провайдер.", color = Muted, fontSize = 10.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    when (providerDialog) {
                        "Gemini" -> {
                            geminiKey = providerDraft.trim()
                            geminiEnabled = geminiKey.isNotBlank()
                            settings.setGeminiApiKey(geminiKey)
                            if (geminiKey.isBlank()) { geminiEnabled = false; settings.setGeminiEnabled(false) }
                        }
                        "Groq" -> {
                            groqKey = providerDraft.trim()
                            groqEnabled = groqKey.isNotBlank()
                            settings.setGroqApiKey(groqKey)
                            if (groqKey.isBlank()) { groqEnabled = false; settings.setGroqEnabled(false) }
                        }
                    }
                    providerDialog = null
                }) { Text("Сохранить") }
            },
            dismissButton = { TextButton(onClick = { providerDialog = null }) { Text("Отмена") } }
        )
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
