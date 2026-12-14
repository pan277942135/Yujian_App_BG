package com.yujian.ai.backgrounddemo.scene3d.gl

import android.opengl.GLES30
import com.yujian.ai.backgrounddemo.scene3d.WaterScene3D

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
    private var surfaceGpu: WaterGpuResourceManager.MeshGpu? = null
    private var floorGpu: WaterGpuResourceManager.MeshGpu? = null
    private var depthFbo: WaterGpuResourceManager.FboGpu? = null

    var ready: Boolean = false
        private set
    var initializedAtMs: Long = 0L
        private set
    var firstValidFrameDrawn: Boolean = false
        private set
    var debugMode: DebugMode = DebugMode.NEUTRAL
    var evidenceFboEnabled: Boolean = true
    var opticsEnabled: Boolean = true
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
        if (neutralProgram == 0 || surfaceOpticsProgram == 0 || causticsProgram == 0 || wireProgram == 0) {
            ready = false
            return
        }
        surfaceGpu = res.uploadMesh(scene.surface.buildMesh())
        floorGpu = res.uploadMesh(scene.floor.buildMesh())
        if (evidenceFboEnabled && width > 0 && height > 0) depthFbo = res.createFbo(width, height)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthFunc(GLES30.GL_LESS)
        GLES30.glClearColor(0.34f, 0.83f, 0.94f, 1f)
        initializedAtMs = (System.nanoTime() - t0) / 1_000_000L
        ready = res.lastGlError() == GLES30.GL_NO_ERROR && res.lastError.isEmpty()
    }

    fun resize(width: Int, height: Int) {
        depthFbo?.let {
            GLES30.glDeleteFramebuffers(1, intArrayOf(it.framebuffer), 0)
            GLES30.glDeleteTextures(1, intArrayOf(it.colorTex), 0)
            GLES30.glDeleteRenderbuffers(1, intArrayOf(it.depthRbo), 0)
        }
        depthFbo = if (evidenceFboEnabled && width > 0 && height > 0) res.createFbo(width, height) else null
    }

    fun render(timeSeconds: Float, width: Int, height: Int) {
        if (!ready) return
        passOrder.clear()
        val cpuStart = System.nanoTime()

        scene.updateScene(timeSeconds, width.toFloat() / height.coerceAtLeast(1))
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
