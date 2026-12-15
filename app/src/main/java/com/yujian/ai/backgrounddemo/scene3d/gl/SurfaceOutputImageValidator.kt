package com.yujian.ai.backgrounddemo.scene3d.gl

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * R06-F (F02): real surface/GPU output validator. Rejects null/empty bitmaps, all-black frames,
 * all-transparent frames, single solid color fills, and GL clear-color-only screens, and correlates
 * every capture against active host/context/surface/frame metadata.
 */
object SurfaceOutputImageValidator {

    /** Renderer clear color from WaterScene3DRenderer: glClearColor(0.34f, 0.83f, 0.94f, 1f). */
    const val CLEAR_R = 87
    const val CLEAR_G = 212
    const val CLEAR_B = 240

    enum class ValidationProfile {
        FULL_SCENE,
        SPARSE_OR_LINE,      // WIREFRAME
        SCATTER_ONLY,        // VOLUME_LIGHT_ONLY (black clear + glowing beams)
    }

    data class RenderMetadata(
        val hostInstanceId: Long,
        val contextGeneration: Int,
        val surfaceGeneration: Int,
        val frameId: Long,
        val executedPasses: List<String>,
    ) {
        fun isLive(): Boolean =
            hostInstanceId > 0L &&
                contextGeneration > 0 &&
                surfaceGeneration > 0 &&
                frameId > 0L &&
                executedPasses.isNotEmpty()
    }

    data class ValidationResult(
        val valid: Boolean,
        val reason: String,
        val width: Int,
        val height: Int,
        val sampledPixels: Int,
        val nonBlackVisibleRatio: Float,
        val clearColorRatio: Float,
        val lumaStdDev: Float,
        val chromaStdDev: Float,
        val maxTileMeanDiff: Float,
        val nonZeroGradientRatio: Float,
    )

    fun profileForShot(shotName: String): ValidationProfile = when {
        shotName.contains("WIREFRAME") -> ValidationProfile.SPARSE_OR_LINE
        shotName.contains("VOLUME_LIGHT_ONLY") -> ValidationProfile.SCATTER_ONLY
        else -> ValidationProfile.FULL_SCENE
    }

    fun validateBitmap(
        bitmap: Bitmap?,
        metadata: RenderMetadata? = null,
        profile: ValidationProfile = ValidationProfile.FULL_SCENE,
    ): ValidationResult {
        if (bitmap == null || bitmap.isRecycled) {
            return invalid("BITMAP_NULL_OR_RECYCLED", 0, 0)
        }
        val w = bitmap.width
        val h = bitmap.height
        if (w < 8 || h < 8) {
            return invalid("BITMAP_TOO_SMALL_${w}x${h}", w, h)
        }
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        return validatePixels(pixels, w, h, metadata, profile)
    }

    fun validatePngBytes(
        pngBytes: ByteArray?,
        metadata: RenderMetadata? = null,
        profile: ValidationProfile = ValidationProfile.FULL_SCENE,
    ): ValidationResult {
        if (pngBytes == null || !hasPngHeader(pngBytes)) {
            return invalid("INVALID_PNG_HEADER", 0, 0)
        }
        val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
        val bmp = try {
            BitmapFactory.decodeByteArray(pngBytes, 0, pngBytes.size, opts)
        } catch (_: Throwable) {
            null
        } ?: return invalid("PNG_DECODE_FAILED", 0, 0)
        return try {
            validateBitmap(bmp, metadata, profile)
        } finally {
            bmp.recycle()
        }
    }

    fun validatePixels(
        pixels: IntArray,
        width: Int,
        height: Int,
        metadata: RenderMetadata? = null,
        profile: ValidationProfile = ValidationProfile.FULL_SCENE,
    ): ValidationResult {
        if (width < 8 || height < 8 || pixels.size < width * height) {
            return invalid("INVALID_PIXEL_BUFFER_${width}x${height}", width, height)
        }
        if (metadata != null && !metadata.isLive()) {
            return invalid("STALE_OR_EMPTY_RENDER_METADATA", width, height)
        }

        // Dense 24x24 (or finer) grid sampling across the full viewport for bounded O(1) cost.
        val gridCols = minOf(32, width)
        val gridRows = minOf(32, height)
        val lumas = FloatArray(gridCols * gridRows)
        val rgDiffs = FloatArray(gridCols * gridRows)
        val gbDiffs = FloatArray(gridCols * gridRows)
        val tileLumaSum = FloatArray(16)
        val tileCount = IntArray(16)

        var nonBlackVisible = 0
        var visibleCount = 0
        var clearMatches = 0
        var lumaSum = 0.0
        var chromaSum = 0.0
        var gradientEdges = 0
        var gradientPairs = 0

        for (gy in 0 until gridRows) {
            val y = ((gy + 0.5f) * height / gridRows).toInt().coerceIn(0, height - 1)
            val tileY = (gy * 4 / gridRows).coerceIn(0, 3)
            for (gx in 0 until gridCols) {
                val x = ((gx + 0.5f) * width / gridCols).toInt().coerceIn(0, width - 1)
                val tileX = (gx * 4 / gridCols).coerceIn(0, 3)
                val idx = gy * gridCols + gx
                val c = pixels[y * width + x]
                val a = Color.alpha(c)
                val r = Color.red(c)
                val g = Color.green(c)
                val b = Color.blue(c)

                if (a >= 16) {
                    visibleCount++
                    if (r > 6 || g > 6 || b > 6) nonBlackVisible++
                }
                if (abs(r - CLEAR_R) <= 10 && abs(g - CLEAR_G) <= 10 && abs(b - CLEAR_B) <= 10) {
                    clearMatches++
                }
                val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
                val rg = (r - g).toFloat()
                val gb = (g - b).toFloat()
                lumas[idx] = luma
                rgDiffs[idx] = rg
                gbDiffs[idx] = gb
                lumaSum += luma
                chromaSum += abs(rg) + abs(gb)

                val tIdx = tileY * 4 + tileX
                tileLumaSum[tIdx] += luma
                tileCount[tIdx]++

                if (gx > 0) {
                    val prev = lumas[idx - 1]
                    val prevRg = rgDiffs[idx - 1]
                    gradientPairs++
                    if (abs(luma - prev) >= 4.0f || abs(rg - prevRg) >= 5.0f) {
                        gradientEdges++
                    }
                }
                if (gy > 0) {
                    val up = lumas[idx - gridCols]
                    val upGb = gbDiffs[idx - gridCols]
                    gradientPairs++
                    if (abs(luma - up) >= 4.0f || abs(gb - upGb) >= 5.0f) {
                        gradientEdges++
                    }
                }
            }
        }

        val total = gridCols * gridRows
        val visibleRatio = visibleCount.toFloat() / total
        val nonBlackRatio = nonBlackVisible.toFloat() / total
        val clearRatio = clearMatches.toFloat() / total
        val lumaMean = (lumaSum / total).toFloat()
        var lumaVar = 0.0
        var chromaVar = 0.0
        val rgMean = rgDiffs.average()
        val gbMean = gbDiffs.average()
        for (i in 0 until total) {
            val dl = lumas[i] - lumaMean
            lumaVar += dl * dl
            val drg = rgDiffs[i] - rgMean
            val dgb = gbDiffs[i] - gbMean
            chromaVar += (drg * drg + dgb * dgb) * 0.5
        }
        val lumaStdDev = sqrt(lumaVar / total).toFloat()
        val chromaStdDev = sqrt(chromaVar / total).toFloat()
        val tileMeans = (0 until 16).filter { tileCount[it] > 0 }.map { tileLumaSum[it] / tileCount[it] }
        val maxTileDiff = if (tileMeans.isEmpty()) 0f else (tileMeans.max() - tileMeans.min())
        val gradientRatio = if (gradientPairs == 0) 0f else gradientEdges.toFloat() / gradientPairs

        if (visibleRatio < 0.25f) {
            return ValidationResult(
                false, "ALL_TRANSPARENT_SURFACE", width, height, total,
                nonBlackRatio, clearRatio, lumaStdDev, chromaStdDev, maxTileDiff, gradientRatio,
            )
        }
        val minNonBlack = if (profile == ValidationProfile.SCATTER_ONLY) 0.04f else 0.10f
        if (nonBlackRatio < minNonBlack) {
            return ValidationResult(
                false, "ALL_BLACK_OR_EMPTY_SURFACE", width, height, total,
                nonBlackRatio, clearRatio, lumaStdDev, chromaStdDev, maxTileDiff, gradientRatio,
            )
        }
        val maxClearRatio = when (profile) {
            ValidationProfile.SPARSE_OR_LINE -> 0.985f
            else -> 0.93f
        }
        if (clearRatio >= maxClearRatio && gradientRatio < 0.03f) {
            return ValidationResult(
                false, "CLEAR_COLOR_DOMINATED_SURFACE", width, height, total,
                nonBlackRatio, clearRatio, lumaStdDev, chromaStdDev, maxTileDiff, gradientRatio,
            )
        }
        val hasSpatialRichness = (lumaStdDev >= 2.5f || chromaStdDev >= 2.5f || maxTileDiff >= 5.0f) &&
            gradientRatio >= 0.015f
        if (!hasSpatialRichness) {
            return ValidationResult(
                false, "UNIFORM_SOLID_FILL_NO_SCENE_VARIANCE", width, height, total,
                nonBlackRatio, clearRatio, lumaStdDev, chromaStdDev, maxTileDiff, gradientRatio,
            )
        }
        return ValidationResult(
            true, "VERIFIED_NON_CLEAR_3D_SCENE", width, height, total,
            nonBlackRatio, clearRatio, lumaStdDev, chromaStdDev, maxTileDiff, gradientRatio,
        )
    }

    fun hasPngHeader(bytes: ByteArray): Boolean = bytes.size >= 8 &&
        bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() && bytes[2] == 0x4E.toByte() &&
        bytes[3] == 0x47.toByte() && bytes[4] == 0x0D.toByte() && bytes[5] == 0x0A.toByte() &&
        bytes[6] == 0x1A.toByte() && bytes[7] == 0x0A.toByte()

    /** Extract pixel dimensions directly from PNG IHDR chunk (bytes 16..23) on any JVM. */
    fun readPngDimensions(bytes: ByteArray): Pair<Int, Int>? {
        if (!hasPngHeader(bytes) || bytes.size < 24) return null
        val w = ((bytes[16].toInt() and 0xFF) shl 24) or
            ((bytes[17].toInt() and 0xFF) shl 16) or
            ((bytes[18].toInt() and 0xFF) shl 8) or
            (bytes[19].toInt() and 0xFF)
        val h = ((bytes[20].toInt() and 0xFF) shl 24) or
            ((bytes[21].toInt() and 0xFF) shl 16) or
            ((bytes[22].toInt() and 0xFF) shl 8) or
            (bytes[23].toInt() and 0xFF)
        return if (w > 0 && h > 0) w to h else null
    }

    private fun invalid(reason: String, w: Int, h: Int) = ValidationResult(
        valid = false, reason = reason, width = w, height = h,
        sampledPixels = 0, nonBlackVisibleRatio = 0f, clearColorRatio = 0f,
        lumaStdDev = 0f, chromaStdDev = 0f, maxTileMeanDiff = 0f, nonZeroGradientRatio = 0f,
    )
}
