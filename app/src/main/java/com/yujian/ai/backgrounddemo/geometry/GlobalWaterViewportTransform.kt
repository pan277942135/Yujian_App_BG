package com.yujian.ai.backgrounddemo.geometry

import kotlin.math.hypot
import kotlin.math.max

/**
 * Unified responsive coordinate & 3-band 9-slice transform for the 934x1685 Global Water V2.1 master.
 * Implements the exact rule from upstream background_slices.json:
 * - Top band (y=0..500): uniform aspect scale anchored to top
 * - Center band (y=500..1150): low-texture water stretches vertically on taller viewports (9:18..9:21)
 * - Bottom band (y=1150..1685): uniform aspect scale anchored to bottom
 * - Wider viewports (> 934:1685): TopCenter crop without stretching
 */
data class GlobalWaterViewportTransform(
    val viewportWidth: Float,
    val viewportHeight: Float,
    val useThreeSlice: Boolean,
    val scale: Float,
    val offsetX: Float,
    val offsetY: Float,
    val bandTopDstY: Float,
    val bandBottomDstY: Float,
) {
    fun masterToViewport(masterX: Float, masterY: Float): Pair<Float, Float> {
        return if (useThreeSlice) {
            val vx = masterX * scale
            val vy = when {
                masterY <= BAND_TOP_SRC_Y -> (masterY / BAND_TOP_SRC_Y) * bandTopDstY
                masterY >= BAND_BOTTOM_SRC_Y -> {
                    val t = (masterY - BAND_BOTTOM_SRC_Y) / (MASTER_HEIGHT - BAND_BOTTOM_SRC_Y)
                    bandBottomDstY + t * (viewportHeight - bandBottomDstY)
                }
                else -> {
                    val t = (masterY - BAND_TOP_SRC_Y) / (BAND_BOTTOM_SRC_Y - BAND_TOP_SRC_Y)
                    bandTopDstY + t * (bandBottomDstY - bandTopDstY)
                }
            }
            vx to vy
        } else {
            (offsetX + masterX * scale) to (offsetY + masterY * scale)
        }
    }

    fun viewportToMaster(viewX: Float, viewY: Float): Pair<Float, Float> {
        return if (useThreeSlice) {
            val mx = (viewX / scale).coerceIn(0f, MASTER_WIDTH)
            val my = when {
                viewY <= bandTopDstY -> (viewY / max(bandTopDstY, 1f)) * BAND_TOP_SRC_Y
                viewY >= bandBottomDstY -> {
                    val span = max(viewportHeight - bandBottomDstY, 1f)
                    BAND_BOTTOM_SRC_Y + ((viewY - bandBottomDstY) / span) * (MASTER_HEIGHT - BAND_BOTTOM_SRC_Y)
                }
                else -> {
                    val span = max(bandBottomDstY - bandTopDstY, 1f)
                    BAND_TOP_SRC_Y + ((viewY - bandTopDstY) / span) * (BAND_BOTTOM_SRC_Y - BAND_TOP_SRC_Y)
                }
            }
            mx to my.coerceIn(0f, MASTER_HEIGHT)
        } else {
            val mx = ((viewX - offsetX) / scale).coerceIn(0f, MASTER_WIDTH)
            val my = ((viewY - offsetY) / scale).coerceIn(0f, MASTER_HEIGHT)
            mx to my
        }
    }

    fun normalizedMasterToViewport(nx: Float, ny: Float): Pair<Float, Float> =
        masterToViewport(nx * MASTER_WIDTH, ny * MASTER_HEIGHT)

    fun viewportToNormalizedMaster(viewX: Float, viewY: Float): Pair<Float, Float> {
        val (mx, my) = viewportToMaster(viewX, viewY)
        return (mx / MASTER_WIDTH).coerceIn(0f, 1f) to (my / MASTER_HEIGHT).coerceIn(0f, 1f)
    }

    /**
     * Normalized [0..1] sunlight exposure along the frozen upper-right-to-lower-left beam cone.
     * Used by bubble renderers so bubbles passing through sun rays receive subtle highlight lift.
     */
    fun sunlightExposureAt(normX: Float, normY: Float): Float {
        val dx = normX - SUN_ORIGIN_X
        val dy = normY - SUN_ORIGIN_Y
        val dist = hypot(dx, dy)
        if (dist < 1e-4f) return 1f
        val align = ((dx * SUN_DIR_X + dy * SUN_DIR_Y) / dist).coerceIn(0f, 1f)
        val verticalFade = (1f - ((normY - 0.05f) / 0.45f)).coerceIn(0f, 1f)
        val radialFade = kotlin.math.exp(-dist * 1.45f)
        return (align * align * radialFade * verticalFade).coerceIn(0f, 1f)
    }

    fun isInsideCenterSafeCorridor(normX: Float, normY: Float): Boolean =
        normX in SAFE_CORRIDOR_MIN_X..SAFE_CORRIDOR_MAX_X &&
            normY in SAFE_CORRIDOR_MIN_Y..SAFE_CORRIDOR_MAX_Y

    companion object {
        const val MASTER_WIDTH = 934f
        const val MASTER_HEIGHT = 1685f
        const val MASTER_ASPECT = MASTER_WIDTH / MASTER_HEIGHT
        const val BAND_TOP_SRC_Y = 500f
        const val BAND_BOTTOM_SRC_Y = 1150f

        const val SUN_ORIGIN_X = 0.94f
        const val SUN_ORIGIN_Y = 0.04f
        const val SUN_DIR_X = -0.78f
        const val SUN_DIR_Y = 0.625f

        const val SAFE_CORRIDOR_MIN_X = 0.20f
        const val SAFE_CORRIDOR_MAX_X = 0.80f
        const val SAFE_CORRIDOR_MIN_Y = 0.24f
        const val SAFE_CORRIDOR_MAX_Y = 0.72f

        fun resolve(widthPx: Float, heightPx: Float): GlobalWaterViewportTransform {
            require(widthPx > 0f && heightPx > 0f) { "Viewport must be positive: ${widthPx}x${heightPx}" }
            val viewportAspect = widthPx / heightPx
            return if (viewportAspect <= MASTER_ASPECT + 0.002f) {
                // Tall mobile viewports (9:18, 9:19.5, 9:20, 9:21, 934:1685): 3-slice responsive mapping
                val scaleX = widthPx / MASTER_WIDTH
                val topDstH = BAND_TOP_SRC_Y * scaleX
                val botDstH = (MASTER_HEIGHT - BAND_BOTTOM_SRC_Y) * scaleX
                val bandTop = topDstH.coerceAtMost(heightPx * 0.45f)
                val bandBot = (heightPx - botDstH).coerceAtLeast(bandTop + 1f)
                GlobalWaterViewportTransform(
                    viewportWidth = widthPx,
                    viewportHeight = heightPx,
                    useThreeSlice = true,
                    scale = scaleX,
                    offsetX = 0f,
                    offsetY = 0f,
                    bandTopDstY = bandTop,
                    bandBottomDstY = bandBot,
                )
            } else {
                // Slightly wider screens (9:16 = 0.5625, tablets/foldables): TopCenter crop, zero stretch
                val cropScale = max(widthPx / MASTER_WIDTH, heightPx / MASTER_HEIGHT)
                GlobalWaterViewportTransform(
                    viewportWidth = widthPx,
                    viewportHeight = heightPx,
                    useThreeSlice = false,
                    scale = cropScale,
                    offsetX = (widthPx - MASTER_WIDTH * cropScale) * 0.5f,
                    offsetY = 0f,
                    bandTopDstY = BAND_TOP_SRC_Y * cropScale,
                    bandBottomDstY = BAND_BOTTOM_SRC_Y * cropScale,
                )
            }
        }
    }
}
