package com.yujian.ai.backgrounddemo.renderer

import android.os.Build
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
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
 * Tab 03: 03 高保真实时光学 (Visual Ceiling Lab)
 * - Continuous dual-field AGSL refraction + surface/bottom caustics + volumetric sun rays
 * - Top 8 near-field hero bubbles shaded directly inside AGSL with Prismal dome refraction & Fresnel rim
 * - Remaining far/mid/near bubbles rendered smoothly via Canvas depth layers
 * - Supports dynamic resolution scaling and 7-stage degradation fallback
 */
class AdvancedRealtimeOpticsRenderer(
    private val agslProgram: GlobalWaterAgslProgram?,
) : WaterRenderer {
    override val tabId: WaterTabId = WaterTabId.TAB03

    override fun resolveRenderPath(
        apiLevel: Int,
        shaderReady: Boolean,
        compareMasterOnly: Boolean,
        degradationLevel: DegradationLevel,
    ): WaterRenderPath = when {
        compareMasterOnly -> WaterRenderPath.ORIGINAL_MASTER_STATIC
        degradationLevel == DegradationLevel.STATIC_FALLBACK -> WaterRenderPath.DEGRADED_STATIC_SAFETY
        apiLevel >= Build.VERSION_CODES.TIRAMISU && shaderReady && agslProgram != null ->
            WaterRenderPath.TAB03_API33_AGSL_FULL
        else -> WaterRenderPath.TAB03_API24_CANVAS_FALLBACK
    }

    override fun buildRenderEffect(
        apiLevel: Int,
        viewport: GlobalWaterViewportTransform,
        parameters: WaterRenderParameters,
        elapsedSeconds: Float,
        heroBubbles: List<WaterBubble>,
        degradationLevel: DegradationLevel,
        compareMasterOnly: Boolean,
    ): RenderEffect? {
        if (compareMasterOnly || degradationLevel == DegradationLevel.STATIC_FALLBACK) return null
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            apiLevel < Build.VERSION_CODES.TIRAMISU ||
            agslProgram == null
        ) {
            return null
        }
        if (!parameters.sunlightEnabled && !parameters.causticsEnabled &&
            !parameters.refractionEnabled && !parameters.bubblesEnabled
        ) {
            return null
        }
        agslProgram.update(viewport, parameters, elapsedSeconds, heroBubbles, degradationLevel)
        return agslProgram.composeRenderEffect()
    }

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
        val agslHandlesHero = agslActive &&
            degradationLevel.level < DegradationLevel.SIMPLIFY_BUBBLE_SPECULAR.level
        val heroCountHandledInShader = if (agslHandlesHero) 8 else 0

        // Hero bubbles (top 8 by depth) are refracted in AGSL when API 33+ AGSL is active;
        // remaining depth bubbles render on Canvas so density > 8 remains lush and layered.
        val sortedByDepth = bubbles.sortedByDescending { it.depth }
        for (idx in sortedByDepth.indices) {
            if (idx < heroCountHandledInShader) continue
            val b = sortedByDepth[idx]
            if (!b.active || b.opacity <= 0.01f) continue

            val (vx, vy) = viewport.normalizedMasterToViewport(b.normalizedX, b.normalizedY)
            val radiusPx = (b.radiusDp * density * 0.43f * widthScale * (0.76f + b.depth * 0.45f))
                .coerceAtLeast(2.0f)
            val center = Offset(vx, vy)
            val sunBoost = 1f + b.sunlightExposure * 0.40f
            val alpha = (b.opacity * (0.65f + b.depth * 0.35f)).coerceIn(0f, 0.96f)

            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0x0EE8FDFF),
                        Color(0x2ED4F8FF),
                        Color(0x70FFFFFF).copy(alpha = (0.42f * alpha * sunBoost).coerceAtMost(0.82f)),
                    ),
                    center = Offset(vx - radiusPx * 0.18f, vy + radiusPx * 0.18f),
                    radius = radiusPx * 1.04f,
                ),
                radius = radiusPx,
                center = center,
            )
            drawCircle(
                color = Color.White.copy(alpha = (alpha * 0.68f * sunBoost).coerceAtMost(0.95f)),
                radius = radiusPx,
                center = center,
                style = Stroke(width = (radiusPx * 0.10f).coerceIn(0.9f, 2.4f)),
            )
            drawCircle(
                color = Color.White.copy(alpha = (alpha * 0.85f * sunBoost).coerceAtMost(1f)),
                radius = (radiusPx * 0.23f).coerceAtLeast(0.85f),
                center = Offset(vx + radiusPx * 0.35f, vy - radiusPx * 0.35f),
            )
        }
    }
}
