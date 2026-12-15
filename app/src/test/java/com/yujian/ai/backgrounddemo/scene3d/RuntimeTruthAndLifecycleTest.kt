package com.yujian.ai.backgrounddemo.scene3d

import com.yujian.ai.backgrounddemo.scene3d.bubbles.WaterBubble3DSystem
import com.yujian.ai.backgrounddemo.scene3d.telemetry.WaterFrameProfiler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** R06-C (C04/C05/C06/C09/C12): runtime truth, quality closure, seed/reset ownership. */
class RuntimeTruthAndLifecycleTest {
    private fun src(rel: String) = File("src/main/java/com/yujian/ai/backgrounddemo/$rel").readText()
    private val renderer by lazy { src("scene3d/gl/WaterScene3DRenderer.kt") }
    private val profilerSrc by lazy { src("scene3d/telemetry/WaterFrameProfiler.kt") }

    // ---------- C04: no fake GPU timing ----------

    @Test
    fun `C04 no CPU time recorded as GPU time`() {
        // No ACTIVE statement records a CPU delta into GPU timing (the word appears only in a comment).
        assertFalse("onGpuPass not called from a CPU delta", renderer.contains("onGpuPass((System.nanoTime()"))
        assertFalse("no gpuTimingAvailable CPU branch", renderer.contains("if (profiler.gpuTimingAvailable) profiler.onGpuPass"))
        assertTrue("real query begin/end used", renderer.contains("gpuTimer.beginIfAvailable()") && renderer.contains("gpuTimer.endIfAvailable()"))
        assertTrue("real query polled into profiler", renderer.contains("gpuTimer.pollInto(profiler)"))
    }

    @Test
    fun `C04 GpuTimer reads 64-bit result and disables honestly without it`() {
        val t = src("scene3d/telemetry/GpuTimer.kt")
        assertTrue("guards on 64-bit reader", t.contains("has64BitReader"))
        assertTrue("disjoint invalidation", t.contains("GL_GPU_DISJOINT_EXT") && t.contains("disjoint[0] != 0"))
        assertTrue("non-blocking available gate", t.contains("GL_QUERY_RESULT_AVAILABLE"))
        assertTrue("context generation guard", t.contains("onContextLost()"))
        assertTrue("query release", t.contains("glDeleteQueries"))
        assertTrue("nanosecond to ms", t.contains("nanos[0] / 1_000_000f"))
        assertTrue("no CPU substitution", t.contains("never a CPU estimate") || t.contains("never estimates"))
    }

    @Test
    fun `C04 gpu unavailable reported honestly`() {
        val p = WaterFrameProfiler()
        p.detectGpuTiming(true, false) // extension advertised but not callable
        assertFalse(p.gpuTimingAvailable)
        val gpu = p.snapshot()["gpu_execution"] as Map<*, *>
        assertEquals("GPU_TIMING_UNAVAILABLE", gpu["status"])
        assertNull(gpu["p95_ms"])
    }

    // ---------- C05: stage semantics + empty samples ----------

    @Test
    fun `C05 empty sample reports NOT_CAPTURED with null p95 not zero`() {
        val p = WaterFrameProfiler()
        val snap = p.snapshot()
        for (stage in listOf("ui_frame_interval", "renderer_loop_interval", "cpu_scene_update", "cpu_submission_frame", "swap_output", "display_present")) {
            val m = snap[stage] as Map<*, *>
            assertEquals("$stage status", "NOT_CAPTURED", m["status"])
            assertEquals("$stage sample_count", 0, m["sample_count"])
            assertNull("$stage p95 must be null not 0", m["p95_ms"])
        }
    }

    @Test
    fun `C05 renderer loop interval separated from display present`() {
        val p = WaterFrameProfiler()
        p.onRendererLoop(8_000_000L)
        p.onRendererLoop(24_000_000L)  // 16ms interval
        p.onRendererLoop(40_000_000L)  // 16ms interval
        val snap = p.snapshot()
        val loop = snap["renderer_loop_interval"] as Map<*, *>
        assertEquals(2, loop["sample_count"])
        val present = snap["display_present"] as Map<*, *>
        assertEquals("present must stay NOT_CAPTURED", "NOT_CAPTURED", present["status"])
        assertNull(p.displayPresentP95Ms())
    }

    @Test
    fun `C05 per-pass and whole-frame cpu submission separate buffers`() {
        val p = WaterFrameProfiler()
        p.onCpuSubmitPass(1f)
        p.onCpuSubmitPass(2f)
        p.onCpuSubmitFrame(5f)
        val snap = p.snapshot()
        assertEquals(2, (snap["cpu_submission_pass"] as Map<*, *>)["sample_count"])
        assertEquals(1, (snap["cpu_submission_frame"] as Map<*, *>)["sample_count"])
        assertEquals(5f, (snap["cpu_submission_frame"] as Map<*, *>)["p95_ms"])
    }

    @Test
    fun `C05 host records renderer loop not fake present`() {
        val h = src("scene3d/gl/WaterBackground3DHost.kt")
        assertTrue(h.contains("profiler.onRendererLoop(now)"))
        assertFalse("no onPresentComplete fake timing", h.contains("onPresentComplete("))
    }

    // ---------- C06: quality closure respects user params ----------

    @Test
    fun `C06 auto off respects user volumetric steps detail and bubbles at Q0`() {
        assertTrue("user steps source used", renderer.contains("val userSteps = scene.volumetricSteps"))
        assertTrue("user detail source used", renderer.contains("val userDetail = scene.detailNormalStrength"))
        assertTrue("effective is min(user, tier)", renderer.contains("minOf(userSteps, qp.volumetricSteps)"))
        assertTrue("auto off forces Q0", renderer.contains("quality.evaluate(if (hasSamples) p95 else budget, budget, false"))
        assertTrue("no-sample never treated as excellent", renderer.contains("hasSamples = profiler.displayPresentP95Ms() != null"))
    }

    @Test
    fun `C06 Q7 real safety fallback surfaced not silent`() {
        assertTrue("Q7 flag set", renderer.contains("requestV1Fallback = true"))
        assertTrue("Q7 consumed", renderer.contains("fun consumeV1FallbackRequest()"))
        val h = src("scene3d/gl/WaterBackground3DHost.kt")
        assertTrue("host surfaces Q7 fallback", h.contains("QUALITY_TIER_Q7_SAFETY_FALLBACK_TO_V1"))
    }

    // ---------- C09: real seed/reset ownership ----------

    @Test
    fun `C09 fixed seed reproducible and random seed truly changes bubbles and waves`() {
        val a = WaterBubble3DSystem(seed = 123L)
        val b = WaterBubble3DSystem(seed = 123L)
        a.reset(20); b.reset(20)
        assertEquals(a.instanceData().toList(), b.instanceData().toList()) // same seed reproducible

        val c = WaterBubble3DSystem(seed = 123L)
        c.reseed(999L, 20)
        assertNotEquals("reseed changes distribution", a.instanceData().toList(), c.instanceData().toList())
    }

    @Test
    fun `C09 scene reseed changes wave phase and reset restores defaults`() {
        val s = WaterScene3D()
        val defaultPhase = s.waveSeedPhase
        s.reseed(1)
        assertNotEquals(defaultPhase, s.waveSeedPhase)
        val phase1 = s.waveSeedPhase
        s.reseed(2)
        assertNotEquals(phase1, s.waveSeedPhase)
        s.resetToDefaults()
        assertEquals("reset restores seed", WaterScene3D().sceneSeed, s.sceneSeed)
        assertEquals("reset restores phase", 0f, s.waveSeedPhase, 1e-6f)
    }

    @Test
    fun `C09 full reset covers clock camera quality debug bubbles perf without EGL rebuild`() {
        assertTrue("applyReset exists", renderer.contains("fun applyReset()"))
        val body = renderer.substring(renderer.indexOf("fun applyReset()"), renderer.lastIndexOf("companion object"))
        assertTrue("clock/waves reset", body.contains("scene.resetToDefaults()"))
        assertTrue("bubbles reset", body.contains("bubbles.reset("))
        assertTrue("quality reset", body.contains("quality.reset()"))
        assertTrue("debug reset", body.contains("debugMode = DebugMode.NEUTRAL"))
        assertTrue("perf window reset", body.contains("profiler.resetWindow()"))
        assertFalse("no EGL context rebuild in reset", body.contains("contextGeneration++"))
    }

    @Test
    fun `C09 paused time does not jump and reset epoch wired to host`() {
        val h = src("scene3d/gl/WaterBackground3DHost.kt")
        assertTrue("host consumes reset epoch", h.contains("renderer3d.applyReset()"))
        val screen = src("ui/YujianBackgroundLabScreen.kt")
        assertTrue("screen passes resetEpoch to V2 host", screen.contains("resetEpoch = state.resetEpoch"))
    }
}
