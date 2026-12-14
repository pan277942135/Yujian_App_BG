package com.yujian.ai.backgrounddemo.clock

/**
 * Independent monotonic clock adapted from YuJian recognition-ui AmbientController.
 * Supports lifecycle pause/resume, explicit reset, and deterministic time queries.
 */
class AmbientWaterClock {
    private var originNanos: Long? = null
    private var pausedAtNanos: Long? = null
    private var pausedAccumulatedNanos: Long = 0L
    private var frozenElapsedSeconds: Float = 0f

    val isPaused: Boolean
        get() = pausedAtNanos != null

    fun elapsedSeconds(frameTimeNanos: Long, motionEnabled: Boolean): Float {
        if (!motionEnabled) return frozenElapsedSeconds
        val origin = originNanos ?: frameTimeNanos.also { originNanos = it }
        val effectiveNow = pausedAtNanos ?: frameTimeNanos
        val elapsed = ((effectiveNow - origin - pausedAccumulatedNanos).coerceAtLeast(0L)) / 1_000_000_000f
        frozenElapsedSeconds = elapsed
        return elapsed
    }

    fun pause(frameTimeNanos: Long) {
        if (pausedAtNanos == null) {
            frozenElapsedSeconds = elapsedSeconds(frameTimeNanos, motionEnabled = true)
            pausedAtNanos = frameTimeNanos
        }
    }

    fun resume(frameTimeNanos: Long) {
        val pausedAt = pausedAtNanos ?: return
        pausedAccumulatedNanos += (frameTimeNanos - pausedAt).coerceAtLeast(0L)
        pausedAtNanos = null
    }

    fun reset() {
        originNanos = null
        pausedAtNanos = null
        pausedAccumulatedNanos = 0L
        frozenElapsedSeconds = 0f
    }
}
