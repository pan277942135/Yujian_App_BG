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
 * Tab 02: 02 2.5D通透水境 (Primary Production Candidate)
 * - Clean Plate + localized AGSL (sunlight breathing, non-tiling bottom caustics, micro-refraction) on API 33+
 * - Automatic graceful Canvas fallback on API 24-32
 * - 3-depth-layer Canvas bubbles (Far / Mid / Near) with sunlight reflection coupling
 */
class OpticalWater25DRenderer(
    private val agslProgram: GlobalWaterAgslProgram?,
) : WaterRenderer {
    override val tabId: WaterTabId = WaterTabId.TAB02

    override fun resolveRenderPath(
        apiLevel: Int,
        shaderReady: Boolean,
        compareMasterOnly: Boolean,
        degradationLevel: DegradationLevel,
    ): WaterRenderPath = when {
        compareMasterOnly -> WaterRenderPath.ORIGINAL_MASTER_STATIC
        degradationLevel == DegradationLevel.STATIC_FALLBACK -> WaterRenderPath.DEGRADED_STATIC_SAFETY
        apiLevel >= Build.VERSION_CODES.TIRAMISU && shaderReady && agslProgram != null ->
            WaterRenderPath.TAB02_API33_AGSL_2_5D
        else -> WaterRenderPath.TAB02_API24_CANVAS_FALLBACK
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
        if (!parameters.sunlightEnabled && !parameters.causticsEnabled && !parameters.refractionEnabled) {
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
        if (compareMasterOnly || degradationLevel == DegradationLevel.STATIC_FALLBACK) return

        // API 24-32 fallback: gentle Canvas sunbeam/caustic shimmer when AGSL is unavailable
        if (!agslActive && (parameters.sunlightEnabled || parameters.causticsEnabled)) {
            drawCanvasOpticalFallback(viewport, parameters)
        }

        if (!parameters.bubblesEnabled) return

        val widthScale = (viewport.viewportWidth / 390f).coerceIn(0.8f, 1.8f)
        val simplified = degradationLevel.level >= DegradationLevel.SIMPLIFY_BUBBLE_SPECULAR.level

        // Render 3 explicit depth layers (0=Far, 1=Mid, 2=Near) for 2.5D spatial separation
        for (layer in 0..2) {
            val layerScale = when (layer) {
                0 -> 0.78f
                1 -> 1.00f
                else -> 1.24f
            }
            val layerAlphaMul = when (layer) {
                0 -> 0.65f
                1 -> 0.88f
                else -> 1.00f
            }
            for (i in bubbles.indices) {
                val b = bubbles[i]
                if (!b.active || b.depthLayer != layer || b.opacity <= 0.01f) continue
                val (vx, vy) = viewport.normalizedMasterToViewport(b.normalizedX, b.normalizedY)
                val radiusPx = (b.radiusDp * density * 0.42f * widthScale * layerScale).coerceAtLeast(2.0f)
                val center = Offset(vx, vy)
                val sunBoost = 1f + b.sunlightExposure * 0.35f
                val alpha = (b.opacity * layerAlphaMul).coerceIn(0f, 0.96f)

                if (layer == 0 || simplified) {
                    // Far depth: soft diffused water bead
                    drawCircle(
                        color = Color(0xFFCFF6FF).copy(alpha = alpha * 0.20f),
                        radius = radiusPx * 1.12f,
                        center = center,
                    )
                    drawCircle(
                        color = Color.White.copy(alpha = alpha * 0.42f * sunBoost.coerceAtMost(1.25f)),
                        radius = radiusPx,
                        center = center,
                        style = Stroke(width = (radiusPx * 0.14f).coerceIn(0.8f, 2.0f)),
                    )
                } else {
                    // Mid & Near depth: translucent water film + Fresnel-like rim + sun-coupled specular
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color(0x14FFFFFF),
                                Color(0x28D4F8FF),
                                Color(0x66FFFFFF).copy(alpha = (0.38f * alpha * sunBoost).coerceAtMost(0.75f)),
                            ),
                            center = Offset(vx - radiusPx * 0.22f, vy + radiusPx * 0.22f),
                            radius = radiusPx * 1.05f,
                        ),
                        radius = radiusPx,
                        center = center,
                    )
                    drawCircle(
                        color = Color(0xFFF4FDFF).copy(alpha = (alpha * 0.62f * sunBoost).coerceAtMost(0.92f)),
                        radius = radiusPx,
                        center = center,
                        style = Stroke(width = (radiusPx * 0.11f).coerceIn(1.0f, 2.5f)),
                    )
                    // Primary upper-right sun glint
                    drawCircle(
                        color = Color.White.copy(alpha = (alpha * 0.82f * sunBoost).coerceAtMost(0.98f)),
                        radius = (radiusPx * 0.24f).coerceAtLeast(0.9f),
                        center = Offset(vx + radiusPx * 0.36f, vy - radiusPx * 0.36f),
                    )
                    // Subtle lower-left internal caustic bounce
                    if (layer == 2) {
                        drawCircle(
                            color = Color(0xFFB5F4FF).copy(alpha = alpha * 0.45f),
                            radius = (radiusPx * 0.16f).coerceAtLeast(0.7f),
                            center = Offset(vx - radiusPx * 0.32f, vy + radiusPx * 0.34f),
                        )
                    }
                }
            }
        }
    }

    private fun DrawScope.drawCanvasOpticalFallback(
        viewport: GlobalWaterViewportTransform,
        parameters: WaterRenderParameters,
    ) {
        if (parameters.sunlightEnabled && parameters.sunlightStrength > 0.01f) {
            val (sx, sy) = viewport.normalizedMasterToViewport(0.94f, 0.04f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFFFFF6D6).copy(alpha = 0.08f * parameters.sunlightStrength),
                        Color.Transparent,
                    ),
                    center = Offset(sx, sy),
                    radius = viewport.viewportWidth * 0.72f,
                ),
                radius = viewport.viewportWidth * 0.72f,
                center = Offset(sx, sy),
            )
        }
    }
}
