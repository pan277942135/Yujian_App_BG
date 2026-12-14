package com.yujian.ai.backgrounddemo.scene3d.mesh

import com.yujian.ai.backgrounddemo.scene3d.geometry.Vec3
import kotlin.math.cos
import kotlin.math.sin

/**
 * Real continuous 3D water floor that receives light and caustics in world space.
 *
 * - Large-scale slow terrain undulation (sum of low-frequency sinusoids, no rocks/plants).
 * - Extends far into the frustum with natural distance fade (no hard far cut line).
 * - Continuous normals computed from the same height function.
 */
class WaterFloorMesh(
    val gridN: Int = 48,
    val widthWorld: Float = 20f,
    val depthWorld: Float = 60f,
    val baseHeight: Float = -4f,
    val relief: Float = 0.9f,
    val seed: Long = DEFAULT_SEED,
) {
    init { require(gridN in 16..256) }

    fun heightAt(baseX: Float, baseZ: Float): Float {
        val sx = seed and 0xFF
        val p1 = sx * 0.013f
        val p2 = (seed ushr 8 and 0xFF) * 0.021f
        return baseHeight + relief * (
            0.55f * sin(baseX * 0.32f + p1) * cos(baseZ * 0.18f + p2) +
            0.30f * sin(baseX * 0.11f - baseZ * 0.27f + p2) +
            0.15f * cos(baseZ * 0.08f + p1 * 1.7f)
        )
    }

    fun normalAt(baseX: Float, baseZ: Float): Vec3 {
        val e = 0.1f
        val px = heightAt(baseX + e, baseZ)
        val mx = heightAt(baseX - e, baseZ)
        val pz = heightAt(baseX, baseZ + e)
        val mz = heightAt(baseX, baseZ - e)
        val tx = Vec3(2f * e, px - mx, 0f)
        val tz = Vec3(0f, pz - mz, 2f * e)
        val n = tx.cross(tz).normalized()
        return if (n.y < 0f) n * -1f else n
    }

    fun buildMesh(): MeshData {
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
                positions[vi * 3] = wx
                positions[vi * 3 + 1] = heightAt(wx, wz)
                positions[vi * 3 + 2] = wz
                val n = normalAt(wx, wz)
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
                indices[ii++] = a; indices[ii++] = c; indices[ii++] = b
                indices[ii++] = b; indices[ii++] = c; indices[ii++] = d
            }
        }
        return MeshData(positions, normals, uvs, indices, "water_floor_${gridN}x${gridN}")
    }

    companion object {
        const val DEFAULT_SEED = 0x464C4F4F523144L // "FLOOR1D"
    }
}
