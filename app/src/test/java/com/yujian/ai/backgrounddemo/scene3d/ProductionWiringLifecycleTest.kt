package com.yujian.ai.backgrounddemo.scene3d

import com.yujian.ai.backgrounddemo.model.EffectiveRenderer
import com.yujian.ai.backgrounddemo.model.SeedMode
import com.yujian.ai.backgrounddemo.model.Tab03Version
import com.yujian.ai.backgrounddemo.model.Water3DDebugMode
import com.yujian.ai.backgrounddemo.model.WaterTabId
import com.yujian.ai.backgrounddemo.ui.YujianBackgroundLabViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * R05-C (B07/B08/B09/B12): production wiring + lifecycle contracts that are verifiable on the JVM.
 * Real GPU resource lifecycle / first-frame-present evidence is explicitly GPU_RUNTIME_PENDING.
 */
class ProductionWiringLifecycleTest {

    private val root = File("src/main/java/com/yujian/ai/backgrounddemo")
    private fun read(rel: String): String = File(root, rel).readText()

    // ---------- B07: single effective renderer + telemetry source ----------

    @Test
    fun `B07 tab03 defaults to V2 but actual stays INITIALIZING until real first frame`() {
        val vm = YujianBackgroundLabViewModel()
        assertEquals(Tab03Version.V2, vm.uiState.value.tab03Version)
        vm.selectTab(WaterTabId.TAB03)
        assertEquals(EffectiveRenderer.TAB03_V2_INITIALIZING, vm.uiState.value.selectedRenderer)
        assertEquals(EffectiveRenderer.TAB03_V2_INITIALIZING, vm.uiState.value.actualRenderer)
        // Selecting is not evidence of running.
        assertFalse(vm.uiState.value.v2Ready)
    }

    @Test
    fun `B07 only onV2Ready promotes INITIALIZING to ACTIVE with a real frame signal`() {
        val vm = YujianBackgroundLabViewModel()
        vm.selectTab(WaterTabId.TAB03)
        vm.onV2Ready(true, "gen=1 shader=OK glError=0x0")
        assertEquals(EffectiveRenderer.TAB03_V2_ACTIVE, vm.uiState.value.actualRenderer)
        assertTrue(vm.uiState.value.v2Ready)
        assertNull(vm.uiState.value.fallbackReason)
    }

    @Test
    fun `B07 failed V2 init becomes FALLBACK with a recorded reason`() {
        val vm = YujianBackgroundLabViewModel()
        vm.selectTab(WaterTabId.TAB03)
        vm.onV2Ready(false, "shader=FAIL glError=0x502")
        assertEquals(EffectiveRenderer.TAB03_V2_FALLBACK, vm.uiState.value.actualRenderer)
        assertFalse(vm.uiState.value.v2Ready)
        assertTrue(vm.uiState.value.fallbackReason!!.contains("shader=FAIL"))
    }

    @Test
    fun `B07 V1 tab selection yields V1 actual renderer`() {
        val vm = YujianBackgroundLabViewModel()
        vm.selectTab(WaterTabId.TAB01)
        assertEquals(EffectiveRenderer.TAB01_V1_CANVAS, vm.uiState.value.actualRenderer)
        vm.selectTab(WaterTabId.TAB02)
        assertEquals(EffectiveRenderer.TAB02_V1_AGSL, vm.uiState.value.actualRenderer)
    }

    // ---------- B08: quality is the truly effective tier from the renderer ----------

    @Test
    fun `B08 actual quality level comes from renderer not UI selection`() {
        val vm = YujianBackgroundLabViewModel()
        assertEquals("Q0", vm.uiState.value.actualQualityLevel)
        vm.onV2Quality("Q3")
        assertEquals("Q3", vm.uiState.value.actualQualityLevel)
    }

    @Test
    fun `B08 renderer samples profiler and drives quality from real render path`() {
        val r = read("scene3d/gl/WaterScene3DRenderer.kt")
        assertTrue("profiler must be sampled in render path", r.contains("profiler.onCpuUpdate"))
        assertTrue("present P95 must drive quality", r.contains("currentPresentP95Ms()"))
        assertTrue("quality evaluate must be called", r.contains("quality.evaluate("))
        assertTrue("effective params must change volumetric steps", r.contains("qp.volumetricSteps"))
        assertTrue("effective params must change bubble count", r.contains("qp.bubbleCount"))
    }

    // ---------- B12: seed / reset contracts ----------

    @Test
    fun `B12 seed toggle actually increments V2 seed epoch and flips mode`() {
        val vm = YujianBackgroundLabViewModel()
        val beforeEpoch = vm.uiState.value.v2SeedEpoch
        val beforeMode = vm.uiState.value.seedMode
        vm.toggleSeedMode()
        assertEquals(beforeEpoch + 1, vm.uiState.value.v2SeedEpoch)
        assertNotEquals(beforeMode, vm.uiState.value.seedMode)
    }

    @Test
    fun `B12 reset restores clock camera debug quality and default scene params`() {
        val vm = YujianBackgroundLabViewModel()
        vm.selectTab(WaterTabId.TAB03)
        vm.onV2Ready(true, "ok")
        vm.onV2Quality("Q5")
        vm.setV2DebugMode(Water3DDebugMode.WIREFRAME)
        vm.setV2DriftEnabled(false)
        val epochBefore = vm.uiState.value.resetEpoch
        vm.resetActiveTab()
        val s = vm.uiState.value
        assertEquals("Q0", s.actualQualityLevel)
        assertEquals(Water3DDebugMode.NEUTRAL, s.v2DebugMode)
        assertTrue(s.v2DriftEnabled)
        assertFalse(s.v2Ready)
        assertTrue(s.resetEpoch > epochBefore)
    }

    @Test
    fun `B12 V2 host consumes seed epoch from ViewModel`() {
        val screen = read("ui/YujianBackgroundLabScreen.kt")
        assertTrue("seedEpoch must be wired to V2 host", screen.contains("seedEpoch = state.v2SeedEpoch"))
        assertTrue("quality callback must be wired", screen.contains("onQuality = { level -> viewModel.onV2Quality(level) }"))
    }

    // ---------- B09: GL thread lifecycle / context generation / immutable snapshot ----------

    @Test
    fun `B09 release is queued on GL thread, never a direct UI-thread GL delete`() {
        val host = read("scene3d/gl/WaterBackground3DHost.kt")
        assertTrue("releaseResources must queueEvent", host.contains("fun releaseResources()") && host.contains("queueEvent { renderer3d.release() }"))
        assertFalse("UI must not call renderer3d.release() directly in releaseResources",
            host.contains("fun releaseResources() {\n        renderer3d.release()"))
    }

    @Test
    fun `B09 context generation increments and staged readiness never conflates submit with present`() {
        val r = read("scene3d/gl/WaterScene3DRenderer.kt")
        assertTrue("generation must increment on init", r.contains("contextGeneration++"))
        assertTrue("staged READY required", r.contains("enum class ReadyStage") && r.contains("FIRST_FRAME_PRESENTED"))
        assertTrue("markPresented gates on submitted stage", r.contains("markPresented()"))
        assertTrue("locCache cleared on re-init", r.contains("locCache.clear()"))
    }

    @Test
    fun `B09 UI receives immutable snapshot not mutable scene`() {
        val host = read("scene3d/gl/WaterBackground3DHost.kt")
        assertTrue("HostSnapshot must exist", host.contains("data class HostSnapshot"))
        assertTrue("captureSnapshot must be exposed", host.contains("fun captureSnapshot(): HostSnapshot"))
        assertTrue("sceneSnapshot accessor must be marked transitional/deprecated", host.contains("Deprecated"))
    }

    // ---------- B07: V1 renderer suspended while V2 owns the screen ----------

    @Test
    fun `B07 V1 renderer is suspended when V2 is active`() {
        val v1 = read("ui/WaterBackgroundHost.kt")
        assertTrue("V1 host must accept suspended flag", v1.contains("suspended: Boolean = false"))
        assertTrue("V1 frame loop must stop when suspended", v1.contains("if (suspended) return@LaunchedEffect"))
        assertTrue("V1 AGSL shader update must stop when suspended", v1.contains("!suspended && !compareOriginalMaster"))
        val screen = read("ui/YujianBackgroundLabScreen.kt")
        assertTrue("Screen must pass suspended to V1", screen.contains("suspended = state.activeTab"))
    }
}
