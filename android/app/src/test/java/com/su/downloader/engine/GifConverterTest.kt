package com.su.downloader.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class GifConverterTest {

    @Test
    fun `ffmpeg command creates a looped palette gif`() {
        val ffmpeg = File("ffmpeg-bin")
        val input = File("source.mp4")
        val output = File("result.gif")

        val command = GifConverter.buildCommand(ffmpeg, input, output)

        assertEquals(ffmpeg.absolutePath, command.first())
        assertEquals(input.absolutePath, command[command.indexOf("-i") + 1])
        assertEquals("0", command[command.indexOf("-loop") + 1])
        assertEquals("gif", command[command.indexOf("-f") + 1])
        assertEquals(output.absolutePath, command.last())
        assertTrue(command[command.indexOf("-vf") + 1].contains("palettegen"))
        assertTrue(command[command.indexOf("-vf") + 1].contains("paletteuse"))
    }

    @Test
    fun `ffmpeg library path includes bundled c++ runtime from python package`() {
        val path = GifConverter.buildLibraryPath(
            noBackupFilesDir = File("runtime"),
            nativeLibraryDir = "/app/lib/arm64",
            existingPath = "/system/lib64",
        )

        assertTrue(path.contains("/app/lib/arm64"))
        assertTrue(path.replace('\\', '/').contains("runtime/youtubedl-android/packages/python/usr/lib"))
        assertTrue(path.replace('\\', '/').contains("runtime/youtubedl-android/packages/ffmpeg/usr/lib"))
        assertTrue(path.endsWith("/system/lib64"))
    }
}
