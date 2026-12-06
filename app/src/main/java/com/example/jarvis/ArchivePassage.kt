package com.example.jarvis

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date

private val PassageCyan = Color(0xFF55E6F2)
private val PassageSteel = Color(0xFF294653)
private val PassagePanel = Color(0xFF091720)

/** The archive is entered only after an explicit voice or chat command. */
@Composable
internal fun ArchivePassage(
    app: JarvisApplication,
    onDay: () -> Unit,
    onNight: () -> Unit,
    onCalls: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val progress = remember { Animatable(0f) }
    var arrived by remember { mutableStateOf(false) }
    var callMenuVisible by remember { mutableStateOf(false) }
    var dayDates by remember { mutableStateOf<List<String>>(emptyList()) }
    var nightDates by remember { mutableStateOf<List<String>>(emptyList()) }

    LaunchedEffect(app) {
        val formatter = DateTimeFormatter.ofPattern("dd.MM.yy")
        val dates = runCatching {
            withContext(Dispatchers.IO) {
                val day = app.repository.getArchiveByCategory("DAY", 6).map {
                    formatter.format(Date(it.createdAt).toInstant().atZone(ZoneId.systemDefault()))
                }.distinct().take(6)
                val night = app.repository.getArchiveByCategory("NIGHT", 6).map {
                    formatter.format(Date(it.createdAt).toInstant().atZone(ZoneId.systemDefault()))
                }.distinct().take(6)
                day to night
            }
        }.getOrNull()
        dayDates = dates?.first.orEmpty()
        nightDates = dates?.second.orEmpty()
    }

    val callMenuProgress = remember { Animatable(0f) }
    LaunchedEffect(callMenuVisible) {
        if (callMenuVisible) {
            callMenuProgress.snapTo(0f)
            callMenuProgress.animateTo(1f, animationSpec = tween(320))
        }
    }
    LaunchedEffect(Unit) {
        progress.animateTo(1f, animationSpec = tween(1500))
        delay(100)
        arrived = true
    }

    BoxWithConstraints(
        Modifier.fillMaxSize().background(Color(0xFF02070B))
    ) {
        val portrait = maxHeight > maxWidth
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val cx = w * .5f
            val horizon = h * .72f
            // A restrained perspective corridor, without a giant empty slab behind the cabinets.
            for (i in 0..12) {
                val x = w * i / 12f
                drawLine(
                    PassageSteel.copy(alpha = if (arrived) .17f else .08f + progress.value * .08f),
                    Offset(cx + (x - cx) * .10f, horizon),
                    Offset(x, h),
                    strokeWidth = 1f
                )
            }
            for (i in 1..5) {
                val t = i / 5f
                val y = horizon + (h - horizon) * t * t
                drawLine(PassageSteel.copy(alpha = .10f), Offset(0f, y), Offset(w, y), 1f)
            }
            // The core sits above and behind the archive cabinets as the room's focal point.
            val coreY = h * .30f
            val radius = w * .17f
            drawCircle(
                Brush.radialGradient(
                    listOf(Color(0x5531DFFF), Color(0x221080B8), Color.Transparent),
                    center = Offset(cx, coreY), radius = radius * 1.8f
                ), radius * 1.8f, Offset(cx, coreY)
            )
            drawCircle(PassageCyan.copy(alpha = .12f), radius, Offset(cx, coreY), style = Stroke(1.2f))
            drawCircle(PassageCyan.copy(alpha = .08f), radius * .72f, Offset(cx, coreY), style = Stroke(1f))
            drawLine(PassageCyan.copy(alpha = .08f), Offset(cx, h * .12f), Offset(cx, h * .80f), 1f)
        }

        if (arrived) {
            Column(
                Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Text("×", color = PassageCyan, fontSize = 32.sp,
                        modifier = Modifier.clickable(onClick = onDismiss).padding(horizontal = 8.dp))
                }
                Spacer(Modifier.weight(.55f))
                Text("АРХИВ", color = PassageCyan, fontSize = 14.sp,
                    fontWeight = FontWeight.Medium, letterSpacing = 5.sp)
                Text("ЦЕНТРАЛЬНОЕ ХРАНИЛИЩЕ", color = PassageSteel, fontSize = 8.sp, letterSpacing = 2.sp)
                Spacer(Modifier.height(18.dp))
                Row(
                    Modifier.fillMaxWidth().weight(2.2f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Call archive is a separate nightstand, positioned left of both cabinets.
                    Column(
                        Modifier.width(if (portrait) 48.dp else 70.dp)
                            .height(if (portrait) 148.dp else 190.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(
                                Brush.verticalGradient(listOf(Color(0xFF172B35), Color(0xFF0A171F), Color(0xFF142832)))
                            )
                            .clickable { callMenuVisible = true },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Box(Modifier.fillMaxWidth().height(2.dp).background(PassageSteel))
                        Spacer(Modifier.weight(1f))
                        Box(Modifier.size(7.dp).background(PassageCyan.copy(alpha = .55f), RoundedCornerShape(50)))
                        Spacer(Modifier.weight(1f))
                        Text("ЗВ", color = PassageCyan.copy(alpha = .55f), fontSize = 8.sp, letterSpacing = 1.sp)
                        Spacer(Modifier.height(6.dp))
                        Box(Modifier.fillMaxWidth().height(2.dp).background(PassageSteel))
                    }
                    ArchiveCabinet(
                        label = "ДЕНЬ", subtitle = "ДНЕВНЫЕ ЗАПИСИ",
                        dates = dayDates, onClick = onDay, modifier = Modifier.weight(1f)
                    )
                    ArchiveCabinet(
                        label = "НОЧЬ", subtitle = "НОЧНЫЕ ЗАПИСИ",
                        dates = nightDates, onClick = onNight, modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.weight(.7f))
                Text("Выберите шкаф или откройте архив звонков слева",
                    color = Color(0xFF78949E), fontSize = 10.sp)
                Spacer(Modifier.height(10.dp))
            }

            if (callMenuVisible) {
                Box(
                    Modifier.fillMaxSize().background(Color(0xBB01070B)).clickable { callMenuVisible = false },
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        Modifier.fillMaxWidth(.88f)
                            .alpha(callMenuProgress.value)
                            .scale(.94f + .06f * callMenuProgress.value)
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color(0xF20A1A23))
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text("АРХИВ ЗВОНКОВ", color = PassageCyan, fontSize = 12.sp, letterSpacing = 2.sp)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            listOf("По датам", "По контактам", "Важное").forEachIndexed { index, label ->
                                Box(
                                    Modifier.weight(1f).clip(RoundedCornerShape(8.dp))
                                        .background(Color(0xFF102631))
                                        .clickable { callMenuVisible = false; onCalls(index) }
                                        .padding(horizontal = 4.dp, vertical = 14.dp),
                                    contentAlignment = Alignment.Center
                                ) { Text(label, color = PassageCyan, fontSize = 9.sp) }
                            }
                        }
                        Text("Закрыть", color = PassageCyan.copy(alpha = .8f),
                            modifier = Modifier.align(Alignment.End).clickable { callMenuVisible = false }.padding(8.dp))
                    }
                }
            }
        } else {
            Text("ПЕРЕХОД В АРХИВ", color = PassageCyan.copy(alpha = .7f * (1f - progress.value)),
                fontSize = 10.sp, letterSpacing = 3.sp,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 48.dp))
        }
    }
}

@Composable
private fun ArchiveCabinet(
    label: String,
    subtitle: String,
    dates: List<String>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val day = label == "ДЕНЬ"
    val accent = if (day) Color(0xFFFFB33D) else PassageCyan
    Column(
        modifier.fillMaxHeight(.88f)
            .shadow(18.dp, RoundedCornerShape(14.dp))
            .clip(RoundedCornerShape(14.dp))
            .background(Brush.verticalGradient(listOf(Color(0xFF24343A), Color(0xFF08151C), Color(0xFF17272E))))
            .border(1.5.dp, accent.copy(alpha = .8f), RoundedCornerShape(14.dp))
            .padding(7.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Box(Modifier.fillMaxWidth().height(5.dp).background(Brush.verticalGradient(listOf(Color.White.copy(alpha=.28f), accent.copy(alpha=.65f), Color(0xFF101A20)))))
        Text(label, color = accent, fontSize = 14.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
        Text(subtitle, color = PassageSteel, fontSize = 6.sp, letterSpacing = 1.sp)
        repeat(3) { shelfIndex ->
            Column(
                Modifier.weight(1f).fillMaxWidth()
                    .shadow(8.dp, RoundedCornerShape(5.dp))
                    .clip(RoundedCornerShape(5.dp))
                    .background(Brush.verticalGradient(listOf(Color(0xFF33434A), Color(0xFF111F26), Color(0xFF050C11))))
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    repeat(2) { boxIndex ->
                        val date = dates.getOrNull(shelfIndex * 2 + boxIndex)
                        PassageStorageCrate(
                            date = date,
                            day = day,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            onClick = onClick
                        )
                    }
                }
                Box(Modifier.fillMaxWidth().height(7.dp)
                    .shadow(5.dp, RoundedCornerShape(2.dp))
                    .background(Brush.verticalGradient(listOf(Color(0xFFFFE6A0).copy(alpha=.72f), accent, Color(0xFF302A20)))))
            }
        }
        Text("ОТКРЫТЬ", color = accent.copy(alpha = .72f), fontSize = 7.sp, letterSpacing = 2.sp,
            modifier = Modifier.clickable(onClick = onClick).padding(2.dp))
    }
}

@Composable
private fun PassageStorageCrate(
    date: String?,
    day: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val accent = if (day) Color(0xFFFFB33D) else PassageCyan
    Column(
        modifier.shadow(9.dp, RoundedCornerShape(6.dp))
            .clip(RoundedCornerShape(6.dp))
            .background(Brush.verticalGradient(listOf(Color(0xFF667078), Color(0xFF27343B), Color(0xFF0A141A))))
            .border(1.dp, accent.copy(alpha=.8f), RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(Modifier.width(28.dp).height(5.dp).shadow(3.dp, RoundedCornerShape(2.dp))
            .background(Brush.verticalGradient(listOf(Color(0xFFDAE4E5), accent, Color(0xFF29343A))))
            .border(.5.dp, accent, RoundedCornerShape(2.dp)))
        Spacer(Modifier.height(4.dp))
        Text(if (date == null) "—" else if (day) "☼" else "☾", color = accent, fontSize = 22.sp)
        if (date != null) Text(date, color = Color.White, fontSize = 7.sp, fontWeight = FontWeight.Bold)
        Box(Modifier.fillMaxWidth().height(2.dp).background(accent.copy(alpha=.65f)))
    }
}
