package com.example.jarvis

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.material3.MaterialTheme
import com.android.tools.screenshot.PreviewTest
import io.github.sceneview.rememberEngine
import io.github.sceneview.rememberModelLoader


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
            onOpenArchive = {}, sceneEngine = engine, sceneModelLoader = modelLoader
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
            voiceRunning = true, onSend = {}, onOpenArchive = {},
            sceneEngine = engine, sceneModelLoader = modelLoader
        )
    }
}

// Statistics, analytics and archive are validated from the running app in androidTest; no mock screen previews are used.
