package com.yujian.ai.backgrounddemo.renderer

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import com.yujian.ai.backgrounddemo.geometry.GlobalWaterViewportTransform
import com.yujian.ai.backgrounddemo.model.DegradationLevel
import com.yujian.ai.backgrounddemo.model.WaterRenderParameters
import com.yujian.ai.backgrounddemo.model.WaterRenderPath
import com.yujian.ai.backgrounddemo.model.WaterTabId
import com.yujian.ai.backgrounddemo.physics.WaterBubble

interface WaterRenderer {
    val tabId: WaterTabId

    fun resolveRenderPath(
        apiLevel: Int,
        shaderReady: Boolean,
        compareMasterOnly: Boolean,
        degradationLevel: DegradationLevel,
    ): WaterRenderPath

    fun buildRenderEffect(
        apiLevel: Int,
        viewport: GlobalWaterViewportTransform,
        parameters: WaterRenderParameters,
        elapsedSeconds: Float,
        heroBubbles: List<WaterBubble>,
        degradationLevel: DegradationLevel,
        compareMasterOnly: Boolean,
    ): RenderEffect?

    fun DrawScope.drawOverlay(
        viewport: GlobalWaterViewportTransform,
        parameters: WaterRenderParameters,
        bubbles: List<WaterBubble>,
        degradationLevel: DegradationLevel,
        compareMasterOnly: Boolean,
        agslActive: Boolean,
    )
}

internal object WaterBitmapBlitter {
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)

    /**
     * Draws the verified clean-plate or master bitmap using the exact 3-slice responsive rule
     * (or TopCenter crop on wider screens) without per-frame allocations.
     */
    fun DrawScope.drawWaterBitmap(
        bitmap: Bitmap,
        viewport: GlobalWaterViewportTransform,
        srcRectTop: Rect,
        srcRectMid: Rect,
        srcRectBot: Rect,
        srcRectFull: Rect,
        dstRectTop: RectF,
        dstRectMid: RectF,
        dstRectBot: RectF,
        dstRectFull: RectF,
    ) {
        val bw = bitmap.width
        val bh = bitmap.height
        if (bw <= 0 || bh <= 0) return

        val topCut = ((GlobalWaterViewportTransform.BAND_TOP_SRC_Y / GlobalWaterViewportTransform.MASTER_HEIGHT) * bh)
            .toInt().coerceIn(1, bh - 2)
        val botCut = ((GlobalWaterViewportTransform.BAND_BOTTOM_SRC_Y / GlobalWaterViewportTransform.MASTER_HEIGHT) * bh)
            .toInt().coerceIn(topCut + 1, bh - 1)

        drawIntoCanvas { canvas ->
            val native = canvas.nativeCanvas
            if (viewport.useThreeSlice) {
                srcRectTop.set(0, 0, bw, topCut)
                srcRectMid.set(0, topCut, bw, botCut)
                srcRectBot.set(0, botCut, bw, bh)

                dstRectTop.set(0f, 0f, viewport.viewportWidth, viewport.bandTopDstY)
                dstRectMid.set(0f, viewport.bandTopDstY, viewport.viewportWidth, viewport.bandBottomDstY)
                dstRectBot.set(0f, viewport.bandBottomDstY, viewport.viewportWidth, viewport.viewportHeight)

                native.drawBitmap(bitmap, srcRectTop, dstRectTop, bitmapPaint)
                native.drawBitmap(bitmap, srcRectMid, dstRectMid, bitmapPaint)
                native.drawBitmap(bitmap, srcRectBot, dstRectBot, bitmapPaint)
            } else {
                srcRectFull.set(0, 0, bw, bh)
                dstRectFull.set(
                    viewport.offsetX,
                    viewport.offsetY,
                    viewport.offsetX + GlobalWaterViewportTransform.MASTER_WIDTH * viewport.scale,
                    viewport.offsetY + GlobalWaterViewportTransform.MASTER_HEIGHT * viewport.scale,
                )
                native.drawBitmap(bitmap, srcRectFull, dstRectFull, bitmapPaint)
            }
        }
    }
}
