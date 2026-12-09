package com.example.jarvis

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.google.android.filament.Engine
import io.github.sceneview.SceneView
import io.github.sceneview.SurfaceType
import io.github.sceneview.loaders.ModelLoader
import io.github.sceneview.math.Position
import io.github.sceneview.math.Rotation
import io.github.sceneview.node.ModelNode
import io.github.sceneview.rememberModelInstance

internal enum class JarvisSceneKind(val assetPath: String, val scale: Float) {
    CORE("models/jarvis_core.glb", 2.45f),
    ANDROID("models/jarvis_hologram_android.glb", 2.65f),
    ANDROID_BUST("models/jarvis_hologram_android.glb", 2.65f),
    ARCHIVE("models/jarvis_archive_chamber.glb", 3.0f),
    HUD("models/jarvis_hud_modules.glb", 4.2f)
}

@Composable
internal fun Jarvis3DScene(
    kind: JarvisSceneKind,
    engine: Engine,
    modelLoader: ModelLoader,
    modifier: Modifier = Modifier,
    fallback: @Composable () -> Unit = {}
) {
    val model = rememberModelInstance(modelLoader, kind.assetPath)
    val hudModel = rememberModelInstance(modelLoader, "models/jarvis_hud_modules.glb")
    val transition = rememberInfiniteTransition(label = "jarvis-scene")
    val rotationY = when (kind) {
        JarvisSceneKind.CORE -> transition.animateFloat(0f, 360f, infiniteRepeatable(tween(42000, easing = FastOutSlowInEasing)), label = "core-orbit").value
        JarvisSceneKind.ANDROID, JarvisSceneKind.ANDROID_BUST -> transition.animateFloat(-2.5f, 2.5f, infiniteRepeatable(tween(3600, easing = FastOutSlowInEasing), repeatMode = RepeatMode.Reverse), label = "android-turn").value
        JarvisSceneKind.HUD -> transition.animateFloat(-1.2f, 1.2f, infiniteRepeatable(tween(5200, easing = FastOutSlowInEasing), repeatMode = RepeatMode.Reverse), label = "hud-drift").value
        JarvisSceneKind.ARCHIVE -> transition.animateFloat(-1f, 1f, infiniteRepeatable(tween(7000, easing = FastOutSlowInEasing), repeatMode = RepeatMode.Reverse), label = "archive-drift").value
    }
    val bobY = when (kind) {
        JarvisSceneKind.ANDROID, JarvisSceneKind.ANDROID_BUST -> transition.animateFloat(-.035f, .035f, infiniteRepeatable(tween(2400, easing = FastOutSlowInEasing), repeatMode = RepeatMode.Reverse), label = "android-float").value
        JarvisSceneKind.CORE -> transition.animateFloat(-.018f, .018f, infiniteRepeatable(tween(3000, easing = FastOutSlowInEasing), repeatMode = RepeatMode.Reverse), label = "core-breathe").value
        else -> 0f
    }
    val cameraDistance = when (kind) {
        JarvisSceneKind.CORE -> 6.8f
        JarvisSceneKind.ANDROID -> 4.5f
        JarvisSceneKind.ANDROID_BUST -> 3.75f
        JarvisSceneKind.ARCHIVE -> 5.2f
        JarvisSceneKind.HUD -> 7.2f
    }
    val targetY = when (kind) {
        JarvisSceneKind.ANDROID_BUST -> .62f
        JarvisSceneKind.CORE -> -.42f
        else -> 0f
    }
    val cameraNode = io.github.sceneview.rememberCameraNode(engine) {
        position = Position(x = 0f, y = targetY + .10f, z = cameraDistance)
        lookAt(Position(0f, targetY, 0f))
    }
    Box(modifier.background(Brush.verticalGradient(listOf(Color(0xFF02070C), Color(0xFF061722), Color(0xFF010407))))) {
        SceneView(
            modifier = Modifier.fillMaxSize(),
            surfaceType = SurfaceType.TextureSurface,
            engine = engine,
            modelLoader = modelLoader,
            cameraNode = cameraNode,
            cameraManipulator = null
        ) {
            if (kind == JarvisSceneKind.ANDROID || kind == JarvisSceneKind.ANDROID_BUST) {
                hudModel?.let { modules ->
                    ModelNode(
                        modelInstance = modules,
                        scaleToUnits = 4.2f,
                        position = Position(z = -.55f),
                        rotation = Rotation(y = rotationY)
                    )
                }
            }
            model?.let {
                ModelNode(
                    modelInstance = it,
                    scaleToUnits = kind.scale,
                    autoAnimate = true,
                    position = Position(y = bobY),
                    rotation = Rotation(y = rotationY)
                )
            }
        }
        if (model == null) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { fallback() }
    }
}
