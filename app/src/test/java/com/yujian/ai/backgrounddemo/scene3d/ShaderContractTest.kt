package com.yujian.ai.backgrounddemo.scene3d

import com.yujian.ai.backgrounddemo.scene3d.gl.GLShaderSource
import com.yujian.ai.backgrounddemo.scene3d.gl.WaterScene3DRenderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * GLSL contract checks runnable without a GPU (Robolectric cannot compile GLES here).
 * These validate the shader source identity the runtime compiles; real GPU compile is recorded
 * separately and never substituted by these strings.
 */
class ShaderContractTest {

    @Test
    fun `surface vertex shader declares GLES3 version attributes uniforms and gerstner displacement`() {
        val s = GLShaderSource.SURFACE_VERTEX
        assertTrue(s.contains("#version 300 es"))
        assertTrue(s.contains("layout(location=0) in vec3 aPosition"))
        assertTrue(s.contains("uniform mat4 uViewProj"))
        assertTrue(s.contains("uniform float uTime"))
        assertTrue(s.contains("gerstnerDisplace"))
        assertTrue(s.contains("gl_Position = uViewProj"))
    }

    @Test
    fun `fragment shader provides linear depth and normal debug visualizations`() {
        val f = GLShaderSource.DEPTH_FRAGMENT
        assertTrue(f.contains("#version 300 es"))
        assertTrue(f.contains("uDebugMode"))
        assertTrue(f.contains("2.0*uNear*uFar"))   // linear depth reconstruction
        assertTrue(f.contains("normalize(vNormal)*0.5 + 0.5"))
    }

    @Test
    fun `no forbidden GLSL legacy symbols`() {
        listOf(GLShaderSource.SURFACE_VERTEX, GLShaderSource.DEPTH_FRAGMENT, GLShaderSource.SURFACE_EDGE_FRAGMENT).forEach {
            assertTrue("no texture2D", !it.contains("texture2D"))
            assertTrue("no gl_FragColor", !it.contains("gl_FragColor"))
            assertTrue("no varying/attribute", !it.contains("varying ") && !it.contains("attribute "))
        }
    }

    @Test
    fun `debug modes map to stable codes used by shader uniform`() {
        assertEquals(0, WaterScene3DRenderer.DebugMode.NEUTRAL.code)
        assertEquals(1, WaterScene3DRenderer.DebugMode.DEPTH.code)
        assertEquals(2, WaterScene3DRenderer.DebugMode.NORMAL.code)
        assertEquals(3, WaterScene3DRenderer.DebugMode.WIREFRAME.code)
    }

    @Test
    fun `shader contract report populated`() {
        val report = GLShaderSource.contractReport()
        assertTrue(report["surface_vertex"]!!.contains("gerstner=true"))
        assertTrue(report["fragment"]!!.contains("linearDepth=true"))
    }
}
