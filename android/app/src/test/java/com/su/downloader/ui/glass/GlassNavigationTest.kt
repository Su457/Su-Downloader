package com.su.downloader.ui.glass

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GlassNavigationTest {
    @Test
    fun releaseSelectsNearestTab() {
        assertEquals(0, glassTabIndex(0.49f, 3))
        assertEquals(1, glassTabIndex(0.5f, 3))
        assertEquals(1, glassTabIndex(1.49f, 3))
        assertEquals(2, glassTabIndex(1.5f, 3))
    }

    @Test
    fun selectionClampsAtEnds() {
        assertEquals(0, glassTabIndex(-10f, 3))
        assertEquals(2, glassTabIndex(10f, 3))
        assertEquals(0, glassTabIndex(2f, 1))
        assertEquals(0, glassTabIndex(2f, 0))
    }

    @Test
    fun invalidPositionCannotSelectOutsideBar() {
        assertEquals(0, glassTabIndex(Float.NaN, 3))
        assertEquals(0, glassTabIndex(Float.POSITIVE_INFINITY, 3))
        assertEquals(0, glassTabIndex(Float.NEGATIVE_INFINITY, 3))
    }

    @Test
    fun restingLensHasNoConnectingBulge() {
        val trail = glassTrail(1f, 1f, 100f, 56f)
        assertEquals(0f, trail.offset, 0.001f)
        assertEquals(0f, trail.reach, 0.001f)
    }

    @Test
    fun trailDetachesAtOneTabWidth() {
        for (position in listOf(1f, 1.5f, 2f)) {
            val trail = glassTrail(0f, position, 100f, 56f)
            assertEquals(0f, trail.reach, 0.001f)
            assertEquals(0f, trail.halfWidth, 0.001f)
            assertEquals(0f, trail.halfHeight, 0.001f)
        }
    }

    @Test
    fun connectingTrailIsSymmetric() {
        val right = glassTrail(1f, 1.5f, 100f, 56f)
        val left = glassTrail(1f, 0.5f, 100f, 56f)
        assertEquals(-left.offset, right.offset, 0.001f)
        assertEquals(left.reach, right.reach, 0.001f)
        assertEquals(left.halfWidth, right.halfWidth, 0.001f)
        assertTrue(right.reach > 0f)
    }

    @Test
    fun trailRemainsFiniteAndNonnegativeDuringTransition() {
        for (step in 0..100) {
            val trail = glassTrail(0f, step / 100f, 100f, 56f)
            assertTrue(trail.offset.isFinite())
            assertTrue(trail.halfWidth >= 0f)
            assertTrue(trail.halfHeight >= 0f)
            assertTrue(trail.reach >= 0f)
        }
    }
}
