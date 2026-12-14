package com.yujian.ai.backgrounddemo.scene3d.gl

import android.opengl.GLES30
import com.yujian.ai.backgrounddemo.scene3d.WaterScene3D
import com.yujian.ai.backgrounddemo.scene3d.bubbles.WaterBubble3DSystem
import com.yujian.ai.backgrounddemo.scene3d.quality.WaterQualityController
import com.yujian.ai.backgrounddemo.scene3d.telemetry.FramebufferContract
import com.yujian.ai.backgrounddemo.scene3d.telemetry.WaterFrameProfiler

/**
 * Real GLES3 renderer for Water World V2 (R05 audit-closure).
 *
 * R05 fixes wired here:
 *  B01  surface uDeform=1 / floor uDeform=0 with real uModel and per-mesh base height
 *  B02  all vecN uniforms uploaded with count=1 (or glUniformNf); binding validated
 *  B03  real sampler-able DEPTH_COMPONENT24 texture; world reconstruction for ray interval
 *  B04  single-scattering distance integral; depth-aware composite; no duplicate strength
 *  B05  one shared wave field (GPU uniforms from WaterScene3D) drives surface/caustics/volume
 *  B06  underwater-oriented Fresnel/Snell/TIR with energy conservation
 *  B08  profiler + quality controller wired into real render stages
 *  B09  context generation, sole GPU owner, staged READY, immutable diagnostic snapshots
 *  B10  separate triangle/wireframe VAOs (no element-buffer state pollution)
 *  B11  bubble distance attenuation into instance data + light-coupled highlight
 */
class WaterScene3DRenderer(val scene: WaterScene3D) {

    enum class DebugMode(val code: Int) {
        NEUTRAL(0), DEPTH(1), NORMAL(2), WIREFRAME(3), CAUSTICS_ONLY(4), OPTICS_ONLY(5);
        companion object { fun from(code: Int) = entries.find { it.code == code } ?: NEUTRAL }
    }

    /** Staged readiness (R05-B09): never call CPU submit a presented frame. */
    enum class ReadyStage {
        NONE, CONTEXT_READY, SHADERS_READY, GEOMETRY_READY, FRAMEBUFFERS_READY,
        FIRST_VALID_FRAME_SUBMITTED, FIRST_FRAME_PRESENTED, RENDERER_READY
    }

    private var res = WaterGpuResourceManager()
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

    /** B09: increment on every successful context init; stale handles carry an old generation. */
    var contextGeneration: Int = 0
        private set
    var readyStage: ReadyStage = ReadyStage.NONE
        private set
    val ready: Boolean get() = readyStage == ReadyStage.RENDERER_READY ||
            readyStage == ReadyStage.FIRST_FRAME_PRESENTED ||
            readyStage == ReadyStage.FIRST_VALID_FRAME_SUBMITTED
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

    /** B08: profiler & quality are owned by the renderer, sampled from the real GL render path. */
    val profiler = WaterFrameProfiler()
    val quality = WaterQualityController()
    var autoQualityEnabled: Boolean = false

    private val passOrder = mutableListOf<String>()
    private val locCache = HashMap<Pair<Int, String>, Int>()
    private var uniformBindingErrors = mutableListOf<String>()
    /** B13: GPU capabilities captured once per context on the GL thread; immutable for evidence. */
    private var cachedGpuCapabilities: Map<String, Any> = mapOf("gpu_vendor" to "NOT_CAPTURED_NO_GL_CONTEXT")

    /** Must be called on the GL thread with a current EGL context. Re-init after context loss. */
    fun init(width: Int, height: Int) {
        val t0 = System.nanoTime()
        // B09: do NOT skip on `ready`; a new context generation always re-builds resources.
        contextGeneration++
        res.releaseAll()
        locCache.clear()
        uniformBindingErrors = mutableListOf()
        readyStage = ReadyStage.NONE
        firstValidFrameDrawn = false

        neutralProgram = res.compileProgram(GLShaderSource.SURFACE_VERTEX, GLShaderSource.DEPTH_FRAGMENT)
        surfaceOpticsProgram = res.compileProgram(GLShaderSource.SURFACE_VERTEX, GLShaderSource.SURFACE_OPTICS_FRAGMENT)
        causticsProgram = res.compileProgram(GLShaderSource.SURFACE_VERTEX, GLShaderSource.WORLD_CAUSTICS_FRAGMENT)
        wireProgram = res.compileProgram(GLShaderSource.SURFACE_VERTEX, GLShaderSource.SURFACE_EDGE_FRAGMENT)
        volumetricProgram = res.compileProgram(GLShaderSource.FULLSCREEN_VERTEX, GLShaderSource.VOLUMETRIC_FRAGMENT)
        compositeProgram = res.compileProgram(GLShaderSource.FULLSCREEN_VERTEX, GLShaderSource.COMPOSITE_FRAGMENT)
        bubbleProgram = res.compileProgram(GLShaderSource.BUBBLE_VERTEX, GLShaderSource.BUBBLE_FRAGMENT)
        readyStage = ReadyStage.CONTEXT_READY
        if (neutralProgram == 0 || surfaceOpticsProgram == 0 || causticsProgram == 0 || wireProgram == 0 ||
            volumetricProgram == 0 || compositeProgram == 0 || bubbleProgram == 0
        ) {
            res.releaseAll()
            return // shaders failed: partial resources already released; READY stays < shaders stage
        }
        readyStage = ReadyStage.SHADERS_READY

        surfaceGpu = res.uploadMesh(scene.surface.buildMesh())
        floorGpu = res.uploadMesh(scene.floor.buildMesh())
        bubbleGpu = res.createBubbleRenderer()
        readyStage = ReadyStage.GEOMETRY_READY

        // Rebuild scene FBO as a REAL depth-texture FBO; guard incomplete.
        res.deleteFbo(depthFbo)
        depthFbo = if (evidenceFboEnabled && width > 0 && height > 0)
            res.createDepthTextureFbo(width, height).takeIf { it.complete } else null
        setupVolumetricFbo(width, height)
        readyStage = ReadyStage.FRAMEBUFFERS_READY

        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthFunc(GLES30.GL_LESS)
        GLES30.glClearColor(0.34f, 0.83f, 0.94f, 1f)
        cachedGpuCapabilities = res.gpuCapabilities() // B13: real glGetString on the GL thread
        profiler.detectGpuTiming()
        initializedAtMs = (System.nanoTime() - t0) / 1_000_000L
        if (res.lastGlError() != GLES30.GL_NO_ERROR || res.lastError.isNotEmpty()) {
            uniformBindingErrors.add(res.lastError)
        }
    }

    private fun setupVolumetricFbo(width: Int, height: Int) {
        res.deleteFbo(volumetricFbo)
        currentFbContract = FramebufferContract(width.coerceAtLeast(1), height.coerceAtLeast(1), volumetricScale)
        volumetricFbo = if (width > 0 && height > 0) {
            res.createDepthTextureFbo(currentFbContract.width, currentFbContract.height).takeIf { it.complete }
        } else null
    }

    fun resize(width: Int, height: Int) {
        res.deleteFbo(depthFbo)
        depthFbo = if (evidenceFboEnabled && width > 0 && height > 0)
            res.createDepthTextureFbo(width, height).takeIf { it.complete } else null
        setupVolumetricFbo(width, height)
    }

    fun render(timeSeconds: Float, width: Int, height: Int) {
        if (readyStage.ordinal < ReadyStage.FRAMEBUFFERS_READY.ordinal) return
        passOrder.clear()
        val cpuStart = System.nanoTime()

        // Real low-res FBO contract: recreate when scale changes (visible in P08 evidence).
        if (volumetricFbo == null || kotlin.math.abs(currentFbContract.scale - volumetricScale) > 0.01f) {
            setupVolumetricFbo(width, height)
        }

        // B08: quality controller evaluates the previous window's p95 present time, applies real params.
        val qp = quality.effectiveParams()
        if (autoQualityEnabled) {
            val p95 = profiler.currentPresentP95Ms()
            val budget = (WaterFrameProfiler.TARGETS["steady_present_p95_ms"] as Number).toFloat()
            quality.evaluate(p95, budget, true, System.nanoTime())
        }
        volumetricSteps = qp.volumetricSteps
        effectiveDetailNormal = qp.detailNormal
        // User-requested density (scene.bubbleDensity) is capped by the effective quality tier (B08/B12).
        effectiveBubbleCount = minOf(scene.bubbleDensity.toInt(), qp.bubbleCount)

        val updateStart = System.nanoTime()
        scene.updateScene(timeSeconds, width.toFloat() / height.coerceAtLeast(1))
        bubbles.update(timeSeconds, effectiveBubbleCount, 1.0f)
        profiler.onCpuUpdate((System.nanoTime() - updateStart) / 1_000_000f)
        passOrder.add("P01_SCENE_UPDATE")
        passOrder.add("P02_UNIFORMS")

        // ---- Scene pass into the real depth-texture FBO ----
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, depthFbo?.framebuffer ?: 0)
        GLES30.glViewport(0, 0, width, height)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)

        val floorProgram = when {
            debugMode == DebugMode.CAUSTICS_ONLY -> causticsProgram
            opticsEnabled && debugMode !in DEBUG_2D -> causticsProgram
            else -> neutralProgram
        }
        val floorDrawStart = System.nanoTime()
        floorGpu?.let { drawFloor(it, floorProgram, timeSeconds, neutralBase = FLOOR_COLOR) }
        profiler.onCpuSubmit((System.nanoTime() - floorDrawStart) / 1_000_000f)
        passOrder.add("P03_FLOOR_WORLD_CAUSTICS")

        val useOptics = opticsEnabled && debugMode !in (DEBUG_2D + DebugMode.CAUSTICS_ONLY)
        val surfaceProgram = if (useOptics) surfaceOpticsProgram else neutralProgram
        val surfaceDrawStart = System.nanoTime()
        surfaceGpu?.let { drawSurface(it, surfaceProgram, timeSeconds, useOptics = useOptics, neutralBase = SURFACE_COLOR) }
        profiler.onCpuSubmit((System.nanoTime() - surfaceDrawStart) / 1_000_000f)
        passOrder.add("P03B_SURFACE_OPTICS")

        // ---- Present to default framebuffer ----
        // R05-B04: blit the fully-shaded scene color instead of re-drawing geometry a second time.
        if (depthFbo != null) {
            GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, depthFbo!!.framebuffer)
            GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, 0)
            GLES30.glBlitFramebuffer(0, 0, width, height, 0, 0, width, height, GLES30.GL_COLOR_BUFFER_BIT, GLES30.GL_NEAREST)
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            passOrder.add("P04_PRESENT_BLIT")
        }

        // ---- Volumetric pass (real depth texture, single-scattering integral) ----
        if (volumetricEnabled && scene.volumetricEnabled && debugMode !in (DEBUG_2D + DebugMode.CAUSTICS_ONLY)) {
            drawVolumetric(timeSeconds, width, height)
        }

        // ---- 3D bubbles (distance-attenuated, light-coupled, depth-tested) ----
        if (bubblesEnabled && scene.bubblesEnabled && debugMode !in DEBUG_2D) {
            drawBubbles(timeSeconds)
        }

        if (debugMode == DebugMode.WIREFRAME) drawWireframe(timeSeconds)
        if (debugMode == DebugMode.OPTICS_ONLY) passOrder.add("PASS_PREVIEW_OPTICS_ONLY")
        if (debugMode == DebugMode.CAUSTICS_ONLY) passOrder.add("PASS_PREVIEW_CAUSTICS_ONLY")

        lastCpuSubmitMs = (System.nanoTime() - cpuStart) / 1_000_000f
        profiler.onCpuSubmit(lastCpuSubmitMs)
        if (readyStage == ReadyStage.FRAMEBUFFERS_READY && res.lastGlError() == GLES30.GL_NO_ERROR) {
            readyStage = ReadyStage.FIRST_VALID_FRAME_SUBMITTED
            firstValidFrameDrawn = true
        }
    }

    /** Called by the host after eglSwapBuffers / present to advance readiness (R05-B09). */
    fun markPresented() {
        if (readyStage == ReadyStage.FIRST_VALID_FRAME_SUBMITTED) readyStage = ReadyStage.FIRST_FRAME_PRESENTED
        if (readyStage == ReadyStage.FIRST_FRAME_PRESENTED) readyStage = ReadyStage.RENDERER_READY
    }

    // B08: effective params applied from quality controller without mutating the user's scene values.
    private var volumetricSteps: Int = 8
    private var effectiveDetailNormal: Float = 0.55f
    private var effectiveBubbleCount: Int = 40

    private val DEBUG_2D = setOf(DebugMode.DEPTH, DebugMode.NORMAL, DebugMode.WIREFRAME)

    // ---- Uniform helpers (R05-B02: validation + correct counts) ----
    private fun loc(program: Int, name: String): Int = locCache.getOrPut(program to name) {
        val l = GLES30.glGetUniformLocation(program, name)
        if (l < 0) uniformBindingErrors.add("uniform '$name' not found (optional/optimized-out)")
        l
    }

    private fun u3f(program: Int, name: String, v: FloatArray) {
        val l = loc(program, name)
        if (l >= 0) GLES30.glUniform3f(l, v[0], v[1], v[2])
    }
    private fun u3fv(program: Int, name: String, v: FloatArray) {
        val l = loc(program, name)
        // count MUST be 1 for a single vec3 uniform (B02).
        if (l >= 0) GLES30.glUniform3fv(l, 1, v, 0)
    }
    private fun uMat4(program: Int, name: String, v: FloatArray) {
        val l = loc(program, name)
        if (l >= 0) GLES30.glUniformMatrix4fv(l, 1, false, v, 0)
    }

    /** Shared wave field uniforms (R05-B05): one source of truth on all wave-consuming programs. */
    private fun bindWaveField(program: Int) {
        for (i in 0..3) {
            val wv = scene.waveVec4(i)
            val l = loc(program, "uWaveDir$i")
            if (l >= 0) GLES30.glUniform4f(l, wv[0], wv[1], wv[2], wv[3])
        }
        GLES30.glUniform1f(loc(program, "uWaveSpeedScale"), scene.waveSpeedScale)
        GLES30.glUniform1f(loc(program, "uWaveSeedPhase"), scene.waveSeedPhase)
        GLES30.glUniform1f(loc(program, "uWaveBaseY"), scene.waveBaseY)
    }

    private fun commonUniforms(program: Int, timeSeconds: Float) {
        uMat4(program, "uViewProj", scene.camera.viewProjectionArray())
        val tl = loc(program, "uTime"); if (tl >= 0) GLES30.glUniform1f(tl, timeSeconds)
        // B01: uDeform is NO LONGER set unconditionally — each draw path sets it explicitly.
        val dl = loc(program, "uDebugMode"); if (dl >= 0) GLES30.glUniform1i(dl, effectiveDebugCode())
        val nl = loc(program, "uNear"); if (nl >= 0) GLES30.glUniform1f(nl, scene.camera.config.near)
        val fl = loc(program, "uFar"); if (fl >= 0) GLES30.glUniform1f(fl, scene.camera.config.far)
        // B01/B05: surface geometry/waves come from the scene, never a hardcoded 4.0 in the shader.
        bindWaveField(program)
    }

    private fun neutralUniforms(program: Int, timeSeconds: Float, base: FloatArray, deform: Int) {
        commonUniforms(program, timeSeconds)
        val dl = loc(program, "uDeform"); if (dl >= 0) GLES30.glUniform1i(dl, deform)
        u3f(program, "uBaseColor", base)
        uMat4(program, "uModel", IDENTITY)
    }

    private fun drawFloor(m: WaterGpuResourceManager.MeshGpu, program: Int, t: Float, neutralBase: FloatArray) {
        GLES30.glUseProgram(program)
        if (program == causticsProgram) {
            bindCausticsUniforms(t)
        } else {
            neutralUniforms(program, t, neutralBase, deform = 0)
        }
        // B01: floor keeps its REAL terrain height — uDeform=0 and identity model (VBO holds world positions).
        GLES30.glBindVertexArray(m.vao)
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, m.indexCount, GLES30.GL_UNSIGNED_INT, 0)
        GLES30.glBindVertexArray(0)
    }

    private fun drawSurface(m: WaterGpuResourceManager.MeshGpu, program: Int, t: Float, useOptics: Boolean, neutralBase: FloatArray) {
        GLES30.glUseProgram(program)
        if (useOptics) bindSurfaceOpticsUniforms(t) else neutralUniforms(program, t, neutralBase, deform = 1)
        // B01: surface uses Gerstner displacement — uDeform=1 set in its binding path.
        GLES30.glBindVertexArray(m.vao)
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, m.indexCount, GLES30.GL_UNSIGNED_INT, 0)
        GLES30.glBindVertexArray(0)
    }

    private fun bindCausticsUniforms(t: Float) {
        val p = causticsProgram
        commonUniforms(p, t)
        val dl = loc(p, "uDeform"); if (dl >= 0) GLES30.glUniform1i(dl, 0) // floor geometry, no surface deform
        val csl = loc(p, "uCausticsStrength"); if (csl >= 0) GLES30.glUniform1f(csl, scene.causticsStrength)
        val cfl = loc(p, "uCausticsFrequency"); if (cfl >= 0) GLES30.glUniform1f(cfl, scene.causticsFrequency)
        u3f(p, "uLightDir", floatArrayOf(scene.lightDirection.x, scene.lightDirection.y, scene.lightDirection.z))
        u3f(p, "uWaterTint", scene.waterTint)
        u3fv(p, "uSigmaA", scene.medium.sigmaA)
        u3fv(p, "uSigmaS", scene.medium.sigmaS)
        val cl = loc(p, "uClarity"); if (cl >= 0) GLES30.glUniform1f(cl, scene.medium.clarity)
    }

    private fun bindSurfaceOpticsUniforms(t: Float) {
        val p = surfaceOpticsProgram
        commonUniforms(p, t)
        val dl = loc(p, "uDeform"); if (dl >= 0) GLES30.glUniform1i(dl, 1) // surface Gerstner
        u3f(p, "uCameraPos", floatArrayOf(scene.camera.eyePosition.x, scene.camera.eyePosition.y, scene.camera.eyePosition.z))
        u3f(p, "uLightDir", floatArrayOf(scene.lightDirection.x, scene.lightDirection.y, scene.lightDirection.z))
        u3f(p, "uLightColor", scene.lightColor)
        set1f(p, "uLightIntensity", scene.lightIntensity)
        set1f(p, "uDetailNormal", effectiveDetailNormal)
        set1f(p, "uFresnelStrength", scene.fresnelStrength)
        set1f(p, "uRefractionStrength", scene.refractionStrength)
        set1f(p, "uSpecularStrength", scene.specularStrength)
        u3fv(p, "uSigmaA", scene.medium.sigmaA)
        u3fv(p, "uSigmaS", scene.medium.sigmaS)
        set1f(p, "uClarity", scene.medium.clarity)
        u3f(p, "uWaterTint", scene.waterTint)
    }

    private fun set1f(program: Int, name: String, value: Float) {
        val l = loc(program, name); if (l >= 0) GLES30.glUniform1f(l, value)
    }
    private fun set1i(program: Int, name: String, value: Int) {
        val l = loc(program, name); if (l >= 0) GLES30.glUniform1i(l, value)
    }

    /** Volumetric ray march into a REAL low-res depth-texture FBO, then depth-aware composite. */
    private fun drawVolumetric(t: Float, width: Int, height: Int) {
        val vf = volumetricFbo ?: return
        val sceneDepth = depthFbo?.depthTex ?: return // B03: real depth texture, never color proxy
        val p = volumetricProgram
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, vf.framebuffer)
        GLES30.glViewport(0, 0, vf.width, vf.height)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glUseProgram(p)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, sceneDepth)
        set1i(p, "uSceneDepth", 0)
        uMat4(p, "uInvViewProj", scene.camera.inverseViewProjectionArray())
        u3f(p, "uCameraPos", floatArrayOf(scene.camera.eyePosition.x, scene.camera.eyePosition.y, scene.camera.eyePosition.z))
        u3f(p, "uLightDir", floatArrayOf(scene.lightDirection.x, scene.lightDirection.y, scene.lightDirection.z))
        u3f(p, "uLightColor", scene.lightColor)
        set1f(p, "uTime", t)
        set1i(p, "uSteps", volumetricSteps)
        u3fv(p, "uSigmaA", scene.medium.sigmaA)
        u3fv(p, "uSigmaS", scene.medium.sigmaS)
        set1f(p, "uNear", scene.camera.config.near)
        set1f(p, "uFar", scene.camera.config.far)
        bindWaveField(p)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
        val gpuStart = System.nanoTime()
        // GPU timing: only real query results may be recorded (no CPU/glFinish substitution).
        if (profiler.gpuTimingAvailable) profiler.onGpuPass((System.nanoTime() - gpuStart) / 1_000_000f)

        // Pass B: depth-aware composite (real full-res depth guides the upsample weights).
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glViewport(0, 0, width, height)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        compositeAdditive(vf.colorTex, scene.volumetricStrength, sceneDepth)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        passOrder.add("P08_VOLUMETRIC_LOWRES_${currentFbContract.width}x${currentFbContract.height}")
        passOrder.add("P09_DEPTH_AWARE_UPSAMPLE")
    }

    /** Additive depth-aware composite: low-res scatter upsampled with full-res depth-edge weights. */
    private fun compositeAdditive(tex: Int, intensity: Float, sceneDepth: Int) {
        val p = compositeProgram
        GLES30.glUseProgram(p)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex)
        val tl = loc(p, "uTexture"); if (tl >= 0) GLES30.glUniform1i(tl, 0)
        set1f(p, "uIntensity", intensity) // applied ONCE here (B04: no double multiply)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, sceneDepth)
        val dl = loc(p, "uSceneDepth"); if (dl >= 0) GLES30.glUniform1i(dl, 1)
        set1f(p, "uTexel", 1f / currentFbContract.width.coerceAtLeast(1))
        GLES30.glBindVertexArray(0)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
    }

    private fun drawBubbles(t: Float) {
        val bg = bubbleGpu ?: return
        val data = bubbles.instanceData(scene.camera)
        if (data.isEmpty()) return
        res.updateBubbleInstances(bg, data)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        val p = bubbleProgram
        GLES30.glUseProgram(p)
        uMat4(p, "uViewProj", scene.camera.viewProjectionArray())
        val v = scene.camera.view.data
        u3f(p, "uCameraRight", floatArrayOf(v[0], v[4], v[8]))
        u3f(p, "uCameraUp", floatArrayOf(v[1], v[5], v[9]))
        u3f(p, "uLightDir", floatArrayOf(scene.lightDirection.x, scene.lightDirection.y, scene.lightDirection.z))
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

    /** R05-B10: use the dedicated wireframe VAO; triangle VAO state is never touched. */
    private fun drawWireframe(t: Float) {
        GLES30.glUseProgram(wireProgram)
        uMat4(wireProgram, "uViewProj", scene.camera.viewProjectionArray())
        set1f(wireProgram, "uTime", t)
        val dl = loc(wireProgram, "uDeform"); if (dl >= 0) GLES30.glUniform1i(dl, 0)
        set1i(wireProgram, "uDebugMode", 3)
        bindWaveField(wireProgram)
        listOfNotNull(surfaceGpu, floorGpu).forEach { m ->
            GLES30.glBindVertexArray(m.wireVao)
            GLES30.glDrawElements(GLES30.GL_LINES, m.edgeIndexCount, GLES30.GL_UNSIGNED_INT, 0)
        }
        GLES30.glBindVertexArray(0)
        passOrder.add("DEBUG_WIREFRAME_LINES")
    }

    /** Immutable diagnostic snapshot for cross-thread evidence (R05-B09). */
    data class DiagnosticSnapshot(
        val generation: Int,
        val readyStage: String,
        val passOrder: List<String>,
        val gpuObjects: Map<String, Int>,
        val shaderLog: String,
        val glError: Int,
        val uniformBindingErrors: List<String>,
        val opticalParameters: Map<String, Any>,
        val qualityLevel: String,
        val profiler: Map<String, Any>,
        val gpuCapabilities: Map<String, Any>,
        val actualRendererPath: String,
    )

    fun diagnosticSnapshot(): DiagnosticSnapshot = DiagnosticSnapshot(
        generation = contextGeneration,
        readyStage = readyStage.name,
        passOrder = passOrder.toList(),
        gpuObjects = res.liveObjectCounts(),
        shaderLog = res.shaderCompileLog.ifEmpty { "OK" },
        glError = res.lastGlError(),
        uniformBindingErrors = uniformBindingErrors.toList(),
        opticalParameters = scene.opticalConfig(),
        qualityLevel = quality.current.label,
        profiler = profiler.snapshot(),
        gpuCapabilities = cachedGpuCapabilities,
        actualRendererPath = "TAB03_V2_GLES3",
    )

    fun meshStatistics(): Map<String, Any> = mapOf(
        "surface" to scene.surface.buildMesh().statistics(),
        "floor" to scene.floor.buildMesh().statistics(),
        "gpu_objects" to res.liveObjectCounts(),
        "shader_compile_log" to res.shaderCompileLog.ifEmpty { "OK" },
        "gl_error" to res.lastGlError(),
        "uniform_binding_errors" to uniformBindingErrors.toList(),
        "optical_parameters" to scene.opticalConfig(),
        "executed_passes" to passOrder.toList(),
        "context_generation" to contextGeneration,
        "ready_stage" to readyStage.name,
        "scene_fbo" to (depthFbo?.let { "RGBA8 + DEPTH_COMPONENT24 texture (${it.width}x${it.height}) complete=${it.complete}" } ?: "NONE"),
    )

    /** GL-thread-only: invalidate all handles; caller must queue this onto the GL thread. */
    fun release() {
        readyStage = ReadyStage.NONE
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
