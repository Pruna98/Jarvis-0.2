package com.example.jarvis

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.jarvis.database.ArchiveSettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun ArchiveSettingsPanel(app: JarvisApplication) {
    val scope = rememberCoroutineScope()
    var period by remember { mutableStateOf(app.archiveSettings.getActivePeriod()) }
    var stats by remember { mutableStateOf<Pair<Int, Long>>(0 to 0L) }
    var status by remember { mutableStateOf("Старые записи сжимаются, но не удаляются.") }
    var busy by remember { mutableStateOf(false) }
    var encryptionStatus by remember { mutableStateOf("Проверка ключа архива…") }

    LaunchedEffect(Unit) {
        stats = withContext(Dispatchers.IO) { app.repository.getCompressedArchiveStats() }
        encryptionStatus = withContext(Dispatchers.IO) { app.coordinatorAuthority.archiveKeyStatus() }
    }

    Surface(
        color = Color(0xB80A1B2A),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("АРХИВ · ОБЩАЯ НАСТРОЙКА", color = Color(0xFF55E6F2), style = MaterialTheme.typography.titleSmall)
            Text("Период задаётся для всего архива. По его истечении записи переносятся в сжатое долговременное хранилище; содержимое не удаляется.", color = Color.White, style = MaterialTheme.typography.bodySmall)
            ArchiveSettingsStore.ActivePeriod.values().toList().chunked(2).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { option ->
                        OutlinedButton(
                            onClick = {
                                period = option
                                app.archiveSettings.setActivePeriod(option)
                                status = "Общий период архива: ${option.title.lowercase()}."
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(if (period == option) "✓ ${option.title}" else option.title)
                        }
                    }
                    if (row.size == 1) androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                }
            }
            Text("Сжатых сегментов: ${stats.first} · Размер: ${stats.second / 1024} КБ", color = Color(0xFF8BAAB3), style = MaterialTheme.typography.bodySmall)
            Text("ШИФРОВАНИЕ АРХИВА", color = Color(0xFF55E6F2), style = MaterialTheme.typography.titleSmall)
            Text(encryptionStatus, color = Color(0xFF8BAAB3), style = MaterialTheme.typography.bodySmall)
            Text("Ключами управляет координатор; значение ключа не отображается и не экспортируется.", color = Color(0xFF8BAAB3), style = MaterialTheme.typography.bodySmall)
            Text(status, color = Color(0xFF8BAAB3), style = MaterialTheme.typography.bodySmall)
            TextButton(
                enabled = !busy && period != ArchiveSettingsStore.ActivePeriod.PERMANENT,
                onClick = {
                    busy = true
                    scope.launch {
                        try {
                            val cutoff = app.archiveSettings.getCompressionCutoff()
                            val moved = if (cutoff == null) 0 else withContext(Dispatchers.IO) { app.repository.compactArchive(cutoff) }
                            stats = withContext(Dispatchers.IO) { app.repository.getCompressedArchiveStats() }
                            status = "Перенесено в сжатый архив: $moved записей. Исходное содержимое сохранено."
                        } catch (error: Exception) {
                            status = "Ошибка архивации: ${error.message ?: "неизвестная ошибка"}"
                        } finally { busy = false }
                    }
                }
            ) { Text(if (busy) "Архивация…" else "Выполнить архивацию сейчас", color = Color(0xFF55E6F2)) }
        }
    }
}
