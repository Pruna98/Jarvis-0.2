package com.example.jarvis

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.jarvis.database.ArchiveEntryEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun ArchiveBrowserDialog(
    app: JarvisApplication,
    onDismiss: () -> Unit
) {
    val categories = listOf("ALL" to "Все", "DAY" to "День", "NIGHT" to "Ночь", "CALL" to "Звонки", "NOTE" to "Заметки")
    var category by remember { mutableStateOf("ALL") }
    var query by remember { mutableStateOf("") }
    var importantOnly by remember { mutableStateOf(false) }
    var entries by remember { mutableStateOf<List<ArchiveEntryEntity>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var refreshKey by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(category, query, importantOnly, refreshKey) {
        loading = true
        error = null
        try {
            entries = withContext(Dispatchers.IO) {
                val found = when {
                    query.isNotBlank() -> app.repository.searchArchive(query, 200)
                    importantOnly -> app.repository.getImportantArchive(200)
                    category != "ALL" -> app.repository.getArchiveByCategory(category, 200)
                    else -> categories.drop(1).flatMap { app.repository.getArchiveByCategory(it.first, 200) }
                        .distinctBy { it.id }.sortedByDescending { it.createdAt }.take(200)
                }
                found.filter { item ->
                    (category == "ALL" || item.category == category) &&
                        (!importantOnly || item.important)
                }.take(200)
            }
        } catch (e: Exception) {
            error = e.message ?: "Не удалось прочитать архив"
            entries = emptyList()
        } finally {
            loading = false
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Архив Джарвиса", color = Color.White) },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Поиск по содержимому и контактам") }
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    categories.forEach { (key, label) ->
                        OutlinedButton(onClick = { category = key }, enabled = category != key) {
                            Text(label)
                        }
                    }
                }
                OutlinedButton(
                    onClick = { importantOnly = !importantOnly },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (importantOnly) "★ Только важное · включено" else "☆ Показать важное")
                }
                ArchiveSettingsPanel(app)
                Text(
                    when {
                        loading -> "Загрузка архива…"
                        error != null -> "Ошибка: $error"
                        entries.isEmpty() -> "В этой части архива пока нет записей."
                        else -> "Записей: ${entries.size}"
                    },
                    color = Color(0xFF8BAAB3)
                )
                entries.forEach { entry ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            "${if (entry.important) "★ " else ""}${entry.title}",
                            color = Color(0xFF55E6F2)
                        )
                        val date = remember(entry.createdAt) {
                            SimpleDateFormat("dd.MM.yyyy · HH:mm", Locale.getDefault()).format(Date(entry.createdAt))
                        }
                        Text(
                            "${categoryLabel(entry.category)} · $date" +
                                (entry.contactName?.let { " · $it" } ?: ""),
                            color = Color(0xFF8BAAB3)
                        )
                        Text(entry.content, color = Color.White)
                        TextButton(
                            onClick = {
                                scope.launch {
                                    try {
                                        withContext(Dispatchers.IO) {
                                            app.repository.setArchiveImportant(entry.id, !entry.important)
                                        }
                                        refreshKey++
                                    } catch (e: Exception) {
                                        error = e.message ?: "Не удалось изменить отметку"
                                    }
                                }
                            }
                        ) {
                            Text(
                                if (entry.important) "Убрать из важного" else "Добавить в важное",
                                color = Color(0xFF55E6F2)
                            )
                        }
                    }
                    androidx.compose.material3.HorizontalDivider(color = Color(0x553B6878))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Закрыть", color = Color(0xFF55E6F2)) }
        },
        containerColor = Color(0xFF07131B)
    )
}

private fun categoryLabel(category: String): String = when (category) {
    "DAY" -> "День"
    "NIGHT" -> "Ночь"
    "CALL" -> "Звонок"
    "NOTE" -> "Заметка"
    else -> category
}
