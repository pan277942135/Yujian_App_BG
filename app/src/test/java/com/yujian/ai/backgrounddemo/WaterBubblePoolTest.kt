package com.yujian.ai.backgrounddemo

import com.yujian.ai.backgrounddemo.geometry.GlobalWaterViewportTransform
import com.yujian.ai.backgrounddemo.model.SeedMode
import com.yujian.ai.backgrounddemo.physics.WaterBubblePool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WaterBubblePoolTest {

    @Test
    fun `deterministic seed produces identical trajectories across resets`() {
        val viewport = GlobalWaterViewportTransform.resolve(1080f, 2400f)
        val poolA = WaterBubblePool(maxCapacity = 30)
        val poolB = WaterBubblePool(maxCapacity = 30)

        poolA.reset(SeedMode.DETERMINISTIC, 15, viewport)
        poolB.reset(SeedMode.DETERMINISTIC, 15, viewport)

        for (step in 1..120) {
            val t = step * 0.016f
            poolA.update(t, 15, 1.0f, viewport)
            poolB.update(t, 15, 1.0f, viewport)
        }

        val snapA = poolA.activeBubblesSnapshot()
        val snapB = poolB.activeBubblesSnapshot()
        assertEquals(15, snapA.size)
        assertEquals(snapA.size, snapB.size)
        for (i in snapA.indices) {
            assertEquals(snapA[i].normalizedX, snapB[i].normalizedX, 1e-5f)
            assertEquals(snapA[i].normalizedY, snapB[i].normalizedY, 1e-5f)
            assertEquals(snapA[i].radiusDp, snapB[i].radiusDp, 1e-5f)
            assertEquals(snapA[i].seed, snapB[i].seed)
        }
    }

    @Test
    fun `bubbles rise upward with lateral drift and recycle smoothly without leaving bounds`() {
        val viewport = GlobalWaterViewportTransform.resolve(1080f, 2340f)
        val pool = WaterBubblePool(maxCapacity = 24)
        pool.reset(SeedMode.DETERMINISTIC, 12, viewport)

        val initialY = pool.activeBubblesSnapshot().map { it.normalizedY }
        pool.update(0.08f, 12, 1.0f, viewport)
        val afterY = pool.activeBubblesSnapshot().map { it.normalizedY }

        var movedUpCount = 0
        for (i in initialY.indices) {
            if (afterY[i] < initialY[i]) movedUpCount++
        }
        assertTrue("Expected most bubbles to rise", movedUpCount >= 10)

        // Simulate 30 seconds to verify recycling, bounds, and center safe corridor protection
        var centerOccupancySamples = 0
        var totalSamples = 0
        for (frame in 1..600) {
            pool.update(frame * 0.05f, 12, 1.0f, viewport)
            pool.forEachActive { b ->
                totalSamples++
                assertTrue("X out of bounds: ${b.normalizedX}", b.normalizedX in 0.02f..0.98f)
                assertTrue("Y out of bounds: ${b.normalizedY}", b.normalizedY in -0.06f..1.15f)
                assertTrue("Opacity invalid: ${b.opacity}", b.opacity in 0f..1f)
                if (b.normalizedX in 0.28f..0.72f) centerOccupancySamples++
            }
        }
        assertTrue("Total samples should be > 0", totalSamples > 0)
        assertEquals("Central 44% quiet zone should stay clear of bubble spawns", 0, centerOccupancySamples)
    }

    @Test
    fun `normal mode randomizes seeds while deterministic keeps fixed seed`() {
        val viewport = GlobalWaterViewportTransform.resolve(1080f, 1920f)
        val poolA = WaterBubblePool()
        val poolB = WaterBubblePool()
        poolA.reset(SeedMode.NORMAL, 10, viewport)
        Thread.sleep(2)
        poolB.reset(SeedMode.NORMAL, 10, viewport)

        val seedsA = poolA.activeBubblesSnapshot().map { it.seed }
        val seedsB = poolB.activeBubblesSnapshot().map { it.seed }
        assertNotEquals(seedsA, seedsB)
    }
}
