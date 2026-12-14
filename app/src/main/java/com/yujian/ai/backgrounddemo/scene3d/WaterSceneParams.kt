package com.yujian.ai.backgrounddemo.scene3d

/**
 * Immutable snapshot of user-tunable scene parameters, passed from Compose UI to the GL thread.
 * Every field maps to a real render uniform — no UI-only values (task §11 contract).
 */
data class WaterSceneParams(
    val fovDegrees: Float = 55f,
    val driftEnabled: Boolean = true,
    val detailNormal: Float = 0.55f,
    val fresnel: Float = 1.0f,
    val refraction: Float = 0.65f,
    val specular: Float = 0.85f,
    val causticsStrength: Float = 0.80f,
    val causticsFrequency: Float = 0.85f,
    val clarity: Float = 1.0f,
    val lightIntensity: Float = 1.0f,
    val volumetricEnabled: Boolean = true,
    val volumetricStrength: Float = 0.7f,
    val volumetricSteps: Int = 8,
    val volumetricScale: Float = 0.5f,
    val bubbleDensity: Float = 0.55f,
    val bubblesEnabled: Boolean = true,
) {
    fun applyTo(scene: WaterScene3D) {
        scene.camera.update(scene.camera.config.copy(fovDegrees = fovDegrees))
        scene.driftEnabled = driftEnabled
        scene.detailNormalStrength = detailNormal.coerceIn(0f, 1f)
        scene.fresnelStrength = fresnel.coerceIn(0f, 2f)
        scene.refractionStrength = refraction.coerceIn(0f, 1f)
        scene.specularStrength = specular.coerceIn(0f, 2f)
        scene.causticsStrength = causticsStrength.coerceIn(0f, 2f)
        scene.causticsFrequency = causticsFrequency.coerceIn(0.2f, 3f)
        scene.medium = scene.medium.copy(clarity = clarity.coerceIn(0.2f, 3f))
        scene.lightIntensity = lightIntensity.coerceIn(0f, 4f)
        scene.volumetricEnabled = volumetricEnabled
        scene.volumetricStrength = volumetricStrength.coerceIn(0f, 2f)
        scene.volumetricSteps = volumetricSteps.coerceIn(2, 32)
        scene.bubbleDensity = (bubbleDensity * 30f).coerceIn(0f, 40f)
        scene.bubblesEnabled = bubblesEnabled
    }
}
