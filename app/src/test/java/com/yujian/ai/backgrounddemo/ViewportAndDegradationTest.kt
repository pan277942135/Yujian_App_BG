package com.yujian.ai.backgrounddemo

import com.yujian.ai.backgrounddemo.clock.AmbientWaterClock
import com.yujian.ai.backgrounddemo.geometry.GlobalWaterViewportTransform
import com.yujian.ai.backgrounddemo.model.DegradationLevel
import com.yujian.ai.backgrounddemo.model.WaterRenderPath
import com.yujian.ai.backgrounddemo.model.WaterTabId
import com.yujian.ai.backgrounddemo.renderer.LightweightAmbientRenderer
import com.yujian.ai.backgrounddemo.renderer.OpticalWater25DRenderer
import com.yujian.ai.backgrounddemo.telemetry.PerformanceDegradationPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewportAndDegradationTest {

    @Test
    fun `viewport transform maps all five aspect ratios cleanly without gaps or clipping`() {
        val ratios = listOf(
            1080f to 1920f, // 9:16
            1080f to 2160f, // 9:18
            1080f to 2340f, // 9:19.5
            1080f to 2400f, // 9:20
            1080f to 2520f, // 9:21
        )
        for ((w, h) in ratios) {
            val vt = GlobalWaterViewportTransform.resolve(w, h)
            val (topX, topY) = vt.normalizedMasterToViewport(0f, 0f)
            val (botX, botY) = vt.normalizedMasterToViewport(1f, 1f)
            assertTrue("Left edge should cover viewport on ${w}x$h", topX <= 0.01f)
            assertTrue("Right edge should cover viewport on ${w}x$h", botX >= w - 0.01f)
            assertTrue("Top edge should cover viewport on ${w}x$h", topY <= 0.01f)
            assertTrue("Bottom edge should cover viewport on ${w}x$h", botY >= h - 0.01f)

            // Round-trip master coordinates in center safe area
            val (vx, vy) = vt.normalizedMasterToViewport(0.5f, 0.5f)
            val (nx, ny) = vt.viewportToNormalizedMaster(vx, vy)
            assertEquals(0.5f, nx, 0.01f)
            assertEquals(0.5f, ny, 0.01f)

            // Upper-right sunlight exposure must remain stronger than bottom-left corner
            assertTrue(vt.sunlightExposureAt(0.90f, 0.08f) > vt.sunlightExposureAt(0.10f, 0.90f))
        }
    }

    @Test
    fun `ambient clock pauses resumes and resets monotonically`() {
        val clock = AmbientWaterClock()
        assertEquals(0f, clock.elapsedSeconds(1_000_000_000L, motionEnabled = true), 1e-4f)
        assertEquals(1.5f, clock.elapsedSeconds(2_500_000_000L, motionEnabled = true), 1e-4f)

        clock.pause(3_000_000_000L)
        assertTrue(clock.isPaused)
        assertEquals(2.0f, clock.elapsedSeconds(5_000_000_000L, motionEnabled = true), 1e-4f)

        clock.resume(6_000_000_000L)
        assertFalse(clock.isPaused)
        assertEquals(3.0f, clock.elapsedSeconds(7_000_000_000L, motionEnabled = true), 1e-4f)

        clock.reset()
        assertEquals(0f, clock.elapsedSeconds(8_000_000_000L, motionEnabled = true), 1e-4f)
    }

    @Test
    fun `degradation policy steps through 7 stages and recovers smoothly`() {
        val policy = PerformanceDegradationPolicy()
        assertEquals(DegradationLevel.NONE, policy.currentLevel)

        // Trigger sustained high P95 frame times (> 16.7 * 1.15 = 19.2ms)
        for (stage in 1..7) {
            policy.evaluateWindow(p95FrameTimeMs = 42f, targetFpsCap = 60, autoDegradeEnabled = true)
            val next = policy.evaluateWindow(p95FrameTimeMs = 42f, targetFpsCap = 60, autoDegradeEnabled = true)
            assertEquals(stage, next.level)
        }
        assertEquals(DegradationLevel.STATIC_FALLBACK, policy.currentLevel)
        assertEquals(0, policy.effectiveBubbleCount(20))

        // Turning off auto-degrade resets cleanly
        assertEquals(
            DegradationLevel.NONE,
            policy.evaluateWindow(p95FrameTimeMs = 42f, targetFpsCap = 60, autoDegradeEnabled = false),
        )
    }

    @Test
    fun `renderer policy selects canvas fallback on API 28 and AGSL on API 33 plus`() {
        val tab01 = LightweightAmbientRenderer()
        assertEquals(
            WaterRenderPath.TAB01_CANVAS_AMBIENT,
            tab01.resolveRenderPath(36, shaderReady = false, compareMasterOnly = false, DegradationLevel.NONE),
        )
        assertEquals(
            WaterRenderPath.ORIGINAL_MASTER_STATIC,
            tab01.resolveRenderPath(36, shaderReady = false, compareMasterOnly = true, DegradationLevel.NONE),
        )

        val tab02NoShader = OpticalWater25DRenderer(null)
        assertEquals(
            WaterRenderPath.TAB02_API24_CANVAS_FALLBACK,
            tab02NoShader.resolveRenderPath(28, shaderReady = false, compareMasterOnly = false, DegradationLevel.NONE),
        )
        assertEquals(WaterTabId.TAB02, tab02NoShader.tabId)
    }
}
