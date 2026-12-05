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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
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
/**
 * The archive is reached only after an explicit voice/chat command.
 * The camera passes through the core, then reveals the recessed archive wall.
 */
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
                val day = app.repository.getArchiveByCategory("DAY", 6).map { entry ->
                    formatter.format(Date(entry.createdAt).toInstant().atZone(ZoneId.systemDefault()))
                }.distinct().take(6)
                val night = app.repository.getArchiveByCategory("NIGHT", 6).map { entry ->
                    formatter.format(Date(entry.createdAt).toInstant().atZone(ZoneId.systemDefault()))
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
            callMenuProgress.animateTo(1f, animationSpec = tween(420))
        }
    }
    LaunchedEffect(Unit) {
        progress.animateTo(1f, animationSpec = tween(durationMillis = 2100))
        delay(120)
        arrived = true
    }

    BoxWithConstraints(
        Modifier.fillMaxSize()
            .background(Color(0xFF02070B))
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val p = progress.value
            // Dark approach corridor; perspective lines move outward as the camera advances.
            for (i in 0..14) {
                val x = size.width * i / 14f
                drawLine(
                    PassageSteel.copy(alpha = if (arrived) .22f else .10f + p * .12f),
                    Offset(size.width * .5f + (x - size.width * .5f) * (1f + p * 1.8f), size.height * .18f),
                    Offset(x, size.height),
                    strokeWidth = 1f
                )
            }
            drawLine(PassageSteel.copy(alpha = .25f), Offset(0f, size.height * .72f), Offset(size.width, size.height * .72f), 1f)

            if (!arrived) {
                // Core grows toward the viewer, then slips left as the camera continues forward/right.
                val cx = size.width * (.5f - .07f * p)
                val cy = size.height * (.39f - .025f * p)
                val radius = size.minDimension * (.075f + p * .78f)
                drawCircle(Color(0xFF1689C9).copy(alpha = .06f + .08f * (1f - p)), radius * 1.42f, Offset(cx, cy))
                drawCircle(PassageCyan.copy(alpha = .72f * (1f - p).coerceAtLeast(.02f)), radius, Offset(cx, cy), style = Stroke(width = 3f + p * 7f))
                drawCircle(Color.White.copy(alpha = .38f * (1f - p)), radius * .72f, Offset(cx, cy), style = Stroke(width = 1.5f))
            } else {
                // Recessed niche behind the core. Cabinets remain invisible until arrival.
                val left = size.width * .17f
                val top = size.height * .19f
                val width = size.width * .68f
                val height = size.height * .57f
                drawRoundRect(Color(0xFF08151D), Offset(left, top), Size(width, height), cornerRadius = androidx.compose.ui.geometry.CornerRadius(18f))
                drawRoundRect(PassageSteel.copy(alpha = .75f), Offset(left, top), Size(width, height), cornerRadius = androidx.compose.ui.geometry.CornerRadius(18f), style = Stroke(2f))
                drawLine(PassageCyan.copy(alpha = .15f), Offset(left + width / 2f, top + 8f), Offset(left + width / 2f, top + height - 8f), 1f)
            }
        }

        if (arrived) {
            Column(
                Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 22.dp).alpha(1f),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Text(
                        "×",
                        color = PassageCyan,
                        fontSize = 30.sp,
                        modifier = Modifier.clickable(onClick = onDismiss).padding(horizontal = 10.dp)
                    )
                }
                Spacer(Modifier.weight(1f))
                Text("АРХИВ", color = PassageCyan, fontSize = 11.sp, letterSpacing = 4.sp)
                Spacer(Modifier.height(18.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Plain, unmarked nightstand to the left of the recessed cabinets.
                    Box(
                        Modifier.width(64.dp).height(104.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF101F28))
                            .clickable(onClick = { callMenuVisible = true })
                    ) {
                        Box(Modifier.fillMaxWidth().height(2.dp).background(PassageSteel).align(Alignment.TopCenter))
                        Box(Modifier.fillMaxWidth().height(2.dp).background(PassageSteel).align(Alignment.BottomCenter))
                        Box(Modifier.size(4.dp).background(PassageCyan.copy(alpha = .35f), RoundedCornerShape(50)).align(Alignment.Center))
                    }
                    Spacer(Modifier.width(10.dp))
                    ArchiveCabinet(
                        label = "ДЕНЬ",
                        dates = dayDates,
                        onClick = onDay,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    ArchiveCabinet(
                        label = "НОЧЬ",
                        dates = nightDates,
                        onClick = onNight,
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.weight(1f))
                Text(
                    "Выберите шкаф или коснитесь тумбочки слева",
                    color = Color(0xFF78949E),
                    fontSize = 11.sp
                )
            }
            if (callMenuVisible) {
                Box(
                    Modifier.fillMaxSize().background(Color(0x9901070B)).clickable { callMenuVisible = false },
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        Modifier.fillMaxWidth(.88f)
                            .alpha(callMenuProgress.value)
                            .scale(.92f + .08f * callMenuProgress.value)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xF20A1A23))
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text("АРХИВ ЗВОНКОВ", color = PassageCyan, fontSize = 11.sp, letterSpacing = 2.sp)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            listOf("По датам", "По контактам", "Важное").forEachIndexed { index, label ->
                                Box(
                                    Modifier.weight(1f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(Color(0xFF102631))
                                        .clickable { callMenuVisible = false; onCalls(index) }
                                        .padding(horizontal = 5.dp, vertical = 13.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(label, color = if (index == 2) PassageCyan else Color.White, fontSize = 10.sp)
                                }
                            }
                        }
                        Text(
                            "Закрыть",
                            color = PassageCyan.copy(alpha = .8f),
                            modifier = Modifier.align(Alignment.End).clickable { callMenuVisible = false }.padding(8.dp)
                        )
                    }
                }
            }
        } else {
            Text(
                "ПЕРЕХОД В АРХИВ",
                color = PassageCyan.copy(alpha = .65f * (1f - progress.value)),
                fontSize = 10.sp,
                letterSpacing = 3.sp,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 48.dp)
            )
        }
    }
}

@Composable
private fun ArchiveCabinet(
    label: String,
    dates: List<String>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier.height(224.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xFF0A1922))
            .clickable(onClick = onClick)
            .padding(9.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Text(label, color = PassageCyan, fontSize = 11.sp, fontWeight = FontWeight.Medium, letterSpacing = 2.sp)
        repeat(3) { shelfIndex ->
            Box(
                Modifier.fillMaxWidth().weight(1f)
                    .clip(RoundedCornerShape(3.dp))
                    .background(Color(0xFF10232D))
            ) {
                Box(Modifier.fillMaxWidth().height(2.dp).background(PassageSteel).align(Alignment.TopCenter))
                Row(
                    Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 7.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    repeat(2) { boxIndex ->
                        Box(
                            Modifier.weight(1f).fillMaxHeight()
                                .padding(horizontal = 3.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(Color(0xFF172F3A))
                        ) {
                            Text(
                                dates.getOrNull(shelfIndex * 2 + boxIndex) ?: "—",
                                color = PassageCyan.copy(alpha = .65f),
                                fontSize = 8.sp,
                                modifier = Modifier.align(Alignment.Center)
                            )
                        }
                    }
                }
            }
        }
    }
}
