package com.example.jarvis

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.google.android.filament.Engine
import io.github.sceneview.SceneView
import io.github.sceneview.SurfaceType
import io.github.sceneview.loaders.ModelLoader
import io.github.sceneview.model.ModelInstance
import io.github.sceneview.node.ModelNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.util.zip.GZIPInputStream

internal enum class JarvisSceneKind(val assetPath: String, val scale: Float) {
    CORE("models/jarvis_core.glb.gz", 2.45f),
    ANDROID("models/jarvis_hologram_android.glb.gz", 2.65f),
    ARCHIVE("models/jarvis_archive_chamber.glb.gz", 5.4f)
}

/** One Filament engine is shared by all dashboard scenes. Compressed GLBs are expanded on IO; Filament creation stays on Main. */
@Composable
internal fun Jarvis3DScene(kind: JarvisSceneKind, engine: Engine, modelLoader: ModelLoader, modifier: Modifier = Modifier, fallback: @Composable () -> Unit = {}) {
    val context = LocalContext.current
    val model = produceState<ModelInstance?>(initialValue = null, key1 = modelLoader, key2 = kind) {
        val bytes = withContext(Dispatchers.IO) {
            runCatching { context.assets.open(kind.assetPath).use { input -> GZIPInputStream(input).use { it.readBytes() } } }.getOrNull()
        }
        value = bytes?.let { payload -> withContext(Dispatchers.Main.immediate) { runCatching { modelLoader.createModelInstance(ByteBuffer.wrap(payload)) }.getOrNull() } }
    }.value
    Box(modifier.background(Brush.verticalGradient(listOf(Color(0xFF02070C), Color(0xFF061722), Color(0xFF010407))))) {
        SceneView(modifier = Modifier.fillMaxSize(), surfaceType = SurfaceType.TextureSurface, engine = engine, modelLoader = modelLoader) {
            model?.let { ModelNode(modelInstance = it, scaleToUnits = kind.scale, autoAnimate = true) }
        }
        if (model == null) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { fallback() }
    }
}
