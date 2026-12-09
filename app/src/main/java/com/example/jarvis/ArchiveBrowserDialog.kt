package com.example.jarvis

import android.media.MediaPlayer
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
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
    onDismiss: () -> Unit,
    sceneEngine: com.google.android.filament.Engine,
    sceneModelLoader: io.github.sceneview.loaders.ModelLoader
) {
    var selectedDate by remember { mutableStateOf(LocalDate.now()) }
    var selectedMode by remember(initialSection) { mutableStateOf(if (initialSection == "NIGHT") "NIGHT" else if (initialSection == "CALL") "ALL" else "DAY") }
    var selectedFilter by remember(initialSection, initialCallTab) { mutableStateOf(if (initialSection == "CALL") "Звонки" else "Все") }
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
    var selectedEntryId by remember { mutableStateOf<Long?>(null) }
    var importantEntries by remember { mutableStateOf<List<ArchiveEntryEntity>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var selectedContact by remember { mutableStateOf<String?>(null) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var playingId by remember { mutableStateOf<Long?>(null) }
    var isPlaying by remember { mutableStateOf(false) }
    var playerDurationMs by remember { mutableIntStateOf(0) }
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
    val modeEntries = if (selectedFilter != "Все") dateEntries else when (selectedMode) {
        "DAY" -> dateEntries.filter { it.category == "DAY" }
        "NIGHT" -> dateEntries.filter { it.category == "NIGHT" }
        else -> dateEntries
    }
    val visibleEntries = when (selectedFilter) {
        "Разговоры" -> modeEntries.filter { it.category == "DAY" || it.category == "NIGHT" }
        "Звонки" -> modeEntries.filter { it.category == "CALL" }
        "Заметки" -> modeEntries.filter { it.category == "NOTE" }
        "Логи" -> modeEntries.filter { it.category == "LOG" || it.category == "SYSTEM" }
        "Важное" -> modeEntries.filter { it.important }
        else -> modeEntries
    }.sortedByDescending { it.createdAt }
    val selectedEntry = visibleEntries.firstOrNull { it.id == selectedEntryId } ?: visibleEntries.firstOrNull()
    val nightReports = dateEntries.filter { it.category == "NIGHT" && it.title.startsWith("Ночной анализ") }.sortedByDescending { it.createdAt }
    // Playback is bound to the selected Room row; never play a different transcript audio.
    val audioEntry = selectedEntry?.takeIf { !it.audioFilePath.isNullOrBlank() }

    fun toggleImportant(entry: ArchiveEntryEntity) {
        scope.launch {
            runCatching {
                app.repository.setArchiveImportant(entry.id, !entry.important)
                refreshKey++
            }.onFailure { error = it.message ?: "Не удалось изменить избранное" }
        }
    }

    fun playEntry(entry: ArchiveEntryEntity) {
        selectedEntryId = entry.id
        val path = entry.audioFilePath
        if (path.isNullOrBlank() || !File(path).exists()) {
            error = "Аудиофайл для этой записи недоступен."
            return
        }
        runCatching {
            if (playingId == entry.id && player != null) {
                if (isPlaying) {
                    player?.pause()
                    isPlaying = false
                } else {
                    player?.start()
                    isPlaying = true
                }
            } else {
                runCatching { player?.stop() }
                runCatching { player?.release() }
                player = MediaPlayer().apply {
                    setDataSource(path)
                    setOnCompletionListener { playingId = null; isPlaying = false }
                    prepare()
                    playerDurationMs = duration
                    start()
                }
                playingId = entry.id
                isPlaying = true
            }
        }.onFailure { error = it.message ?: "Ошибка воспроизведения"; isPlaying = false }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(ArchiveBackground)) {
        val landscape = maxWidth > maxHeight
        val compact = false
        Jarvis3DScene(
            kind = JarvisSceneKind.ARCHIVE,
            engine = sceneEngine,
            modelLoader = sceneModelLoader,
            modifier = Modifier.fillMaxSize()
        )
        Canvas(Modifier.fillMaxSize()) {
            val horizon = size.height * .83f
            val cx = size.width * .5f
            drawRect(Brush.verticalGradient(listOf(Color(0xFF02070B), Color(0xFF06131B), Color(0xFF020609))))
            val wallDepth = minOf(size.width, size.height) * .075f
            val wallTop = size.height * .055f
            val wallBottom = size.height * .84f
            val leftWall = androidx.compose.ui.graphics.Path().apply {
                moveTo(0f, 0f)
                lineTo(wallDepth, wallTop)
                lineTo(wallDepth, wallBottom)
                lineTo(0f, wallBottom)
                close()
            }
            val rightWall = androidx.compose.ui.graphics.Path().apply {
                moveTo(size.width, 0f)
                lineTo(size.width - wallDepth, wallTop)
                lineTo(size.width - wallDepth, wallBottom)
                lineTo(size.width, wallBottom)
                close()
            }
            drawPath(leftWall, Brush.horizontalGradient(listOf(Color(0xFF142B35), Color(0xFF03090E))))
            drawPath(rightWall, Brush.horizontalGradient(listOf(Color(0xFF03090E), Color(0xFF142B35))))
            drawPath(leftWall, ArchiveCyan.copy(alpha = .5f), style = Stroke(1.4.dp.toPx()))
            drawPath(rightWall, ArchiveCyan.copy(alpha = .5f), style = Stroke(1.4.dp.toPx()))
            drawLine(ArchiveGold.copy(alpha = .72f), Offset(wallDepth * .45f, wallTop + 28.dp.toPx()), Offset(wallDepth * .45f, wallBottom - 12.dp.toPx()), 2.dp.toPx())
            drawLine(ArchiveCyan.copy(alpha = .72f), Offset(size.width - wallDepth * .45f, wallTop + 28.dp.toPx()), Offset(size.width - wallDepth * .45f, wallBottom - 12.dp.toPx()), 2.dp.toPx())
            for (i in 0..16) {
                val x = size.width * i / 16f
                drawLine(Color(0xFF145264).copy(alpha=.34f), Offset(cx + (x-cx)*.1f,horizon), Offset(x,size.height), .8.dp.toPx())
            }
            for (i in 1..7) {
                val t=i/7f
                val y=horizon+(size.height-horizon)*t*t
                drawLine(Color(0xFF145264).copy(alpha=.3f),Offset(0f,y),Offset(size.width,y),.8.dp.toPx())
            }
            val platformWidth = minOf(size.width, size.height)
            drawOval(ArchiveCyan.copy(alpha=.18f),Offset(cx-platformWidth*.38f,size.height*.9f),Size(platformWidth*.76f,size.height*.07f),style=Stroke(5.dp.toPx()))
            drawOval(ArchiveCyan.copy(alpha=.8f),Offset(cx-platformWidth*.34f,size.height*.905f),Size(platformWidth*.68f,size.height*.06f),style=Stroke(1.7.dp.toPx()))
        }
        val archiveContentModifier = if (landscape) {
            Modifier.fillMaxWidth().height(820.dp).verticalScroll(rememberScrollState())
        } else {
            Modifier.fillMaxSize()
        }
        Column(
            archiveContentModifier.padding(horizontal = 12.dp).padding(top = 6.dp, bottom = 6.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Row(Modifier.fillMaxWidth().height(if (compact) 34.dp else 43.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("▱", color = ArchiveCyan, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                Text("АРХИВ", color = Color.White, fontSize = if (compact) 19.sp else 23.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 5.dp))
                Spacer(Modifier.weight(1f))
                Column(horizontalAlignment = Alignment.End) {
                    Text("ХРАНИЛИЩЕ ПРИЛОЖЕНИЯ", color = ArchiveMuted, fontSize = 8.sp, letterSpacing = 1.sp)
                    Text(
                        String.format(Locale("ru"), "%.1f / %.1f ГБ", storage.totalStorageGb - storage.freeStorageGb, storage.totalStorageGb),
                        color = Color.White, fontSize = 10.sp
                    )
                    Box(Modifier.width(112.dp).height(5.dp).clip(RoundedCornerShape(4.dp)).background(Color(0xFF173642))) {
                        Box(Modifier.fillMaxWidth(usedPercent / 100f).fillMaxHeight().background(Brush.horizontalGradient(listOf(Color(0xFFBDFBFF), ArchiveCyan))))
                    }
                }
                Text("×", color = ArchiveCyan, fontSize = 28.sp, modifier = Modifier.clickable(onClick = onDismiss).padding(start = 10.dp))
            }

            ArchiveModeCoreHeader(
                compact = compact,
                dayCount = entries.count { it.category == "DAY" },
                nightCount = entries.count { it.category == "NIGHT" },
                selectedMode = selectedMode,
                sceneEngine = sceneEngine,
                sceneModelLoader = sceneModelLoader,
                onDay = { selectedMode = "DAY"; selectedFilter = "Все" },
                onNight = { selectedMode = "NIGHT"; selectedFilter = "Все" }
            )

            Row(
                Modifier.fillMaxWidth().height(if (compact) 34.dp else 42.dp).shadow(9.dp, RoundedCornerShape(11.dp))
                    .clip(RoundedCornerShape(11.dp))
                    .background(Brush.verticalGradient(listOf(Color(0xFF24434F), Color(0xFF071923), Color(0xFF030A10))))
                    .border(1.dp, ArchiveCyan.copy(alpha=.72f), RoundedCornerShape(11.dp)).padding(horizontal = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("‹", color = ArchiveCyan, fontSize = if (compact) 23.sp else 29.sp, modifier = Modifier.clickable { selectedDate = selectedDate.minusDays(1) }.padding(horizontal = 8.dp))
                Text("▣  " + selectedDate.format(dateFormatter), color = Color.White, fontSize = if (compact) 11.sp else 13.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clickable { calendarOpen = true })
                Text("›", color = ArchiveCyan, fontSize = if (compact) 23.sp else 29.sp, modifier = Modifier.clickable { selectedDate = selectedDate.plusDays(1) }.padding(horizontal = 8.dp))
            }

            Row(
                Modifier.fillMaxWidth().then(if (landscape) Modifier.height(360.dp) else Modifier.weight(1f)),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalAlignment = Alignment.Top
            ) {
                Column(
                    Modifier.width(if (landscape) 190.dp else 92.dp).fillMaxHeight()
                        .clip(RoundedCornerShape(13.dp))
                        .background(Brush.verticalGradient(listOf(Color(0xFF142E39), Color(0xFF06141D), Color(0xFF02090F))))
                        .border(1.dp, ArchiveCyan.copy(alpha = .7f), RoundedCornerShape(13.dp))
                        .padding(6.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text("СОБЫТИЯ ДНЯ", color = ArchiveCyan, fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = .7.sp)
                    if (loading) {
                        Text("Загрузка…", color = ArchiveMuted, fontSize = 9.sp)
                    } else if (visibleEntries.isEmpty()) {
                        Text("Записей пока нет", color = ArchiveMuted, fontSize = 9.sp)
                    } else {
                        LazyColumn(
                            Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            items(visibleEntries, key = { it.id }) { entry ->
                                ArchiveTimelineItem(
                                    entry = entry,
                                    selected = selectedEntry?.id == entry.id,
                                    compact = !landscape,
                                    onClick = { selectedEntryId = entry.id }
                                )
                            }
                        }
                    }
                }
                Column(
                    Modifier.weight(1f).fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        listOf("Все", "Разговоры", "Звонки", "Заметки", "Логи", "Важное").forEach { filter ->
                            ArchiveFilterTab(filter, selectedFilter == filter) {
                                selectedFilter = filter
                                if (filter == "Все") selectedMode = "ALL"
                            }
                        }
                    }
                    ArchiveAudioPlayer(
                        title = audioEntry?.title ?: "Нет аудиозаписи за выбранную дату",
                        durationMs = if (playingId == audioEntry?.id) playerDurationMs else 0,
                        playing = isPlaying && playingId == audioEntry?.id,
                        enabled = audioEntry != null,
                        onPlay = { audioEntry?.let { playEntry(it) } },
                        compact = !landscape
                    )
                    ArchiveTranscriptPanel(selectedEntry, !landscape)
                    if (selectedMode == "NIGHT") {
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .background(ArchivePanel)
                                .border(1.dp, ArchiveCyan.copy(alpha = .55f), RoundedCornerShape(10.dp))
                                .padding(7.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text("НОЧНОЙ АНАЛИЗ", color = ArchiveCyan, fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = .8.sp)
                            if (nightReports.isEmpty()) {
                                Text("Ночной анализ ещё не выполнялся.", color = ArchiveMuted, fontSize = 9.sp)
                            } else {
                                Text("Отчётов: " + nightReports.size, color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                Text(nightReports.first().title, color = ArchiveCyan, fontSize = 9.sp, maxLines = 1)
                                Text(nightReports.first().content.take(220), color = Color(0xFFD8E8EC), fontSize = 8.sp, maxLines = 3, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            }
                        }
                    }
                    Box(
                        Modifier.fillMaxWidth().weight(1f).shadow(16.dp, RoundedCornerShape(15.dp))
                            .clip(RoundedCornerShape(15.dp))
                            .background(Brush.verticalGradient(listOf(Color(0xFF142E39), Color(0xFF06141D), Color(0xE802090F))))
                            .border(1.2.dp, ArchiveCyan.copy(alpha = .75f), RoundedCornerShape(15.dp))
                            .padding(8.dp)
                    ) {
                        when {
                            loading -> Text("Загрузка архива…", color = ArchiveMuted, modifier = Modifier.align(Alignment.Center))
                            error != null -> Text(error ?: "", color = ArchiveGold, modifier = Modifier.align(Alignment.Center))
                            selectedEntry == null -> ArchiveEmptyState(
                                "Записей за выбранную дату нет",
                                "Разговоры, звонки, заметки и системные события появятся здесь"
                            )
                            else -> ArchiveEntryCard(
                                entry = selectedEntry,
                                playing = playingId == selectedEntry.id && isPlaying,
                                selected = true,
                                onSelect = {},
                                onFavorite = { toggleImportant(selectedEntry) },
                                onPlay = { playEntry(selectedEntry) }
                            )
                        }
                    }
                }
            }
        }
    }

    if (calendarOpen) {
        ArchiveDatePickerDialog(
            selectedDate = selectedDate,
            onSelect = { selectedDate = it; calendarOpen = false },
            onDismiss = { calendarOpen = false }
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
private fun ArchiveModeCoreHeader(
    compact: Boolean,
    dayCount: Int,
    nightCount: Int,
    selectedMode: String,
    sceneEngine: com.google.android.filament.Engine,
    sceneModelLoader: io.github.sceneview.loaders.ModelLoader,
    onDay: () -> Unit,
    onNight: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().height(if (compact) 68.dp else 108.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ArchiveModeTile("☼", "День", dayCount, ArchiveGold, selectedMode == "DAY", Modifier.weight(1f), onDay)
        Jarvis3DScene(
            kind = JarvisSceneKind.ARCHIVE,
            engine = sceneEngine,
            modelLoader = sceneModelLoader,
            modifier = Modifier.weight(.88f).fillMaxHeight(),
            fallback = {
                Canvas(Modifier.fillMaxSize()) {
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val radius = size.minDimension * .27f
                    drawCircle(Color(0xFF00CFFF).copy(alpha = .16f), radius * 1.9f, center)
                    drawCircle(Brush.radialGradient(listOf(Color(0xFFBDFBFF), Color(0xFF008FC9), Color(0xFF03121C)), center, radius), radius, center)
                    drawCircle(ArchiveCyan.copy(alpha = .9f), radius * 1.25f, center, style = Stroke(1.8.dp.toPx()))
                    drawOval(ArchiveCyan.copy(alpha = .8f), Offset(center.x - radius * 1.7f, center.y - radius * .35f), Size(radius * 3.4f, radius * .7f), style = Stroke(1.2.dp.toPx()))
                }
            }
        )
        ArchiveModeTile("☾", "Ночь", nightCount, ArchiveCyan, selectedMode == "NIGHT", Modifier.weight(1f), onNight)
    }
}

@Composable
private fun ArchiveModeTile(icon: String, label: String, count: Int, accent: Color, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.shadow(if (selected) 18.dp else 9.dp, RoundedCornerShape(13.dp))
            .clip(RoundedCornerShape(13.dp))
            .background(Brush.verticalGradient(listOf(Color(0xFF294653), Color(0xFF0B202A), Color(0xFF030A10))))
            .border(if (selected) 1.8.dp else 1.dp, accent.copy(alpha = if (selected) 1f else .55f), RoundedCornerShape(13.dp))
            .clickable(onClick = onClick).padding(7.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(icon, color = accent, fontSize = 25.sp)
        Text(label.uppercase(Locale("ru")), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
        Text("Записей: $count", color = ArchiveMuted, fontSize = 8.sp)
    }
}

@Composable
private fun ArchiveAudioPlayer(title: String, durationMs: Int, playing: Boolean, enabled: Boolean, onPlay: () -> Unit, compact: Boolean) {
    Row(
        Modifier.fillMaxWidth().height(if (compact) 48.dp else 64.dp).shadow(13.dp, RoundedCornerShape(13.dp))
            .clip(RoundedCornerShape(13.dp))
            .background(Brush.verticalGradient(listOf(Color(0xFF1E3D49), Color(0xFF061720), Color(0xFF02090F))))
            .border(1.2.dp, ArchiveCyan.copy(alpha=.88f), RoundedCornerShape(13.dp)).padding(horizontal=8.dp, vertical=6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            Modifier.size(if (compact) 32.dp else 42.dp).clip(RoundedCornerShape(50)).background(Color(0xFF06131B))
                .border(1.5.dp, ArchiveCyan, RoundedCornerShape(50))
                .clickable(enabled=enabled,onClick=onPlay),
            contentAlignment = Alignment.Center
        ) { Text(if (playing) "Ⅱ" else "▶", color=ArchiveCyan, fontSize=if (compact) 16.sp else 20.sp) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, color=Color.White, fontSize=9.sp, maxLines=1)
            Canvas(Modifier.fillMaxWidth().height(if (compact) 16.dp else 25.dp)) {
                val bars= intArrayOf(3,5,8,4,11,7,14,9,18,8,12,20,10,15,7,18,12,22,9,15,6,12,8,17,5,11,7,14,4,9,3)
                val gap=size.width*.012f
                val barW=(size.width-gap*(bars.size-1))/bars.size
                bars.forEachIndexed { index, value ->
                    val x=index*(barW+gap)
                    val barH=size.height*value/24f
                    drawRoundRect(ArchiveCyan.copy(alpha=if(playing).95f else .72f),Offset(x,(size.height-barH)/2f),Size(barW,barH),androidx.compose.ui.geometry.CornerRadius(barW/2f))
                }
            }
        }
        Text(if(durationMs>0) String.format(Locale.US,"%02d:%02d",durationMs/60000,(durationMs/1000)%60) else "00:00", color=Color.White,fontSize=9.sp)
    }
}

@Composable
private fun ArchiveTranscriptPanel(entry: ArchiveEntryEntity?, compact: Boolean) {
    Column(
        Modifier.fillMaxWidth().height(if (compact) 54.dp else 72.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Brush.verticalGradient(listOf(Color(0xFF173540), Color(0xFF06131B))))
            .border(1.dp, ArchiveCyan.copy(alpha = .55f), RoundedCornerShape(10.dp))
            .padding(horizontal = 9.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Text("РАСШИФРОВКА · ${entry?.title ?: "ЗАПИСЬ НЕ ВЫБРАНА"}", color = ArchiveCyan, fontSize = 8.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        Text(
            entry?.content ?: "Выберите запись, чтобы увидеть её текст и подробности.",
            color = Color(0xFFD8E8EC),
            fontSize = if (compact) 8.sp else 9.sp,
            maxLines = if (compact) 2 else 3,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ArchiveFilterTab(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.height(34.dp).shadow(if(selected) 9.dp else 2.dp,RoundedCornerShape(9.dp))
            .clip(RoundedCornerShape(9.dp))
            .background(if(selected) Brush.verticalGradient(listOf(Color(0xFF2D6574),Color(0xFF08232D))) else Brush.verticalGradient(listOf(Color(0xFF132B35),Color(0xFF06131B))))
            .border(1.dp,ArchiveCyan.copy(alpha=if(selected)1f else .4f),RoundedCornerShape(9.dp))
            .clickable(onClick=onClick).padding(horizontal=10.dp),
        contentAlignment=Alignment.Center
    ) { Text(label,color=if(selected)Color.White else ArchiveMuted,fontSize=9.sp,fontWeight=if(selected)FontWeight.Bold else FontWeight.Normal) }
}

@Composable
private fun ArchiveEmptyState(title: String, subtitle: String) {
    Column(Modifier.fillMaxSize().padding(12.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
        Canvas(Modifier.size(88.dp)) {
            val c=Offset(size.width/2f,size.height/2f)
            drawRoundRect(Brush.verticalGradient(listOf(Color(0xFF24515E),Color(0xFF06151E))),Offset(size.width*.16f,size.height*.2f),Size(size.width*.68f,size.height*.58f),androidx.compose.ui.geometry.CornerRadius(10.dp.toPx()))
            drawRoundRect(ArchiveCyan,Offset(size.width*.16f,size.height*.2f),Size(size.width*.68f,size.height*.58f),androidx.compose.ui.geometry.CornerRadius(10.dp.toPx()),style=Stroke(2.dp.toPx()))
            drawCircle(ArchiveCyan,size.minDimension*.15f,c,style=Stroke(2.dp.toPx()))
            drawCircle(ArchiveCyan.copy(alpha=.5f),size.minDimension*.24f,c,style=Stroke(1.dp.toPx()))
        }
        Text(title,color=Color.White,fontSize=13.sp,fontWeight=FontWeight.Bold,textAlign=androidx.compose.ui.text.style.TextAlign.Center,modifier=Modifier.padding(top=10.dp))
        Text(subtitle,color=ArchiveMuted,fontSize=10.sp,textAlign=androidx.compose.ui.text.style.TextAlign.Center,modifier=Modifier.padding(top=5.dp))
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
private fun ArchiveTimelineItem(
    entry: ArchiveEntryEntity,
    selected: Boolean,
    compact: Boolean,
    onClick: () -> Unit
) {
    val time = DateTimeFormatter.ofPattern("HH:mm", Locale("ru"))
        .format(Instant.ofEpochMilli(entry.createdAt).atZone(ZoneId.systemDefault()))
    val symbol = when (entry.category) {
        "CALL" -> "☎"
        "NOTE" -> "▤"
        "NIGHT" -> "☾"
        else -> "●"
    }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
            .background(if (selected) Color(0xFF3B3020) else Color(0xFF071923))
            .border(1.dp, (if (selected) ArchiveGold else ArchiveCyan).copy(alpha = if (selected) .9f else .3f), RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 5.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(time, color = if (selected) ArchiveGold else Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
        Text(symbol, color = if (selected) ArchiveGold else ArchiveCyan, fontSize = 15.sp)
        Text(
            entry.title,
            color = Color(0xFFD8E8EC),
            fontSize = if (compact) 7.sp else 9.sp,
            maxLines = if (compact) 2 else 3,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ArchiveEntryCard(
    entry: ArchiveEntryEntity,
    playing: Boolean,
    selected: Boolean,
    onSelect: () -> Unit,
    onFavorite: () -> Unit,
    onPlay: () -> Unit
) {
    Column(
        Modifier.fillMaxWidth().shadow(12.dp,RoundedCornerShape(9.dp)).clip(RoundedCornerShape(9.dp)).background(Brush.verticalGradient(listOf(Color(0xFF25404A),Color(0xFF0B2029),Color(0xFF061018))))
            .border(if (selected) 1.5.dp else 1.dp, (if (selected) ArchiveGold else ArchiveCyan).copy(alpha = if (selected) .9f else .28f), RoundedCornerShape(9.dp))
            .clickable(onClick = onSelect).padding(9.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(entry.title, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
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
        Text(entry.content, color = Color(0xFFD8E8EC), fontSize = 10.sp, maxLines = 5, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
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
