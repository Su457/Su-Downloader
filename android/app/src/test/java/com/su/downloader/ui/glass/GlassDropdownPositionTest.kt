package com.su.downloader.ui.glass

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import org.junit.Assert.assertEquals
import org.junit.Test

class GlassDropdownPositionTest {
    private val provider = GlassDropdownPositionProvider(margin = 16, gap = 2)
    private val window = IntSize(400, 800)
    private val popup = IntSize(220, 240)

    @Test
    fun alignsToSelectorEndAndOpensBelow() {
        assertEquals(
            IntOffset(140, 250),
            provider.calculatePosition(IntRect(240, 200, 360, 248), window, LayoutDirection.Ltr, popup),
        )
    }

    @Test
    fun flipsAboveNearBottomOfScreen() {
        assertEquals(
            IntOffset(140, 458),
            provider.calculatePosition(IntRect(240, 700, 360, 748), window, LayoutDirection.Ltr, popup),
        )
    }

    @Test
    fun alignsToLeftEdgeInRtl() {
        assertEquals(
            IntOffset(40, 250),
            provider.calculatePosition(IntRect(40, 200, 160, 248), window, LayoutDirection.Rtl, popup),
        )
    }

    @Test
    fun keepsPopupInsideBothHorizontalMargins() {
        assertEquals(16, provider.calculatePosition(IntRect(0, 200, 100, 248), window, LayoutDirection.Ltr, popup).x)
        assertEquals(164, provider.calculatePosition(IntRect(340, 200, 400, 248), window, LayoutDirection.Rtl, popup).x)
    }

    @Test
    fun clampsWhenNeitherSideCanContainTallMenu() {
        assertEquals(
            IntOffset(140, 84),
            provider.calculatePosition(IntRect(240, 200, 360, 248), IntSize(400, 400), LayoutDirection.Ltr, IntSize(220, 300)),
        )
    }

    @Test
    fun tinyWindowNeverProducesInvalidClampRange() {
        assertEquals(
            IntOffset(16, 16),
            provider.calculatePosition(IntRect(0, 0, 10, 10), IntSize(20, 20), LayoutDirection.Ltr, popup),
        )
    }
}
