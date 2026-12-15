package com.yujian.ai.backgrounddemo.telemetry

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.view.PixelCopy
import android.view.View
import android.view.Window
import androidx.compose.runtime.withFrameNanos
import com.yujian.ai.backgrounddemo.model.EffectiveRenderer
import com.yujian.ai.backgrounddemo.model.WaterTabId
import com.yujian.ai.backgrounddemo.scene3d.WaterScene3D
import com.yujian.ai.backgrounddemo.scene3d.gl.ShotCaptureOutcome
import com.yujian.ai.backgrounddemo.scene3d.gl.SurfaceOutputImageValidator
import com.yujian.ai.backgrounddemo.scene3d.gl.WaterGLSurfaceView
import com.yujian.ai.backgrounddemo.scene3d.gl.WaterScene3DRenderer
import com.yujian.ai.backgrounddemo.ui.WaterLabUiState
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * R06-F (F04): Production helper bridging Compose UI / Window PixelCopy / GL host mode capture
 * on background workers so the main UI thread never blocks during the 15-shot capture chain.
 */
object V2EvidenceExportCoordinator {

    private const val MODE_SHOT_TIMEOUT_MS = 2500L
    private const val WINDOW_PIXELCOPY_TIMEOUT_MS = 1500L
    private const val GL_READY_WAIT_TIMEOUT_MS = 2600L

    fun isV1OrMasterShot(shotName: String): Boolean =
        shotName == "01_ORIGINAL_MASTER" ||
            shotName == "02_TAB01_V1" ||
            shotName == "03_TAB02_V1" ||
            shotName == "04_TAB03_V1"

    tailrec fun findActivity(context: Context): Activity? = when (context) {
        is Activity -> context
        is ContextWrapper -> findActivity(context.baseContext)
        else -> null
    }

    suspend fun awaitUiFrame() {
        withContext(Dispatchers.Main) {
            withFrameNanos { }
        }
    }

    suspend fun awaitLiveGlHost(hostProvider: () -> WaterGLSurfaceView?): WaterGLSurfaceView? {
        val current = hostProvider()
        if (current != null && current.hasLiveGlSurface()) return current
        val deadline = System.currentTimeMillis() + GL_READY_WAIT_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            val h = hostProvider()
            if (h != null && h.hasLiveGlSurface()) return h
            if (h != null && !h.isAttachedToWindow) return h
            val latch = CompletableDeferred<Unit>()
            withContext(Dispatchers.Main) {
                withFrameNanos { latch.complete(Unit) }
            }
            latch.await()
            val after = hostProvider()
            if (after != null && after.hasLiveGlSurface()) return after
            // No GL surface exists in headless/Robolectric test harnesses after a UI frame.
            if (after == null || after.width <= 0 || after.height <= 0) return after
        }
        return hostProvider()
    }

    fun captureV1WindowFrame(
        rootView: View?,
        spec: EvidenceCaptureController.ShotSpec,
    ): EvidenceCaptureController.CapturedFrame {
        if (rootView == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            !rootView.isAttachedToWindow || rootView.width <= 1 || rootView.height <= 1
        ) {
            return EvidenceCaptureController.CapturedFrame(
                png = null,
                metadata = EvidenceCaptureController.ShotCaptureMetadata(
                    failureReason = "WINDOW_SURFACE_NOT_AVAILABLE",
                ),
            )
        }
        val window: Window = findActivity(rootView.context)?.window
            ?: return EvidenceCaptureController.CapturedFrame(
                png = null,
                metadata = EvidenceCaptureController.ShotCaptureMetadata(
                    failureReason = "ACTIVITY_WINDOW_UNAVAILABLE",
                ),
            )
        val w = rootView.width
        val h = rootView.height
        val loc = IntArray(2)
        rootView.getLocationInWindow(loc)
        val srcRect = Rect(loc[0], loc[1], loc[0] + w, loc[1] + h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val ht = HandlerThread("YujianV1Capture").apply { start() }
        try {
            val latch = CountDownLatch(1)
            var copyResult = PixelCopy.ERROR_UNKNOWN
            try {
                PixelCopy.request(
                    window,
                    srcRect,
                    bmp,
                    { res ->
                        copyResult = res
                        latch.countDown()
                    },
                    Handler(ht.looper),
                )
            } catch (t: Throwable) {
                return EvidenceCaptureController.CapturedFrame(
                    png = null,
                    metadata = EvidenceCaptureController.ShotCaptureMetadata(
                        width = w,
                        height = h,
                        failureReason = "WINDOW_PIXELCOPY_THROW_${t.javaClass.simpleName}",
                    ),
                )
            }
            if (!latch.await(WINDOW_PIXELCOPY_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                return EvidenceCaptureController.CapturedFrame(
                    png = null,
                    metadata = EvidenceCaptureController.ShotCaptureMetadata(
                        width = w,
                        height = h,
                        failureReason = "WINDOW_PIXELCOPY_TIMEOUT",
                    ),
                )
            }
            if (copyResult != PixelCopy.SUCCESS) {
                return EvidenceCaptureController.CapturedFrame(
                    png = null,
                    metadata = EvidenceCaptureController.ShotCaptureMetadata(
                        width = w,
                        height = h,
                        failureReason = "WINDOW_PIXELCOPY_ERROR_$copyResult",
                    ),
                )
            }
            val vr = SurfaceOutputImageValidator.validateBitmap(bmp, null, SurfaceOutputImageValidator.profileForShot(spec.name))
            if (!vr.valid) {
                return EvidenceCaptureController.CapturedFrame(
                    png = null,
                    metadata = EvidenceCaptureController.ShotCaptureMetadata(
                        width = vr.width,
                        height = vr.height,
                        failureReason = vr.reason,
                    ),
                )
            }
            val baos = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.PNG, 100, baos)
            return EvidenceCaptureController.CapturedFrame(
                png = baos.toByteArray(),
                metadata = EvidenceCaptureController.ShotCaptureMetadata(
                    width = vr.width,
                    height = vr.height,
                    executedPasses = listOf(spec.debugMode),
                ),
            )
        } finally {
            if (!bmp.isRecycled) bmp.recycle()
            ht.quitSafely()
        }
    }

    fun captureV2ModeShotBlocking(
        host: WaterGLSurfaceView?,
        spec: EvidenceCaptureController.ShotSpec,
    ): EvidenceCaptureController.CapturedFrame {
        if (host == null) {
            return EvidenceCaptureController.CapturedFrame(
                png = null,
                metadata = EvidenceCaptureController.ShotCaptureMetadata(
                    failureReason = "V2_HOST_NOT_MOUNTED",
                ),
            )
        }
        val latch = CountDownLatch(1)
        var outcome: ShotCaptureOutcome? = null
        host.captureModeShotAsync(spec) { res ->
            outcome = res
            latch.countDown()
        }
        if (!latch.await(MODE_SHOT_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
            return EvidenceCaptureController.CapturedFrame(
                png = null,
                metadata = EvidenceCaptureController.ShotCaptureMetadata(
                    hostInstanceId = host.hostInstanceId,
                    failureReason = "MODE_SHOT_CAPTURE_TIMEOUT",
                ),
            )
        }
        val out = outcome ?: return EvidenceCaptureController.CapturedFrame(
            png = null,
            metadata = EvidenceCaptureController.ShotCaptureMetadata(
                hostInstanceId = host.hostInstanceId,
                failureReason = "MODE_SHOT_EMPTY_OUTCOME",
            ),
        )
        return EvidenceCaptureController.CapturedFrame(
            png = out.png,
            metadata = EvidenceCaptureController.ShotCaptureMetadata(
                hostInstanceId = out.hostInstanceId,
                contextGeneration = out.contextGeneration,
                surfaceGeneration = out.surfaceGeneration,
                frameId = out.frameId,
                width = out.width,
                height = out.height,
                failureReason = out.reason,
                executedPasses = out.executedPasses,
            ),
        )
    }

    suspend fun endHostCaptureSession(host: WaterGLSurfaceView?) {
        if (host == null) return
        val done = CompletableDeferred<Unit>()
        host.endCaptureSessionAndRestore { done.complete(Unit) }
        withTimeoutOrNull(1500L) { done.await() }
    }

    suspend fun captureRuntimeSnapshot(
        host: WaterGLSurfaceView?,
        uiState: WaterLabUiState,
        capturedPngs: Map<String, ByteArray>,
        captureManifest: Map<String, Any>,
    ): EvidenceRuntimeSnapshot {
        if (host != null) {
            val done = CompletableDeferred<EvidenceRuntimeSnapshot>()
            host.captureEvidenceAsync(capturedPngs, captureManifest) { snap ->
                done.complete(snap)
            }
            val asyncSnap = withTimeoutOrNull(1500L) { done.await() }
            if (asyncSnap != null) return asyncSnap
        }
        val fallbackRenderer = WaterScene3DRenderer(WaterScene3D())
        return EvidenceRuntimeSnapshot(
            contextGeneration = uiState.v2ContextGeneration.coerceAtLeast(0),
            surfaceGeneration = 0,
            frameId = 0L,
            timestampNanos = System.nanoTime(),
            actualRenderer = when {
                uiState.activeTab != WaterTabId.TAB03 -> uiState.actualRenderer.code
                uiState.actualRenderer == EffectiveRenderer.TAB03_V2_ACTIVE -> "TAB03_V2_GLES3"
                else -> uiState.actualRenderer.code
            },
            readyStage = uiState.v2FirstFrameState.name,
            outputEvidenceLevel = if (uiState.v2OutputVerified) "SURFACE_OUTPUT_VERIFIED" else "NONE",
            effectiveParameters = emptyMap(),
            seed = 0L,
            waveSeedPhase = 0f,
            sceneConfig = emptyMap(),
            opticalConfig = emptyMap(),
            cameraMatrices = emptyMap(),
            diagnostic = fallbackRenderer.diagnosticSnapshot(),
            profilerSnapshot = emptyMap(),
            qualityLabel = uiState.actualQualityLevel,
            qualityTransitions = emptyList(),
            gpuCapabilities = mapOf("status" to "NOT_CAPTURED", "reason" to "NO_LIVE_V2_HOST"),
            capturedPngs = capturedPngs.mapValues { it.value.copyOf() },
            captureManifest = captureManifest.toMap(),
            staticBackgroundMode = uiState.staticBackgroundMode.code,
            staticBackgroundParticipation = uiState.staticBackgroundParticipation.code,
            v1HostMounted = uiState.v1HostAllowed,
            independentLayerReport = fallbackRenderer.independentLayerReport(),
            textureSourceReport = fallbackRenderer.textureSourceReport(),
            hostInstanceId = uiState.v2HostInstanceId,
        )
    }
}
