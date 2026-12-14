package com.yujian.ai.backgrounddemo.scene3d.telemetry

/**
 * Real low-resolution FBO contract (task §09.2) — distinct from V1's UV quantization.
 * scale applies to BOTH width and height; actual pixel count dropped is computed, not claimed.
 */
data class FramebufferContract(
    val baseWidth: Int,
    val baseHeight: Int,
    val scale: Float,
    val attachmentFormat: String = "GL_RGBA8 + GL_DEPTH_COMPONENT24",
) {
    val width: Int get() = (baseWidth * scale).toInt().coerceAtLeast(1)
    val height: Int get() = (baseHeight * scale).toInt().coerceAtLeast(1)
    val pixelCount: Int get() = width * height
    val basePixelCount: Int get() = baseWidth * baseHeight
    val reductionRatio: Float get() = 1f - pixelCount.toFloat() / basePixelCount.coerceAtLeast(1)

    /** Estimated VRAM for color RGBA8 (4B) + depth24 (~4B aligned). */
    val estimatedBytes: Long get() = pixelCount.toLong() * 8L

    fun describe(): Map<String, Any> = mapOf(
        "base_resolution" to "${baseWidth}x${baseHeight}",
        "scale" to scale,
        "fbo_resolution" to "${width}x${height}",
        "base_pixels" to basePixelCount,
        "fbo_pixels" to pixelCount,
        "pixel_reduction_ratio" to reductionRatio,
        "attachment_format" to attachmentFormat,
        "estimated_vram_bytes" to estimatedBytes,
        "upsampling" to "bilinear depth-aware",
    )

    companion object {
        val SCALE_TIERS = listOf(1.0f, 0.75f, 0.5f, 0.25f)
    }
}
