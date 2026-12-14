package com.yujian.ai.backgrounddemo.scene3d.geometry

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Minimal right-handed 3D math for the Water World V2 renderer.
 *
 * Conventions (frozen for V2.0):
 * - World: X right, Y up, Z toward viewer. Water surface near y=+4, floor near y=-4.
 * - Matrices are column-major FloatArray(16), directly uploadable to GLES glUniformMatrix4fv(transpose=false).
 * - Vec3 is immutable; hot render paths use the primitive-array helpers to avoid allocation.
 *
 * This file is pure Kotlin (no Android deps) so all matrices/projections/depth math are unit-testable
 * on the JVM without Robolectric or a GPU.
 */
data class Vec3(val x: Float, val y: Float, val z: Float) {
    operator fun plus(o: Vec3) = Vec3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: Vec3) = Vec3(x - o.x, y - o.y, z - o.z)
    operator fun times(s: Float) = Vec3(x * s, y * s, z * s)
    infix fun dot(o: Vec3): Float = x * o.x + y * o.y + z * o.z
    fun cross(o: Vec3) = Vec3(
        y * o.z - z * o.y,
        z * o.x - x * o.z,
        x * o.y - y * o.x,
    )
    fun length(): Float = sqrt(x * x + y * y + z * z)
    fun normalized(): Vec3 {
        val l = length()
        return if (l > 1e-8f) this * (1f / l) else Vec3(0f, 0f, 0f)
    }
    fun toFloatArray(): FloatArray = floatArrayOf(x, y, z)

    companion object {
        val ZERO = Vec3(0f, 0f, 0f)
        val UP = Vec3(0f, 1f, 0f)
        val FORWARD = Vec3(0f, 0f, -1f)
    }
}

/** Column-major 4x4 matrix. index(col,row) = col*4 + row. */
class Mat4(val data: FloatArray = FloatArray(16)) {

    init { require(data.size == 16) { "Mat4 requires 16 floats" } }

    operator fun get(col: Int, row: Int): Float = data[col * 4 + row]
    operator fun set(col: Int, row: Int, value: Float) { data[col * 4 + row] = value }

    fun copy(): Mat4 = Mat4(data.copyOf())

    /** this * other (column-major, standard matrix product). */
    operator fun times(other: Mat4): Mat4 {
        val out = FloatArray(16)
        for (c in 0..3) {
            for (r in 0..3) {
                var sum = 0f
                for (k in 0..3) sum += this[k, r] * other[c, k]
                out[c * 4 + r] = sum
            }
        }
        return Mat4(out)
    }

    /** Transform a point (w=1) with perspective divide. */
    fun transformPoint(v: Vec3): Vec3 {
        val x = data[0] * v.x + data[4] * v.y + data[8] * v.z + data[12]
        val y = data[1] * v.x + data[5] * v.y + data[9] * v.z + data[13]
        val z = data[2] * v.x + data[6] * v.y + data[10] * v.z + data[14]
        val w = data[3] * v.x + data[7] * v.y + data[11] * v.z + data[15]
        return if (abs(w) > 1e-8f) Vec3(x / w, y / w, z / w) else Vec3(x, y, z)
    }

    /** Transform a direction (w=0), no translation. */
    fun transformDirection(v: Vec3): Vec3 = Vec3(
        data[0] * v.x + data[4] * v.y + data[8] * v.z,
        data[1] * v.x + data[5] * v.y + data[9] * v.z,
        data[2] * v.x + data[6] * v.y + data[10] * v.z,
    )

    /**
     * Inverse via cofactor/adjugate (gl-matrix algorithm for column-major storage).
     * Returns identity on singular input (guarded); view-projection matrices are never singular.
     */
    fun inverse(): Mat4 {
        val a = data
        val a00 = a[0]; val a01 = a[1]; val a02 = a[2]; val a03 = a[3]
        val a10 = a[4]; val a11 = a[5]; val a12 = a[6]; val a13 = a[7]
        val a20 = a[8]; val a21 = a[9]; val a22 = a[10]; val a23 = a[11]
        val a30 = a[12]; val a31 = a[13]; val a32 = a[14]; val a33 = a[15]

        val b00 = a00 * a11 - a01 * a10
        val b01 = a00 * a12 - a02 * a10
        val b02 = a00 * a13 - a03 * a10
        val b03 = a01 * a12 - a02 * a11
        val b04 = a01 * a13 - a03 * a11
        val b05 = a02 * a13 - a03 * a12
        val b06 = a20 * a31 - a21 * a30
        val b07 = a20 * a32 - a22 * a30
        val b08 = a20 * a33 - a23 * a30
        val b09 = a21 * a32 - a22 * a31
        val b10 = a21 * a33 - a23 * a31
        val b11 = a22 * a33 - a23 * a32

        var det = b00 * b11 - b01 * b10 + b02 * b09 + b03 * b08 - b04 * b07 + b05 * b06
        if (abs(det) < 1e-12f) return Mat4.identity()
        det = 1f / det

        val out = FloatArray(16)
        out[0] = (a11 * b11 - a12 * b10 + a13 * b09) * det
        out[1] = (a02 * b10 - a01 * b11 - a03 * b09) * det
        out[2] = (a31 * b05 - a32 * b04 + a33 * b03) * det
        out[3] = (a22 * b04 - a21 * b05 - a23 * b03) * det
        out[4] = (a12 * b08 - a10 * b11 - a13 * b07) * det
        out[5] = (a00 * b11 - a02 * b08 + a03 * b07) * det
        out[6] = (a32 * b02 - a30 * b05 - a33 * b01) * det
        out[7] = (a20 * b05 - a22 * b02 + a23 * b01) * det
        out[8] = (a10 * b10 - a11 * b08 + a13 * b06) * det
        out[9] = (a01 * b08 - a00 * b10 - a03 * b06) * det
        out[10] = (a30 * b04 - a31 * b02 + a33 * b00) * det
        out[11] = (a21 * b02 - a20 * b04 - a23 * b00) * det
        out[12] = (a11 * b07 - a10 * b09 - a12 * b06) * det
        out[13] = (a00 * b09 - a01 * b07 + a02 * b06) * det
        out[14] = (a31 * b01 - a30 * b03 - a32 * b00) * det
        out[15] = (a20 * b03 - a21 * b01 + a22 * b00) * det
        return Mat4(out)
    }

    override fun equals(other: Any?): Boolean {
        if (other !is Mat4) return false
        for (i in 0..15) if (abs(data[i] - other.data[i]) > 1e-5f) return false
        return true
    }

    override fun hashCode(): Int = data.contentHashCode()

    companion object {
        fun identity(): Mat4 {
            val m = FloatArray(16)
            for (i in 0..3) m[i * 4 + i] = 1f
            return Mat4(m)
        }

        /** Right-handed perspective, depth range [-1,1] (GLES clip space). */
        fun perspective(fovYRadians: Float, aspect: Float, near: Float, far: Float): Mat4 {
            require(aspect > 0f && near > 0f && far > near)
            val f = 1f / tanHalf(fovYRadians)
            val nf = 1f / (near - far)
            val m = FloatArray(16)
            m[0] = f / aspect
            m[5] = f
            m[10] = (far + near) * nf
            m[11] = -1f
            m[14] = 2f * far * near * nf
            return Mat4(m)
        }

        private fun tanHalf(angle: Float): Float {
            // small helper to avoid importing kotlin.math.tan name clash in some toolchains
            return kotlin.math.tan(angle * 0.5f)
        }

        /** Right-handed look-at. eye -> center, up hint. */
        fun lookAt(eye: Vec3, center: Vec3, upHint: Vec3 = Vec3.UP): Mat4 {
            val f = (center - eye).normalized()      // forward
            var s = f.cross(upHint).normalized()      // right
            if (s.length() < 1e-6f) s = Vec3(1f, 0f, 0f)
            val u = s.cross(f).normalized()           // true up
            val m = FloatArray(16)
            // column-major view matrix (rows of the standard R^T with translation)
            m[0] = s.x; m[4] = s.y; m[8] = s.z; m[12] = -(s dot eye)
            m[1] = u.x; m[5] = u.y; m[9] = u.z; m[13] = -(u dot eye)
            m[2] = -f.x; m[6] = -f.y; m[10] = -f.z; m[14] = f dot eye
            m[3] = 0f; m[7] = 0f; m[11] = 0f; m[15] = 1f
            return Mat4(m)
        }

        /** Convert NDC z in [-1,1] back to linear eye-space depth (positive distance). */
        fun linearizeDepth(ndcZ: Float, near: Float, far: Float): Float {
            return (2f * near * far) / (far + near - ndcZ * (far - near))
        }
    }
}

/** Project a world point to NDC [-1,1] via a ViewProjection matrix. */
fun projectToNdc(vp: Mat4, world: Vec3): Vec3 = vp.transformPoint(world)

/** Reconstruct a world point from NDC (x,y,z in [-1,1]) via inverse ViewProjection. */
fun unprojectFromNdc(invVp: Mat4, ndc: Vec3): Vec3 = invVp.transformPoint(ndc)

/**
 * Reconstruct a view ray from NDC screen coords through the camera position.
 * Used by volumetric scattering and depth reconstruction.
 */
fun reconstructWorldRay(invViewProj: Mat4, eye: Vec3, ndcX: Float, ndcY: Float): Ray {
    val farPoint = unprojectFromNdc(invViewProj, Vec3(ndcX, ndcY, 1f))
    return Ray(origin = eye, direction = (farPoint - eye).normalized())
}

data class Ray(val origin: Vec3, val direction: Vec3) {
    fun at(t: Float): Vec3 = origin + direction * t
}
