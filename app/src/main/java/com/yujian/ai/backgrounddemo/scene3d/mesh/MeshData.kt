package com.yujian.ai.backgrounddemo.scene3d.mesh

/**
 * CPU-side mesh representation with real vertex/index buffers that are uploaded to GPU VBO/IBO/VAO.
 * All statistics are computed from actual buffers (G01 evidence), not declared constants.
 */
class MeshData(
    val positions: FloatArray,   // xyz per vertex
    val normals: FloatArray,     // xyz per vertex
    val uvs: FloatArray,         // uv per vertex
    val indices: IntArray,       // triangle list, 3 per triangle
    val name: String,
) {
    val vertexCount: Int get() = positions.size / 3
    val triangleCount: Int get() = indices.size / 3
    val indexCount: Int get() = indices.size

    /** Validate all indices reference existing vertices and are multiples of 3. */
    fun validateIndices(): IndexValidation {
        val problems = mutableListOf<String>()
        if (indices.size % 3 != 0) problems.add("index count not multiple of 3: ${indices.size}")
        var min = Int.MAX_VALUE
        var max = Int.MIN_VALUE
        for (idx in indices) {
            if (idx < 0 || idx >= vertexCount) { problems.add("out of range index $idx"); break }
            if (idx < min) min = idx
            if (idx > max) max = idx
        }
        return IndexValidation(valid = problems.isEmpty(), minIndex = min, maxIndex = max, problems = problems)
    }

    /** Degenerate triangle count (zero area) — used to detect torn/duplicate topology. */
    fun degenerateTriangleCount(): Int {
        var count = 0
        var t = 0
        while (t + 2 < indices.size) {
            val a = indices[t] * 3; val b = indices[t + 1] * 3; val c = indices[t + 2] * 3
            val ux = positions[b] - positions[a]; val uy = positions[b + 1] - positions[a + 1]; val uz = positions[b + 2] - positions[a + 2]
            val vx = positions[c] - positions[a]; val vy = positions[c + 1] - positions[a + 1]; val vz = positions[c + 2] - positions[a + 2]
            val cx = uy * vz - uz * vy; val cy = uz * vx - ux * vz; val cz = ux * vy - uy * vx
            if (cx * cx + cy * cy + cz * cz < 1e-12f) count++
            t += 3
        }
        return count
    }

    fun statistics(): Map<String, Any> = mapOf(
        "name" to name,
        "vertex_count" to vertexCount,
        "triangle_count" to triangleCount,
        "index_count" to indexCount,
        "position_bytes" to positions.size * 4,
        "normal_bytes" to normals.size * 4,
        "uv_bytes" to uvs.size * 4,
        "index_bytes" to indices.size * 4,
        "index_validation" to validateIndices().valid,
        "degenerate_triangles" to degenerateTriangleCount(),
    )

    data class IndexValidation(
        val valid: Boolean,
        val minIndex: Int,
        val maxIndex: Int,
        val problems: List<String>,
    )
}
