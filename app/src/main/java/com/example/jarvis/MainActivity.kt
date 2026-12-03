package com.example.jarvis

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
    private var pendingPlan by mutableStateOf<List<PendingJarvisAction>>(emptyList())
    private var setupVisible by mutableStateOf(false)
    private var micGranted by mutableStateOf(false)
    private var notificationsGranted by mutableStateOf(true)
    private var accessibilityGranted by mutableStateOf(false)
    private var diagnosticsText by mutableStateOf("Диагностика ещё не запускалась.")
    private var diagnosticsRunning by mutableStateOf(false)

    private val microphonePermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            micGranted = granted
            if (granted) startVoiceService()
            setupVisible = !micGranted || !accessibilityGranted || !notificationsGranted
        }

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            notificationsGranted = granted
            setupVisible = !micGranted || !accessibilityGranted || !notificationsGranted
        }

    private val voiceResponseReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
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
                    onRefresh = { refreshReadiness() },
                    diagnosticsText = diagnosticsText,
                    diagnosticsRunning = diagnosticsRunning,
                    onRunDiagnostics = { runDiagnostics() },
                    onVoiceToggle = {
                        if (voiceRunning) stopVoiceService() else requestMicrophoneAndStart()
                    },
                    onSend = { sendCurrentMessage() },
                    onRate = { score -> sendMessage("Оценка $score") },
                    modelPerformance = jarvis.llmClient.performanceSummary()
                )
                if (pendingPlan.isNotEmpty()) {
                    AlertDialog(
                        onDismissRequest = { pendingPlan = emptyList() },
                        title = { Text("Подтверждение сценария") },
                        text = { Text(pendingPlan.mapIndexed { i, a -> "${i + 1}. ${a.description}" }.joinToString("\n")) },
                        confirmButton = {
                            TextButton(onClick = {
                                val approved = pendingPlan
                                pendingPlan = emptyList()
                                lifecycleScope.launch { executePlan(approved) }
                            }) { Text("Подтвердить") }
                        },
                        dismissButton = {
                            TextButton(onClick = { pendingPlan = emptyList() }) { Text("Отмена") }
                        }
                    )
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        refreshReadiness()
        ContextCompat.registerReceiver(
            this, voiceResponseReceiver, IntentFilter(JarvisVoiceService.ACTION_RESPONSE),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    override fun onResume() {
        super.onResume()
        refreshReadiness()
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
                results += "ElevenLabs config: ${jarvis.tts.configurationStatus()}"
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

    private fun startVoiceService() {
        if (!micGranted) return
        try {
            ContextCompat.startForegroundService(this, Intent(this, JarvisVoiceService::class.java).setAction(JarvisVoiceService.ACTION_START))
            voiceRunning = true
        } catch (e: Exception) {
            voiceRunning = false
            chatMessages.add(ChatMessage("Джарвис", "Не удалось запустить голосовой режим: ${e.message ?: "ошибка Android"}"))
        }
    }

    private fun stopVoiceService() {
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

    private suspend fun processMessage(message: String) {
        if (isBusy) return
        isBusy = true
        chatMessages.add(ChatMessage("Вы", message))
        try {
            val response = jarvis.engine.handleUserMessage(message)
            if (response.message.isNotBlank()) {
                chatMessages.add(ChatMessage("Джарвис", response.message))
                jarvis.tts.speak(response.message)
            }
            if (response.pendingActions.isNotEmpty()) pendingPlan = response.pendingActions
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
                val result = jarvis.engine.executeApprovedAction(item.action)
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
    onRefresh: () -> Unit,
    onVoiceToggle: () -> Unit,
    onSend: () -> Unit,
    onRate: (Int) -> Unit,
    modelPerformance: String,
    diagnosticsText: String,
    diagnosticsRunning: Boolean,
    onRunDiagnostics: () -> Unit
) {
    val pager = rememberPagerState(pageCount = { 3 })
    var pulse by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        while (true) {
            withFrameNanos { pulse = (it / 1_000_000_000f) % 6.28f }
        }
    }
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars).imePadding().background(
        Brush.verticalGradient(listOf(Color(0xFF06151C), Night, Color.Black))
    )) {
        HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { page ->
            when (page) {
                0 -> StatusPage(micGranted, notificationsGranted, accessibilityGranted, voiceRunning, onRefresh, onRequestMic, onRequestNotifications, onOpenAccessibility, diagnosticsText, diagnosticsRunning, onRunDiagnostics)
                1 -> MainPage(messages, input, onInputChange, busy, voiceRunning, pulse, onVoiceToggle, onSend, onRate)
                else -> AnalyticsPage(messages, modelPerformance)
            }
        }
        Row(Modifier.align(Alignment.TopCenter).padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            repeat(3) { index ->
                Box(Modifier.size(if (pager.currentPage == index) 22.dp else 7.dp, 7.dp)
                    .background(if (pager.currentPage == index) Cyan else Muted.copy(alpha = .45f), CircleShape))
            }
        }
        if (setupVisible) {
            AlertDialog(
                onDismissRequest = onSetupDismiss,
                title = { Text("Первоначальная настройка") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Настройте доступы один раз. Android не позволяет приложению самостоятельно включить специальные возможности.")
                        ReadinessLine("Микрофон", micGranted)
                        ReadinessLine("Уведомления", notificationsGranted)
                        ReadinessLine("Специальные возможности", accessibilityGranted)
                        TextButton(onClick = onRequestMic) { Text("Запросить доступ к микрофону") }
                        TextButton(onClick = onRequestNotifications) { Text("Разрешить уведомления") }
                        TextButton(onClick = onOpenAccessibility) { Text("Открыть специальные возможности") }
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
    onSend: () -> Unit, onRate: (Int) -> Unit
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp).padding(top = 26.dp, bottom = 6.dp)) {
        Box(Modifier.weight(.34f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            CoreVisual(pulse, Modifier.fillMaxHeight().fillMaxWidth(.88f))
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("J.A.R.V.I.S.", color = Cyan, fontSize = 21.sp, fontWeight = FontWeight.Light, letterSpacing = 5.sp)
                Text(if (voiceRunning) "VOICE SYSTEM ACTIVE" else "SYSTEM STANDBY", color = Muted, fontSize = 10.sp, letterSpacing = 2.sp)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("ДИАЛОГ", color = Cyan, fontSize = 12.sp, letterSpacing = 3.sp)
            TextButton(onClick = onVoiceToggle) { Text(if (voiceRunning) "ОТКЛЮЧИТЬ ГОЛОС" else "ВКЛЮЧИТЬ ГОЛОС") }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().background(Panel, RoundedCornerShape(18.dp)).border(1.dp, Cyan.copy(alpha = .22f), RoundedCornerShape(18.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (messages.isEmpty()) item { Text("На связи. Обратитесь: «Джарвис, …» или введите команду.", color = Muted) }
            items(messages) { msg ->
                Column {
                    Text(msg.role.uppercase(), color = if (msg.role == "Вы") Muted else Cyan, fontSize = 10.sp, letterSpacing = 1.5.sp)
                    Text(msg.content, color = Color(0xFFE3F4F6), fontSize = 14.sp)
                }
            }
            if (busy) item { Text("АНАЛИЗ ЗАПРОСА…", color = Cyan, fontSize = 11.sp) }
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BasicTextField(value = input, onValueChange = onInputChange, modifier = Modifier.weight(1f).background(Color(0xFF0B2028), RoundedCornerShape(14.dp)).padding(14.dp), enabled = !busy, singleLine = true, decorationBox = { inner ->
                if (input.isBlank()) Text("Введите команду…", color = Muted)
                inner()
            })
            Button(onClick = onSend, enabled = !busy && input.isNotBlank()) { Text("➤") }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            (1..5).forEach { score ->
                TextButton(onClick = { onRate(score) }) { Text("$score", color = Cyan) }
            }
        }
    }
}

@Composable
private fun CoreVisual(pulse: Float, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val radius = size.minDimension * .27f
        drawCircle(Cyan.copy(alpha = .08f), radius * 1.65f, Offset(cx, cy))
        drawCircle(Cyan.copy(alpha = .22f), radius * 1.28f, Offset(cx, cy), style = androidx.compose.ui.graphics.drawscope.Stroke(1.2.dp.toPx()))
        drawCircle(Cyan.copy(alpha = .55f), radius, Offset(cx, cy), style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
        drawCircle(Color(0xFFB7FBFF).copy(alpha = .35f), radius * .62f, Offset(cx, cy), style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
        for (i in 0 until 6) {
            val a = pulse + i * (Math.PI.toFloat() / 3f)
            val x = cx + cos(a) * radius * 1.12f
            val y = cy + sin(a) * radius * 1.12f
            drawLine(Cyan.copy(alpha = .5f), Offset(cx, cy), Offset(x, y), strokeWidth = 1.dp.toPx(), cap = StrokeCap.Round)
            drawCircle(Cyan, 3.dp.toPx(), Offset(x, y))
        }
        drawCircle(Color.White.copy(alpha = .7f), radius * (.22f + .025f * sin(pulse * 2)), Offset(cx, cy))
        for (i in 0 until 48) {
            val a = i * (Math.PI.toFloat() * 2f / 48f)
            val inner = radius * 1.42f
            val outer = inner + if (i % 4 == 0) 10.dp.toPx() else 4.dp.toPx()
            drawLine(Cyan.copy(alpha = if (i % 4 == 0) .65f else .22f),
                Offset(cx + cos(a) * inner, cy + sin(a) * inner),
                Offset(cx + cos(a) * outer, cy + sin(a) * outer), 1.dp.toPx())
        }
    }
}

@Composable
private fun StatusPage(
    mic: Boolean, notifications: Boolean, accessibility: Boolean, voice: Boolean,
    refresh: () -> Unit, requestMic: () -> Unit, requestNotifications: () -> Unit, openAccessibility: () -> Unit,
    diagnosticsText: String, diagnosticsRunning: Boolean, onRunDiagnostics: () -> Unit
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp).padding(top = 42.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("СИСТЕМА", color = Cyan, fontSize = 22.sp, letterSpacing = 4.sp)
        Text("Состояние компонентов и разрешений", color = Muted)
        StatusCard("Микрофон", mic, if (mic) "Доступ разрешён" else "Требуется разрешение", requestMic)
        StatusCard("Уведомления", notifications, if (notifications) "Доступ разрешён" else "Требуется разрешение", requestNotifications)
        StatusCard("Специальные возможности", accessibility, if (accessibility) "Служба включена" else "Нужно включить в настройках Android", openAccessibility)
        StatusCard("Голосовой сервис", voice, if (voice) "Ожидает фразу «Джарвис»" else "Остановлен", refresh)
        StatusCard("OpenRouter — бесплатные модели", true, "Автоматический подбор или выбор одной бесплатной модели; платный маршрут отдельно отключён", refresh)
        StatusCard("Память Room", true, "Локальная база данных приложения", refresh)
        StatusCard("ElevenLabs", true, "При ошибке используется системный синтез речи", refresh)
        OutlinedButton(onClick = refresh) { Text("Обновить разрешения") }
        Button(onClick = onRunDiagnostics, enabled = !diagnosticsRunning) {
            Text(if (diagnosticsRunning) "ВЫПОЛНЯЕТСЯ ПРОВЕРКА…" else "ЗАПУСТИТЬ ПОЛНЫЙ ТЕСТ")
        }
        Surface(color = Panel, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
            Text(diagnosticsText, modifier = Modifier.padding(14.dp), color = Color(0xFFE7F8FA), fontSize = 12.sp)
        }
        Text("Результаты тестов сохраняются в локальную память Room. Секретные ключи никогда не отображаются.", color = Muted, fontSize = 11.sp)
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
private fun AnalyticsPage(messages: List<ChatMessage>, modelPerformance: String) {
    val context = LocalContext.current
    val settings = remember { ModelSettingsStore(context) }
    val initial = remember { settings.snapshot() }
    var settingsOpen by remember { mutableStateOf(false) }
    var selectedMode by remember { mutableStateOf(initial.mode) }
    var selectedModel by remember { mutableStateOf(initial.fixedModel) }
    var paidEnabled by remember { mutableStateOf(initial.paidEnabled) }
    var modelMenuExpanded by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp).padding(top = 42.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Column {
                Text("АНАЛИТИКА", color = Cyan, fontSize = 22.sp, letterSpacing = 4.sp)
                Text("Опыт, сценарии и обратная связь", color = Muted)
            }
            IconButton(onClick = { settingsOpen = true }) { Text("⚙", color = Cyan, fontSize = 26.sp) }
        }
        Surface(color = Panel, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("ОЦЕНКА РЕЗУЛЬТАТА", color = Cyan, letterSpacing = 2.sp)
                Text("После выполнения задачи поставьте оценку от 1 до 5 на главном экране. Джарвис сохранит её в Room и учтёт в следующих сценариях.", color = Color.White)
            }
        }
        Surface(color = Panel, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("СРАВНЕНИЕ ПУТЕЙ", color = Cyan, letterSpacing = 2.sp)
                Text("Джарвис рассматривает несколько способов достижения цели и сравнивает точность, надёжность, число действий, риски и время. Скорость бесплатных моделей оценивается по фактически измеренным ответам, а не по рекламным цифрам.", color = Color.White)
                Text("ИЗМЕРЕННАЯ СКОРОСТЬ МОДЕЛЕЙ", color = Cyan, letterSpacing = 1.sp)
                Text(modelPerformance, color = Muted, fontSize = 12.sp)
            }
        }
        Surface(color = Panel, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("ПОСЛЕДНИЕ СОБЫТИЯ", color = Cyan, letterSpacing = 2.sp)
                Text("Сообщений в текущем сеансе: ${messages.size}", color = Color.White)
                Text("История и оценки хранятся локально. Подробные графики появятся после подключения агрегированных метрик.", color = Muted, fontSize = 12.sp)
            }
        }
    }

    if (settingsOpen) {
        AlertDialog(
            onDismissRequest = { settingsOpen = false },
            title = { Text("Настройки моделей") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("БЕСПЛАТНЫЕ МОДЕЛИ", color = Cyan, fontWeight = FontWeight.Bold)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(
                            selected = selectedMode == ModelSettingsStore.Mode.AUTO,
                            onClick = {
                                selectedMode = ModelSettingsStore.Mode.AUTO
                                settings.setMode(selectedMode)
                            }
                        )
                        Column {
                            Text("Автоматический подбор")
                            Text("Джарвис использует несколько бесплатных моделей и запоминает фактическую скорость ответов.", color = Muted, fontSize = 11.sp)
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(
                            selected = selectedMode == ModelSettingsStore.Mode.FIXED,
                            onClick = {
                                selectedMode = ModelSettingsStore.Mode.FIXED
                                settings.setMode(selectedMode)
                            }
                        )
                        Text("Одна конкретная модель")
                    }
                    Box {
                        OutlinedButton(
                            onClick = { modelMenuExpanded = true },
                            enabled = selectedMode == ModelSettingsStore.Mode.FIXED,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(ModelSettingsStore.FREE_MODELS.firstOrNull { it.id == selectedModel }?.title ?: selectedModel)
                        }
                        DropdownMenu(expanded = modelMenuExpanded, onDismissRequest = { modelMenuExpanded = false }) {
                            ModelSettingsStore.FREE_MODELS.forEach { model ->
                                DropdownMenuItem(
                                    text = { Text(model.title) },
                                    onClick = {
                                        selectedModel = model.id
                                        settings.setFixedModel(model.id)
                                        modelMenuExpanded = false
                                    }
                                )
                            }
                        }
                    }
                    Divider()
                    Text("ПЛАТНАЯ МОДЕЛЬ", color = Cyan, fontWeight = FontWeight.Bold)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Разрешить платные запросы")
                            Text("По умолчанию выключено. Без ручного включения платный API не вызывается, даже если бесплатные модели недоступны.", color = Muted, fontSize = 11.sp)
                        }
                        Switch(checked = paidEnabled, onCheckedChange = {
                            paidEnabled = it
                            settings.setPaidEnabled(it)
                        })
                    }
                    if (paidEnabled) {
                        Text("Внимание: платные запросы разрешены. Отключите переключатель, чтобы вернуться к режиму только бесплатных моделей.", color = Color(0xFFFFB45C), fontSize = 11.sp)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { settingsOpen = false }) { Text("Готово") } }
        )
    }
}
