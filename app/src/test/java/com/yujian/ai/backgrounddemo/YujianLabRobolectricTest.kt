package com.yujian.ai.backgrounddemo

import android.content.Context
import android.os.Build
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.MainActivity
import com.yujian.ai.backgrounddemo.assets.GlobalWaterAssetRepository
import com.yujian.ai.backgrounddemo.assets.GlobalWaterSceneManifest
import com.yujian.ai.backgrounddemo.model.DegradationLevel
import com.yujian.ai.backgrounddemo.model.PerformanceSnapshot
import com.yujian.ai.backgrounddemo.model.SeedMode
import com.yujian.ai.backgrounddemo.model.WaterRenderParameters
import com.yujian.ai.backgrounddemo.model.WaterRenderPath
import com.yujian.ai.backgrounddemo.model.WaterTabId
import com.yujian.ai.backgrounddemo.renderer.GlobalWaterShaderAssets
import com.yujian.ai.backgrounddemo.telemetry.EvidenceZipExporter
import com.yujian.ai.backgrounddemo.telemetry.WaterLabTelemetryRecorder
import java.util.zip.ZipFile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp")
class YujianLabRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun `verified master clean plate and masks load with matching SHA256`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val assets = GlobalWaterAssetRepository.load(
            context = context,
            viewportWidthPx = 1080,
            viewportHeightPx = 2400,
            includeMasks = true,
            includeMasterCompare = true,
        )
        assertTrue("Master SHA256/dimensions must verify", assets.masterIdentityVerified)
        assertTrue("Clean plate SHA256 must verify", assets.cleanPlateVerified)
        assertNotNull(assets.sunlightMaskBitmap)
        assertNotNull(assets.causticsMaskBitmap)
        assertNotNull(assets.masterCompareBitmap)
        assertEquals(
            GlobalWaterSceneManifest.EXPECTED_MASTER_SHA256,
            assets.manifest.masterAsset.sha256,
        )
    }

    @Test
    fun `agsl shaders have valid entrypoints and required uniforms`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tab02 = context.assets.open(GlobalWaterShaderAssets.TAB02_SHADER_ASSET)
            .bufferedReader().use { it.readText() }
        val tab03 = context.assets.open(GlobalWaterShaderAssets.TAB03_SHADER_ASSET)
            .bufferedReader().use { it.readText() }

        listOf(tab02, tab03).forEach { src ->
            assertTrue(src.contains("half4 main(float2 fragCoord)"))
            assertTrue(src.contains("uniform shader inputImage;"))
            assertTrue(src.contains("uniform shader sunlightMask;"))
            assertTrue(src.contains("uniform shader causticsMask;"))
            assertTrue(src.contains("uniform float2 surfaceSize;"))
            assertTrue(src.contains("uniform float elapsedSeconds;"))
        }
        assertTrue(tab03.contains("uniform float4 heroBubble0;"))
        assertTrue(tab03.contains("uniform float resolutionScale;"))
    }

    @Test
    fun `evidence zip export generates valid readable archive with all 8 entries`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val recorder = WaterLabTelemetryRecorder()
        val result = EvidenceZipExporter.export(
            context = context,
            recorder = recorder,
            activeTab = WaterTabId.TAB02,
            parameters = WaterRenderParameters.defaultsFor(WaterTabId.TAB02),
            seedMode = SeedMode.DETERMINISTIC,
            compareMasterOnly = false,
            snapshot = PerformanceSnapshot(
                fps = 60f,
                p50FrameTimeMs = 8.2f,
                p95FrameTimeMs = 13.4f,
                renderPath = WaterRenderPath.TAB02_API33_AGSL_2_5D,
                shaderVariant = "AGSL_TAB02_2_5D",
                degradationLevel = DegradationLevel.NONE,
            ),
            manifest = null,
            masterIdentityVerified = true,
            cleanPlateVerified = true,
            viewportWidth = 1080,
            viewportHeight = 2400,
            density = 3f,
        )
        assertTrue(result.zipFile.exists())
        assertTrue(result.byteSize > 200L)
        ZipFile(result.zipFile).use { zip ->
            val names = zip.entries().toList().map { it.name }.toSet()
            assertEquals(
                setOf(
                    "events.jsonl",
                    "performance_stats.csv",
                    "build_manifest.json",
                    "asset_sha256_manifest.json",
                    "shader_config.json",
                    "test_results_summary.json",
                    "error_log.txt",
                    "current_parameters.json",
                ),
                names,
            )
        }
    }

    @Test
    fun `three tabs controls compare toggle and diagnostics panel work end to end`() {
        composeRule.mainClock.autoAdvance = false
        composeRule.mainClock.advanceTimeByFrame()

        // Pause motion so Compose UI interactions run deterministically
        composeRule.onNodeWithTag("play_pause_button").assertIsDisplayed().performClick()
        composeRule.mainClock.advanceTimeByFrame()

        composeRule.onNodeWithTag("tab_01_button").assertIsDisplayed().performClick()
        composeRule.mainClock.advanceTimeByFrame()

        composeRule.onNodeWithTag("tab_02_button").assertIsDisplayed().performClick()
        composeRule.mainClock.advanceTimeByFrame()

        composeRule.onNodeWithTag("tab_03_button").assertIsDisplayed().performClick()
        composeRule.mainClock.advanceTimeByFrame()

        // Tab03 defaults to the V2 production path (R05-B12); switch explicitly to V1 to walk the
        // shared legacy control chain (V1 remains an explicit comparison option per the contract).
        composeRule.onNodeWithTag("tab03_ver_V1").assertIsDisplayed().performClick()
        composeRule.mainClock.advanceTimeByFrame()

        composeRule.onNodeWithTag("compare_master_toggle").assertIsDisplayed().performClick()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithTag("compare_master_toggle").performClick()
        composeRule.mainClock.advanceTimeByFrame()

        composeRule.onNodeWithTag("bubbles_switch").assertIsDisplayed().performClick()
        composeRule.mainClock.advanceTimeByFrame()

        composeRule.onNodeWithTag("mode_diagnostics_chip").assertIsDisplayed().performClick()
        composeRule.mainClock.advanceTimeBy(350L)

        composeRule.onNodeWithTag("export_evidence_button").assertIsDisplayed()
        composeRule.onNodeWithTag("hud_visibility_toggle").assertIsDisplayed().performClick()
        composeRule.mainClock.advanceTimeBy(350L)
        composeRule.onNodeWithTag("expand_hud_pill").assertIsDisplayed().performClick()
        composeRule.mainClock.advanceTimeBy(350L)

        composeRule.onNodeWithTag("reset_button").assertIsDisplayed().performClick()
        composeRule.mainClock.advanceTimeByFrame()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.P], qualifiers = "w412dp-h915dp") // API 28: validates API 24-32 non-AGSL fallback path
class Api28FallbackRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun `api 28 renders safely across all three tabs without AGSL crash`() {
        composeRule.mainClock.autoAdvance = false
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithTag("play_pause_button").performClick()
        composeRule.mainClock.advanceTimeByFrame()

        composeRule.onNodeWithTag("tab_01_button").performClick()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithTag("tab_02_button").performClick()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithTag("tab_03_button").performClick()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithTag("play_pause_button").assertIsDisplayed()
    }
}
