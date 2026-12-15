package com.yujian.ai.backgrounddemo.scene3d

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.BuildConfig
import com.yujian.ai.backgrounddemo.model.EffectiveRenderer
import com.yujian.ai.backgrounddemo.model.StaticBackgroundMode
import com.yujian.ai.backgrounddemo.model.StaticBackgroundParticipation
import com.yujian.ai.backgrounddemo.model.Tab03Version
import com.yujian.ai.backgrounddemo.model.WaterTabId
import com.yujian.ai.backgrounddemo.scene3d.gl.WaterScene3DRenderer
import com.yujian.ai.backgrounddemo.telemetry.EvidenceRuntimeSnapshot
import com.yujian.ai.backgrounddemo.telemetry.EvidenceZipExporterV2
import com.yujian.ai.backgrounddemo.telemetry.WaterLabTelemetryRecorder
import com.yujian.ai.backgrounddemo.ui.YujianBackgroundLabViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.zip.ZipFile

/**
 * R06-E supplement (static-background independence). These are FAILURE-REPRODUCTION tests: each
 * asserts a contract that the pre-fix tree violated (V1 static plate mounted behind a verified V2,
 * no honest participation record, no way to prove V2 renders the whole scene without the plate).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StaticBackgroundIndependenceTest {

    private val mainRoot = File("src/main/java/com/yujian/ai/backgrounddemo")

    // ---------- §01/§02/§03: V1 static plate may not participate while V2 owns the screen ----------

    @Test
    fun `E01 V1 host unmounts after V2 first-frame verification (no static plate in composition)`() {
        val vm = YujianBackgroundLabViewModel()
        vm.selectTab(WaterTabId.TAB03) // V2 selected, not yet verified -> startup guard allows V1
        assertTrue("startup guard allows V1", vm.uiState.value.v1HostAllowed)
        assertEquals(StaticBackgroundParticipation.STARTUP_PROTECTION_V1,
            vm.uiState.value.staticBackgroundParticipation)

        vm.onV2Ready(true, "first frame verified")
        // Pre-fix BUG: V1 host stayed mounted (only animation suspended) -> static plate still drawn.
        assertFalse("V1 host MUST be unmounted once V2 owns the screen", vm.uiState.value.v1HostAllowed)
        assertEquals(StaticBackgroundParticipation.NONE_V2_EXCLUSIVE,
            vm.uiState.value.staticBackgroundParticipation)
    }

    @Test
    fun `E02 V1 host allowed only as startup guard, compat fallback or master compare`() {
        val vm = YujianBackgroundLabViewModel()
        vm.selectTab(WaterTabId.TAB03)
        assertTrue(vm.uiState.value.v1HostAllowed) // startup guard

        vm.onV2Ready(false, "shader=FAIL")
        assertEquals(EffectiveRenderer.TAB03_V2_FALLBACK, vm.uiState.value.actualRenderer)
        assertTrue("compat fallback allows V1", vm.uiState.value.v1HostAllowed)
        assertEquals(StaticBackgroundParticipation.COMPAT_FALLBACK_V1,
            vm.uiState.value.staticBackgroundParticipation)

        vm.toggleCompareOriginalMaster()
        assertTrue("master compare allows V1", vm.uiState.value.v1HostAllowed)
        assertEquals(StaticBackgroundParticipation.MASTER_COMPARE,
            vm.uiState.value.staticBackgroundParticipation)
    }

    @Test
    fun `E03 V1-primary tabs keep V1 regardless of V2 diagnostic`() {
        val vm = YujianBackgroundLabViewModel()
        vm.setStaticBackgroundMode(StaticBackgroundMode.STATIC_BACKGROUND_DISABLED)
        vm.selectTab(WaterTabId.TAB01)
        assertTrue("Tab01 is V1-primary", vm.uiState.value.v1HostAllowed)
        vm.selectTab(WaterTabId.TAB02)
        assertTrue("Tab02 is V1-primary", vm.uiState.value.v1HostAllowed)
        assertEquals(StaticBackgroundParticipation.V1_PRIMARY_TAB,
            vm.uiState.value.staticBackgroundParticipation)
    }

    // ---------- §05: STATIC_BACKGROUND_DISABLED diagnostic unmounts V1 in every V2 state ----------

    @Test
    fun `E05 diagnostic mode unmounts V1 in every Tab03 V2 state`() {
        val vm = YujianBackgroundLabViewModel()
        vm.selectTab(WaterTabId.TAB03)
        vm.setStaticBackgroundMode(StaticBackgroundMode.STATIC_BACKGROUND_DISABLED)
        assertFalse(vm.uiState.value.v1HostAllowed)
        assertEquals(StaticBackgroundParticipation.DISABLED_DIAGNOSTIC,
            vm.uiState.value.staticBackgroundParticipation)

        vm.onV2Ready(false, "fail")
        assertFalse("even on failure, diagnostic keeps V1 off", vm.uiState.value.v1HostAllowed)

        vm.onV2Ready(true, "ok")
        assertFalse("even on success, diagnostic keeps V1 off", vm.uiState.value.v1HostAllowed)
        assertEquals(StaticBackgroundMode.STATIC_BACKGROUND_DISABLED, vm.uiState.value.staticBackgroundMode)
    }

    @Test
    fun `E05 reset restores AUTO static background policy`() {
        val vm = YujianBackgroundLabViewModel()
        vm.setStaticBackgroundMode(StaticBackgroundMode.STATIC_BACKGROUND_DISABLED)
        vm.resetActiveTab()
        assertEquals(StaticBackgroundMode.AUTO, vm.uiState.value.staticBackgroundMode)
    }

    @Test
    fun `E03 screen unmounts V1 host and releases cached bitmaps when V2 owns screen`() {
        val screen = File(mainRoot, "ui/YujianBackgroundLabScreen.kt").readText()
        assertTrue("V1 host mount must be gated", screen.contains("if (state.v1HostAllowed)"))
        assertTrue("screen must gate on v1HostAllowed derived state",
            screen.contains("v1HostAllowed = state.v1HostAllowed") ||
                screen.contains("if (state.v1HostAllowed)"))
        assertTrue("cached Clean Plate / bitmap resources must be released",
            screen.contains("GlobalWaterAssetRepository.release()"))
        assertTrue("static bg mode passed to V2 host for evidence",
            screen.contains("staticBackgroundMode = state.staticBackgroundMode.code"))
        assertTrue("participation passed to V2 host for evidence",
            screen.contains("staticBackgroundParticipation = state.staticBackgroundParticipation.code"))
    }

    // ---------- §04/§07: analytic material + real 3D layers, no static plate filling gaps ----------

    @Test
    fun `E04 texture sources are analytic and act on 3D geometry, never a static image`() {
        val r = WaterScene3DRenderer(scene = WaterScene3D())
        val tex = r.textureSourceReport()
        assertEquals("PROCEDURAL_GERSTNER_ANALYTIC", tex["material_texture"])
        assertEquals("NOT_SAMPLED", tex["static_background_image"])
        assertEquals(true, tex["acts_on_3d_geometry"])
        assertEquals("ANALYTIC_DERIVATIVE_DETAIL_NORMAL_uDetailNormal", tex["normal_texture"])
        assertEquals("ANALYTIC_FRESNEL_SNELL_TIR_NO_LUT_TEXTURE", tex["optical_lut"])
    }

    @Test
    fun `E07 layer report derives from real executed passes and never counts a static plate`() {
        val r = WaterScene3DRenderer(scene = WaterScene3D())
        val report = r.independentLayerReport()
        // Fresh renderer has executed no passes -> every layer must honestly read false.
        assertEquals(false, report["surface_layer"])
        assertEquals(false, report["bubbles_3d_layer"])
        assertEquals(false, report["static_plate_sampled"])
        assertEquals("executed_pass_list_GL_thread", report["basis"])
        assertTrue("report lists executed passes", report.containsKey("executed_passes"))

        val rendererSrc = File(mainRoot, "scene3d/gl/WaterScene3DRenderer.kt").readText()
        assertTrue("layer report must be derived from passOrder",
            rendererSrc.contains("independentLayerReport()") && rendererSrc.contains("passOrder.toList()"))
    }

    // ---------- §06: Evidence records participation, actual renderer, texture source, pure-3D shot ----------

    private fun snapshotWith(
        mode: String,
        participation: String,
        v1Mounted: Boolean,
    ): EvidenceRuntimeSnapshot {
        val r = WaterScene3DRenderer(scene = WaterScene3D())
        return EvidenceRuntimeSnapshot(
            contextGeneration = 1, surfaceGeneration = 1, frameId = 7, timestampNanos = 100L,
            actualRenderer = "TAB03_V2_GLES3", readyStage = "RENDERER_READY",
            outputEvidenceLevel = "SURFACE_OUTPUT_VERIFIED", effectiveParameters = emptyMap(),
            seed = 1L, waveSeedPhase = 0f, sceneConfig = emptyMap(), opticalConfig = emptyMap(),
            cameraMatrices = emptyMap(), diagnostic = r.diagnosticSnapshot(),
            profilerSnapshot = emptyMap(), qualityLabel = "Q0", qualityTransitions = emptyList(),
            gpuCapabilities = emptyMap(), capturedPngs = emptyMap(), captureManifest = emptyMap(),
            staticBackgroundMode = mode, staticBackgroundParticipation = participation,
            v1HostMounted = v1Mounted,
            independentLayerReport = r.independentLayerReport(),
            textureSourceReport = r.textureSourceReport(),
        )
    }

    @Test
    fun `E06 evidence records static background state, actual renderer, texture source, pure-3D shot`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val snap = snapshotWith("STATIC_BACKGROUND_DISABLED", "DISABLED_DIAGNOSTIC", false)
        val result = EvidenceZipExporterV2.exportImmutable(context, WaterLabTelemetryRecorder(), snap)
        ZipFile(result.zipFile).use { zip ->
            val entry = zip.getEntry("04_RENDER_GRAPH/static_background_independence.json")!!
            val text = zip.getInputStream(entry).bufferedReader().readText()
            val obj = org.json.JSONObject(text)
            assertEquals("STATIC_BACKGROUND_DISABLED", obj.getString("static_background_mode"))
            assertEquals("DISABLED_DIAGNOSTIC", obj.getString("static_background_participation"))
            assertEquals(false, obj.getBoolean("v1_host_mounted"))
            assertEquals("TAB03_V2_GLES3", obj.getString("actual_renderer"))
            assertEquals("05_TAB03_V2_DEFAULT", obj.getString("independent_3d_output_shot"))
            assertEquals("NOT_SAMPLED", obj.getJSONObject("texture_sources").getString("static_background_image"))

            val cm = org.json.JSONObject(
                zip.getInputStream(zip.getEntry("05_VISUAL_CAPTURE/capture_manifest.json")!!)
                    .bufferedReader().readText())
            assertEquals("05_TAB03_V2_DEFAULT", cm.getString("independent_3d_output_shot"))
            assertTrue("pure-3D shot flag true under diagnostic", cm.getBoolean("independent_3d_output_is_pure_3d"))

            val gates = org.json.JSONObject(
                zip.getInputStream(zip.getEntry("09_ACCEPTANCE/gate_results.json")!!)
                    .bufferedReader().readText())
            assertTrue("separate G12 gate present", gates.has("G12_STATIC_BACKGROUND_INDEPENDENCE"))
        }
    }

    @Test
    fun `E06 startup-guard evidence is NOT flagged as pure-3D output`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val snap = snapshotWith("STATIC_BACKGROUND_AUTO", "STARTUP_PROTECTION_V1", true)
        val result = EvidenceZipExporterV2.exportImmutable(context, WaterLabTelemetryRecorder(), snap)
        ZipFile(result.zipFile).use { zip ->
            val cm = org.json.JSONObject(
                zip.getInputStream(zip.getEntry("05_VISUAL_CAPTURE/capture_manifest.json")!!)
                    .bufferedReader().readText())
            assertFalse("V1 plate present -> not pure 3D",
                cm.getBoolean("independent_3d_output_is_pure_3d"))
            val gates = org.json.JSONObject(
                zip.getInputStream(zip.getEntry("09_ACCEPTANCE/gate_results.json")!!)
                    .bufferedReader().readText())
            assertEquals("NOT_RUN",
                gates.getJSONObject("G12_STATIC_BACKGROUND_INDEPENDENCE").getString("status"))
        }
    }

    @Test
    fun `E00 round identity stays ROUND06 (supplement under frozen goal)`() {
        assertTrue(BuildConfig.ROUND_ID.contains("ROUND06"))
        assertTrue(BuildConfig.GOAL_ID.contains("YUJIAN_GLOBAL_WATER_BACKGROUND_3D_V2_0_GOAL_V1_0"))
    }
}
