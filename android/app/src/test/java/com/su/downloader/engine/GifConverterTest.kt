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
    fun `ten megabyte target starts with a smaller profile and allows one retry`() {
        val target = 10L * GifCompression.MIB
        val profiles = GifCompression.attemptProfiles(target)

        assertEquals(2, profiles.size)
        assertEquals(15, profiles.first().fps)
        assertEquals(128, profiles.first().colors)
        assertEquals(720, profiles.last().maxWidth)
    }

    @Test
    fun `compressed command applies profile frame rate colors and dither`() {
        val profile = GifCompression.profileForTarget(5L * GifCompression.MIB)
        val command = GifConverter.buildCommand(
            File("ffmpeg-bin"),
            File("source.mp4"),
            File("result.gif"),
            profile,
        )
        val filter = command[command.indexOf("-vf") + 1]

        assertTrue(filter.contains("fps=${profile.fps}"))
        assertTrue(filter.contains("min(${profile.maxWidth},iw)"))
        assertTrue(filter.contains("max_colors=${profile.colors}"))
        assertTrue(filter.contains("dither=${profile.dither}"))
    }

    @Test
    fun `compression estimate stays within selected target`() {
        val target = GifCompression.targetBytes(10.0)
        val estimate = GifCompression.estimateOutputRange(
            sourceBytes = 600_000L,
            compressionEnabled = true,
            targetBytes = target,
        )

        assertEquals(target, estimate.last)
        assertTrue(estimate.first < estimate.last)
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
