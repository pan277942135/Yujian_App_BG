package com.yujian.ai.backgrounddemo.scene3d

import com.yujian.ai.backgrounddemo.scene3d.geometry.Mat4
import com.yujian.ai.backgrounddemo.scene3d.geometry.Ray
import com.yujian.ai.backgrounddemo.scene3d.geometry.Vec3
import com.yujian.ai.backgrounddemo.scene3d.geometry.reconstructWorldRay
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/**
 * Unified perspective camera for Water World V2.
 *
 * Single source of truth for spatial projection: surface, floor, bubbles, caustics and volumetric
 * light all consume this camera. Debug translation/pitch produce measurable parallax (G01 evidence).
 * Matrices are cached per (aspect, pose) to avoid per-frame allocation in the hot path.
 */
data class WaterCameraConfig(
    val fovDegrees: Float = 55f,       // search range 50..60
    val near: Float = 0.1f,
    val far: Float = 60f,
    val aspect: Float = 9f / 20f,      // responsive; updated on viewport change
    val eye: Vec3 = Vec3(0f, -1f, 12f),
    val target: Vec3 = Vec3(0f, -0.6f, 0f),
    val debugOffsetX: Float = 0f,      // debug parallax: camera lateral shift
    val debugPitchDeg: Float = 0f,     // debug parallax: ± pitch
) {
    fun bounded(): WaterCameraConfig = copy(
        fovDegrees = fovDegrees.coerceIn(35f, 85f),
        near = near.coerceIn(0.01f, 1f),
        far = far.coerceIn(10f, 200f),
        aspect = if (aspect > 0f) aspect else 9f / 20f,
    )
}

class WaterCamera3D(config: WaterCameraConfig = WaterCameraConfig()) {

    @Volatile
    var config: WaterCameraConfig = config.bounded()
        private set

    // Cached matrices for the current pose
    @Volatile
    lateinit var view: Mat4
        private set
    @Volatile
    lateinit var projection: Mat4
        private set
    @Volatile
    lateinit var viewProjection: Mat4
        private set
    @Volatile
    lateinit var inverseViewProjection: Mat4
        private set

    @Volatile
    var eyePosition: Vec3 = Vec3.ZERO
        private set

    init { update(config) }

    fun update(newConfig: WaterCameraConfig) {
        val c = newConfig.bounded()
        config = c

        // Apply debug parallax offsets on top of the base pose.
        val baseEye = c.eye
        val baseTarget = c.target
        val pitchRad = Math.toRadians(c.debugPitchDeg.toDouble()).toFloat()
        val movedEye = Vec3(baseEye.x + c.debugOffsetX, baseEye.y, baseEye.z)
        // Pitch: rotate target around eye on the horizontal axis (Y offset by tan of pitch).
        val dz = baseTarget.z - movedEye.z
        val pitchedTarget = Vec3(
            baseTarget.x + c.debugOffsetX,
            baseTarget.y + dz * tan(pitchRad) * -1f,
            baseTarget.z,
        )
        eyePosition = movedEye

        view = Mat4.lookAt(movedEye, pitchedTarget, Vec3.UP)
        projection = Mat4.perspective(
            Math.toRadians(c.fovDegrees.toDouble()).toFloat(),
            c.aspect,
            c.near,
            c.far,
        )
        viewProjection = projection * view
        inverseViewProjection = viewProjection.inverse()
    }

    fun setAspect(aspect: Float) = update(config.copy(aspect = aspect))

    fun setDebugPose(offsetX: Float, pitchDeg: Float) =
        update(config.copy(debugOffsetX = offsetX, debugPitchDeg = pitchDeg))

    fun projectWorld(world: Vec3): Vec3 =
        com.yujian.ai.backgrounddemo.scene3d.geometry.projectToNdc(viewProjection, world)

    fun unprojectNdc(ndc: Vec3): Vec3 =
        com.yujian.ai.backgrounddemo.scene3d.geometry.unprojectFromNdc(inverseViewProjection, ndc)

    /** Build a world-space view ray through an NDC screen point. */
    fun rayThrough(ndcX: Float, ndcY: Float): Ray =
        reconstructWorldRay(inverseViewProjection, eyePosition, ndcX, ndcY)

    /** Linear eye-space depth for an NDC z sample. */
    fun linearDepth(ndcZ: Float): Float = Mat4.linearizeDepth(ndcZ, config.near, config.far)

    /** NDC -> viewport pixel coords (px origin top-left). */
    fun ndcToViewport(ndc: Vec3, widthPx: Float, heightPx: Float): Pair<Float, Float> =
        ((ndc.x + 1f) * 0.5f * widthPx) to ((1f - ndc.y) * 0.5f * heightPx)

    /** World point -> viewport pixels, with behind-camera rejection flag. */
    fun projectToViewport(world: Vec3, widthPx: Float, heightPx: Float): ScreenProjection {
        val eye = eyePosition
        val ndc = projectWorld(world)
        val inFront = (world.z < eye.z + config.far) && ndc.z in -1f..1f
        val (px, py) = ndcToViewport(ndc, widthPx, heightPx)
        return ScreenProjection(px, py, ndc.z, inFront)
    }

    /** Flatten matrices for glUniformMatrix4fv. */
    fun viewArray(): FloatArray = view.data
    fun projectionArray(): FloatArray = projection.data
    fun viewProjectionArray(): FloatArray = viewProjection.data
    fun inverseViewProjectionArray(): FloatArray = inverseViewProjection.data
}

data class ScreenProjection(
    val xPx: Float,
    val yPx: Float,
    val ndcZ: Float,
    val inFront: Boolean,
)
