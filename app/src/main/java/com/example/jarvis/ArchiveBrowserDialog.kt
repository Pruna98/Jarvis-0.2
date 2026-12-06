package com.example.jarvis

import android.media.MediaPlayer
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import com.example.jarvis.database.ArchiveEntryEntity
import com.example.jarvis.database.AuditEventEntity
import com.example.jarvis.device.DeviceStateMonitor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val ArchiveCyan = Color(0xFF55E6F2)
private val ArchiveMuted = Color(0xFF8BAAB3)
private val ArchiveBackground = Color(0xFF02080D)
private val ArchivePanel = Color(0xE8071820)

@Composable
internal fun ArchiveBrowserDialog(
    app: JarvisApplication,
    initialSection: String = "DAY",
    initialCallTab: Int = 0,
    onDismiss: () -> Unit
) {
    var section by remember(initialSection) { mutableStateOf(initialSection) }
    var selectedDate by remember { mutableStateOf(LocalDate.now()) }
    var filter by remember { mutableStateOf("Все") }
    var entries by remember { mutableStateOf<List<ArchiveEntryEntity>>(emptyList()) }
    var audits by remember { mutableStateOf<List<AuditEventEntity>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var playingId by remember { mutableStateOf<Long?>(null) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var storage by remember { mutableStateOf(DeviceStateMonitor(app).snapshot()) }
    var refreshKey by remember { mutableIntStateOf(0) }
    val zone = remember { ZoneId.systemDefault() }
    val scope = rememberCoroutineScope()
    val dateFormatter = remember { DateTimeFormatter.ofPattern("d MMMM yyyy", Locale("ru")) }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { player?.stop() }
            runCatching { player?.release() }
            player = null
        }
    }

    LaunchedEffect(section, refreshKey) {
        loading = true
        error = null
        try {
            val result = withContext(Dispatchers.IO) {
                val rows = when (section) {
                    "NIGHT" -> app.repository.getArchiveByCategory("NIGHT", 2000)
                    "CALL" -> app.repository.getArchiveByCategory("CALL", 2000)
                    else -> listOf("DAY", "CALL", "NOTE").flatMap { app.repository.getArchiveByCategory(it, 2000) }
                }
                val logs = if (section == "DAY" || section == "CALL") app.repository.getRecentAuditEvents(2000) else emptyList()
                rows to logs
            }
            entries = result.first
            audits = result.second
            storage = DeviceStateMonitor(app).snapshot()
        } catch (e: Exception) {
            error = e.message ?: "Не удалось прочитать архив"
            entries = emptyList()
            audits = emptyList()
        } finally {
            loading = false
        }
    }

    val dateEntries = entries.filter { row ->
        Instant.ofEpochMilli(row.createdAt).atZone(zone).toLocalDate() == selectedDate
    }
    val visibleEntries = when {
        section == "NIGHT" -> dateEntries.filter { it.title.startsWith("Ночной анализ") }
        section == "CALL" -> dateEntries.filter { filter != "Важное" || it.important }
        filter == "Разговоры" -> dateEntries.filter { it.category == "DAY" }
        filter == "Звонки" -> dateEntries.filter { it.category == "CALL" }
        filter == "Заметки" -> dateEntries.filter { it.category == "NOTE" }
        filter == "Логи" -> emptyList()
        else -> dateEntries
    }.sortedByDescending { it.createdAt }

    val visibleAudits = audits.filter { row ->
        Instant.ofEpochMilli(row.createdAt).atZone(zone).toLocalDate() == selectedDate
    }.sortedByDescending { it.createdAt }
    val actionResults = visibleAudits.filter {
        it.eventType.contains("SUGGEST", true) || it.eventType.contains("DECISION", true) ||
            it.eventType.contains("PROPOSAL", true) || it.eventType.contains("ACTION_ANALYSIS", true) ||
            it.eventType.contains("RECOMMEND", true)
    }
    val dayLogs = if (filter == "Все" || filter == "Логи") visibleAudits else emptyList()
    val usedPercent = if (storage.totalStorageGb > 0) {
        ((storage.totalStorageGb - storage.freeStorageGb) / storage.totalStorageGb * 100).toInt().coerceIn(0, 100)
    } else 0
    val audioEntry = visibleEntries.firstOrNull { !it.audioFilePath.isNullOrBlank() }

    Box(Modifier.fillMaxSize().background(ArchiveBackground)) {
        Canvas(Modifier.fillMaxSize()) {
            val horizon = size.height * .82f
            val cx = size.width / 2f
            for (i in 0..16) {
                val x = size.width * i / 16f
                drawLine(Color(0xFF164958).copy(alpha = .30f), androidx.compose.ui.geometry.Offset(cx + (x - cx) * .06f, horizon), androidx.compose.ui.geometry.Offset(x, size.height), 1f)
            }
            for (i in 1..5) {
                val y = horizon + (size.height - horizon) * (i / 5f) * (i / 5f)
                drawLine(Color(0xFF164958).copy(alpha = .25f), androidx.compose.ui.geometry.Offset(0f, y), androidx.compose.ui.geometry.Offset(size.width, y), 1f)
            }
            drawOval(ArchiveCyan.copy(alpha = .38f), androidx.compose.ui.geometry.Offset(cx - size.width * .32f, size.height * .86f), androidx.compose.ui.geometry.Size(size.width * .64f, size.height * .055f), style = androidx.compose.ui.graphics.drawscope.Stroke(width = 3f))
        }

        Column(Modifier.fillMaxSize().padding(horizontal = 14.dp).padding(top = 12.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("▱", color = ArchiveCyan, fontSize = 29.sp)
                Spacer(Modifier.width(8.dp))
                Text("Архив", color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("ПАМЯТЬ УСТРОЙСТВА", color = ArchiveMuted, fontSize = 7.sp)
                    Text(String.format(Locale("ru"), "%.1f / %.1f ГБ", storage.totalStorageGb - storage.freeStorageGb, storage.totalStorageGb), color = Color.White, fontSize = 11.sp)
                    Box(Modifier.width(112.dp).height(5.dp).clip(CircleShape).background(Color(0xFF173642))) {
                        Box(Modifier.fillMaxWidth(usedPercent / 100f).fillMaxHeight().background(ArchiveCyan, CircleShape))
                    }
                }
                Spacer(Modifier.width(8.dp))
                Text("×", color = ArchiveCyan, fontSize = 28.sp, modifier = Modifier.clickable(onClick = onDismiss).padding(horizontal = 4.dp))
            }

            Row(Modifier.fillMaxWidth().height(116.dp), horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                ArchiveModeCard("☼", "День", "Исходные записи", section == "DAY", Modifier.weight(1f)) { section = "DAY"; filter = "Все" }
                ArchiveCylinder()
                ArchiveModeCard("☾", "Ночь", "Результаты анализа", section == "NIGHT", Modifier.weight(1f)) { section = "NIGHT"; filter = "Все" }
            }

            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(ArchivePanel).border(1.dp, ArchiveCyan.copy(alpha = .65f), RoundedCornerShape(14.dp)).padding(horizontal = 8.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text("‹", color = ArchiveCyan, fontSize = 29.sp, modifier = Modifier.clickable { selectedDate = selectedDate.minusDays(1) }.padding(horizontal = 8.dp))
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("▣  " + selectedDate.format(dateFormatter), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text(if (section == "DAY") "ДНЕВНЫЕ МАТЕРИАЛЫ" else "НОЧНОЙ ОТЧЁТ", color = ArchiveMuted, fontSize = 7.sp)
                }
                Text("›", color = ArchiveCyan, fontSize = 29.sp, modifier = Modifier.clickable { selectedDate = selectedDate.plusDays(1) }.padding(horizontal = 8.dp))
            }

            if (section != "NIGHT") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf("Все", "Разговоры", "Звонки", "Заметки", "Логи").forEach { label ->
                        val selected = filter == label
                        Box(Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).background(if (selected) Color(0xFF123642) else Color(0x9908151C))
                            .border(1.dp, if (selected) ArchiveCyan else Color(0xFF1C4857), RoundedCornerShape(8.dp))
                            .clickable { filter = label }.padding(vertical = 9.dp), contentAlignment = Alignment.Center) {
                            Text(label, color = if (selected) ArchiveCyan else Color.White, fontSize = 8.sp, maxLines = 1)
                        }
                    }
                }
            }

            ArchiveAudioPlayer(audioEntry, playingId != null, onPlay = { entry ->
                val path = entry.audioFilePath ?: return@ArchiveAudioPlayer
                if (!File(path).exists()) {
                    error = "Аудиофайл для этой записи недоступен."
                } else {
                    runCatching {
                        player?.release()
                        player = MediaPlayer().apply {
                            setDataSource(path)
                            setOnCompletionListener { playingId = null }
                            prepare()
                            start()
                        }
                        playingId = entry.id
                    }.onFailure { error = "Не удалось воспроизвести аудио: " + (it.message ?: "ошибка") }
                }
            }, onStop = { runCatching { player?.pause() }; playingId = null })

            if (section == "NIGHT") {
                Text("РЕЗУЛЬТАТЫ АНАЛИЗА ЗАПИСЕЙ", color = ArchiveCyan, fontSize = 9.sp)
                Text("Сам процесс анализа скрыт. Здесь отображаются только его выводы. Исходные аудиозаписи остаются в дневном архиве.", color = ArchiveMuted, fontSize = 9.sp)
            }

            if (loading) {
                Text("Загрузка архива…", color = ArchiveMuted, modifier = Modifier.padding(12.dp))
            } else if (error != null) {
                Text(error ?: "", color = Color(0xFFFFB45C), modifier = Modifier.padding(12.dp))
            } else {
                LazyColumn(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(ArchivePanel)
                    .border(1.dp, ArchiveCyan.copy(alpha = .75f), RoundedCornerShape(16.dp)).padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (section == "NIGHT") {
                        val recordAnalysis = visibleEntries.filterNot { it.title.contains("анализ действий", true) }
                        val actionAnalysis = visibleEntries.filter { it.title.contains("анализ действий", true) }
                        if (recordAnalysis.isNotEmpty()) {
                            item { Text("АНАЛИЗ ЗАПИСЕЙ", color = ArchiveCyan, fontSize = 10.sp, modifier = Modifier.padding(8.dp)) }
                            items(recordAnalysis, key = { "night-record-\${it.id}" }) { ArchiveResultRow(it) }
                        }
                        if (actionAnalysis.isNotEmpty() || actionResults.isNotEmpty()) {
                            item { Text("АНАЛИЗ ДЕЙСТВИЙ · ПРЕДЛОЖЕНИЯ И РЕШЕНИЯ", color = ArchiveCyan, fontSize = 10.sp, modifier = Modifier.padding(8.dp)) }
                            items(actionAnalysis, key = { "night-action-\${it.id}" }) { ArchiveResultRow(it) }
                            items(actionResults, key = { "action-\${it.id}" }) { ArchiveAuditRow(it) }
                        }
                        if (recordAnalysis.isEmpty() && actionAnalysis.isEmpty() && actionResults.isEmpty()) {
                            item { ArchiveEmptyState("Результатов за выбранную дату пока нет", "После ночного анализа здесь появятся итоги, наблюдения и важные выводы") }
                        }
                    } else {
                        if (visibleEntries.isNotEmpty()) {
                            items(visibleEntries, key = { "entry-\${it.id}" }) { entry ->
                                ArchiveEntryRow(entry, playingId == entry.id) {
                                    val path = entry.audioFilePath
                                    if (path.isNullOrBlank() || !File(path).exists()) error = "Аудиофайл для этой записи недоступен."
                                    else runCatching {
                                        player?.release()
                                        player = MediaPlayer().apply {
                                            setDataSource(path)
                                            setOnCompletionListener { playingId = null }
                                            prepare()
                                            start()
                                        }
                                        playingId = entry.id
                                    }.onFailure { error = "Не удалось воспроизвести аудио: " + (it.message ?: "ошибка") }
                                }
                            }
                        }
                        if (dayLogs.isNotEmpty()) {
                            item { Text("СИСТЕМНЫЕ ЛОГИ", color = ArchiveCyan, fontSize = 10.sp, modifier = Modifier.padding(8.dp)) }
                            items(dayLogs, key = { "log-\${it.id}" }) { ArchiveAuditRow(it) }
                        }
                        if (visibleEntries.isEmpty() && dayLogs.isEmpty()) {
                            item { ArchiveEmptyState("Записей за выбранную дату нет", "Здесь будут разговоры, звонки, заметки и системные логи") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ArchiveModeCard(icon: String, title: String, subtitle: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.height(104.dp).clip(RoundedCornerShape(15.dp)).background(if (selected) Color(0xFF0D2934) else Color(0xCC07151D))
        .border(1.dp, ArchiveCyan.copy(alpha = if (selected) .95f else .38f), RoundedCornerShape(15.dp))
        .clickable(onClick = onClick).padding(7.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text(icon, color = ArchiveCyan, fontSize = 25.sp)
        Text(title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Text(subtitle, color = ArchiveMuted, fontSize = 7.sp)
    }
}

@Composable
private fun ArchiveCylinder() {
    Box(Modifier.width(92.dp).height(116.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val top = size.height * .10f
            val bottom = size.height * .90f
            val halfW = size.width * .37f
            drawRoundRect(Color(0xFF0B2732).copy(alpha = .68f), androidx.compose.ui.geometry.Offset(cx-halfW, top), androidx.compose.ui.geometry.Size(halfW*2, bottom-top), cornerRadius = androidx.compose.ui.geometry.CornerRadius(18f), style = androidx.compose.ui.graphics.drawscope.Stroke(2f))
            drawOval(ArchiveCyan.copy(alpha = .85f), androidx.compose.ui.geometry.Offset(cx-halfW, top-5f), androidx.compose.ui.geometry.Size(halfW*2, 14f), style = androidx.compose.ui.graphics.drawscope.Stroke(2f))
            drawOval(ArchiveCyan.copy(alpha = .8f), androidx.compose.ui.geometry.Offset(cx-halfW, bottom-8f), androidx.compose.ui.geometry.Size(halfW*2, 14f), style = androidx.compose.ui.graphics.drawscope.Stroke(2f))
            drawLine(ArchiveCyan.copy(alpha = .25f), androidx.compose.ui.geometry.Offset(cx, top), androidx.compose.ui.geometry.Offset(cx, bottom), 1f)
            drawCircle(ArchiveCyan.copy(alpha = .14f), size.width * .25f, androidx.compose.ui.geometry.Offset(cx, size.height * .50f))
        }
        Text("J", color = ArchiveCyan, fontSize = 30.sp)
    }
}

@Composable
private fun ArchiveAudioPlayer(entry: ArchiveEntryEntity?, playing: Boolean, onPlay: (ArchiveEntryEntity) -> Unit, onStop: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp)).background(ArchivePanel).border(1.dp, ArchiveCyan.copy(alpha = .8f), RoundedCornerShape(15.dp)).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(46.dp).clip(CircleShape).border(2.dp, ArchiveCyan, CircleShape).clickable(enabled = entry != null) {
            if (playing) onStop() else entry?.let(onPlay)
        }, contentAlignment = Alignment.Center) {
            Text(if (playing) "Ⅱ" else "▶", color = ArchiveCyan, fontSize = 22.sp)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(entry?.title ?: "Аудиозапись не выбрана", color = Color.White, fontSize = 10.sp, maxLines = 1)
            Canvas(Modifier.fillMaxWidth().height(24.dp)) {
                for (i in 0 until 48) {
                    val amp = (0.18f + ((i * 17) % 29) / 35f) * size.height
                    val x = size.width * i / 48f
                    drawLine(ArchiveCyan.copy(alpha = .8f), androidx.compose.ui.geometry.Offset(x, (size.height-amp)/2), androidx.compose.ui.geometry.Offset(x, (size.height+amp)/2), 2f, StrokeCap.Round)
                }
            }
            Box(Modifier.fillMaxWidth().height(3.dp).clip(CircleShape).background(Color(0xFF24515C)))
        }
        Text("00:00", color = ArchiveMuted, fontSize = 9.sp)
    }
}

@Composable
private fun ArchiveEntryRow(entry: ArchiveEntryEntity, playing: Boolean, onPlay: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            Box(Modifier.size(38.dp).clip(RoundedCornerShape(9.dp)).background(Color(0xFF102E39)), contentAlignment = Alignment.Center) {
                Text(when(entry.category) { "CALL" -> "☎"; "NOTE" -> "▤"; else -> "●" }, color = ArchiveCyan, fontSize = 18.sp)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(entry.title, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                val stamp = DateTimeFormatter.ofPattern("HH:mm · dd.MM.yyyy", Locale("ru")).format(Instant.ofEpochMilli(entry.createdAt).atZone(ZoneId.systemDefault()))
                Text(stamp + (entry.contactName?.let { " · " + it } ?: ""), color = ArchiveMuted, fontSize = 9.sp)
            }
            if (!entry.audioFilePath.isNullOrBlank()) {
                Text(if (playing) "Ⅱ" else "▶", color = ArchiveCyan, fontSize = 19.sp, modifier = Modifier.clickable(onClick = onPlay).padding(8.dp))
            }
        }
        Text(entry.content, color = Color(0xFFD8E8EC), fontSize = 10.sp, modifier = Modifier.padding(start = 47.dp, top = 5.dp))
        HorizontalDivider(color = Color(0x553B6878))
    }
}

@Composable
private fun ArchiveResultRow(entry: ArchiveEntryEntity) {
    Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(entry.title, color = ArchiveCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Text(entry.content, color = Color.White, fontSize = 11.sp)
        HorizontalDivider(color = Color(0x553B6878))
    }
}

@Composable
private fun ArchiveAuditRow(event: AuditEventEntity) {
    Column(Modifier.fillMaxWidth().padding(9.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(event.eventType.replace('_', ' '), color = ArchiveCyan, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
        Text(event.detail, color = Color.White, fontSize = 10.sp)
        HorizontalDivider(color = Color(0x553B6878))
    }
}

@Composable
private fun ArchiveEmptyState(title: String, subtitle: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 28.dp, horizontal = 12.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("▱", color = ArchiveCyan, fontSize = 42.sp)
        Text(title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Text(subtitle, color = ArchiveMuted, fontSize = 11.sp)
    }
}
