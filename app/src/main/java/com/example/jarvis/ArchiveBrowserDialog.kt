package com.example.jarvis

import android.media.MediaPlayer
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.jarvis.database.ArchiveEntryEntity
import com.example.jarvis.device.DeviceStateMonitor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val ArchiveCyan = Color(0xFF55E6F2)
private val ArchiveGold = Color(0xFFFFC64A)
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
    var selectedDate by remember { mutableStateOf(LocalDate.now()) }
    var calendarOpen by remember { mutableStateOf(false) }
    var drawerMenuOpen by remember { mutableStateOf(false) }
    var drawerFilter by remember(initialSection, initialCallTab) {
        mutableStateOf(when (initialSection) {
            "CALL" -> when (initialCallTab) {
                1 -> "По контакту"
                2 -> "Важное"
                else -> "По дате"
            }
            else -> "По дате"
        })
    }
    var openedCabinet by remember(initialSection, initialCallTab) {
        mutableStateOf(
            when {
                initialSection == "CALL" && initialCallTab == 2 -> "IMPORTANT"
                initialSection == "CALL" -> "CALL"
                else -> null
            }
        )
    }
    var entries by remember { mutableStateOf<List<ArchiveEntryEntity>>(emptyList()) }
    var importantEntries by remember { mutableStateOf<List<ArchiveEntryEntity>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var selectedContact by remember { mutableStateOf<String?>(null) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var playingId by remember { mutableStateOf<Long?>(null) }
    var storage by remember { mutableStateOf(DeviceStateMonitor(app).snapshot()) }
    var refreshKey by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val zone = remember { ZoneId.systemDefault() }
    val monthFormatter = remember { DateTimeFormatter.ofPattern("LLLL yyyy", Locale("ru")) }
    val dateFormatter = remember { DateTimeFormatter.ofPattern("d MMMM yyyy", Locale("ru")) }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { player?.stop() }
            runCatching { player?.release() }
            player = null
        }
    }

    LaunchedEffect(refreshKey) {
        loading = true
        error = null
        try {
            val result = withContext(Dispatchers.IO) {
                val rows = listOf("DAY", "CALL", "NOTE", "NIGHT").flatMap {
                    app.repository.getArchiveByCategory(it, 2000)
                }.distinctBy { it.id }
                val important = app.repository.getImportantArchive(2000)
                rows to important
            }
            entries = result.first
            importantEntries = result.second
            storage = DeviceStateMonitor(app).snapshot()
        } catch (e: Exception) {
            error = e.message ?: "Не удалось прочитать архив"
        } finally {
            loading = false
        }
    }

    val usedPercent = if (storage.totalStorageGb > 0) {
        ((storage.totalStorageGb - storage.freeStorageGb) / storage.totalStorageGb * 100).toInt().coerceIn(0, 100)
    } else 0
    val contacts = entries.filter { it.category == "CALL" }.mapNotNull { it.contactName }.distinct().sorted()
    val dateEntries = entries.filter {
        Instant.ofEpochMilli(it.createdAt).atZone(zone).toLocalDate() == selectedDate
    }

    fun toggleImportant(entry: ArchiveEntryEntity) {
        scope.launch {
            runCatching {
                app.repository.setArchiveImportant(entry.id, !entry.important)
                refreshKey++
            }.onFailure { error = it.message ?: "Не удалось изменить избранное" }
        }
    }

    Box(Modifier.fillMaxSize().background(ArchiveBackground)) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 12.dp).padding(top = 12.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("АРХИВ", color = ArchiveCyan, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                Column(horizontalAlignment = Alignment.End) {
                    Text("ПАМЯТЬ", color = ArchiveMuted, fontSize = 8.sp)
                    Text(
                        String.format(Locale("ru"), "%.1f / %.1f ГБ", storage.totalStorageGb - storage.freeStorageGb, storage.totalStorageGb),
                        color = Color.White, fontSize = 11.sp
                    )
                    LinearProgressIndicator(
                        progress = { usedPercent / 100f },
                        modifier = Modifier.width(112.dp).height(4.dp),
                        color = ArchiveCyan,
                        trackColor = Color(0xFF173642)
                    )
                }
                Text("×", color = ArchiveCyan, fontSize = 27.sp, modifier = Modifier.clickable(onClick = onDismiss).padding(start = 12.dp))
            }

            ArchiveModeCoreHeader()

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                DatePartSelector(selectedDate.dayOfMonth.toString(), Modifier.weight(.7f)) { calendarOpen = true }
                DatePartSelector(selectedDate.month.getDisplayName(java.time.format.TextStyle.FULL, Locale("ru")).replaceFirstChar { it.uppercase() }, Modifier.weight(1.35f)) { calendarOpen = true }
                DatePartSelector(selectedDate.year.toString(), Modifier.weight(.9f)) { calendarOpen = true }
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.Top) {
                Box(Modifier.width(72.dp).height(420.dp)) {
                    Column(
                        Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp)).background(ArchivePanel)
                            .border(1.dp, ArchiveCyan.copy(alpha = .45f), RoundedCornerShape(12.dp))
                            .clickable { drawerMenuOpen = true }.padding(7.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        repeat(3) {
                            Box(Modifier.fillMaxWidth().weight(1f).padding(vertical = 3.dp).clip(RoundedCornerShape(5.dp))
                                .background(Color(0xFF10232B)), contentAlignment = Alignment.Center) {
                                Text("—", color = ArchiveCyan, fontSize = 18.sp)
                            }
                        }
                    }
                    DropdownMenu(expanded = drawerMenuOpen, onDismissRequest = { drawerMenuOpen = false }) {
                        listOf("По дате", "По контакту", "Важное").forEach { item ->
                            DropdownMenuItem(
                                text = { Text(item) },
                                onClick = {
                                    drawerFilter = item
                                    drawerMenuOpen = false
                                    selectedContact = null
                                    openedCabinet = when (item) {
                                        "Важное" -> "IMPORTANT"
                                        "По контакту" -> "CALL"
                                        else -> "DAY"
                                    }
                                }
                            )
                        }
                    }
                }

                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Column(
                        Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(14.dp)).background(ArchivePanel)
                            .border(1.dp, ArchiveCyan.copy(alpha = .7f), RoundedCornerShape(14.dp)).padding(7.dp)
                    ) {
                        LazyColumn(
                            Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items((0..59).toList(), key = { it }) { offset ->
                                val shelfDate = selectedDate.minusDays(offset.toLong())
                                ArchiveShelf(
                                    date = shelfDate,
                                    selected = shelfDate == selectedDate,
                                    onDay = { openedCabinet = "DAY"; selectedDate = shelfDate },
                                    onNight = { openedCabinet = "NIGHT"; selectedDate = shelfDate }
                                )
                            }
                        }
                    }
                    Text(
                        "Прокрутите полки вверх или вниз, чтобы перейти к другим датам",
                        color = ArchiveMuted, fontSize = 8.sp,
                        modifier = Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                }
            }

            if (loading) Text("Загрузка архива…", color = ArchiveMuted, fontSize = 11.sp)
            if (error != null) Text(error ?: "", color = ArchiveGold, fontSize = 10.sp)
        }
    }

    if (calendarOpen) {
        ArchiveDatePickerDialog(
            selectedDate = selectedDate,
            onSelect = { selectedDate = it; calendarOpen = false },
            onDismiss = { calendarOpen = false }
        )
    }

    openedCabinet?.let { mode ->
        val source = when (mode) {
            "IMPORTANT" -> importantEntries
            "CALL" -> entries.filter { it.category == "CALL" }
            "NIGHT" -> dateEntries.filter { it.category == "NIGHT" }
            else -> dateEntries.filter { it.category in setOf("DAY", "NOTE", "CALL") }
        }
        val visible = when {
            mode == "IMPORTANT" -> source
            mode == "CALL" && drawerFilter == "По контакту" && selectedContact != null ->
                source.filter { it.contactName == selectedContact }
            mode == "CALL" && drawerFilter == "По дате" -> source.filter {
                Instant.ofEpochMilli(it.createdAt).atZone(zone).toLocalDate() == selectedDate
            }
            mode == "CALL" -> source
            else -> source
        }.sortedByDescending { it.createdAt }

        AlertDialog(
            onDismissRequest = { openedCabinet = null },
            containerColor = Color(0xFF07151D),
            title = {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(
                        when (mode) {
                            "IMPORTANT" -> "Важное"
                            "CALL" -> "Записи звонков"
                            "NIGHT" -> "Ночной архив"
                            "DAY" -> "Архив за дату"
                            else -> "Дневной архив"
                        },
                        color = ArchiveCyan, fontWeight = FontWeight.Bold
                    )
                    Text(selectedDate.format(dateFormatter), color = ArchiveMuted, fontSize = 11.sp)
                    if (mode == "CALL" && drawerFilter == "По контакту") {
                        var contactMenu by remember { mutableStateOf(false) }
                        Box {
                            Text(
                                selectedContact ?: "Выбрать контакт ▾",
                                color = ArchiveGold,
                                modifier = Modifier.clickable { contactMenu = true }.padding(vertical = 5.dp)
                            )
                            DropdownMenu(expanded = contactMenu, onDismissRequest = { contactMenu = false }) {
                                contacts.forEach { contact ->
                                    DropdownMenuItem(text = { Text(contact) }, onClick = {
                                        selectedContact = contact
                                        contactMenu = false
                                    })
                                }
                            }
                        }
                    }
                }
            },
            text = {
                if (visible.isEmpty()) {
                    Text("Записей в этом разделе пока нет.", color = ArchiveMuted)
                } else {
                    LazyColumn(Modifier.heightIn(max = 430.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(visible, key = { it.id }) { entry ->
                            ArchiveEntryCard(
                                entry = entry,
                                playing = playingId == entry.id,
                                onFavorite = { toggleImportant(entry) },
                                onPlay = {
                                    val path = entry.audioFilePath
                                    if (path.isNullOrBlank() || !File(path).exists()) {
                                        error = "Аудиофайл для этой записи недоступен."
                                    } else runCatching {
                                        player?.release()
                                        player = MediaPlayer().apply {
                                            setDataSource(path)
                                            setOnCompletionListener { playingId = null }
                                            prepare()
                                            start()
                                        }
                                        playingId = entry.id
                                    }.onFailure { error = it.message ?: "Ошибка воспроизведения" }
                                }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { openedCabinet = null }) { Text("Закрыть", color = ArchiveCyan) }
            }
        )
    }
}

@Composable
private fun DatePartSelector(value: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier.height(43.dp).shadow(7.dp, RoundedCornerShape(8.dp)).clip(RoundedCornerShape(8.dp))
            .background(Brush.verticalGradient(listOf(Color(0xFF31454D), Color(0xFF0B1C24), Color(0xFF172A32))))
            .border(1.2.dp, ArchiveCyan.copy(alpha = .8f), RoundedCornerShape(8.dp))
            .clickable(onClick = onClick).padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Text(value, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.width(5.dp))
        Text("⌄", color = ArchiveCyan, fontSize = 16.sp)
    }
}

@Composable
private fun ArchiveModeCoreHeader() {
    Row(
        Modifier.fillMaxWidth().height(108.dp).padding(vertical=2.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            Modifier.weight(1f).fillMaxHeight().shadow(10.dp, RoundedCornerShape(13.dp))
                .clip(RoundedCornerShape(13.dp))
                .background(Brush.verticalGradient(listOf(Color(0xFF27343A), Color(0xFF0B171D), Color(0xFF17252A))))
                .border(1.dp, ArchiveGold.copy(alpha=.8f), RoundedCornerShape(13.dp))
                .padding(7.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text("☼", color=ArchiveGold, fontSize=26.sp)
            Text("ДЕНЬ", color=Color.White, fontSize=13.sp, fontWeight=FontWeight.Bold)
            Text("ДНЕВНЫЕ ЗАПИСИ", color=ArchiveMuted, fontSize=7.sp)
        }
        Canvas(Modifier.weight(.85f).fillMaxHeight()) {
            val c=Offset(size.width/2f,size.height/2f)
            val r=size.minDimension*.34f
            drawCircle(Brush.radialGradient(listOf(Color(0xFFBDFBFF),Color(0xFF008FC9),Color(0xFF03121C)),c,r),r,c)
            drawCircle(ArchiveCyan.copy(alpha=.8f),r*1.35f,c,style=androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
            drawCircle(ArchiveCyan.copy(alpha=.4f),r*1.62f,c,style=androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
            drawCircle(Color.White.copy(alpha=.9f),r*.12f,c)
        }
        Column(
            Modifier.weight(1f).fillMaxHeight().shadow(10.dp, RoundedCornerShape(13.dp))
                .clip(RoundedCornerShape(13.dp))
                .background(Brush.verticalGradient(listOf(Color(0xFF27343A), Color(0xFF0B171D), Color(0xFF17252A))))
                .border(1.dp, ArchiveCyan.copy(alpha=.8f), RoundedCornerShape(13.dp))
                .padding(7.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text("☾", color=ArchiveCyan, fontSize=26.sp)
            Text("НОЧЬ", color=Color.White, fontSize=13.sp, fontWeight=FontWeight.Bold)
            Text("НОЧНЫЕ ЗАПИСИ", color=ArchiveMuted, fontSize=7.sp)
        }
    }
}

@Composable
private fun ArchiveShelf(date: LocalDate, selected: Boolean, onDay: () -> Unit, onNight: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().shadow(18.dp, RoundedCornerShape(10.dp))
            .clip(RoundedCornerShape(10.dp))
            .background(Brush.verticalGradient(listOf(Color(0xFF53636A), Color(0xFF1B3039), Color(0xFF07131A))))
            .border(1.dp, if (selected) ArchiveGold.copy(alpha = .9f) else ArchiveCyan.copy(alpha = .45f), RoundedCornerShape(10.dp))
            .padding(horizontal = 6.dp, vertical = 6.dp)
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            ArchiveCrate("☼", "ДЕНЬ", ArchiveGold, Modifier.weight(1f), onDay)
            ArchiveCrate("☾", "НОЧЬ", ArchiveCyan, Modifier.weight(1f), onNight)
        }
        Box(
            Modifier.fillMaxWidth().padding(top = 5.dp).height(27.dp).shadow(5.dp, RoundedCornerShape(4.dp))
                .clip(RoundedCornerShape(4.dp))
                .background(Brush.verticalGradient(listOf(Color(0xFF53636A), Color(0xFF142832), Color(0xFF09141A))))
                .border(1.dp, ArchiveCyan.copy(alpha = .6f), RoundedCornerShape(4.dp)),
            contentAlignment = Alignment.Center
        ) {
            Text(date.format(DateTimeFormatter.ofPattern("dd.MM.yyyy")), color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun ArchiveCrate(icon: String, label: String, accent: Color, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.height(78.dp).shadow(16.dp, RoundedCornerShape(8.dp))
            .clip(RoundedCornerShape(8.dp))
            .background(Brush.verticalGradient(listOf(Color(0xFF899397), Color(0xFF3B4D55), Color(0xFF111D24))))
            .border(1.2.dp, accent.copy(alpha = .9f), RoundedCornerShape(8.dp))
            .clickable(onClick = onClick).padding(5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(Modifier.width(42.dp).height(7.dp).shadow(6.dp, RoundedCornerShape(2.dp))
            .background(Brush.verticalGradient(listOf(Color.White.copy(alpha=.65f), accent, Color(0xFF1B252B))))
            .border(.5.dp, accent, RoundedCornerShape(2.dp)))
        Text(icon, color = accent, fontSize = 22.sp)
        Text(label, color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
        Box(Modifier.fillMaxWidth().height(2.dp).background(accent.copy(alpha=.55f)))
    }
}

@Composable
private fun ArchiveEntryCard(
    entry: ArchiveEntryEntity,
    playing: Boolean,
    onFavorite: () -> Unit,
    onPlay: () -> Unit
) {
    Column(
        Modifier.fillMaxWidth().shadow(12.dp,RoundedCornerShape(9.dp)).clip(RoundedCornerShape(9.dp)).background(Brush.verticalGradient(listOf(Color(0xFF25404A),Color(0xFF0B2029),Color(0xFF061018))))
            .border(1.dp, ArchiveCyan.copy(alpha = .28f), RoundedCornerShape(9.dp)).padding(9.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(entry.title, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                val stamp = DateTimeFormatter.ofPattern("dd.MM.yyyy · HH:mm", Locale("ru"))
                    .format(Instant.ofEpochMilli(entry.createdAt).atZone(ZoneId.systemDefault()))
                Text(stamp + (entry.contactName?.let { " · $it" } ?: ""), color = ArchiveMuted, fontSize = 9.sp)
            }
            TextButton(onClick = onFavorite) {
                Text(if (entry.important) "★" else "☆", color = if (entry.important) ArchiveGold else ArchiveMuted, fontSize = 22.sp)
            }
            if (!entry.audioFilePath.isNullOrBlank()) {
                Text(if (playing) "Ⅱ" else "▶", color = ArchiveCyan, modifier = Modifier.clickable(onClick = onPlay).padding(7.dp), fontSize = 18.sp)
            }
        }
        Text(entry.content, color = Color(0xFFD8E8EC), fontSize = 10.sp)
    }
}

@Composable
private fun ArchiveDatePickerDialog(
    selectedDate: LocalDate,
    onSelect: (LocalDate) -> Unit,
    onDismiss: () -> Unit
) {
    var day by remember(selectedDate) { mutableIntStateOf(selectedDate.dayOfMonth) }
    var month by remember(selectedDate) { mutableIntStateOf(selectedDate.monthValue) }
    var year by remember(selectedDate) { mutableIntStateOf(selectedDate.year) }
    var dayMenu by remember { mutableStateOf(false) }
    var monthMenu by remember { mutableStateOf(false) }
    var yearMenu by remember { mutableStateOf(false) }
    val monthValue = runCatching { YearMonth.of(year, month) }.getOrElse { YearMonth.now() }
    val firstOffset = monthValue.atDay(1).dayOfWeek.value - 1
    val days = monthValue.lengthOfMonth()

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF07151D),
        title = { Text("Выбор даты", color = ArchiveCyan, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Box(Modifier.weight(.7f)) {
                        DatePartSelector(day.toString(), Modifier.fillMaxWidth()) { dayMenu = true }
                        DropdownMenu(dayMenu, { dayMenu = false }) {
                            (1..days).forEach { value -> DropdownMenuItem(text = { Text(value.toString()) }, onClick = { day = value; dayMenu = false }) }
                        }
                    }
                    Box(Modifier.weight(1.3f)) {
                        val monthName = java.time.Month.of(month).getDisplayName(java.time.format.TextStyle.FULL, Locale("ru")).replaceFirstChar { it.uppercase() }
                        DatePartSelector(monthName, Modifier.fillMaxWidth()) { monthMenu = true }
                        DropdownMenu(monthMenu, { monthMenu = false }) {
                            (1..12).forEach { value ->
                                val label = java.time.Month.of(value).getDisplayName(java.time.format.TextStyle.FULL, Locale("ru")).replaceFirstChar { it.uppercase() }
                                DropdownMenuItem(text = { Text(label) }, onClick = { month = value; day = day.coerceAtMost(YearMonth.of(year, month).lengthOfMonth()); monthMenu = false })
                            }
                        }
                    }
                    Box(Modifier.weight(.9f)) {
                        DatePartSelector(year.toString(), Modifier.fillMaxWidth()) { yearMenu = true }
                        DropdownMenu(yearMenu, { yearMenu = false }) {
                            ((LocalDate.now().year - 20)..(LocalDate.now().year + 10)).forEach { value ->
                                DropdownMenuItem(text = { Text(value.toString()) }, onClick = { year = value; day = day.coerceAtMost(YearMonth.of(year, month).lengthOfMonth()); yearMenu = false })
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) {
                    listOf("Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс").forEach {
                        Text(it, color = ArchiveMuted, fontSize = 10.sp, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    }
                }
                val cells = (0 until firstOffset).map { 0 } + (1..days).toList()
                val rows = cells.chunked(7)
                rows.forEach { week ->
                    Row(Modifier.fillMaxWidth()) {
                        week.forEach { value ->
                            Box(Modifier.weight(1f).height(34.dp).padding(2.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(if (value == day) ArchiveCyan.copy(alpha = .25f) else Color.Transparent)
                                .clickable(enabled = value > 0) { day = value },
                                contentAlignment = Alignment.Center
                            ) {
                                if (value > 0) Text(value.toString(), color = if (value == day) ArchiveCyan else Color.White, fontSize = 11.sp)
                            }
                        }
                        repeat(7 - week.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSelect(LocalDate.of(year, month, day.coerceAtMost(YearMonth.of(year, month).lengthOfMonth()))) }) {
                Text("Выбрать", color = ArchiveCyan)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена", color = ArchiveMuted) } }
    )
}
