package com.yujian.ai.backgrounddemo.scene3d

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.yujian.ai.backgrounddemo.model.EffectiveRenderer
import com.yujian.ai.backgrounddemo.model.StaticBackgroundMode
import com.yujian.ai.backgrounddemo.model.StaticBackgroundParticipation
import com.yujian.ai.backgrounddemo.model.Tab03Version
import com.yujian.ai.backgrounddemo.model.WaterTabId
import com.yujian.ai.backgrounddemo.scene3d.gl.SurfaceOutputImageValidator
import com.yujian.ai.backgrounddemo.scene3d.gl.V2FirstFrameState
import com.yujian.ai.backgrounddemo.scene3d.gl.V2LifecycleEvent
import com.yujian.ai.backgrounddemo.scene3d.gl.V2ReadyEvent
import com.yujian.ai.backgrounddemo.scene3d.gl.WaterGLSurfaceView
import com.yujian.ai.backgrounddemo.scene3d.gl.WaterScene3DRenderer
import com.yujian.ai.backgrounddemo.ui.YujianBackgroundLabViewModel
import java.io.ByteArrayOutputStream
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Round06-F (F01..F10):
 * - First-frame 8-state machine & delayed V1 unmount
 * - Real SurfaceOutputImageValidator (anti-black/transparent/uniform/clear-color)
 * - Host single RELEASED lifecycle, stale-host rejection, retry token, 30x rapid tab switch
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Round06FFirstFrameAndLifecycleTest {

    private fun solidBitmap(w: Int, h: Int, argb: Int): Bitmap {
        val px = IntArray(w * h) { argb }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun variedWaterSceneBitmap(w: Int = 64, h: Int = 64): Bitmap {
        val px = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val fy = y.toFloat() / h
                val fx = x.toFloat() / w
                val caustic = kotlin.math.sin(fx * 18.0 + fy * 12.0).toFloat() * 0.5f + 0.5f
                val r = (18 + 90 * caustic * (1f - fy) + (if (fx > 0.72f && fy < 0.25f) 110f else 0f)).toInt().coerceIn(0, 255)
                val g = (110 + 95 * (1f - fy) + 35 * caustic).toInt().coerceIn(0, 255)
                val b = (155 + 75 * (1f - fy)).toInt().coerceIn(0, 255)
                px[y * w + x] = Color.argb(255, r, g, b)
            }
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun bitmapToPng(bmp: Bitmap): ByteArray = ByteArrayOutputStream().use { baos ->
        bmp.compress(Bitmap.CompressFormat.PNG, 100, baos)
        baos.toByteArray()
    }

    @Test
    fun `F01 FIRST_FRAME_SUBMITTED does not promote V2 or unmount V1`() {
        val hostSrc = File("src/main/java/com/yujian/ai/backgrounddemo/scene3d/gl/WaterBackground3DHost.kt").readText()
        val submitIdx = hostSrc.indexOf("V2LifecycleEvent.FIRST_FRAME_SUBMITTED")
        val verifiedIdx = hostSrc.indexOf("V2LifecycleEvent.OUTPUT_VERIFIED")
        assertTrue(submitIdx > 0 && verifiedIdx > submitIdx)

        val vm = YujianBackgroundLabViewModel()
        vm.selectTab(WaterTabId.TAB03)
        vm.onV2LifecycleEvent(V2ReadyEvent(V2LifecycleEvent.INITIALIZING, 10L, 1, 1, 1, 1L, "init", V2FirstFrameState.RESOURCES_INITIALIZING))
        vm.onV2LifecycleEvent(V2ReadyEvent(V2LifecycleEvent.RESOURCES_READY, 10L, 1, 1, 2, 2L, "res", V2FirstFrameState.RESOURCES_READY))
        vm.onV2LifecycleEvent(V2ReadyEvent(V2LifecycleEvent.FIRST_FRAME_SUBMITTED, 10L, 1, 1, 3, 3L, "submit", V2FirstFrameState.FIRST_FRAME_SUBMITTED))

        val st = vm.uiState.value
        assertEquals(V2FirstFrameState.FIRST_FRAME_SUBMITTED, st.v2FirstFrameState)
        assertFalse("onReady / verified must remain false on submit", st.v2OutputVerified)
        assertFalse("v2Ready must remain false on submit", st.v2Ready)
        assertEquals(EffectiveRenderer.TAB03_V2_INITIALIZING, st.actualRenderer)
        assertTrue("V1 startup guard stays mounted on submit", st.v1HostAllowed)
        assertEquals(StaticBackgroundParticipation.STARTUP_PROTECTION_V1, st.staticBackgroundParticipation)
    }

    @Test
    fun `F02 SURFACE_OUTPUT_VERIFYING still holds V1 startup protection before verification passes`() {
        val vm = YujianBackgroundLabViewModel()
        vm.selectTab(WaterTabId.TAB03)
        vm.onV2LifecycleEvent(V2ReadyEvent(V2LifecycleEvent.INITIALIZING, 11L, 1, 1, 1, 1L, "init"))
        vm.onV2LifecycleEvent(
            V2ReadyEvent(
                event = V2LifecycleEvent.FIRST_FRAME_SUBMITTED,
                hostInstanceId = 11L,
                contextGeneration = 1,
                surfaceGeneration = 1,
                sequence = 2,
                timestampNanos = 2L,
                reason = "verifying pixelcopy",
                firstFrameState = V2FirstFrameState.SURFACE_OUTPUT_VERIFYING,
            ),
        )

        val st = vm.uiState.value
        assertEquals(V2FirstFrameState.SURFACE_OUTPUT_VERIFYING, st.v2FirstFrameState)
        assertEquals("SURFACE_OUTPUT_VERIFYING", st.v2LifecycleStage)
        assertFalse(st.v2OutputVerified)
        assertTrue(st.v1HostAllowed)
        assertEquals(EffectiveRenderer.TAB03_V2_INITIALIZING, st.actualRenderer)
    }

    @Test
    fun `F03 only SURFACE_OUTPUT_VERIFIED promotes TAB03_V2_ACTIVE and unmounts V1`() {
        val vm = YujianBackgroundLabViewModel()
        vm.selectTab(WaterTabId.TAB03)
        vm.onV2LifecycleEvent(V2ReadyEvent(V2LifecycleEvent.INITIALIZING, 12L, 1, 1, 1, 1L, "init"))
        vm.onV2LifecycleEvent(V2ReadyEvent(V2LifecycleEvent.OUTPUT_VERIFIED, 12L, 1, 1, 2, 2L, "verified", V2FirstFrameState.SURFACE_OUTPUT_VERIFIED))

        val st = vm.uiState.value
        assertEquals(V2FirstFrameState.SURFACE_OUTPUT_VERIFIED, st.v2FirstFrameState)
        assertTrue(st.v2OutputVerified)
        assertTrue(st.v2Ready)
        assertEquals(EffectiveRenderer.TAB03_V2_ACTIVE, st.actualRenderer)
        assertFalse("V1 must unmount once V2 surface output verified", st.v1HostAllowed)
        assertEquals(StaticBackgroundParticipation.NONE_V2_EXCLUSIVE, st.staticBackgroundParticipation)
    }

    @Test
    fun `F04 verification failure moves to FAILED fallback with V1 backup and explicit retry resets`() {
        val vm = YujianBackgroundLabViewModel()
        vm.selectTab(WaterTabId.TAB03)
        vm.onV2LifecycleEvent(V2ReadyEvent(V2LifecycleEvent.INITIALIZING, 13L, 1, 1, 1, 1L, "init"))
        vm.onV2LifecycleEvent(
            V2ReadyEvent(
                V2LifecycleEvent.FAILED,
                13L,
                1,
                1,
                2,
                2L,
                "SURFACE_OUTPUT_REJECTED: CLEAR_COLOR_DOMINATED_SURFACE",
                V2FirstFrameState.FAILED,
            ),
        )

        val failed = vm.uiState.value
        assertEquals(V2FirstFrameState.FAILED, failed.v2FirstFrameState)
        assertEquals(EffectiveRenderer.TAB03_V2_FALLBACK, failed.actualRenderer)
        assertTrue("V1 stays mounted as fallback", failed.v1HostAllowed)
        assertEquals(StaticBackgroundParticipation.COMPAT_FALLBACK_V1, failed.staticBackgroundParticipation)
        assertFalse(failed.v2OutputVerified)

        val tokenBefore = failed.v2RetryToken
        vm.retryV2()
        val retried = vm.uiState.value
        assertEquals(tokenBefore + 1, retried.v2RetryToken)
        assertEquals(V2FirstFrameState.NONE, retried.v2FirstFrameState)
        assertEquals(EffectiveRenderer.TAB03_V2_INITIALIZING, retried.actualRenderer)
        assertTrue("old host retired on retry", 13L in retried.retiredV2HostIds)
    }

    @Test
    fun `F05 image validator rejects black transparent uniform solid and clear-color-only frames`() {
        val liveMeta = SurfaceOutputImageValidator.RenderMetadata(
            hostInstanceId = 1L,
            contextGeneration = 1,
            surfaceGeneration = 1,
            frameId = 5L,
            executedPasses = listOf("SURFACE_GEOMETRY", "DEPTH_AWARE_COMPOSITE"),
        )
        val allBlack = solidBitmap(64, 64, Color.argb(255, 0, 0, 0))
        val allTransparent = solidBitmap(64, 64, Color.argb(0, 80, 180, 220))
        val solidRed = solidBitmap(64, 64, Color.argb(255, 220, 40, 40))
        val clearCyan = solidBitmap(
            64,
            64,
            Color.argb(255, SurfaceOutputImageValidator.CLEAR_R, SurfaceOutputImageValidator.CLEAR_G, SurfaceOutputImageValidator.CLEAR_B),
        )

        assertFalse(SurfaceOutputImageValidator.validateBitmap(allBlack, liveMeta).valid)
        assertFalse(SurfaceOutputImageValidator.validateBitmap(allTransparent, liveMeta).valid)
        assertFalse(SurfaceOutputImageValidator.validateBitmap(solidRed, liveMeta).valid)
        val clearRes = SurfaceOutputImageValidator.validateBitmap(clearCyan, liveMeta)
        assertFalse(clearRes.valid)
        assertTrue(clearRes.reason.contains("CLEAR_COLOR"))

        val validBmp = variedWaterSceneBitmap()
        val staleMeta = liveMeta.copy(frameId = 0L, executedPasses = emptyList())
        assertFalse(SurfaceOutputImageValidator.validateBitmap(validBmp, staleMeta).valid)
        allBlack.recycle(); allTransparent.recycle(); solidRed.recycle(); clearCyan.recycle(); validBmp.recycle()
    }

    @Test
    fun `F06 image validator accepts varied 3D water scene PNG with live render metadata`() {
        val liveMeta = SurfaceOutputImageValidator.RenderMetadata(
            hostInstanceId = 7L,
            contextGeneration = 2,
            surfaceGeneration = 1,
            frameId = 12L,
            executedPasses = listOf("FLOOR_GEOMETRY", "CAUSTICS", "SURFACE_GEOMETRY", "VOLUMETRIC_LIGHT", "DEPTH_AWARE_COMPOSITE"),
        )
        val sceneBmp = variedWaterSceneBitmap(96, 96)
        val png = bitmapToPng(sceneBmp)
        sceneBmp.recycle()

        val res = SurfaceOutputImageValidator.validatePngBytes(png, liveMeta)
        assertTrue("Expected valid non-clear 3D scene image, got ${res.reason}", res.valid)
        assertEquals(96, res.width)
        assertEquals(96, res.height)
    }

    @Test
    fun `F07 WaterGLSurfaceView releaseResources emits RELEASED exactly once and is idempotent`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val view = WaterGLSurfaceView(ctx)
        val events = mutableListOf<V2ReadyEvent>()
        view.onReadyEvent = { events.add(it) }

        view.releaseResources()
        view.releaseResources() // duplicate call must be no-op
        view.releaseResources()

        val releasedEvents = events.filter { it.event == V2LifecycleEvent.RELEASED }
        assertEquals("RELEASED must emit strictly once", 1, releasedEvents.size)
        assertEquals(V2FirstFrameState.RELEASED, releasedEvents.single().firstFrameState)
        assertEquals(V2FirstFrameState.RELEASED, view.firstFrameState)
    }

    @Test
    fun `F08 stale host id retired host and stale generation callbacks are strictly rejected`() {
        val vm = YujianBackgroundLabViewModel()
        vm.selectTab(WaterTabId.TAB03)
        // Host 20 is active at generation 2
        vm.onV2LifecycleEvent(V2ReadyEvent(V2LifecycleEvent.INITIALIZING, 20L, 2, 1, 1, 10L, "init"))
        vm.onV2LifecycleEvent(V2ReadyEvent(V2LifecycleEvent.OUTPUT_VERIFIED, 20L, 2, 1, 2, 20L, "ok"))
        assertEquals(EffectiveRenderer.TAB03_V2_ACTIVE, vm.uiState.value.actualRenderer)

        // Old generation on same host rejected
        vm.onV2LifecycleEvent(V2ReadyEvent(V2LifecycleEvent.FAILED, 20L, 1, 1, 3, 30L, "old gen fail"))
        assertEquals(EffectiveRenderer.TAB03_V2_ACTIVE, vm.uiState.value.actualRenderer)

        // Different host callback rejected while host 20 active
        vm.onV2LifecycleEvent(V2ReadyEvent(V2LifecycleEvent.RELEASED, 19L, 1, 1, 4, 40L, "old host"))
        assertEquals(20L, vm.uiState.value.v2HostInstanceId)

        // Switch away (retires host 20), switch back, and emit delayed callback from host 20 -> rejected
        vm.selectTab(WaterTabId.TAB01)
        vm.selectTab(WaterTabId.TAB03)
        vm.onV2LifecycleEvent(V2ReadyEvent(V2LifecycleEvent.OUTPUT_VERIFIED, 20L, 99, 1, 5, 50L, "zombie ok"))
        assertFalse("zombie host 20 callback must never verify new session", vm.uiState.value.v2OutputVerified)
        assertTrue(20L in vm.uiState.value.retiredV2HostIds)
    }

    @Test
    fun `F09 retryV2 uses Compose key token retires previous host and starts clean`() {
        val screenSrc = File("src/main/java/com/yujian/ai/backgrounddemo/ui/YujianBackgroundLabScreen.kt").readText()
        assertTrue("Screen must key V2 host on retry token", screenSrc.contains("key(state.v2RetryToken)"))
        assertTrue("Screen must pass onHostDisposed", screenSrc.contains("onHostDisposed ="))

        val vm = YujianBackgroundLabViewModel()
        vm.selectTab(WaterTabId.TAB03)
        vm.onV2LifecycleEvent(V2ReadyEvent(V2LifecycleEvent.INITIALIZING, 50L, 1, 1, 1, 1L, "init"))
        vm.onV2LifecycleEvent(V2ReadyEvent(V2LifecycleEvent.FAILED, 50L, 1, 1, 2, 2L, "timeout"))
        vm.retryV2()

        // New host 51 boots cleanly
        vm.onV2LifecycleEvent(V2ReadyEvent(V2LifecycleEvent.INITIALIZING, 51L, 1, 1, 1, 3L, "retry init"))
        assertEquals(51L, vm.uiState.value.v2HostInstanceId)
        assertEquals(V2FirstFrameState.RESOURCES_INITIALIZING, vm.uiState.value.v2FirstFrameState)
        assertNotEquals(EffectiveRenderer.TAB03_V2_FALLBACK, vm.uiState.value.actualRenderer)
    }

    @Test
    fun `F10 continuous 30x rapid tab and V1 V2 switches leave state consistent with no stale verified leak`() {
        val vm = YujianBackgroundLabViewModel()
        var nextHostId = 100L
        for (i in 1..30) {
            vm.selectTab(WaterTabId.TAB03)
            vm.setTab03Version(Tab03Version.V2)
            val id = nextHostId++
            vm.onV2LifecycleEvent(V2ReadyEvent(V2LifecycleEvent.INITIALIZING, id, 1, 1, 1, i * 10L, "init $i"))
            if (i % 3 == 0) {
                vm.onV2LifecycleEvent(V2ReadyEvent(V2LifecycleEvent.OUTPUT_VERIFIED, id, 1, 1, 2, i * 10L + 1, "ok $i"))
            }
            vm.setTab03Version(Tab03Version.V1)
            vm.selectTab(WaterTabId.TAB02)
            vm.selectTab(WaterTabId.TAB01)
            // Delayed zombie callback from previous host id after switching away
            vm.onV2LifecycleEvent(V2ReadyEvent(V2LifecycleEvent.OUTPUT_VERIFIED, id, 2, 1, 3, i * 10L + 2, "stale $i"))
        }

        // End on fresh Tab03-V2
        vm.selectTab(WaterTabId.TAB03)
        vm.setTab03Version(Tab03Version.V2)
        val st = vm.uiState.value
        assertEquals(Tab03Version.V2, st.tab03Version)
        assertFalse("Fresh Tab03-V2 entry after rapid switches must not carry stale v2OutputVerified", st.v2OutputVerified)
        assertEquals(EffectiveRenderer.TAB03_V2_INITIALIZING, st.actualRenderer)
        assertEquals(-1L, st.v2HostInstanceId)
        assertTrue("All previous hosts retired", st.retiredV2HostIds.containsAll((100L until nextHostId).toList()))
    }
}
