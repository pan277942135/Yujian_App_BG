package com.yujian.ai.backgrounddemo.scene3d

import kotlin.math.exp

/**
 * Physically-interpretable water medium model (Round02 foundation, defined here so every module
 * shares the same parameters from Round01 onward).
 *
 *   T(d) = exp(-sigma_t * d),  sigma_t = sigma_a + sigma_s   (per RGB channel)
 *   C    = SurfaceRadiance * T(d) + InScattering
 *
 * sigma_a / sigma_s are per-channel extinction/scattering coefficients (1 / world-unit).
 * Values are calibrated so the central corridor keeps the frozen master's bright cyan identity
 * (measured center #97ECFA, linear luminance ~0.74) rather than drifting to deep-sea blue.
 */
data class WaterOpticalMedium(
    val sigmaA: FloatArray = floatArrayOf(0.055f, 0.020f, 0.012f), // red absorbed most -> cyan
    val sigmaS: FloatArray = floatArrayOf(0.030f, 0.038f, 0.045f),
    val scatteringAlbedo: FloatArray = floatArrayOf(0.42f, 0.86f, 1.00f), // in-scatter tint
    val clarity: Float = 1.0f, // 0..2 multiplier; higher = longer visibility
) {
    fun sigmaT(): FloatArray = FloatArray(3) { i -> (sigmaA[i] + sigmaS[i]).coerceAtLeast(0f) }

    /** Per-channel transmittance over propagation distance d (>=0). */
    fun transmittance(distance: Float): FloatArray {
        val d = distance.coerceAtLeast(0f) / clarity.coerceIn(0.2f, 3f)
        val st = sigmaT()
        return FloatArray(3) { i -> exp(-st[i] * d).coerceIn(0f, 1f) }
    }

    /** Beer-Lambert scalar form for a chosen channel (0=R,1=G,2=B). */
    fun beerLambert(distance: Float, channel: Int): Float = transmittance(distance)[channel.coerceIn(0, 2)]

    /** Approximate in-scattering contribution for distance d and ambient radiance L. */
    fun inScattering(distance: Float, ambientRadiance: FloatArray): FloatArray {
        val t = transmittance(distance)
        return FloatArray(3) { i ->
            val absorbFraction = (1f - t[i]).coerceIn(0f, 1f)
            absorbFraction * scatteringAlbedo[i] * ambientRadiance[i.coerceIn(0, 2)]
        }
    }

    /** Full medium response: C = surface * T + inScatter. */
    fun apply(surfaceRadiance: FloatArray, distance: Float, ambient: FloatArray): FloatArray {
        val t = transmittance(distance)
        val ins = inScattering(distance, ambient)
        return FloatArray(3) { i -> surfaceRadiance[i] * t[i] + ins[i] }
    }

    fun bounded(): WaterOpticalMedium = copy(clarity = clarity.coerceIn(0.2f, 3f))

    override fun equals(other: Any?): Boolean {
        if (other !is WaterOpticalMedium) return false
        return sigmaA.contentEquals(other.sigmaA) && sigmaS.contentEquals(other.sigmaS) &&
            scatteringAlbedo.contentEquals(other.scatteringAlbedo) && clarity == other.clarity
    }
    override fun hashCode(): Int {
        var r = sigmaA.contentHashCode()
        r = 31 * r + sigmaS.contentHashCode()
        r = 31 * r + scatteringAlbedo.contentHashCode()
        r = 31 * r + clarity.hashCode()
        return r
    }

    companion object {
        /** Bright crystal-cyan default tuned to the frozen master identity. */
        fun crystalCyan() = WaterOpticalMedium()
    }
}
