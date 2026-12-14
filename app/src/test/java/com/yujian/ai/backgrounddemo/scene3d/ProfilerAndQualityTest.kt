package com.yujian.ai.backgrounddemo.scene3d

import com.yujian.ai.backgrounddemo.scene3d.quality.WaterQuality
import com.yujian.ai.backgrounddemo.scene3d.quality.WaterQualityController
import com.yujian.ai.backgrounddemo.scene3d.telemetry.WaterFrameProfiler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Round04: profiler stage separation, raw long-frame preservation, quality hysteresis + real-3D invariant. */
class ProfilerAndQualityTest {

    @Test
    fun `profiler preserves raw long frames unclamped in evidence`() {
        val p = WaterFrameProfiler()
        p.onUiFrame(0L)
        p.onUiFrame(16_000_000L)   // 16ms
        p.onUiFrame(116_000_000L)  // 100ms long frame — must survive
        val snap = p.snapshot()
        @Suppress("UNCHECKED_CAST")
        val ui = snap["ui_frame"] as Map<String, Any>
        assertEquals(100f, ui["max_ms"]) // raw 100ms long frame preserved, not clamped to 250 cap or dropped
    }

    @Test
    fun `gpu timing unavailable reported distinctly from cpu submit`() {
        val p = WaterFrameProfiler()
        p.onCpuSubmit(1.2f)
        val snap = p.snapshot()
        assertEquals("GPU_TIMING_UNAVAILABLE", snap["gpu_pass"])
        @Suppress("UNCHECKED_CAST")
        val cpu = snap["cpu_submit"] as Map<String, Any>
        assertEquals(1.2f, cpu["p95_ms"])
    }

    @Test
    fun `quality downgrades two high windows then recovers after six healthy`() {
        val q = WaterQualityController()
        assertEquals(WaterQuality.Q0, q.current)
        q.evaluate(20f, 16.67f, true, 1L) // high (1)
        assertEquals(WaterQuality.Q0, q.current)
        q.evaluate(20f, 16.67f, true, 2L) // high (2) -> Q1
        assertEquals(WaterQuality.Q1, q.current)
        repeat(6) { q.evaluate(10f, 16.67f, true, 3L + it) }
        assertEquals(WaterQuality.Q0, q.current)
        assertTrue("transition recorded", q.transitions().size == 2)
    }

    @Test
    fun `Q0 through Q6 always keep real 3D geometry`() {
        for (level in 0..6) {
            val q = WaterQualityController()
            // drive down to target level
            repeat(level) {
                q.evaluate(20f, 16.67f, true, 1L)
                q.evaluate(20f, 16.67f, true, 2L)
            }
            assertTrue("level $level real3D", q.isReal3D())
            assertTrue("level $level params real3D", !q.effectiveParams().useV1Fallback)
        }
    }

    @Test
    fun `auto disabled returns to Q0 immediately`() {
        val q = WaterQualityController()
        q.evaluate(20f, 16.67f, true, 1L); q.evaluate(20f, 16.67f, true, 2L)
        assertEquals(WaterQuality.Q1, q.current)
        q.evaluate(99f, 16.67f, false, 3L)
        assertEquals(WaterQuality.Q0, q.current)
    }

    @Test
    fun `quality params monotonic reductions`() {
        val q = WaterQualityController()
        val q0 = q.effectiveParams()
        repeat(2) { q.evaluate(20f, 16.67f, true, 1L) } // Q1
        val q1 = q.effectiveParams()
        assertTrue("Q1 steps <= Q0", q1.volumetricSteps <= q0.volumetricSteps)
    }
}
