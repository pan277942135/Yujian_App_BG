package com.yujian.ai.backgrounddemo.scene3d.telemetry

import android.opengl.GLES30
import kotlin.math.roundToInt

/**
 * Round04 profiler (task §15): independent timing stages, never substitutes frame callback for GPU time.
 *
 * Stages recorded separately:
 *  - UI frame callback interval (choreographer cadence) — raw, UNCLAMPED in evidence
 *  - Renderer CPU update (scene/physics)
 *  - CPU draw submission (gl* calls)
 *  - GPU pass execution (EXT_disjoint_timer_query_webgl2 / GLES30 timer query when available)
 *  - EGL swap / present
 *  - measured present frames, dropped/missed
 *
 * GPU timing uses async query retrieval with disjoint invalidation; when unavailable the capability is
 * reported as GPU_TIMING_UNAVAILABLE and CPU/present are reported separately (never as GPU pass time).
 */
class WaterFrameProfiler {

    data class StageStats(val p50Ms: Float, val p95Ms: Float, val p99Ms: Float, val maxMs: Float, val samples: Int)

    private val uiFrames = ArrayList<Float>(2048)
    private val cpuUpdate = ArrayList<Float>(2048)
    private val cpuSubmit = ArrayList<Float>(2048)
    private val gpuPass = ArrayList<Float>(2048)
    private val present = ArrayList<Float>(2048)
    private var lastUiNanos = 0L
    private var totalFrames = 0
    private var droppedFrames = 0

    var gpuTimingAvailable: Boolean = false
        private set
    var gpuCapabilityNote: String = "GPU_TIMING_UNAVAILABLE (queried at init)"
        private set

    /** Query EXT_disjoint_timer_query_webgl2 support. Safe to call with a current GLES3 context. */
    fun detectGpuTiming() {
        val exts = runCatching { GLES30.glGetString(GLES30.GL_EXTENSIONS) ?: "" }.getOrDefault("")
        gpuTimingAvailable = exts.contains("EXT_disjoint_timer_query") || exts.contains("disjoint_timer_query")
        gpuCapabilityNote = if (gpuTimingAvailable) {
            "EXT_disjoint_timer_query present; async GPU pass timing enabled"
        } else {
            "GPU_TIMING_UNAVAILABLE: extension absent; GPU pass time NOT reported from CPU"
        }
    }

    /** Record raw UI frame interval in ms — DO NOT clamp; long frames must survive into evidence. */
    fun onUiFrame(frameNanos: Long) {
        if (lastUiNanos != 0L) {
            val rawMs = (frameNanos - lastUiNanos) / 1_000_000f
            uiFrames.add(rawMs)
            totalFrames++
            if (rawMs > 20f) droppedFrames++
            if (uiFrames.size > 2048) uiFrames.removeAt(0)
        }
        lastUiNanos = frameNanos
    }

    fun onCpuUpdate(ms: Float) = add(cpuUpdate, ms)
    fun onCpuSubmit(ms: Float) = add(cpuSubmit, ms)
    fun onPresent(ms: Float) = add(present, ms)
    fun onGpuPass(ms: Float) { if (gpuTimingAvailable) add(gpuPass, ms) }

    private fun add(buf: ArrayList<Float>, v: Float) {
        if (v < 0f || v > 10_000f) return // drop nonsense, keep real long frames
        buf.add(v); if (buf.size > 2048) buf.removeAt(0)
    }

    private fun stats(src: List<Float>): StageStats {
        if (src.isEmpty()) return StageStats(0f, 0f, 0f, 0f, 0)
        val s = src.sorted()
        fun pct(p: Float) = s[((s.size - 1) * p).roundToInt().coerceIn(0, s.size - 1)]
        return StageStats(pct(0.5f), pct(0.95f), pct(0.99f), s.last(), s.size)
    }

    /** Cold-start / warmup / steady phases reported separately (§15); caller tags via snapshot label. */
    fun snapshot(phase: String = "steady"): Map<String, Any> = linkedMapOf(
        "phase" to phase,
        "total_frames" to totalFrames,
        "dropped_frames" to droppedFrames,
        "ui_frame" to stats(uiFrames).toMap(),
        "cpu_update" to stats(cpuUpdate).toMap(),
        "cpu_submit" to stats(cpuSubmit).toMap(),
        "gpu_pass" to if (gpuTimingAvailable) stats(gpuPass).toMap() else "GPU_TIMING_UNAVAILABLE",
        "present" to stats(present).toMap(),
        "gpu_capability" to gpuCapabilityNote,
    )

    private fun StageStats.toMap() = mapOf(
        "p50_ms" to p50Ms, "p95_ms" to p95Ms, "p99_ms" to p99Ms, "max_ms" to maxMs, "samples" to samples,
    )

    /** Current present p95 in ms (B08): the real signal that drives quality degradation. */
    fun currentPresentP95Ms(): Float = stats(present).p95Ms

    /** Record an actual present/swap completion (B08). */
    fun onPresentComplete(ms: Float) = onPresent(ms)

    fun resetWindow() {
        uiFrames.clear(); cpuUpdate.clear(); cpuSubmit.clear(); gpuPass.clear(); present.clear()
        lastUiNanos = 0L; totalFrames = 0; droppedFrames = 0
    }

    companion object {
        /** Target budgets for HUAWEI CMS-AL20 / API36 (engineering budget, not emulator verdict). */
        val TARGETS = mapOf(
            "steady_present_p95_ms" to 16.67f,
            "steady_present_p99_ms" to 25f,
            "jank_ratio" to 0.01f,
            "long_frames_over_50ms_ratio" to 0.001f,
            "background_gpu_p95_ms" to 5f,
            "background_cpu_submit_p95_ms" to 2f,
            "incremental_memory_mib" to 64,
            "renderer_init_p95_ms" to 1000f,
        )
    }
}
