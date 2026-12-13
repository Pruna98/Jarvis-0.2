package com.example.jarvis

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

private val PassageCyan=Color(0xFF55E6F2)
private val PassageGold=Color(0xFFFFB33D)
private val PassageSteel=Color(0xFF294653)


@Composable
internal fun ArchivePassage(app:JarvisApplication,onDay:()->Unit,onNight:()->Unit,onCalls:(Int)->Unit,onDismiss:()->Unit) {
    val progress=remember{Animatable(0f)}
    var arrived by remember{mutableStateOf(false)}
    var callMenuVisible by remember{mutableStateOf(false)}
    var dayDates by remember{mutableStateOf<List<String>>(emptyList())}
    var nightDates by remember{mutableStateOf<List<String>>(emptyList())}
    var dayCounts by remember{mutableStateOf<Map<String,Int>>(emptyMap())}
    var nightCounts by remember{mutableStateOf<Map<String,Int>>(emptyMap())}
    var callCount by remember{mutableIntStateOf(0)}
    var contactCount by remember{mutableIntStateOf(0)}
    var importantCount by remember{mutableIntStateOf(0)}
    var selectedDate by remember{mutableStateOf(LocalDate.now())}
    LaunchedEffect(app) {
        val fmt=DateTimeFormatter.ofPattern("dd.MM.yyyy")
        fun dateOf(ts: Long)=fmt.format(Date(ts).toInstant().atZone(ZoneId.systemDefault()))
        val data=runCatching { withContext(Dispatchers.IO) {
            listOf(
                app.repository.getArchiveByCategory("DAY",500),
                app.repository.getArchiveByCategory("NIGHT",500),
                app.repository.getArchiveByCategory("CALL",500),
                app.repository.getImportantArchive(500)
            )
        }}.getOrNull()
        if(data!=null){
            val d=data[0]; val n=data[1]; val c=data[2]; val imp=data[3]
            dayDates=d.map{dateOf(it.createdAt)}.distinct().take(6)
            nightDates=n.map{dateOf(it.createdAt)}.distinct().take(6)
            dayCounts=d.groupingBy{dateOf(it.createdAt)}.eachCount()
            nightCounts=n.groupingBy{dateOf(it.createdAt)}.eachCount()
            callCount=c.size
            contactCount=c.map{it.contactName.orEmpty().trim()}.filter{it.isNotBlank()}.distinct().size
            importantCount=imp.size
        }
    }
    val menuProgress=remember{Animatable(0f)}
    LaunchedEffect(callMenuVisible){if(callMenuVisible){menuProgress.snapTo(0f);menuProgress.animateTo(1f,tween(280))}}
    LaunchedEffect(Unit){progress.animateTo(1f,tween(1350));delay(90);arrived=true}
    BoxWithConstraints(Modifier.fillMaxSize().background(Color(0xFF02070B))) {
        val portrait=maxHeight>maxWidth
        ArchivePassageRoomCanvas(Modifier.fillMaxSize())
        if (!arrived) {
            ArchivePassageTravelCanvas(progress.value, Modifier.fillMaxSize())
            JarvisCoreImage(
                Modifier.size(minOf(maxWidth, maxHeight) * .55f).align(Alignment.Center)
                    .graphicsLayer {
                        val scale = .3f + progress.value * 1.1f
                        scaleX = scale
                        scaleY = scale
                        alpha = 1f - progress.value * .3f
                    }
            )
        }
        if(arrived) {
            val totalBytes=app.applicationContext.filesDir.totalSpace
            val usedBytes=(totalBytes-app.applicationContext.filesDir.usableSpace).coerceAtLeast(0L)
            ArchivePassageContent(
                dayDates=dayDates,
                nightDates=nightDates,
                usedBytes=usedBytes,
                totalBytes=totalBytes,
                dayCounts=dayCounts,
                nightCounts=nightCounts,
                callCount=callCount,
                contactCount=contactCount,
                importantCount=importantCount,
                portrait=portrait,
                selectedDate=selectedDate,
                onSelectDate={selectedDate=it},
                onDay=onDay,
                onNight=onNight,
                onCallsMenu={callMenuVisible=true},
                onDismiss=onDismiss
            )
        } else Text("ПЕРЕХОД В АРХИВ",color=PassageCyan.copy(alpha=1f-progress.value),fontSize=10.sp,letterSpacing=3.sp,
            modifier=Modifier.align(Alignment.BottomCenter).padding(bottom=48.dp))
        if(callMenuVisible) ArchiveCallsMenu(
            menuProgressValue=menuProgress.value,
            onSelect={onCalls(it)},
            onDismissMenu={callMenuVisible=false},
            callCount=callCount
        )
    }
}

@Composable
internal fun ArchivePassageRoomCanvas(modifier: Modifier = Modifier) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val cx = w * .5f
            val outer = androidx.compose.ui.graphics.Path().apply {
                moveTo(w * .12f, h * .075f); lineTo(w * .88f, h * .075f)
                lineTo(w * .96f, h * .77f); lineTo(w * .04f, h * .77f); close()
            }
            val inner = androidx.compose.ui.graphics.Path().apply {
                moveTo(w * .17f, h * .105f); lineTo(w * .83f, h * .105f)
                lineTo(w * .89f, h * .745f); lineTo(w * .11f, h * .745f); close()
            }
            drawRect(Brush.verticalGradient(listOf(Color(0xFF020509), Color(0xFF10232D), Color(0xFF02070B))))
            drawCircle(Brush.radialGradient(listOf(Color(0x3300DFFF), Color.Transparent), Offset(cx, h * .43f), w * .72f), w * .72f, Offset(cx, h * .43f))
            // Portal rings on the left wall, partially offscreen (etalon).
            val portalCenter = Offset(-w * .06f, h * .30f)
            listOf(.16f to .30f, .24f to .20f, .32f to .12f).forEach { (radiusFraction, ringAlpha) ->
                drawCircle(PassageCyan.copy(alpha = ringAlpha), w * radiusFraction, portalCenter, style = Stroke(2.dp.toPx()))
            }
            drawPath(outer, Brush.verticalGradient(listOf(Color(0xFF53636B), Color(0xFF162831), Color(0xFF050C12))))
            drawPath(outer, Color(0xFF37DDF2).copy(alpha = .8f), style = Stroke(1.3.dp.toPx()))
            drawPath(inner, Brush.verticalGradient(listOf(Color(0xFF06131B), Color(0xFF02080D), Color(0xFF101D24))))
            drawPath(inner, Color(0xFF8AF6FF).copy(alpha = .22f), style = Stroke(1.dp.toPx()))
            // Structural ribs and recessed ceiling light strips.
            for (i in 0..5) {
                val x = w * (.19f + i * .124f)
                drawLine(Color(0xFF8DA0A8).copy(alpha = .18f), Offset(x, h * .1f), Offset(cx + (x - cx) * 1.12f, h * .75f), 1.2.dp.toPx())
            }
            drawLine(PassageCyan.copy(alpha = .95f), Offset(w * .25f, h * .09f), Offset(w * .75f, h * .09f), 3.dp.toPx())
            drawLine(PassageGold.copy(alpha = .8f), Offset(w * .16f, h * .13f), Offset(w * .16f, h * .72f), 2.4.dp.toPx())
            drawLine(PassageCyan.copy(alpha = .8f), Offset(w * .84f, h * .13f), Offset(w * .84f, h * .72f), 2.4.dp.toPx())
            drawLine(PassageGold.copy(alpha = .7f), Offset(w * .22f, h * .23f), Offset(w * .78f, h * .23f), 4.dp.toPx())
            drawLine(PassageGold.copy(alpha = .7f), Offset(w * .22f, h * .43f), Offset(w * .78f, h * .43f), 4.dp.toPx())
            drawLine(PassageGold.copy(alpha = .7f), Offset(w * .22f, h * .63f), Offset(w * .78f, h * .63f), 4.dp.toPx())
            // Side cabinets and metallic bevels.
            drawRoundRect(Brush.horizontalGradient(listOf(Color(0xFF07131B), Color(0xFF53636B), Color(0xFF0A1921))), Offset(w * .035f, h * .34f), Size(w * .12f, h * .36f), androidx.compose.ui.geometry.CornerRadius(12.dp.toPx()))
            drawRoundRect(PassageCyan.copy(alpha = .75f), Offset(w * .035f, h * .34f), Size(w * .12f, h * .36f), androidx.compose.ui.geometry.CornerRadius(12.dp.toPx()), style = Stroke(1.2.dp.toPx()))
            drawRoundRect(Brush.horizontalGradient(listOf(Color(0xFF07131B), Color(0xFF46565D), Color(0xFF07131B))), Offset(w * .85f, h * .34f), Size(w * .115f, h * .36f), androidx.compose.ui.geometry.CornerRadius(12.dp.toPx()))
            drawRoundRect(PassageCyan.copy(alpha = .65f), Offset(w * .85f, h * .34f), Size(w * .115f, h * .36f), androidx.compose.ui.geometry.CornerRadius(12.dp.toPx()), style = Stroke(1.2.dp.toPx()))
            // Recessed cabinet on the right wall — slightly behind the plane.
            val cabinetRight = w * .915f
            val cabinetTop = h * .42f
            val cabinetBottom = h * .76f
            val cabinetDepth = w * .045f
            val cabinetFront = cabinetRight - cabinetDepth
            val cabinet = Path().apply {
                moveTo(cabinetFront, cabinetTop)
                lineTo(cabinetRight, cabinetTop)
                lineTo(cabinetRight, cabinetBottom)
                lineTo(cabinetFront, cabinetBottom)
                close()
            }
            drawPath(
                cabinet,
                Brush.horizontalGradient(listOf(Color(0xFF102B33), Color(0xFF061B24), Color(0xFF03090E)))
            )
            drawPath(
                cabinet,
                PassageCyan.copy(alpha = .6f),
                style = Stroke(2.dp.toPx())
            )
            // Cabinet handles glow.
            for (y in listOf(cabinetTop + (cabinetBottom - cabinetTop) * .35f, cabinetTop + (cabinetBottom - cabinetTop) * .65f)) {
                drawCircle(PassageGold.copy(alpha = .85f), w * .014f, Offset(cabinetFront + w * .01f, y))
            }
        }
        JarvisRoomFloorGrid(Modifier.fillMaxSize())
        JarvisRoomPlatformGlow(Modifier.fillMaxSize())
}

@Composable
internal fun ArchivePassageTravelCanvas(progressValue: Float, modifier: Modifier = Modifier) {
            Canvas(Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val shortSide = minOf(w, h)
                val p = progressValue.coerceIn(0f, 1f)
                val fade = (1f - ((p - .48f) / .52f).coerceIn(0f, 1f)).coerceIn(0f, 1f)
                val radius = shortSide * if (p < .48f) .075f + .36f * (p / .48f) else .435f + 2.2f * ((p - .48f) / .52f)
                val pan = ((p - .68f) / .32f).coerceIn(0f, 1f)
                val center = Offset(w * (.5f + .38f * p), h * (.40f - .02f * p))
                drawRect(Color.Black.copy(alpha = .46f * (1f - p)))
                drawCircle(
                    Brush.radialGradient(
                        listOf(Color(0xFFF2FFFF).copy(alpha = fade), Color(0xFF40E9FF).copy(alpha = fade), Color(0xFF075578).copy(alpha = fade), Color(0xFF020B14).copy(alpha = fade)),
                        center = center - Offset(radius * .22f, radius * .28f),
                        radius = radius * 1.35f
                    ),
                    radius,
                    center
                )
                drawCircle(PassageCyan.copy(alpha = .88f * fade), radius * .985f, center, style = Stroke(1.7.dp.toPx()))
                for (i in -2..2) {
                    val width = radius * (1.7f - kotlin.math.abs(i) * .28f)
                    val height = radius * (1.55f - kotlin.math.abs(i) * .22f)
                    drawOval(
                        PassageCyan.copy(alpha = (.36f - kotlin.math.abs(i) * .045f) * fade),
                        Offset(center.x - width * .5f, center.y - height * .5f),
                        Size(width, height),
                        style = Stroke((1.1f + (2 - kotlin.math.abs(i)) * .2f).dp.toPx())
                    )
                    drawOval(
                        Color(0xFF99F6FF).copy(alpha = .42f * fade),
                        Offset(center.x - radius * .94f, center.y - radius * (i * .17f + .035f)),
                        Size(radius * 1.88f, radius * .07f),
                        style = Stroke(.9.dp.toPx())
                    )
                }
                drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = fade), PassageCyan.copy(alpha = .7f * fade), Color.Transparent), center, radius * .44f), radius * .44f, center)
                drawCircle(Color.White.copy(alpha = fade), radius * .045f, center)
            }
}

@Composable
internal fun ArchivePassageContent(
    dayDates: List<String>,
    nightDates: List<String>,
    usedBytes: Long,
    totalBytes: Long,
    dayCounts: Map<String,Int> = emptyMap(),
    nightCounts: Map<String,Int> = emptyMap(),
    callCount: Int = 0,
    contactCount: Int = 0,
    importantCount: Int = 0,
    portrait: Boolean,
    selectedDate: LocalDate = LocalDate.now(),
    onSelectDate: (LocalDate) -> Unit = {},
    onDay: () -> Unit,
    onNight: () -> Unit,
    onCallsMenu: () -> Unit,
    onDismiss: () -> Unit
) {
            Column(Modifier.fillMaxSize().padding(horizontal=24.dp,vertical=8.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                Row(Modifier.fillMaxWidth().height(52.dp),verticalAlignment=Alignment.CenterVertically) {
                    Text("АРХИВ",color=Color(0xFFE9FCFF),fontSize=25.sp,fontWeight=FontWeight.Bold,letterSpacing=3.sp)
                    Spacer(Modifier.weight(1f))
                    Row(Modifier.shadow(10.dp,RoundedCornerShape(10.dp)).clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF07151C).copy(alpha=.88f))
                        .border(1.dp,PassageCyan.copy(alpha=.55f),RoundedCornerShape(10.dp)).padding(horizontal=8.dp,vertical=5.dp),
                        verticalAlignment=Alignment.CenterVertically) {
                        Column(horizontalAlignment=Alignment.End) {
                            Text("ПАМЯТЬ",color=PassageCyan,fontSize=8.sp,letterSpacing=1.5.sp)
                            Text("${usedBytes/1_000_000_000} / ${totalBytes/1_000_000_000} ГБ",color=Color.White,fontSize=10.sp,fontWeight=FontWeight.SemiBold)
                            Box(Modifier.width(84.dp).height(4.dp).clip(RoundedCornerShape(4.dp)).background(Color(0xFF183B45))) {
                                Box(Modifier.fillMaxWidth(if(totalBytes>0)usedBytes.toFloat()/totalBytes else 0f).fillMaxHeight().background(PassageCyan))
                            }
                        }
                        Spacer(Modifier.width(7.dp))
                        Box(Modifier.clip(RoundedCornerShape(8.dp)).background(Color(0xFF0B2B36))
                            .border(1.dp,PassageCyan.copy(alpha=.7f),RoundedCornerShape(8.dp)).padding(horizontal=6.dp,vertical=3.dp)) {
                            Text("${if(totalBytes>0)((usedBytes*100+totalBytes/2)/totalBytes).toInt() else 0}%",color=PassageCyan,fontSize=10.sp,fontWeight=FontWeight.Bold)
                        }
                    }
                    Text("×",color=PassageCyan,fontSize=27.sp,modifier=Modifier.clickable(onClick=onDismiss).padding(start=10.dp))
                }
                Row(Modifier.fillMaxWidth().height(46.dp),horizontalArrangement=Arrangement.spacedBy(7.dp)) {
                    PassageModeTab("☼","ДЕНЬ",PassageGold,Modifier.weight(1f),onDay)
                    PassageModeTab("☾","НОЧЬ",PassageCyan,Modifier.weight(1f),onNight)
                }
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth().height(40.dp),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    PassageDateSelector(selectedDate.dayOfMonth.toString(), Modifier.weight(.9f), {onSelectDate(selectedDate.minusDays(1))}, {onSelectDate(selectedDate.plusDays(1))})
                    PassageDateSelector(selectedDate.format(DateTimeFormatter.ofPattern("LLLL", Locale("ru"))).replaceFirstChar { it.titlecase(Locale("ru")) }, Modifier.weight(1.5f), {onSelectDate(selectedDate.minusMonths(1))}, {onSelectDate(selectedDate.plusMonths(1))})
                    PassageDateSelector(selectedDate.year.toString(), Modifier.weight(1f), {onSelectDate(selectedDate.minusYears(1))}, {onSelectDate(selectedDate.plusYears(1))})
                }
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth().weight(1f),horizontalArrangement=Arrangement.spacedBy(7.dp)) {
                    Column(Modifier.width(if(portrait)68.dp else 88.dp).fillMaxHeight().graphicsLayer{rotationY=4f;cameraDistance=34f*density},verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.fillMaxWidth().weight(.52f).shadow(18.dp,RoundedCornerShape(10.dp))
                            .clip(RoundedCornerShape(10.dp)).background(Brush.verticalGradient(listOf(Color(0xFF56666D),Color(0xFF0B1C24),Color(0xFF263B44))))
                            .clickable{onCallsMenu()}.padding(5.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
                            listOf(Triple("▦","По дате",callCount),Triple("♙","По контакту",contactCount),Triple("☆","Важное",importantCount)).forEachIndexed{index,(symbol,label,count)->
                                Box(Modifier.fillMaxWidth().weight(1f).padding(vertical=3.dp).shadow(5.dp,RoundedCornerShape(5.dp))
                                    .background(Brush.verticalGradient(listOf(Color(0xFF294653),Color(0xFF07151C))),RoundedCornerShape(5.dp)),contentAlignment=Alignment.Center){
                                    Column(horizontalAlignment=Alignment.CenterHorizontally) {
                                        Text(symbol,color=if(index==2)PassageGold else PassageCyan,fontSize=14.sp)
                                        Spacer(Modifier.height(2.dp))
                                        Text(label,color=if(index==2)PassageGold else PassageCyan,fontSize=7.sp,maxLines=2,textAlign=androidx.compose.ui.text.style.TextAlign.Center)
                                        if(count>0) Text(count.toString(),color=if(index==2)PassageGold else PassageCyan,fontSize=8.sp,fontWeight=FontWeight.Bold)
                                    }
                                }
                            }
                        }
                        Column(Modifier.fillMaxWidth().weight(.40f).shadow(16.dp,RoundedCornerShape(8.dp)).clip(RoundedCornerShape(8.dp))
                            .background(Brush.verticalGradient(listOf(Color(0xFF5B6B72),Color(0xFF16262F),Color(0xFF050C12))))
                            .border(1.dp,PassageCyan.copy(alpha=.45f),RoundedCornerShape(8.dp))) {
                            Box(Modifier.fillMaxWidth().height(20.dp).background(Brush.verticalGradient(listOf(Color(0xFF9AA2A3),Color(0xFF45545B),Color(0xFF26333A)))))
                            Box(Modifier.fillMaxWidth().weight(1f).padding(4.dp).border(.7.dp,PassageCyan.copy(alpha=.35f),RoundedCornerShape(4.dp)))
                            Box(Modifier.fillMaxWidth().height(3.dp).background(Color(0xFF02070B)))
                            Box(Modifier.fillMaxWidth().weight(1f).padding(4.dp).border(.7.dp,PassageCyan.copy(alpha=.35f),RoundedCornerShape(4.dp)))
                        }
                    }
                    Column(Modifier.weight(1f).fillMaxHeight(.80f).graphicsLayer{rotationY=-4f;cameraDistance=34f*density}.shadow(24.dp,RoundedCornerShape(12.dp)).clip(RoundedCornerShape(12.dp))
                        .background(Brush.verticalGradient(listOf(Color(0xFF46545B),Color(0xFF14242E),Color(0xFF03090E)))).padding(7.dp),
                        verticalArrangement=Arrangement.spacedBy(6.dp)) {
                        repeat(3){shelf->
                            Row(Modifier.weight(1f).fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                                PassageCrate(dayDates.getOrNull(shelf),true,Modifier.weight(1f).fillMaxHeight(),count=dayCounts[dayDates.getOrNull(shelf)]){onDay()}
                                PassageCrate(nightDates.getOrNull(shelf),false,Modifier.weight(1f).fillMaxHeight(),count=nightCounts[nightDates.getOrNull(shelf)]){onNight()}
                            }
                            Box(Modifier.fillMaxWidth().height(22.dp),contentAlignment=Alignment.Center) {
                                Box(Modifier.fillMaxWidth().height(9.dp).shadow(9.dp)
                                    .background(Brush.verticalGradient(listOf(Color(0xFFB9C2C4),Color(0xFF3E515B),Color(0xFF111E26)))))
                                Box(Modifier.shadow(6.dp,RoundedCornerShape(4.dp)).clip(RoundedCornerShape(4.dp))
                                    .background(Brush.verticalGradient(listOf(Color(0xFF294653),Color(0xFF07151C))),RoundedCornerShape(4.dp))
                                    .border(1.dp,Color.White.copy(alpha=.55f),RoundedCornerShape(4.dp)).padding(horizontal=14.dp,vertical=3.dp)) {
                                    Text(dayDates.getOrNull(shelf) ?: nightDates.getOrNull(shelf) ?: "—",color=Color.White,fontSize=10.sp,fontWeight=FontWeight.Bold)
                                }
                            }
                        }
                    }
                    Box(Modifier.width(10.dp).fillMaxHeight().clip(RoundedCornerShape(5.dp)).background(Color(0xFF0B1C24)).border(1.dp,PassageCyan.copy(alpha=.6f),RoundedCornerShape(5.dp))) {
                        Box(Modifier.fillMaxWidth().fillMaxHeight(if(totalBytes>0)(usedBytes.toFloat()/totalBytes).coerceIn(.08f,1f) else .08f).background(PassageCyan.copy(alpha=.85f),RoundedCornerShape(5.dp)).align(Alignment.TopCenter))
                    }
                }
                Text("Выберите ячейку дня или ночи · архив звонков расположен слева",color=Color(0xFF8BAAB3),fontSize=9.sp,modifier=Modifier.padding(top=6.dp,bottom=3.dp))
                Spacer(Modifier.weight(.18f))
            }
}

@Composable
internal fun ArchiveCallsMenu(menuProgressValue: Float, onSelect: (Int) -> Unit, onDismissMenu: () -> Unit, callCount: Int = 0) {
        Box(Modifier.fillMaxSize().background(Color(0xCC01070B)).clickable{onDismissMenu()},contentAlignment=Alignment.Center){
            Column(Modifier.fillMaxWidth(.88f).alpha(menuProgressValue).scale(.94f+.06f*menuProgressValue).shadow(26.dp,RoundedCornerShape(16.dp))
                .clip(RoundedCornerShape(16.dp)).background(Brush.verticalGradient(listOf(Color(0xFF304B56),Color(0xFF081820),Color(0xFF03090D)))).padding(18.dp),
                verticalArrangement=Arrangement.spacedBy(12.dp)){
                Text("АРХИВ ЗВОНКОВ",color=PassageCyan,fontSize=13.sp,letterSpacing=2.sp,fontWeight=FontWeight.Bold)
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(5.dp)){
                    listOf("По датам","По контактам","Важное").forEachIndexed{index,label->
                        Box(Modifier.weight(1f).shadow(9.dp,RoundedCornerShape(8.dp)).clip(RoundedCornerShape(8.dp))
                            .background(Brush.verticalGradient(listOf(Color(0xFF35535F),Color(0xFF0B1C25))))
                            .clickable{onDismissMenu();onSelect(index)}.padding(horizontal=4.dp,vertical=14.dp),contentAlignment=Alignment.Center){
                            Text(label,color=if(index==2)PassageGold else PassageCyan,fontSize=9.sp)
                        }
                    }
                }
                if(callCount>0) Text("Звонков в архиве: $callCount",color=Color(0xFF8BAAB3),fontSize=11.sp)
                Text("Закрыть",color=PassageCyan,modifier=Modifier.align(Alignment.End).clickable{onDismissMenu()}.padding(8.dp))
            }
        }
}

@Composable
private fun PassageModeTab(icon:String,label:String,accent:Color,modifier:Modifier,onClick:()->Unit){
    Row(modifier.shadow(14.dp,RoundedCornerShape(9.dp)).clip(RoundedCornerShape(9.dp))
        .background(Brush.verticalGradient(listOf(Color(0xFF536B75),Color(0xFF091820),Color(0xFF172A33))))
        .border(1.5.dp,accent,RoundedCornerShape(9.dp)).clickable(onClick=onClick),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.Center){
        Text(icon,color=accent,fontSize=22.sp);Spacer(Modifier.width(8.dp))
        Text(label,color=accent,fontSize=14.sp,fontWeight=FontWeight.Bold,letterSpacing=2.sp)
    }
}

@Composable
private fun PassageDateSelector(value:String,modifier:Modifier,onDecrease:()->Unit,onIncrease:()->Unit){
    Row(modifier.shadow(9.dp,RoundedCornerShape(8.dp)).clip(RoundedCornerShape(8.dp))
        .background(Brush.verticalGradient(listOf(Color(0xFF536B75),Color(0xFF091820),Color(0xFF172A33))))
        .border(1.dp,PassageCyan.copy(alpha=.7f),RoundedCornerShape(8.dp)).padding(horizontal=4.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.Center){
        Text("‹",color=PassageCyan,fontSize=16.sp,modifier=Modifier.clickable(onClick=onDecrease).padding(horizontal=6.dp,vertical=8.dp))
        Spacer(Modifier.weight(1f))
        Text(value,color=Color.White,fontSize=12.sp,fontWeight=FontWeight.Bold,maxLines=1)
        Spacer(Modifier.weight(1f))
        Text("›",color=PassageCyan,fontSize=16.sp,modifier=Modifier.clickable(onClick=onIncrease).padding(horizontal=6.dp,vertical=8.dp))
    }
}

@Composable
private fun PassageCrate(date:String?,day:Boolean,modifier:Modifier,count:Int?=null,onClick:()->Unit){
    val accent=if(day)PassageGold else PassageCyan
    Row(modifier.shadow(18.dp,RoundedCornerShape(7.dp)).clip(RoundedCornerShape(7.dp))
        .background(Brush.verticalGradient(listOf(Color(0xFF7E8B8F),Color(0xFF2E3E46),Color(0xFF0A151B))))
        .border(1.5.dp,accent,RoundedCornerShape(7.dp)).clickable(onClick=onClick).padding(5.dp)){
      Column(Modifier.weight(1f).fillMaxHeight(),
        horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Top){
        Box(Modifier.fillMaxWidth(.94f).height(16.dp).graphicsLayer{rotationX=-58f;cameraDistance=8f*density}
            .clip(RoundedCornerShape(3.dp))
            .background(Brush.verticalGradient(listOf(Color(0xFFC7D2D4),Color(0xFF71828A),Color(0xFF3E515B))))
            .border(.7.dp,Color.White.copy(alpha=.5f),RoundedCornerShape(3.dp)))
        Box(Modifier.fillMaxWidth().height(20.dp).shadow(6.dp,RoundedCornerShape(3.dp))
            .clip(RoundedCornerShape(3.dp))
            .background(Brush.verticalGradient(listOf(Color(0xFFB9C2C4),Color(0xFF5A6A71),Color(0xFF26333A))))
            .border(.7.dp,Color.White.copy(alpha=.55f),RoundedCornerShape(3.dp)),contentAlignment=Alignment.Center){
            Box(Modifier.width(20.dp).height(11.dp).shadow(4.dp,RoundedCornerShape(2.dp))
                .background(Brush.verticalGradient(listOf(Color.White,accent,Color(0xFF26333A))),RoundedCornerShape(2.dp))
                .border(.7.dp,Color.White.copy(alpha=.6f),RoundedCornerShape(2.dp)))
        }
        Spacer(Modifier.height(8.dp))
        Text(if(day)"☼" else "☾",color=accent,fontSize=30.sp)
        if(count!=null) Text("$count зап.",color=accent,fontSize=8.sp,fontWeight=FontWeight.Bold)
        else if(date!=null) Text(date,color=accent,fontSize=7.sp)
      }
      Box(Modifier.width(9.dp).fillMaxHeight().clip(RoundedCornerShape(3.dp))
          .background(Brush.horizontalGradient(listOf(Color(0xFF3E515B),Color(0xFF0B151B)))))
    }
}
