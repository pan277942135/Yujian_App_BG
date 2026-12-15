package com.yujian.ai.backgrounddemo.scene3d.gl

import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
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
import com.yujian.ai.backgrounddemo.telemetry.EvidenceCaptureController
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * R06-F (F01): explicit 8-state first-frame state machine.
 * Transitions:
 *   NONE -> RESOURCES_INITIALIZING -> RESOURCES_READY -> FIRST_FRAME_SUBMITTED
 *        -> SURFACE_OUTPUT_VERIFYING -> SURFACE_OUTPUT_VERIFIED (or FAILED / RELEASED).
 * V1 unmounting and TAB03_V2_ACTIVE promotion are ONLY permitted at SURFACE_OUTPUT_VERIFIED.
 */
enum class V2FirstFrameState {
    NONE,
    RESOURCES_INITIALIZING,
    RESOURCES_READY,
    FIRST_FRAME_SUBMITTED,
    SURFACE_OUTPUT_VERIFYING,
    SURFACE_OUTPUT_VERIFIED,
    FAILED,
    RELEASED,
}

/**
 * R06-A (C05): typed lifecycle events. Intermediate init states are NOT failures. Every event
 * carries host/generation identity so the ViewModel can reject callbacks from destroyed hosts or
 * stale EGL generations.
 */
enum class V2LifecycleEvent {
    INITIALIZING, RESOURCES_READY, FIRST_FRAME_SUBMITTED, OUTPUT_VERIFIED, FAILED, RELEASED;

    fun defaultFirstFrameState(): V2FirstFrameState = when (this) {
        INITIALIZING -> V2FirstFrameState.RESOURCES_INITIALIZING
        RESOURCES_READY -> V2FirstFrameState.RESOURCES_READY
        FIRST_FRAME_SUBMITTED -> V2FirstFrameState.FIRST_FRAME_SUBMITTED
        OUTPUT_VERIFIED -> V2FirstFrameState.SURFACE_OUTPUT_VERIFIED
        FAILED -> V2FirstFrameState.FAILED
        RELEASED -> V2FirstFrameState.RELEASED
    }
}

data class V2ReadyEvent(
    val event: V2LifecycleEvent,
    val hostInstanceId: Long,
    val contextGeneration: Int,
    val surfaceGeneration: Int,
    val sequence: Int,
    val timestampNanos: Long,
    val reason: String,
    val firstFrameState: V2FirstFrameState = event.defaultFirstFrameState(),
)

data class ShotCaptureOutcome(
    val png: ByteArray?,
    val width: Int,
    val height: Int,
    val status: String,
    val reason: String?,
    val contextGeneration: Int,
    val surfaceGeneration: Int,
    val frameId: Long,
    val executedPasses: List<String>,
    val hostInstanceId: Long = -1L,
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
    private val eventSequence = java.util.concurrent.atomic.AtomicInteger(0)
    @Volatile private var destroyed = false
    private val releaseStarted = AtomicBoolean(false)
    private val releasedEventEmitted = AtomicBoolean(false)

    @Volatile var firstFrameState: V2FirstFrameState = V2FirstFrameState.NONE
        private set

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

    /** R06-E: static-background policy/participation supplied by the Screen's UI state. */
    @Volatile var staticBackgroundMode: String = "STATIC_BACKGROUND_AUTO"
    @Volatile var staticBackgroundParticipation: String = "UNKNOWN"
    @Volatile var v1HostMounted: Boolean = true

    fun hasLiveGlSurface(): Boolean =
        !destroyed && renderer3d.canRender && glRenderer.sizeW > 1 && glRenderer.sizeH > 1

    fun currentFrameId(): Long = frameCount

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
            hostInstanceId = hostInstanceId,
        )
    }

    /** Queue a full snapshot capture onto the GL thread, then deliver it on [callback]. */
    fun captureEvidenceAsync(
        capturedPngs: Map<String, ByteArray> = emptyMap(),
        captureManifest: Map<String, Any> = emptyMap(),
        callback: (com.yujian.ai.backgrounddemo.telemetry.EvidenceRuntimeSnapshot) -> Unit,
    ) {
        if (destroyed) {
            Handler(Looper.getMainLooper()).post {
                callback(captureEvidenceSnapshot(capturedPngs, captureManifest))
            }
            return
        }
        queueEvent {
            val snap = captureEvidenceSnapshot(capturedPngs, captureManifest)
            Handler(Looper.getMainLooper()).post {
                callback(snap)
            }
        }
    }

    @Volatile var params: WaterSceneParams = WaterSceneParams()
    @Volatile var seedEpoch: Int = 0
    @Volatile var resetEpoch: Int = 0
    @Volatile var debugModeRequested: DebugMode = DebugMode.NEUTRAL
    @Volatile var pausedRequested: Boolean = false
    @Volatile var frozenTimeRequested: Float? = null

    /** R06-A C05: typed event callback. */
    var onReadyEvent: ((V2ReadyEvent) -> Unit)? = null
    /** Legacy bridge retained for existing callers; ONLY called at verified/failed, NEVER on draw submit. */
    var onReady: ((Boolean, String) -> Unit)? = null
    var onFrameStats: ((Float, Boolean) -> Unit)? = null
    var onQuality: ((String) -> Unit)? = null

    /**
     * R06-A/F02: PixelCopy-based surface-output verifier returning real verification level and reason.
     * Installed by default or overridden in tests.
     */
    var surfaceOutputVerifier: ((
        metadata: SurfaceOutputImageValidator.RenderMetadata,
        callback: (WaterScene3DRenderer.OutputEvidenceLevel, String) -> Unit,
    ) -> Unit)? = null

    private val watchdogHandler = Handler(Looper.getMainLooper())
    private val watchdogRunnable = object : Runnable {
        override fun run() {
            if (destroyed) return
            if (firstFrameState == V2FirstFrameState.SURFACE_OUTPUT_VERIFIED ||
                firstFrameState == V2FirstFrameState.FAILED ||
                firstFrameState == V2FirstFrameState.RELEASED ||
                renderer3d.firstFrameOutputVerified ||
                renderer3d.rendererReady
            ) {
                return
            }
            renderer3d.checkStartupWatchdog(WATCHDOG_TIMEOUT_MS)
            val stall = renderer3d.startupStall
            if (stall != null) {
                failLifecycle(stall.reason)
            } else {
                watchdogHandler.postDelayed(this, WATCHDOG_POLL_MS)
            }
        }
    }

    @Volatile private var verifyThread: HandlerThread? = null
    @Volatile private var verifyHandler: Handler? = null
    private val verifyLock = Any()

    private fun getOrCreateVerifyHandler(): Handler? {
        if (destroyed) return null
        synchronized(verifyLock) {
            if (destroyed) return null
            val existing = verifyHandler
            if (existing != null) return existing
            val t = HandlerThread("YujianPixelCopy").apply { start() }
            val h = Handler(t.looper)
            verifyThread = t
            verifyHandler = h
            return h
        }
    }

    private fun stopVerifyThreadSafely() {
        synchronized(verifyLock) {
            verifyHandler?.removeCallbacksAndMessages(null)
            verifyHandler = null
            verifyThread?.quitSafely()
            verifyThread = null
        }
    }

    private fun emitEvent(
        event: V2LifecycleEvent,
        reason: String,
        stateOverride: V2FirstFrameState = event.defaultFirstFrameState(),
        allowWhenDestroyed: Boolean = false,
    ) {
        if (destroyed && !allowWhenDestroyed) return
        firstFrameState = stateOverride
        val e = V2ReadyEvent(
            event = event,
            hostInstanceId = hostInstanceId,
            contextGeneration = renderer3d.contextGeneration,
            surfaceGeneration = surfaceGeneration,
            sequence = eventSequence.incrementAndGet(),
            timestampNanos = System.nanoTime(),
            reason = reason,
            firstFrameState = stateOverride,
        )
        onReadyEvent?.invoke(e)
    }

    private fun failLifecycle(reason: String) {
        if (destroyed) return
        if (firstFrameState == V2FirstFrameState.FAILED || firstFrameState == V2FirstFrameState.RELEASED) return
        watchdogHandler.removeCallbacks(watchdogRunnable)
        firstFrameState = V2FirstFrameState.FAILED
        emitEvent(V2LifecycleEvent.FAILED, reason, V2FirstFrameState.FAILED)
        onReady?.invoke(false, reason)
    }

    // ---- F04 Mode Capture state (GL thread driven, no fixed sleep) ----
    private data class PendingShotCapture(
        val spec: EvidenceCaptureController.ShotSpec,
        val minFrameCount: Long,
        val contextGen: Int,
        val surfaceGen: Int,
        val callback: (ShotCaptureOutcome) -> Unit,
    )

    @Volatile private var pendingShotCapture: PendingShotCapture? = null
    @Volatile private var inCaptureSession: Boolean = false

    fun beginCaptureSession() {
        inCaptureSession = true
    }

    fun endCaptureSessionAndRestore(onDone: () -> Unit) {
        if (destroyed) {
            inCaptureSession = false
            Handler(Looper.getMainLooper()).post(onDone)
            return
        }
        queueEvent {
            pendingShotCapture = null
            inCaptureSession = false
            scene3d.captureCameraOffsetX = null
            scene3d.captureCameraPitchDeg = null
            params.applyTo(scene3d)
            renderer3d.debugMode = debugModeRequested
            renderer3d.volumetricEnabled = params.volumetricEnabled
            renderer3d.bubblesEnabled = params.bubblesEnabled
            val frozen = frozenTimeRequested
            if (frozen == null) scene3d.clock.unfreeze() else scene3d.clock.freezeAt(frozen)
            if (pausedRequested) scene3d.clock.pause(System.nanoTime())
            else scene3d.clock.resume(System.nanoTime())
            requestRender()
            Handler(Looper.getMainLooper()).post(onDone)
        }
    }

    /**
     * R06-F (F04): apply [spec] on GL thread, wait for at least 2 rendered frames AFTER mode apply,
     * then capture output via PixelCopy (or glReadPixels fallback) + SurfaceOutputImageValidator.
     * Returns NOT_CAPTURED immediately when no live EGL surface exists.
     */
    fun captureModeShotAsync(
        spec: EvidenceCaptureController.ShotSpec,
        callback: (ShotCaptureOutcome) -> Unit,
    ) {
        if (destroyed || !renderer3d.canRender || glRenderer.sizeW <= 1 || glRenderer.sizeH <= 1) {
            callback(
                ShotCaptureOutcome(
                    png = null, width = 0, height = 0, status = "NOT_CAPTURED",
                    reason = if (destroyed) "HOST_DESTROYED" else "GPU_RUNTIME_PENDING_NO_EGL_SURFACE",
                    contextGeneration = renderer3d.contextGeneration, surfaceGeneration = surfaceGeneration,
                    frameId = frameCount, executedPasses = emptyList(), hostInstanceId = hostInstanceId,
                ),
            )
            return
        }
        queueEvent {
            if (destroyed || !renderer3d.canRender) {
                callback(
                    ShotCaptureOutcome(
                        png = null, width = 0, height = 0, status = "NOT_CAPTURED",
                        reason = "GPU_RUNTIME_PENDING_CONTEXT_LOST",
                        contextGeneration = renderer3d.contextGeneration, surfaceGeneration = surfaceGeneration,
                        frameId = frameCount, executedPasses = emptyList(), hostInstanceId = hostInstanceId,
                    ),
                )
                return@queueEvent
            }
            inCaptureSession = true
            params.applyTo(scene3d)
            renderer3d.debugMode = when (spec.debugMode) {
                "DEPTH" -> DebugMode.DEPTH
                "NORMAL" -> DebugMode.NORMAL
                "WIREFRAME" -> DebugMode.WIREFRAME
                "CAUSTICS_ONLY" -> DebugMode.CAUSTICS_ONLY
                "OPTICS_ONLY" -> DebugMode.OPTICS_ONLY
                "VOLUME_LIGHT_ONLY" -> DebugMode.VOLUME_LIGHT_ONLY
                else -> DebugMode.NEUTRAL
            }
            renderer3d.volumetricEnabled = spec.volume && params.volumetricEnabled
            renderer3d.bubblesEnabled = spec.particles && params.bubblesEnabled
            scene3d.captureCameraOffsetX = when (spec.cameraPose) {
                "LEFT" -> -1.8f
                "RIGHT" -> 1.8f
                else -> null
            }
            scene3d.captureCameraPitchDeg = null
            if (spec.freezeTime) {
                scene3d.clock.freezeAt(CAPTURE_FROZEN_TIME_SEC)
            } else {
                scene3d.clock.unfreeze()
                scene3d.clock.resume(System.nanoTime())
            }
            pendingShotCapture = PendingShotCapture(
                spec = spec,
                minFrameCount = frameCount + 2L,
                contextGen = renderer3d.contextGeneration,
                surfaceGen = surfaceGeneration,
                callback = callback,
            )
            requestRender()
        }
    }

    private val glRenderer = object : Renderer {
        @Volatile var sizeW = 0
        @Volatile var sizeH = 0

        private var lastSeedEpoch = -1
        private var lastResetEpoch = -1
        private var lastSubmittedCtxGen = -1
        private var lastSubmittedSurfGen = -1
        @Volatile private var verifyingInFlight = false
        @Volatile private var verifyAttempts = 0
        @Volatile private var verifyStartedMs = 0L

        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
            if (destroyed) return
            // R06-A §04.3: context + size-INDEPENDENT init only; NO 1x1 FBO here.
            params.applyTo(scene3d)
            surfaceGeneration++
            renderer3d.init()
            renderer3d.armWatchdog()
            lastSeedEpoch = -1
            lastSubmittedCtxGen = -1
            lastSubmittedSurfGen = -1
            verifyingInFlight = false
            verifyAttempts = 0
            verifyStartedMs = 0L
            watchdogHandler.removeCallbacks(watchdogRunnable)
            watchdogHandler.postDelayed(watchdogRunnable, WATCHDOG_TIMEOUT_MS)
            val e = GLES30.glGetError()
            if (renderer3d.readyStage == WaterScene3DRenderer.ReadyStage.FAILED) {
                failLifecycle("init failed at ${renderer3d.readyStage.name} gl=0x${Integer.toHexString(e)}")
            } else {
                emitEvent(
                    V2LifecycleEvent.INITIALIZING,
                    "gen=${renderer3d.contextGeneration} resources initializing",
                    V2FirstFrameState.RESOURCES_INITIALIZING,
                )
            }
        }

        override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
            if (destroyed) return
            sizeW = width.coerceAtLeast(0)
            sizeH = height.coerceAtLeast(0)
            renderer3d.resize(sizeW, sizeH)
            if (renderer3d.canRender) {
                emitEvent(
                    V2LifecycleEvent.RESOURCES_READY,
                    "surface=${sizeW}x${sizeH} gen=${renderer3d.contextGeneration}",
                    V2FirstFrameState.RESOURCES_READY,
                )
            } else if (renderer3d.startupStall != null) {
                failLifecycle(renderer3d.startupStall?.reason ?: "surface FBO incomplete")
            }
        }

        override fun onDrawFrame(gl: GL10?) {
            if (destroyed) return
            if (!renderer3d.canRender) return
            val now = System.nanoTime()
            profiler.onUiFrame(now)
            profiler.onRendererLoop(now)

            if (!inCaptureSession) {
                // C09: full Reset first (no EGL rebuild), then seed reseed if also changed.
                if (lastResetEpoch != resetEpoch) {
                    lastResetEpoch = resetEpoch
                    renderer3d.applyReset()
                    lastSeedEpoch = seedEpoch
                    lastSubmittedCtxGen = -1
                    verifyingInFlight = false
                    verifyAttempts = 0
                }
                if (lastSeedEpoch != seedEpoch) {
                    lastSeedEpoch = seedEpoch
                    renderer3d.applyReseed(seedEpoch)
                }
            }

            val t = scene3d.clock.elapsedSeconds(now, true)
            renderer3d.render(t, sizeW, sizeH)
            frameCount++

            // C06 Q7: real quality tier requested safety degradation to V1.
            if (renderer3d.consumeV1FallbackRequest()) {
                failLifecycle("QUALITY_TIER_Q7_SAFETY_FALLBACK_TO_V1")
                return
            }

            // F04 pending shot capture: after new mode frame is rendered, run real PixelCopy/readback
            val shotReq = pendingShotCapture
            if (shotReq != null &&
                frameCount >= shotReq.minFrameCount &&
                shotReq.contextGen == renderer3d.contextGeneration &&
                shotReq.surfaceGen == surfaceGeneration
            ) {
                pendingShotCapture = null
                val diagSnap = renderer3d.diagnosticSnapshot()
                val meta = SurfaceOutputImageValidator.RenderMetadata(
                    hostInstanceId = hostInstanceId,
                    contextGeneration = renderer3d.contextGeneration,
                    surfaceGeneration = surfaceGeneration,
                    frameId = frameCount,
                    executedPasses = diagSnap.passOrder,
                )
                captureCurrentFrameFromSurfaceOrGl(shotReq.spec, meta, sizeW, sizeH, shotReq.callback)
            }

            // F01 + F02: strict first-frame state machine. NEVER invoke onReady(true) at FIRST_FRAME_SUBMITTED!
            if (renderer3d.firstFrameSubmitted && !renderer3d.firstFrameOutputVerified) {
                val ctxGen = renderer3d.contextGeneration
                val surfGen = surfaceGeneration
                if (lastSubmittedCtxGen != ctxGen || lastSubmittedSurfGen != surfGen) {
                    lastSubmittedCtxGen = ctxGen
                    lastSubmittedSurfGen = surfGen
                    emitEvent(
                        V2LifecycleEvent.FIRST_FRAME_SUBMITTED,
                        "draw submitted gen=$ctxGen frame=$frameCount; awaiting surface-output verification",
                        V2FirstFrameState.FIRST_FRAME_SUBMITTED,
                    )
                }
                maybeStartPixelCopyVerification(ctxGen, surfGen)
            }

            onQuality?.invoke(renderer3d.quality.current.label)
            onFrameStats?.invoke(renderer3d.lastCpuSubmitMs, renderer3d.firstValidFrameDrawn)
        }

        private fun maybeStartPixelCopyVerification(ctxGen: Int, surfGen: Int) {
            val verifier = surfaceOutputVerifier ?: return
            if (destroyed || verifyingInFlight || renderer3d.firstFrameOutputVerified) return
            if (firstFrameState == V2FirstFrameState.FAILED || firstFrameState == V2FirstFrameState.RELEASED) return
            if (verifyStartedMs == 0L) verifyStartedMs = System.currentTimeMillis()
            if (System.currentTimeMillis() - verifyStartedMs > VERIFY_TIMEOUT_MS) {
                renderer3d.degradeToFailed("SURFACE_OUTPUT_VERIFY_TIMEOUT_MS_${VERIFY_TIMEOUT_MS}")
                failLifecycle("SURFACE_OUTPUT_VERIFY_TIMEOUT_MS_${VERIFY_TIMEOUT_MS}")
                return
            }
            if (verifyAttempts >= MAX_VERIFY_ATTEMPTS) {
                val reason = "SURFACE_OUTPUT_VERIFY_FAILED_AFTER_${MAX_VERIFY_ATTEMPTS}_ATTEMPTS"
                renderer3d.degradeToFailed(reason)
                failLifecycle(reason)
                return
            }
            verifyingInFlight = true
            verifyAttempts++
            renderer3d.markOutputVerifying()
            emitEvent(
                V2LifecycleEvent.FIRST_FRAME_SUBMITTED,
                "verifying surface output attempt=$verifyAttempts/$MAX_VERIFY_ATTEMPTS",
                V2FirstFrameState.SURFACE_OUTPUT_VERIFYING,
            )
            val diagSnap = renderer3d.diagnosticSnapshot()
            val meta = SurfaceOutputImageValidator.RenderMetadata(
                hostInstanceId = hostInstanceId,
                contextGeneration = ctxGen,
                surfaceGeneration = surfGen,
                frameId = frameCount,
                executedPasses = diagSnap.passOrder,
            )
            verifier(meta) { level, reason ->
                if (destroyed) return@verifier
                queueEvent {
                    verifyingInFlight = false
                    if (destroyed || ctxGen != renderer3d.contextGeneration || surfGen != surfaceGeneration) {
                        return@queueEvent
                    }
                    if (level.ordinal >= WaterScene3DRenderer.OutputEvidenceLevel.SURFACE_OUTPUT_VERIFIED.ordinal) {
                        renderer3d.markOutputVerified(level)
                        if (renderer3d.firstFrameOutputVerified) {
                            renderer3d.markPresented()
                            watchdogHandler.removeCallbacks(watchdogRunnable)
                            emitEvent(
                                V2LifecycleEvent.OUTPUT_VERIFIED,
                                "level=${level.name} ($reason)",
                                V2FirstFrameState.SURFACE_OUTPUT_VERIFIED,
                            )
                            onReady?.invoke(true, "surface output verified gen=$ctxGen")
                        }
                    } else if (verifyAttempts >= MAX_VERIFY_ATTEMPTS ||
                        System.currentTimeMillis() - verifyStartedMs > VERIFY_TIMEOUT_MS
                    ) {
                        val failReason = "SURFACE_OUTPUT_REJECTED: $reason"
                        renderer3d.degradeToFailed(failReason)
                        failLifecycle(failReason)
                    } else {
                        // Retry on next frame after short backoff without blocking UI thread
                        getOrCreateVerifyHandler()?.postDelayed({
                            if (!destroyed) requestRender()
                        }, VERIFY_RETRY_DELAY_MS)
                    }
                }
            }
        }
    }

    private fun captureCurrentFrameFromSurfaceOrGl(
        spec: EvidenceCaptureController.ShotSpec,
        meta: SurfaceOutputImageValidator.RenderMetadata,
        w: Int,
        h: Int,
        callback: (ShotCaptureOutcome) -> Unit,
    ) {
        if (w <= 1 || h <= 1 || destroyed) {
            callback(
                ShotCaptureOutcome(
                    null, 0, 0, "NOT_CAPTURED", "INVALID_SURFACE_SIZE_${w}x${h}",
                    meta.contextGeneration, meta.surfaceGeneration, meta.frameId, meta.executedPasses,
                    hostInstanceId = meta.hostInstanceId,
                ),
            )
            return
        }
        // Always capture a backup glReadPixels buffer cleanly on the GL thread in case PixelCopy
        // fails or API < 26, or prefer PixelCopy on API 26+ when SurfaceView is attached & visible.
        val readbackBmp = readGlFramebufferBitmap(w, h)
        val hnd = getOrCreateVerifyHandler()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && isAttachedToWindow && hnd != null && width > 1 && height > 1) {
            val surfaceBmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            try {
                PixelCopy.request(
                    this,
                    surfaceBmp,
                    { result ->
                        if (result == PixelCopy.SUCCESS) {
                            readbackBmp?.recycle()
                            validateAndEncodeCaptureBitmap(surfaceBmp, spec, meta, callback)
                        } else {
                            surfaceBmp.recycle()
                            if (readbackBmp != null) {
                                validateAndEncodeCaptureBitmap(readbackBmp, spec, meta, callback)
                            } else {
                                callback(
                                    ShotCaptureOutcome(
                                        null, w, h, "NOT_CAPTURED", "PIXELCOPY_ERROR_$result",
                                        meta.contextGeneration, meta.surfaceGeneration, meta.frameId, meta.executedPasses,
                                        hostInstanceId = meta.hostInstanceId,
                                    ),
                                )
                            }
                        }
                    },
                    hnd,
                )
            } catch (t: Throwable) {
                surfaceBmp.recycle()
                if (readbackBmp != null) {
                    hnd.post { validateAndEncodeCaptureBitmap(readbackBmp, spec, meta, callback) }
                } else {
                    callback(
                        ShotCaptureOutcome(
                            null, w, h, "NOT_CAPTURED", "PIXELCOPY_EXCEPTION_${t.message}",
                            meta.contextGeneration, meta.surfaceGeneration, meta.frameId, meta.executedPasses,
                            hostInstanceId = meta.hostInstanceId,
                        ),
                    )
                }
            }
        } else if (readbackBmp != null) {
            if (hnd != null) {
                hnd.post { validateAndEncodeCaptureBitmap(readbackBmp, spec, meta, callback) }
            } else {
                readbackBmp.recycle()
                callback(
                    ShotCaptureOutcome(
                        null, w, h, "NOT_CAPTURED", "VERIFY_WORKER_UNAVAILABLE",
                        meta.contextGeneration, meta.surfaceGeneration, meta.frameId, meta.executedPasses,
                        hostInstanceId = meta.hostInstanceId,
                    ),
                )
            }
        } else {
            callback(
                ShotCaptureOutcome(
                    null, w, h, "NOT_CAPTURED", "GPU_READBACK_UNAVAILABLE",
                    meta.contextGeneration, meta.surfaceGeneration, meta.frameId, meta.executedPasses,
                    hostInstanceId = meta.hostInstanceId,
                ),
            )
        }
    }

    private fun readGlFramebufferBitmap(w: Int, h: Int): Bitmap? {
        return try {
            GLES30.glFinish()
            GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, 0)
            val buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
            GLES30.glReadPixels(0, 0, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf)
            if (GLES30.glGetError() != GLES30.GL_NO_ERROR) return null
            val raw = ByteArray(w * h * 4)
            buf.rewind()
            buf.get(raw)
            // Flip OpenGL bottom-up rows to top-down ARGB_8888 pixels.
            val pixels = IntArray(w * h)
            for (y in 0 until h) {
                val srcRow = (h - 1 - y) * w * 4
                val dstRow = y * w
                for (x in 0 until w) {
                    val i = srcRow + x * 4
                    val r = raw[i].toInt() and 0xFF
                    val g = raw[i + 1].toInt() and 0xFF
                    val b = raw[i + 2].toInt() and 0xFF
                    val a = raw[i + 3].toInt() and 0xFF
                    pixels[dstRow + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
            Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        } catch (_: Throwable) {
            null
        }
    }

    @Volatile private var surfaceGeneration: Int = 0
    @Volatile private var frameCount: Long = 0L

    companion object {
        const val WATCHDOG_TIMEOUT_MS = 2000L
        const val WATCHDOG_POLL_MS = 250L
        const val MAX_VERIFY_ATTEMPTS = 3
        const val VERIFY_RETRY_DELAY_MS = 90L
        const val VERIFY_TIMEOUT_MS = 1800L
        const val CAPTURE_FROZEN_TIME_SEC = 1.25f
        private val hostIdGen = AtomicLong(1)
        private fun nextHostId(): Long = hostIdGen.getAndIncrement()

        @androidx.annotation.WorkerThread
        private fun validateAndEncodeCaptureBitmap(
            bmp: Bitmap,
            spec: EvidenceCaptureController.ShotSpec,
            meta: SurfaceOutputImageValidator.RenderMetadata,
            callback: (ShotCaptureOutcome) -> Unit,
        ) {
            try {
                val profile = SurfaceOutputImageValidator.profileForShot(spec.name)
                val vr = SurfaceOutputImageValidator.validateBitmap(bmp, meta, profile)
                if (!vr.valid) {
                    callback(
                        ShotCaptureOutcome(
                            png = null, width = vr.width, height = vr.height, status = "INVALID_IMAGE",
                            reason = vr.reason, contextGeneration = meta.contextGeneration,
                            surfaceGeneration = meta.surfaceGeneration, frameId = meta.frameId,
                            executedPasses = meta.executedPasses, hostInstanceId = meta.hostInstanceId,
                        ),
                    )
                    return
                }
                val baos = ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.PNG, 100, baos)
                val bytes = baos.toByteArray()
                callback(
                    ShotCaptureOutcome(
                        png = bytes, width = vr.width, height = vr.height, status = "CAPTURED",
                        reason = vr.reason, contextGeneration = meta.contextGeneration,
                        surfaceGeneration = meta.surfaceGeneration, frameId = meta.frameId,
                        executedPasses = meta.executedPasses, hostInstanceId = meta.hostInstanceId,
                    ),
                )
            } finally {
                if (!bmp.isRecycled) bmp.recycle()
            }
        }
    }

    init {
        setEGLContextClientVersion(3)
        setRenderer(glRenderer)
        renderMode = RENDERMODE_CONTINUOUSLY
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!destroyed && surfaceGeneration == 0) {
            watchdogHandler.removeCallbacks(watchdogRunnable)
            watchdogHandler.postDelayed(watchdogRunnable, WATCHDOG_TIMEOUT_MS)
        }
    }

    fun setSceneTimeFreeze(seconds: Float?) {
        frozenTimeRequested = seconds
        if (seconds == null) scene3d.clock.unfreeze() else scene3d.clock.freezeAt(seconds)
    }

    /**
     * R06-F (F01/F02): keep SurfaceView's visibility = VISIBLE so Android creates its SurfaceHolder
     * and PixelCopy can read real compositor output; V1 covers it in Compose Window order until
     * SURFACE_OUTPUT_VERIFIED unmounts V1.
     */
    fun setOutputVisible(verified: Boolean) {
        post {
            if (!destroyed) {
                visibility = android.view.View.VISIBLE
                if (verified) requestRender()
            }
        }
    }

    /**
     * R06-A/F02: PixelCopy-based SURFACE_OUTPUT_VERIFIED verifier (API 26+) running on a dedicated
     * background HandlerThread, validating non-black / non-clear / spatial variance before ready.
     */
    fun installPixelCopyVerifier() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        if (surfaceOutputVerifier != null) return
        surfaceOutputVerifier = { metadata, callback ->
            val handler = getOrCreateVerifyHandler()
            val w = width.coerceAtLeast(0)
            val h = height.coerceAtLeast(0)
            if (destroyed || handler == null || w <= 1 || h <= 1 || !isAttachedToWindow) {
                callback(WaterScene3DRenderer.OutputEvidenceLevel.DRAW_SUBMITTED, "SURFACE_NOT_READY_${w}x${h}")
            } else {
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                try {
                    PixelCopy.request(
                        this,
                        bmp,
                        { result ->
                            try {
                                if (!destroyed) {
                                    if (result != PixelCopy.SUCCESS) {
                                        callback(
                                            WaterScene3DRenderer.OutputEvidenceLevel.DRAW_SUBMITTED,
                                            "PIXELCOPY_RESULT_$result",
                                        )
                                    } else {
                                        val vr = SurfaceOutputImageValidator.validateBitmap(bmp, metadata)
                                        if (vr.valid) {
                                            callback(
                                                WaterScene3DRenderer.OutputEvidenceLevel.SURFACE_OUTPUT_VERIFIED,
                                                vr.reason,
                                            )
                                        } else {
                                            callback(
                                                WaterScene3DRenderer.OutputEvidenceLevel.DRAW_SUBMITTED,
                                                vr.reason,
                                            )
                                        }
                                    }
                                }
                            } finally {
                                if (!bmp.isRecycled) bmp.recycle()
                            }
                        },
                        handler,
                    )
                } catch (t: Throwable) {
                    if (!bmp.isRecycled) bmp.recycle()
                    callback(
                        WaterScene3DRenderer.OutputEvidenceLevel.DRAW_SUBMITTED,
                        "PIXELCOPY_THROW_${t.javaClass.simpleName}",
                    )
                }
            }
        }
    }

    /**
     * R06-F (F03): idempotent release that emits V2LifecycleEvent.RELEASED exactly ONCE,
     * queues GL cleanup onto the GL thread, and stops background/watchdog handlers cleanly.
     */
    fun releaseResources() {
        if (!releaseStarted.compareAndSet(false, true)) return
        destroyed = true
        pendingShotCapture = null
        watchdogHandler.removeCallbacks(watchdogRunnable)
        surfaceOutputVerifier = null
        stopVerifyThreadSafely()
        if (releasedEventEmitted.compareAndSet(false, true)) {
            emitEvent(
                event = V2LifecycleEvent.RELEASED,
                reason = "host released",
                stateOverride = V2FirstFrameState.RELEASED,
                allowWhenDestroyed = true,
            )
        }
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
    onHostDisposed: (WaterGLSurfaceView) -> Unit = {},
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
            onHostDisposed(host)
        }
    }

    AndroidView(
        factory = { host.also(viewRef) },
        modifier = modifier,
        update = { view ->
            viewRef(view)
            view.onReadyEvent = onReadyEvent
            view.onReady = onReady
            view.onFrameStats = onFrameStats
            view.onQuality = onQuality
            view.seedEpoch = seedEpoch
            view.resetEpoch = resetEpoch
            view.debugModeRequested = debugMode
            view.pausedRequested = paused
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
