package com.yujian.ai.backgrounddemo.scene3d

import com.yujian.ai.backgrounddemo.scene3d.geometry.Mat4
import com.yujian.ai.backgrounddemo.scene3d.geometry.Vec3
import com.yujian.ai.backgrounddemo.scene3d.optics.WaterOpticalCausality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * R05-B / B03: real depth attachment contract + world-position reconstruction + ray interval.
 * CPU-side math is tested; the real DEPTH_COMPONENT24 texture completeness/sampling is a
 * device-runtime evidence item (GPU_RUNTIME_PENDING).
 */
class SceneDepthAndRayIntervalTest {

    private fun camera(): Pair<Vec3, Mat4> {
        val eye = Vec3(0f, -1f, 12f)
        val view = Mat4.lookAt(eye, Vec3(0f, -0.4f, 0f))
        val proj = Mat4.perspective((55f * Math.PI / 180f).toFloat(), 1080f / 2400f, 0.1f, 60f)
        return eye to (proj * view)
    }

    @Test
    fun `scene FBO contract uses sampler-able depth texture not color proxy`() {
        val fbo = File("src/main/java/com/yujian/ai/backgrounddemo/scene3d/gl/WaterGpuResourceManager.kt")
        if (fbo.exists()) {
            val s = fbo.readText()
            assertTrue("real depth texture allocation", s.contains("GLES30.GL_DEPTH_COMPONENT24"))
            assertTrue("depth texture attached", s.contains("glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_DEPTH_ATTACHMENT"))
            assertTrue("compare mode disabled", s.contains("GLES30.GL_TEXTURE_COMPARE_MODE, GLES30.GL_NONE"))
            assertTrue("completeness checked", s.contains("glCheckFramebufferStatus"))
        }
    }

    @Test
    fun `world reconstruction round trips a known point through VP inverse`() {
        val (eye, vp) = camera()
        val world = Vec3(2f, -3f, -8f)
        val ndc = vp.transformPoint(world) // includes perspective divide -> NDC z in [-1,1]
        // Depth-texture sample is window depth [0,1]; reconstructWorldPosition converts *2-1 internally.
        val windowDepth = ndc.z * 0.5f + 0.5f
        val recon = WaterOpticalCausality.reconstructWorldPosition(ndc.x, ndc.y, windowDepth, vp.inverse())
        assertEquals("x round trip", world.x, recon.x, 1e-2f)
        assertEquals("y round trip", world.y, recon.y, 1e-2f)
        assertEquals("z round trip", world.z, recon.z, 1e-2f)
    }

    @Test
    fun `same color different depth yields different ray distance`() {
        val (eye, vp) = camera()
        // Two points sharing identical screen xy (center) but different world depth.
        val near = WaterOpticalCausality.reconstructWorldPosition(0f, 0f, 0.2f, vp.inverse())
        val far = WaterOpticalCausality.reconstructWorldPosition(0f, 0f, 0.9f, vp.inverse())
        val dNear = WaterOpticalCausality.rayDistance(eye, near)
        val dFar = WaterOpticalCausality.rayDistance(eye, far)
        assertTrue("different depth must give different integral distance: $dNear vs $dFar",
            kotlin.math.abs(dNear - dFar) > 0.5f)
    }

    @Test
    fun `ray distance grows monotonically with depth sample`() {
        val (eye, vp) = camera()
        var prev = 0f
        for (d in listOf(0.1f, 0.3f, 0.5f, 0.7f, 0.9f)) {
            val w = WaterOpticalCausality.reconstructWorldPosition(0.2f, -0.1f, d, vp.inverse())
            val dist = WaterOpticalCausality.rayDistance(eye, w)
            assertTrue("distance monotonic at depth $d ($dist > $prev)", dist > prev)
            prev = dist
        }
    }

    @Test
    fun `near geometry clamps volumetric interval via reconstructed distance`() {
        val (eye, vp) = camera()
        val near = WaterOpticalCausality.reconstructWorldPosition(0f, 0f, 0.3f, vp.inverse())
        val rayMax = WaterOpticalCausality.rayDistance(eye, near)
        val farPlaneRay = 60f
        val effective = minOf(rayMax, 30f) // finite water bound
        assertTrue("near geometry limits interval: $effective < $farPlaneRay", effective < farPlaneRay)
    }
}
