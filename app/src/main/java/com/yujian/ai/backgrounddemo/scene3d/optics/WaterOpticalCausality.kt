package com.yujian.ai.backgrounddemo.scene3d.optics

import com.yujian.ai.backgrounddemo.scene3d.geometry.Mat4
import com.yujian.ai.backgrounddemo.scene3d.geometry.Vec3
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow

/**
 * R05-B: pure-Kotlin reference for the optical causality contract. This mirrors the GLSL in
 * GLShaderSource so the *math* (not just string presence) is unit-testable without a GPU:
 *  - B03: world-position reconstruction from real depth, rayDistance = |world - camera|
 *  - B04: single-scattering distance integral; convergence over 4/8/16 steps; energy consistency
 *  - B05: shared wave field drives surface/caustics/ingress
 *  - B06: energy-conserving Fresnel/TIR
 * Real GPU evidence remains a device-runtime item and is never substituted by this CPU model.
 */
object WaterOpticalCausality {

    /** B03: reconstruct world position for a pixel from NDC + depth texture sample via inverse VP. */
    fun reconstructWorldPosition(ndcX: Float, ndcY: Float, depth: Float, invViewProj: Mat4): Vec3 {
        val h = invViewProj.transformPoint(Vec3(ndcX, ndcY, depth * 2f - 1f))
        return h
    }

    /** B03: true propagation distance for a ray to the reconstructed world point. */
    fun rayDistance(cameraPos: Vec3, worldPos: Vec3): Float = (worldPos - cameraPos).length()

    /** Per-channel Beer-Lambert transmittance (matches GLSL exp(-sigma*d)). */
    fun transmittance(distance: Float, sigmaA: FloatArray, sigmaS: FloatArray, clarity: Float): FloatArray =
        FloatArray(3) { i -> exp(-((sigmaA[i] + sigmaS[i]) / max(clarity, 0.2f)) * max(distance, 0f)) }

    /**
     * B04: single-scattering approximate integral along a ray.
     * scatter = Σ lightRadiance * ingress * phase * lightTrans * viewTrans * sigmaS * stepLen
     * stepLen MUST participate (distance integral, not an average); when sigmaS==0 or strength==0
     * the result is exactly zero (no fabricated scatter).
     */
    data class ScatterParams(
        val sigmaA: FloatArray,
        val sigmaS: FloatArray,
        val clarity: Float,
        val lightColor: FloatArray,
        val strength: Float,
        val waveField: (Float, Float) -> Float, // (x,z) -> ingress [0,1]
        val cameraPos: Vec3,
        val rayDir: Vec3,
        val lightDir: Vec3,
        val waveBaseY: Float,
        val tMin: Float,
        val tMax: Float,
    )

    fun integrateScattering(steps: Int, p: ScatterParams): FloatArray {
        val out = FloatArray(3)
        if (steps <= 0 || p.strength == 0f || p.tMax <= p.tMin) return out
        if (p.sigmaS.all { it == 0f }) return out
        val stepLen = (p.tMax - p.tMin) / steps
        val nSteps = steps.coerceAtMost(64)
        for (i in 0 until nSteps) {
            val t = p.tMin + (i + 0.5f) * stepLen // deterministic midpoint; no per-frame jitter/flicker
            val sample = p.cameraPos + p.rayDir * t
            val ingress = p.waveField(sample.x, sample.z).coerceIn(0f, 1f)
            val phase = 0.5f + 0.5f * (p.rayDir dot p.lightDir.normalized())
            val lightDist = max(p.waveBaseY - sample.y, 0f) * 0.25f
            val lt = transmittance(lightDist, p.sigmaA, p.sigmaS, p.clarity)
            val vt = transmittance(t, p.sigmaA, p.sigmaS, p.clarity)
            for (c in 0..2) {
                out[c] += p.lightColor[c] * ingress * phase * lt[c] * vt[c] * p.sigmaS[c] * stepLen
            }
        }
        for (c in 0..2) out[c] *= p.strength // applied ONCE
        return out
    }

    /** B05: one shared wave field — surface displacement, caustics and ingress all derive from this. */
    data class WaveField(val directions: List<Vec3>, val wavelengths: FloatArray, val speed: Float, val seedPhase: Float, val baseY: Float) {
        fun field(x: Float, z: Float, t: Float): Float {
            var total = 0f
            for (i in directions.indices) {
                val k = (2f * kotlin.math.PI).toFloat() / wavelengths[i].coerceAtLeast(0.1f)
                val omega = k * (1.4f + i * 0.5f) * speed
                total += kotlin.math.sin(k * (directions[i].x * x + directions[i].z * z) - omega * t + i * 1.3f + seedPhase)
            }
            return 0.5f + 0.125f * total
        }
        /** Caustic focusing ~ laplacian magnitude of the same field. */
        fun caustic(x: Float, z: Float, t: Float): Float {
            val e = 0.35f
            val c = field(x, z, t)
            val cx = field(x + e, z, t)
            val cz = field(x, z + e, t)
            return 1f / (0.35f + (kotlin.math.abs(cx - c) + kotlin.math.abs(cz - c)) * 3f) * c
        }
    }

    /** B06: Schlick Fresnel with explicit energy conservation + TIR. */
    data class InterfaceResult(val reflectionWeight: Float, val transmissionWeight: Float, val totalInternalReflection: Boolean)

    fun underwaterInterface(cosI: Float, iorWater: Float = 1.333f, iorAir: Float = 1f): InterfaceResult {
        val sinI = kotlin.math.sqrt((1f - cosI * cosI).coerceIn(0f, 1f))
        val sinCritical = iorAir / iorWater
        val tir = sinI > sinCritical
        if (tir) return InterfaceResult(1f, 0f, true)
        val r0 = ((iorWater - iorAir) / (iorWater + iorAir)).pow(2)
        val r = (r0 + (1f - r0) * (1f - cosI.coerceIn(0f, 1f)).pow(5)).coerceIn(0f, 1f)
        return InterfaceResult(r, 1f - r, false)
    }
}
