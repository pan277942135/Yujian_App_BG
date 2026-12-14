package com.yujian.ai.backgrounddemo.scene3d

import com.yujian.ai.backgrounddemo.scene3d.geometry.Vec3
import com.yujian.ai.backgrounddemo.scene3d.mesh.WaterFloorMesh
import com.yujian.ai.backgrounddemo.scene3d.mesh.WaterSurfaceMesh
import kotlin.math.cos
import kotlin.math.sin

/**
 * Scene aggregate root: single source of truth for camera, clock, light, medium, meshes and bubbles.
 * Every renderer module consumes this object — no module defines its own coordinate/time/light system.
 * Free of ViewModel/Compose dependencies so it can be migrated to Yujian_App_Aistudio standalone.
 */
class WaterScene3D(
    val seed: Long = 0x57415445524C4432L,
    val surfaceGridN: Int = 64,
    val floorGridN: Int = 48,
) {
    val clock = WaterSceneClock()
    val camera = WaterCamera3D(WaterCameraConfig(eye = Vec3(0f, -1f, 12f), target = Vec3(0f, -0.4f, 0f)))
    var medium = WaterOpticalMedium.crystalCyan()

    val surface = WaterSurfaceMesh(gridN = surfaceGridN, seed = seed)
    val floor = WaterFloorMesh(gridN = floorGridN, seed = (seed xor 0x5A5A5A5A5A5A5A5AL))

    /** Unified primary light direction (from upper-right per frozen master, region B). */
    var lightDirection: Vec3 = Vec3(-0.55f, 0.72f, 0.42f).normalized()
        private set
    var lightColor: FloatArray = floatArrayOf(0.92f, 0.98f, 1.00f)
        private set
    var lightIntensity: Float = 1.0f

    /** Production drift (low amplitude, disable-able) and debug pose are camera-level concerns. */
    var driftEnabled: Boolean = true
    var driftAmplitude: Float = 0.35f
    var driftFrequency: Float = 0.08f

    /** Round02 shared optical parameters — consumed by surface optics, caustics, medium. */
    var detailNormalStrength: Float = 0.55f
    var fresnelStrength: Float = 1.0f
    var refractionStrength: Float = 0.65f
    var specularStrength: Float = 0.85f
    var causticsStrength: Float = 0.80f
    var causticsFrequency: Float = 0.85f
    var waterTint: FloatArray = floatArrayOf(0.36f, 0.86f, 0.97f) // ~#5CDBF7 crystal cyan

    /** Round03 shared volumetric parameters (defined here so R02 modules already share the source). */
    var volumetricEnabled: Boolean = true
    var volumetricStrength: Float = 0.7f
    var volumetricSteps: Int = 8
    var bubbleDensity: Float = 20f
    var bubblesEnabled: Boolean = true

    /**
     * R05-B05 unified wave field: the SAME Gerstner waves drive the GPU surface displacement,
     * surface normal, caustics and volumetric ingress. Exposed as vec4 uniforms:
     *   dir.xy = direction, dir.z = steepness, dir.w = wavelength.
     * waveSpeedScale multiplies each wave's angular speed; waveSeedPhase offsets all phases.
     * GPU reads water-surface base height from surface.baseHeight (no more hardcoded 4.0, B01).
     */
    val waveSpeedScale: Float = 1.0f
    val waveSeedPhase: Float = 0f
    val waveBaseY: Float get() = surface.baseHeight
    fun waveVec4(index: Int): FloatArray {
        val w = surface.waves[index]
        return floatArrayOf(w.directionX, w.directionZ, w.steepness, w.wavelength)
    }

    /** Deterministic scene seed is shared by waves, floor and bubbles (R05-B12 seed contract). */
    var sceneSeed: Long = seed

    fun opticalConfig(): Map<String, Any> = mapOf(
        "detail_normal" to detailNormalStrength,
        "fresnel_strength" to fresnelStrength,
        "refraction_strength" to refractionStrength,
        "specular_strength" to specularStrength,
        "caustics_strength" to causticsStrength,
        "caustics_frequency" to causticsFrequency,
        "water_tint" to waterTint.toList(),
        "water_ior" to com.yujian.ai.backgrounddemo.scene3d.optics.WaterOpticsMath.IOR_WATER,
        "sigma_a" to medium.sigmaA.toList(),
        "sigma_s" to medium.sigmaS.toList(),
        "clarity" to medium.clarity,
    )

    fun updateScene(timeSeconds: Float, aspect: Float) {
        camera.setAspect(aspect)
        if (driftEnabled) {
            val dx = sin(timeSeconds * driftFrequency * 2f * Math.PI.toFloat()) * driftAmplitude
            camera.setDebugPose(offsetX = dx, pitchDeg = sin(timeSeconds * driftFrequency * Math.PI.toFloat()) * 0.6f)
        } else {
            camera.setDebugPose(0f, 0f)
        }
    }

    fun setLight(direction: Vec3, color: FloatArray, intensity: Float) {
        lightDirection = direction.normalized()
        lightColor = color.copyOf()
        lightIntensity = intensity.coerceIn(0f, 4f)
    }

    fun sceneConfig(): Map<String, Any> = mapOf(
        "seed" to seed,
        "world_width" to surface.widthWorld,
        "world_depth" to surface.depthWorld,
        "water_height" to (surface.baseHeight - floor.baseHeight),
        "camera_fov_deg" to camera.config.fovDegrees,
        "camera_eye" to listOf(camera.eyePosition.x, camera.eyePosition.y, camera.eyePosition.z),
        "surface_grid" to surfaceGridN,
        "floor_grid" to floorGridN,
        "light_direction" to listOf(lightDirection.x, lightDirection.y, lightDirection.z),
        "sigma_a" to medium.sigmaA.toList(),
        "sigma_s" to medium.sigmaS.toList(),
    )
}
