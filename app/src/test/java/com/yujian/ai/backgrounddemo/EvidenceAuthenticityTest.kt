package com.yujian.ai.backgrounddemo

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.BuildConfig
import com.yujian.ai.backgrounddemo.model.PerformanceSnapshot
import com.yujian.ai.backgrounddemo.model.SeedMode
import com.yujian.ai.backgrounddemo.model.Tab03Version
import com.yujian.ai.backgrounddemo.model.WaterRenderParameters
import com.yujian.ai.backgrounddemo.model.WaterTabId
import com.yujian.ai.backgrounddemo.scene3d.WaterScene3D
import com.yujian.ai.backgrounddemo.scene3d.gl.WaterGLSurfaceView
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

/**
 * R05-D (B13): Evidence authenticity — no placeholders, no fake PNGs, no hardcoded PASS,
 * actual renderer from GL snapshot, immutable cross-thread snapshot.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class EvidenceAuthenticityTest {

    private fun export(): EvidenceZipExporterV2.Result {
        val context = ApplicationProvider.getApplicationContext<Context>()
        return EvidenceZipExporterV2.export(
            context = context,
            recorder = WaterLabTelemetryRecorder(),
            scene = WaterScene3D(),
            renderer = null, // no GPU runtime: must honestly report NOT_CAPTURED
            profiler = null,
            quality = null,
            activeTab = WaterTabId.TAB03,
            tab03Version = Tab03Version.V2,
            parameters = WaterRenderParameters.defaultsFor(WaterTabId.TAB03),
            seedMode = SeedMode.DETERMINISTIC,
            snapshot = PerformanceSnapshot(),
            manifest = null,
            viewportWidth = 1080,
            viewportHeight = 2400,
            density = 3f,
        )
    }

    private fun ZipFile.text(entry: String): String =
        getEntry(entry)?.let { getInputStream(it).bufferedReader().readText() } ?: ""

    // ---------- EvidenceRuntimeIdentityTest ----------

    @Test
    fun `build identity uses real source sha branch and goal from BuildConfig`() {
        val z = ZipFile(export().zipFile).use { zip ->
            val bi = zip.text("00_BUILD_IDENTITY/build_identity.json")
            val src = zip.text("00_BUILD_IDENTITY/source_commit.json")
            Pair(bi, src)
        }
        assertTrue("goal id real", z.first.contains("YUJIAN_GLOBAL_WATER_BACKGROUND_3D_V2_0_GOAL_V1_0"))
        assertTrue("round id real", z.first.contains("WATER_WORLD_BACKGROUND_3D_V2_ROUND06"))
        val hasGitContext = File("../.git").exists() ||
            !System.getenv("GITHUB_SHA").isNullOrBlank() ||
            !System.getenv("SOURCE_COMMIT_SHA").isNullOrBlank()
        if (hasGitContext) {
            assertTrue("source sha real 40-hex", Regex("\"source_commit_sha\":\\s*\"[0-9a-f]{40}\"").containsMatchIn(z.second))
        } else {
            assertTrue(
                "honest source sha or UNAVAILABLE when built outside git",
                Regex("\"source_commit_sha\":\\s*\"([0-9a-f]{40}|UNAVAILABLE)\"").containsMatchIn(z.second),
            )
        }
        assertFalse("no recorded-at-final-build placeholder", z.second.contains("RECORDED_AT_FINAL_BUILD"))
    }

    @Test
    fun `apk sha is not self-referentially hardcoded`() {
        ZipFile(export().zipFile).use { zip ->
            val txt = zip.text("00_BUILD_IDENTITY/apk_sha256.txt")
            assertTrue("external computation note", txt.contains("COMPUTED_EXTERNALLY"))
            assertFalse("no fake constant", txt.contains("APK_SHA256_IN_BUILD_REPORT"))
        }
    }

    // ---------- EvidenceNoPlaceholderImageTest ----------

    @Test
    fun `no text disguised as PNG and 15 shots enumerated`() {
        ZipFile(export().zipFile).use { zip ->
            val names = zip.entries().toList().map { it.name }
            // Only real PNG magic entries may carry .png extension. With no GPU, there are none.
            assertTrue("no text-only png", names.none { it == "05_VISUAL_CAPTURE/depth.png" })
            // Any .png that does exist must start with the PNG magic number.
            names.filter { it.endsWith(".png") }.forEach { name ->
                val magic = zip.getInputStream(zip.getEntry(name)).use { it.readNBytes(8) }
                assertEquals("PNG magic", listOf(0x89,0x50,0x4E,0x47,0x0D,0x0A,0x1A,0x0A).map { it.toByte() }, magic.toList())
            }
            val cm = zip.text("05_VISUAL_CAPTURE/capture_manifest.json")
            assertTrue("15 standard shots", cm.contains("\"expected_standard_shots\": 15"))
            assertTrue("captured count zero without GPU", cm.contains("\"captured_count\": 0"))
            assertTrue("missing sidecar exists", names.any { it.endsWith(".missing.json") })
        }
    }

    // ---------- EvidenceGateDerivationTest ----------

    @Test
    fun `gates are derived not hardcoded PASS`() {
        ZipFile(export().zipFile).use { zip ->
            val gates = zip.text("09_ACCEPTANCE/gate_results.json")
            assertTrue("gate has status", gates.contains("\"status\""))
            assertTrue("gate has evidence path", gates.contains("\"evidence\""))
            assertTrue("no GPU -> G04 UNAVAILABLE", gates.contains("UNAVAILABLE"))
            assertTrue("device acceptance NOT_RUN", gates.contains("NOT_RUN"))
            assertFalse("no blanket PASS_SOFTWARE", gates.contains("PASS_SOFTWARE"))
            assertFalse("no fixed G01 G03 PASS", gates.contains("\"G01\": \"PASS\""))
        }
    }

    @Test
    fun `test summary has no fixed 47 PASS`() {
        ZipFile(export().zipFile).use { zip ->
            val t = zip.text("07_TESTS/test_summary.json")
            assertFalse("no fabricated 47", t.contains("47 PASS"))
            assertTrue("unknown from in-app", t.contains("NOT_RUN_NO_CI_TEST_REPORT") || t.contains("PASS (from CI test report)"))
        }
    }

    // ---------- EvidenceActualRendererTest (source-level) ----------

    @Test
    fun `actual renderer derived from GL snapshot not selection`() {
        val src = File("src/main/java/com/yujian/ai/backgrounddemo/telemetry/EvidenceZipExporterV2.kt").readText()
        assertTrue("uses diagnostic snapshot", src.contains("renderer?.diagnosticSnapshot()"))
        assertTrue("gates renderer ready on ready_stage", src.contains("diag?.readyStage"))
        assertTrue("selection labeled separately", src.contains("selected_path"))
    }

    @Test
    fun `gpu capabilities come from real glGetString not fixed marker`() {
        val mgr = File("src/main/java/com/yujian/ai/backgrounddemo/scene3d/gl/WaterGpuResourceManager.kt").readText()
        assertTrue("glGetString called", mgr.contains("GLES30.glGetString(what)") && mgr.contains("str(GLES30.GL_VENDOR)"))
        assertTrue("renderer captures on GL thread", File("src/main/java/com/yujian/ai/backgrounddemo/scene3d/gl/WaterScene3DRenderer.kt")
            .readText().contains("res.gpuCapabilities()"))
    }

    // ---------- EvidenceSnapshotThreadSafetyTest (source-level) ----------

    @Test
    fun `UI receives immutable snapshot not mutable scene renderer`() {
        val host = File("src/main/java/com/yujian/ai/backgrounddemo/scene3d/gl/WaterBackground3DHost.kt").readText()
        assertTrue("immutable HostSnapshot", host.contains("data class HostSnapshot"))
        assertTrue("capture on GL thread", host.contains("fun captureSnapshot(): HostSnapshot"))
        // R06-D C10: full immutable evidence snapshot + async capture; old mutable accessors removed.
        assertTrue("full immutable evidence snapshot", host.contains("fun captureEvidenceSnapshot("))
        assertTrue("async GL-thread capture", host.contains("fun captureEvidenceAsync("))
        assertFalse("sceneSnapshot accessor removed", host.contains("fun sceneSnapshot()"))
        val screen = File("src/main/java/com/yujian/ai/backgrounddemo/ui/YujianBackgroundLabScreen.kt").readText()
        assertFalse("Screen no longer reads mutable renderer", screen.contains("host.renderer3d"))
        assertFalse("Screen no longer reads mutable profiler", screen.contains("host.profiler"))
        assertFalse("Screen no longer reads mutable sceneSnapshot", screen.contains("host.sceneSnapshot()"))
        assertTrue("Screen uses immutable export", screen.contains("exportImmutable("))
    }

    @Test
    fun `source files compile into valid JSON for all JSON-named entries`() {
        ZipFile(export().zipFile).use { zip ->
            val jsons = zip.entries().toList().filter { it.name.endsWith(".json") }
            assertTrue("has json entries", jsons.isNotEmpty())
            jsons.forEach { e ->
                val t = zip.getInputStream(e).bufferedReader().readText().trimStart()
                // Honest non-JSON markers (NOT_CAPTURED / UNAVAILABLE) are allowed where data is absent.
                if (t.startsWith("{")) {
                    assertTrue("${e.name} balanced braces", t.count { it == '{' } == t.count { it == '}' })
                } else {
                    assertTrue("${e.name} honest marker", t.startsWith("NOT_CAPTURED") || t.startsWith("UNAVAILABLE"))
                }
            }
        }
    }
}
