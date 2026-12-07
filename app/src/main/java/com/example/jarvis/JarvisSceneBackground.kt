package com.example.jarvis

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.github.sceneview.SceneView
import io.github.sceneview.node.SphereNode

/**
 * Production SceneView host for the Jarvis home scene.
 * The current sphere is a procedural integration placeholder; replace it with
 * the approved Jarvis GLB asset when that asset is added to the application.
 */
@Composable
internal fun JarvisSceneBackground(modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier) {
        Canvas(Modifier.fillMaxSize()) {
            val horizon = size.height * 0.62f
            drawRect(Color.Black)
            drawLine(Color(0xFF0B536C).copy(alpha = 0.5f), Offset(0f, horizon), Offset(size.width, horizon), 1.dp.toPx())
            for (i in 0..16) {
                val x = size.width * i / 16f
                drawLine(
                    Color(0xFF123747).copy(alpha = if (i % 4 == 0) 0.5f else 0.3f),
                    Offset(size.width * 0.5f + (x - size.width * 0.5f) * 0.1f, horizon),
                    Offset(x, size.height),
                    if (i % 4 == 0) 1.1.dp.toPx() else 0.65.dp.toPx()
                )
            }
            for (i in 1..8) {
                val t = i / 8f
                val y = horizon + (size.height - horizon) * t * t
                drawLine(Color(0xFF123747).copy(alpha = 0.34f), Offset(0f, y), Offset(size.width, y), 0.7.dp.toPx())
            }
        }
        SceneView(
            modifier = Modifier
                .fillMaxWidth()
                .height(maxHeight * 0.52f)
                .align(Alignment.TopCenter)
                .offset(y = maxHeight * 0.08f)
        ) {
            addChildNode(SphereNode(radius = 0.25f))
        }
    }
}
