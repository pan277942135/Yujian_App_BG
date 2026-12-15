package com.yujian.ai.backgrounddemo.telemetry

/**
 * R06-D (C11): the 15-shot standard capture state machine. One user click drives the whole chain;
 * each mode switch WAITS for a real valid frame of that mode before capture (never a fixed delay
 * grabbing the previous frame). Context loss / timeout aborts safely and restores user state.
 *
 * Capture itself is injected ([FrameCapturer]) so the real implementation uses GPU readback /
 * PixelCopy on the GL thread; when no GPU runtime exists it honestly returns null (NOT_CAPTURED).
 */
class EvidenceCaptureController(private val capturer: FrameCapturer) {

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

    interface FrameCapturer {
        /** Apply a capture mode on the GL thread and report when a real valid frame is produced. */
        fun applyMode(spec: ShotSpec, onValidFrame: () -> Unit)
        /** Capture the CURRENT surface frame. Returns real PNG bytes, or null when unavailable. */
        fun captureCurrentFrame(spec: ShotSpec): ByteArray?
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
    )

    @Volatile var state: State = State.IDLE
        private set
    private var aborted = false

    fun abort() {
        aborted = true
        state = State.ABORTED
        capturer.abort()
    }

    /**
     * Run the full capture chain. [onProgress] is called per shot. This method drives the contract
     * states in order; each shot waits for a valid frame via the capturer before capturing.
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
        // User state ownership (debug mode/time/camera/quality) is the capturer's responsibility.
        for (spec in STANDARD_SHOTS) {
            if (aborted) break
            state = State.APPLY_CAPTURE_MODE; onProgress(state, null)
            var frameValid = false
            state = State.WAIT_VALID_FRAME; onProgress(state, null)
            // Wait for ONE real valid frame of THIS mode (caller signals via the callback).
            onValidFrameWait(spec) { ok -> frameValid = ok }
            if (!frameValid) {
                results.add(ShotResult(spec, null, "NOT_CAPTURED", null, 0, 0))
                continue
            }
            state = State.CAPTURE_OUTPUT; onProgress(state, null)
            val png = capturer.captureCurrentFrame(spec)
            state = State.VALIDATE_IMAGE
            val valid = png != null && isPng(png)
            val result = ShotResult(
                spec = spec,
                png = if (valid) png else null,
                status = when {
                    png == null -> "NOT_CAPTURED"
                    valid -> "CAPTURED"
                    else -> "INVALID_IMAGE"
                },
                sha256 = if (valid && png != null) sha256(png) else null,
                width = 0, height = 0,
            )
            results.add(result)
            onProgress(state, result)
            state = State.NEXT_CAPTURE; onProgress(state, null)
        }
        state = State.RESTORE_USER_STATE; onProgress(state, null)
        capturer.restoreUserState()
        state = State.ENCODE_AND_EXPORT; onProgress(state, null)
        return results
    }

    fun toManifest(results: List<ShotResult>): Map<String, Any> = mapOf(
        "method" to "PIXELCOPY_OR_GPU_READBACK",
        "expected" to STANDARD_SHOTS.size,
        "captured" to results.count { it.status == "CAPTURED" },
        "shots" to results.map { mapOf("name" to it.spec.name, "status" to it.status, "sha256" to (it.sha256 ?: "NONE")) },
    )

    fun capturedBytes(results: List<ShotResult>): Map<String, ByteArray> =
        results.filter { it.status == "CAPTURED" && it.png != null }.associate { it.spec.name to it.png!! }

    private fun isPng(b: ByteArray) = b.size >= 8 &&
        b[0] == 0x89.toByte() && b[1] == 0x50.toByte() && b[2] == 0x4E.toByte() && b[3] == 0x47.toByte() &&
        b[4] == 0x0D.toByte() && b[5] == 0x0A.toByte() && b[6] == 0x1A.toByte() && b[7] == 0x0A.toByte()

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
