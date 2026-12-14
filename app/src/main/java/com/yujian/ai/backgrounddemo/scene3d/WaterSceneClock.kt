package com.yujian.ai.backgrounddemo.scene3d

import com.yujian.ai.backgrounddemo.clock.AmbientWaterClock

/**
 * Unified scene clock for all V2 modules (surface waves, caustics, volumetric light, bubbles, drift).
 * Wraps the V1 AmbientWaterClock so pause/resume/reset semantics stay identical; V2 adds a
 * deterministic time "freeze" value used by static screenshots and fixed-seed comparison.
 */
class WaterSceneClock {
    private val delegate = AmbientWaterClock()
    private var manualTime: Float? = null

    val isFrozen: Boolean get() = manualTime != null

    fun elapsedSeconds(frameTimeNanos: Long, motionEnabled: Boolean): Float =
        manualTime ?: delegate.elapsedSeconds(frameTimeNanos, motionEnabled)

    /** Freeze the scene at an explicit time (used for static evidence capture). */
    fun freezeAt(seconds: Float) { manualTime = seconds.coerceAtLeast(0f) }
    fun unfreeze() { manualTime = null }

    fun pause(frameTimeNanos: Long) = delegate.pause(frameTimeNanos)
    fun resume(frameTimeNanos: Long) = delegate.resume(frameTimeNanos)
    fun reset() { delegate.reset(); manualTime = null }
}
