package com.yujian.ai.backgrounddemo.scene3d.gl

import android.content.Context
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.util.AttributeSet
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.yujian.ai.backgrounddemo.scene3d.WaterScene3D
import com.yujian.ai.backgrounddemo.scene3d.gl.WaterScene3DRenderer.DebugMode
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * GLES3-backed Composite host. Chosen over TextureView/Canvas because GLSurfaceView provides:
 * - dedicated render thread + EGL context creation/loss handling
 * - continuous/ondemand frame sync and double buffering
 * - clean surfaceCreated/Destroyed lifecycle mapped to GPU resource init/release
 * - edge-to-edge background layering under Compose UI (AndroidView in a Box, matched fillMaxSize)
 */
class WaterGLSurfaceView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : GLSurfaceView(context, attrs) {

    private val scene3d = WaterScene3D()
    val renderer3d = WaterScene3DRenderer(scene3d)

    var onReady: ((Boolean, String) -> Unit)? = null
    var onFrameStats: ((Float, Boolean) -> Unit)? = null // cpuSubmitMs, firstValidFrame

    private val glRenderer = object : Renderer {
        @Volatile
        var sizeW = 1
        @Volatile
        var sizeH = 1

        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
            renderer3d.init(sizeW, sizeH)
            val err = GLES30.glGetError()
            onReady?.invoke(renderer3d.ready, renderer3d.resShaderLog())
            if (err != GLES30.GL_NO_ERROR) onReady?.invoke(false, "GL error 0x${Integer.toHexString(err)}")
        }

        override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
            sizeW = width.coerceAtLeast(1)
            sizeH = height.coerceAtLeast(1)
            if (renderer3d.ready) renderer3d.resize(sizeW, sizeH)
        }

        override fun onDrawFrame(gl: GL10?) {
            if (!renderer3d.ready) return
            val t = scene3d.clock.elapsedSeconds(System.nanoTime(), true)
            renderer3d.render(t, sizeW, sizeH)
            onFrameStats?.invoke(renderer3d.lastCpuSubmitMs, renderer3d.firstValidFrameDrawn)
        }
    }

    init {
        setEGLContextClientVersion(3)
        setRenderer(glRenderer)
        renderMode = RENDERMODE_CONTINUOUSLY
    }

    fun setSceneTimeFreeze(seconds: Float?) {
        if (seconds == null) scene3d.clock.unfreeze() else scene3d.clock.freezeAt(seconds)
    }

    fun releaseResources() {
        renderer3d.release()
    }

    private fun WaterScene3DRenderer.resShaderLog(): String = "shader link=${if (ready) "OK" else "FAIL"}"
}

/**
 * Compose wrapper for the 3D host. State setters are applied on the render thread through
 * queueEvent so all GLES calls stay on the GL thread (thread-safety contract).
 */
@Composable
fun WaterBackground3DHost(
    modifier: Modifier = Modifier,
    debugMode: DebugMode = DebugMode.NEUTRAL,
    driftEnabled: Boolean = true,
    paused: Boolean = false,
    frozenTimeSeconds: Float? = null,
    onReady: ((Boolean, String) -> Unit)? = null,
    onFrameStats: ((Float, Boolean) -> Unit)? = null,
    viewRef: (WaterGLSurfaceView) -> Unit = {},
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val host = remember { WaterGLSurfaceView(context) }

    DisposableEffect(lifecycleOwner, host) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> host.onPause()
                Lifecycle.Event.ON_RESUME -> host.onResume()
                Lifecycle.Event.ON_DESTROY -> host.releaseResources()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            host.releaseResources()
        }
    }

    AndroidView(
        factory = { host },
        modifier = modifier,
        update = { view ->
            view.onReady = onReady
            view.onFrameStats = onFrameStats
            view.setSceneTimeFreeze(frozenTimeSeconds)
            view.queueEvent {
                view.renderer3d.debugMode = debugMode
                view.renderer3d.scene.driftEnabled = driftEnabled
                if (paused) view.renderer3d.scene.clock.pause(System.nanoTime())
                else view.renderer3d.scene.clock.resume(System.nanoTime())
            }
        },
    )
}
