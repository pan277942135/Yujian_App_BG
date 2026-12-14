package com.yujian.ai.backgrounddemo.telemetry

import com.yujian.ai.backgrounddemo.model.DegradationLevel

/**
 * Implements the 7-stage ordered degradation ladder from Section 11.3:
 * 1. Reduce bubble count
 * 2. Simplify bubble specular complexity
 * 3. Lower AGSL resolution
 * 4. Reduce refraction amplitude
 * 5. Disable Tab 03 volumetric pass
 * 6. Switch to 30 FPS cap
 * 7. Fallback to static background
 */
class PerformanceDegradationPolicy {
    var currentLevel: DegradationLevel = DegradationLevel.NONE
        private set

    var transitionCount: Int = 0
        private set

    private var consecutiveHighFrameWindows = 0
    private var consecutiveHealthyWindows = 0

    fun evaluateWindow(
        p95FrameTimeMs: Float,
        targetFpsCap: Int,
        autoDegradeEnabled: Boolean,
    ): DegradationLevel {
        if (!autoDegradeEnabled) {
            if (currentLevel != DegradationLevel.NONE) {
                currentLevel = DegradationLevel.NONE
            }
            consecutiveHighFrameWindows = 0
            consecutiveHealthyWindows = 0
            return currentLevel
        }

        val budgetMs = if (currentLevel.level >= DegradationLevel.CAP_30_FPS.level || targetFpsCap <= 30) {
            33.3f
        } else {
            16.7f
        }

        if (p95FrameTimeMs > budgetMs * 1.15f) {
            consecutiveHighFrameWindows++
            consecutiveHealthyWindows = 0
            if (consecutiveHighFrameWindows >= 2 && currentLevel.level < DegradationLevel.STATIC_FALLBACK.level) {
                currentLevel = DegradationLevel.entries[currentLevel.level + 1]
                transitionCount++
                consecutiveHighFrameWindows = 0
            }
        } else if (p95FrameTimeMs < budgetMs * 0.72f && currentLevel != DegradationLevel.NONE) {
            consecutiveHealthyWindows++
            consecutiveHighFrameWindows = 0
            if (consecutiveHealthyWindows >= 6) {
                currentLevel = DegradationLevel.entries[currentLevel.level - 1]
                transitionCount++
                consecutiveHealthyWindows = 0
            }
        } else {
            consecutiveHighFrameWindows = 0
            consecutiveHealthyWindows = 0
        }
        return currentLevel
    }

    fun reset() {
        currentLevel = DegradationLevel.NONE
        consecutiveHighFrameWindows = 0
        consecutiveHealthyWindows = 0
    }

    fun effectiveBubbleCount(requestedCount: Int): Int = when {
        currentLevel == DegradationLevel.STATIC_FALLBACK -> 0
        currentLevel.level >= DegradationLevel.REDUCE_BUBBLE_COUNT.level ->
            (requestedCount * 0.65f).toInt().coerceAtLeast(4)
        else -> requestedCount
    }
}
