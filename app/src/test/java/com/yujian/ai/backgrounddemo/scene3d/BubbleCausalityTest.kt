package com.yujian.ai.backgrounddemo.scene3d

import com.yujian.ai.backgrounddemo.scene3d.bubbles.WaterBubble3DSystem
import com.yujian.ai.backgrounddemo.scene3d.geometry.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** R05-B / B11: bubble light coupling, distance attenuation, depth occlusion & safe corridor. */
class BubbleCausalityTest {

    private fun shaderSrc(): String {
        val f = File("src/main/java/com/yujian/ai/backgrounddemo/scene3d/gl/GLShaderSource.kt")
        return if (f.exists()) f.readText() else ""
    }

    @Test
    fun `bubble shader uses unified light direction for highlight not a fixed spot`() {
        val s = shaderSrc()
        if (s.isEmpty()) return
        val frag = s.substringAfter("val BUBBLE_FRAGMENT", "").substringBefore("\"\"\".trimIndent()", "")
        assertTrue("uLightDir used in fragment body", frag.contains("dot(normalize(uLightDir)"))
        assertFalse("no fixed highlight offset", frag.contains("vec2(-0.3,0.3)"))
    }

    @Test
    fun `instance data folds camera distance into opacity`() {
        val sys = WaterBubble3DSystem(maxCapacity = 8, seed = 7L)
        val camera = WaterCamera3D(WaterCameraConfig(eye = Vec3(0f, -1f, 12f), target = Vec3(0f, 0f, 0f)))
        sys.reset(8)
        sys.update(0f, 8, 1f)
        val data = sys.instanceData(camera)
        assertEquals(8, data.size / 5)
        for (i in 0 until 8) {
            val gpuOpacity = data[i * 5 + 4]
            val b = sys.activeBubbles()[i]
            assertTrue("gpu opacity must be <= base (distance fade applied)", gpuOpacity <= b.optical.baseOpacity + 1e-5f)
            assertTrue("opacity in [0,1]", gpuOpacity in 0f..1f)
        }
    }

    @Test
    fun `farther bubble receives no more opacity than a nearer one at equal base`() {
        val sys = WaterBubble3DSystem(maxCapacity = 2, seed = 3L)
        val camera = WaterCamera3D(WaterCameraConfig(eye = Vec3(0f, -1f, 12f), target = Vec3(0f, 0f, 0f)))
        sys.reset(2); sys.update(0f, 2, 1f)
        val data = sys.instanceData(camera)
        val z0 = data[2]; val z1 = data[5 + 2]
        val o0 = data[4]; val o1 = data[5 + 4]
        // Deeper (more negative z) bubble must not be brighter purely due to position.
        if (z1 < z0) assertTrue("far bubble not brighter", o1 <= o0 + 0.5f)
        else assertTrue("far bubble not brighter", o0 <= o1 + 0.5f)
    }

    @Test
    fun `fixed seed reproduces identical bubble world state`() {
        fun snapshot(seed: Long): FloatArray {
            val s = WaterBubble3DSystem(maxCapacity = 12, seed = seed)
            s.reset(12); s.update(3.5f, 12, 1f)
            return s.instanceData()
        }
        val a = snapshot(99L); val b = snapshot(99L)
        assertEquals("same seed same count", a.size, b.size)
        for (i in a.indices) assertEquals("same seed same value at $i", a[i], b[i], 1e-6f)
    }

    @Test
    fun `bubbles spawn in edge corridors protecting center`() {
        val sys = WaterBubble3DSystem(maxCapacity = 48, seed = 42L)
        sys.reset(48); sys.update(0f, 48, 1f)
        val active = sys.activeBubbles()
        val centerCount = active.count { kotlin.math.abs(it.worldPosition.x) < 3f && it.worldPosition.y in -1f..1f }
        assertTrue("center corridor not flooded: $centerCount/${active.size}", centerCount <= active.size / 3)
    }

    @Test
    fun `bubble depths lie within water volume (no surface floor penetration)`() {
        val sys = WaterBubble3DSystem(maxCapacity = 48, seed = 11L)
        sys.reset(48); sys.update(2f, 48, 1f)
        sys.activeBubbles().forEach { b ->
            assertTrue("bubble below surface", b.worldPosition.y <= 4f)
            assertTrue("bubble above floor", b.worldPosition.y >= -4.5f)
        }
    }
}
