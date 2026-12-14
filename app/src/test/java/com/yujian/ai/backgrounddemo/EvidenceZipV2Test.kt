package com.yujian.ai.backgrounddemo

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.yujian.ai.backgrounddemo.model.PerformanceSnapshot
import com.yujian.ai.backgrounddemo.model.SeedMode
import com.yujian.ai.backgrounddemo.model.Tab03Version
import com.yujian.ai.backgrounddemo.model.WaterRenderParameters
import com.yujian.ai.backgrounddemo.model.WaterTabId
import com.yujian.ai.backgrounddemo.scene3d.WaterScene3D
import com.yujian.ai.backgrounddemo.telemetry.EvidenceZipExporterV2
import com.yujian.ai.backgrounddemo.telemetry.WaterLabTelemetryRecorder
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.zip.ZipFile

/** Round04: V2 Evidence ZIP structure, UNAVAILABLE honesty markers, no fabricated GPU shots. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class EvidenceZipV2Test {

    @Test
    fun `v2 evidence zip contains all nine sections with honest unavailable markers`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val recorder = WaterLabTelemetryRecorder()
        val scene = WaterScene3D()
        val result = EvidenceZipExporterV2.export(
            context = context,
            recorder = recorder,
            scene = scene,
            renderer = null,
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
        assertTrue(result.zipFile.exists())
        assertTrue(result.entryCount >= 40)
        ZipFile(result.zipFile).use { zip ->
            val names = zip.entries().toList().map { it.name }
            for (section in listOf("00_", "01_", "02_", "03_", "04_", "05_", "06_", "07_", "08_", "09_")) {
                assertTrue("missing section $section", names.any { it.startsWith(section) })
            }
            val gpu = zip.getEntry("02_DEVICE/gpu_capabilities.json")
            val gpuText = zip.getInputStream(gpu).bufferedReader().readText()
            assertTrue("GPU must be marked NOT_CAPTURED", gpuText.contains("NOT_CAPTURED"))
            val depthShot = zip.getEntry("05_VISUAL_CAPTURE/depth.png")
            val shotText = zip.getInputStream(depthShot).bufferedReader().readText()
            assertTrue("GPU shots must not be fabricated", shotText.contains("NOT_CAPTURED"))
        }
    }
}
