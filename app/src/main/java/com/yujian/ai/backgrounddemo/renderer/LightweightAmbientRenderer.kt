package com.yujian.ai.backgrounddemo.renderer

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import com.yujian.ai.backgrounddemo.geometry.GlobalWaterViewportTransform
import com.yujian.ai.backgrounddemo.model.DegradationLevel
import com.yujian.ai.backgrounddemo.model.WaterRenderParameters
import com.yujian.ai.backgrounddemo.model.WaterRenderPath
import com.yujian.ai.backgrounddemo.model.WaterTabId
import com.yujian.ai.backgrounddemo.physics.WaterBubble

/**
 * Tab 01: 01 轻量自然微动 (LIGHTWEIGHT AMBIENT)
 * - Clean Plate static background (no AGSL, no extra offscreen buffers)
 * - Single-layer Canvas bubbles rising gently along outer water corridors
 * - Locked 60 FPS target across API 24-36
 */
class LightweightAmbientRenderer : WaterRenderer {
    override val tabId: WaterTabId = WaterTabId.TAB01

    override fun resolveRenderPath(
        apiLevel: Int,
        shaderReady: Boolean,
        compareMasterOnly: Boolean,
        degradationLevel: DegradationLevel,
    ): WaterRenderPath = when {
        compareMasterOnly -> WaterRenderPath.ORIGINAL_MASTER_STATIC
        degradationLevel == DegradationLevel.STATIC_FALLBACK -> WaterRenderPath.DEGRADED_STATIC_SAFETY
        else -> WaterRenderPath.TAB01_CANVAS_AMBIENT
    }

    override fun buildRenderEffect(
        apiLevel: Int,
        viewport: GlobalWaterViewportTransform,
        parameters: WaterRenderParameters,
        elapsedSeconds: Float,
        heroBubbles: List<WaterBubble>,
        degradationLevel: DegradationLevel,
        compareMasterOnly: Boolean,
    ): RenderEffect? = null // Tab 01 intentionally uses zero full-screen AGSL

    override fun DrawScope.drawOverlay(
        viewport: GlobalWaterViewportTransform,
        parameters: WaterRenderParameters,
        bubbles: List<WaterBubble>,
        degradationLevel: DegradationLevel,
        compareMasterOnly: Boolean,
        agslActive: Boolean,
    ) {
        if (compareMasterOnly || !parameters.bubblesEnabled) return
        if (degradationLevel == DegradationLevel.STATIC_FALLBACK) return

        val widthScale = (viewport.viewportWidth / 390f).coerceIn(0.8f, 1.8f)
        val simplified = degradationLevel.level >= DegradationLevel.SIMPLIFY_BUBBLE_SPECULAR.level

        for (i in bubbles.indices) {
            val b = bubbles[i]
            if (!b.active || b.opacity <= 0.01f) continue
            val (vx, vy) = viewport.normalizedMasterToViewport(b.normalizedX, b.normalizedY)
            val radiusPx = (b.radiusDp * density * 0.44f * widthScale).coerceAtLeast(2.2f)
            val center = Offset(vx, vy)
            val alpha = b.opacity

            // Subtle translucent body fill
            drawCircle(
                color = Color(0xFFD9F7FF).copy(alpha = alpha * 0.18f),
                radius = radiusPx,
                center = center,
            )
            // Soft outer water-film rim
            drawCircle(
                color = Color(0xFFFFFFFF).copy(alpha = alpha * 0.56f),
                radius = radiusPx,
                center = center,
                style = Stroke(width = (radiusPx * 0.11f).coerceIn(0.9f, 2.2f)),
            )
            if (!simplified) {
                // Crisp upper-right specular catchlight matching sun direction
                drawCircle(
                    color = Color.White.copy(alpha = alpha * 0.78f),
                    radius = (radiusPx * 0.24f).coerceAtLeast(0.8f),
                    center = Offset(vx + radiusPx * 0.34f, vy - radiusPx * 0.34f),
                )
            }
        }
    }
}
