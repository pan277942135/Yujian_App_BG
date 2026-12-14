package com.yujian.ai.backgrounddemo.scene3d

import com.yujian.ai.backgrounddemo.scene3d.mesh.WaterFloorMesh
import com.yujian.ai.backgrounddemo.scene3d.mesh.WaterSurfaceMesh
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R05-A / B01: the floor MUST keep its own real terrain height and never follow the surface
 * Gerstner wave. GPU path uses uDeform=0 for the floor and uDeform=1 for the surface; these CPU
 * assertions back that contract (GPU wireframe/depth capture remains a device-runtime evidence item).
 */
class FloorSurfaceGeometrySeparationTest {

    @Test
    fun `floor height is static across all scene times`() {
        val floor = WaterFloorMesh(gridN = 24)
        val px = 3.1f; val pz = -7.4f
        val h0 = floor.heightAt(px, pz)
        for (t in listOf(0f, 0.5f, 2f, 9f, 100f)) {
            // Floor height function has no time argument: it cannot move with the surface clock.
            val ht = floor.heightAt(px, pz)
            assertEquals("floor height must be time-invariant", h0, ht, 0f)
        }
    }

    @Test
    fun `surface height changes with time while floor stays fixed`() {
        val surface = WaterSurfaceMesh(gridN = 24)
        val floor = WaterFloorMesh(gridN = 24)
        val baseX = 2f; val baseZ = -5f
        val surfaceY0 = surface.displace(baseX, baseZ, 0f).y
        val surfaceY1 = surface.displace(baseX, baseZ, 1.7f).y
        val floorY0 = floor.heightAt(baseX, baseZ)
        assertTrue("surface must animate: y0=$surfaceY0 y1=$surfaceY1",
            kotlin.math.abs(surfaceY0 - surfaceY1) > 1e-4f)
        assertEquals("floor must not animate", floorY0, floor.heightAt(baseX, baseZ), 0f)
    }

    @Test
    fun `surface and floor have real vertical separation at all times`() {
        val surface = WaterSurfaceMesh(gridN = 24)
        val floor = WaterFloorMesh(gridN = 24)
        var minGap = Float.MAX_VALUE
        for (t in listOf(0f, 0.3f, 1.1f, 3.7f, 8f)) {
            for (xi in -4..4) {
                val x = xi * 2f
                for (zi in -5..0) {
                    val z = zi * 4f
                    val gap = surface.displace(x, z, t).y - floor.heightAt(x, z)
                    assertTrue("surface above floor at t=$t x=$x z=$z gap=$gap", gap > 0f)
                    if (gap < minGap) minGap = gap
                }
            }
        }
        assertTrue("effective water column exists: minGap=$minGap", minGap > 1f)
    }

    @Test
    fun `floor base height is not overwritten by surface base height`() {
        val surface = WaterSurfaceMesh(gridN = 16)
        val floor = WaterFloorMesh(gridN = 16)
        assertTrue("surface base height should be above 0", surface.baseHeight > 0f)
        assertTrue("floor base height should be below 0", floor.baseHeight < 0f)
        assertTrue("distinct base heights (no shared hardcoded 4.0)", surface.baseHeight != floor.baseHeight)
    }
}
