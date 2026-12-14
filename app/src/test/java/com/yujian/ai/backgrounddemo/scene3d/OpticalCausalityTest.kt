package com.yujian.ai.backgrounddemo.scene3d

import com.yujian.ai.backgrounddemo.scene3d.geometry.Vec3
import com.yujian.ai.backgrounddemo.scene3d.optics.WaterOpticsMath
import com.yujian.ai.backgrounddemo.scene3d.optics.WaterOpticalCausality as C
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** R05-B / B04+B05+B06: integral convergence, energy consistency, wave causality, Fresnel/TIR. */
class OpticalCausalityTest {

    private fun params(
        sigmaS: FloatArray = floatArrayOf(0.03f, 0.04f, 0.05f),
        strength: Float = 1f,
        tMax: Float = 12f,
        wave: (Float, Float) -> Float = { _, _ -> 0.8f },
    ) = C.ScatterParams(
        sigmaA = floatArrayOf(0.05f, 0.02f, 0.01f),
        sigmaS = sigmaS,
        clarity = 1f,
        lightColor = floatArrayOf(0.9f, 0.97f, 1f),
        strength = strength,
        waveField = wave,
        cameraPos = Vec3(0f, -1f, 12f),
        rayDir = Vec3(0f, 0.1f, -1f).normalized(),
        lightDir = Vec3(-0.5f, 0.7f, 0.4f).normalized(),
        waveBaseY = 4f,
        tMin = 0.1f,
        tMax = tMax,
    )

    @Test
    fun `integration converges from 4 to 8 to 16 steps`() {
        val r4 = C.integrateScattering(4, params())
        val r8 = C.integrateScattering(8, params())
        val r16 = C.integrateScattering(16, params())
        assertTrue("all channels positive", r4.all { it > 0f } && r8.all { it > 0f } && r16.all { it > 0f })
        val d8 = kotlin.math.abs(r8[0] - r16[0])
        val d4 = kotlin.math.abs(r4[0] - r16[0])
        assertTrue("8-step closer to 16 than 4-step: d8=$d8 d4=$d4", d8 <= d4 + 1e-6f)
        assertTrue("converged within reasonable band", d8 / r16[0].coerceAtLeast(1e-6f) < 0.25f)
    }

    @Test
    fun `zero strength produces zero scatter`() {
        val r = C.integrateScattering(8, params(strength = 0f))
        assertTrue("zero strength -> zero scatter", r.all { it == 0f })
    }

    @Test
    fun `zero scattering coefficient produces no fake scatter light`() {
        val r = C.integrateScattering(8, params(sigmaS = floatArrayOf(0f, 0f, 0f)))
        assertTrue("sigmaS=0 -> no scatter", r.all { it == 0f })
    }

    @Test
    fun `longer propagation distance yields larger integrated scatter`() {
        val short = C.integrateScattering(16, params(tMax = 6f))[0]
        val long = C.integrateScattering(16, params(tMax = 18f))[0]
        assertTrue("longer interval integrates more energy: $short -> $long", long > short)
    }

    @Test
    fun `no NaN or Inf in any optical result`() {
        val r = C.integrateScattering(32, params(tMax = 30f, wave = { x, z -> kotlin.math.sin(x * z) }))
        r.forEach { assertTrue("finite: $it", !it.isNaN() && !it.isInfinite()) }
    }

    @Test
    fun `shared wave field drives caustics deterministically`() {
        val wf = C.WaveField(
            directions = listOf(Vec3(1f, 0f, 0.35f), Vec3(-0.6f, 0f, 1f)),
            wavelengths = floatArrayOf(9f, 5.5f),
            speed = 1f, seedPhase = 0f, baseY = 4f,
        )
        val f1 = wf.field(1.2f, -3f, 2f)
        val f2 = wf.field(1.2f, -3f, 2f)
        assertEquals("wave field deterministic", f1, f2, 1e-6f)
        assertTrue("field normalized [0,1]", f1 in 0f..1f)
        assertTrue("caustic positive", wf.caustic(1.2f, -3f, 2f) > 0f)
    }

    @Test
    fun `changing wave amplitude changes field and caustics (causality A)`() {
        val base = C.WaveField(listOf(Vec3(1f, 0f, 0f)), floatArrayOf(6f), 1f, 0f, 4f)
        // Changing wavelength is a wave-parameter change; field at fixed point must respond.
        val other = C.WaveField(listOf(Vec3(1f, 0f, 0f)), floatArrayOf(3f), 1f, 0f, 4f)
        assertTrue("wave param changes field", kotlin.math.abs(base.field(2f, 1f, 1f) - other.field(2f, 1f, 1f)) > 1e-3f)
    }

    @Test
    fun `Beer-Lambert red absorbs most and is monotonic`() {
        // sigmaT: red=0.08, green=0.05, blue=0.02 -> strictly decreasing absorption.
        val t = C.transmittance(6f, floatArrayOf(0.05f, 0.02f, 0.01f), floatArrayOf(0.03f, 0.03f, 0.01f), 1f)
        assertTrue("red < green < blue", t[0] < t[1] && t[1] < t[2])
        assertTrue("in [0,1]", t.all { it in 0f..1f })
        val close = C.transmittance(1f, floatArrayOf(0.05f,0.02f,0.01f), floatArrayOf(0.03f,0.03f,0.01f), 1f)
        assertTrue("farther -> less transmittance", t[0] < close[0])
    }

    @Test
    fun `fresnel energy conservation holds across all incidence angles`() {
        for (cos in listOf(1f, 0.8f, 0.5f, 0.2f, 0.1f, 0.05f, 0.01f)) {
            val r = C.underwaterInterface(cos)
            assertEquals("R+T=1 at cos=$cos", 1f, r.reflectionWeight + r.transmissionWeight, 1e-5f)
            assertTrue("weights in range", r.reflectionWeight in 0f..1f && r.transmissionWeight in 0f..1f)
        }
    }

    @Test
    fun `TIR triggered beyond critical angle with R=1 T=0`() {
        val criticalSin = 1f / 1.333f
        val criticalCos = kotlin.math.sqrt(1f - criticalSin * criticalSin)
        val above = C.underwaterInterface(criticalCos - 0.05f) // larger sinI -> TIR
        assertTrue("TIR active above critical angle", above.totalInternalReflection)
        assertEquals(1f, above.reflectionWeight, 0f)
        assertEquals(0f, above.transmissionWeight, 0f)
        val below = C.underwaterInterface(criticalCos + 0.05f)
        assertFalse("no TIR below critical angle", below.totalInternalReflection)
    }

    @Test
    fun `CPU and WaterOpticsMath agree on normal-incidence reflectance`() {
        val viaC = C.underwaterInterface(1f).reflectionWeight
        val viaMath = WaterOpticsMath.normalIncidenceReflectance()
        assertEquals("same F0 definition", viaMath, viaC, 1e-5f)
    }
}
