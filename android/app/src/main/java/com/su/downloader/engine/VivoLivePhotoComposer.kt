package com.su.downloader.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.SecureRandom
import kotlin.math.roundToInt

/**
 * 生成 OriginOS 相册使用的 vivo/iQOO 实况照片双文件。
 *
 * vivo 使用同名 JPG + MP4，并在两者尾部写入相同的 28 位配对 ID；这与 Google
 * 单文件 Motion Photo 不是同一种格式。私有载荷结构参考 Apache-2.0 项目
 * yangzhen-23/video-to-live-photo，并与当前连接设备的原生相机样本核对。
 */
object VivoLivePhotoComposer {

    data class PairResult(val image: File, val video: File)

    private const val VERSION = 2104
    private val trailerMagic = byteArrayOf(
        0x1b, 0x2a, 0x39, 0x48, 0x57, 0x66, 0x75,
        0x84.toByte(), 0x93.toByte(), 0xa2.toByte(), 0xb3.toByte(),
    )

    fun isVivoDevice(): Boolean = listOf(Build.MANUFACTURER, Build.BRAND)
        .any { it.equals("vivo", true) || it.equals("iqoo", true) }

    suspend fun compose(
        context: Context,
        image: File,
        video: File,
        outputImage: File,
        outputVideo: File,
    ): PairResult = withContext(Dispatchers.IO) {
        require(image.isFile && image.length() > 0L) { "实况封面不存在或为空" }
        require(video.isFile && video.length() > 0L) { "实况视频不存在或为空" }
        require(outputImage.nameWithoutExtension == outputVideo.nameWithoutExtension) {
            "vivo 实况照片的 JPG 与 MP4 必须同名"
        }

        val parent = outputImage.parentFile
        parent?.mkdirs()
        val partialImage = File(parent, ".${outputImage.nameWithoutExtension}.part.jpg")
        val partialVideo = File(parent, ".${outputVideo.nameWithoutExtension}.part.mp4")
        partialImage.delete()
        partialVideo.delete()
        val identifier = generateLivePhotoId()
        val model = systemProperty("ro.vivo.market.name").ifBlank { Build.MODEL }
        val project = systemProperty("ro.vivo.product.model").ifBlank { Build.DEVICE }

        try {
            writeJpeg(image, partialImage)
            FileOutputStream(partialImage, true).use { output ->
                output.write(buildPayload(imageDocument(identifier, model, project)))
            }

            FileInputStream(video).use { input ->
                FileOutputStream(partialVideo).use { output -> input.copyTo(output) }
            }
            FileOutputStream(partialVideo, true).use { output ->
                DataOutputStream(output).use { data ->
                    val payload = "vivoMediaExtInfo".toByteArray(Charsets.US_ASCII) +
                        buildPayload(videoDocument(identifier, model, coverFrameIndex(video)))
                    data.writeInt(payload.size + 8)
                    data.writeBytes("uuid")
                    data.write(payload)
                }
            }

            require(partialImage.length() > 0L && partialVideo.length() > 0L) {
                "vivo 实况照片生成失败"
            }
            replace(partialImage, outputImage)
            replace(partialVideo, outputVideo)
            PairResult(outputImage, outputVideo)
        } finally {
            partialImage.delete()
            partialVideo.delete()
        }
    }

    internal fun generateLivePhotoId(
        nowMs: Long = System.currentTimeMillis(),
        random: SecureRandom = SecureRandom(),
    ): String {
        val token = ByteArray(4).also(random::nextBytes)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
            .take(7)
        return "%013d%s00000000".format(nowMs, token)
    }

    private fun imageDocument(identifier: String, model: String, project: String) = JSONObject()
        .put("com.android.camera.joint.fullview.orientation", 0)
        .put("com.android.camera.fisheye", -1)
        .put("com.android.camera.takenmodel", model)
        .put("com.android.camera.watermarkVersion", JSONObject.NULL)
        .put("com.android.camera.camerafacing", "0")
        .put("com.android.camera.moduleid", "photo")
        .put("com.android.camera.livephoto", identifier)
        .put("version", VERSION)
        .put("com.android.camera.project", project)
        .put("com.vivo.xdr.maxGain", 1.0)
        .put("com.android.camera.joint.fullview", false)

    private fun videoDocument(identifier: String, model: String, imageTime: Int) = JSONObject()
        .put("com.android.camera.takenmodel", model)
        .put("com.android.camera.camerafacing", "0")
        .put("com.android.camera.imageTime", imageTime)
        .put("com.android.camera.moduleid", "photo")
        .put("com.android.camera.livephoto", identifier)
        .put("version", VERSION)
        .put("com.android.camera.faceInfo", JSONObject())

    private fun buildPayload(document: JSONObject): ByteArray {
        val identifier = document.getString("com.android.camera.livephoto")
        require(identifier.matches(Regex("[0-9a-f]{28}"))) { "vivo 实况配对 ID 无效" }
        val json = document.toString().toByteArray(Charsets.UTF_8)
        val footerLength = 4 + identifier.length + 4 + trailerMagic.size
        return java.io.ByteArrayOutputStream().use { bytes ->
            DataOutputStream(bytes).use { output ->
                output.writeBytes("vivo")
                output.write(json)
                output.writeInt(json.size)
                output.writeBytes("cameralbum!")
                output.writeInt(footerLength)
                output.writeBytes(identifier)
                output.write(byteArrayOf(-1, -1, -1, -1))
                output.write(trailerMagic)
            }
            bytes.toByteArray()
        }
    }

    private fun writeJpeg(source: File, target: File) {
        if (source.extension.equals("jpg", true) || source.extension.equals("jpeg", true)) {
            source.copyTo(target, overwrite = true)
            return
        }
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

    private fun coverFrameIndex(video: File): Int {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(video.absolutePath)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            val fps = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)
                ?.toFloatOrNull()?.takeIf { it > 0f } ?: 30f
            ((durationMs / 2_000f) * fps).roundToInt().coerceAtLeast(0)
        } catch (_: Exception) {
            0
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun systemProperty(key: String): String = runCatching {
        ProcessBuilder("/system/bin/getprop", key)
            .redirectErrorStream(true)
            .start()
            .inputStream.bufferedReader().use { it.readText().trim() }
    }.getOrDefault("")

    private fun replace(source: File, target: File) {
        if (target.exists()) target.delete()
        if (!source.renameTo(target)) {
            source.copyTo(target, overwrite = true)
            source.delete()
        }
    }
}
