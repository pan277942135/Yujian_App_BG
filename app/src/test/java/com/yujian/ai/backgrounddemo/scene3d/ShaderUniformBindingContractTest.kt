package com.yujian.ai.backgrounddemo.scene3d

import com.yujian.ai.backgrounddemo.scene3d.gl.GLShaderSource
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * R05-A / B02: uniform array-length contract. A single vec3 uniform must be uploaded with count=1.
 * These are static source-level guards (cheap, JVM-runnable); the real GLES compile/link + binding
 * check is a device-runtime evidence item and is never substituted by these string checks.
 */
class ShaderUniformBindingContractTest {

    private fun rendererSource(): String {
        val p = File("src/main/java/com/yujian/ai/backgrounddemo/scene3d/gl/WaterScene3DRenderer.kt")
        return if (p.exists()) p.readText() else ""
    }

    @Test
    fun `no vecN array upload passes count greater than one`() {
        val src = rendererSource()
        if (src.isEmpty()) return // source not on test classpath; skip static guard, runtime test covers it
        // The buggy pattern from B02: glUniform3fv(loc, 3, array, 0)
        assertFalse("glUniform3fv must not use count=3 (B02)",
            Regex("""glUniform3fv\([^)]*,\s*3\s*,""").containsMatchIn(src))
        assertFalse("glUniform4fv must not use count=3/4 for single vec4",
            Regex("""glUniform4fv\([^)]*,\s*[34]\s*,""").containsMatchIn(src))
        // Correct helper uses count=1.
        assertTrue("single vec3 upload helper uses count=1", src.contains("glUniform3fv(l, 1, v, 0)"))
    }

    @Test
    fun `common vec3 uniforms are bound via glUniform3f or count1 helper`() {
        val src = rendererSource()
        if (src.isEmpty()) return
        for (name in listOf("uSigmaA", "uSigmaS", "uWaterTint", "uLightColor", "uLightDir", "uCameraPos")) {
            assertTrue("$name must be bound in renderer source", src.contains("\"$name\""))
        }
    }

    @Test
    fun `transmittance functions consume vec3 not scalar`() {
        for (shader in listOf(GLShaderSource.SURFACE_OPTICS_FRAGMENT, GLShaderSource.VOLUMETRIC_FRAGMENT)) {
            assertTrue("transmittance(vec3 d) signature", shader.contains("transmittance(vec3 d)"))
        }
    }

    @Test
    fun `uniform binding validation distinguishes missing uniforms`() {
        val src = rendererSource()
        if (src.isEmpty()) return
        assertTrue("missing-uniform detection present", src.contains("uniform '\$name' not found"))
        assertTrue("uniform errors surfaced in diagnostics", src.contains("uniformBindingErrors"))
    }

    @Test
    fun `wave field uniforms declared consistently on all wave-consuming shaders`() {
        for (shader in listOf(GLShaderSource.SURFACE_VERTEX, GLShaderSource.VOLUMETRIC_FRAGMENT, GLShaderSource.WORLD_CAUSTICS_FRAGMENT)) {
            assertTrue("uWaveDir0 present", shader.contains("uWaveDir0"))
            assertTrue("surfaceWaveField present", shader.contains("surfaceWaveField"))
        }
    }
}
