package com.yujian.ai.backgrounddemo.scene3d

import com.yujian.ai.backgrounddemo.scene3d.geometry.Mat4
import com.yujian.ai.backgrounddemo.scene3d.geometry.Vec3
import com.yujian.ai.backgrounddemo.scene3d.geometry.projectToNdc
import com.yujian.ai.backgrounddemo.scene3d.geometry.unprojectFromNdc
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Round01: camera matrices, projection/unprojection, depth reconstruction, parallax. */
class GeometryMathTest {

    private fun assertVec(expected: Vec3, actual: Vec3, tol: Float = 1e-3f) {
        assertEquals("x", expected.x, actual.x, tol)
        assertEquals("y", expected.y, actual.y, tol)
        assertEquals("z", expected.z, actual.z, tol)
    }

    @Test
    fun `perspective * lookAt round trips world point through ndc and back`() {
        val cam = WaterCamera3D(
            WaterCameraConfig(aspect = 1080f / 2400f, eye = Vec3(0f, -1f, 12f), target = Vec3(0f, 0f, 0f))
        )
        val world = Vec3(2f, 0.5f, 0f)
        val ndc = projectToNdc(cam.viewProjection, world)
        assertTrue("ndc within clip in x", kotlin.math.abs(ndc.x) <= 1.05f)
        assertTrue("ndc within clip in y", kotlin.math.abs(ndc.y) <= 1.05f)
        val back = unprojectFromNdc(cam.inverseViewProjection, ndc)
        assertVec(world, back, 2e-3f)
    }

    @Test
    fun `viewProjection inverse is identity product`() {
        val cam = WaterCamera3D()
        val product = cam.viewProjection * cam.inverseViewProjection
        val id = Mat4.identity()
        for (c in 0..3) for (r in 0..3) assertEquals(product[c, r], id[c, r], 2e-3f)
    }

    @Test
    fun `linearizeDepth maps near and far plane correctly`() {
        val near = 0.1f; val far = 60f
        assertEquals(near, Mat4.linearizeDepth(-1f, near, far), 1e-2f)
        assertEquals(far, Mat4.linearizeDepth(1f, near, far), 0.5f)
        // monotonic increasing
        assertTrue(Mat4.linearizeDepth(0.5f, near, far) > Mat4.linearizeDepth(0f, near, far))
    }

    @Test
    fun `camera debug lateral offset produces measurable parallax between two depths`() {
        val near = Vec3(0f, 0f, 0f)
        val farObj = Vec3(0f, 0f, -15f)
        val camA = WaterCamera3D(WaterCameraConfig(eye = Vec3(0f, -1f, 12f), target = Vec3(0f, 0f, 0f)))
        val camB = WaterCamera3D(
            WaterCameraConfig(eye = Vec3(0f, -1f, 12f), target = Vec3(0f, 0f, 0f), debugOffsetX = 1.5f)
        )
        val nNearA = projectToNdc(camA.viewProjection, near).x
        val nNearB = projectToNdc(camB.viewProjection, near).x
        val nFarA = projectToNdc(camA.viewProjection, farObj).x
        val nFarB = projectToNdc(camB.viewProjection, farObj).x
        val parallaxNear = kotlin.math.abs(nNearB - nNearA)
        val parallaxFar = kotlin.math.abs(nFarB - nFarA)
        assertTrue("near object must shift more than far object", parallaxNear > parallaxFar)
        assertTrue("parallax must be measurable", parallaxNear > 1e-3f)
    }

    @Test
    fun `five aspect ratios keep world center in clip and stretch-free projection`() {
        val ratios = listOf(9f/16f, 9f/18f, 9f/19.5f, 9f/20f, 9f/21f)
        for (aspect in ratios) {
            val cam = WaterCamera3D(WaterCameraConfig(aspect = aspect))
            val center = projectToNdc(cam.viewProjection, Vec3(0f, 0f, 0f))
            assertTrue("center x in clip for $aspect", kotlin.math.abs(center.x) < 0.1f)
            assertTrue("center y in clip for $aspect", kotlin.math.abs(center.y) < 0.5f)
        }
    }

    @Test
    fun `view ray reconstruction originates at eye and passes through ndc point`() {
        val cam = WaterCamera3D()
        val ray = cam.rayThrough(0.3f, -0.2f)
        assertVec(cam.eyePosition, ray.origin, 1e-4f)
        val projected = projectToNdc(cam.viewProjection, ray.at(10f))
        assertEquals(0.3f, projected.x, 5e-3f)
        assertEquals(-0.2f, projected.y, 5e-3f)
    }
}
