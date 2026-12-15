package com.yujian.ai.backgrounddemo.scene3d.gl

import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.os.Build
import android.util.AttributeSet
import android.view.PixelCopy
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
/**
 * R06-A (C05): typed lifecycle events. Intermediate init states are NOT failures. Every event
 * carries host/generation identity so the ViewModel can reject callbacks from destroyed hosts or
 * stale EGL generations.
 */
enum class V2LifecycleEvent {
    INITIALIZING, RESOURCES_READY, FIRST_FRAME_SUBMITTED, OUTPUT_VERIFIED, FAILED, RELEASED
}

data class V2ReadyEvent(
    val event: V2LifecycleEvent,
    val hostInstanceId: Long,
    val contextGeneration: Int,
    val surfaceGeneration: Int,
    val sequence: Int,
    val timestampNanos: Long,
    val reason: String,
)

class WaterGLSurfaceView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : GLSurfaceView(context, attrs) {

    private val scene3d = WaterScene3D()
    val renderer3d = WaterScene3DRenderer(scene3d)
    val profiler get() = renderer3d.profiler
    val quality get() = renderer3d.quality

    /** Unique per-host identity + monotonic event sequence (R06-A C05). */
    val hostInstanceId: Long = nextHostId()
    private var eventSequence = 0
    @Volatile private var destroyed = false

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

    /** C10: sceneSnapshot()/direct mutable accessors REMOVED — production uses immutable snapshots only. */

    /**
     * Called on the GL thread; returns an immutable copy safe to cross threads.
     * @deprecated R06-D (C10): production evidence uses the fuller [captureEvidenceSnapshot]; this
     * narrower snapshot is retained only for the frozen B09 test contract.
     */
    @Deprecated("Use captureEvidenceSnapshot() for production evidence")
    fun captureSnapshot(): HostSnapshot = HostSnapshot(
        sceneConfig = scene3d.sceneConfig(),
        opticalConfig = scene3d.opticalConfig(),
        cameraView = scene3d.camera.viewArray(),
        cameraProjection = scene3d.camera.projectionArray(),
        cameraViewProjection = scene3d.camera.viewProjectionArray(),
        inverseViewProjection = scene3d.camera.inverseViewProjectionArray(),
        diagnostic = renderer3d.diagnosticSnapshot(),
    )

    /**
     * R06-D (C10): build a FULL immutable evidence snapshot on the GL thread from one coherent
     * render state. Deep-copies every map/array; the UI/export thread never touches a mutable object.
     * [capturedPngs] are supplied by the C11 capture controller (real GPU/PixelCopy bytes only).
     */
    /** R06-E: static-background policy/participation supplied by the Screen's UI state. */
    var staticBackgroundMode: String = "STATIC_BACKGROUND_AUTO"
    var staticBackgroundParticipation: String = "UNKNOWN"
    var v1HostMounted: Boolean = true

    fun captureEvidenceSnapshot(
        capturedPngs: Map<String, ByteArray> = emptyMap(),
        captureManifest: Map<String, Any> = emptyMap(),
    ): com.yujian.ai.backgrounddemo.telemetry.EvidenceRuntimeSnapshot {
        val diag = renderer3d.diagnosticSnapshot()
        return com.yujian.ai.backgrounddemo.telemetry.EvidenceRuntimeSnapshot(
            contextGeneration = renderer3d.contextGeneration,
            surfaceGeneration = surfaceGeneration,
            frameId = frameCount,
            timestampNanos = System.nanoTime(),
            actualRenderer = diag.actualRendererPath,
            readyStage = diag.readyStage,
            outputEvidenceLevel = diag.outputEvidenceLevel,
            effectiveParameters = renderer3d.effectiveQualityParams.toMap(),
            seed = scene3d.sceneSeed,
            waveSeedPhase = scene3d.waveSeedPhase,
            sceneConfig = scene3d.sceneConfig(),
            opticalConfig = scene3d.opticalConfig(),
            cameraMatrices = mapOf(
                "view" to scene3d.camera.viewArray().copyOf(),
                "projection" to scene3d.camera.projectionArray().copyOf(),
                "view_projection" to scene3d.camera.viewProjectionArray().copyOf(),
                "inverse_view_projection" to scene3d.camera.inverseViewProjectionArray().copyOf(),
            ),
            diagnostic = diag,
            profilerSnapshot = renderer3d.profiler.snapshot(),
            qualityLabel = renderer3d.quality.current.label,
            qualityTransitions = renderer3d.quality.transitions().map { "${it.from.label}->${it.to.label}:${it.reason}" },
            gpuCapabilities = diag.gpuCapabilities.toMap(),
            capturedPngs = capturedPngs.mapValues { it.value.copyOf() },
            captureManifest = captureManifest.toMap(),
            staticBackgroundMode = staticBackgroundMode,
            staticBackgroundParticipation = staticBackgroundParticipation,
            v1HostMounted = v1HostMounted,
            independentLayerReport = renderer3d.independentLayerReport(),
            textureSourceReport = renderer3d.textureSourceReport(),
        )
    }

    /** Queue a full snapshot capture onto the GL thread, then deliver it on [callback] (background). */
    fun captureEvidenceAsync(
        callback: (com.yujian.ai.backgrounddemo.telemetry.EvidenceRuntimeSnapshot) -> Unit,
    ) {
        queueEvent {
            val snap = captureEvidenceSnapshot()
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                callback(snap) // UI thread gets only an immutable snapshot; export uses Dispatchers.IO
            }
        }
    }


    @Volatile
    var params: WaterSceneParams = WaterSceneParams()

    /** B12: seed epoch change triggers V2 scene/wave/bubble reseed on the GL thread. */
    @Volatile
    var seedEpoch: Int = 0

    /** C09: reset epoch change triggers a full scene/quality/perf reset WITHOUT EGL rebuild. */
    @Volatile
    var resetEpoch: Int = 0

    /** R06-A C05: typed event callback replaces the ambiguous (Boolean, String) ready callback. */
    var onReadyEvent: ((V2ReadyEvent) -> Unit)? = null
    /** Legacy bridge retained for existing callers; derived from typed events, not an init gate. */
    var onReady: ((Boolean, String) -> Unit)? = null
    var onFrameStats: ((Float, Boolean) -> Unit)? = null // cpuSubmitMs, firstValidFrame
    var onQuality: ((String) -> Unit)? = null

    /** R06-A §04.4: optional surface-output verifier (e.g. PixelCopy) installed by the owner. */
    var surfaceOutputVerifier: ((callback: (WaterScene3DRenderer.OutputEvidenceLevel) -> Unit) -> Unit)? = null

    private val watchdogHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val watchdogRunnable = object : Runnable {
        override fun run() {
            if (destroyed) return
            if (renderer3d.firstFrameOutputVerified || renderer3d.rendererReady) return
            // 2s initial diagnostic budget (§04.5); records last stage/gen/FBO/attempts/passes/GL err.
            renderer3d.checkStartupWatchdog(WATCHDOG_TIMEOUT_MS)
            val stall = renderer3d.startupStall
            if (stall != null) {
                emitEvent(V2LifecycleEvent.FAILED, stall.reason)
                onReady?.invoke(false, stall.reason)
            } else {
                watchdogHandler.postDelayed(this, WATCHDOG_POLL_MS)
            }
        }
    }

    private fun emitEvent(event: V2LifecycleEvent, reason: String) {
        if (destroyed) return
        val e = V2ReadyEvent(
            event = event,
            hostInstanceId = hostInstanceId,
            contextGeneration = renderer3d.contextGeneration,
            surfaceGeneration = surfaceGeneration,
            sequence = ++eventSequence,
            timestampNanos = System.nanoTime(),
            reason = reason,
        )
        onReadyEvent?.invoke(e)
    }

    private val glRenderer = object : Renderer {
        @Volatile
        var sizeW = 0
        @Volatile
        var sizeH = 0

        private var lastSeedEpoch = -1
        private var lastResetEpoch = -1
        private var lastPresentNanos = 0L
        private var lastVerifiedAttempt = -1

        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
            // R06-A §04.3: context + size-INDEPENDENT init only; NO 1x1 FBO here.
            params.applyTo(scene3d)
            surfaceGeneration++
            renderer3d.init()
            renderer3d.armWatchdog()
            lastSeedEpoch = -1
            lastVerifiedAttempt = -1
            watchdogHandler.removeCallbacks(watchdogRunnable)
            watchdogHandler.postDelayed(watchdogRunnable, WATCHDOG_TIMEOUT_MS)
            val e = GLES30.glGetError()
            if (renderer3d.readyStage == WaterScene3DRenderer.ReadyStage.FAILED) {
                emitEvent(V2LifecycleEvent.FAILED, "init failed at ${renderer3d.readyStage.name} gl=0x${Integer.toHexString(e)}")
                onReady?.invoke(false, "init failed gl=0x${Integer.toHexString(e)}")
            } else {
                // RESOURCES_READY is an intermediate state, NOT an init failure (C05).
                emitEvent(V2LifecycleEvent.INITIALIZING, "gen=${renderer3d.contextGeneration} resources initializing")
            }
        }

        override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
            sizeW = width.coerceAtLeast(0)
            sizeH = height.coerceAtLeast(0)
            // R06-A §04.3: apply REAL size; never gated on rendererReady; no 1x1 placeholder.
            renderer3d.resize(sizeW, sizeH)
            if (renderer3d.canRender) {
                emitEvent(V2LifecycleEvent.RESOURCES_READY, "surface=${sizeW}x${sizeH} gen=${renderer3d.contextGeneration}")
            } else if (renderer3d.startupStall != null) {
                emitEvent(V2LifecycleEvent.FAILED, renderer3d.startupStall?.reason ?: "surface FBO incomplete")
            }
        }

        override fun onDrawFrame(gl: GL10?) {
            // R06-A (C01): THE fix — gate on real resource conditions, not terminal ready.
            if (!renderer3d.canRender) return
            val now = System.nanoTime()
            profiler.onUiFrame(now)
            // C05: renderer-loop interval is measured separately and NEVER labeled display present.
            profiler.onRendererLoop(now)

            // C09: full Reset first (no EGL rebuild), then seed reseed if also changed.
            if (lastResetEpoch != resetEpoch) {
                lastResetEpoch = resetEpoch
                renderer3d.applyReset()
                lastSeedEpoch = seedEpoch // reset already reseeded to default
            }
            // B12/C09: seed epoch truly reseeds waves + bubbles + perf window on the GL thread.
            if (lastSeedEpoch != seedEpoch) {
                lastSeedEpoch = seedEpoch
                renderer3d.applyReseed(seedEpoch)
            }

            val t = scene3d.clock.elapsedSeconds(now, true)
            renderer3d.render(t, sizeW, sizeH)
            frameCount++

            // C06 Q7: real quality tier requested safety degradation to V1. Surface it to the UI
            // through the typed event protocol; stop drawing this invalid V2 frame onward.
            if (renderer3d.consumeV1FallbackRequest()) {
                emitEvent(V2LifecycleEvent.FAILED, "QUALITY_TIER_Q7_SAFETY_FALLBACK_TO_V1")
                onReady?.invoke(false, "Q7 safety fallback to V1")
                return
            }

            if (renderer3d.firstFrameSubmitted && !renderer3d.firstFrameOutputVerified) {
                emitEvent(V2LifecycleEvent.FIRST_FRAME_SUBMITTED, "draw submitted; awaiting surface-output verification")
                onReady?.invoke(true, "first frame submitted gen=${renderer3d.contextGeneration}")
                // R06-A §04.4: request a REAL surface-output check; if none installed, we do NOT
                // claim OUTPUT_VERIFIED/GPU_OUTPUT_VERIFIED (honest: DRAW_SUBMITTED only).
                surfaceOutputVerifier?.let { verifier ->
                    val attempt = renderer3d.contextGeneration
                    if (lastVerifiedAttempt != attempt) {
                        lastVerifiedAttempt = attempt
                        verifier { level ->
                            queueEvent {
                                renderer3d.markOutputVerified(level)
                                if (renderer3d.firstFrameOutputVerified) {
                                    emitEvent(V2LifecycleEvent.OUTPUT_VERIFIED, "level=${level.name}")
                                    renderer3d.markPresented()
                                }
                            }
                        }
                    }
                }
            }

            // C05: the old code named (now - lastPresentNanos) "present timing" — it is only the
            // interval between two onDrawFrame starts, already recorded via onRendererLoop(). True
            // display_present requires a real compositor signal and stays NOT_CAPTURED otherwise.
            lastPresentNanos = now
            onQuality?.invoke(renderer3d.quality.current.label)
            onFrameStats?.invoke(renderer3d.lastCpuSubmitMs, renderer3d.firstValidFrameDrawn)
        }
    }

    @Volatile private var surfaceGeneration: Int = 0
    @Volatile private var frameCount: Long = 0L

    companion object {
        const val WATCHDOG_TIMEOUT_MS = 2000L
        const val WATCHDOG_POLL_MS = 250L
        private val hostIdGen = java.util.concurrent.atomic.AtomicLong(1)
        private fun nextHostId(): Long = hostIdGen.getAndIncrement()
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
     * R06-A §06 black-screen guard: keep the GL surface transparent/invisible to the compositor until
     * real output is verified, so the underlying V1/safe background stays visible during init and
     * on failure. Only after SURFACE_OUTPUT_VERIFIED does the GL surface own the screen (then V1 suspends).
     *
     * SurfaceView has its own composition layer, so alpha alone is insufficient; we toggle visibility.
     */
    fun setOutputVisible(verified: Boolean) {
        post {
            visibility = if (verified) android.view.View.VISIBLE else android.view.View.INVISIBLE
            // Request a redraw when the surface becomes visible again.
            if (verified) requestRender()
        }
    }

    /**
     * R06-A §04.4 option A: install a real PixelCopy-based SURFACE_OUTPUT_VERIFIED verifier (API 26+).
     * PixelCopy reads the CURRENT GLSurfaceView surface AFTER the frame was presented by the
     * compositor — this is a genuine surface-output signal, NOT a CPU submit or an FBO readback.
     * On API<26 or failure we do NOT fabricate a higher level; output stays DRAW_SUBMITTED.
     */
    fun installPixelCopyVerifier() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        surfaceOutputVerifier = { callback ->
            val w = width.coerceAtLeast(1)
            val h = height.coerceAtLeast(1)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val handler = android.os.Handler(android.os.Looper.getMainLooper())
            try {
                PixelCopy.request(
                    this, bmp,
                    { result ->
                        val level = if (result == PixelCopy.SUCCESS && bitmapHasContent(bmp)) {
                            WaterScene3DRenderer.OutputEvidenceLevel.SURFACE_OUTPUT_VERIFIED
                        } else {
                            WaterScene3DRenderer.OutputEvidenceLevel.DRAW_SUBMITTED
                        }
                        callback(level)
                    },
                    handler,
                )
            } catch (t: Throwable) {
                callback(WaterScene3DRenderer.OutputEvidenceLevel.DRAW_SUBMITTED)
            }
        }
    }

    /** Cheap liveness check: reject an all-black / all-transparent surface capture. */
    private fun bitmapHasContent(bmp: Bitmap): Boolean {
        val step = 16
        var nonTrivial = 0
        var sampled = 0
        for (y in 0 until bmp.height step step) {
            for (x in 0 until bmp.width step step) {
                val c = bmp.getPixel(x, y)
                sampled++
                // Background clear is (0.34,0.83,0.94) cyan; any pixel far from pure black/transparent counts.
                if ((c and 0x00FFFFFF) != 0) nonTrivial++
            }
        }
        return sampled > 0 && nonTrivial * 4 >= sampled // at least ~25% non-black samples
    }

    /**
     * B09: never call GL deletes from the UI thread. Queue onto the GL thread; if the surface is
     * already gone (queueEvent may not run), the generation check in onSurfaceCreated guarantees a
     * fresh re-init and the resource manager is the sole owner of any surviving objects.
     */
    fun releaseResources() {
        if (destroyed) return
        destroyed = true
        watchdogHandler.removeCallbacks(watchdogRunnable)
        surfaceOutputVerifier = null
        emitEvent(V2LifecycleEvent.RELEASED, "host released")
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
    resetEpoch: Int = 0,
    outputVerified: Boolean = false,
    onReadyEvent: ((V2ReadyEvent) -> Unit)? = null,
    onReady: ((Boolean, String) -> Unit)? = null,
    onFrameStats: ((Float, Boolean) -> Unit)? = null,
    onQuality: ((String) -> Unit)? = null,
    viewRef: (WaterGLSurfaceView) -> Unit = {},
    /** R06-E: static-background policy/participation (honest values for the Evidence snapshot). */
    staticBackgroundMode: String = "STATIC_BACKGROUND_AUTO",
    staticBackgroundParticipation: String = "UNKNOWN",
    v1HostMounted: Boolean = true,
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
            view.onReadyEvent = onReadyEvent
            view.onReady = onReady
            view.onFrameStats = onFrameStats
            view.onQuality = onQuality
            view.seedEpoch = seedEpoch
            view.resetEpoch = resetEpoch
            view.staticBackgroundMode = staticBackgroundMode
            view.staticBackgroundParticipation = staticBackgroundParticipation
            view.v1HostMounted = v1HostMounted
            view.installPixelCopyVerifier()
            view.setOutputVisible(outputVerified)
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
