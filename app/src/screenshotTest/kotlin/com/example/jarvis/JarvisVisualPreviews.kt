package com.example.jarvis

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.android.tools.screenshot.PreviewTest
import com.example.jarvis.database.ArchiveEntryEntity
import com.example.jarvis.database.ArchiveSettingsStore
import com.example.jarvis.device.DeviceSnapshot
import com.example.jarvis.selfdev.SelfDevelopmentHub
import com.example.jarvis.selfdev.SelfDevelopmentUiState
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val PreviewCyan = Color(0xFF55E6F2)
private val PreviewMuted = Color(0xFF8BAAB3)

@PreviewTest
@Preview(name = "01 Главный экран", widthDp = 393, heightDp = 852, showBackground = true, backgroundColor = 0xFF000000)
@Composable
fun JarvisMainScreenScreenshot() {
    MaterialTheme {
        MainPage(
            messages = listOf(
                ChatMessage("Джарвис", "Привет."),
                ChatMessage("Вы", "Какая сегодня погода?"),
                ChatMessage("Джарвис", "Сегодня облачно, без осадков. Ветер 3 м/с.")
            ),
            input = "", onInputChange = {}, busy = false, pulse = 0f, onSend = {}
        )
    }
}

@PreviewTest
@Preview(name = "01b Главный экран · альбомная", widthDp = 852, heightDp = 393, showBackground = true, backgroundColor = 0xFF000000)
@Composable
fun JarvisMainScreenLandscapeScreenshot() {
    MaterialTheme {
        MainPage(
            messages = listOf(
                ChatMessage("Джарвис", "Готов к работе."),
                ChatMessage("Вы", "Покажи состояние системы."),
                ChatMessage("Джарвис", "Все основные компоненты доступны.")
            ),
            input = "", onInputChange = {}, busy = false, pulse = 1.2f,
            onSend = {}
        )
    }
}

@PreviewTest
@Preview(name = "02 Статистика", widthDp = 393, heightDp = 852, showBackground = true, backgroundColor = 0xFF000000)
@Composable
fun JarvisStatisticsVisualScreenshot() {
    MaterialTheme {
        Column(
            Modifier.fillMaxSize().background(Color.Black).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Статистика", color = Color.White, fontSize = 29.sp)
                Spacer(Modifier.weight(1f))
                Text("● Система стабильна", color = Color(0xFF42E69A), fontSize = 10.sp, maxLines = 1, softWrap = false)
            }
            Row(Modifier.fillMaxWidth().height(700.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Column(Modifier.weight(.92f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    MetricTile("Батарея", "—", "Нет данных", Modifier.weight(1f))
                    MetricTile("Температура батареи", "—", "Тепловой статус · —", Modifier.weight(1f))
                    MetricTile("Нагрузка", "—", "Процесс Джарвиса", Modifier.weight(1f))
                }
                JarvisFigure(Modifier.weight(1.08f).fillMaxHeight())
                Column(Modifier.weight(.92f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    StatsPanel("Система") {
                        listOf("Сервис" to "Остановлен", "Интернет" to "Нет сети", "Микрофон" to "Нет доступа").forEach { (name, state) ->
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(name, color = Color.White, fontSize = 11.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, maxLines = 1, softWrap = false)
                                Text(state, color = PreviewMuted, fontSize = 9.sp, maxLines = 1, softWrap = false)
                            }
                        }
                    }
                    StatsPanel("Модели AI") {
                        listOf(
                            "Gemma E2B" to "Не установлена",
                            "Gemma E4B" to "Не установлена",
                            "Gemini" to "Выключена",
                            "Groq" to "Выключен",
                            "GPT" to "Выключен"
                        ).forEach { (name, state) ->
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(name, color = Color.White, fontSize = 11.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, maxLines = 1, softWrap = false)
                                Text(state, color = PreviewMuted, fontSize = 9.sp, maxLines = 1, softWrap = false)
                            }
                        }
                        Text("Производительность", color = PreviewCyan, fontSize = 8.sp, maxLines = 1, softWrap = false)
                    }
                    StatsPanel("Память") {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("ОЗУ занято / всего", color = PreviewMuted, fontSize = 9.sp, maxLines = 1, softWrap = false)
                            Text("—", color = Color.White, fontSize = 10.sp)
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("Память занята / всего", color = PreviewMuted, fontSize = 9.sp, maxLines = 1, softWrap = false)
                            Text("—", color = Color.White, fontSize = 10.sp)
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StatsPanel("СЕТЬ", Modifier.weight(1f)) { Text("НЕТ СЕТИ", color = Color.White, fontSize = 10.sp, maxLines = 1, softWrap = false) }
                StatsPanel("ГОЛОС", Modifier.weight(1f)) { Text("ОСТАНОВЛЕН", color = Color.White, fontSize = 10.sp, maxLines = 1, softWrap = false) }
                StatsPanel("ДОСТУП", Modifier.weight(1f)) { Text("ОТКЛЮЧЁН", color = Color.White, fontSize = 10.sp, maxLines = 1, softWrap = false) }
            }
        }
    }
}

@PreviewTest
@Preview(name = "03 Аналитика", widthDp = 393, heightDp = 852, showBackground = true, backgroundColor = 0xFF000000)
@Composable
fun JarvisAnalyticsVisualScreenshot() {
    MaterialTheme {
        Column(
            Modifier.fillMaxSize().background(Color.Black).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Аналитика", color = Color.White, fontSize = 29.sp)
            Text("Качество работы и развитие Джарвиса", color = PreviewMuted, fontSize = 12.sp)
            Row(Modifier.fillMaxWidth().height(290.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Column(Modifier.weight(.92f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AnalyticsMiniPanel("Прогресс задач", "—", "выполнено")
                    AnalyticsMiniPanel("Сильные стороны", "0", "подтверждено")
                }
                JarvisAnalyticsBust(Modifier.weight(1.2f).fillMaxHeight())
                Column(Modifier.weight(.92f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AnalyticsMiniPanel("Предложения", "0", "по навыкам")
                    AnalyticsMiniPanel("Слабые стороны", "1", "обнаружено")
                }
            }
            StatsPanel("Оценка задачи") {
                Text("Оцените последнюю выполненную задачу. Оценка сохраняется локально.", color = Color.White, fontSize = 10.sp, maxLines = 1, softWrap = false)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    (1..5).forEach { score ->
                        Text("★".repeat(score), color = PreviewCyan, fontSize = 12.sp)
                    }
                }
                Text("Средняя оценка: пока нет данных · Завершено: 0 · Ошибок: 0", color = PreviewMuted, fontSize = 10.sp)
            }
        }
    }
}

@PreviewTest
@Preview(name = "04 Фон-комната", widthDp = 393, heightDp = 852, showBackground = true, backgroundColor = 0xFF000000)
@Composable
fun JarvisRoomBackdropVisualScreenshot() {
    MaterialTheme {
        Box(Modifier.fillMaxSize()) {
            JarvisRoomBackdrop(Modifier.fillMaxSize())
        }
    }
}

@PreviewTest
@Preview(name = "05 Архив-шкаф (финальное состояние)", widthDp = 393, heightDp = 852, showBackground = true, backgroundColor = 0xFF000000)
@Composable
fun ArchivePassageVisualScreenshot() {
    MaterialTheme {
        Box(Modifier.fillMaxSize()) {
            ArchivePassageRoomCanvas(Modifier.fillMaxSize())
            ArchivePassageContent(
                dayDates = listOf("05.12.2026", "04.12.2026", "03.12.2026"),
                nightDates = listOf("05.12.2026", "04.12.2026", "03.12.2026"),
                usedBytes = 312_000_000_000L,
                totalBytes = 512_000_000_000L,
                portrait = true,
                selectedDate = LocalDate.of(2026, 12, 5),
                onDay = {}, onNight = {}, onCallsMenu = {}, onDismiss = {}
            )
        }
    }
}

@PreviewTest
@Preview(name = "06 Архив · список записей", widthDp = 393, heightDp = 852, showBackground = true, backgroundColor = 0xFF000000)
@Composable
fun ArchiveBrowserVisualScreenshot() {
    val entries = listOf(
        ArchiveEntryEntity(id = 1, category = "DAY", title = "Разговор с Джарвисом", content = "Пример расшифровки разговора.", createdAt = 1_765_000_000_000L),
        ArchiveEntryEntity(id = 2, category = "CALL", title = "Телефонный разговор", content = "Пример расшифровки звонка.", createdAt = 1_765_100_000_000L)
    )
    MaterialTheme {
        Box(Modifier.fillMaxSize()) {
            ArchiveBrowserRoomCanvas(Modifier.fillMaxSize())
            ArchiveBrowserContent(
                landscape = false,
                storage = DeviceSnapshot(
                    processCpuPercent = null, availableRamMb = 0, totalRamMb = 0,
                    freeStorageGb = 200.0, totalStorageGb = 512.0,
                    batteryPercent = null, charging = false, batteryTemperatureC = null,
                    thermalStatus = "", internetConnected = false
                ),
                usedPercent = 61,
                selectedDate = LocalDate.of(2026, 12, 5),
                dateFormatter = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale("ru")),
                selectedFilter = "Все",
                audioEntry = entries.first(),
                playingId = null,
                isPlaying = false,
                playerDurationMs = 0,
                selectedEntry = entries.first(),
                loading = false,
                error = null,
                visibleEntries = entries,
                onDay = {}, onNight = {}, onPreviousDay = {}, onNextDay = {},
                onOpenCalendar = {}, onPlayAudio = {}, onFilterSelected = {},
                onSelectEntry = {}, onFavorite = {}, onPlayEntry = {}, onDismiss = {}
            )
        }
    }
}

@PreviewTest
@Preview(name = "07 Архив · настройки и шифрование", widthDp = 393, heightDp = 500, showBackground = true, backgroundColor = 0xFF000000)
@Composable
fun ArchiveSettingsPanelVisualScreenshot() {
    MaterialTheme {
        Box(Modifier.fillMaxSize().background(Color.Black).padding(12.dp)) {
            ArchiveSettingsPanelContent(
                period = ArchiveSettingsStore.ActivePeriod.SIX_MONTHS,
                compressedSegments = 3,
                compressedSizeKb = 128,
                status = "Старые записи сжимаются, но не удаляются.",
                busy = false,
                encryptionStatus = "Ключ архива готов (Keystore).",
                onPeriodSelected = {},
                onCompactNow = {}
            )
        }
    }
}

@PreviewTest
@Preview(name = "08 Аналитика · альбомная", widthDp = 852, heightDp = 393, showBackground = true, backgroundColor = 0xFF000000)
@Composable
fun JarvisAnalyticsLandscapeVisualScreenshot() {
    MaterialTheme {
        Column(
            Modifier.fillMaxSize().background(Color.Black).padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Аналитика", color = Color.White, fontSize = 29.sp)
            Text("Качество работы и развитие Джарвиса", color = PreviewMuted, fontSize = 12.sp)
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                JarvisRoomBackdrop(Modifier.fillMaxSize())
                Row(Modifier.fillMaxWidth().height(290.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        AnalyticsProgressPanel(
                            days = listOf("Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс").map { Triple(it, 0, 0) },
                            total = 0,
                            successful = 0
                        )
                        StatsPanel("Сильные стороны") {
                            Text("Пока нет подтверждённых сильных сторон", color = Color.White, fontSize = 10.sp)
                        }
                    }
                    JarvisCoreOrb(Modifier.weight(.85f).fillMaxHeight())
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatsPanel("Предложения по навыкам") {
                            Text("Пока нет предложений", color = Color.White, fontSize = 10.sp)
                        }
                        StatsPanel("Слабые стороны") {
                            Text("Пока нет выявленных проблем", color = Color.White, fontSize = 10.sp)
                        }
                    }
                }
            }
        }
    }
}

@PreviewTest
@Preview(name = "06 Саморазвитие", widthDp = 393, heightDp = 852, showBackground = true, backgroundColor = 0xFF000000)
@Composable
fun SelfDevelopmentHubScreenshot() {
    MaterialTheme {
        SelfDevelopmentHub(
            taskText = "",
            onTaskTextChange = {},
            state = SelfDevelopmentUiState(),
            onSubmit = {},
            onCancel = {},
            onApprovePlan = {},
            onApplyPatch = {},
            onRunChecks = {},
            onBuild = {},
            onInstall = {},
            onToggleCloud = {},
            onGrantCloudConsent = {},
            onSelectWorkspace = {}
        )
    }
}
