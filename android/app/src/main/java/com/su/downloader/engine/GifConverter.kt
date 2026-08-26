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

/** 使用应用已内置的 FFmpeg，将 X 等平台以 MP4 提供的循环动图转换为真正的 GIF。 */
object GifConverter {

    suspend fun convert(context: Context, input: File, output: File): File =
        withContext(Dispatchers.IO) {
            require(input.isFile && input.length() > 0L) { "GIF 源文件不存在或为空" }
            if (input.extension.equals("gif", true)) return@withContext input

            val ffmpeg = File(context.applicationInfo.nativeLibraryDir, "libffmpeg.so")
            require(ffmpeg.isFile) { "应用内置 FFmpeg 不可用" }
            output.parentFile?.mkdirs()
            val partial = File(output.parentFile, ".${output.nameWithoutExtension}.part.gif")
            partial.delete()

            val process = ProcessBuilder(buildCommand(ffmpeg, input, partial))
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
                check(result.first == 0 && partial.isFile && partial.length() > 0L) {
                    result.second.lineSequence().lastOrNull { it.isNotBlank() }
                        ?.let { "GIF 转换失败：$it" }
                        ?: "GIF 转换失败"
                }
                if (output.exists()) output.delete()
                if (!partial.renameTo(output)) {
                    partial.copyTo(output, overwrite = true)
                    partial.delete()
                }
                output
            } finally {
                process.destroy()
                if (!output.isFile || output.length() == 0L) partial.delete()
            }
        }

    private fun exitCodeOrNull(process: Process): Int? = try {
        process.exitValue()
    } catch (_: IllegalThreadStateException) {
        null
    }

    internal fun buildCommand(ffmpeg: File, input: File, output: File): List<String> = listOf(
        ffmpeg.absolutePath,
        "-hide_banner",
        "-loglevel", "warning",
        "-y",
        "-i", input.absolutePath,
        "-vf",
        "fps=20,scale='min(1080,iw)':-2:flags=lanczos," +
            "split[s0][s1];[s0]palettegen=stats_mode=diff[p];" +
            "[s1][p]paletteuse=dither=sierra2_4a:diff_mode=rectangle",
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
