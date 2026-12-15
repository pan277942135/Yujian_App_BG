package com.yujian.ai.backgrounddemo.model

enum class WaterTabId(
    val id: String,
    val title: String,
    val shortTitle: String,
    val defaultBubbleCount: Int,
    val minRecommendedBubbles: Int,
    val maxRecommendedBubbles: Int,
) {
    TAB01(
        id = "TAB01",
        title = "01 轻量自然微动",
        shortTitle = "01 轻量微动",
        defaultBubbleCount = 10,
        minRecommendedBubbles = 8,
        maxRecommendedBubbles = 12,
    ),
    TAB02(
        id = "TAB02",
        title = "02 2.5D通透水境",
        shortTitle = "02 2.5D水境",
        defaultBubbleCount = 15,
        minRecommendedBubbles = 12,
        maxRecommendedBubbles = 18,
    ),
    TAB03(
        id = "TAB03",
        title = "03 高保真实时光学",
        shortTitle = "03 实时光学",
        defaultBubbleCount = 20,
        minRecommendedBubbles = 16,
        maxRecommendedBubbles = 24,
    ),
}

enum class SeedMode(val label: String) {
    NORMAL("随机模式"),
    DETERMINISTIC("固定 Seed"),
}

/** Tab03 renderer version selector (V1 legacy AGSL/Canvas vs V2 real GLES3 3D). */
enum class Tab03Version(val label: String, val code: String) {
    V1("V1.0 原始光学", "TAB03_V1_AGSL"),
    V2("V2.0 真实三维", "TAB03_V2_GLES3_3D"),
}

/**
 * R05-B07: actual effective renderer state. Distinguishes the user's selection from the path that
 * is truly drawing, so HUD/Evidence never infer "V2 running" from a V2 toggle alone.
 */
enum class EffectiveRenderer(val code: String) {
    MASTER_STATIC("MASTER_STATIC"),
    TAB01_V1_CANVAS("TAB01_V1_CANVAS"),
    TAB02_V1_AGSL("TAB02_V1_AGSL"),
    TAB03_V1_AGSL("TAB03_V1_AGSL"),
    TAB03_V2_INITIALIZING("TAB03_V2_INITIALIZING"),
    TAB03_V2_ACTIVE("TAB03_V2_ACTIVE"),
    TAB03_V2_FALLBACK("TAB03_V2_FALLBACK"),
    RENDERER_ERROR("RENDERER_ERROR"),
}

/** Debug visualization mode for the V2 3D renderer. */
enum class Water3DDebugMode(val code: Int, val label: String) {
    NEUTRAL(0, "正常"),
    DEPTH(1, "线性深度"),
    NORMAL(2, "法线"),
    WIREFRAME(3, "线框"),
    CAUSTICS_ONLY(4, "仅焦散"),
    OPTICS_ONLY(5, "仅光学"),
    VOLUME_LIGHT_ONLY(6, "仅体积光"),
}

/**
 * R06-E (static-background independence): policy for whether the legacy V1 static background
 * host may be mounted/foregrounded at all. AUTO restricts V1 to the three contractually allowed
 * roles (startup protection, compatibility fallback, original-master comparison). The diagnostic
 * mode STATIC_BACKGROUND_DISABLED unmounts the V1 host unconditionally so V2 must render the whole
 * water world on its own — used to prove there is zero static-plate dependency.
 */
enum class StaticBackgroundMode(val code: String) {
    AUTO("STATIC_BACKGROUND_AUTO"),
    STATIC_BACKGROUND_DISABLED("STATIC_BACKGROUND_DISABLED"),
}

/** R06-E: honest record of WHY (if at all) a static background is on screen / in composition. */
enum class StaticBackgroundParticipation(val code: String) {
    NONE_V2_EXCLUSIVE("NONE_V2_EXCLUSIVE"),
    STARTUP_PROTECTION_V1("STARTUP_PROTECTION_V1"),
    COMPAT_FALLBACK_V1("COMPAT_FALLBACK_V1"),
    MASTER_COMPARE("MASTER_COMPARE"),
    V1_PRIMARY_TAB("V1_PRIMARY_TAB"),
    DISABLED_DIAGNOSTIC("DISABLED_DIAGNOSTIC"),
}

enum class WaterRenderPath(val code: String) {
    ORIGINAL_MASTER_STATIC("ORIGINAL_MASTER_STATIC"),
    TAB01_CANVAS_AMBIENT("TAB01_CANVAS_AMBIENT"),
    TAB02_API33_AGSL_2_5D("TAB02_API33_AGSL_2_5D"),
    TAB02_API24_CANVAS_FALLBACK("TAB02_API24_CANVAS_FALLBACK"),
    TAB03_API33_AGSL_FULL("TAB03_API33_AGSL_FULL"),
    TAB03_API24_CANVAS_FALLBACK("TAB03_API24_CANVAS_FALLBACK"),
    TAB03_V2_GLES3_3D("TAB03_V2_GLES3_3D"),
    TAB03_V2_INITIALIZING("TAB03_V2_INITIALIZING"),
    DEGRADED_STATIC_SAFETY("DEGRADED_STATIC_SAFETY"),
}

enum class DegradationLevel(val level: Int, val label: String) {
    NONE(0, "NONE"),
    REDUCE_BUBBLE_COUNT(1, "L1_REDUCE_BUBBLES"),
    SIMPLIFY_BUBBLE_SPECULAR(2, "L2_SIMPLE_SPECULAR"),
    LOWER_AGSL_RESOLUTION(3, "L3_LOWER_AGSL_RES"),
    REDUCE_REFRACTION(4, "L4_REDUCE_REFRACTION"),
    DISABLE_TAB03_VOLUMETRIC(5, "L5_DISABLE_VOLUMETRIC"),
    CAP_30_FPS(6, "L6_CAP_30FPS"),
    STATIC_FALLBACK(7, "L7_STATIC_FALLBACK"),
}

data class WaterRenderParameters(
    val motionEnabled: Boolean = true,
    val bubblesEnabled: Boolean = true,
    val sunlightEnabled: Boolean = true,
    val causticsEnabled: Boolean = true,
    val refractionEnabled: Boolean = true,
    val bubbleDensity: Float = 0.50f,   // 0f..1f mapped to tab's bubble range (up to 32)
    val bubbleSpeed: Float = 1.0f,      // 0.3f..2.0f
    val sunlightStrength: Float = 0.65f,// 0f..1f
    val causticsStrength: Float = 0.68f,// 0f..1f
    val refractionStrength: Float = 0.45f,// 0f..1f
    val resolutionScale: Float = 1.0f,  // 0.5f, 0.75f, 1.0f (Tab 03)
    val targetFpsCap: Int = 60,         // 60 or 30
    val autoDegradeEnabled: Boolean = true,
) {
    fun bounded(): WaterRenderParameters = copy(
        bubbleDensity = bubbleDensity.coerceIn(0f, 1f),
        bubbleSpeed = bubbleSpeed.coerceIn(0.2f, 2.2f),
        sunlightStrength = sunlightStrength.coerceIn(0f, 1f),
        causticsStrength = causticsStrength.coerceIn(0f, 1f),
        refractionStrength = refractionStrength.coerceIn(0f, 1f),
        resolutionScale = resolutionScale.coerceIn(0.5f, 1f),
        targetFpsCap = if (targetFpsCap <= 30) 30 else 60,
    )

    fun resolvedBubbleCount(tab: WaterTabId): Int {
        if (!bubblesEnabled) return 0
        val minCount = (tab.minRecommendedBubbles - 4).coerceAtLeast(2)
        val maxCount = tab.maxRecommendedBubbles + 8
        return (minCount + ((maxCount - minCount) * bubbleDensity)).toInt()
            .coerceIn(minCount, maxCount)
    }

    companion object {
        fun defaultsFor(tab: WaterTabId): WaterRenderParameters = when (tab) {
            WaterTabId.TAB01 -> WaterRenderParameters(
                motionEnabled = true,
                bubblesEnabled = true,
                sunlightEnabled = false,
                causticsEnabled = false,
                refractionEnabled = false,
                bubbleDensity = 0.35f, // ~10 active bubbles
                bubbleSpeed = 0.90f,
                sunlightStrength = 0f,
                causticsStrength = 0f,
                refractionStrength = 0f,
            )
            WaterTabId.TAB02 -> WaterRenderParameters(
                motionEnabled = true,
                bubblesEnabled = true,
                sunlightEnabled = true,
                causticsEnabled = true,
                refractionEnabled = true,
                bubbleDensity = 0.45f, // ~15 active bubbles
                bubbleSpeed = 1.0f,
                sunlightStrength = 0.65f,
                causticsStrength = 0.68f,
                refractionStrength = 0.40f,
            )
            WaterTabId.TAB03 -> WaterRenderParameters(
                motionEnabled = true,
                bubblesEnabled = true,
                sunlightEnabled = true,
                causticsEnabled = true,
                refractionEnabled = true,
                bubbleDensity = 0.55f, // ~20 active bubbles
                bubbleSpeed = 1.08f,
                sunlightStrength = 0.78f,
                causticsStrength = 0.80f,
                refractionStrength = 0.65f,
            )
        }
    }
}

data class PerformanceSnapshot(
    val fps: Float = 0f,
    val p50FrameTimeMs: Float = 0f,
    val p95FrameTimeMs: Float = 0f,
    val jankCount: Int = 0,
    val totalFrames: Long = 0L,
    val totalPssKb: Int = 0,
    val javaHeapKb: Int = 0,
    val temperatureCelsius: Float? = null,
    val degradationLevel: DegradationLevel = DegradationLevel.NONE,
    val degradationTransitions: Int = 0,
    val activeBubbleCount: Int = 0,
    val renderPath: WaterRenderPath = WaterRenderPath.TAB01_CANVAS_AMBIENT,
    val shaderVariant: String = "NONE",
)
