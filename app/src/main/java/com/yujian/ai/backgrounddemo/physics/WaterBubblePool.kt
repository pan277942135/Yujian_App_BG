package com.yujian.ai.backgrounddemo.physics

import com.yujian.ai.backgrounddemo.geometry.GlobalWaterViewportTransform
import com.yujian.ai.backgrounddemo.model.SeedMode
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/**
 * Mutable pooled bubble instance to avoid per-frame object allocation.
 */
data class WaterBubble(
    var id: Int = 0,
    var normalizedX: Float = 0f,
    var normalizedY: Float = 1f,
    var baseX: Float = 0f,
    var radiusDp: Float = 6f,
    var velocityY: Float = 0.08f,
    var driftAmplitude: Float = 0.014f,
    var driftFrequency: Float = 1.2f,
    var baseOpacity: Float = 0.7f,
    var opacity: Float = 0f,
    var depth: Float = 0.5f,          // 0f = far, 0.5f = mid, 1f = near
    var phase: Float = 0f,
    var lifetime: Float = 12f,
    var age: Float = 0f,
    var rotationRad: Float = 0f,
    var rotationSpeed: Float = 0.25f,
    var sunlightExposure: Float = 0f,
    var seed: Long = 0L,
    var active: Boolean = false,
) {
    val depthLayer: Int
        get() = when {
            depth < 0.34f -> 0 // Far
            depth < 0.67f -> 1 // Mid
            else -> 2          // Near
        }
}

/**
 * Fixed-capacity object pool governing bubble lifecycle, safe center-corridor distribution,
 * bottom spawning, lateral water drift, top fade-out, and deterministic capture seeding.
 */
class WaterBubblePool(
    val maxCapacity: Int = 40,
) {
    private val pool = Array(maxCapacity) { index -> WaterBubble(id = index) }
    private var rng = Random(DETERMINISTIC_SEED)
    private var lastElapsedSeconds: Float = 0f
    private var seedMode: SeedMode = SeedMode.DETERMINISTIC
    private var targetActiveCount: Int = 10

    fun activeBubblesSnapshot(): List<WaterBubble> = pool.filter { it.active }

    fun forEachActive(block: (WaterBubble) -> Unit) {
        for (i in 0 until maxCapacity) {
            val b = pool[i]
            if (b.active) block(b)
        }
    }

    fun forEachActiveInLayer(layer: Int, block: (WaterBubble) -> Unit) {
        for (i in 0 until maxCapacity) {
            val b = pool[i]
            if (b.active && b.depthLayer == layer) block(b)
        }
    }

    fun activeCount(): Int {
        var count = 0
        for (i in 0 until maxCapacity) {
            if (pool[i].active) count++
        }
        return count
    }

    fun reset(
        seedMode: SeedMode,
        targetCount: Int,
        viewport: GlobalWaterViewportTransform? = null,
    ) {
        this.seedMode = seedMode
        this.targetActiveCount = targetCount.coerceIn(0, maxCapacity)
        this.lastElapsedSeconds = 0f
        this.rng = if (seedMode == SeedMode.DETERMINISTIC) {
            Random(DETERMINISTIC_SEED)
        } else {
            Random(System.nanoTime())
        }
        for (i in 0 until maxCapacity) {
            val b = pool[i]
            if (i < this.targetActiveCount) {
                spawnBubble(b, initialStagger = true, staggerIndex = i, total = this.targetActiveCount)
                updateDerivedState(b, viewport)
            } else {
                b.active = false
            }
        }
    }

    fun update(
        elapsedSeconds: Float,
        targetCount: Int,
        speedMultiplier: Float,
        viewport: GlobalWaterViewportTransform? = null,
    ) {
        val clampedTarget = targetCount.coerceIn(0, maxCapacity)
        if (elapsedSeconds < lastElapsedSeconds) {
            // Clock was reset
            reset(seedMode, clampedTarget, viewport)
        }
        val dt = (elapsedSeconds - lastElapsedSeconds).coerceIn(0f, 0.1f)
        lastElapsedSeconds = elapsedSeconds

        // Adjust active pool size smoothly without recreating existing bubbles
        if (clampedTarget != targetActiveCount) {
            targetActiveCount = clampedTarget
            for (i in 0 until maxCapacity) {
                val b = pool[i]
                if (i < targetActiveCount && !b.active) {
                    spawnBubble(b, initialStagger = false, staggerIndex = i, total = targetActiveCount)
                    updateDerivedState(b, viewport)
                } else if (i >= targetActiveCount) {
                    b.active = false
                }
            }
        }

        if (dt <= 0f) return

        val speedScale = speedMultiplier.coerceIn(0.2f, 2.2f)
        for (i in 0 until targetActiveCount) {
            val b = pool[i]
            if (!b.active) {
                spawnBubble(b, initialStagger = false, staggerIndex = i, total = targetActiveCount)
            }
            b.age += dt
            val stepY = b.velocityY * speedScale * dt
            b.normalizedY -= stepY
            val wobble = sin((b.age * b.driftFrequency + b.phase).toDouble()).toFloat()
            b.normalizedX = (b.baseX + wobble * b.driftAmplitude).coerceIn(0.025f, 0.975f)
            b.rotationRad += b.rotationSpeed * dt

            if (b.normalizedY < -0.05f || b.age >= b.lifetime) {
                spawnBubble(b, initialStagger = false, staggerIndex = i, total = targetActiveCount)
            }
            updateDerivedState(b, viewport)
        }
    }

    private fun spawnBubble(
        b: WaterBubble,
        initialStagger: Boolean,
        staggerIndex: Int,
        total: Int,
    ) {
        val bubbleSeed = rng.nextLong()
        val localRng = Random(bubbleSeed)

        val depth = localRng.nextFloat() // 0 = far, 1 = near
        // Keep central ~60% safe corridor clean: 86% spawn in outer left/right corridors,
        // 14% in soft outer transition fringe, never clustering in the central 54%.
        val onLeft = localRng.nextBoolean()
        val bandRoll = localRng.nextFloat()
        val baseX = when {
            onLeft && bandRoll < 0.86f -> 0.04f + localRng.nextFloat() * 0.16f   // 0.04..0.20
            onLeft -> 0.20f + localRng.nextFloat() * 0.05f                      // 0.20..0.25
            bandRoll < 0.86f -> 0.80f + localRng.nextFloat() * 0.16f            // 0.80..0.96
            else -> 0.75f + localRng.nextFloat() * 0.05f                        // 0.75..0.80
        }

        val startY = if (initialStagger && total > 0) {
            // Distribute initial vertical positions naturally along the water column so frame 0 is alive
            val frac = (staggerIndex + 0.35f + localRng.nextFloat() * 0.4f) / total.toFloat()
            0.12f + frac * 0.88f
        } else {
            1.02f + localRng.nextFloat() * 0.12f
        }

        val radiusDp = 2.6f + depth * 7.8f + localRng.nextFloat() * 2.2f
        val velocityY = (0.045f + depth * 0.065f + localRng.nextFloat() * 0.028f)
        val driftAmp = 0.008f + (1f - depth * 0.3f) * localRng.nextFloat() * 0.016f
        val driftFreq = 0.9f + localRng.nextFloat() * 1.4f
        val baseOpacity = 0.34f + depth * 0.46f
        val lifetime = (1.18f / velocityY).coerceIn(7f, 26f)

        b.baseX = baseX
        b.normalizedX = baseX
        b.normalizedY = startY
        b.radiusDp = radiusDp
        b.velocityY = velocityY
        b.driftAmplitude = driftAmp
        b.driftFrequency = driftFreq
        b.baseOpacity = baseOpacity
        b.depth = depth
        b.phase = localRng.nextFloat() * (2f * PI.toFloat())
        b.lifetime = lifetime
        b.age = if (initialStagger) (1f - startY).coerceIn(0f, 0.9f) * lifetime * 0.35f else 0f
        b.rotationRad = localRng.nextFloat() * (2f * PI.toFloat())
        b.rotationSpeed = (localRng.nextFloat() - 0.5f) * 0.7f
        b.seed = bubbleSeed
        b.active = true
    }

    private fun updateDerivedState(
        b: WaterBubble,
        viewport: GlobalWaterViewportTransform?,
    ) {
        val bottomFadeIn = smoothstep(1.04f, 0.88f, b.normalizedY)
        val topFadeOut = smoothstep(-0.02f, 0.16f, b.normalizedY)
        b.opacity = (b.baseOpacity * bottomFadeIn * topFadeOut).coerceIn(0f, 0.95f)
        b.sunlightExposure = viewport?.sunlightExposureAt(b.normalizedX, b.normalizedY) ?: 0f
    }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val denom = edge1 - edge0
        if (kotlin.math.abs(denom) < 1e-6f) return 1f
        val t = ((x - edge0) / denom).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    companion object {
        const val DETERMINISTIC_SEED = 0x59554A494E4C4142L
    }
}
