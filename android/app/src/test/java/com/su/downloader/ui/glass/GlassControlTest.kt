package com.su.downloader.ui.glass

import org.junit.Assert.assertEquals
import org.junit.Test

class GlassControlTest {
    @Test
    fun `concurrency track spans the configured minimum and maximum`() {
        assertEquals(0f, glassSliderFraction(1f, 1f..10f), 0.001f)
        assertEquals(1f / 9f, glassSliderFraction(2f, 1f..10f), 0.001f)
        assertEquals(1f, glassSliderFraction(10f, 1f..10f), 0.001f)
    }

    @Test
    fun `retry track supports zero and clamps out of range values`() {
        assertEquals(0f, glassSliderFraction(0f, 0f..20f), 0.001f)
        assertEquals(0.15f, glassSliderFraction(3f, 0f..20f), 0.001f)
        assertEquals(1f, glassSliderFraction(25f, 0f..20f), 0.001f)
        assertEquals(0f, glassSliderFraction(-1f, 0f..20f), 0.001f)
    }

    @Test
    fun `degenerate track range does not produce invalid drawing coordinates`() {
        assertEquals(0f, glassSliderFraction(1f, 1f..1f), 0.001f)
    }
}
