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
import com.yujian.ai.backgrounddemo.scene3d.WaterSceneParams
import com.yujian.ai.backgrounddemo.scene3d.gl.WaterScene3DRenderer.DebugMode
import com.yujian.ai.backgrounddemo.scene3d.quality.WaterQualityController
import com.yujian.ai.backgrounddemo.scene3d.telemetry.WaterFrameProfiler
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * GLES3-backed Compose host. Chosen over TextureView/Canvas because GLSurfaceView provides:
 * - dedicated render thread + EGL context creation/loss handling
 * - continuous/ondemand frame sync and double buffering
 * - clean surfaceCreated/Destroyed lifecycle mapped to GPU resource init/release
 * - edge-to-edge background layering under Compose UI (AndroidView in a Box, matched fillMaxSize)
 * - straightforward migration to standalone production view (no ViewModel dependency)
 */
class WaterGLSurfaceView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : GLSurfaceView(context, attrs) {

    private val scene3d = WaterScene3D()
    val renderer3d = WaterScene3DRenderer(scene3d)
    val profiler get() = renderer3d.profiler
    val quality get() = renderer3d.quality

    /** B09: immutable diagnostic snapshot (never hand out the mutable scene/renderer to the UI thread). */
    data class HostSnapshot(
        val sceneConfig: Map<String, Any>,
        val opticalConfig: Map<String, Any>,
        val cameraView: FloatArray,
        val cameraProjection: FloatArray,
        val cameraViewProjection: FloatArray,
        val inverseViewProjection: FloatArray,
        val diagnostic: WaterScene3DRenderer.DiagnosticSnapshot,
    )

    /**
     * TRANSITIONAL compatibility accessor for the current EvidenceZipExporterV2 signature,
     * which still requires a live WaterScene3D reference. B09 forbids the UI thread from holding
     * mutable scene state; R05-D (B13) replaces the exporter with the immutable [HostSnapshot]
     * produced on the GL thread via [captureSnapshot], at which point this accessor is removed.
     */
    @Deprecated("Use captureSnapshot() immutable evidence; removed in R05-D")
    fun sceneSnapshot(): WaterScene3D = scene3d

    /** Called on the GL thread; returns an immutable copy safe to cross threads. */
    fun captureSnapshot(): HostSnapshot = HostSnapshot(
        sceneConfig = scene3d.sceneConfig(),
        opticalConfig = scene3d.opticalConfig(),
        cameraView = scene3d.camera.viewArray(),
        cameraProjection = scene3d.camera.projectionArray(),
        cameraViewProjection = scene3d.camera.viewProjectionArray(),
        inverseViewProjection = scene3d.camera.inverseViewProjectionArray(),
        diagnostic = renderer3d.diagnosticSnapshot(),
    )

    @Volatile
    var params: WaterSceneParams = WaterSceneParams()

    /** B12: seed epoch change triggers V2 scene/wave/bubble reseed on the GL thread. */
    @Volatile
    var seedEpoch: Int = 0

    var onReady: ((Boolean, String) -> Unit)? = null
    var onFrameStats: ((Float, Boolean) -> Unit)? = null // cpuSubmitMs, firstValidFrame
    var onQuality: ((String) -> Unit)? = null

    private val glRenderer = object : Renderer {
        @Volatile
        var sizeW = 1
        @Volatile
        var sizeH = 1

        private var lastSeedEpoch = -1
        private var lastPresentNanos = 0L

        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
            // R05-B09: every EGL context creation re-inits; generation increments inside init().
            params.applyTo(scene3d)
            renderer3d.init(sizeW, sizeH)
            lastSeedEpoch = -1
            val err = GLES30.glGetError()
            val detail = "gen=${renderer3d.contextGeneration} shader=${if (renderer3d.ready) "OK" else "FAIL"} glError=0x${Integer.toHexString(err)}"
            onReady?.invoke(renderer3d.ready, detail)
        }

        override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
            sizeW = width.coerceAtLeast(1)
            sizeH = height.coerceAtLeast(1)
            if (renderer3d.ready) renderer3d.resize(sizeW, sizeH)
        }

        override fun onDrawFrame(gl: GL10?) {
            if (!renderer3d.ready) return
            val now = System.nanoTime()
            profiler.onUiFrame(now)

            // B12: seed epoch actually reseeds the V2 scene clock/waves/bubbles (determinism contract).
            if (lastSeedEpoch != seedEpoch) {
                lastSeedEpoch = seedEpoch
                scene3d.clock.reset()
            }

            val t = scene3d.clock.elapsedSeconds(now, true)
            renderer3d.render(t, sizeW, sizeH)
            // B09: present is only claimed after the draw returned with no GL error.
            renderer3d.markPresented()
            if (renderer3d.readyStage == WaterScene3DRenderer.ReadyStage.RENDERER_READY && lastPresentNanos != 0L) {
                profiler.onPresentComplete((now - lastPresentNanos) / 1_000_000f)
            }
            lastPresentNanos = now
            onQuality?.invoke(renderer3d.quality.current.label)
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

    /**
     * B09: never call GL deletes from the UI thread. Queue onto the GL thread; if the surface is
     * already gone (queueEvent may not run), the generation check in onSurfaceCreated guarantees a
     * fresh re-init and the resource manager is the sole owner of any surviving objects.
     */
    fun releaseResources() {
        queueEvent { renderer3d.release() }
    }
}

/**
 * Compose wrapper. State setters run through queueEvent so every scene mutation happens on the GL thread.
 */
@Composable
fun WaterBackground3DHost(
    modifier: Modifier = Modifier,
    debugMode: DebugMode = DebugMode.NEUTRAL,
    params: WaterSceneParams = WaterSceneParams(),
    paused: Boolean = false,
    frozenTimeSeconds: Float? = null,
    seedEpoch: Int = 0,
    onReady: ((Boolean, String) -> Unit)? = null,
    onFrameStats: ((Float, Boolean) -> Unit)? = null,
    onQuality: ((String) -> Unit)? = null,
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
        factory = { host.also(viewRef) },
        modifier = modifier,
        update = { view ->
            view.onReady = onReady
            view.onFrameStats = onFrameStats
            view.onQuality = onQuality
            view.seedEpoch = seedEpoch
            view.setSceneTimeFreeze(frozenTimeSeconds)
            view.params = params
            view.queueEvent {
                params.applyTo(view.renderer3d.scene)
                view.renderer3d.debugMode = debugMode
                view.renderer3d.volumetricEnabled = params.volumetricEnabled
                view.renderer3d.bubblesEnabled = params.bubblesEnabled
                if (kotlin.math.abs(view.renderer3d.volumetricScale - params.volumetricScale) > 0.01f) {
                    view.renderer3d.volumetricScale = params.volumetricScale
                }
                if (paused) view.renderer3d.scene.clock.pause(System.nanoTime())
                else view.renderer3d.scene.clock.resume(System.nanoTime())
            }
        },
    )
}
