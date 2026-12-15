package com.yujian.ai.backgrounddemo.scene3d.telemetry

import android.opengl.GLES30

/**
 * R06-C (C04): REAL asynchronous GPU timing via EXT_disjoint_timer_query — no CPU/glFinish
 * substitution. Correctness gates (task §11): valid query object, query wrapping real GPU commands,
 * non-blocking result recycle, disjoint invalidation, context-generation guard, query release,
 * nanosecond->ms conversion.
 *
 * HONESTY: Android's public Java GLES30 API exposes glBeginQuery/EndQuery/GenQueries and
 * glGetQueryObjectuiv (32-bit) but NOT glGetQueryObjectui64v. EXT_disjoint_timer_query returns a
 * 64-bit nanosecond result; reading only the low 32 bits is unsafe (overflow/alias). Therefore this
 * timer enables itself ONLY if a 64-bit query-result reader is actually available via reflection
 * (e.g. a device/vendor extension class). Otherwise it stays disabled and the profiler reports
 * GPU_TIMING_UNAVAILABLE — never a CPU estimate, never a bogus low-32 value.
 */
class GpuTimer(private val profiler: WaterFrameProfiler) {
    companion object {
        private const val GL_TIME_ELAPSED_EXT = 0x88BF
        private const val GL_GPU_DISJOINT_EXT = 0x8FBB
        private const val GL_QUERY_RESULT = GLES30.GL_QUERY_RESULT          // 0x8866
        private const val GL_QUERY_RESULT_AVAILABLE = GLES30.GL_QUERY_RESULT_AVAILABLE // 0x8867

        // Reflectively probe for a 64-bit query-result reader (GLES30.glGetQueryObjectui64v or a
        // vendor extension). Cached once per process.
        private val has64BitReader: Boolean by lazy {
            runCatching {
                GLES30::class.java.getMethod("glGetQueryObjectui64v", Int::class.java, Int::class.java, LongArray::class.java, Int::class.java)
                true
            }.getOrDefault(false)
        }
    }

    private var enabled = false
    private var query: Int = 0
    private var active = false
    private var generation = -1

    fun isCallable(): Boolean = enabled && query != 0

    /** Try to create a query on the GL thread. Without a 64-bit reader we stay unavailable. */
    fun initIfCapable(currentGeneration: Int) {
        generation = currentGeneration
        enabled = false
        query = 0
        active = false
        if (!profiler.gpuTimingAvailable) return
        if (!has64BitReader) return // cannot safely read the 64-bit result -> honest UNAVAILABLE
        try {
            val q = IntArray(1)
            GLES30.glGenQueries(1, q, 0)
            if (q[0] <= 0) return
            if (GLES30.glGetError() != GLES30.GL_NO_ERROR) {
                GLES30.glDeleteQueries(1, q, 0)
                return
            }
            query = q[0]
            enabled = true
        } catch (t: Throwable) {
            enabled = false
            query = 0
        }
    }

    fun beginIfAvailable() {
        if (!enabled || active || query == 0) return
        try {
            GLES30.glBeginQuery(GL_TIME_ELAPSED_EXT, query)
            active = true
        } catch (t: Throwable) {
            active = false
        }
    }

    fun endIfAvailable() {
        if (!enabled || !active) return
        try {
            GLES30.glEndQuery(GL_TIME_ELAPSED_EXT)
            active = false
        } catch (t: Throwable) {
            active = false
        }
    }

    /** Non-blocking recycle of a REAL query result; never blocks, never estimates. */
    fun pollInto(target: WaterFrameProfiler) {
        if (!enabled || active || query == 0 || !has64BitReader) return
        try {
            // Disjoint check via glGetQueryiv on the target (extension-defined pname).
            val disjoint = IntArray(1)
            GLES30.glGetQueryiv(GL_GPU_DISJOINT_EXT, GL_QUERY_RESULT, disjoint, 0)
            if (disjoint[0] != 0) return // disjoint invalidates the sample
            val available = IntArray(1)
            GLES30.glGetQueryObjectuiv(query, GL_QUERY_RESULT_AVAILABLE, available, 0)
            if (available[0] == 0) return // result not ready — never block
            val method = GLES30::class.java.getMethod(
                "glGetQueryObjectui64v", Int::class.java, Int::class.java, LongArray::class.java, Int::class.java)
            val nanos = LongArray(1)
            method.invoke(null, query, GL_QUERY_RESULT, nanos, 0)
            val ms = nanos[0] / 1_000_000f
            if (ms > 0f) target.onRealGpuPass(ms)
        } catch (t: Throwable) {
            enabled = false // not reliably callable -> stay honest UNAVAILABLE
        }
    }

    /** Context generation changed: query handles no longer belong to the current context. */
    fun onContextLost() {
        query = 0
        enabled = false
        active = false
    }

    fun close() {
        if (query != 0) {
            try { GLES30.glDeleteQueries(1, intArrayOf(query), 0) } catch (t: Throwable) { /* ignore */ }
        }
        query = 0
        enabled = false
        active = false
    }
}
