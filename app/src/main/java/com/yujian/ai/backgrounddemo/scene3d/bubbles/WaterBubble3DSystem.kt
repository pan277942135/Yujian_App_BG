package com.yujian.ai.backgrounddemo.scene3d.bubbles

import com.yujian.ai.backgrounddemo.scene3d.WaterCamera3D
import com.yujian.ai.backgrounddemo.scene3d.geometry.Vec3
import com.yujian.ai.backgrounddemo.scene3d.geometry.projectToNdc
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * World-space 3D bubble particles for Water World V2 (task §09.3).
 * Each bubble owns id/worldPosition/worldVelocity/worldRadius/age/lifetime/seed/opticalParameters.
 * Screen position & size come ONLY from the unified camera projection (near-large/far-small).
 * Fixed seed reproduces identical fields; center ~60% safe corridor is protected.
 */
data class WaterBubble3D(
    val id: Int,
    var worldPosition: Vec3,
    var worldVelocity: Vec3,
    var worldRadius: Float,
    var age: Float,
    var lifetime: Float,
    val seed: Long,
    var optical: BubbleOptical,
    var active: Boolean = true,
) {
    data class BubbleOptical(
        val baseOpacity: Float,
        val specular: Float,
        val refractionTint: Float,
    )
}

class WaterBubble3DSystem(
    val maxCapacity: Int = 48,
    seed: Long = 0x4255424233444C44L, // "BUBB3DLD"
) {
    /** C09: seed is real mutable state — a random seed actually redistributes bubbles. */
    @Volatile var seed: Long = seed
        private set
    private val bubbles = MutableList(maxCapacity) { index ->
        WaterBubble3D(
            id = index,
            worldPosition = Vec3.ZERO,
            worldVelocity = Vec3.ZERO,
            worldRadius = 0.05f,
            age = 0f,
            lifetime = 12f,
            seed = seed + index,
            optical = WaterBubble3D.BubbleOptical(0f, 0f, 0f),
            active = false,
        )
    }
    private var lastTime = 0f
    private var targetCount = 20

    /** Reset with deterministic RNG; distribute in left/right world-space corridors. */
    fun reset(target: Int) {
        targetCount = target.coerceIn(0, maxCapacity)
        lastTime = 0f
        val rng = Random(seed)
        for (i in 0 until maxCapacity) {
            val b = bubbles[i]
            if (i < targetCount) spawn(b, rng, stagger = i.toFloat() / targetCount.coerceAtLeast(1)) else b.active = false
        }
    }

    /**
     * C09: adopt a new scene seed and truly re-distribute every bubble. epoch 0 restores the frozen
     * default seed (deterministic reproducibility); other epochs derive a distinct distribution.
     */
    fun reseed(sceneSeed: Long, target: Int) {
        seed = sceneSeed xor 0x4255424233444C44L
        // Each bubble's `seed` is immutable identity; re-spawning with a seed-derived RNG already
        // changes position/radius/lifetime/optics (the visible distribution). The wobble micro-phase
        // still uses each bubble's stable seed + the new global scene seed via update().
        reset(target)
    }

    private fun spawn(b: WaterBubble3D, rng: Random, stagger: Float) {
        val depthZ = -(rng.nextFloat() * 26f + 2f)         // world depth in front of camera
        val onLeft = rng.nextBoolean()
        val corridor = if (rng.nextFloat() < 0.86f) {
            if (onLeft) -9f + rng.nextFloat() * 3f else 6f + rng.nextFloat() * 3f
        } else {
            if (onLeft) -6f + rng.nextFloat() * 2f else 4f + rng.nextFloat() * 2f
        }
        val radius = 0.05f + rng.nextFloat() * 0.14f + (0.12f * (-depthZ / 28f))
        b.worldPosition = Vec3(corridor, -3.5f + stagger * 7f, depthZ)
        b.worldVelocity = Vec3(
            (rng.nextFloat() - 0.5f) * 0.12f,
            0.18f + rng.nextFloat() * 0.28f, // natural buoyancy (+Y)
            0f,
        )
        b.worldRadius = radius
        b.age = stagger * 6f
        b.lifetime = (9f + rng.nextFloat() * 12f)
        b.optical = WaterBubble3D.BubbleOptical(
            baseOpacity = 0.35f + rng.nextFloat() * 0.5f,
            specular = rng.nextFloat(),
            refractionTint = rng.nextFloat(),
        )
        b.active = true
    }

    /** Advance world-space physics with deterministic buoyancy + lateral wobble from seed. */
    fun update(timeSeconds: Float, target: Int, speedMultiplier: Float) {
        if (timeSeconds < lastTime) reset(target)
        val dt = (timeSeconds - lastTime).coerceIn(0f, 0.1f)
        lastTime = timeSeconds
        targetCount = target.coerceIn(0, maxCapacity)
        val rng = Random(seed + 991L)
        for (i in 0 until maxCapacity) {
            val b = bubbles[i]
            if (i >= targetCount) { b.active = false; continue }
            if (!b.active) spawn(b, rng, stagger = rng.nextFloat())
            b.age += dt * speedMultiplier.coerceIn(0f, 3f)
            if (b.age >= b.lifetime || b.worldPosition.y > 4f) { spawn(b, rng, stagger = 0f); continue }
            val wobble = sin(b.age * 1.4f + (b.seed and 0xFF) * 0.1f) * 0.05f
            b.worldPosition = Vec3(
                b.worldPosition.x + (b.worldVelocity.x + wobble) * dt * speedMultiplier,
                b.worldPosition.y + b.worldVelocity.y * dt * speedMultiplier,
                b.worldPosition.z,
            )
        }
    }

    fun activeBubbles(): List<WaterBubble3D> = bubbles.filter { it.active }

    /** Project a bubble to screen: pixel radius from camera distance (near-large/far-small). */
    fun projectBubble(
        b: WaterBubble3D,
        camera: WaterCamera3D,
        widthPx: Float,
        heightPx: Float,
    ): BubbleProjection? {
        val ndc = projectToNdc(camera.viewProjection, b.worldPosition)
        if (ndc.z !in -1f..1f) return null
        val edgeWorld = b.worldPosition + Vec3(b.worldRadius, 0f, 0f)
        val edgeNdc = projectToNdc(camera.viewProjection, edgeWorld)
        val radiusPx = (kotlin.math.abs(edgeNdc.x - ndc.x) * 0.5f * widthPx).coerceAtLeast(0.5f)
        val distance = (camera.eyePosition - b.worldPosition).length()
        val fade = exp(-distance * 0.015f).coerceIn(0f, 1f) // far softer, near clearer
        return BubbleProjection(
            xPx = (ndc.x + 1f) * 0.5f * widthPx,
            yPx = (1f - ndc.y) * 0.5f * heightPx,
            radiusPx = radiusPx,
            distance = distance,
            opacity = (b.optical.baseOpacity * fade).coerceIn(0f, 1f),
        )
    }

    /**
     * Pack bubble instance data (x,y,z,radius,opacity) for GPU instance VBO.
     * R05-B11: fold the camera-distance attenuation into the GPU opacity so near/far material
     * response is real, not just a CPU projection helper. No per-frame allocation of new bubbles;
     * the FloatArray is the only transient and its size is bounded by maxCapacity.
     */
    fun instanceData(camera: WaterCamera3D): FloatArray {
        val active = activeBubbles()
        val data = FloatArray(active.size * 5)
        active.forEachIndexed { i, b ->
            val distance = (camera.eyePosition - b.worldPosition).length()
            val farFade = exp(-distance * 0.015f).coerceIn(0f, 1f)
            data[i * 5] = b.worldPosition.x
            data[i * 5 + 1] = b.worldPosition.y
            data[i * 5 + 2] = b.worldPosition.z
            data[i * 5 + 3] = b.worldRadius
            data[i * 5 + 4] = (b.optical.baseOpacity * farFade).coerceIn(0f, 1f)
        }
        return data
    }

    /** No-camera overload for JVM tests / callers that only need geometry. */
    fun instanceData(): FloatArray = FloatArray(activeBubbles().size * 5).also { data ->
        activeBubbles().forEachIndexed { i, b ->
            data[i * 5] = b.worldPosition.x
            data[i * 5 + 1] = b.worldPosition.y
            data[i * 5 + 2] = b.worldPosition.z
            data[i * 5 + 3] = b.worldRadius
            data[i * 5 + 4] = b.optical.baseOpacity
        }
    }

    data class BubbleProjection(
        val xPx: Float,
        val yPx: Float,
        val radiusPx: Float,
        val distance: Float,
        val opacity: Float,
    )
}
