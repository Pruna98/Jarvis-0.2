package com.example.jarvis

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/** Shared perspective room stage that visually mounts Jarvis panels into one 3D space. */
internal const val RoomHorizonFraction = .68f

internal val SeamLine = Color(0xFF22BBD2).copy(alpha = .18f)

@Composable
internal fun JarvisRoomBackdrop(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val horizon = h * RoomHorizonFraction
        val center = w * .5f
        drawRect(Brush.verticalGradient(listOf(Color(0xFF010407), Color(0xFF07141D), Color(0xFF02070B))))

        val ceiling = Path().apply {
            moveTo(0f, 0f)
            lineTo(w, 0f)
            lineTo(w * .92f, horizon)
            lineTo(w * .08f, horizon)
            close()
        }
        drawPath(ceiling, Brush.verticalGradient(listOf(Color(0xFF101F28), Color(0xFF061018), Color(0xFF03090E))))

        val leftWall = Path().apply {
            moveTo(0f, 0f)
            lineTo(w * .08f, horizon)
            lineTo(w * .08f, h)
            lineTo(0f, h)
            close()
        }
        val rightWall = Path().apply {
            moveTo(w, 0f)
            lineTo(w * .92f, horizon)
            lineTo(w * .92f, h)
            lineTo(w, h)
            close()
        }
        drawPath(leftWall, Brush.horizontalGradient(listOf(Color(0xFF0D1D26), Color(0xFF03090E))))
        drawPath(rightWall, Brush.horizontalGradient(listOf(Color(0xFF03090E), Color(0xFF0D1D26))))

        val floor = Path().apply {
            moveTo(w * .08f, horizon)
            lineTo(w * .92f, horizon)
            lineTo(w, h)
            lineTo(0f, h)
            close()
        }
        drawPath(floor, Brush.verticalGradient(listOf(Color(0xFF07131A), Color(0xFF020609), Color.Black), startY = horizon, endY = h))

        drawLine(SeamLine, Offset(0f, horizon), Offset(w, horizon), 1.2.dp.toPx())
        drawLine(SeamLine.copy(alpha = .3f), Offset(w * .08f, 0f), Offset(w * .08f, horizon), 1.dp.toPx())
        drawLine(SeamLine.copy(alpha = .3f), Offset(w * .92f, 0f), Offset(w * .92f, horizon), 1.dp.toPx())
        for (index in -5..5) {
            val bottomX = center + index * w * .13f
            drawLine(SeamLine.copy(alpha = .24f), Offset(center + index * w * .018f, horizon), Offset(bottomX, h), 1.dp.toPx())
        }
        for (fraction in listOf(.73f, .79f, .87f, .96f)) {
            val y = horizon + (h - horizon) * fraction
            val halfWidth = w * (.08f + .42f * fraction)
            drawLine(SeamLine.copy(alpha = .22f), Offset(center - halfWidth, y), Offset(center + halfWidth, y), 1.dp.toPx())
        }

        drawOval(Color(0xFF00DFFF).copy(alpha = .08f), Offset(center - w * .31f, h * .89f), Size(w * .62f, h * .075f))
        drawOval(Color(0xFF30DFF1).copy(alpha = .58f), Offset(center - w * .31f, h * .9f), Size(w * .62f, h * .07f), style = Stroke(1.6.dp.toPx()))
        drawOval(Color(0xFF30DFF1).copy(alpha = .28f), Offset(center - w * .23f, h * .915f), Size(w * .46f, h * .04f), style = Stroke(1.dp.toPx()))
    }
}

/** Recessed floor with vanishing-point grid, shared by every room canvas (VZ-12). */
@Composable
internal fun JarvisRoomFloorGrid(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val horizon = h * RoomHorizonFraction
        val center = w * .5f
        val floor = Path().apply {
            moveTo(0f, horizon)
            lineTo(w, horizon)
            lineTo(w, h)
            lineTo(0f, h)
            close()
        }
        drawPath(floor, Brush.verticalGradient(listOf(Color(0xFF07131A), Color(0xFF020609))))
        for (i in 0..16) {
            val x = w * i / 16f
            drawLine(SeamLine, Offset(center + (x - center) * .018f, horizon), Offset(x, h), 1.dp.toPx())
        }
        for (fraction in listOf(.73f, .79f, .87f, .96f)) {
            val y = horizon + (h - horizon) * fraction
            val halfWidth = w * (.08f + .42f * fraction)
            drawLine(SeamLine, Offset(center - halfWidth, y), Offset(center + halfWidth, y), 1.dp.toPx())
        }
    }
}

/** Glowing platform ellipse on the floor, shared by every room canvas (VZ-12). */
@Composable
internal fun JarvisRoomPlatformGlow(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        drawOval(Color(0xFF00DFFF).copy(alpha = .08f), Offset(w * .5f - w * .31f, h * .89f), Size(w * .62f, h * .075f))
        drawOval(Color(0xFF30DFF1).copy(alpha = .58f), Offset(w * .5f - w * .31f, h * .9f), Size(w * .62f, h * .07f), style = Stroke(1.6.dp.toPx()))
        drawOval(Color(0xFF30DFF1).copy(alpha = .28f), Offset(w * .5f - w * .23f, h * .915f), Size(w * .46f, h * .04f), style = Stroke(1.dp.toPx()))
    }
}

/**
 * Фон главного экрана под эталон 5513: чёрное пространство, тёмный перспективный
 * пол с панелями от горизонта .635h и две тонкие циановые щели света у краёв пола.
 * Комната без видимых вертикальных стен (в отличие от JarvisRoomBackdrop).
 */
@Composable
internal fun MainScreenBackdrop(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val cx = w * .5f
        val horizon = h * .635f
        drawRect(Brush.verticalGradient(listOf(Color(0xFF000000), Color(0xFF010409), Color(0xFF000000))))
        // Тёмный пол ниже горизонта.
        drawRect(
            Brush.verticalGradient(listOf(Color(0xFF06121D), Color(0xFF02070C), Color(0xFF000000))),
            topLeft = Offset(0f, horizon),
            size = Size(w, h - horizon)
        )
        val seam = Color(0xFF2A4E63).copy(alpha = .22f)
        val seamSoft = Color(0xFF2A4E63).copy(alpha = .13f)
        // Продольные швы панелей пола.
        for (i in -4..4) {
            val xTop = cx + i * w * .085f
            val xBottom = cx + i * w * .20f
            drawLine(if (i == 0) seamSoft else seam, Offset(xTop, horizon), Offset(xBottom, h), .8.dp.toPx())
        }
        // Поперечные швы.
        listOf(.14f, .32f, .54f, .78f).forEach { fraction ->
            val y = horizon + (h - horizon) * fraction
            val half = w * (.34f + .30f * fraction)
            drawLine(seamSoft, Offset(cx - half, y), Offset(cx + half, y), .8.dp.toPx())
        }
        drawLine(Color(0xFF1E4256).copy(alpha = .45f), Offset(0f, horizon), Offset(w, horizon), .8.dp.toPx())
        // Тонкие щели света у краёв пола.
        val slit = Color(0xFF35E0F2).copy(alpha = .60f)
        drawLine(slit, Offset(w * .045f, horizon + h * .012f), Offset(w * .075f, horizon + h * .003f), 2.dp.toPx())
        drawLine(slit, Offset(w * .955f, horizon + h * .012f), Offset(w * .925f, horizon + h * .003f), 2.dp.toPx())
    }
}

/** Единое ядро Джарвиса на всех экранах: supplied картинка (drawable-nodpi/jarvis_core). */
@Composable
internal fun JarvisCoreImage(modifier: Modifier = Modifier) {
    Image(
        painter = painterResource(R.drawable.jarvis_core),
        contentDescription = null,
        contentScale = ContentScale.Fit,
        modifier = modifier
    )
}
