package com.yujian.ai.backgrounddemo.scene3d

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.yujian.ai.backgrounddemo.model.StaticBackgroundMode
import com.yujian.ai.backgrounddemo.model.StaticBackgroundParticipation
import com.yujian.ai.backgrounddemo.model.Water3DDebugMode
import com.yujian.ai.backgrounddemo.model.WaterTabId
import com.yujian.ai.backgrounddemo.scene3d.gl.SurfaceOutputImageValidator
import com.yujian.ai.backgrounddemo.scene3d.gl.WaterScene3DRenderer
import com.yujian.ai.backgrounddemo.telemetry.EvidenceCaptureController
import com.yujian.ai.backgrounddemo.telemetry.EvidenceRuntimeSnapshot
import com.yujian.ai.backgrounddemo.telemetry.EvidenceZipExporterV2
import com.yujian.ai.backgrounddemo.telemetry.WaterLabTelemetryRecorder
import com.yujian.ai.backgrounddemo.ui.YujianBackgroundLabViewModel
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipFile
import kotlin.math.abs
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Round06-F (F11..F20):
 * - Production EvidenceCaptureController + 15-shot wiring & camera left/right pose
 * - Strict 6-pass layer truth + VOLUME_LIGHT_ONLY + STATIC_BACKGROUND_DISABLED compare override
 * - Strict G12_STATIC_BACKGROUND_INDEPENDENCE gate & F06 handover docs consistency
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Round06FEvidenceAndG12ClosureTest {

    private fun makeScenePngBytes(w: Int = 64, h: Int = 64): ByteArray {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val fy = y.toFloat() / h
                val fx = x.toFloat() / w
                val r = (20 + 60 * kotlin.math.sin(fx * 14f).toFloat().coerceAtLeast(0f)).toInt()
                val g = (95 + 110 * (1f - fy)).toInt()
                val b = (150 + 80 * (1f - fy)).toInt()
                bmp.setPixel(x, y, Color.argb(255, r, g, b))
            }
        }
        return ByteArrayOutputStream().use {
            bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
            bmp.recycle()
            it.toByteArray()
        }
    }

    private fun makeClearColorPngBytes(w: Int = 64, h: Int = 64): ByteArray {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Color.argb(255, SurfaceOutputImageValidator.CLEAR_R, SurfaceOutputImageValidator.CLEAR_G, SurfaceOutputImageValidator.CLEAR_B)
        for (y in 0 until h) for (x in 0 until w) bmp.setPixel(x, y, c)
        return ByteArrayOutputStream().use {
            bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
            bmp.recycle()
            it.toByteArray()
        }
    }

    private fun all6TrueLayerReport(): Map<String, Any> = mapOf(
        "SURFACE_GEOMETRY" to true,
        "FLOOR_GEOMETRY" to true,
        "CAUSTICS" to true,
        "BUBBLES_3D" to true,
        "VOLUMETRIC_LIGHT" to true,
        "DEPTH_AWARE_COMPOSITE" to true,
        "surface_layer" to true,
        "floor_world_caustics_layer" to true,
        "water_body_scene_fbo" to true,
        "bubbles_3d_layer" to true,
        "volumetric_light_layer" to true,
        "depth_aware_composite" to true,
        "static_plate_sampled" to false,
        "basis" to "executed_pass_list_GL_thread",
    )

    private fun buildSnapshot(
        participation: String = "NONE_V2_EXCLUSIVE",
        mode: String = "STATIC_BACKGROUND_AUTO",
        v1Mounted: Boolean = false,
        readyStage: String = "FIRST_FRAME_OUTPUT_VERIFIED",
        ctxGen: Int = 2,
        diagGen: Int = 2,
        hostId: Long = 8L,
        pngs: Map<String, ByteArray> = emptyMap(),
        manifest: Map<String, Any> = emptyMap(),
        layerReport: Map<String, Any> = all6TrueLayerReport(),
        staticBgSource: String = "NOT_SAMPLED",
    ): EvidenceRuntimeSnapshot {
        val baseDiag = WaterScene3DRenderer(WaterScene3D()).diagnosticSnapshot().copy(
            generation = diagGen,
            firstFrameOutputVerified = readyStage == "FIRST_FRAME_OUTPUT_VERIFIED",
            readyStage = readyStage,
            actualRendererPath = "TAB03_V2_GLES3",
        )
        return EvidenceRuntimeSnapshot(
            contextGeneration = ctxGen,
            surfaceGeneration = 1,
            frameId = 25L,
            timestampNanos = 1234L,
            actualRenderer = "TAB03_V2_GLES3",
            readyStage = readyStage,
            outputEvidenceLevel = "SURFACE_OUTPUT_VERIFIED",
            effectiveParameters = emptyMap(),
            seed = 42L,
            waveSeedPhase = 0f,
            sceneConfig = emptyMap(),
            opticalConfig = emptyMap(),
            cameraMatrices = emptyMap(),
            diagnostic = baseDiag,
            profilerSnapshot = emptyMap(),
            qualityLabel = "Q0",
            qualityTransitions = emptyList(),
            gpuCapabilities = mapOf("gpu_vendor" to "TestGPU"),
            capturedPngs = pngs,
            captureManifest = manifest,
            staticBackgroundMode = mode,
            staticBackgroundParticipation = participation,
            v1HostMounted = v1Mounted,
            independentLayerReport = layerReport,
            textureSourceReport = mapOf("static_background_image" to staticBgSource),
            hostInstanceId = hostId,
        )
    }

    @Test
    fun `F11 Screen onExportV2Evidence wires EvidenceCaptureController 15-shot pipeline on Dispatchers Default`() {
        val screen = File("src/main/java/com/yujian/ai/backgrounddemo/ui/YujianBackgroundLabScreen.kt").readText()
        assertTrue("Screen must construct EvidenceCaptureController", screen.contains("EvidenceCaptureController("))
        assertTrue("Screen must launch on Dispatchers.Default", screen.contains("Dispatchers.Default"))
        assertTrue("Screen must run controller.runAll", screen.contains("controller.runAll("))
        assertTrue("Screen must restore state via coordinator/ViewModel", screen.contains("restoreUserStateAfterCapture"))
        assertTrue("Screen must export via exportImmutable", screen.contains("EvidenceZipExporterV2.exportImmutable("))
        val host = File("src/main/java/com/yujian/ai/backgrounddemo/scene3d/gl/WaterBackground3DHost.kt").readText()
        assertTrue("Host supports GL-thread captureModeShotAsync", host.contains("fun captureModeShotAsync("))
    }

    @Test
    fun `F12 EvidenceCaptureController validates real PNG rejects clear color and guarantees restore on abort`() {
        val goodPng = makeScenePngBytes(48, 48)
        val clearPng = makeClearColorPngBytes(48, 48)
        var restored = false
        val capturer = object : EvidenceCaptureController.FrameCapturer {
            override fun applyMode(spec: EvidenceCaptureController.ShotSpec, onValidFrame: () -> Unit) {
                onValidFrame()
            }
            override fun captureCurrentFrame(spec: EvidenceCaptureController.ShotSpec): ByteArray? = null
            override fun captureCurrentFrameWithMetadata(spec: EvidenceCaptureController.ShotSpec): EvidenceCaptureController.CapturedFrame {
                val meta = EvidenceCaptureController.ShotCaptureMetadata(
                    hostInstanceId = 5L,
                    contextGeneration = 1,
                    surfaceGeneration = 1,
                    frameId = 10L,
                    executedPasses = listOf("SURFACE_GEOMETRY", "DEPTH_AWARE_COMPOSITE"),
                )
                return when (spec.name) {
                    "05_TAB03_V2_DEFAULT" -> EvidenceCaptureController.CapturedFrame(goodPng, meta)
                    "06_TAB03_V2_STATIC" -> EvidenceCaptureController.CapturedFrame(clearPng, meta)
                    else -> EvidenceCaptureController.CapturedFrame(null, meta.copy(failureReason = "GPU_RUNTIME_PENDING"))
                }
            }
            override fun restoreUserState() { restored = true }
            override fun abort() { restored = true }
        }
        val ctrl = EvidenceCaptureController(
            capturer = capturer,
            imageValidator = { spec, png, meta ->
                val rm = meta?.let {
                    SurfaceOutputImageValidator.RenderMetadata(it.hostInstanceId, it.contextGeneration, it.surfaceGeneration, it.frameId, it.executedPasses)
                }
                SurfaceOutputImageValidator.validatePngBytes(png, rm, SurfaceOutputImageValidator.profileForShot(spec.name))
            },
        )
        val results = ctrl.runAll(onValidFrameWait = { _, cb -> cb(true) }, onProgress = { _, _ -> })
        assertTrue("User state must be restored in finally", restored)
        assertEquals(15, results.size)
        val shot5 = results.first { it.spec.name == "05_TAB03_V2_DEFAULT" }
        assertEquals("CAPTURED", shot5.status)
        assertEquals(48, shot5.width)
        assertEquals(48, shot5.height)
        assertEquals(5L, shot5.hostInstanceId)
        val shot6 = results.first { it.spec.name == "06_TAB03_V2_STATIC" }
        assertEquals("INVALID_IMAGE", shot6.status)
        assertFalse("Thread.sleep must stay forbidden", File("src/main/java/com/yujian/ai/backgrounddemo/telemetry/EvidenceCaptureController.kt").readText().contains("Thread.sleep"))
    }

    @Test
    fun `F13 WaterScene3D camera LEFT and RIGHT capture offsets produce measurable parallax despite drift`() {
        val scene = WaterScene3D()
        scene.driftEnabled = true
        scene.captureCameraOffsetX = -1.8f
        scene.updateScene(1.25f, 0.45f)
        val leftView = scene.camera.viewArray().copyOf()

        scene.captureCameraOffsetX = 1.8f
        scene.updateScene(1.25f, 0.45f)
        val rightView = scene.camera.viewArray().copyOf()

        val delta = leftView.indices.maxOf { abs(leftView[it] - rightView[it]) }
        assertTrue("CAMERA_LEFT vs CAMERA_RIGHT must shift view matrix even with driftEnabled=true, delta=$delta", delta > 0.5f)
        scene.resetToDefaults()
        assertEquals(null, scene.captureCameraOffsetX)
    }

    @Test
    fun `F14 renderer strictly isolates 6 passes excludes neutral floor from CAUSTICS and never marks present blit`() {
        val r = WaterScene3DRenderer(WaterScene3D())
        val initial = r.independentLayerReport()
        for (k in listOf("SURFACE_GEOMETRY", "FLOOR_GEOMETRY", "CAUSTICS", "BUBBLES_3D", "VOLUMETRIC_LIGHT", "DEPTH_AWARE_COMPOSITE")) {
            assertEquals("$k must default false before GL draw", false, initial[k])
        }
        val rSrc = File("src/main/java/com/yujian/ai/backgrounddemo/scene3d/gl/WaterScene3DRenderer.kt").readText()
        assertTrue("CAUSTICS requires causticsProgram draw", rSrc.contains("if (floorProgram == causticsProgram"))
        assertTrue("PRESENT_BLIT stays out of water_body_scene_fbo", !rSrc.contains("\"PRESENT_BLIT\" -> true") && rSrc.contains("PRESENT_BLIT"))
    }

    @Test
    fun `F15 VOLUME_LIGHT_ONLY debug mode exists in model renderer and screen`() {
        assertEquals(6, Water3DDebugMode.VOLUME_LIGHT_ONLY.code)
        assertEquals(6, WaterScene3DRenderer.DebugMode.VOLUME_LIGHT_ONLY.code)
        val rSrc = File("src/main/java/com/yujian/ai/backgrounddemo/scene3d/gl/WaterScene3DRenderer.kt").readText()
        assertTrue(rSrc.contains("DebugMode.VOLUME_LIGHT_ONLY"))
        assertTrue("VOLUME_LIGHT_ONLY clears default FB dark without scene blit", rSrc.contains("GLES30.glClearColor(0f, 0f, 0f, 1f)"))
        val screen = File("src/main/java/com/yujian/ai/backgrounddemo/ui/YujianBackgroundLabScreen.kt").readText()
        assertTrue(screen.contains("Water3DDebugMode.VOLUME_LIGHT_ONLY"))
    }

    @Test
    fun `F16 STATIC_BACKGROUND_DISABLED strictly overrides compareOriginalMaster and disables compare toggle`() {
        val vm = YujianBackgroundLabViewModel()
        vm.selectTab(WaterTabId.TAB03)
        vm.toggleCompareOriginalMaster()
        assertTrue(vm.uiState.value.compareOriginalMaster)

        vm.setStaticBackgroundMode(StaticBackgroundMode.STATIC_BACKGROUND_DISABLED)
        val afterDisable = vm.uiState.value
        assertFalse("Diagnostic disable must clear compareOriginalMaster", afterDisable.compareOriginalMaster)
        assertFalse("Diagnostic disable must lock compare toggle", afterDisable.compareMasterAllowed)
        assertFalse("V1 must remain unmounted", afterDisable.v1HostAllowed)
        assertEquals(StaticBackgroundParticipation.DISABLED_DIAGNOSTIC, afterDisable.staticBackgroundParticipation)

        // Attempt to toggle compare while STATIC_BACKGROUND_DISABLED must remain blocked
        vm.toggleCompareOriginalMaster()
        assertFalse(vm.uiState.value.compareOriginalMaster)
        assertFalse(vm.uiState.value.v1HostAllowed)
    }

    @Test
    fun `F17 G12 returns NOT_RUN when pure-3D screenshot is absent or startup guard is active`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val noShotSnap = buildSnapshot(participation = "NONE_V2_EXCLUSIVE", v1Mounted = false, pngs = emptyMap())
        val r1 = EvidenceZipExporterV2.exportImmutable(context, WaterLabTelemetryRecorder(), noShotSnap)
        ZipFile(r1.zipFile).use { zip ->
            val gates = JSONObject(zip.getInputStream(zip.getEntry("09_ACCEPTANCE/gate_results.json")!!).bufferedReader().readText())
            assertEquals("NOT_RUN", gates.getJSONObject("G12_STATIC_BACKGROUND_INDEPENDENCE").getString("status"))
        }

        val startupSnap = buildSnapshot(participation = "STARTUP_PROTECTION_V1", v1Mounted = true, pngs = mapOf("05_TAB03_V2_DEFAULT" to makeScenePngBytes()))
        val r2 = EvidenceZipExporterV2.exportImmutable(context, WaterLabTelemetryRecorder(), startupSnap)
        ZipFile(r2.zipFile).use { zip ->
            val gates = JSONObject(zip.getInputStream(zip.getEntry("09_ACCEPTANCE/gate_results.json")!!).bufferedReader().readText())
            assertEquals("NOT_RUN", gates.getJSONObject("G12_STATIC_BACKGROUND_INDEPENDENCE").getString("status"))
        }
    }

    @Test
    fun `F18 G12 returns FAILED on v1 mounted identity mismatch static plate or clear-color PNG`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val validPng = makeScenePngBytes()
        val clearPng = makeClearColorPngBytes()

        val cases = listOf(
            buildSnapshot(participation = "NONE_V2_EXCLUSIVE", v1Mounted = true, pngs = mapOf("05_TAB03_V2_DEFAULT" to validPng)),
            buildSnapshot(ctxGen = 3, diagGen = 2, pngs = mapOf("05_TAB03_V2_DEFAULT" to validPng)),
            buildSnapshot(staticBgSource = "STATIC_MASTER_SAMPLED", pngs = mapOf("05_TAB03_V2_DEFAULT" to validPng)),
            buildSnapshot(pngs = mapOf("05_TAB03_V2_DEFAULT" to clearPng)),
        )
        cases.forEachIndexed { idx, snap ->
            val res = EvidenceZipExporterV2.exportImmutable(context, WaterLabTelemetryRecorder(), snap)
            ZipFile(res.zipFile).use { zip ->
                val gates = JSONObject(zip.getInputStream(zip.getEntry("09_ACCEPTANCE/gate_results.json")!!).bufferedReader().readText())
                assertEquals("Case $idx must yield FAILED", "FAILED", gates.getJSONObject("G12_STATIC_BACKGROUND_INDEPENDENCE").getString("status"))
            }
        }
    }

    @Test
    fun `F19 G12 returns PENDING_REVIEW when technically verified and PASS only with device visual approval`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val validPng = makeScenePngBytes()

        val pendingSnap = buildSnapshot(
            participation = "NONE_V2_EXCLUSIVE",
            v1Mounted = false,
            pngs = mapOf("05_TAB03_V2_DEFAULT" to validPng),
            manifest = mapOf(
                "shots" to listOf(mapOf("name" to "05_TAB03_V2_DEFAULT", "status" to "CAPTURED", "context_generation" to 2, "host_instance_id" to 8L)),
            ),
        )
        val pendingZip = EvidenceZipExporterV2.exportImmutable(context, WaterLabTelemetryRecorder(), pendingSnap)
        ZipFile(pendingZip.zipFile).use { zip ->
            val gates = JSONObject(zip.getInputStream(zip.getEntry("09_ACCEPTANCE/gate_results.json")!!).bufferedReader().readText())
            assertEquals("PENDING_REVIEW", gates.getJSONObject("G12_STATIC_BACKGROUND_INDEPENDENCE").getString("status"))
        }

        // Setting g12_device_visual_approved=true MUST NOT yield PASS if a technical check fails
        val brokenWithApproval = pendingSnap.copy(
            v1HostMounted = true,
            captureManifest = pendingSnap.captureManifest + ("g12_device_visual_approved" to true),
        )
        val brokenZip = EvidenceZipExporterV2.exportImmutable(context, WaterLabTelemetryRecorder(), brokenWithApproval)
        ZipFile(brokenZip.zipFile).use { zip ->
            val gates = JSONObject(zip.getInputStream(zip.getEntry("09_ACCEPTANCE/gate_results.json")!!).bufferedReader().readText())
            assertNotEquals("PASS", gates.getJSONObject("G12_STATIC_BACKGROUND_INDEPENDENCE").getString("status"))
        }

        // All 7 checks + explicit device visual review -> PASS
        val approvedSnap = pendingSnap.copy(
            captureManifest = pendingSnap.captureManifest + ("g12_device_visual_approved" to true),
        )
        val approvedZip = EvidenceZipExporterV2.exportImmutable(context, WaterLabTelemetryRecorder(), approvedSnap)
        ZipFile(approvedZip.zipFile).use { zip ->
            val gates = JSONObject(zip.getInputStream(zip.getEntry("09_ACCEPTANCE/gate_results.json")!!).bufferedReader().readText())
            assertEquals("PASS", gates.getJSONObject("G12_STATIC_BACKGROUND_INDEPENDENCE").getString("status"))
        }
    }

    @Test
    fun `F20 F06 handover docs preserve R06-A-to-E history set CI and APK pending user submission and match test count`() {
        val docsDir = File("../docs/scene3d/round06").let { if (it.exists()) it else File("docs/scene3d/round06") }
        val finalHandover = File(docsDir, "R06_FINAL_HANDOVER.md").readText()
        val finalGatesJson = JSONObject(File(docsDir, "R06_FINAL_GATE_RESULTS.json").readText())
        val r06fHandover = File(docsDir, "R06_F_LOCAL_HANDOVER.md").readText()

        assertTrue(finalHandover.contains("R06-A") && finalHandover.contains("R06-E"))
        assertTrue(finalHandover.contains("PENDING_USER_SUBMISSION"))
        assertTrue(finalHandover.contains("PENDING_USER_CI_ARTIFACT"))
        assertTrue(finalHandover.contains("ROUND06_F_LOCAL_CODE_READY_FOR_USER_SUBMISSION"))

        assertEquals("ROUND06_F_LOCAL_CODE_READY_FOR_USER_SUBMISSION", finalGatesJson.getString("state"))
        val fIdentity = finalGatesJson.getJSONObject("round06_f_current_status")
        assertEquals("PENDING_USER_SUBMISSION", fIdentity.getString("ci_status"))
        assertEquals("PENDING_USER_CI_ARTIFACT", fIdentity.getString("apk_status"))
        assertEquals(184, finalGatesJson.getJSONObject("software_test_totals").getInt("unit_tests"))

        assertTrue(r06fHandover.contains("ROUND06_F_LOCAL_CODE_READY_FOR_USER_SUBMISSION"))
        assertTrue(r06fHandover.contains("PENDING_USER_SUBMISSION"))
        assertTrue(r06fHandover.contains("PENDING_USER_CI_ARTIFACT"))
        assertTrue(r06fHandover.contains("184"))
    }
}
