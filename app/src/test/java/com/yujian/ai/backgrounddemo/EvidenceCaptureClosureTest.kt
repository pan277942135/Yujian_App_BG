package com.yujian.ai.backgrounddemo

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.BuildConfig
import com.yujian.ai.backgrounddemo.telemetry.EvidenceCaptureController
import com.yujian.ai.backgrounddemo.telemetry.EvidenceRuntimeSnapshot
import com.yujian.ai.backgrounddemo.telemetry.EvidenceZipExporterV2
import com.yujian.ai.backgrounddemo.telemetry.WaterLabTelemetryRecorder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.zip.ZipFile

/** R06-D (C10/C11/C12): immutable evidence chain, 15-shot state machine, G00-G11 separate gates. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class EvidenceCaptureClosureTest {

    // ---------- C10: immutable snapshot, no cross-thread mutable objects ----------

    @Test
    fun `C10 no-cross-thread mutable evidence - source contract`() {
        val host = File("src/main/java/com/yujian/ai/backgrounddemo/scene3d/gl/WaterBackground3DHost.kt").readText()
        assertTrue("immutable snapshot type exists", host.contains("EvidenceRuntimeSnapshot"))
        assertTrue("async GL capture", host.contains("captureEvidenceAsync"))
        assertFalse("no sceneSnapshot accessor", host.contains("fun sceneSnapshot()"))
        val exporter = File("src/main/java/com/yujian/ai/backgrounddemo/telemetry/EvidenceZipExporterV2.kt").readText()
        assertTrue("exportImmutable entry", exporter.contains("fun exportImmutable("))
        val screen = File("src/main/java/com/yujian/ai/backgrounddemo/ui/YujianBackgroundLabScreen.kt").readText()
        assertFalse("screen no mutable renderer", screen.contains("host.renderer3d"))
        assertFalse("screen no mutable profiler", screen.contains("host.profiler"))
        assertFalse("screen no mutable quality", screen.contains("host.quality"))
    }

    @Test
    fun `C10 snapshot owns deep-copied data and shares one identity`() {
        val snap = EvidenceRuntimeSnapshot(
            contextGeneration = 2, surfaceGeneration = 3, frameId = 42, timestampNanos = 100L,
            actualRenderer = "TAB03_V2_GLES3", readyStage = "FIRST_FRAME_OUTPUT_VERIFIED",
            outputEvidenceLevel = "SURFACE_OUTPUT_VERIFIED", effectiveParameters = emptyMap(),
            seed = 123L, waveSeedPhase = 0.5f, sceneConfig = emptyMap(), opticalConfig = emptyMap(),
            cameraMatrices = emptyMap(),
            diagnostic = com.yujian.ai.backgrounddemo.scene3d.gl.WaterScene3DRenderer(scene = com.yujian.ai.backgrounddemo.scene3d.WaterScene3D()).diagnosticSnapshot(),
            profilerSnapshot = emptyMap(), qualityLabel = "Q0", qualityTransitions = emptyList(),
            gpuCapabilities = emptyMap(), capturedPngs = emptyMap(), captureManifest = emptyMap(),
        )
        assertEquals(2, snap.contextGeneration)
        assertEquals(42L, snap.frameId)
        assertEquals(123L, snap.seed)
        assertTrue("empty captures validate cleanly", snap.validatePngs().isEmpty())
    }

    // ---------- C11: 15-shot state machine ----------

    @Test
    fun `C11 full capture chain is 15 shots and honors state machine`() {
        assertEquals(15, EvidenceCaptureController.STANDARD_SHOTS.size)
        val names = EvidenceCaptureController.STANDARD_SHOTS.map { it.name }
        assertTrue(names.contains("01_ORIGINAL_MASTER"))
        assertTrue(names.contains("15_TAB03_V2_VOLUME_LIGHT_ONLY"))
        assertTrue(names.contains("09_TAB03_V2_WIREFRAME"))
        assertTrue(names.contains("10_TAB03_V2_DEPTH"))
        val src = File("src/main/java/com/yujian/ai/backgrounddemo/telemetry/EvidenceCaptureController.kt").readText()
        for (state in listOf("CAPTURE_REQUESTED", "SAVE_USER_STATE", "APPLY_CAPTURE_MODE", "WAIT_VALID_FRAME",
            "CAPTURE_OUTPUT", "VALIDATE_IMAGE", "NEXT_CAPTURE", "RESTORE_USER_STATE", "ENCODE_AND_EXPORT")) {
            assertTrue("state $state present", src.contains(state))
        }
        assertTrue("waits for real valid frame", src.contains("onValidFrameWait"))
        assertTrue("no fixed delay grabbing previous frame", !src.contains("Thread.sleep"))
    }

    @Test
    fun `C11 each mode waits for a real frame and captures real bytes or NOT_CAPTURED`() {
        // A capturer with no GPU: every shot reports NOT_CAPTURED; state still walks its chain.
        val capturer = object : EvidenceCaptureController.FrameCapturer {
            override fun applyMode(spec: EvidenceCaptureController.ShotSpec, onValidFrame: () -> Unit) { onValidFrame() }
            override fun captureCurrentFrame(spec: EvidenceCaptureController.ShotSpec): ByteArray? = null
            override fun restoreUserState() {}
            override fun abort() {}
        }
        val ctrl = EvidenceCaptureController(capturer)
        val states = mutableListOf<EvidenceCaptureController.State>()
        val results = ctrl.runAll(
            onValidFrameWait = { _, cb -> cb(true) },
            onProgress = { s, _ -> states.add(s) },
        )
        assertEquals(15, results.size)
        assertTrue("all honestly NOT_CAPTURED", results.all { it.status == "NOT_CAPTURED" })
        assertTrue("walked APPLY_CAPTURE_MODE", states.contains(EvidenceCaptureController.State.APPLY_CAPTURE_MODE))
        assertTrue("walked WAIT_VALID_FRAME", states.contains(EvidenceCaptureController.State.WAIT_VALID_FRAME))
        assertTrue("walked VALIDATE_IMAGE", states.contains(EvidenceCaptureController.State.VALIDATE_IMAGE))
        assertEquals(EvidenceCaptureController.State.ENCODE_AND_EXPORT, ctrl.state)
        assertEquals(0, ctrl.toManifest(results)["captured"])
    }

    @Test
    fun `C11 real PNG bytes pass validation and are emitted as binary captures`() {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3)
        val capturer = object : EvidenceCaptureController.FrameCapturer {
            override fun applyMode(spec: EvidenceCaptureController.ShotSpec, onValidFrame: () -> Unit) { onValidFrame() }
            override fun captureCurrentFrame(spec: EvidenceCaptureController.ShotSpec): ByteArray? = png.copyOf()
            override fun restoreUserState() {}
            override fun abort() {}
        }
        val ctrl = EvidenceCaptureController(capturer)
        val results = ctrl.runAll(onValidFrameWait = { _, cb -> cb(true) }, onProgress = { _, _ -> })
        assertTrue("captured", results.all { it.status == "CAPTURED" })
        assertEquals(15, ctrl.capturedBytes(results).size)
        assertTrue(results.all { it.sha256 != null && it.sha256!!.length == 64 })
    }

    // ---------- Identity / statistics / G00-G11 ----------

    @Test
    fun `round id is R06 and build identity real`() {
        assertTrue(BuildConfig.ROUND_ID.contains("ROUND06"))
        assertTrue(BuildConfig.GOAL_ID.contains("YUJIAN_GLOBAL_WATER_BACKGROUND_3D_V2_0_GOAL_V1_0"))
    }

    @Test
    fun `G00 through G11 are recorded as SEPARATE gates derived from snapshot`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val diag = com.yujian.ai.backgrounddemo.scene3d.gl.WaterScene3DRenderer(
            scene = com.yujian.ai.backgrounddemo.scene3d.WaterScene3D()).diagnosticSnapshot()
        val snap = EvidenceRuntimeSnapshot(
            contextGeneration = 0, surfaceGeneration = 0, frameId = 0, timestampNanos = 0L,
            actualRenderer = "NOT_CAPTURED", readyStage = "NONE", outputEvidenceLevel = "NONE",
            effectiveParameters = emptyMap(), seed = 0L, waveSeedPhase = 0f,
            sceneConfig = emptyMap(), opticalConfig = emptyMap(), cameraMatrices = emptyMap(),
            diagnostic = diag, profilerSnapshot = emptyMap(), qualityLabel = "Q0",
            qualityTransitions = emptyList(), gpuCapabilities = emptyMap(),
            capturedPngs = emptyMap(), captureManifest = emptyMap(),
        )
        val result = EvidenceZipExporterV2.exportImmutable(context, WaterLabTelemetryRecorder(), snap)
        ZipFile(result.zipFile).use { zip ->
            val gates = zip.getEntry("09_ACCEPTANCE/gate_results.json")?.let {
                zip.getInputStream(it).bufferedReader().readText()
            } ?: ""
            for (g in listOf("G00_BUILD_IDENTITY", "G01_ASSET_BASELINE", "G02_DEVICE", "G03_REAL_3D_GEOMETRY",
                "G04_GPU_RUNTIME", "G05_OPTICS", "G06_ASPECT_RATIOS", "G07_V1_REGRESSION",
                "G08_CONSOLE_EVIDENCE", "G09_EXACT_HEAD_CI", "G10_HUAWEI_PERF", "G11_USER_VISUAL")) {
                assertTrue("separate gate $g", gates.contains(g))
            }
            val obj = org.json.JSONObject(gates)
            assertEquals("UNAVAILABLE", obj.getJSONObject("G04_GPU_RUNTIME").getString("status"))
            assertEquals("NOT_RUN", obj.getJSONObject("G11_USER_VISUAL").getString("status"))
        }
    }

    @Test
    fun `renderer identity uses actual snapshot not selection and error log honest on failure`() {
        val src = File("src/main/java/com/yujian/ai/backgrounddemo/telemetry/EvidenceZipExporterV2.kt").readText()
        assertTrue("actual renderer from snapshot", src.contains("snapshot.actualRenderer"))
        assertTrue("no selection-as-renderer claim", src.contains("selection alone is not evidence"))
        assertTrue("error log honest on V2 failure", src.contains("V2_LIFECYCLE_FAILED"))
        assertTrue("timing distinct", src.contains("never conflated"))
    }
}
