package com.yujian.ai.backgrounddemo.scene3d.quality

import com.yujian.ai.backgrounddemo.scene3d.telemetry.FramebufferContract

/**
 * Observable, recoverable, hysteresis-based quality ladder (task §10.4).
 * Q0-Q6 ALWAYS keep real 3D geometry; Q7 is compatibility/failure fallback to V1.
 * Records actual path, reason, entry/exit time, recovery conditions.
 */
enum class WaterQuality(val level: Int, val label: String, val isReal3D: Boolean) {
    Q0(0, "Q0_FULL_3D", true),
    Q1(1, "Q1_LOWER_VOL_STEPS", true),
    Q2(2, "Q2_LOWER_VOL_FBO", true),
    Q3(3, "Q3_CHEAP_CAUSTICS", true),
    Q4(4, "Q4_SIMPLE_DETAIL_NORMAL", true),
    Q5(5, "Q5_FEWER_BUBBLES", true),
    Q6(6, "Q6_SIMPLIFIED_LOD", true),
    Q7(7, "Q7_V1_FALLBACK", false);

    companion object { fun from(level: Int) = entries.getOrNull(level) ?: Q0 }
}

data class QualityTransition(
    val from: WaterQuality,
    val to: WaterQuality,
    val reason: String,
    val atNanos: Long,
)

class WaterQualityController {
    var current: WaterQuality = WaterQuality.Q0
        private set
    private val transitions = mutableListOf<QualityTransition>()
    private var highWindows = 0
    private var healthyWindows = 0

    /** Evaluate one window. p95 present time drives downgrade; recovered windows drive upgrade. */
    fun evaluate(p95PresentMs: Float, budgetMs: Float, autoEnabled: Boolean, nowNanos: Long): WaterQuality {
        if (!autoEnabled) {
            if (current != WaterQuality.Q0) transition(WaterQuality.Q0, "auto-disabled", nowNanos)
            highWindows = 0; healthyWindows = 0
            return current
        }
        if (p95PresentMs > budgetMs * 1.15f) {
            highWindows++; healthyWindows = 0
            if (highWindows >= 2 && current.level < WaterQuality.Q7.level) {
                transition(WaterQuality.from(current.level + 1), "p95=$p95PresentMs > budget=$budgetMs", nowNanos)
                highWindows = 0
            }
        } else if (p95PresentMs < budgetMs * 0.72f && current.level > 0) {
            healthyWindows++; highWindows = 0
            if (healthyWindows >= 6) {
                transition(WaterQuality.from(current.level - 1), "recovered p95=$p95PresentMs", nowNanos)
                healthyWindows = 0
            }
        } else { highWindows = 0; healthyWindows = 0 }
        return current
    }

    private fun transition(to: WaterQuality, reason: String, now: Long) {
        transitions.add(QualityTransition(current, to, reason, now))
        current = to
    }

    /** Concrete parameters applied for the current tier (still real 3D for Q0-Q6). */
    fun effectiveParams(): QualityParams = when (current) {
        WaterQuality.Q0 -> QualityParams(16, 1.0f, 24, 40, 64, 48)
        WaterQuality.Q1 -> QualityParams(8, 1.0f, 24, 40, 64, 48)
        WaterQuality.Q2 -> QualityParams(8, 0.5f, 24, 40, 64, 48)
        WaterQuality.Q3 -> QualityParams(8, 0.5f, 12, 40, 64, 48)
        WaterQuality.Q4 -> QualityParams(8, 0.5f, 12, 40, 64, 48, detailNormal = 0f)
        WaterQuality.Q5 -> QualityParams(8, 0.5f, 12, 20, 64, 48, detailNormal = 0f)
        WaterQuality.Q6 -> QualityParams(4, 0.25f, 8, 16, 32, 32, detailNormal = 0f)
        WaterQuality.Q7 -> QualityParams(4, 0.25f, 4, 0, 32, 32, detailNormal = 0f, useV1Fallback = true)
    }

    fun isReal3D(): Boolean = current.isReal3D
    fun transitions(): List<QualityTransition> = transitions.toList()
    fun reset() { current = WaterQuality.Q0; transitions.clear(); highWindows = 0; healthyWindows = 0 }

    data class QualityParams(
        val volumetricSteps: Int,
        val volumetricScale: Float,
        val causticCost: Int,
        val bubbleCount: Int,
        val surfaceGrid: Int,
        val floorGrid: Int,
        val detailNormal: Float = 0.55f,
        val useV1Fallback: Boolean = false,
    )
}
