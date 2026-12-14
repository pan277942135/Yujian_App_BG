package com.yujian.ai.backgrounddemo.scene3d.gl

import android.opengl.GLES30
import com.yujian.ai.backgrounddemo.scene3d.mesh.MeshData

/**
 * Explicit GPU resource ownership for Water World V2.
 * Every GL object is created once and released deterministically on surface destroy / context loss.
 * Tracks live object counts so lifecycle tests can assert no growth across tab/activity cycles.
 */
class WaterGpuResourceManager {

    data class MeshGpu(
        val vao: Int,           // triangle VAO (element buffer = triangle IBO)
        val wireVao: Int,       // wireframe VAO (element buffer = edge IBO) — R05-B10 state isolation
        val vbo: Int,
        val ibo: Int,
        val edgeIbo: Int,
        val indexCount: Int,
        val edgeIndexCount: Int,
        val name: String,
    )

    /**
     * R05-B03: FBO with a REAL sampler-able depth texture (not a depth renderbuffer used as a
     * color proxy). depthTex may be 0 for color-only FBOs; depthRbo may be 0 for depth-texture FBOs.
     */
    data class FboGpu(
        val framebuffer: Int,
        val colorTex: Int,
        val depthTex: Int,
        val depthRbo: Int,
        val width: Int,
        val height: Int,
        val complete: Boolean,
    )

    data class BubbleGpu(
        val quadVao: Int,
        val cornerVbo: Int,
        val instanceVbo: Int,
        var instanceCapacity: Int,
    )

    private val meshes = mutableListOf<MeshGpu>()
    private val programs = mutableListOf<Int>()
    private val fbos = mutableListOf<FboGpu>()
    private var bubbleGpu: BubbleGpu? = null
    private var lastGlError: Int = GLES30.GL_NO_ERROR

    var shaderCompileLog: String = ""
        private set
    var lastError: String = ""
        private set

    fun compileProgram(vertexSrc: String, fragmentSrc: String): Int {
        val vs = compileShader(GLES30.GL_VERTEX_SHADER, vertexSrc)
        val fs = compileShader(GLES30.GL_FRAGMENT_SHADER, fragmentSrc)
        if (vs == 0 || fs == 0) return 0
        val program = GLES30.glCreateProgram()
        GLES30.glAttachShader(program, vs)
        GLES30.glAttachShader(program, fs)
        GLES30.glLinkProgram(program)
        val linked = IntArray(1)
        GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, linked, 0)
        if (linked[0] == 0) {
            shaderCompileLog = "LINK FAILED: ${GLES30.glGetProgramInfoLog(program)}"
            lastError = shaderCompileLog
            GLES30.glDeleteProgram(program)
            GLES30.glDeleteShader(vs); GLES30.glDeleteShader(fs)
            return 0
        }
        GLES30.glDeleteShader(vs); GLES30.glDeleteShader(fs)
        programs.add(program)
        return program
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, src)
        GLES30.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, compiled, 0)
        if (compiled[0] == 0) {
            shaderCompileLog = "${if (type == GLES30.GL_VERTEX_SHADER) "VERTEX" else "FRAGMENT"}: ${GLES30.glGetShaderInfoLog(shader)}"
            lastError = shaderCompileLog
            GLES30.glDeleteShader(shader)
            return 0
        }
        return shader
    }

    /** Upload a MeshData into VAO/VBO/IBO + a separate wireframe edge index buffer. */
    fun uploadMesh(mesh: MeshData): MeshGpu {
        val vaos = IntArray(2); GLES30.glGenVertexArrays(2, vaos, 0)
        val (vao, wireVao) = vaos
        val bufs = IntArray(3); GLES30.glGenBuffers(3, bufs, 0)
        val (vbo, ibo, edgeIbo) = bufs

        // Interleaved: pos(3) normal(3) uv(2) = 8 floats per vertex
        val stride = 8 * 4
        val interleaved = FloatArray(mesh.vertexCount * 8)
        for (i in 0 until mesh.vertexCount) {
            interleaved[i * 8] = mesh.positions[i * 3]
            interleaved[i * 8 + 1] = mesh.positions[i * 3 + 1]
            interleaved[i * 8 + 2] = mesh.positions[i * 3 + 2]
            interleaved[i * 8 + 3] = mesh.normals[i * 3]
            interleaved[i * 8 + 4] = mesh.normals[i * 3 + 1]
            interleaved[i * 8 + 5] = mesh.normals[i * 3 + 2]
            interleaved[i * 8 + 6] = mesh.uvs[i * 2]
            interleaved[i * 8 + 7] = mesh.uvs[i * 2 + 1]
        }
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, interleaved.size * 4, floatBuffer(interleaved), GLES30.GL_STATIC_DRAW)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, ibo)
        GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, mesh.indices.size * 4, intBuffer(mesh.indices), GLES30.GL_STATIC_DRAW)
        val edges = buildEdgeIndices(mesh.indices)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, edgeIbo)
        GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, edges.size * 4, intBuffer(edges), GLES30.GL_STATIC_DRAW)

        // R05-B10: two VAOs share the vertex buffer but own distinct element buffers.
        // wireframe can never corrupt the triangle draw state.
        fun bindAttribs() {
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
            GLES30.glEnableVertexAttribArray(0)
            GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, stride, 0)
            GLES30.glEnableVertexAttribArray(1)
            GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, stride, 3 * 4)
            GLES30.glEnableVertexAttribArray(2)
            GLES30.glVertexAttribPointer(2, 2, GLES30.GL_FLOAT, false, stride, 6 * 4)
        }
        GLES30.glBindVertexArray(vao)
        bindAttribs()
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, ibo)
        GLES30.glBindVertexArray(wireVao)
        bindAttribs()
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, edgeIbo)
        GLES30.glBindVertexArray(0)

        val gpu = MeshGpu(vao, wireVao, vbo, ibo, edgeIbo, mesh.indices.size, edges.size, mesh.name)
        meshes.add(gpu)
        lastGlError = GLES30.glGetError()
        return gpu
    }

    /** Build an offscreen FBO with color texture + depth renderbuffer at explicit dimensions. */
    fun createFbo(width: Int, height: Int): FboGpu {
        val fbo = IntArray(1); GLES30.glGenFramebuffers(1, fbo, 0)
        val tex = IntArray(1); GLES30.glGenTextures(1, tex, 0)
        val rbo = IntArray(1); GLES30.glGenRenderbuffers(1, rbo, 0)

        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex[0])
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, width, height, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)

        GLES30.glBindRenderbuffer(GLES30.GL_RENDERBUFFER, rbo[0])
        GLES30.glRenderbufferStorage(GLES30.GL_RENDERBUFFER, GLES30.GL_DEPTH_COMPONENT24, width, height)

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo[0])
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, tex[0], 0)
        GLES30.glFramebufferRenderbuffer(GLES30.GL_FRAMEBUFFER, GLES30.GL_DEPTH_ATTACHMENT, GLES30.GL_RENDERBUFFER, rbo[0])
        val status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
        val complete = status == GLES30.GL_FRAMEBUFFER_COMPLETE
        if (!complete) lastError = "FBO incomplete: 0x${Integer.toHexString(status)}"
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)

        val gpu = FboGpu(fbo[0], tex[0], 0, rbo[0], width, height, complete)
        fbos.add(gpu)
        return gpu
    }

    /**
     * R05-B03: a scene FBO with a REAL sampler-able depth texture (DEPTH_COMPONENT24) attached to
     * GL_DEPTH_ATTACHMENT and NO color renderbuffer-as-depth proxy. NEAREST filtering, clamp wrap,
     * depth compare mode disabled. Framebuffer completeness is checked; incomplete -> lastError set.
     */
    fun createDepthTextureFbo(width: Int, height: Int): FboGpu {
        val fbo = IntArray(1); GLES30.glGenFramebuffers(1, fbo, 0)
        val colorTex = IntArray(1); GLES30.glGenTextures(1, colorTex, 0)
        val depthTex = IntArray(1); GLES30.glGenTextures(1, depthTex, 0)

        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, colorTex[0])
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, width, height, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)

        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, depthTex[0])
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_DEPTH_COMPONENT24, width, height, 0, GLES30.GL_DEPTH_COMPONENT, GLES30.GL_UNSIGNED_INT, null)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_COMPARE_MODE, GLES30.GL_NONE)

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo[0])
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, colorTex[0], 0)
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_DEPTH_ATTACHMENT, GLES30.GL_TEXTURE_2D, depthTex[0], 0)
        val status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
        val complete = status == GLES30.GL_FRAMEBUFFER_COMPLETE
        if (!complete) lastError = "DepthTexture FBO incomplete: 0x${Integer.toHexString(status)}"
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)

        val gpu = FboGpu(fbo[0], colorTex[0], depthTex[0], 0, width, height, complete)
        fbos.add(gpu)
        return gpu
    }

    /** Delete one tracked FBO and unregister it (R05-B09: sole owner, no double-delete). */
    fun deleteFbo(fbo: FboGpu?) {
        if (fbo == null) return
        if (!fbos.remove(fbo)) return
        GLES30.glDeleteFramebuffers(1, intArrayOf(fbo.framebuffer), 0)
        GLES30.glDeleteTextures(1, intArrayOf(fbo.colorTex), 0)
        if (fbo.depthTex != 0) GLES30.glDeleteTextures(1, intArrayOf(fbo.depthTex), 0)
        if (fbo.depthRbo != 0) GLES30.glDeleteRenderbuffers(1, intArrayOf(fbo.depthRbo), 0)
    }

    /** Create the instanced billboard quad + dynamic instance VBO (x,y,z,radius,opacity per bubble). */
    fun createBubbleRenderer(): BubbleGpu {
        if (bubbleGpu != null) return bubbleGpu!!
        val vao = IntArray(1); GLES30.glGenVertexArrays(1, vao, 0)
        val bufs = IntArray(2); GLES30.glGenBuffers(2, bufs, 0)
        GLES30.glBindVertexArray(vao[0])

        val corners = floatArrayOf(-1f,-1f, 1f,-1f, -1f,1f, 1f,1f)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, bufs[0])
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, corners.size * 4, floatBuffer(corners), GLES30.GL_STATIC_DRAW)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, 0)

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, bufs[1])
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, 64 * 5 * 4, null, GLES30.GL_DYNAMIC_DRAW)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 4, GLES30.GL_FLOAT, false, 5 * 4, 0)
        GLES30.glVertexAttribDivisor(1, 1)
        GLES30.glEnableVertexAttribArray(2)
        GLES30.glVertexAttribPointer(2, 1, GLES30.GL_FLOAT, false, 5 * 4, 4 * 4)
        GLES30.glVertexAttribDivisor(2, 1)
        GLES30.glBindVertexArray(0)

        val gpu = BubbleGpu(vao[0], bufs[0], bufs[1], 64)
        bubbleGpu = gpu
        return gpu
    }

    /** Upload current instance data; grows the VBO when capacity is exceeded. */
    fun updateBubbleInstances(gpu: BubbleGpu, data: FloatArray) {
        val needed = data.size / 5
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, gpu.instanceVbo)
        if (needed > gpu.instanceCapacity) {
            gpu.instanceCapacity = needed * 2
            GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, gpu.instanceCapacity * 5 * 4, null, GLES30.GL_DYNAMIC_DRAW)
        }
        GLES30.glBufferSubData(GLES30.GL_ARRAY_BUFFER, 0, data.size * 4, floatBuffer(data))
    }

    fun releaseAll() {
        fbos.forEach {
            GLES30.glDeleteFramebuffers(1, intArrayOf(it.framebuffer), 0)
            GLES30.glDeleteTextures(1, intArrayOf(it.colorTex), 0)
            if (it.depthTex != 0) GLES30.glDeleteTextures(1, intArrayOf(it.depthTex), 0)
            if (it.depthRbo != 0) GLES30.glDeleteRenderbuffers(1, intArrayOf(it.depthRbo), 0)
        }
        fbos.clear()
        meshes.forEach {
            GLES30.glDeleteVertexArrays(2, intArrayOf(it.vao, it.wireVao), 0)
            GLES30.glDeleteBuffers(3, intArrayOf(it.vbo, it.ibo, it.edgeIbo), 0)
        }
        meshes.clear()
        programs.forEach { GLES30.glDeleteProgram(it) }
        programs.clear()
        bubbleGpu?.let {
            GLES30.glDeleteVertexArrays(1, intArrayOf(it.quadVao), 0)
            GLES30.glDeleteBuffers(2, intArrayOf(it.cornerVbo, it.instanceVbo), 0)
        }
        bubbleGpu = null
    }

    fun liveObjectCounts(): Map<String, Int> = mapOf(
        "meshes" to meshes.size,
        "programs" to programs.size,
        "fbos" to fbos.size,
        "bubble_renderers" to if (bubbleGpu != null) 1 else 0,
    )

    fun lastGlError(): Int = lastGlError

    /**
     * B13: read REAL GPU capability strings from the current EGL context. Only call from the GL
     * thread with a valid context (init/render). Returns UNAVAILABLE markers for strings GL omits;
     * never fabricates a device description in a no-GPU sandbox.
     */
    fun gpuCapabilities(): Map<String, Any> {
        fun str(what: Int): String = try {
            GLES30.glGetString(what) ?: "UNAVAILABLE"
        } catch (t: Throwable) {
            "UNAVAILABLE"
        }
        val exts = str(GLES30.GL_EXTENSIONS)
        return mapOf(
            "gpu_vendor" to str(GLES30.GL_VENDOR),
            "gpu_renderer" to str(GLES30.GL_RENDERER),
            "gles_version" to str(GLES30.GL_VERSION),
            "glsl_version" to str(GLES30.GL_SHADING_LANGUAGE_VERSION),
            "egl_config" to "QUERIED_FROM_GL_THREAD",
            "depth_texture_supported" to true, // GLES3 core: DEPTH_COMPONENT24 sampler verified at FBO create
            "timer_query_extension" to (exts.contains("EXT_disjoint_timer_query") || exts.contains("disjoint_timer_query")),
            "extensions" to exts.split(" ").filter { it.length > 2 },
        )
    }

    private fun buildEdgeIndices(tris: IntArray): IntArray {
        val seen = HashSet<Long>()
        val out = IntArray(tris.size * 2) // upper bound: 3 edges per triangle, deduped
        var n = 0
        var t = 0
        while (t + 2 < tris.size) {
            val a = tris[t]; val b = tris[t + 1]; val c = tris[t + 2]
            n = addEdge(a, b, seen, out, n)
            n = addEdge(b, c, seen, out, n)
            n = addEdge(c, a, seen, out, n)
            t += 3
        }
        return out.copyOf(n)
    }

    private fun addEdge(a: Int, b: Int, seen: HashSet<Long>, out: IntArray, n: Int): Int {
        val lo = minOf(a, b); val hi = maxOf(a, b)
        val key = (lo.toLong() shl 32) or (hi.toLong() and 0xffffffffL)
        return if (seen.add(key)) {
            out[n] = lo; out[n + 1] = hi
            n + 2
        } else n
    }

    private fun floatBuffer(arr: FloatArray) = java.nio.ByteBuffer.allocateDirect(arr.size * 4)
        .order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer().apply { put(arr); position(0) }

    private fun intBuffer(arr: IntArray) = java.nio.ByteBuffer.allocateDirect(arr.size * 4)
        .order(java.nio.ByteOrder.nativeOrder()).asIntBuffer().apply { put(arr); position(0) }
}
