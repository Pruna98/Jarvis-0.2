package com.example.jarvis

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color

// Визуальные решения владельца (2026-12-14): никаких комнат, сфер и робота.
// Фон везде чёрный целиком; остались чат и текстовые модули.
// Имена функций сохранены, чтобы не ломать вызовы на экранах.

internal const val RoomHorizonFraction = .68f

internal val SeamLine = Color(0xFF22BBD2).copy(alpha = .18f)

@Composable
internal fun JarvisRoomBackdrop(modifier: Modifier = Modifier) {
    Box(modifier.background(Color.Black))
}

@Composable
internal fun JarvisRoomFloorGrid(modifier: Modifier = Modifier) {
    Box(modifier)
}

@Composable
internal fun JarvisRoomPlatformGlow(modifier: Modifier = Modifier) {
    Box(modifier)
}

@Composable
internal fun MainScreenBackdrop(modifier: Modifier = Modifier) {
    Box(modifier.background(Color.Black))
}

/** Ядро-сфера удалено по решению владельца: изображения больше нет. */
@Composable
internal fun JarvisCoreImage(modifier: Modifier = Modifier) {
    Box(modifier)
}
