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
import io.github.sceneview.rememberEngine
import io.github.sceneview.rememberModelLoader

private val PreviewCyan = Color(0xFF55E6F2)
private val PreviewMuted = Color(0xFF8BAAB3)

@PreviewTest
@Preview(name = "01 Главный экран", widthDp = 393, heightDp = 852, showBackground = true, backgroundColor = 0xFF000000)
@Composable
fun JarvisMainScreenScreenshot() {
    val engine = rememberEngine()
    val modelLoader = rememberModelLoader(engine)
    MaterialTheme {
        MainPage(
            messages = listOf(
                ChatMessage("Джарвис", "Привет."),
                ChatMessage("Вы", "Какая сегодня погода?"),
                ChatMessage("Джарвис", "Сегодня облачно, без осадков. Ветер 3 м/с.")
            ),
            input = "", onInputChange = {}, busy = false, pulse = 0f, voiceRunning = true, onSend = {},
            sceneEngine = engine, sceneModelLoader = modelLoader
        )
    }
}

@PreviewTest
@Preview(name = "01b Главный экран · альбомная", widthDp = 852, heightDp = 393, showBackground = true, backgroundColor = 0xFF000000)
@Composable
fun JarvisMainScreenLandscapeScreenshot() {
    val engine = rememberEngine()
    val modelLoader = rememberModelLoader(engine)
    MaterialTheme {
        MainPage(
            messages = listOf(
                ChatMessage("Джарвис", "Готов к работе."),
                ChatMessage("Вы", "Покажи состояние системы."),
                ChatMessage("Джарвис", "Все основные компоненты доступны.")
            ),
            input = "", onInputChange = {}, busy = false, pulse = 1.2f,
            voiceRunning = true, onSend = {},
            sceneEngine = engine, sceneModelLoader = modelLoader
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
                Text("● Система стабильна", color = Color(0xFF42E69A), fontSize = 11.sp)
            }
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Column(Modifier.weight(.92f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    MetricTile("Температура", "36.1 °C", "Батарея · Android: Норма", Modifier.weight(1f))
                    MetricTile("Нагрузка", "28 %", "Процесс Джарвиса", Modifier.weight(1f))
                    StatsPanel("Память", Modifier.weight(1f)) {
                        Text("ОЗУ свободно / всего", color = PreviewMuted)
                        Text("3480 / 11170 МБ", color = Color.White)
                    }
                }
                JarvisFigure(Modifier.weight(1.08f).fillMaxHeight())
                Column(Modifier.weight(.92f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    StatsPanel("Модели AI", Modifier.weight(1.4f)) {
                        listOf("Gemma E2B", "Gemma E4B", "Gemini", "Groq", "GPT").forEach {
                            Text(it, color = Color.White, fontSize = 11.sp)
                            Text("Не установлена / Выключена", color = PreviewMuted, fontSize = 9.sp)
                        }
                    }
                    StatsPanel("Архив", Modifier.weight(.7f)) { Text("Локальный архив", color = Color.White) }
                    StatsPanel("Система", Modifier.weight(.7f)) { Text("Активна", color = PreviewCyan) }
                }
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
            StatsPanel("Прогресс задач") {
                Text("Пока нет завершённых сценариев", color = Color.White)
                Text("Прогресс появится после первых выполненных задач", color = PreviewMuted)
            }
        }
    }
}
