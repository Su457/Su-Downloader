package com.su.downloader.platform

import android.app.UiModeManager
import org.junit.Assert.*
import org.junit.Test

class LaunchThemeTest {
    @Test fun fixedModesIgnoreTheSystemAndSystemModeTracksIt() {
        val light = LaunchColors("light", 0xFFF0EEEE.toInt(), 0xFF131315.toInt())
        val dark = light.copy(mode = "dark")
        val system = light.copy(mode = "system")
        assertEquals(light.lightBackground, light.background(true))
        assertEquals(dark.darkBackground, dark.background(false))
        assertEquals(system.lightBackground, system.background(false))
        assertEquals(system.darkBackground, system.background(true))
    }
    @Test fun systemModeClearsTheApplicationNightOverride() {
        assertEquals("system", LaunchColors().mode)
        assertEquals(UiModeManager.MODE_NIGHT_NO, LaunchColors("light").applicationNightMode())
        assertEquals(UiModeManager.MODE_NIGHT_YES, LaunchColors("dark").applicationNightMode())
        assertEquals(UiModeManager.MODE_NIGHT_AUTO, LaunchColors("system").applicationNightMode())
    }
    @Test fun cachePreservesOpaqueArgbAndPureBlack() {
        val colors = LaunchColors.fromArguments(mapOf("mode" to "dark", "lightBackground" to 0xFFEDEEEFL, "darkBackground" to 0xFF000000L))
        assertEquals(0xFFEDEEEF.toInt(), colors.lightBackground)
        assertEquals(0xFF000000.toInt(), colors.background(false))
    }
    @Test(expected = IllegalArgumentException::class)
    fun translucentColorsAreRejected() {
        LaunchColors.fromArguments(mapOf("mode" to "light", "lightBackground" to 0x00FFFFFFL, "darkBackground" to 0xFF000000L))
    }
    @Test(expected = IllegalArgumentException::class)
    fun unknownModesAreRejected() {
        LaunchColors.fromArguments(mapOf("mode" to "auto", "lightBackground" to 0xFFFFFFFFL, "darkBackground" to 0xFF000000L))
    }
}
