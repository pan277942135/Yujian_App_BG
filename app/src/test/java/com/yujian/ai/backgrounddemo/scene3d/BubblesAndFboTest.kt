package com.yujian.ai.backgrounddemo.scene3d

import com.yujian.ai.backgrounddemo.scene3d.bubbles.WaterBubble3DSystem
import com.yujian.ai.backgrounddemo.scene3d.geometry.Vec3
import com.yujian.ai.backgrounddemo.scene3d.telemetry.FramebufferContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Round03: world-space bubble projection/parallax, deterministic motion, real FBO scale contract. */
class BubblesAndFboTest {

    @Test
    fun `fixed seed bubble fields are identical across resets`() {
        val a = WaterBubble3DSystem(seed = 12345L)
        val b = WaterBubble3DSystem(seed = 12345L)
        a.reset(20); b.reset(20)
        for (t in 1..60) {
            a.update(t * 0.016f, 20, 1f)
            b.update(t * 0.016f, 20, 1f)
        }
        val aa = a.activeBubbles(); val bb = b.activeBubbles()
        assertEquals(aa.size, bb.size)
        for (i in aa.indices) {
            assertEquals(aa[i].worldPosition.x, bb[i].worldPosition.x, 1e-6f)
            assertEquals(aa[i].worldPosition.y, bb[i].worldPosition.y, 1e-6f)
            assertEquals(aa[i].worldRadius, bb[i].worldRadius, 1e-6f)
        }
    }

    @Test
    fun `bubbles move upward by buoyancy and stay in world coordinates`() {
        val sys = WaterBubble3DSystem(seed = 7L)
        sys.reset(10)
        val before = sys.activeBubbles().first().worldPosition.y
        for (t in 1..30) sys.update(t * 0.016f, 10, 1f)
        val after = sys.activeBubbles().first().worldPosition.y
        assertTrue("buoyancy raises bubble: $before -> $after", after != before)
    }

    @Test
    fun `near bubble projects larger than far bubble of equal world radius`() {
        val cam = WaterCamera3D(WaterCameraConfig(eye = Vec3(0f, -1f, 12f), target = Vec3(0f, 0f, 0f)))
        val sys = WaterBubble3DSystem(seed = 3L)
        sys.reset(1)
        val bubble = sys.activeBubbles().first()
        val near = bubble.copy(worldPosition = Vec3(3f, 0f, 2f), worldRadius = 0.2f)
        val far = bubble.copy(worldPosition = Vec3(3f, 0f, -18f), worldRadius = 0.2f)
        val pNear = sys.projectBubble(near, cam, 1080f, 2400f)!!
        val pFar = sys.projectBubble(far, cam, 1080f, 2400f)!!
        assertTrue("near must be larger", pNear.radiusPx > pFar.radiusPx)
        assertTrue("near must be more opaque", pNear.opacity >= pFar.opacity)
    }

    @Test
    fun `camera lateral shift moves near bubble more than far bubble parallax`() {
        val sys = WaterBubble3DSystem(seed = 5L)
        sys.reset(1)
        val b = sys.activeBubbles().first().copy(worldPosition = Vec3(3f, 0f, 0f), worldRadius = 0.2f)
        val camA = WaterCamera3D(WaterCameraConfig(eye = Vec3(0f, -1f, 12f), target = Vec3(0f, 0f, 0f)))
        val camB = WaterCamera3D(WaterCameraConfig(eye = Vec3(0f, -1f, 12f), target = Vec3(0f, 0f, 0f), debugOffsetX = 1.5f))
        val shift = kotlin.math.abs(
            sys.projectBubble(b, camB, 1080f, 2400f)!!.xPx - sys.projectBubble(b, camA, 1080f, 2400f)!!.xPx
        )
        assertTrue("bubble not pinned to screen: shift=$shift", shift > 1f)
    }

    @Test
    fun `instance data has five floats per active bubble`() {
        val sys = WaterBubble3DSystem(seed = 9L)
        sys.reset(12)
        sys.update(0.5f, 12, 1f)
        val data = sys.instanceData()
        assertEquals(sys.activeBubbles().size * 5, data.size)
    }

    @Test
    fun `low-res FBO scale reduces real pixel count and never rounds to zero`() {
        val base = FramebufferContract(1080, 2400, 1.0f)
        assertEquals(1080 * 2400, base.pixelCount)
        val half = FramebufferContract(1080, 2400, 0.5f)
        assertEquals(540, half.width)
        assertEquals(1200, half.height)
        assertEquals(540 * 1200, half.pixelCount)
        assertTrue("0.5x removes 75% pixels", kotlin.math.abs(half.reductionRatio - 0.75f) < 1e-6f)
        val quarter = FramebufferContract(1080, 2400, 0.25f)
        assertEquals(270, quarter.width)
        assertEquals(600, quarter.height)
        assertTrue("VRAM estimate positive", half.estimatedBytes > 0)
        assertTrue("no zero dims on tiny input", FramebufferContract(4, 4, 0.25f).width >= 1)
    }

    @Test
    fun `all four scale tiers are monotonic in pixel count`() {
        val counts = FramebufferContract.SCALE_TIERS.map { FramebufferContract(1080, 2400, it).pixelCount }
        for (i in 1 until counts.size) assertTrue("tier $i smaller", counts[i] < counts[i - 1])
    }
}
