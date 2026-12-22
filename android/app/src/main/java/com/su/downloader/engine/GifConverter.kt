package com.su.downloader.engine

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.ArrayDeque
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToLong

internal data class GifConversionProfile(
    val maxWidth: Int,
    val fps: Int,
    val colors: Int,
    val dither: String,
) {
    val summary: String
        get() = "最高 ${maxWidth}px · ${fps} fps · ${colors} 色"
}

/** GIF 没有可靠的目标码率，这里用逐级降低帧率、颜色数和分辨率来逼近目标大小。 */
internal object GifCompression {
    const val MIB: Long = 1024L * 1024L

    val standardProfile = GifConversionProfile(1080, 20, 256, "sierra2_4a")

    private val compressedProfiles = listOf(
        GifConversionProfile(1080, 20, 192, "sierra2_4a"),
        GifConversionProfile(1080, 15, 128, "sierra2_4a"),
        GifConversionProfile(720, 15, 128, "bayer"),
        GifConversionProfile(480, 12, 96, "bayer"),
        GifConversionProfile(320, 10, 64, "bayer"),
    )

    fun targetBytes(megabytes: Double): Long =
        (megabytes.coerceIn(1.0, 200.0) * MIB).roundToLong()

    fun profileForTarget(targetBytes: Long): GifConversionProfile =
        compressedProfiles[initialProfileIndex(targetBytes)]

    /** 最多执行两次完整转换，第二次只在首次结果超过目标时使用。 */
    fun attemptProfiles(targetBytes: Long): List<GifConversionProfile> {
        if (targetBytes <= 0L) return listOf(standardProfile)
        val first = initialProfileIndex(targetBytes)
        return compressedProfiles.subList(first, minOf(first + 2, compressedProfiles.size))
    }

    fun estimateOutputRange(
        sourceBytes: Long,
        compressionEnabled: Boolean,
        targetBytes: Long,
    ): LongRange {
        if (compressionEnabled && targetBytes > 0L) {
            return (targetBytes * 0.75).roundToLong()..targetBytes
        }
        if (sourceBytes <= 0L) return 0L..0L
        // MP4 转 GIF 的实际差异很大；18～28 倍是仅用于下载前展示的宽区间。
        return (sourceBytes * 18.0).roundToLong()..(sourceBytes * 28.0).roundToLong()
    }

    private fun initialProfileIndex(targetBytes: Long): Int = when {
        targetBytes >= 20L * MIB -> 0
        targetBytes >= 10L * MIB -> 1
        targetBytes >= 5L * MIB -> 2
        targetBytes >= 2L * MIB -> 3
        else -> 4
    }
}

/** 使用应用已内置的 FFmpeg，将 X 等平台以 MP4 提供的循环动图转换为真正的 GIF。 */
object GifConverter {

    suspend fun convert(
        context: Context,
        input: File,
        output: File,
        targetBytes: Long = 0L,
    ): File =
        withContext(Dispatchers.IO) {
            require(input.isFile && input.length() > 0L) { "GIF 源文件不存在或为空" }
            if (input.extension.equals("gif", true)) return@withContext input

            val ffmpeg = File(context.applicationInfo.nativeLibraryDir, "libffmpeg.so")
            require(ffmpeg.isFile) { "应用内置 FFmpeg 不可用" }
            output.parentFile?.mkdirs()
            val profiles = GifCompression.attemptProfiles(targetBytes)
            val partials = profiles.indices.map { index ->
                File(output.parentFile, ".${output.nameWithoutExtension}.$index.part.gif")
            }
            partials.forEach(File::delete)

            try {
                var best: File? = null
                for ((index, profile) in profiles.withIndex()) {
                    val candidate = partials[index]
                    try {
                        runConversion(context, ffmpeg, input, candidate, profile)
                    } catch (error: Throwable) {
                        coroutineContext.ensureActive()
                        if (best == null) throw error
                        break
                    }

                    if (best == null || candidate.length() < best.length()) {
                        best?.delete()
                        best = candidate
                    } else {
                        candidate.delete()
                    }

                    if (targetBytes <= 0L || best.length() <= targetBytes) break
                }

                coroutineContext.ensureActive()
                val selected = requireNotNull(best) { "GIF 转换失败" }
                if (output.exists()) output.delete()
                if (!selected.renameTo(output)) {
                    selected.copyTo(output, overwrite = true)
                    selected.delete()
                }
                output
            } finally {
                partials.forEach(File::delete)
            }
        }

    private suspend fun runConversion(
        context: Context,
        ffmpeg: File,
        input: File,
        output: File,
        profile: GifConversionProfile,
    ) {
        val process = ProcessBuilder(buildCommand(ffmpeg, input, output, profile))
            .redirectErrorStream(true)
            .apply {
                environment()["LD_LIBRARY_PATH"] = buildLibraryPath(context)
                environment()["TMPDIR"] = context.cacheDir.absolutePath
            }
            .start()

        try {
            val result = coroutineScope {
                val log = async(Dispatchers.IO) {
                    val tail = ArrayDeque<String>(20)
                    process.inputStream.bufferedReader().useLines { lines ->
                        lines.forEach { line ->
                            if (tail.size == 20) tail.removeFirst()
                            tail.addLast(line)
                        }
                    }
                    tail.joinToString("\n")
                }
                var exitCode = exitCodeOrNull(process)
                while (exitCode == null) {
                    coroutineContext.ensureActive()
                    delay(100)
                    exitCode = exitCodeOrNull(process)
                }
                exitCode to log.await()
            }
            check(result.first == 0 && output.isFile && output.length() > 0L) {
                result.second.lineSequence().lastOrNull { it.isNotBlank() }
                    ?.let { "GIF 转换失败：$it" }
                    ?: "GIF 转换失败"
            }
        } finally {
            process.destroy()
            if (!output.isFile || output.length() == 0L) output.delete()
        }
    }

    private fun exitCodeOrNull(process: Process): Int? = try {
        process.exitValue()
    } catch (_: IllegalThreadStateException) {
        null
    }

    internal fun buildCommand(
        ffmpeg: File,
        input: File,
        output: File,
        profile: GifConversionProfile = GifCompression.standardProfile,
    ): List<String> = listOf(
        ffmpeg.absolutePath,
        "-hide_banner",
        "-loglevel", "warning",
        "-y",
        "-i", input.absolutePath,
        "-vf",
        "fps=${profile.fps},scale='min(${profile.maxWidth},iw)':-2:flags=lanczos," +
            "split[s0][s1];[s0]palettegen=max_colors=${profile.colors}:stats_mode=diff[p];" +
            "[s1][p]paletteuse=dither=${profile.dither}" +
            (if (profile.dither == "bayer") ":bayer_scale=3" else "") +
            ":diff_mode=rectangle",
        "-loop", "0",
        "-f", "gif",
        output.absolutePath,
    )

    private fun buildLibraryPath(context: Context): String {
        return buildLibraryPath(
            noBackupFilesDir = context.noBackupFilesDir,
            nativeLibraryDir = context.applicationInfo.nativeLibraryDir,
            existingPath = System.getenv("LD_LIBRARY_PATH").orEmpty(),
        )
    }

    internal fun buildLibraryPath(
        noBackupFilesDir: File,
        nativeLibraryDir: String,
        existingPath: String,
    ): String {
        val packageRoot = File(noBackupFilesDir, "youtubedl-android/packages")
        val pythonLibraries = File(packageRoot, "python/usr/lib").absolutePath
        val ffmpegLibraries = File(
            packageRoot,
            "ffmpeg/usr/lib",
        ).absolutePath
        return listOf(
            nativeLibraryDir,
            pythonLibraries,
            ffmpegLibraries,
            existingPath,
        )
            .filter { it.isNotBlank() }
            .joinToString(":")
    }
}
