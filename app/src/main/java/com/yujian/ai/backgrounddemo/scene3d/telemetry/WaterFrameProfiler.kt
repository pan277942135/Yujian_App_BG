package com.yujian.ai.backgrounddemo.scene3d.telemetry

import android.opengl.GLES30
import kotlin.math.roundToInt

/**
 * R06-C profiler (C04/C05): independent timing stages with HONEST semantics.
 *
 * Separate measurements (task §12):
 *  - ui_frame_interval   : Choreographer frame callback cadence (NOT display present)
 *  - renderer_loop       : interval between onDrawFrame starts (NOT display present)
 *  - cpu_scene_update    : scene/physics update on the render thread
 *  - cpu_submission      : gl* call submission per pass AND whole frame (separate buffers)
 *  - gpu_execution       : REAL EXT_disjoint_timer_query results only (never CPU/glFinish)
 *  - swap_output         : swap / surface-output completion when observable
 *  - display_present     : physical present timing only if a real signal exists
 *
 * Empty samples are reported as status=NOT_CAPTURED, sample_count=0, p95_ms=null — never 0ms.
 */
class WaterFrameProfiler {

    data class StageStats(val p50Ms: Float?, val p95Ms: Float?, val p99Ms: Float?, val maxMs: Float?, val samples: Int)

    private val uiFrames = ArrayList<Float>(2048)
    private val rendererLoop = ArrayList<Float>(2048)
    private val cpuUpdate = ArrayList<Float>(2048)
    private val cpuSubmitPass = ArrayList<Float>(2048)   // per-pass submission
    private val cpuSubmitFrame = ArrayList<Float>(2048)  // whole-frame submission
    private val gpuPass = ArrayList<Float>(2048)
    private val swapOutput = ArrayList<Float>(2048)
    private val displayPresent = ArrayList<Float>(2048)

    private var lastUiNanos = 0L
    private var lastRendererLoopNanos = 0L
    private var totalFrames = 0
    private var droppedFrames = 0

    var gpuTimingAvailable: Boolean = false
        private set
    var gpuCapabilityNote: String = "GPU_TIMING_UNAVAILABLE (not queried yet)"
        private set

    /** Extension advertised != callable. We only flip true if GpuTimer successfully creates a query. */
    fun detectGpuTiming(extensionAdvertised: Boolean, queryCallable: Boolean = false) {
        gpuTimingAvailable = extensionAdvertised && queryCallable
        gpuCapabilityNote = when {
            !extensionAdvertised -> "GPU_TIMING_UNAVAILABLE: EXT_disjoint_timer_query absent; NOT substituted with CPU time"
            !queryCallable -> "GPU_TIMING_UNAVAILABLE: extension advertised but not reliably callable on this API; no query recorded"
            else -> "EXT_disjoint_timer_query active; async GPU query results recorded"
        }
    }

    /** Legacy no-arg detector (source-of-truth = extension string only, conservative). */
    fun detectGpuTiming() {
        val exts = runCatching { GLES30.glGetString(GLES30.GL_EXTENSIONS) ?: "" }.getOrDefault("")
        detectGpuTiming(exts.contains("EXT_disjoint_timer_query") || exts.contains("disjoint_timer_query"), false)
    }

    fun markGpuQueryCallable() { detectGpuTiming(true, true) }

    // ---- Recording APIs (each stage independent) ----
    fun onUiFrame(frameNanos: Long) {
        if (lastUiNanos != 0L) {
            val rawMs = (frameNanos - lastUiNanos) / 1_000_000f
            uiFrames.add(rawMs)
            if (rawMs > 20f) droppedFrames++
            if (uiFrames.size > 2048) uiFrames.removeAt(0)
        }
        lastUiNanos = frameNanos
        totalFrames++
    }

    /** Renderer loop interval = time between consecutive onDrawFrame starts (NOT present). */
    fun onRendererLoop(frameNanos: Long) {
        if (lastRendererLoopNanos != 0L) {
            add(rendererLoop, (frameNanos - lastRendererLoopNanos) / 1_000_000f)
        }
        lastRendererLoopNanos = frameNanos
    }

    fun onCpuUpdate(ms: Float) = add(cpuUpdate, ms)
    fun onCpuSubmitPass(ms: Float) = add(cpuSubmitPass, ms)
    fun onCpuSubmitFrame(ms: Float) = add(cpuSubmitFrame, ms)
    /** Legacy alias retained for the frozen ProfilerAndQualityTest; maps to whole-frame submission. */
    fun onCpuSubmit(ms: Float) = onCpuSubmitFrame(ms)
    /** C05: only real query results may enter gpu_execution. */
    fun onRealGpuPass(ms: Float) { if (gpuTimingAvailable) add(gpuPass, ms) }
    /** @deprecated CPU time substituted as GPU — REMOVED (C04). */
    @Deprecated("C04: never record CPU time as GPU time", level = DeprecationLevel.ERROR)
    fun onGpuPass(ms: Float) { /* no-op; intentionally forbidden */ }
    fun onSwapOutput(ms: Float) = add(swapOutput, ms)
    fun onDisplayPresent(ms: Float) = add(displayPresent, ms)

    private fun add(buf: ArrayList<Float>, v: Float) {
        if (v < 0f || v > 10_000f) return
        buf.add(v); if (buf.size > 2048) buf.removeAt(0)
    }

    private fun stats(src: List<Float>): StageStats {
        if (src.isEmpty()) return StageStats(null, null, null, null, 0)
        val s = src.sorted()
        fun pct(p: Float) = s[((s.size - 1) * p).roundToInt().coerceIn(0, s.size - 1)]
        return StageStats(pct(0.5f), pct(0.95f), pct(0.99f), s.last(), s.size)
    }

    private fun stageMap(src: List<Float>): Map<String, Any?> {
        val st = stats(src)
        return if (st.samples == 0) linkedMapOf(
            "status" to "NOT_CAPTURED", "sample_count" to 0, "p50_ms" to null, "p95_ms" to null, "p99_ms" to null, "max_ms" to null,
        ) else linkedMapOf(
            "status" to "CAPTURED", "sample_count" to st.samples,
            "p50_ms" to st.p50Ms, "p95_ms" to st.p95Ms, "p99_ms" to st.p99Ms, "max_ms" to st.maxMs,
        )
    }

    /** Snapshot with honest empty-sample semantics and all stages separate. */
    fun snapshot(phase: String = "steady"): Map<String, Any> = linkedMapOf(
        "phase" to phase,
        "total_frames" to totalFrames,
        "dropped_frames" to droppedFrames,
        "ui_frame_interval" to stageMap(uiFrames),
        "renderer_loop_interval" to stageMap(rendererLoop),
        "cpu_scene_update" to stageMap(cpuUpdate),
        "cpu_submission_pass" to stageMap(cpuSubmitPass),
        "cpu_submission_frame" to stageMap(cpuSubmitFrame),
        "gpu_execution" to (if (gpuTimingAvailable) stageMap(gpuPass) else
            mapOf("status" to "GPU_TIMING_UNAVAILABLE", "sample_count" to 0, "p95_ms" to null)),
        "swap_output" to stageMap(swapOutput),
        "display_present" to stageMap(displayPresent),
        "gpu_capability" to gpuCapabilityNote,
        // Legacy keys kept for the frozen evidence/tests; now backed by the honest stage maps.
        "ui_frame" to stageMap(uiFrames),
        "cpu_update" to stageMap(cpuUpdate),
        "cpu_submit" to stageMap(cpuSubmitFrame),
        "gpu_pass" to (if (gpuTimingAvailable) stageMap(gpuPass) else "GPU_TIMING_UNAVAILABLE"),
        "present" to stageMap(displayPresent),
    )

    /** Current renderer-loop P95 in ms (C06 quality control signal, honestly labeled). */
    fun currentPresentP95Ms(): Float = stats(rendererLoop).p95Ms ?: 0f

    /** Real display present p95, or null when no samples (C12: no 0ms fake). */
    fun displayPresentP95Ms(): Float? = stats(displayPresent).p95Ms

    fun resetWindow() {
        uiFrames.clear(); rendererLoop.clear(); cpuUpdate.clear(); cpuSubmitPass.clear()
        cpuSubmitFrame.clear(); gpuPass.clear(); swapOutput.clear(); displayPresent.clear()
        lastUiNanos = 0L; lastRendererLoopNanos = 0L; totalFrames = 0; droppedFrames = 0
    }

    companion object {
        val TARGETS = mapOf(
            "target_fps" to 60,
            "steady_present_p95_ms" to 16.67f,
            "steady_present_p99_ms" to 25f,
            "jank_ratio" to 0.01f,
            "long_frames_over_50ms_ratio" to 0.001f,
            "background_gpu_p95_ms" to 5f,
            "background_cpu_submit_p95_ms" to 2f,
            "incremental_memory_mib" to 64,
            "renderer_init_p95_ms" to 1000f,
            "continuous_run_minutes" to 10,
            "tab_switches" to 30,
        )
    }
}
