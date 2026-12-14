package com.yujian.ai.backgrounddemo.scene3d

import com.yujian.ai.backgrounddemo.scene3d.mesh.WaterFloorMesh
import com.yujian.ai.backgrounddemo.scene3d.mesh.WaterSurfaceMesh
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Round01: mesh topology validity, normals, wave continuity, statistics (G01 evidence). */
class MeshTopologyTest {

    @Test
    fun `water surface meshes at 32 64 128 have valid non-degenerate indexed topology`() {
        for (n in listOf(32, 64, 128)) {
            val mesh = WaterSurfaceMesh(gridN = n).buildMesh()
            val v = mesh.validateIndices()
            assertTrue("surface $n indices valid: ${v.problems}", v.valid)
            assertEquals(n * n * 2, mesh.triangleCount)
            assertEquals(0, mesh.degenerateTriangleCount())
            assertEquals((n + 1) * (n + 1), mesh.vertexCount)
        }
    }

    @Test
    fun `floor mesh has valid topology and upward continuous normals`() {
        val mesh = WaterFloorMesh(gridN = 48).buildMesh()
        assertTrue(mesh.validateIndices().valid)
        assertEquals(48 * 48 * 2, mesh.triangleCount)
        assertEquals(0, mesh.degenerateTriangleCount())
        for (i in 0 until mesh.vertexCount) {
            assertTrue("floor normal must point up", mesh.normals[i * 3 + 1] > 0f)
        }
    }

    @Test
    fun `surface normals all point upward and are unit length`() {
        val mesh = WaterSurfaceMesh(gridN = 32).buildMesh(timeSeconds = 3.5f)
        for (i in 0 until mesh.vertexCount) {
            val nx = mesh.normals[i * 3]; val ny = mesh.normals[i * 3 + 1]; val nz = mesh.normals[i * 3 + 2]
            assertTrue("surface normal up at $i", ny > 0f)
            val len = kotlin.math.sqrt(nx * nx + ny * ny + nz * nz)
            assertEquals("unit normal", 1f, len, 1e-3f)
        }
    }

    @Test
    fun `fixed seed wave field is deterministic across instances`() {
        val a = WaterSurfaceMesh(gridN = 24)
        val b = WaterSurfaceMesh(gridN = 24)
        val pa = a.displace(1.3f, -4.2f, 7.0f)
        val pb = b.displace(1.3f, -4.2f, 7.0f)
        assertEquals(pa.x, pb.x, 1e-6f)
        assertEquals(pa.y, pb.y, 1e-6f)
        assertEquals(pa.z, pb.z, 1e-6f)
    }

    @Test
    fun `wave displacement is continuous for small position steps`() {
        val mesh = WaterSurfaceMesh(gridN = 32)
        var maxJump = 0f
        var x = -9f
        while (x < 9f) {
            val p0 = mesh.displace(x, 2f, 1.25f)
            val p1 = mesh.displace(x + 0.01f, 2f, 1.25f)
            val d = (p1 - p0).length()
            if (d > maxJump) maxJump = d
            x += 0.01f
        }
        assertTrue("no discontinuity tear in wave field: maxJump=$maxJump", maxJump < 0.05f)
    }

    @Test
    fun `statistics report real buffer sizes`() {
        val s = WaterSurfaceMesh(gridN = 64).buildMesh().statistics()
        assertEquals(64 * 64 * 2, s["triangle_count"])
        assertEquals(true, s["index_validation"])
        assertEquals(0, s["degenerate_triangles"])
        assertTrue((s["position_bytes"] as Int) > 0)
    }
}
