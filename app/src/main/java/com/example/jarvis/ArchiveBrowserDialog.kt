package com.example.jarvis

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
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
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

private val ArchiveCyan = Color(0xFF55E6F2)
private val ArchiveMuted = Color(0xFF8BAAB3)

@Composable
internal fun ArchiveBrowserDialog(
    app: JarvisApplication,
    initialSection: String = "DAY",
    initialCallTab: Int = 0,
    onDismiss: () -> Unit
) {
    var section by remember(initialSection) { mutableStateOf(initialSection) }
    var callTab by remember(initialCallTab) { mutableIntStateOf(initialCallTab.coerceIn(0, 2)) }
    var selectedContact by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var selectedDate by remember { mutableStateOf(LocalDate.now()) }
    var entries by remember { mutableStateOf<List<ArchiveEntryEntity>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var refreshKey by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val yearMonth = remember(selectedDate.year, selectedDate.monthValue) {
        YearMonth.of(selectedDate.year, selectedDate.monthValue)
    }

    LaunchedEffect(section, query, refreshKey) {
        loading = true
        error = null
        try {
            entries = withContext(Dispatchers.IO) {
                val category = if (section == "CALL") "CALL" else section
                if (query.isNotBlank()) {
                    app.repository.searchArchive(query, 500).filter { it.category == category }
                } else if (section == "CALL") {
                    app.repository.getArchiveByCategory("CALL", 500)
                } else {
                    app.repository.getArchiveByCategory(category, 500)
                }
            }
        } catch (e: Exception) {
            error = e.message ?: "Не удалось прочитать архив"
            entries = emptyList()
        } finally {
            loading = false
        }
    }

    val contacts = remember(entries) {
        entries.mapNotNull { it.contactName?.takeIf(String::isNotBlank) }.distinct().sorted()
    }
    val visibleEntries = remember(entries, section, callTab, contacts, selectedContact, selectedDate) {
        when {
            section == "CALL" && callTab == 0 -> entries.filter { entry ->
                val date = Date(entry.createdAt).toInstant().atZone(ZoneId.systemDefault()).toLocalDate()
                date == selectedDate
            }
            section == "CALL" && callTab == 1 -> entries.filter { selectedContact == null || it.contactName == selectedContact }
            section == "CALL" && callTab == 2 -> entries.filter { it.important }
            section != "CALL" -> entries.filter { entry ->
                val date = Date(entry.createdAt).toInstant().atZone(ZoneId.systemDefault()).toLocalDate()
                date == selectedDate
            }
            else -> entries
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Архив Джарвиса", color = Color.White) },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 590.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ArchiveTab("День", section == "DAY") { section = "DAY"; query = "" }
                    ArchiveTab("Ночь", section == "NIGHT") { section = "NIGHT"; query = "" }
                    ArchiveTab("Звонки", section == "CALL") { section = "CALL"; query = "" }
                }

                if (section == "CALL") {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        ArchiveTab("По датам", callTab == 0) { callTab = 0; selectedContact = null }
                        ArchiveTab("По контактам", callTab == 1) { callTab = 1; selectedContact = null }
                        ArchiveTab("Важное", callTab == 2) { callTab = 2; selectedContact = null }
                    }
                    if (callTab == 1) {
                        Text("Контакты", color = ArchiveMuted)
                        OutlinedButton(onClick = { selectedContact = null }, modifier = Modifier.fillMaxWidth()) {
                            Text(if (selectedContact == null) "Все контакты" else "Показать все контакты", color = ArchiveCyan)
                        }
                        if (contacts.isEmpty()) Text("Контактов в архиве пока нет.", color = ArchiveMuted)
                        contacts.forEach { contact ->
                            OutlinedButton(
                                onClick = { selectedContact = contact },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text(contact, color = ArchiveCyan) }
                        }
                    } else if (callTab == 0) {
                        Text("Звонки за выбранную дату", color = ArchiveMuted)
                        Text("Год: ${selectedDate.year}", color = Color.White)
                        Slider(
                            value = selectedDate.year.toFloat(),
                            onValueChange = { selectedDate = selectedDate.withYear(it.toInt().coerceIn(2020, LocalDate.now().year + 1)) },
                            valueRange = 2020f..(LocalDate.now().year + 1).toFloat(),
                            steps = (LocalDate.now().year - 2020).coerceAtLeast(0)
                        )
                        Text("Месяц: ${selectedDate.monthValue}", color = Color.White)
                        Slider(
                            value = selectedDate.monthValue.toFloat(),
                            onValueChange = {
                                val month = it.toInt().coerceIn(1, 12)
                                selectedDate = selectedDate.withDayOfMonth(1).withMonth(month)
                                    .withDayOfMonth(selectedDate.dayOfMonth.coerceAtMost(YearMonth.of(selectedDate.year, month).lengthOfMonth()))
                            },
                            valueRange = 1f..12f,
                            steps = 10
                        )
                        Text("День: ${selectedDate.dayOfMonth}", color = Color.White)
                        Slider(
                            value = selectedDate.dayOfMonth.toFloat(),
                            onValueChange = { selectedDate = selectedDate.withDayOfMonth(it.toInt().coerceIn(1, yearMonth.lengthOfMonth())) },
                            valueRange = 1f..yearMonth.lengthOfMonth().toFloat(),
                            steps = (yearMonth.lengthOfMonth() - 2).coerceAtLeast(0)
                        )
                        CalendarGrid(selectedDate, yearMonth) { selectedDate = it }
                    } else {
                        Text("Звонки, отмеченные как важные", color = ArchiveMuted)
                    }
                } else {
                    Text(
                        if (section == "DAY") "Левый шкаф · День" else "Правый шкаф · Ночь",
                        color = ArchiveCyan
                    )
                    Text("Выбор даты", color = ArchiveMuted)
                    Text("Год: ${selectedDate.year}", color = Color.White)
                    Slider(
                        value = selectedDate.year.toFloat(),
                        onValueChange = { selectedDate = selectedDate.withYear(it.toInt().coerceIn(2020, LocalDate.now().year + 1)) },
                        valueRange = 2020f..(LocalDate.now().year + 1).toFloat(),
                        steps = (LocalDate.now().year - 2020).coerceAtLeast(0)
                    )
                    Text("Месяц: ${selectedDate.monthValue}", color = Color.White)
                    Slider(
                        value = selectedDate.monthValue.toFloat(),
                        onValueChange = {
                            val month = it.toInt().coerceIn(1, 12)
                            selectedDate = selectedDate.withDayOfMonth(1).withMonth(month)
                                .withDayOfMonth(selectedDate.dayOfMonth.coerceAtMost(YearMonth.of(selectedDate.year, month).lengthOfMonth()))
                        },
                        valueRange = 1f..12f,
                        steps = 10
                    )
                    Text("День: ${selectedDate.dayOfMonth}", color = Color.White)
                    Slider(
                        value = selectedDate.dayOfMonth.toFloat(),
                        onValueChange = {
                            selectedDate = selectedDate.withDayOfMonth(
                                it.toInt().coerceIn(1, yearMonth.lengthOfMonth())
                            )
                        },
                        valueRange = 1f..yearMonth.lengthOfMonth().toFloat(),
                        steps = (yearMonth.lengthOfMonth() - 2).coerceAtLeast(0)
                    )
                    CalendarGrid(selectedDate, yearMonth) { selectedDate = it }
                    Text(
                        selectedDate.format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale("ru"))),
                        color = ArchiveCyan
                    )
                }

                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Поиск по архиву") }
                )
                ArchiveSettingsPanel(app)
                Text(
                    when {
                        loading -> "Загрузка архива…"
                        error != null -> "Ошибка: $error"
                        visibleEntries.isEmpty() -> "Для выбранного раздела пока нет записей."
                        else -> "Записей: ${visibleEntries.size}"
                    },
                    color = ArchiveMuted
                )
                visibleEntries.forEach { entry ->
                    Surface(
                        color = Color(0xFF0A202B),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text(
                                "${if (entry.important) "★ " else ""}${entry.title}",
                                color = ArchiveCyan
                            )
                            val date = remember(entry.createdAt) {
                                DateTimeFormatter.ofPattern("dd.MM.yyyy · HH:mm", Locale.getDefault())
                                    .format(Date(entry.createdAt).toInstant().atZone(ZoneId.systemDefault()))
                            }
                            Text(
                                date + (entry.contactName?.let { " · $it" } ?: ""),
                                color = ArchiveMuted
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
                                Text(if (entry.important) "Убрать из важного" else "Добавить в важное", color = ArchiveCyan)
                            }
                        }
                    }
                    HorizontalDivider(color = Color(0x553B6878))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Закрыть", color = ArchiveCyan) }
        },
        containerColor = Color(0xFF07131B)
    )
}

@Composable
private fun ArchiveTab(label: String, selected: Boolean, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, enabled = !selected) {
        Text(label, color = if (selected) ArchiveCyan else ArchiveMuted)
    }
}

@Composable
private fun CalendarGrid(selected: LocalDate, month: YearMonth, onSelect: (LocalDate) -> Unit) {
    val firstOffset = (month.atDay(1).dayOfWeek.value - 1)
    val totalCells = ((firstOffset + month.lengthOfMonth() + 6) / 7) * 7
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            listOf("Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс").forEach {
                Text(it, color = ArchiveMuted)
            }
        }
        (0 until totalCells step 7).forEach { start ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                (start until start + 7).forEach { cell ->
                    val day = cell - firstOffset + 1
                    if (day in 1..month.lengthOfMonth()) {
                        val date = month.atDay(day)
                        TextButton(onClick = { onSelect(date) }) {
                            Text(
                                day.toString(),
                                color = if (date == selected) ArchiveCyan else Color.White
                            )
                        }
                    } else {
                        Text(" ", modifier = Modifier.padding(8.dp))
                    }
                }
            }
        }
    }
}

