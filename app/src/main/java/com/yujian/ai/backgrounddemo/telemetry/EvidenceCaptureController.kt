package com.yujian.ai.backgrounddemo.telemetry

import com.yujian.ai.backgrounddemo.scene3d.gl.SurfaceOutputImageValidator

/**
 * R06-D (C11) & R06-F (F04): the 15-shot standard capture state machine. One user click drives
 * the whole chain; each mode switch WAITS for a real valid frame of that mode before capture (never
 * a fixed delay grabbing the previous frame). Context loss / timeout aborts safely and restores
 * user state in a guaranteed finally block.
 */
class EvidenceCaptureController(
    private val capturer: FrameCapturer,
    private val imageValidator: ((ShotSpec, ByteArray, ShotCaptureMetadata?) -> SurfaceOutputImageValidator.ValidationResult)? = null,
) {

    enum class State {
        IDLE, CAPTURE_REQUESTED, SAVE_USER_STATE, APPLY_CAPTURE_MODE, WAIT_VALID_FRAME,
        CAPTURE_OUTPUT, VALIDATE_IMAGE, NEXT_CAPTURE, RESTORE_USER_STATE, ENCODE_AND_EXPORT, ABORTED
    }

    data class ShotSpec(
        val name: String,
        val debugMode: String,
        val freezeTime: Boolean = false,
        val particles: Boolean = true,
        val volume: Boolean = true,
        val cameraPose: String = "DEFAULT",
    )

    data class ShotCaptureMetadata(
        val hostInstanceId: Long = -1L,
        val contextGeneration: Int = 0,
        val surfaceGeneration: Int = 0,
        val frameId: Long = 0L,
        val width: Int = 0,
        val height: Int = 0,
        val failureReason: String? = null,
        val executedPasses: List<String> = emptyList(),
    )

    data class CapturedFrame(
        val png: ByteArray?,
        val metadata: ShotCaptureMetadata = ShotCaptureMetadata(),
    )

    interface FrameCapturer {
        /** Save user state before switching capture modes (F04). */
        fun saveUserState() {}
        /** Apply a capture mode on the GL/UI thread and report when a real valid frame is produced. */
        fun applyMode(spec: ShotSpec, onValidFrame: () -> Unit)
        /** Capture the CURRENT surface frame. Returns real PNG bytes, or null when unavailable. */
        fun captureCurrentFrame(spec: ShotSpec): ByteArray?
        /** Capture PNG bytes + render identity metadata. */
        fun captureCurrentFrameWithMetadata(spec: ShotSpec): CapturedFrame =
            CapturedFrame(captureCurrentFrame(spec), ShotCaptureMetadata())
        fun restoreUserState()
        fun abort()
    }

    data class ShotResult(
        val spec: ShotSpec,
        val png: ByteArray?,
        val status: String,   // CAPTURED | NOT_CAPTURED | INVALID_IMAGE
        val sha256: String?,
        val width: Int,
        val height: Int,
        val reason: String? = null,
        val hostInstanceId: Long = -1L,
        val contextGeneration: Int = 0,
        val surfaceGeneration: Int = 0,
        val frameId: Long = 0L,
        val executedPasses: List<String> = emptyList(),
    )

    @Volatile var state: State = State.IDLE
        private set
    @Volatile private var aborted = false

    fun abort() {
        aborted = true
        state = State.ABORTED
        capturer.abort()
    }

    /**
     * Run the full capture chain. [onProgress] is called per shot. User state is ALWAYS restored
     * in a finally block, even when aborted or when an exception occurs.
     */
    fun runAll(
        onValidFrameWait: (ShotSpec, (Boolean) -> Unit) -> Unit,
        onProgress: (State, ShotResult?) -> Unit,
    ): List<ShotResult> {
        aborted = false
        val results = mutableListOf<ShotResult>()
        state = State.CAPTURE_REQUESTED; onProgress(state, null)
        if (aborted) return results
        state = State.SAVE_USER_STATE; onProgress(state, null)
        capturer.saveUserState()
        try {
            for (spec in STANDARD_SHOTS) {
                if (aborted) break
                state = State.APPLY_CAPTURE_MODE; onProgress(state, null)
                var frameValid = false
                state = State.WAIT_VALID_FRAME; onProgress(state, null)
                onValidFrameWait(spec) { ok -> frameValid = ok }
                if (aborted) break
                if (!frameValid) {
                    val failResult = ShotResult(
                        spec = spec, png = null, status = "NOT_CAPTURED",
                        sha256 = null, width = 0, height = 0,
                        reason = "FRAME_WAIT_UNAVAILABLE_OR_NO_GPU_SURFACE",
                    )
                    results.add(failResult)
                    onProgress(State.VALIDATE_IMAGE, failResult)
                    continue
                }
                state = State.CAPTURE_OUTPUT; onProgress(state, null)
                val captured = capturer.captureCurrentFrameWithMetadata(spec)
                val png = captured.png
                val meta = captured.metadata
                state = State.VALIDATE_IMAGE

                val pngMagicOk = png != null && isPng(png)
                val ihdrDims = if (pngMagicOk && png != null) SurfaceOutputImageValidator.readPngDimensions(png) else null
                val validatorResult = if (pngMagicOk && png != null && imageValidator != null) {
                    imageValidator.invoke(spec, png, meta)
                } else null

                val valid = pngMagicOk && (validatorResult?.valid != false)
                val resolvedW = validatorResult?.width?.takeIf { it > 0 } ?: ihdrDims?.first ?: meta.width
                val resolvedH = validatorResult?.height?.takeIf { it > 0 } ?: ihdrDims?.second ?: meta.height
                val result = ShotResult(
                    spec = spec,
                    png = if (valid) png else null,
                    status = when {
                        png == null -> "NOT_CAPTURED"
                        valid -> "CAPTURED"
                        else -> "INVALID_IMAGE"
                    },
                    sha256 = if (valid && png != null) sha256(png) else null,
                    width = resolvedW,
                    height = resolvedH,
                    reason = when {
                        png == null -> meta.failureReason ?: "GPU_RUNTIME_PENDING"
                        !pngMagicOk -> "BYTES_NOT_VALID_PNG"
                        validatorResult != null && !validatorResult.valid -> validatorResult.reason
                        else -> validatorResult?.reason ?: "CAPTURED_PNG"
                    },
                    hostInstanceId = meta.hostInstanceId,
                    contextGeneration = meta.contextGeneration,
                    surfaceGeneration = meta.surfaceGeneration,
                    frameId = meta.frameId,
                    executedPasses = meta.executedPasses,
                )
                results.add(result)
                onProgress(state, result)
                state = State.NEXT_CAPTURE; onProgress(state, null)
            }
        } finally {
            state = State.RESTORE_USER_STATE; onProgress(state, null)
            capturer.restoreUserState()
        }
        if (!aborted) {
            state = State.ENCODE_AND_EXPORT; onProgress(state, null)
        }
        return results
    }

    fun toManifest(results: List<ShotResult>): Map<String, Any> {
        val activeHostId = results.firstOrNull { it.hostInstanceId > 0L }?.hostInstanceId ?: -1L
        val activeGen = results.firstOrNull { it.contextGeneration > 0 }?.contextGeneration ?: 0
        return mapOf(
            "method" to "PIXELCOPY_OR_GPU_READBACK",
            "expected" to STANDARD_SHOTS.size,
            "captured" to results.count { it.status == "CAPTURED" },
            "invalid" to results.count { it.status == "INVALID_IMAGE" },
            "not_captured" to results.count { it.status == "NOT_CAPTURED" },
            "host_instance_id" to activeHostId,
            "context_generation" to activeGen,
            "shots" to results.map { r ->
                mapOf(
                    "name" to r.spec.name,
                    "status" to r.status,
                    "sha256" to (r.sha256 ?: "NONE"),
                    "width" to r.width,
                    "height" to r.height,
                    "reason" to (r.reason ?: "UNKNOWN"),
                    "host_instance_id" to r.hostInstanceId,
                    "context_generation" to r.contextGeneration,
                    "surface_generation" to r.surfaceGeneration,
                    "frame_id" to r.frameId,
                    "executed_passes" to r.executedPasses,
                )
            },
        )
    }

    fun capturedBytes(results: List<ShotResult>): Map<String, ByteArray> =
        results.filter { it.status == "CAPTURED" && it.png != null }.associate { it.spec.name to it.png!! }

    private fun isPng(b: ByteArray) = SurfaceOutputImageValidator.hasPngHeader(b)

    private fun sha256(b: ByteArray) = java.security.MessageDigest.getInstance("SHA-256").digest(b)
        .joinToString("") { "%02x".format(it) }

    companion object {
        val STANDARD_SHOTS = listOf(
            ShotSpec("01_ORIGINAL_MASTER", "MASTER", freezeTime = true),
            ShotSpec("02_TAB01_V1", "V1_TAB01"),
            ShotSpec("03_TAB02_V1", "V1_TAB02"),
            ShotSpec("04_TAB03_V1", "V1_TAB03"),
            ShotSpec("05_TAB03_V2_DEFAULT", "NEUTRAL"),
            ShotSpec("06_TAB03_V2_STATIC", "NEUTRAL", freezeTime = true),
            ShotSpec("07_TAB03_V2_NO_PARTICLES", "NEUTRAL", particles = false),
            ShotSpec("08_TAB03_V2_NO_VOLUME_LIGHT", "NEUTRAL", volume = false),
            ShotSpec("09_TAB03_V2_WIREFRAME", "WIREFRAME"),
            ShotSpec("10_TAB03_V2_DEPTH", "DEPTH"),
            ShotSpec("11_TAB03_V2_NORMAL", "NORMAL"),
            ShotSpec("12_TAB03_V2_CAMERA_LEFT", "NEUTRAL", cameraPose = "LEFT"),
            ShotSpec("13_TAB03_V2_CAMERA_RIGHT", "NEUTRAL", cameraPose = "RIGHT"),
            ShotSpec("14_TAB03_V2_CAUSTICS_ONLY", "CAUSTICS_ONLY"),
            ShotSpec("15_TAB03_V2_VOLUME_LIGHT_ONLY", "VOLUME_LIGHT_ONLY"),
        )
    }
}
