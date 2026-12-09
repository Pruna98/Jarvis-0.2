package com.example.jarvis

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
import io.github.sceneview.node.ModelNode
import io.github.sceneview.rememberModelInstance
import io.github.sceneview.rememberCameraNode
import io.github.sceneview.math.Position

internal enum class JarvisSceneKind(val assetPath: String, val scale: Float) {
    CORE("models/jarvis_core.glb", 2.45f),
    ANDROID("models/jarvis_hologram_android.glb", 2.65f),
    ARCHIVE("models/jarvis_archive_chamber.glb", 3.0f)
}

/**
 * Loads GLB assets through SceneView's lifecycle-aware asset loader.
 * The fallback remains visible while the model is loading or if loading fails.
 */
@Composable
internal fun Jarvis3DScene(
    kind: JarvisSceneKind,
    engine: Engine,
    modelLoader: ModelLoader,
    modifier: Modifier = Modifier,
    fallback: @Composable () -> Unit = {}
) {
    val model = rememberModelInstance(modelLoader, kind.assetPath)
    val cameraDistance = when (kind) {
        JarvisSceneKind.CORE -> 3.4f
        JarvisSceneKind.ANDROID -> 3.8f
        JarvisSceneKind.ARCHIVE -> 4.4f
    }
    val cameraNode = rememberCameraNode(engine) {
        position = Position(x = 0f, y = 0.12f, z = cameraDistance)
        lookAt(Position(0f, 0f, 0f))
    }
    Box(
        modifier.background(
            Brush.verticalGradient(
                listOf(Color(0xFF02070C), Color(0xFF061722), Color(0xFF010407))
            )
        )
    ) {
        SceneView(
            modifier = Modifier.fillMaxSize(),
            surfaceType = SurfaceType.TextureSurface,
            engine = engine,
            modelLoader = modelLoader,
            cameraNode = cameraNode,
            cameraManipulator = null
        ) {
            model?.let {
                ModelNode(
                    modelInstance = it,
                    scaleToUnits = kind.scale,
                    autoAnimate = true
                )
            }
        }
        if (model == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                fallback()
            }
        }
    }
}
