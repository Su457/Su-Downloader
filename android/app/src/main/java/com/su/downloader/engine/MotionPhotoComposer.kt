package com.su.downloader.engine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.muxer.MuxerUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/** 将静态封面和动态视频合成为符合 Google 规范的单文件 Motion Photo。 */
object MotionPhotoComposer {

    class UnsupportedMotionVideo(message: String) : Exception(message)

    @OptIn(markerClass = [UnstableApi::class])
    suspend fun compose(image: File, video: File, output: File): File = withContext(Dispatchers.IO) {
        require(image.isFile && image.length() > 0L) { "实况封面不存在或为空" }
        require(video.isFile && video.length() > 0L) { "实况视频不存在或为空" }
        require(hasCompliantFilename(output)) {
            "实况照片文件名必须以 MP 结尾，系统相册才会尝试识别"
        }
        if (output.isFile && output.length() > 0L) return@withContext output

        val videoMime = videoMimeType(video)
            ?: throw UnsupportedMotionVideo("暂不支持 ${video.extension.uppercase()} 实况视频")
        output.parentFile?.mkdirs()
        val temporaryJpeg = if (image.extension.equals("jpg", true) ||
            image.extension.equals("jpeg", true)
        ) {
            null
        } else {
            File(output.parentFile, ".${output.nameWithoutExtension}.cover.jpg")
        }
        val jpeg = temporaryJpeg?.also { convertToJpeg(image, it) } ?: image
        val partial = File(output.parentFile, "${output.name}.part")
        partial.delete()
        try {
            FileInputStream(jpeg).use { imageInput ->
                FileInputStream(video).use { videoInput ->
                    FileOutputStream(partial).channel.use { outputChannel ->
                        MuxerUtil.createMotionPhotoFromJpegImageAndBmffVideo(
                            imageInput,
                            presentationTimestampUs(video),
                            videoInput,
                            videoMime,
                            outputChannel,
                        )
                    }
                }
            }
            require(partial.length() > 0L) { "生成的实况照片为空" }
            if (output.exists()) output.delete()
            if (!partial.renameTo(output)) {
                partial.copyTo(output, overwrite = true)
                partial.delete()
            }
            output
        } catch (error: Exception) {
            partial.delete()
            throw error
        } finally {
            temporaryJpeg?.delete()
        }
    }

    @OptIn(markerClass = [UnstableApi::class])
    internal fun videoMimeType(video: File): String? = when (video.extension.lowercase()) {
        "mp4", "m4v" -> MimeTypes.VIDEO_MP4
        "mov", "qt" -> MimeTypes.VIDEO_QUICK_TIME
        else -> null
    }

    internal fun hasCompliantFilename(output: File): Boolean =
        output.nameWithoutExtension.endsWith("MP") &&
            output.extension.lowercase() in setOf("jpg", "jpeg")

    private fun convertToJpeg(source: File, target: File) {
        val bitmap = BitmapFactory.decodeFile(source.absolutePath)
            ?: throw IllegalArgumentException("无法将 ${source.extension.uppercase()} 封面转换为 JPEG")
        try {
            FileOutputStream(target).buffered().use { output ->
                require(bitmap.compress(Bitmap.CompressFormat.JPEG, 100, output)) {
                    "实况封面转换失败"
                }
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun presentationTimestampUs(video: File): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(video.absolutePath)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.coerceAtLeast(0L)
                ?: 0L
            durationMs * 1_000L / 2L
        } catch (_: Exception) {
            0L
        } finally {
            runCatching { retriever.release() }
        }
    }
}
