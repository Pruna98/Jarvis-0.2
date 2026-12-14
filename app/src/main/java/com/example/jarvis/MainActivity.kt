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
import com.example.jarvis.ai.GemmaFileInspection
import com.example.jarvis.ai.CloudModel
import com.example.jarvis.selfdev.SelfDevelopmentHub
import com.example.jarvis.selfdev.SelfDevelopmentStage
import com.example.jarvis.selfdev.SelfDevelopmentTask
import com.example.jarvis.selfdev.SelfDevelopmentUiState
import com.example.jarvis.selfdev.SelfDevelopmentCoordinator
import com.example.jarvis.selfdev.LocalModelGateway
import com.example.jarvis.selfdev.CloudModelGateway
import com.example.jarvis.selfdev.OnDeviceBuildRunner
import com.example.jarvis.selfdev.AndroidApkVerifier
import com.example.jarvis.selfdev.CheckState
import com.example.jarvis.ai.QwenModelStore
import com.example.jarvis.ai.QwenVerifyWorker
import com.example.jarvis.accessibility.BankGuard
import com.example.jarvis.accessibility.BankGuardPanel
import com.example.jarvis.ai.QwenModelSpec
import com.example.jarvis.ai.QwenInspection
import com.example.jarvis.ai.QwenLocalModelEngine
import com.example.jarvis.selfdev.QwenPreferredGateway
import com.example.jarvis.updater.ApkInstaller
import com.example.jarvis.updater.ApkInstallResult
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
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
    private var accessibilitySetupStep by mutableIntStateOf(0)
    private var diagnosticsText by mutableStateOf("Диагностика ещё не запускалась.")
    private var diagnosticsRunning by mutableStateOf(false)
    private var startupVoiceCheckDone = false
    private var callLogSyncRunning = false
    private val voicePreferences by lazy { getSharedPreferences("jarvis_voice_preferences", MODE_PRIVATE) }
    private val workspacePreferences by lazy { getSharedPreferences("selfdev_workspace", MODE_PRIVATE) }
    private var workspacePath by mutableStateOf<String?>(null)

    private val workspaceLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri == null) return@registerForActivityResult
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (_: Exception) { /* файловый путь ниже важнее URI-разрешения */ }
            val docId = android.provider.DocumentsContract.getTreeDocumentId(uri)
            val resolved = if (docId.startsWith("primary:")) {
                "/storage/emulated/0/" + docId.removePrefix("primary:").trimStart('/')
            } else null
            if (resolved == null) {
                chatMessages.add(ChatMessage("Джарвис", "Папка на внешнем томе не поддерживается: выберите папку во внутренней памяти."))
                return@registerForActivityResult
            }
            workspacePath = resolved
            workspacePreferences.edit()
                .putString("uri", uri.toString())
                .putString("path", resolved)
                .apply()
        }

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
        workspacePath = workspacePreferences.getString("path", null)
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
                    workspacePath = workspacePath,
                    onSelectWorkspace = { workspaceLauncher.launch(null) },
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
    diagnosticsText: String,
    diagnosticsRunning: Boolean,
    onRunDiagnostics: () -> Unit,
    onOpenArchive: () -> Unit = {},
    workspacePath: String? = null,
    onSelectWorkspace: () -> Unit = {}
) {
    val pager = rememberPagerState(initialPage = 0, pageCount = { 4 })
    val hubScope = rememberCoroutineScope()
    var hubTaskText by remember { mutableStateOf("") }
    var hubState by remember { mutableStateOf(SelfDevelopmentUiState()) }
    fun hubMessage(text: String) {
        hubState = hubState.copy(message = text)
    }
    val hubContext = LocalContext.current
    val hubApp = hubContext.applicationContext as JarvisApplication
    val coordinator = remember(workspacePath) {
        workspacePath?.let { path ->
            SelfDevelopmentCoordinator(
                localGateway = QwenPreferredGateway(
                    QwenLocalModelEngine(hubContext),
                    QwenModelStore(hubContext),
                    hubApp.localModel
                ),
                cloudGateway = CloudModelGateway(hubApp.llmClient),
                workspaceRoot = File(path),
                backupsRoot = File(hubContext.filesDir, "selfdev-backups"),
                buildRunner = OnDeviceBuildRunner(),
                apkVerifier = AndroidApkVerifier(
                    hubContext,
                    expectedSignerSha256 = "37:E1:ED:9D:31:ED:44:22:B9:4D:CC:FD:5F:3F:AB:5E:6D:DE:42:88:E7:E8:24:97:A3:C9:F0:6A:A7:9E:C8:0B"
                ),
                installedVersionCode = 600
            ).also { c -> c.onTaskUpdated = { t -> hubApp.repository.saveSelfDevelopmentTask(t) } }
        }
    }
    fun applyHub(task: SelfDevelopmentTask, running: Boolean, message: String?) {
        hubState = SelfDevelopmentUiState(
            task = task,
            workspaceLabel = workspacePath,
            approved = task.planApproved,
            applied = task.appliedBackupId != null,
            running = running,
            staticCheck = if (task.evidence.staticCheckPassed) CheckState.PASSED else CheckState.PENDING,
            independentReview = if (task.evidence.independentReviewDone) CheckState.PASSED else CheckState.PENDING,
            tests = when {
                task.stage == SelfDevelopmentStage.BUILD || task.stage == SelfDevelopmentStage.VERIFY ||
                    task.stage == SelfDevelopmentStage.READY -> CheckState.PASSED
                task.stage == SelfDevelopmentStage.FAILED && task.lastError?.contains("Тесты") == true -> CheckState.FAILED
                else -> CheckState.PENDING
            },
            build = when {
                task.stage == SelfDevelopmentStage.VERIFY || task.stage == SelfDevelopmentStage.READY -> CheckState.PASSED
                task.stage == SelfDevelopmentStage.FAILED && task.lastError?.contains("Сборка") == true -> CheckState.FAILED
                else -> CheckState.PENDING
            },
            apkVerification = if (task.stage == SelfDevelopmentStage.READY) CheckState.PASSED else CheckState.PENDING,
            message = message ?: task.lastError
        )
    }
    LaunchedEffect(Unit) {
        val unfinished = hubApp.repository.getUnfinishedSelfDevelopmentTasks().firstOrNull()
        if (unfinished != null) {
            hubTaskText = unfinished.taskText
            applyHub(unfinished, false, "Возобновлена прерванная задача (стадия ${unfinished.stage}).")
        }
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
            when (page) {
                0 -> SelfDevelopmentHub(
                    taskText = hubTaskText,
                    onTaskTextChange = { hubTaskText = it },
                    state = hubState.copy(workspaceLabel = workspacePath),
                    onSubmit = {
                        if (hubTaskText.isBlank()) return@SelfDevelopmentHub
                        val coord = coordinator
                        if (coord == null) {
                            hubMessage("Сначала выбери папку проекта рабочей копии.")
                            return@SelfDevelopmentHub
                        }
                        hubState = hubState.copy(running = true, message = "Локальная модель анализирует задачу…")
                        hubScope.launch {
                            val base = hubState.task.copy(
                                cloudEnabled = hubState.task.cloudEnabled,
                                cloudConsentGiven = hubState.task.cloudConsentGiven
                            )
                            val analyzed = coord.analyzeAndPlan(hubTaskText.trim(), base)
                            applyHub(
                                analyzed, false,
                                analyzed.lastError ?: "План готов. Проверь план и нажми «Согласовать план»."
                            )
                        }
                    },
                    onCancel = {
                        val cancelled = hubState.task.copy(stage = SelfDevelopmentStage.CANCELLED)
                        hubState = hubState.copy(
                            task = cancelled,
                            running = false,
                            message = "Задача отменена владельцем."
                        )
                        hubScope.launch { hubApp.repository.saveSelfDevelopmentTask(cancelled) }
                    },
                    onApprovePlan = {
                        val coord = coordinator
                        if (coord == null) { hubMessage("Сначала выбери папку проекта рабочей копии."); return@SelfDevelopmentHub }
                        hubState = hubState.copy(running = true, message = "Модель готовит патч, затем независимый валидатор проверяет его…")
                        hubScope.launch {
                            val drafted = coord.draft(coord.approvePlan(hubState.task))
                            applyHub(
                                drafted, false,
                                drafted.lastError ?: "Патч прошёл независимую проверку. Нажми «Применить изменения»."
                            )
                        }
                    },
                    onApplyPatch = {
                        val coord = coordinator
                        if (coord == null) { hubMessage("Сначала выбери папку проекта рабочей копии."); return@SelfDevelopmentHub }
                        hubState = hubState.copy(running = true, message = "Применяю патч с резервной копией…")
                        hubScope.launch {
                            val applied = coord.applyPatch(hubState.task)
                            applyHub(applied, false, applied.lastError ?: "Патч применён, резервная копия создана ${applied.appliedBackupId.orEmpty()}.")
                        }
                    },
                    onRunChecks = {
                        val coord = coordinator
                        if (coord == null) { hubMessage("Сначала выбери папку проекта рабочей копии."); return@SelfDevelopmentHub }
                        hubState = hubState.copy(running = true, message = "Запускаю проверки и сборку…")
                        hubScope.launch {
                            val result = coord.runTestsAndBuild(hubState.task)
                            applyHub(result, false, result.lastError ?: "Готово к установке.")
                        }
                    },
                    onBuild = {
                        val coord = coordinator
                        if (coord == null) { hubMessage("Сначала выбери папку проекта рабочей копии."); return@SelfDevelopmentHub }
                        hubState = hubState.copy(running = true, message = "Запускаю сборку…")
                        hubScope.launch {
                            val result = coord.runTestsAndBuild(hubState.task)
                            applyHub(result, false, result.lastError ?: "Готово к установке.")
                        }
                    },
                    onInstall = {
                        val task = hubState.task
                        val blocker = task.copy(ownerConfirmed = true).installBlocker()
                        if (blocker != null) { hubMessage(blocker); return@SelfDevelopmentHub }
                        val apk = task.apk
                        if (apk == null) { hubMessage("APK не подготовлен."); return@SelfDevelopmentHub }
                        val confirmed = task.copy(ownerConfirmed = true)
                        hubScope.launch { hubApp.repository.saveSelfDevelopmentTask(confirmed) }
                        when (val result = ApkInstaller(hubContext).install(File(apk.path))) {
                            ApkInstallResult.Started -> hubMessage("Системный установщик открыт. Подтверди установку в Android.")
                            ApkInstallResult.PermissionRequired -> {
                                ApkInstaller(hubContext).openInstallPermissionSettings()
                                hubMessage("Нужно разрешение на установку из этого источника. Включи его и нажми ещё раз.")
                            }
                            is ApkInstallResult.Failed -> hubMessage("Установка не запустилась: ${result.reason}")
                        }
                    },
                    onToggleCloud = {
                        hubState = hubState.copy(task = hubState.task.copy(cloudEnabled = !hubState.task.cloudEnabled))
                    },
                    onGrantCloudConsent = {
                        hubState = hubState.copy(task = hubState.task.copy(cloudConsentGiven = true))
                    },
                    onSelectWorkspace = onSelectWorkspace,
                    onNavigate = { target -> hubScope.launch { pager.animateScrollToPage(target) } },
                    onOpenArchive = onOpenArchive
                )
                1 -> StatusPage(micGranted, notificationsGranted, accessibilityGranted, voiceRunning, modelPerformance, onRefresh, onRequestMic, onRequestNotifications, onOpenAccessibility, onRequestExtendedPermissions, onRequestAllFiles, diagnosticsText, diagnosticsRunning, onRunDiagnostics)
                2 -> MainPage(messages, input, onInputChange, busy, pulse, onSend)
                else -> AnalyticsPage(messages, onRate, missingPermissions = buildList {
                    if (!micGranted) add("Микрофон")
                    if (!notificationsGranted) add("Уведомления")
                    if (!accessibilityGranted) add("Спец. возможности")
                })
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
internal fun MainPage(
    messages: List<ChatMessage>, input: String, onInputChange: (String) -> Unit,
    busy: Boolean, pulse: Float, onSend: () -> Unit
) {
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val landscape = maxWidth > maxHeight
        MainScreenBackdrop(Modifier.fillMaxSize())
        Column(
            Modifier.fillMaxSize()
                .padding(horizontal = if (landscape) 18.dp else 20.dp)
                .padding(top = if (landscape) 6.dp else 8.dp, bottom = if (landscape) 8.dp else 12.dp),
            horizontalAlignment = Alignment.Start
        ) {
            Spacer(Modifier.weight(if (landscape) 1.6f else 2.1f))
            LazyColumn(
                modifier = Modifier.fillMaxWidth().widthIn(max = 680.dp).padding(start = if (landscape) 2.dp else 7.dp)
                    .height(if (landscape) 126.dp else 190.dp)
                    ,
                verticalArrangement = Arrangement.spacedBy(if (landscape) 6.dp else 8.dp, Alignment.Bottom),
            ) {
                if (messages.isEmpty()) {
                    item {
                        Text(
                            "Джарвис: Я на связи. Чем могу помочь?",
                            color = Color(0xFFF3F8FC),
                            fontSize = if (landscape) 13.sp else 14.sp,
                            lineHeight = if (landscape) 17.sp else 21.sp
                        )
                    }
                } else {
                    items(messages) { msg ->
                        val speaker = if (msg.role == "Вы") "Ты" else msg.role
                        Text(
                            "$speaker: ${msg.content}",
                            color = Color(0xFFF3F8FC),
                            fontSize = if (landscape) 13.sp else 14.sp,
                            lineHeight = if (landscape) 17.sp else 21.sp
                        )
                    }
                }
                if (busy) item {
                    Text("Джарвис обрабатывает запрос…", color = Cyan, fontSize = if (landscape) 12.sp else 14.sp)
                }
            }
            Spacer(Modifier.weight(if (landscape) .5f else .5f))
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
    Box(modifier)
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
            .heightIn(min = if (portrait) 48.dp else 44.dp)
            .shadow(6.dp, RoundedCornerShape(28.dp))
            ,
        color = Color.Black.copy(alpha = .9f),
        shape = RoundedCornerShape(28.dp),
        shadowElevation = 6.dp,
        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF2FD4E6).copy(alpha = .85f))
    ) {
        Row(
            Modifier.padding(start = 18.dp, end = 7.dp, top = 3.dp, bottom = 3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BasicTextField(
                value = input,
                onValueChange = onInputChange,
                modifier = Modifier.weight(1f).padding(vertical = 9.dp),
                enabled = !busy,
                singleLine = true,
                textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = if (portrait) 15.sp else 14.sp),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(Color.White),
                decorationBox = { inner ->
                    if (input.isBlank()) Text("Введите сообщение...", color = Color(0xFF9AA0A6), fontSize = if (portrait) 15.sp else 13.sp)
                    inner()
                }
            )
            if (input.isNotBlank()) {
                IconButton(onClick = onSend, enabled = !busy) {
                    Text("➤", color = if (!busy) Cyan else Color(0xFF65747B), fontSize = 23.sp)
                }
            }
        }
    }
}

@Composable
private fun MainBackgroundVisual(pulse: Float, modifier: Modifier = Modifier) {
    Box(modifier.background(Color.Black))
}

@Composable
internal fun JarvisFigure(modifier: Modifier = Modifier) {
    Box(modifier)
}

@Composable
internal fun JarvisCoreOrb(modifier: Modifier = Modifier) {
    Box(modifier)
}

@Composable
private fun CoreVisual(pulse: Float, modifier: Modifier = Modifier) {
    Box(modifier)
}

@Composable
private fun StatusPage(
    mic: Boolean, notifications: Boolean, accessibility: Boolean, voice: Boolean, modelPerformance: String,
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
    var showModelPerformance by remember { mutableStateOf(false) }
    var benchmarkRunning by remember { mutableStateOf(false) }
    var benchmarkText by remember { mutableStateOf("Сравнительный тест Gemma ещё не запускался.") }
    val app = context.applicationContext as JarvisApplication
    val benchmarkRunner = remember { GemmaBenchmarkRunner(context, app.localModel) }
    var paidEnabled by remember { mutableStateOf(app.llmClient.isPaidEnabled()) }
    var enabledCloud by remember { mutableStateOf(app.llmClient.enabledCloudModels()) }
    var e2bInspection by remember { mutableStateOf(modelStore.inspect(GemmaVariant.E2B)) }
    var e4bInspection by remember { mutableStateOf(modelStore.inspect(GemmaVariant.E4B)) }
    var lastSnapshotText by remember { mutableStateOf("—") }
    val qwenStore = remember { QwenModelStore(context) }
    var qwenInspection by remember { mutableStateOf(qwenStore.inspect()) }
    var qwenProgress by remember { mutableFloatStateOf(0f) }
    var qwenDownloading by remember { mutableStateOf(false) }
    var qwenVerifying by remember { mutableStateOf(false) }
    var qwenMessage by remember { mutableStateOf("") }
    fun refreshQwen() { qwenInspection = qwenStore.inspect() }
    LaunchedEffect(Unit) {
        QwenVerifyWorker.enqueue(context)
        val progress = qwenStore.queryDownload()
        when {
            progress.isSuccessful && !qwenStore.inspect().isVerified -> {
                qwenVerifying = true
                qwenMessage = "Фоновая загрузка завершена. Проверяю SHA-256…"
                val result = qwenStore.verifyAndInstall()
                qwenVerifying = false
                qwenMessage = result.exceptionOrNull()?.message ?: "Модель Qwen3-8B установлена и проверена."
                refreshQwen()
            }
            progress.isRunning -> {
                qwenDownloading = true
                qwenProgress = progress.fraction
                qwenMessage = "Загрузка продолжается в фоне через системный DownloadManager."
            }
        }
    }
    LaunchedEffect(qwenDownloading) {
        while (qwenDownloading) {
            val progress = qwenStore.queryDownload()
            qwenProgress = progress.fraction
            when {
                progress.isSuccessful -> {
                    qwenDownloading = false
                    qwenVerifying = true
                    qwenMessage = "Загрузка завершена. Проверяю SHA-256…"
                    val result = qwenStore.verifyAndInstall()
                    qwenVerifying = false
                    qwenMessage = result.exceptionOrNull()?.message ?: "Модель Qwen3-8B установлена и проверена."
                    refreshQwen()
                }
                progress.isFailed -> {
                    qwenDownloading = false
                    qwenMessage = "Системная загрузка остановлена с ошибкой. Нажми «Загрузить снова»."
                }
            }
            delay(2000)
        }
    }
    fun refreshModelInspections() {
        e2bInspection = modelStore.inspect(GemmaVariant.E2B)
        e4bInspection = modelStore.inspect(GemmaVariant.E4B)
        e2bInstalled = e2bInspection.isVerified
        e4bInstalled = e4bInspection.isVerified
    }
    fun startModelDownload(variant: GemmaVariant) {
        if (downloading != null) return
        scope.launch {
            downloading = variant
            downloadMessage = "Загрузка ${variant.title}…"
            try {
                modelStore.download(variant) { downloaded, total ->
                    downloadProgress = if (total > 0) downloaded.toFloat() / total else 0f
                }
                downloadMessage = "${variant.title}: загрузка завершена, файл проверен по размеру и SHA-256."
            } catch (error: Exception) {
                downloadMessage = "${variant.title}: ошибка загрузки — ${error.message ?: error.javaClass.simpleName}"
            } finally {
                downloading = null
                refreshModelInspections()
            }
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            device = monitor.snapshot()
            paidEnabled = app.llmClient.isPaidEnabled()
            enabledCloud = app.llmClient.enabledCloudModels()
            refreshModelInspections()
            lastSnapshotText = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale("ru")).format(java.util.Date())
            delay(8_000)
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val portrait = maxHeight > maxWidth
        JarvisRoomBackdrop(Modifier.fillMaxSize())
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 10.dp).padding(top = 18.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Статистика", color = Color.White, fontSize = 29.sp, fontWeight = FontWeight.Bold)
                val hot = device.thermalStatus in listOf("Высокая температура", "Критическая температура", "Аварийный уровень", "Защита от перегрева")
                Text(if (hot) "● Есть предупреждение" else "● Система стабильна", color = if (hot) Color(0xFFFFB45C) else Color(0xFF42E69A), fontSize = 11.sp)
            }
            if (portrait) {
                Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Box(
                        Modifier.fillMaxWidth()
                            .shadow(24.dp, RoundedCornerShape(22.dp))
                            .clip(RoundedCornerShape(22.dp))
                            .background(Brush.verticalGradient(listOf(Color(0xFF142B38), Color(0xFF06131D), Color(0xFF02070C))))
                            .border(1.5.dp, Cyan.copy(alpha = .92f), RoundedCornerShape(22.dp))
                            
                            .padding(8.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.weight(1f).height(2.dp).background(Brush.horizontalGradient(listOf(Color.Transparent, Cyan, Color.Transparent))))
                                Text("СОСТОЯНИЕ СИСТЕМЫ", color = Color(0xFFBDFBFF), fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp, modifier = Modifier.padding(horizontal = 8.dp))
                                Box(Modifier.weight(1f).height(2.dp).background(Brush.horizontalGradient(listOf(Color.Transparent, Cyan, Color.Transparent))))
                            }
                            Row(
                                Modifier.fillMaxWidth().height(700.dp),
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(.92f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                    BatteryMetricTile(device.batteryPercent, device.charging, { showBatteryDetails = true }, Modifier.fillMaxWidth())
                                    MetricTile("Температура батареи", device.batteryTemperatureC?.let { String.format(java.util.Locale.US, "%.1f °C", it) } ?: "—", "Тепловой статус · " + device.thermalStatus, Modifier.fillMaxWidth())
                                    MetricTile("Нагрузка", device.processCpuPercent?.let { "$it%" } ?: "—", "Процесс Джарвиса", Modifier.fillMaxWidth())
                                }
                                Column(Modifier.weight(.92f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                    StatsPanel("Система") {
                                        ModelStateRow("Сервис", if (voice) "Активен" else "Остановлен")
                                        ModelStateRow("Интернет", if (device.internetConnected) "Подключён" else "Нет сети")
                                        ModelStateRow("Микрофон", if (mic) "Доступен" else "Нет доступа")
                                        ModelStateRow("Спец. возможности", if (accessibility) "Включены" else "Выключены")
                                        ModelStateRow("Уведомления", if (notifications) "Разрешены" else "Нет разрешения")
                                    }
                                    BankGuardPanel(remember { BankGuard(context) })
                                    StatsPanel("Модели AI") {
                                        QwenModelCard(qwenInspection, qwenProgress, qwenDownloading, qwenVerifying, qwenMessage, onDownload = {
                                        if (qwenStore.hasSpaceForDownload()) {
                                        qwenStore.enqueueDownload()
                                        QwenVerifyWorker.enqueue(context)
                                        qwenDownloading = true
                                        qwenMessage = "Загрузка идёт через системный DownloadManager и продолжится после закрытия приложения."
                                        } else {
                                        qwenMessage = "Недостаточно места для Qwen3-8B: " + qwenStore.freeSpaceText() + "."
                                        }
                                    }, onCancel = {
                                        qwenStore.cancelDownload()
                                        qwenDownloading = false
                                        qwenMessage = "Загрузка отменена."
                                        refreshQwen()
                                    })
                                        GemmaModelCard(GemmaVariant.E2B, e2bInspection, e2bInstalled, downloading == GemmaVariant.E2B, if (downloading == GemmaVariant.E2B) downloadProgress else 0f) { startModelDownload(GemmaVariant.E2B) }
                                        GemmaModelCard(GemmaVariant.E4B, e4bInspection, e4bInstalled, downloading == GemmaVariant.E4B, if (downloading == GemmaVariant.E4B) downloadProgress else 0f) { startModelDownload(GemmaVariant.E4B) }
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
                                    StatsPanel("Память") {
                                        InfoLine("ОЗУ занято / всего", "${(device.totalRamMb - device.availableRamMb).coerceAtLeast(0)} / ${device.totalRamMb} МБ")
                                        InfoLine("Память занята / всего", String.format(java.util.Locale.US, "%.1f / %.1f ГБ", (device.totalStorageGb - device.freeStorageGb).coerceAtLeast(0.0), device.totalStorageGb))
                                    }
                                }
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        HudStatusTile("СЕТЬ", if (device.internetConnected) "ОНЛАЙН" else "НЕТ СЕТИ", device.internetConnected, Modifier.weight(1f))
                        HudStatusTile("ГОЛОС", if (voice) "АКТИВЕН" else "ОСТАНОВЛЕН", voice, Modifier.weight(1f))
                        HudStatusTile("ДОСТУП", if (accessibility) "РАЗРЕШЁН" else "ОТКЛЮЧЁН", accessibility, Modifier.weight(1f))
                    }
                }
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatsPanel("Состояние устройства") {
                            BatteryMetricTile(device.batteryPercent, device.charging, { showBatteryDetails = true }, Modifier.fillMaxWidth())
                            InfoLine("Температура батареи", device.batteryTemperatureC?.let { String.format(java.util.Locale.US, "%.1f °C", it) } ?: "—")
                            InfoLine("Нагрузка Джарвиса", device.processCpuPercent?.let { "$it%" } ?: "—")
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatsPanel("Система") {
                            ModelStateRow("Снимок устройства", lastSnapshotText)
                            ModelStateRow("Интернет", if (device.internetConnected) "Подключён" else "Нет подключения")
                            ModelStateRow("Голосовой сервис", if (voice) "Работает" else "Остановлен")
                            ModelStateRow("Микрофон", if (mic) "Доступен" else "Нет доступа")
                            ModelStateRow("Спец. возможности", if (accessibility) "Включены" else "Выключены")
                            ModelStateRow("Уведомления", if (notifications) "Разрешены" else "Нет разрешения")
                        }
                        BankGuardPanel(remember { BankGuard(context) })
                        StatsPanel("Модели AI") {
                            QwenModelCard(qwenInspection, qwenProgress, qwenDownloading, qwenVerifying, qwenMessage, onDownload = {
                                        if (qwenStore.hasSpaceForDownload()) {
                                        qwenStore.enqueueDownload()
                                        QwenVerifyWorker.enqueue(context)
                                        qwenDownloading = true
                                        qwenMessage = "Загрузка идёт через системный DownloadManager и продолжится после закрытия приложения."
                                        } else {
                                        qwenMessage = "Недостаточно места для Qwen3-8B: " + qwenStore.freeSpaceText() + "."
                                        }
                                    }, onCancel = {
                                        qwenStore.cancelDownload()
                                        qwenDownloading = false
                                        qwenMessage = "Загрузка отменена."
                                        refreshQwen()
                                    })
                                        GemmaModelCard(GemmaVariant.E2B, e2bInspection, e2bInstalled, downloading == GemmaVariant.E2B, if (downloading == GemmaVariant.E2B) downloadProgress else 0f) { startModelDownload(GemmaVariant.E2B) }
                            GemmaModelCard(GemmaVariant.E4B, e4bInspection, e4bInstalled, downloading == GemmaVariant.E4B, if (downloading == GemmaVariant.E4B) downloadProgress else 0f) { startModelDownload(GemmaVariant.E4B) }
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
                        StatsPanel("Память") {
                            InfoLine("ОЗУ занято / всего", "${(device.totalRamMb - device.availableRamMb).coerceAtLeast(0)} / ${device.totalRamMb} МБ")
                            InfoLine("Память занята / всего", String.format(java.util.Locale.US, "%.1f / %.1f ГБ", (device.totalStorageGb - device.freeStorageGb).coerceAtLeast(0.0), device.totalStorageGb))
                        }
                    }
                }
            }
            if (device.thermalStatus in listOf("Повышенная температура", "Высокая температура", "Критическая температура", "Аварийный уровень", "Защита от перегрева")) {
                Surface(color = Color(0xFF321B12), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                    Text("Телефон сообщает: " + device.thermalStatus.lowercase() + ". Джарвис предупреждает о нагреве; охлаждение остаётся под вашим контролем.", color = Color(0xFFFFC08A), modifier = Modifier.padding(12.dp), fontSize = 12.sp)
                }
            }
            if (downloadMessage.isNotBlank()) Text(downloadMessage, color = Muted, fontSize = 10.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Обновление показателей каждые 8 секунд", color = Muted, fontSize = 10.sp)
                TextButton(onClick = { device = monitor.snapshot(); paidEnabled = app.llmClient.isPaidEnabled(); enabledCloud = app.llmClient.enabledCloudModels(); refreshModelInspections(); lastSnapshotText = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale("ru")).format(java.util.Date()); refresh() }) { Text("Обновить", color = Cyan) }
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
        color = Color(0xFF071722),
        shape = RoundedCornerShape(12.dp),
        shadowElevation = 15.dp,
        border = androidx.compose.foundation.BorderStroke(1.15.dp, Color(0xFF38DFF3).copy(alpha = .72f)),
        modifier = modifier.fillMaxWidth().shadow(10.dp, RoundedCornerShape(12.dp))
    ) {
        Column(
            Modifier.fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color(0xFF284652), Color(0xFF0B202B), Color(0xFF030A10))))
                .border(.7.dp, Color.White.copy(alpha = .13f), RoundedCornerShape(12.dp))
                .padding(horizontal = 8.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text(title, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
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
private fun QwenModelCard(
    inspection: QwenInspection,
    progress: Float,
    downloading: Boolean,
    verifying: Boolean,
    message: String,
    onDownload: () -> Unit,
    onCancel: () -> Unit
) {
    fun gb(bytes: Long): String = String.format(java.util.Locale.US, "%.2f", bytes / 1_000_000_000.0)
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text("Qwen3-8B Q4_K_M (локальная модель)", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        Text(
            when {
                verifying -> "Проверка SHA-256…"
                downloading -> "Фоновая загрузка: ${(progress * 100).toInt()}% · ${gb((progress * QwenModelSpec.EXPECTED_BYTES).toLong())} / ${gb(QwenModelSpec.EXPECTED_BYTES)} ГБ"
                inspection.isVerified -> "Установлена · ${gb(inspection.fileBytes)} ГБ · SHA-256 подтверждён"
                inspection.partBytes > 0 -> "Загружено в фоне: ${gb(inspection.partBytes)} ГБ · возобновится автоматически"
                else -> "Требуется ${gb(QwenModelSpec.EXPECTED_BYTES)} ГБ · загрузка не прервётся при закрытии приложения"
            },
            color = Muted,
            fontSize = 9.sp
        )
        if (downloading || verifying) {
            LinearProgressIndicator(progress = if (verifying) 1f else progress, modifier = Modifier.fillMaxWidth(), color = Cyan)
        }
        if (message.isNotBlank()) {
            Text(message, color = Muted, fontSize = 9.sp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (!inspection.isVerified && !downloading && !verifying) {
                TextButton(onClick = onDownload, contentPadding = PaddingValues(0.dp)) {
                    Text(if (inspection.partBytes > 0) "Загрузить снова" else "Загрузить Qwen3 в фоне", color = Cyan, fontSize = 10.sp)
                }
            }
            if (downloading) {
                TextButton(onClick = onCancel, contentPadding = PaddingValues(0.dp)) {
                    Text("Отменить загрузку", color = Cyan, fontSize = 10.sp)
                }
            }
        }
    }
}

@Composable
private fun GemmaModelCard(
    variant: GemmaVariant,
    inspection: GemmaFileInspection,
    installed: Boolean,
    downloading: Boolean,
    progress: Float,
    onDownload: () -> Unit
) {
    fun gb(bytes: Long): String = String.format(java.util.Locale.US, "%.2f", bytes / 1_000_000_000.0)
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(variant.title, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        Text(
            when {
                downloading -> "Загрузка: ${(progress * 100).toInt()}%"
                installed -> "Установлена · файл ${gb(inspection.actualBytes)} ГБ · SHA-256 подтверждён"
                inspection.exists -> "Файл есть: ${gb(inspection.actualBytes)} из ${gb(inspection.expectedBytes)} ГБ · проверка не пройдена"
                else -> "Файл отсутствует · требуется ${gb(inspection.expectedBytes)} ГБ"
            },
            color = Muted,
            fontSize = 9.sp
        )
        if (downloading) {
            LinearProgressIndicator(progress = progress, modifier = Modifier.fillMaxWidth(), color = Cyan)
        } else if (!installed) {
            TextButton(onClick = onDownload, contentPadding = PaddingValues(0.dp)) {
                Text(if (inspection.exists) "Загрузить заново" else "Загрузить модель", color = Cyan, fontSize = 10.sp)
            }
        } else {
            Text("Контрольная сумма совпадает", color = Color(0xFF42E69A), fontSize = 9.sp)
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
private fun AnalyticsPage(messages: List<ChatMessage>, onRate: (Int) -> Unit, missingPermissions: List<String> = emptyList()) {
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
        if (rated.isNotEmpty()) add("Оценено сценариев: " + rated.size + " · средняя оценка " + String.format(java.util.Locale.US, "%.1f/5", rated.map { it.userRating }.average()))
    }
    val weaknesses = buildList {
        val unresolved = experiences.count { !it.successful && it.userRating == 0 }
        if (unresolved > 0) add("Сценарии без успешного завершения и оценки: " + unresolved)
        if (failed > 0) add("События с ошибками: " + failed)
        val lowRated = experiences.count { it.userRating in 1..2 }
        if (lowRated > 0) add("Сценарии с низкой оценкой (1–2): " + lowRated)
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
        JarvisRoomBackdrop(Modifier.fillMaxSize())
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp).padding(top = 20.dp, bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Аналитика", color = Color.White, fontSize = 29.sp, fontWeight = FontWeight.Bold)
            Text("Качество работы и развитие Джарвиса", color = Muted, fontSize = 12.sp)
            if (portrait) {
                Box(
                    Modifier.fillMaxWidth()
                        .shadow(22.dp, RoundedCornerShape(22.dp))
                        .clip(RoundedCornerShape(22.dp))
                        .background(Brush.verticalGradient(listOf(Color(0xFF102631), Color(0xFF040C13), Color.Black)))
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
                            Column(Modifier.weight(.92f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                AnalyticsMiniPanel("Предложения", skills.count { !it.enabled }.toString(), "по навыкам")
                                AnalyticsMiniPanel("Слабые стороны", weaknesses.size.toString(), "обнаружено")
                            }
                        }
                    }
                }
            } else {
                Row(Modifier.fillMaxWidth().height(290.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        AnalyticsProgressPanel(dailyProgress, experiences.size, successful)
                        AnalyticsListPanel("Сильные стороны", strengths)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        AnalyticsListPanel("Предложения по навыкам", skills.filter { !it.enabled }.take(4).map { it.name }.ifEmpty { listOf("Пока нет предложений") })
                        AnalyticsListPanel("Слабые стороны", weaknesses.ifEmpty { listOf("Пока нет выявленных проблем") })
                    }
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
                    if (missingPermissions.isEmpty()) Text("Предложения по разрешениям: основные разрешения уже выданы (микрофон, уведомления, спец. возможности).", color = Muted, fontSize = 11.sp)
                    else Text("Предложения по разрешениям: выдайте — " + missingPermissions.joinToString(", ") + ". Без них соответствующие функции недоступны.", color = Muted, fontSize = 11.sp)
                }
            }
            StatsPanel("Оценка задачи") {
                if (recentRatings.isEmpty()) Text("Оцените последнюю выполненную задачу. Оценка сохраняется локально.", color = Color.White, fontSize = 11.sp)
                else recentRatings.forEach { item ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(item.goal.take(34), color = Color.White, fontSize = 10.sp, modifier = Modifier.weight(1f))
                        Text("★".repeat(item.userRating) + "☆".repeat(5 - item.userRating), color = Cyan, fontSize = 12.sp)
                    }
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
    Box(modifier)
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
