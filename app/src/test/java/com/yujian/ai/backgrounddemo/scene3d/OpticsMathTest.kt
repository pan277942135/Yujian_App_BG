package com.yujian.ai.backgrounddemo.scene3d

import com.yujian.ai.backgrounddemo.scene3d.geometry.Vec3
import com.yujian.ai.backgrounddemo.scene3d.optics.WaterOpticsMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Round02: Fresnel boundaries, total internal reflection, Snell refraction, Beer-Lambert, medium. */
class OpticsMathTest {

    @Test
    fun `fresnel increases toward grazing angle and is bounded`() {
        val headOn = WaterOpticsMath.fresnelSchlick(1f, WaterOpticsMath.IOR_WATER, WaterOpticsMath.IOR_AIR)
        val grazing = WaterOpticsMath.fresnelSchlick(0.05f, WaterOpticsMath.IOR_WATER, WaterOpticsMath.IOR_AIR)
        assertTrue("grazing reflectance > head-on", grazing > headOn)
        assertTrue("bounded 0..1", grazing in 0f..1f && headOn in 0f..1f)
        assertEquals(1f, WaterOpticsMath.fresnelSchlick(0f, 1.5f, 1f), 1e-5f)
    }

    @Test
    fun `normal incidence reflectance for water air is about two percent`() {
        val r0 = WaterOpticsMath.normalIncidenceReflectance()
        assertTrue("F0 ~0.02: $r0", r0 in 0.015f..0.025f)
    }

    @Test
    fun `critical angle water to air is about 48 point 6 degrees`() {
        val critical = WaterOpticsMath.criticalAngle(WaterOpticsMath.IOR_WATER, WaterOpticsMath.IOR_AIR)!!
        val deg = Math.toDegrees(critical.toDouble()).toFloat()
        assertTrue("critical ~48.6deg got $deg", deg in 48f..49.5f)
        assertNull("no TIR when going to denser medium", WaterOpticsMath.criticalAngle(1f, 1.5f))
    }

    @Test
    fun `total internal reflection detected beyond critical angle but not below`() {
        val normal = Vec3(0f, 1f, 0f)
        // ray traveling almost horizontally upward -> large incidence angle -> TIR
        val grazing = Vec3(0.99f, 0.14f, 0f).normalized()
        assertTrue(WaterOpticsMath.isTotalInternalReflection(grazing, normal))
        // ray near-vertical upward -> small incidence angle -> no TIR
        val steep = Vec3(0.1f, 0.99f, 0f).normalized()
        assertTrue(!WaterOpticsMath.isTotalInternalReflection(steep, normal))
    }

    @Test
    fun `refract returns null under TIR and valid direction otherwise`() {
        val normal = Vec3(0f, 1f, 0f)
        val grazing = Vec3(0.99f, 0.14f, 0f).normalized()
        assertNull("TIR -> null refraction", WaterOpticsMath.refract(grazing, normal, WaterOpticsMath.IOR_WATER / WaterOpticsMath.IOR_AIR))
        val steep = Vec3(0.1f, -0.99f, 0f).normalized() // traveling down into surface from below? use eta<1 case
        val r = WaterOpticsMath.refract(steep, normal, WaterOpticsMath.IOR_AIR / WaterOpticsMath.IOR_WATER)
        assertNotNull("air->water never TIR", r)
        assertEquals(1f, r!!.length(), 1e-4f)
    }

    @Test
    fun `beer lambert decays monotonically and reaches one at zero distance`() {
        assertEquals(1f, WaterOpticsMath.beerLambert(0f, 0.5f), 1e-6f)
        val d1 = WaterOpticsMath.beerLambert(2f, 0.3f)
        val d2 = WaterOpticsMath.beerLambert(5f, 0.3f)
        assertTrue("farther is darker", d2 < d1)
        assertTrue("higher sigma absorbs more", WaterOpticsMath.beerLambert(3f, 0.8f) < WaterOpticsMath.beerLambert(3f, 0.2f))
    }

    @Test
    fun `medium red channel absorbed most keeps cyan identity`() {
        val m = WaterOpticalMedium.crystalCyan()
        val t = m.transmittance(6f)
        assertTrue("red transmittance lowest", t[0] < t[1] && t[1] < t[2])
        assertTrue("still visible at 6 units (crystal clear)", t[2] > 0.3f)
    }

    @Test
    fun `medium full response applies surface radiance times transmittance plus inscattering`() {
        val m = WaterOpticalMedium.crystalCyan()
        val surface = floatArrayOf(0.8f, 0.9f, 1.0f)
        val ambient = floatArrayOf(0.5f, 0.7f, 0.8f)
        val c = m.apply(surface, 3f, ambient)
        for (i in 0..2) assertTrue("channel $i positive", c[i] > 0f)
        // Compare to manual: surface*T + inscatter
        val t = m.transmittance(3f)
        val ins = m.inScattering(3f, ambient)
        for (i in 0..2) assertEquals(surface[i] * t[i] + ins[i], c[i], 1e-5f)
    }

    @Test
    fun `optical config exposes shared parameters for evidence`() {
        val scene = WaterScene3D()
        val cfg = scene.opticalConfig()
        assertTrue(cfg.containsKey("water_ior"))
        assertTrue(cfg.containsKey("sigma_a"))
        assertTrue(cfg["water_ior"] == WaterOpticsMath.IOR_WATER)
    }
}
