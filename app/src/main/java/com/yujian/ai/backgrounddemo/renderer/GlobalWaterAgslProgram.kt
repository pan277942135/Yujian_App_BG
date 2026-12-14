package com.yujian.ai.backgrounddemo.renderer

import android.content.Context
import android.graphics.BitmapShader
import android.graphics.RenderEffect as AndroidRenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import com.yujian.ai.backgrounddemo.assets.GlobalWaterSceneAssets
import com.yujian.ai.backgrounddemo.geometry.GlobalWaterViewportTransform
import com.yujian.ai.backgrounddemo.model.DegradationLevel
import com.yujian.ai.backgrounddemo.model.WaterRenderParameters
import com.yujian.ai.backgrounddemo.physics.WaterBubble
import java.io.BufferedReader
import java.io.InputStreamReader

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
class GlobalWaterAgslProgram private constructor(
    val shaderAssetPath: String,
    private val shader: RuntimeShader,
    private val renderEffect: RenderEffect,
    private val maskWidth: Float,
    private val maskHeight: Float,
    private val supportsHeroBubbles: Boolean,
) {
    fun update(
        viewport: GlobalWaterViewportTransform,
        parameters: WaterRenderParameters,
        elapsedSeconds: Float,
        heroBubbles: List<WaterBubble>,
        degradationLevel: DegradationLevel,
    ) {
        val bounded = parameters.bounded()
        val effectiveResScale = when {
            degradationLevel.level >= DegradationLevel.LOWER_AGSL_RESOLUTION.level ->
                bounded.resolutionScale.coerceAtMost(0.65f)
            else -> bounded.resolutionScale
        }
        val effectiveRefraction = when {
            !bounded.refractionEnabled -> 0f
            degradationLevel.level >= DegradationLevel.REDUCE_REFRACTION.level ->
                bounded.refractionStrength * 0.45f
            else -> bounded.refractionStrength
        }
        val effectiveSunlight = when {
            !bounded.sunlightEnabled -> 0f
            degradationLevel.level >= DegradationLevel.DISABLE_TAB03_VOLUMETRIC.level && supportsHeroBubbles ->
                bounded.sunlightStrength * 0.40f
            else -> bounded.sunlightStrength
        }

        shader.setFloatUniform("surfaceSize", viewport.viewportWidth, viewport.viewportHeight)
        shader.setFloatUniform("maskSize", maskWidth, maskHeight)
        shader.setFloatUniform(
            "masterSize",
            GlobalWaterViewportTransform.MASTER_WIDTH,
            GlobalWaterViewportTransform.MASTER_HEIGHT,
        )
        shader.setFloatUniform("cropOffset", viewport.offsetX, viewport.offsetY)
        shader.setFloatUniform("sceneScale", viewport.scale)
        shader.setFloatUniform("useThreeSlice", if (viewport.useThreeSlice) 1f else 0f)
        shader.setFloatUniform("bandTopSrc", GlobalWaterViewportTransform.BAND_TOP_SRC_Y)
        shader.setFloatUniform("bandBottomSrc", GlobalWaterViewportTransform.BAND_BOTTOM_SRC_Y)
        shader.setFloatUniform("bandTopDst", viewport.bandTopDstY)
        shader.setFloatUniform("bandBottomDst", viewport.bandBottomDstY)

        shader.setFloatUniform("elapsedSeconds", elapsedSeconds)
        shader.setFloatUniform("sunlightEnabled", if (bounded.sunlightEnabled) 1f else 0f)
        shader.setFloatUniform("sunlightStrength", effectiveSunlight)
        shader.setFloatUniform("causticsEnabled", if (bounded.causticsEnabled) 1f else 0f)
        shader.setFloatUniform("causticsStrength", bounded.causticsStrength)
        shader.setFloatUniform("refractionEnabled", if (bounded.refractionEnabled) 1f else 0f)
        shader.setFloatUniform("refractionStrength", effectiveRefraction)

        if (supportsHeroBubbles) {
            val allowSdfBubbles = bounded.bubblesEnabled &&
                degradationLevel.level < DegradationLevel.SIMPLIFY_BUBBLE_SPECULAR.level
            shader.setFloatUniform("bubblesEnabled", if (allowSdfBubbles) 1f else 0f)
            shader.setFloatUniform("resolutionScale", effectiveResScale)

            val alphaArr = FloatArray(8)
            for (i in 0 until 8) {
                val b = heroBubbles.getOrNull(i)
                val uniformName = "heroBubble$i"
                if (b != null && allowSdfBubbles && b.active && b.opacity > 0.01f) {
                    val (vx, vy) = viewport.normalizedMasterToViewport(b.normalizedX, b.normalizedY)
                    val nx = (vx / viewport.viewportWidth).coerceIn(-0.2f, 1.2f)
                    val ny = (vy / viewport.viewportHeight).coerceIn(-0.2f, 1.2f)
                    val radiusPx = (b.radiusDp * (viewport.viewportWidth / 390f) * 2.55f).coerceIn(4f, 44f)
                    val radiusNormX = (radiusPx / viewport.viewportWidth).coerceIn(0.004f, 0.09f)
                    shader.setFloatUniform(uniformName, nx, ny, radiusNormX, b.rotationRad)
                    alphaArr[i] = b.opacity.coerceIn(0f, 0.95f)
                } else {
                    shader.setFloatUniform(uniformName, -2f, -2f, 0f, 0f)
                    alphaArr[i] = 0f
                }
            }
            shader.setFloatUniform("heroAlphaA", alphaArr[0], alphaArr[1], alphaArr[2], alphaArr[3])
            shader.setFloatUniform("heroAlphaB", alphaArr[4], alphaArr[5], alphaArr[6], alphaArr[7])
        }
    }

    fun composeRenderEffect(): RenderEffect = renderEffect

    companion object {
        @RequiresApi(Build.VERSION_CODES.TIRAMISU)
        fun create(
            context: Context,
            shaderAssetPath: String,
            assets: GlobalWaterSceneAssets,
            supportsHeroBubbles: Boolean,
        ): GlobalWaterAgslProgram {
            val sunMask = requireNotNull(assets.sunlightMaskBitmap) {
                "Sunlight mask required for $shaderAssetPath"
            }
            val causMask = requireNotNull(assets.causticsMaskBitmap) {
                "Caustics mask required for $shaderAssetPath"
            }
            val source = context.assets.open(shaderAssetPath).use { input ->
                BufferedReader(InputStreamReader(input, Charsets.UTF_8)).readText()
            }
            val shader = RuntimeShader(source)
            shader.setInputShader(
                "sunlightMask",
                BitmapShader(sunMask, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP),
            )
            shader.setInputShader(
                "causticsMask",
                BitmapShader(causMask, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP),
            )
            val effect = AndroidRenderEffect.createRuntimeShaderEffect(shader, "inputImage")
                .asComposeRenderEffect()
            return GlobalWaterAgslProgram(
                shaderAssetPath = shaderAssetPath,
                shader = shader,
                renderEffect = effect,
                maskWidth = sunMask.width.toFloat(),
                maskHeight = sunMask.height.toFloat(),
                supportsHeroBubbles = supportsHeroBubbles,
            )
        }
    }
}

object GlobalWaterShaderAssets {
    const val TAB02_SHADER_ASSET = "global_water_v1/shaders/global_water_tab02.agsl"
    const val TAB03_SHADER_ASSET = "global_water_v1/shaders/global_water_tab03.agsl"
}
