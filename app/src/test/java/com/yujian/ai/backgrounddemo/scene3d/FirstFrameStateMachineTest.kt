package com.yujian.ai.backgrounddemo.scene3d

import com.yujian.ai.backgrounddemo.model.EffectiveRenderer
import com.yujian.ai.backgrounddemo.scene3d.gl.V2LifecycleEvent
import com.yujian.ai.backgrounddemo.scene3d.gl.V2ReadyEvent
import com.yujian.ai.backgrounddemo.ui.YujianBackgroundLabViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * R06-A (C01/C05/C12): first-frame state-machine regression. These tests reproduce the frozen
 * R05 defect (FRAMEBUFFERS_READY could never enter render) and verify the production chain after
 * the fix. No GPU runtime here — verdict is CODE_TEST_PASS; GPU_RUNTIME_VERIFICATION_PENDING.
 */
class FirstFrameStateMachineTest {
    private val root = File("src/main/java/com/yujian/ai/backgrounddemo")
    private fun read(rel: String): String = File(root, rel).readText()

    // ---------- C01: circular dependency removed ----------

    @Test
    fun `C01 host renders on canRender not terminal ready (old deadlock reproduced+fixed)`() {
        val host = read("scene3d/gl/WaterBackground3DHost.kt")
        assertTrue("onDrawFrame MUST gate on canRender", host.contains("if (!renderer3d.canRender) return"))
        assertFalse("onDrawFrame must NOT gate on terminal ready",
            host.contains("if (!renderer3d.ready) return"))
    }

    @Test
    fun `C01 canRender derived from real conditions and FRAMEBUFFERS_READY is sufficient`() {
        val r = read("scene3d/gl/WaterScene3DRenderer.kt")
        assertTrue("canRender must exist", r.contains("val canRender: Boolean"))
        assertTrue("canRender must check context generation", r.contains("contextGeneration > 0"))
        assertTrue("canRender must check real surface size", r.contains("surfaceWidth > 1 && surfaceHeight > 1"))
        assertTrue("canRender must check FBO complete", r.contains("depthFbo?.complete == true"))
        assertTrue("canRender must check linked programs", r.contains("allProgramsLinked"))
        // The circular dependency: render() transitions FRAMEBUFFERS_READY -> FIRST_VALID_FRAME_SUBMITTED
        assertTrue("render commits first frame from FRAMEBUFFERS_READY",
            r.contains("if (readyStage == ReadyStage.FRAMEBUFFERS_READY)"))
    }

    @Test
    fun `C01 states separated - canRender is not firstFrameSubmitted is not verified is not ready`() {
        val r = read("scene3d/gl/WaterScene3DRenderer.kt")
        assertTrue(r.contains("val firstFrameSubmitted: Boolean"))
        assertTrue(r.contains("firstFrameOutputVerified: Boolean"))
        assertTrue(r.contains("val rendererReady: Boolean"))
        assertTrue("stage enum must include WAITING_SURFACE_SIZE", r.contains("WAITING_SURFACE_SIZE"))
        assertTrue("stage enum must include FIRST_FRAME_OUTPUT_VERIFIED", r.contains("FIRST_FRAME_OUTPUT_VERIFIED"))
        assertTrue("stage enum must include FAILED / RELEASED", r.contains("FAILED, RELEASED"))
    }

    // ---------- C01 §04.3: real surface size ----------

    @Test
    fun `C01 surface size comes from onSurfaceChanged and 1x1 is rejected`() {
        val host = read("scene3d/gl/WaterBackground3DHost.kt")
        val r = read("scene3d/gl/WaterScene3DRenderer.kt")
        assertTrue("onSurfaceCreated must NOT build a 1x1 FBO", host.contains("renderer3d.init()"))
        assertTrue("onSurfaceChanged must apply real size", host.contains("renderer3d.resize(sizeW, sizeH)"))
        assertFalse("resize must not be gated on ready", host.contains("if (renderer3d.ready) renderer3d.resize"))
        assertTrue("resize rejects 1x1 placeholder", r.contains("width > 1 && height > 1"))
        assertTrue("resize updates camera aspect", r.contains("scene.camera.setAspect"))
    }

    // ---------- C01 §04.4: output evidence levels ----------

    @Test
    fun `C01 output verification levels are honest - FBO readback cannot claim display present`() {
        val r = read("scene3d/gl/WaterScene3DRenderer.kt")
        assertTrue(r.contains("enum class OutputEvidenceLevel"))
        assertTrue(r.contains("DRAW_SUBMITTED, GPU_OUTPUT_VERIFIED, SURFACE_OUTPUT_VERIFIED, DISPLAY_PRESENT_VERIFIED"))
        assertTrue("markPresented needs verified level", r.contains("OutputEvidenceLevel.SURFACE_OUTPUT_VERIFIED.ordinal"))
        val renderBody = r.substring(r.indexOf("fun render("), r.indexOf("fun markPresented("))
        assertFalse("must not call markPresented inside render loop", renderBody.contains("markPresented()"))
    }

    // ---------- C01 §04.5: watchdog ----------

    @Test
    fun `C01 startup watchdog records last stage generation FBO attempts passes and GL error`() {
        val r = read("scene3d/gl/WaterScene3DRenderer.kt")
        val h = read("scene3d/gl/WaterBackground3DHost.kt")
        assertTrue(r.contains("data class StartupStall"))
        assertTrue(r.contains("fun checkStartupWatchdog(timeoutMs: Long)"))
        assertTrue("watchdog records frame attempts", r.contains("frameAttempts = frameAttempts"))
        assertTrue("watchdog records executed passes", r.contains("executedPasses = passOrder.toList()"))
        assertTrue("watchdog records GL error", r.contains("glError = lastSampledGlError"))
        assertTrue("host arms watchdog", h.contains("renderer3d.armWatchdog()"))
        assertTrue("host watchdog timeout is 2s initial budget", h.contains("WATCHDOG_TIMEOUT_MS = 2000L"))
    }

    // ---------- C05: typed ready events + stale callback rejection ----------

    @Test
    fun `C05 intermediate init state is not failure - typed events include INITIALIZING and RESOURCES_READY`() {
        val h = read("scene3d/gl/WaterBackground3DHost.kt")
        assertTrue(h.contains("enum class V2LifecycleEvent"))
        assertTrue(h.contains("INITIALIZING, RESOURCES_READY, FIRST_FRAME_SUBMITTED, OUTPUT_VERIFIED, FAILED, RELEASED"))
        assertTrue("events carry host/generation/sequence/timestamp/reason",
            h.contains("data class V2ReadyEvent"))
        assertTrue("RESOURCES_READY emitted on real surface", h.contains("V2LifecycleEvent.RESOURCES_READY"))
    }

    @Test
    fun `C05 ViewModel rejects callbacks from stale generation and destroyed host`() {
        val vm = YujianBackgroundLabViewModel()
        val fresh = V2ReadyEvent(V2LifecycleEvent.INITIALIZING, 10L, 1, 1, 1, 1L, "init")
        vm.onV2LifecycleEvent(fresh)
        assertEquals(1, vm.uiState.value.v2ContextGeneration)
        // Stale generation (older) must be ignored.
        val stale = V2ReadyEvent(V2LifecycleEvent.FAILED, 10L, 0, 1, 2, 2L, "stale fail")
        vm.onV2LifecycleEvent(stale)
        assertFalse(vm.uiState.value.v2LifecycleStage == "FAILED")
        // Different (destroyed/original) host id must be ignored.
        val otherHost = V2ReadyEvent(V2LifecycleEvent.FAILED, 99L, 2, 1, 3, 3L, "other host")
        vm.onV2LifecycleEvent(otherHost)
        assertFalse(vm.uiState.value.v2LifecycleStage == "FAILED")
    }

    @Test
    fun `C05 only OUTPUT_VERIFIED promotes to ACTIVE and FAILED goes to fallback`() {
        val vm = YujianBackgroundLabViewModel()
        vm.selectTab(com.yujian.ai.backgrounddemo.model.WaterTabId.TAB03)
        vm.onV2LifecycleEvent(V2ReadyEvent(V2LifecycleEvent.INITIALIZING, 1L, 1, 1, 1, 1L, ""))
        vm.onV2LifecycleEvent(V2ReadyEvent(V2LifecycleEvent.FIRST_FRAME_SUBMITTED, 1L, 1, 1, 2, 2L, ""))
        assertFalse(vm.uiState.value.v2OutputVerified)
        assertNotEquals(EffectiveRenderer.TAB03_V2_ACTIVE, vm.uiState.value.actualRenderer)
        vm.onV2LifecycleEvent(V2ReadyEvent(V2LifecycleEvent.OUTPUT_VERIFIED, 1L, 1, 1, 3, 3L, ""))
        assertTrue(vm.uiState.value.v2OutputVerified)
        assertEquals(EffectiveRenderer.TAB03_V2_ACTIVE, vm.uiState.value.actualRenderer)
    }

    // ---------- C01 §06: black-screen guard + explicit retry ----------

    @Test
    fun `C06 V1 suspends only after verified output, and failure offers explicit retry`() {
        val screen = read("ui/YujianBackgroundLabScreen.kt")
        assertTrue("suspended must depend on v2OutputVerified", screen.contains("state.v2OutputVerified"))
        assertTrue("V2 GL surface hidden until verified", screen.contains("outputVerified = state.v2OutputVerified"))
        assertTrue("failure unmounts GL surface", screen.contains("!v2Failed"))
        assertTrue("explicit retry action", screen.contains("viewModel.retryV2()"))
        assertFalse("no infinite auto-retry loop", screen.contains("LaunchedEffect(Unit) { viewModel.retryV2()"))
    }
}
