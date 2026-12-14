package com.yujian.ai.backgrounddemo.scene3d.mesh

import com.yujian.ai.backgrounddemo.scene3d.geometry.Vec3
import kotlin.math.cos
import kotlin.math.sin

/**
 * Real continuous 3D water surface built from a regular indexed grid.
 *
 * - Vertex displacement via multiple Gerstner waves (continuous crest/trough, no tiling seam).
 * - Normals derived analytically from the same wave field (consistent with displaced geometry).
 * - Fixed seed phase offsets -> deterministic wave field; time can be frozen for static evidence.
 * - Vertex shader applies the same displacement; this CPU representation is for tests/statistics
 *   and for the optional CPU preview path, so displacement math lives in one place ([displace]).
 */
data class GerstnerWave(
    val directionX: Float,
    val directionZ: Float,
    val steepness: Float,
    val wavelength: Float,
    val speed: Float,
    val phaseSeed: Float,
)

class WaterSurfaceMesh(
    val gridN: Int = 64,            // candidate densities 32 / 64 / 128
    val widthWorld: Float = 20f,
    val depthWorld: Float = 40f,
    val baseHeight: Float = 4f,
    val waves: List<GerstnerWave> = DEFAULT_WAVES,
    val seed: Long = DEFAULT_SEED,
) {
    init {
        require(gridN in 16..256) { "gridN out of range: $gridN" }
        require(widthWorld > 0f && depthWorld > 0f)
    }

    /** Build the base (undisplaced at t=0) indexed grid mesh with continuous normals. */
    fun buildMesh(timeSeconds: Float = 0f): MeshData {
        val verts = gridN + 1
        val positions = FloatArray(verts * verts * 3)
        val normals = FloatArray(verts * verts * 3)
        val uvs = FloatArray(verts * verts * 2)
        var vi = 0
        for (z in 0..gridN) {
            for (x in 0..gridN) {
                val u = x.toFloat() / gridN
                val v = z.toFloat() / gridN
                val wx = (u - 0.5f) * widthWorld
                val wz = (v - 0.5f) * depthWorld
                val p = displace(wx, wz, timeSeconds)
                positions[vi * 3] = p.x
                positions[vi * 3 + 1] = p.y
                positions[vi * 3 + 2] = p.z
                val n = normalAt(wx, wz, timeSeconds)
                normals[vi * 3] = n.x
                normals[vi * 3 + 1] = n.y
                normals[vi * 3 + 2] = n.z
                uvs[vi * 2] = u
                uvs[vi * 2 + 1] = v
                vi++
            }
        }
        val indices = IntArray(gridN * gridN * 6)
        var ii = 0
        for (z in 0 until gridN) {
            for (x in 0 until gridN) {
                val a = z * verts + x
                val b = a + 1
                val c = a + verts
                val d = c + 1
                // CCW winding viewed from +Y (above): face normal points up
                indices[ii++] = a; indices[ii++] = c; indices[ii++] = b
                indices[ii++] = b; indices[ii++] = c; indices[ii++] = d
            }
        }
        return MeshData(positions, normals, uvs, indices, "water_surface_${gridN}x${gridN}")
    }

    /**
     * Gerstner displacement of a base (x, z) grid point at time t. Horizontal displacement is
     * small (keeps topology gap-free); vertical displacement forms continuous crests/troughs.
     */
    fun displace(baseX: Float, baseZ: Float, timeSeconds: Float): Vec3 {
        var dx = 0f; var dy = 0f; var dz = 0f
        for (w in waves) {
            val len = kotlin.math.sqrt(w.directionX * w.directionX + w.directionZ * w.directionZ)
            if (len < 1e-5f) continue
            val dirX = w.directionX / len
            val dirZ = w.directionZ / len
            val k = (2f * Math.PI).toFloat() / w.wavelength.coerceAtLeast(0.1f)
            val omega = k * w.speed
            val phase = k * (dirX * baseX + dirZ * baseZ) - omega * timeSeconds + w.phaseSeed
            val a = (w.steepness / k).coerceAtMost(w.wavelength / (2f * Math.PI).toFloat())
            val s = sin(phase); val c = cos(phase)
            dx += dirX * a * c * 0.35f   // reduced horizontal component keeps mesh valid
            dz += dirZ * a * c * 0.35f
            dy += a * s
        }
        return Vec3(baseX + dx, baseHeight + dy, baseZ + dz)
    }

    /** Analytic normal via finite-difference of the same displacement field (continuous). */
    fun normalAt(baseX: Float, baseZ: Float, timeSeconds: Float): Vec3 {
        val e = 0.05f
        val px = displace(baseX + e, baseZ, timeSeconds)
        val mx = displace(baseX - e, baseZ, timeSeconds)
        val pz = displace(baseX, baseZ + e, timeSeconds)
        val mz = displace(baseX, baseZ - e, timeSeconds)
        val tangentX = px - mx
        val tangentZ = pz - mz
        val n = tangentZ.cross(tangentX).normalized() // +Y for surface
        return if (n.y < 0f) n * -1f else n
    }

    companion object {
        const val DEFAULT_SEED = 0x574154455253324CL // "WATERS2L"
        val DEFAULT_WAVES = listOf(
            GerstnerWave(1f, 0.35f, 0.28f, 9.0f, 1.4f, 0f),
            GerstnerWave(-0.6f, 1f, 0.20f, 5.5f, 1.9f, 1.7f),
            GerstnerWave(0.3f, -1f, 0.14f, 3.2f, 2.6f, 3.1f),
            GerstnerWave(-1f, -0.2f, 0.10f, 1.9f, 3.3f, 4.6f),
        )
    }
}
