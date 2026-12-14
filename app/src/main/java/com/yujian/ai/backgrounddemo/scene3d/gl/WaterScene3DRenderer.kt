package com.yujian.ai.backgrounddemo.scene3d.gl

import android.opengl.GLES30
import com.yujian.ai.backgrounddemo.scene3d.WaterScene3D
import com.yujian.ai.backgrounddemo.scene3d.bubbles.WaterBubble3DSystem
import com.yujian.ai.backgrounddemo.scene3d.telemetry.FramebufferContract

/**
 * Real GLES3 renderer for Water World V2.
 *
 * Executed pass graph (Round01 + Round02):
 *   P01 Scene update (scene.updateScene)
 *   P02 Camera/light/wave/medium uniform update from the single scene
 *   P03 Floor geometry with WORLD-SPACE caustics shading (depth-tested)
 *   P03b Surface geometry with Fresnel/refraction/TIR + detail normal + medium attenuation
 *   P04 Depth attachment (offscreen FBO with depth24 + default framebuffer)
 *   Debug overlays: wireframe (GL_LINES), linear depth, normals
 *
 * Round03 adds low-res volumetric FBO + 3D bubbles; Round04 adds full profiler/quality.
 */
class WaterScene3DRenderer(val scene: WaterScene3D) {

    enum class DebugMode(val code: Int) {
        NEUTRAL(0), DEPTH(1), NORMAL(2), WIREFRAME(3), CAUSTICS_ONLY(4), OPTICS_ONLY(5);

        companion object { fun from(code: Int) = entries.find { it.code == code } ?: NEUTRAL }
    }

    private val res = WaterGpuResourceManager()
    private var neutralProgram = 0
    private var surfaceOpticsProgram = 0
    private var causticsProgram = 0
    private var wireProgram = 0
    private var volumetricProgram = 0
    private var compositeProgram = 0
    private var bubbleProgram = 0
    private var surfaceGpu: WaterGpuResourceManager.MeshGpu? = null
    private var floorGpu: WaterGpuResourceManager.MeshGpu? = null
    private var depthFbo: WaterGpuResourceManager.FboGpu? = null
    private var volumetricFbo: WaterGpuResourceManager.FboGpu? = null
    private var bubbleGpu: WaterGpuResourceManager.BubbleGpu? = null

    private val bubbles = WaterBubble3DSystem(maxCapacity = 48, seed = 42L)
    private var currentFbContract = FramebufferContract(1080, 2400, 0.5f)

    var ready: Boolean = false
        private set
    var initializedAtMs: Long = 0L
        private set
    var firstValidFrameDrawn: Boolean = false
        private set
    var debugMode: DebugMode = DebugMode.NEUTRAL
    var evidenceFboEnabled: Boolean = true
    var opticsEnabled: Boolean = true
    var volumetricEnabled: Boolean = true
    var volumetricScale: Float = 0.5f
    var bubblesEnabled: Boolean = true
    var lastCpuSubmitMs: Float = 0f
        private set

    private val passOrder = mutableListOf<String>()

    fun init(width: Int, height: Int) {
        if (ready) return
        val t0 = System.nanoTime()
        neutralProgram = res.compileProgram(GLShaderSource.SURFACE_VERTEX, GLShaderSource.DEPTH_FRAGMENT)
        surfaceOpticsProgram = res.compileProgram(GLShaderSource.SURFACE_VERTEX, GLShaderSource.SURFACE_OPTICS_FRAGMENT)
        causticsProgram = res.compileProgram(GLShaderSource.SURFACE_VERTEX, GLShaderSource.WORLD_CAUSTICS_FRAGMENT)
        wireProgram = res.compileProgram(GLShaderSource.SURFACE_VERTEX, GLShaderSource.SURFACE_EDGE_FRAGMENT)
        volumetricProgram = res.compileProgram(GLShaderSource.FULLSCREEN_VERTEX, GLShaderSource.VOLUMETRIC_FRAGMENT)
        compositeProgram = res.compileProgram(GLShaderSource.FULLSCREEN_VERTEX, GLShaderSource.COMPOSITE_FRAGMENT)
        bubbleProgram = res.compileProgram(GLShaderSource.BUBBLE_VERTEX, GLShaderSource.BUBBLE_FRAGMENT)
        if (neutralProgram == 0 || surfaceOpticsProgram == 0 || causticsProgram == 0 || wireProgram == 0 ||
            volumetricProgram == 0 || compositeProgram == 0 || bubbleProgram == 0
        ) {
            ready = false
            return
        }
        surfaceGpu = res.uploadMesh(scene.surface.buildMesh())
        floorGpu = res.uploadMesh(scene.floor.buildMesh())
        bubbleGpu = res.createBubbleRenderer()
        if (evidenceFboEnabled && width > 0 && height > 0) depthFbo = res.createFbo(width, height)
        setupVolumetricFbo(width, height)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthFunc(GLES30.GL_LESS)
        GLES30.glClearColor(0.34f, 0.83f, 0.94f, 1f)
        initializedAtMs = (System.nanoTime() - t0) / 1_000_000L
        ready = res.lastGlError() == GLES30.GL_NO_ERROR && res.lastError.isEmpty()
    }

    private fun deleteFbo(fbo: WaterGpuResourceManager.FboGpu?) {
        fbo?.let {
            GLES30.glDeleteFramebuffers(1, intArrayOf(it.framebuffer), 0)
            GLES30.glDeleteTextures(1, intArrayOf(it.colorTex), 0)
            GLES30.glDeleteRenderbuffers(1, intArrayOf(it.depthRbo), 0)
        }
    }

    private fun setupVolumetricFbo(width: Int, height: Int) {
        deleteFbo(volumetricFbo)
        currentFbContract = FramebufferContract(width.coerceAtLeast(1), height.coerceAtLeast(1), volumetricScale)
        volumetricFbo = if (width > 0 && height > 0) {
            res.createDepthTextureFbo(currentFbContract.width, currentFbContract.height)
        } else null
    }

    fun resize(width: Int, height: Int) {
        deleteFbo(depthFbo)
        depthFbo = if (evidenceFboEnabled && width > 0 && height > 0) res.createFbo(width, height) else null
        setupVolumetricFbo(width, height)
    }

    fun render(timeSeconds: Float, width: Int, height: Int) {
        if (!ready) return
        passOrder.clear()
        val cpuStart = System.nanoTime()

        // Real low-res FBO contract: recreate when scale changes (visible in P08 evidence).
        if (volumetricFbo == null || kotlin.math.abs(currentFbContract.scale - volumetricScale) > 0.01f) {
            setupVolumetricFbo(width, height)
        }
        scene.updateScene(timeSeconds, width.toFloat() / height.coerceAtLeast(1))
        bubbles.update(timeSeconds, scene.bubbleDensity.toInt(), 1.0f)
        passOrder.add("P01_SCENE_UPDATE")
        passOrder.add("P02_UNIFORMS")

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, depthFbo?.framebuffer ?: 0)
        GLES30.glViewport(0, 0, width, height)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)

        // P03: Floor — world-space caustics or neutral, depending on debug/optics state.
        val floorProgram = when {
            debugMode == DebugMode.CAUSTICS_ONLY -> causticsProgram
            opticsEnabled && debugMode !in setOf(DebugMode.DEPTH, DebugMode.NORMAL, DebugMode.WIREFRAME) -> causticsProgram
            else -> neutralProgram
        }
        floorGpu?.let { drawFloor(it, floorProgram, timeSeconds, neutralBase = FLOOR_COLOR) }
        passOrder.add("P03_FLOOR_WORLD_CAUSTICS")

        // P03b: Surface — full optics or neutral/debug.
        val useOptics = opticsEnabled && debugMode !in setOf(
            DebugMode.DEPTH, DebugMode.NORMAL, DebugMode.WIREFRAME, DebugMode.CAUSTICS_ONLY
        )
        val surfaceProgram = if (useOptics) surfaceOpticsProgram else neutralProgram
        surfaceGpu?.let {
            drawSurface(it, surfaceProgram, timeSeconds, useOptics = useOptics, neutralBase = SURFACE_COLOR)
        }
        passOrder.add("P03B_SURFACE_OPTICS")

        // P04: present. Redraw to default framebuffer so capture/statistics match the FBO contents.
        if (depthFbo != null) {
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            GLES30.glViewport(0, 0, width, height)
            GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
            GLES30.glEnable(GLES30.GL_DEPTH_TEST)
            floorGpu?.let { drawFloor(it, floorProgram, timeSeconds, neutralBase = FLOOR_COLOR) }
            surfaceGpu?.let { drawSurface(it, surfaceProgram, timeSeconds, useOptics = useOptics, neutralBase = SURFACE_COLOR) }
            passOrder.add("P04_PRESENT")
        }

        // P08: Volumetric scattering into a REAL low-res FBO (reduced pixel work).
        if (volumetricEnabled && scene.volumetricEnabled && debugMode !in setOf(
                DebugMode.DEPTH, DebugMode.NORMAL, DebugMode.WIREFRAME, DebugMode.CAUSTICS_ONLY
            )) {
            drawVolumetric(timeSeconds, width, height)
        }

        // P10: 3D bubbles as instanced billboards, camera-projected, depth-tested, additive blend.
        if (bubblesEnabled && scene.bubblesEnabled && debugMode !in setOf(
                DebugMode.DEPTH, DebugMode.NORMAL, DebugMode.WIREFRAME
            )) {
            drawBubbles(timeSeconds)
        }

        if (debugMode == DebugMode.WIREFRAME) drawWireframe(timeSeconds)
        if (debugMode == DebugMode.OPTICS_ONLY) passOrder.add("PASS_PREVIEW_OPTICS_ONLY")
        if (debugMode == DebugMode.CAUSTICS_ONLY) passOrder.add("PASS_PREVIEW_CAUSTICS_ONLY")

        lastCpuSubmitMs = (System.nanoTime() - cpuStart) / 1_000_000f
        if (!firstValidFrameDrawn && res.lastGlError() == GLES30.GL_NO_ERROR) firstValidFrameDrawn = true
    }

    private fun commonUniforms(program: Int, timeSeconds: Float) {
        GLES30.glUniformMatrix4fv(loc(program, "uViewProj"), 1, false, scene.camera.viewProjectionArray(), 0)
        GLES30.glUniform1f(loc(program, "uTime"), timeSeconds)
        GLES30.glUniform1i(loc(program, "uDeform"), 1) // vertex shader reads Gerstner from xz
        GLES30.glUniform1i(loc(program, "uDebugMode"), effectiveDebugCode())
        GLES30.glUniform1f(loc(program, "uNear"), scene.camera.config.near)
        GLES30.glUniform1f(loc(program, "uFar"), scene.camera.config.far)
    }

    /** Neutral/debug fragment uniforms (Round01 program). */
    private fun neutralUniforms(program: Int, timeSeconds: Float, base: FloatArray) {
        commonUniforms(program, timeSeconds)
        GLES30.glUniform1i(loc(program, "uDeform"), 1)
        GLES30.glUniform3f(loc(program, "uBaseColor"), base[0], base[1], base[2])
        GLES30.glUniformMatrix4fv(loc(program, "uModel"), 1, false, IDENTITY, 0)
    }

    private fun drawFloor(m: WaterGpuResourceManager.MeshGpu, program: Int, t: Float, neutralBase: FloatArray) {
        GLES30.glUseProgram(program)
        if (program == causticsProgram) {
            bindCausticsUniforms(t)
        } else {
            neutralUniforms(program, t, neutralBase)
        }
        GLES30.glBindVertexArray(m.vao)
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, m.indexCount, GLES30.GL_UNSIGNED_INT, 0)
        GLES30.glBindVertexArray(0)
    }

    private fun drawSurface(m: WaterGpuResourceManager.MeshGpu, program: Int, t: Float, useOptics: Boolean, neutralBase: FloatArray) {
        GLES30.glUseProgram(program)
        if (useOptics) bindSurfaceOpticsUniforms(t) else neutralUniforms(program, t, neutralBase)
        GLES30.glBindVertexArray(m.vao)
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, m.indexCount, GLES30.GL_UNSIGNED_INT, 0)
        GLES30.glBindVertexArray(0)
    }

    private fun bindCausticsUniforms(t: Float) {
        commonUniforms(causticsProgram, t)
        GLES30.glUniform1f(loc(causticsProgram, "uCausticsStrength"), scene.causticsStrength)
        GLES30.glUniform1f(loc(causticsProgram, "uCausticsFrequency"), scene.causticsFrequency)
        GLES30.glUniform3f(
            loc(causticsProgram, "uLightDir"),
            scene.lightDirection.x, scene.lightDirection.y, scene.lightDirection.z,
        )
        GLES30.glUniform3f(
            loc(causticsProgram, "uWaterTint"),
            scene.waterTint[0], scene.waterTint[1], scene.waterTint[2],
        )
    }

    private fun bindSurfaceOpticsUniforms(t: Float) {
        commonUniforms(surfaceOpticsProgram, t)
        val p = surfaceOpticsProgram
        GLES30.glUniform3f(
            loc(p, "uCameraPos"),
            scene.camera.eyePosition.x, scene.camera.eyePosition.y, scene.camera.eyePosition.z,
        )
        GLES30.glUniform3f(loc(p, "uLightDir"), scene.lightDirection.x, scene.lightDirection.y, scene.lightDirection.z)
        GLES30.glUniform3f(loc(p, "uLightColor"), scene.lightColor[0], scene.lightColor[1], scene.lightColor[2])
        GLES30.glUniform1f(loc(p, "uLightIntensity"), scene.lightIntensity)
        GLES30.glUniform1f(loc(p, "uDetailNormal"), scene.detailNormalStrength)
        GLES30.glUniform1f(loc(p, "uFresnelStrength"), scene.fresnelStrength)
        GLES30.glUniform1f(loc(p, "uRefractionStrength"), scene.refractionStrength)
        GLES30.glUniform1f(loc(p, "uSpecularStrength"), scene.specularStrength)
        GLES30.glUniform3fv(loc(p, "uSigmaA"), 3, scene.medium.sigmaA, 0)
        GLES30.glUniform3fv(loc(p, "uSigmaS"), 3, scene.medium.sigmaS, 0)
        GLES30.glUniform1f(loc(p, "uClarity"), scene.medium.clarity)
        GLES30.glUniform3fv(loc(p, "uWaterTint"), 3, scene.waterTint, 0)
    }

    /** Render volumetric scattering into the low-res FBO, then additively composite onto default FB. */
    private fun drawVolumetric(t: Float, width: Int, height: Int) {
        val vf = volumetricFbo ?: return
        val p = volumetricProgram
        // Pass A: ray-march at reduced resolution. Bind the depth texture from the depth FBO as input.
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, vf.framebuffer)
        GLES30.glViewport(0, 0, vf.width, vf.height)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glUseProgram(p)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, depthFbo?.colorTex ?: 0)
        GLES30.glUniform1i(loc(p, "uSceneDepth"), 0)
        GLES30.glUniformMatrix4fv(loc(p, "uInvViewProj"), 1, false, scene.camera.inverseViewProjectionArray(), 0)
        GLES30.glUniform3f(loc(p, "uCameraPos"), scene.camera.eyePosition.x, scene.camera.eyePosition.y, scene.camera.eyePosition.z)
        GLES30.glUniform3f(loc(p, "uLightDir"), scene.lightDirection.x, scene.lightDirection.y, scene.lightDirection.z)
        GLES30.glUniform3f(loc(p, "uLightColor"), scene.lightColor[0], scene.lightColor[1], scene.lightColor[2])
        GLES30.glUniform1f(loc(p, "uTime"), t)
        GLES30.glUniform1i(loc(p, "uSteps"), scene.volumetricSteps)
        GLES30.glUniform1f(loc(p, "uStrength"), scene.volumetricStrength)
        GLES30.glUniform3fv(loc(p, "uSigmaA"), 3, scene.medium.sigmaA, 0)
        GLES30.glUniform3fv(loc(p, "uSigmaS"), 3, scene.medium.sigmaS, 0)
        GLES30.glUniform1f(loc(p, "uNear"), scene.camera.config.near)
        GLES30.glUniform1f(loc(p, "uFar"), scene.camera.config.far)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3) // fullscreen triangle

        // Pass B: additive, bilinear upsample of the low-res volumetric texture to full framebuffer.
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glViewport(0, 0, width, height)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        compositeAdditive(vf.colorTex, scene.volumetricStrength)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        passOrder.add("P08_VOLUMETRIC_LOWRES_${currentFbContract.width}x${currentFbContract.height}")
        passOrder.add("P09_DEPTH_AWARE_UPSAMPLE")
    }

    /** Additive, depth-aware fullscreen composite of an upsampled texture (volumetric result). */
    private fun compositeAdditive(tex: Int, intensity: Float) {
        val p = compositeProgram
        GLES30.glUseProgram(p)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex)
        GLES30.glUniform1i(loc(p, "uTexture"), 0)
        GLES30.glUniform1f(loc(p, "uIntensity"), intensity)
        GLES30.glBindVertexArray(0)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
    }

    /** Draw instanced world-space bubbles with camera-projected billboards. */
    private fun drawBubbles(t: Float) {
        val bg = bubbleGpu ?: return
        val data = bubbles.instanceData()
        if (data.isEmpty()) return
        res.updateBubbleInstances(bg, data)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        val p = bubbleProgram
        GLES30.glUseProgram(p)
        GLES30.glUniformMatrix4fv(loc(p, "uViewProj"), 1, false, scene.camera.viewProjectionArray(), 0)
        // Camera right/up from the view matrix rows (column-major: row0=(m0,m4,m8), row1=(m1,m5,m9)).
        val v = scene.camera.view.data
        GLES30.glUniform3f(loc(p, "uCameraRight"), v[0], v[4], v[8])
        GLES30.glUniform3f(loc(p, "uCameraUp"), v[1], v[5], v[9])
        GLES30.glUniform3f(loc(p, "uLightDir"), scene.lightDirection.x, scene.lightDirection.y, scene.lightDirection.z)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glDepthMask(false)
        GLES30.glBindVertexArray(bg.quadVao)
        GLES30.glDrawArraysInstanced(GLES30.GL_TRIANGLE_STRIP, 0, 4, data.size / 5)
        GLES30.glBindVertexArray(0)
        GLES30.glDepthMask(true)
        GLES30.glDisable(GLES30.GL_BLEND)
        passOrder.add("P10_BUBBLES_INSTANCED_${data.size / 5}")
    }

    private fun effectiveDebugCode(): Int = when (debugMode) {
        DebugMode.DEPTH -> 1
        DebugMode.NORMAL -> 2
        else -> 0
    }

    private fun drawWireframe(t: Float) {
        GLES30.glUseProgram(wireProgram)
        GLES30.glUniformMatrix4fv(loc(wireProgram, "uViewProj"), 1, false, scene.camera.viewProjectionArray(), 0)
        GLES30.glUniform1f(loc(wireProgram, "uTime"), t)
        GLES30.glUniform1i(loc(wireProgram, "uDeform"), 1)
        listOfNotNull(surfaceGpu, floorGpu).forEach { m ->
            GLES30.glBindVertexArray(m.vao)
            GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, m.edgeIbo)
            GLES30.glDrawElements(GLES30.GL_LINES, m.edgeIndexCount, GLES30.GL_UNSIGNED_INT, 0)
        }
        GLES30.glBindVertexArray(0)
        passOrder.add("DEBUG_WIREFRAME_LINES")
    }

    /** Cached uniform location (avoid repeated glGetUniformLocation in hot path). */
    private val locCache = HashMap<Pair<Int, String>, Int>()
    private fun loc(program: Int, name: String): Int = locCache.getOrPut(program to name) {
        GLES30.glGetUniformLocation(program, name)
    }

    fun meshStatistics(): Map<String, Any> = mapOf(
        "surface" to scene.surface.buildMesh().statistics(),
        "floor" to scene.floor.buildMesh().statistics(),
        "gpu_objects" to res.liveObjectCounts(),
        "shader_compile_log" to res.shaderCompileLog.ifEmpty { "OK" },
        "gl_error" to res.lastGlError(),
        "optical_parameters" to scene.opticalConfig(),
        "executed_passes" to passOrder.toList(),
    )

    fun release() {
        ready = false
        firstValidFrameDrawn = false
        res.releaseAll()
        locCache.clear()
    }

    companion object {
        private val SURFACE_COLOR = floatArrayOf(0.52f, 0.90f, 0.98f)
        private val FLOOR_COLOR = floatArrayOf(0.16f, 0.62f, 0.70f)
        private val IDENTITY = floatArrayOf(
            1f,0f,0f,0f, 0f,1f,0f,0f, 0f,0f,1f,0f, 0f,0f,0f,1f,
        )
    }
}
