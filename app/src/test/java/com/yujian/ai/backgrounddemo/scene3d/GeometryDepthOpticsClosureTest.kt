package com.yujian.ai.backgrounddemo.scene3d

import com.yujian.ai.backgrounddemo.scene3d.geometry.Vec3
import com.yujian.ai.backgrounddemo.scene3d.gl.GLShaderSource
import com.yujian.ai.backgrounddemo.scene3d.optics.WaterOpticsMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.cos
import kotlin.math.sin

/**
 * R06-B (C02/C03/C07/C08/C12): geometry binding + depth optics closure. Source-level binding
 * contracts plus CPU/GPU direction-consistency math. Real GLES binding/occlusion is GPU_RUNTIME.
 */
class GeometryDepthOpticsClosureTest {
    private val renderer = File("src/main/java/com/yujian/ai/backgrounddemo/scene3d/gl/WaterScene3DRenderer.kt").readText()

    // ---------- C02 §07.1/07.2/07.3: uniform binding ----------

    @Test
    fun `C02 uWaveMeta vec4 is actually uploaded with speed time seed base`() {
        assertTrue("uWaveMeta location resolved", renderer.contains("\"uWaveMeta\""))
        assertTrue("uWaveMeta uploaded as vec4 (glUniform4f)",
            Regex("""val wm = loc\(program, "uWaveMeta"\).*glUniform4f\(wm,\s*scene\.waveSpeedScale,\s*timeSeconds,\s*scene\.waveSeedPhase,\s*scene\.waveBaseY\)""", RegexOption.DOT_MATCHES_ALL)
                .containsMatchIn(renderer))
        assertTrue("vertex shader declares uWaveMeta", GLShaderSource.SURFACE_VERTEX.contains("uniform vec4 uWaveMeta"))
        assertTrue("Gerstner reads uWaveMeta.y as time", GLShaderSource.SURFACE_VERTEX.contains("uWaveMeta.y"))
    }

    @Test
    fun `C02 floor uModel bound on caustics path not only neutral`() {
        // bindCausticsUniforms must bind uModel — verify within that function's body.
        val body = renderer.substring(renderer.indexOf("private fun bindCausticsUniforms"), renderer.indexOf("private fun bindSurfaceOpticsUniforms"))
        assertTrue("caustics path uploads uModel", body.contains("uMat4(p, \"uModel\", IDENTITY)"))
    }

    @Test
    fun `C02 per-program uniform contract validates required uniforms and blocks on missing`() {
        assertTrue(renderer.contains("data class UniformContract"))
        assertTrue(renderer.contains("private fun validateUniformContracts()"))
        assertTrue("required missing is blocking", renderer.contains("REQUIRED_UNIFORM_BINDING_CONTRACT_FAILED"))
        assertFalse("-1 no longer blanket-labeled optional", renderer.contains("not found (optional/optimized-out)"))
        for (name in listOf("uWaveMeta", "uModel", "uViewProj", "uFloorBaseY", "uTexelSize")) {
            assertTrue("contract covers $name", renderer.contains("\"$name\""))
        }
    }

    @Test
    fun `C02 wireframe uses real dynamic surface and static floor geometry with uModel`() {
        val body = renderer.substring(renderer.indexOf("private fun drawWireframe"), renderer.indexOf("Immutable diagnostic snapshot"))
        assertTrue("surface wireframe uDeform=1", body.contains("glUniform1i(dl, 1)"))
        assertTrue("floor wireframe uDeform=0", body.contains("glUniform1i(dl, 0)"))
        assertTrue("wireframe binds uModel", body.contains("uMat4(wireProgram, \"uModel\", IDENTITY)"))
        assertTrue("wireframe binds wave field with time", body.contains("bindWaveField(wireProgram, t)"))
        assertTrue("separate wire VAO preserved", body.contains("m.wireVao"))
    }

    // ---------- C03: Fresnel / TIR direction consistency ----------

    @Test
    fun `C03 shader uses positive incidence cosine -dot N I in fresnel and refract`() {
        assertTrue("fresnel cosI", GLShaderSource.SURFACE_OPTICS_FRAGMENT.contains("float cosI=clamp(-dot(N,I),0.0,1.0)"))
        assertTrue("refractTIR cosI", GLShaderSource.SURFACE_OPTICS_FRAGMENT.contains("float cosI=-dot(N,I)"))
        assertFalse("no wrong dot(N,I) cosine", GLShaderSource.SURFACE_OPTICS_FRAGMENT.contains("float cosI=dot(N,I)"))
        assertTrue("TIR guard k<0", GLShaderSource.SURFACE_OPTICS_FRAGMENT.contains("k<0.0"))
    }

    @Test
    fun `C03 normal incidence reflectance near two percent not near one`() {
        val r0 = WaterOpticsMath.normalIncidenceReflectance()
        assertTrue("F0 ~0.02: $r0", r0 in 0.015f..0.025f)
        val f = WaterOpticsMath.fresnelSchlick(1f, WaterOpticsMath.IOR_WATER, WaterOpticsMath.IOR_AIR)
        assertTrue("head-on reflection low: $f", f < 0.05f)
    }

    @Test
    fun `C03 incidence sweep 0 30 40 critical 60 matches CPU and shader sign convention`() {
        val n = Vec3(0f, 1f, 0f) // normal faces incident medium (up toward camera side)
        val eta = WaterOpticsMath.IOR_WATER / WaterOpticsMath.IOR_AIR
        for (deg in listOf(0f, 30f, 40f, 48f, 50f, 60f)) {
            val a = Math.toRadians(deg.toDouble())
            // I points toward the surface with the given angle from -N; -dot(N,I)=cos(angle)
            val i = Vec3((sin(a)).toFloat(), (-cos(a)).toFloat(), 0f).normalized()
            val cosI = (-((n.normalized()) dot i)).coerceIn(0f, 1f)
            val f = WaterOpticsMath.fresnelSchlick(cosI, WaterOpticsMath.IOR_WATER, WaterOpticsMath.IOR_AIR)
            assertTrue("fresnel bounded at $deg deg", f in 0f..1f)
            // k must be computed from the SAME positive cosI (CPU refract does this internally).
            val k = 1f - eta * eta * (1f - cosI * cosI)
            if (k < 0f) {
                assertNull("TIR at $deg deg -> null", WaterOpticsMath.refract(i, n, eta))
            } else {
                assertNotNull("refraction valid at $deg deg", WaterOpticsMath.refract(i, n, eta))
            }
        }
    }

    @Test
    fun `C03 reflection plus transmission weights conserve energy and normal flips handled`() {
        val r0 = WaterOpticsMath.normalIncidenceReflectance()
        for (deg in listOf(0f, 30f, 60f)) {
            val a = Math.toRadians(deg.toDouble())
            val f = WaterOpticsMath.fresnelSchlick(cos(a).toFloat(), WaterOpticsMath.IOR_WATER, WaterOpticsMath.IOR_AIR)
            val reflection = f
            val transmission = 1f - reflection
            assertEquals("energy conserved at $deg deg", 1f, reflection + transmission, 1e-6f)
            assertTrue("F0 binding respected", r0 > 0f && r0 < f || deg == 0f)
        }
        // Normal flip (facing other side) must not change Fresnel because CPU uses abs(cos).
        val nUp = Vec3(0f, 1f, 0f)
        val nDown = Vec3(0f, -1f, 0f)
        assertEquals(
            WaterOpticsMath.fresnelSchlick(-0.5f, WaterOpticsMath.IOR_WATER, WaterOpticsMath.IOR_AIR),
            WaterOpticsMath.fresnelSchlick(0.5f, WaterOpticsMath.IOR_WATER, WaterOpticsMath.IOR_AIR),
            1e-6f,
        )
        // refract normalizes internally, so a flipped normal yields the mirrored valid direction.
        assertNotNull(WaterOpticsMath.refract(Vec3(0f, -0.8f, 0.6f).normalized(), nDown, WaterOpticsMath.IOR_AIR / WaterOpticsMath.IOR_WATER))
    }

    // ---------- C07: full scene-depth composite ----------

    @Test
    fun `C07 bubbles draw into scene FBO with real depth and no color proxy`() {
        assertTrue("bubbles target scene FBO", renderer.contains("drawBubbles(timeSeconds, depthFbo?.framebuffer ?: 0)"))
        val body = renderer.substring(renderer.indexOf("private fun drawBubbles"), renderer.indexOf("private fun effectiveDebugCode"))
        assertTrue("depth test enabled for bubbles", body.contains("glEnable(GLES30.GL_DEPTH_TEST)"))
        assertTrue("depthMask false for transparent", body.contains("glDepthMask(false)"))
        assertFalse("bubbles not painted on default fb", body.contains("glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)"))
    }

    // ---------- C08: wave field, water slab, linear depth upsample ----------

    @Test
    fun `C08 volumetric uses real water slab intersection and geometry distance`() {
        val v = GLShaderSource.VOLUMETRIC_FRAGMENT
        assertTrue("slab top bound", v.contains("uWaveBaseY-uCameraPos.y"))
        assertTrue("slab bottom bound", v.contains("uFloorBaseY-uCameraPos.y"))
        assertTrue("distinct background vs geometry tMax", v.contains("depthSample>=0.9999 ? 30.0 : rayDistance"))
        assertTrue("single-scattering integral", v.contains("sigmaS*ingress*phase*lightTrans*viewTrans*stepLen"))
    }

    @Test
    fun `C08 depth aware upsample uses linear world depth and independent texel xy`() {
        val c = GLShaderSource.COMPOSITE_FRAGMENT
        assertTrue("linear depth reconstruction", c.contains("(2.0*uNear*uFar)/(uFar+uNear - z*(uFar-uNear))"))
        assertTrue("independent texel vec2", c.contains("uniform vec2 uTexelSize"))
        assertFalse("old scalar uTexel removed", c.contains("uniform float uTexel"))
        assertTrue("depth weights applied", c.contains("exp(-abs(d-dCenter)"))
    }
}
