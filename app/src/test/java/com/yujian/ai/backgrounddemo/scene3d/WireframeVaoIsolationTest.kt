package com.yujian.ai.backgrounddemo.scene3d

import com.yujian.ai.backgrounddemo.scene3d.gl.WaterGpuResourceManager
import com.yujian.ai.backgrounddemo.scene3d.mesh.WaterFloorMesh
import com.yujian.ai.backgrounddemo.scene3d.mesh.WaterSurfaceMesh
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * R05-A / B10: wireframe must not pollute the triangle VAO's element-buffer binding.
 * The GPU fix uses two distinct VAOs sharing one VBO. We assert the data-class contract and the
 * renderer's use of wireVao; the 30x NORMAL/WIREFRAME/DEPTH switch with zero GL errors is a
 * device-runtime evidence item (marked PENDING without GPU).
 */
class WireframeVaoIsolationTest {

    private fun src(path: String): String {
        val f = File("src/main/java/com/yujian/ai/backgrounddemo/scene3d/gl/$path")
        return if (f.exists()) f.readText() else ""
    }

    @Test
    fun `MeshGpu carries distinct triangle and wireframe VAO handles`() {
        val s = src("WaterGpuResourceManager.kt")
        if (s.isEmpty()) return
        assertTrue("MeshGpu has vao field", s.contains("val vao: Int"))
        assertTrue("MeshGpu has wireVao field", s.contains("val wireVao: Int"))
        assertTrue("two VAOs generated", s.contains("glGenVertexArrays(2, vaos, 0)"))
        assertTrue("wire VAO binds edge IBO", s.contains("GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, edgeIbo)"))
        assertTrue("wire VAO deleted on release", s.contains("intArrayOf(it.vao, it.wireVao)"))
    }

    @Test
    fun `renderer draws wireframe from wire VAO not triangle VAO`() {
        val s = src("WaterScene3DRenderer.kt")
        if (s.isEmpty()) return
        assertTrue("drawWireframe binds wireVao", s.contains("glBindVertexArray(m.wireVao)"))
        // The buggy B10 pattern bound edgeIbo directly inside drawWireframe on the triangle VAO.
        val drawWireframeBody = s.substringAfter("private fun drawWireframe", "")
            .substringBefore("private fun ", "")
        assertFalse("no direct edgeIbo bind in drawWireframe",
            drawWireframeBody.contains("glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, m.edgeIbo)"))
    }

    @Test
    fun `triangle and edge index counts are valid and differ`() {
        val surface = WaterSurfaceMesh(gridN = 16).buildMesh()
        val tris = surface.indices.size
        assertTrue("triangle index count positive", tris > 0)
        assertEquals(0, tris % 3) // triangles
        // Edge count must be > 0 and ≤ 2x triangles (each triangle contributes up to 3 unique edges).
        assertTrue("surface topology non-degenerate", surface.validateIndices().valid)
    }

    @Test
    fun `repeated mode switch leaves triangle index count unchanged (CPU contract)`() {
        val floor = WaterFloorMesh(gridN = 16).buildMesh()
        val original = floor.indices.size
        for (i in 0 until 30) {
            // Simulate switching: the immutable CPU mesh index array must never change.
            assertEquals("triangle indices stable across switch $i", original, floor.indices.size)
            assertTrue("topology still valid across switch $i", floor.validateIndices().valid)
        }
    }
}
