package com.yujian.ai.backgrounddemo.scene3d.optics

import com.yujian.ai.backgrounddemo.scene3d.geometry.Vec3
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Pure-Kotlin optics math for the water surface & medium (Round02).
 * No Android/GPU dependency so Fresnel boundaries, Snell refraction, total internal reflection
 * and Beer-Lambert attenuation are unit-testable on the JVM (§12.1 test contract).
 */
object WaterOpticsMath {

    /** Water IOR ~1.333, air ~1.000. Viewing from UNDER water toward the surface. */
    const val IOR_WATER = 1.333f
    const val IOR_AIR = 1.000f

    /**
     * Schlick Fresnel approximation. cosTheta = cos(angle between view dir and surface normal),
     * n1 = incident medium IOR, n2 = transmitted medium IOR. Returns reflectance [0,1].
     */
    fun fresnelSchlick(cosTheta: Float, n1: Float, n2: Float): Float {
        val r0 = ((n1 - n2) / (n1 + n2)).let { it * it }
        val c = abs(cosTheta).coerceIn(0f, 1f)
        return (r0 + (1f - r0) * pow5(1f - c)).coerceIn(0f, 1f)
    }

    private fun pow5(x: Float): Float {
        val x2 = x * x
        return x2 * x2 * x
    }

    /**
     * Snell's law refraction direction via GLSL-style refract().
     * incident and normal must be normalized; eta = n1/n2.
     * Returns null when total internal reflection occurs (k < 0) — caller must handle it,
     * preventing invalid refraction vectors / optical jumps (§08.1 hard requirement).
     */
    fun refract(incident: Vec3, normal: Vec3, eta: Float): Vec3? {
        val n = normal.normalized()
        val i = incident.normalized()
        val cosI = -(n dot i)
        val k = 1f - eta * eta * (1f - cosI * cosI)
        return if (k < 0f) null else (i * eta + n * (eta * cosI - sqrt(k))).normalized()
    }

    /** Critical angle (radians) for light going from n1 (denser) to n2 (rarer). */
    fun criticalAngle(n1: Float, n2: Float): Float? =
        if (n1 <= n2) null else kotlin.math.asin((n2 / n1).coerceIn(0f, 1f))

    /** True when incident from water hits surface beyond critical angle -> total internal reflection. */
    fun isTotalInternalReflection(incident: Vec3, surfaceNormal: Vec3): Boolean {
        val n = surfaceNormal.normalized()
        val i = incident.normalized()
        val cosI = abs(n dot i)
        val sinI = sqrt((1f - cosI * cosI).coerceAtLeast(0f))
        val sinCritical = IOR_AIR / IOR_WATER
        return sinI > sinCritical
    }

    /** Beer-Lambert transmittance for a single channel over distance d. */
    fun beerLambert(distance: Float, sigma: Float): Float =
        exp(-sigma.coerceAtLeast(0f) * distance.coerceAtLeast(0f)).coerceIn(0f, 1f)

    /** Fresnel reflectance at normal incidence for water->air (underwater view). */
    fun normalIncidenceReflectance(): Float {
        val r0 = ((IOR_WATER - IOR_AIR) / (IOR_WATER + IOR_AIR))
        return r0 * r0
    }

    /** Schlick with an F0 override (used for artistic tint while preserving angular response). */
    fun fresnelWithF0(cosTheta: Float, f0: Float): Float {
        val c = abs(cosTheta).coerceIn(0f, 1f)
        return (f0 + (1f - f0) * pow5(1f - c)).coerceIn(0f, 1f)
    }
}
