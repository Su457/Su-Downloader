package com.su.downloader.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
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
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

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
    private const val ASPECT_RATIO_TOLERANCE = 0.015
    private const val COMPARISON_SIZE = 32
    private val trailerMagic = byteArrayOf(
        0x1b, 0x2a, 0x39, 0x48, 0x57, 0x66, 0x75,
        0x84.toByte(), 0x93.toByte(), 0xa2.toByte(), 0xb3.toByte(),
    )
    private val preservedExifTags = arrayOf(
        "Make", "Model", "Software", "DateTime", "DateTimeOriginal", "DateTimeDigitized",
        "SubSecTime", "SubSecTimeOriginal", "SubSecTimeDigitized", "OffsetTime",
        "OffsetTimeOriginal", "OffsetTimeDigitized", "ExposureTime", "FNumber",
        "PhotographicSensitivity", "ISOSpeedRatings", "SensitivityType", "ApertureValue",
        "BrightnessValue", "ExposureBiasValue", "MaxApertureValue", "MeteringMode",
        "LightSource", "Flash", "FocalLength", "FocalLengthIn35mmFilm", "WhiteBalance",
        "ExposureMode", "ExposureProgram", "SceneCaptureType", "DigitalZoomRatio",
        "Contrast", "Saturation", "Sharpness", "LensMake", "LensModel",
        "LensSpecification", "BodySerialNumber", "CameraOwnerName", "UserComment",
        "GPSLatitude", "GPSLatitudeRef", "GPSLongitude", "GPSLongitudeRef", "GPSAltitude",
        "GPSAltitudeRef", "GPSTimeStamp", "GPSDateStamp", "GPSProcessingMethod",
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
            val imageOrientation = imageDisplayOrientation(partialImage)
            val videoOrientation = videoDisplayOrientation(video)
            // 内容比对只是方向判断增强项；设备解码器无法提供可读像素时必须回退元数据，
            // 不能让整组实况照片因此降级为两个普通文件。
            val contentRotation = runCatching {
                detectContentRotation(
                    image = partialImage,
                    video = video,
                    imageOrientation = imageOrientation,
                    videoOrientation = videoOrientation,
                )
            }.getOrNull()
            val videoTransform = vivoVideoTransform(
                image = imageOrientation,
                video = videoOrientation,
                contentRotation = contentRotation,
            )
            FileOutputStream(partialImage, true).use { output ->
                output.write(buildPayload(imageDocument(identifier, model, project)))
            }

            writeVideo(context, video, partialVideo, videoTransform)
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
        if (hasJpegSignature(source)) {
            source.copyTo(target, overwrite = true)
            return
        }
        val bitmap = decodeDisplayBitmap(source)
            ?: throw IllegalArgumentException("无法将 ${source.extension.uppercase()} 封面转换为 JPEG")
        try {
            FileOutputStream(target).buffered().use { output ->
                require(bitmap.compress(Bitmap.CompressFormat.JPEG, 100, output)) {
                    "实况封面转换失败"
                }
            }
            copyExifMetadata(source, target)
        } finally {
            bitmap.recycle()
        }
    }

    private fun hasJpegSignature(file: File): Boolean = runCatching {
        FileInputStream(file).use { input ->
            input.read() == 0xff && input.read() == 0xd8
        }
    }.getOrDefault(false)

    private fun decodeDisplayBitmap(source: File): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(source)) { decoder, _, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.memorySizePolicy = ImageDecoder.MEMORY_POLICY_DEFAULT
                }
            }.getOrNull()?.let { return it }
        }
        val decoded = BitmapFactory.decodeFile(source.absolutePath) ?: return null
        return applyExifTransform(decoded, exifOrientation(source))
    }

    private fun copyExifMetadata(source: File, target: File) {
        val sourceExif = runCatching { ExifInterface(source.absolutePath) }.getOrNull() ?: return
        val targetExif = runCatching { ExifInterface(target.absolutePath) }.getOrNull() ?: return
        preservedExifTags.forEach { tag ->
            runCatching {
                sourceExif.getAttribute(tag)?.let { targetExif.setAttribute(tag, it) }
            }
        }
        targetExif.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
        runCatching { targetExif.saveAttributes() }
    }

    private fun exifOrientation(image: File): Int = runCatching {
        ExifInterface(image.absolutePath).getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL,
        )
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

    private fun applyExifTransform(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.setRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.setRotate(-90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
            else -> return bitmap
        }
        val transformed = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (transformed !== bitmap) bitmap.recycle()
        return transformed
    }

    private fun writeVideo(
        context: Context,
        source: File,
        target: File,
        transform: VideoTransform?,
    ) {
        if (transform == null) {
            FileInputStream(source).use { input ->
                FileOutputStream(target).use { output -> input.copyTo(output) }
            }
            return
        }
        val ffmpeg = File(context.applicationInfo.nativeLibraryDir, "libffmpeg.so")
        require(ffmpeg.isFile) { "应用内置 FFmpeg 不可用，无法校正实况视频方向" }
        val pixelVideo = File(target.parentFile, ".${target.nameWithoutExtension}.pixels.mp4")
        pixelVideo.delete()
        try {
            val transcodeCommand = mutableListOf(
                ffmpeg.absolutePath,
                "-hide_banner",
                "-loglevel", "warning",
                "-y",
                "-i", source.absolutePath,
                "-map", "0:v:0",
                "-map", "0:a?",
                "-map_metadata", "-1",
            )
            transform.filter?.let { filter ->
                transcodeCommand += listOf("-vf", filter)
            }
            transcodeCommand += listOf(
                "-c:v", "libx264",
                "-preset", "veryfast",
                "-crf", "18",
                "-pix_fmt", "yuv420p",
                "-c:a", "copy",
                "-movflags", "+faststart",
                pixelVideo.absolutePath,
            )
            runFfmpeg(context, transcodeCommand, pixelVideo)

            if (transform.androidRotation == 0) {
                replace(pixelVideo, target)
            } else {
                val ffmpegRotation = ffmpegRotation(transform.androidRotation)
                runFfmpeg(
                    context,
                    listOf(
                        ffmpeg.absolutePath,
                        "-hide_banner",
                        "-loglevel", "warning",
                        "-y",
                        "-display_rotation", ffmpegRotation.toString(),
                        "-i", pixelVideo.absolutePath,
                        "-map", "0",
                        "-c", "copy",
                        "-movflags", "+faststart",
                        target.absolutePath,
                    ),
                    target,
                )
            }
        } finally {
            pixelVideo.delete()
        }
    }

    private fun runFfmpeg(context: Context, command: List<String>, target: File) {
        target.delete()
        val process = ProcessBuilder(command)
            .redirectErrorStream(true)
            .apply {
                environment()["LD_LIBRARY_PATH"] = bundledLibraryPath(context)
                environment()["TMPDIR"] = context.cacheDir.absolutePath
            }
            .start()
        try {
            val log = process.inputStream.bufferedReader().use { it.readText().takeLast(1200) }
            val exitCode = process.waitFor()
            require(exitCode == 0 && target.isFile && target.length() > 0L) {
                log.lineSequence().lastOrNull { it.isNotBlank() }
                    ?.let { "实况视频方向校正失败：$it" }
                    ?: "实况视频方向校正失败"
            }
        } finally {
            process.destroy()
        }
    }

    private enum class DisplayDirection { PORTRAIT, LANDSCAPE, SQUARE, UNKNOWN }

    private data class VideoTransform(
        val filter: String?,
        val androidRotation: Int,
    )

    private data class DisplayOrientation(
        val rawWidth: Int,
        val rawHeight: Int,
        val rotation: Int,
    ) {
        val rawDirection: DisplayDirection
            get() = when {
                rawWidth <= 0 || rawHeight <= 0 -> DisplayDirection.UNKNOWN
                rawWidth < rawHeight -> DisplayDirection.PORTRAIT
                rawWidth > rawHeight -> DisplayDirection.LANDSCAPE
                else -> DisplayDirection.SQUARE
            }

        val displayWidth: Int
            get() = if (rotation == 90 || rotation == 270) rawHeight else rawWidth

        val displayHeight: Int
            get() = if (rotation == 90 || rotation == 270) rawWidth else rawHeight

        val aspectRatio: Double
            get() = if (displayWidth > 0 && displayHeight > 0) {
                displayWidth.toDouble() / displayHeight.toDouble()
            } else {
                0.0
            }

        val direction: DisplayDirection
            get() {
                if (rawWidth <= 0 || rawHeight <= 0) return DisplayDirection.UNKNOWN
                return when {
                    displayWidth < displayHeight -> DisplayDirection.PORTRAIT
                    displayWidth > displayHeight -> DisplayDirection.LANDSCAPE
                    else -> DisplayDirection.SQUARE
                }
            }
    }

    private fun imageDisplayOrientation(image: File): DisplayOrientation {
        val bounds = BitmapFactory.Options().also { options ->
            options.inJustDecodeBounds = true
            BitmapFactory.decodeFile(image.absolutePath, options)
        }
        val exif = exifOrientation(image)
        val rotation = when (exif) {
            ExifInterface.ORIENTATION_ROTATE_90,
            ExifInterface.ORIENTATION_TRANSPOSE -> 90
            ExifInterface.ORIENTATION_ROTATE_180,
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> 180
            ExifInterface.ORIENTATION_ROTATE_270,
            ExifInterface.ORIENTATION_TRANSVERSE -> 270
            else -> 0
        }
        return DisplayOrientation(bounds.outWidth, bounds.outHeight, rotation)
    }

    private fun videoDisplayOrientation(video: File): DisplayOrientation {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(video.absolutePath)
            DisplayOrientation(
                rawWidth = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                    ?.toIntOrNull() ?: 0,
                rawHeight = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                    ?.toIntOrNull() ?: 0,
                rotation = normalizeRotation(
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                        ?.toIntOrNull() ?: 0,
                ),
            )
        } catch (_: Exception) {
            DisplayOrientation(0, 0, 0)
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun detectContentRotation(
        image: File,
        video: File,
        imageOrientation: DisplayOrientation,
        videoOrientation: DisplayOrientation,
    ): Int? {
        val comparable = setOf(DisplayDirection.PORTRAIT, DisplayDirection.LANDSCAPE)
        if (imageOrientation.direction !in comparable || videoOrientation.direction !in comparable) {
            return null
        }
        val imageBitmap = decodeComparisonImage(image) ?: return null
        val videoBitmap = decodeComparisonVideoFrame(video, videoOrientation)
        if (videoBitmap == null) {
            imageBitmap.recycle()
            return null
        }
        return try {
            val imageSignature = lumaSignature(imageBitmap)
            val videoSignature = lumaSignature(videoBitmap)
            val candidates = if (imageOrientation.direction == videoOrientation.direction) {
                intArrayOf(0, 180)
            } else {
                intArrayOf(90, 270)
            }
            val scores = candidates.map { rotation ->
                rotation to correlation(imageSignature, rotateSignature(videoSignature, rotation))
            }.sortedByDescending { it.second }
            val best = scores.first()
            val second = scores.getOrNull(1)?.second ?: -1.0
            best.first.takeIf { best.second >= 0.22 && best.second - second >= 0.08 }
        } finally {
            imageBitmap.recycle()
            videoBitmap.recycle()
        }
    }

    private fun decodeComparisonImage(image: File): Bitmap? {
        val options = comparisonOptions(image) ?: return null
        val bitmap = BitmapFactory.decodeFile(image.absolutePath, options) ?: return null
        return applyExifTransform(bitmap, exifOrientation(image))
    }

    private fun comparisonOptions(image: File): BitmapFactory.Options? {
        val bounds = BitmapFactory.Options().also { options ->
            options.inJustDecodeBounds = true
            BitmapFactory.decodeFile(image.absolutePath, options)
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sampleSize = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sampleSize > 512) sampleSize *= 2
        return BitmapFactory.Options().also { it.inSampleSize = sampleSize }
    }

    private fun decodeComparisonVideoFrame(
        video: File,
        orientation: DisplayOrientation,
    ): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(video.absolutePath)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            val frame = retriever.getFrameAtTime(
                durationMs * 500L,
                MediaMetadataRetriever.OPTION_CLOSEST,
            ) ?: return null
            val frameHasRawLayout = frame.width == orientation.rawWidth &&
                frame.height == orientation.rawHeight
            if (frameHasRawLayout && (orientation.rotation == 90 || orientation.rotation == 270)) {
                rotateBitmap(frame, orientation.rotation)
            } else {
                frame
            }
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun rotateBitmap(bitmap: Bitmap, rotation: Int): Bitmap {
        if (normalizeRotation(rotation) == 0) return bitmap
        val matrix = Matrix().apply { setRotate(normalizeRotation(rotation).toFloat()) }
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (rotated !== bitmap) bitmap.recycle()
        return rotated
    }

    private fun lumaSignature(bitmap: Bitmap): DoubleArray {
        val readable = if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && bitmap.config == Bitmap.Config.HARDWARE
        ) {
            bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: bitmap
        } else {
            bitmap
        }
        val scaled = Bitmap.createScaledBitmap(readable, COMPARISON_SIZE, COMPARISON_SIZE, true)
        return try {
            val pixels = IntArray(COMPARISON_SIZE * COMPARISON_SIZE)
            scaled.getPixels(pixels, 0, COMPARISON_SIZE, 0, 0, COMPARISON_SIZE, COMPARISON_SIZE)
            DoubleArray(pixels.size) { index ->
                val color = pixels[index]
                val red = color shr 16 and 0xff
                val green = color shr 8 and 0xff
                val blue = color and 0xff
                red * 0.299 + green * 0.587 + blue * 0.114
            }
        } finally {
            if (scaled !== readable) scaled.recycle()
            if (readable !== bitmap) readable.recycle()
        }
    }

    private fun rotateSignature(source: DoubleArray, rotation: Int): DoubleArray {
        val normalized = normalizeRotation(rotation)
        if (normalized == 0) return source
        val size = COMPARISON_SIZE
        return DoubleArray(source.size) { outputIndex ->
            val x = outputIndex % size
            val y = outputIndex / size
            val sourceIndex = when (normalized) {
                90 -> (size - 1 - x) * size + y
                180 -> (size - 1 - y) * size + (size - 1 - x)
                else -> x * size + (size - 1 - y)
            }
            source[sourceIndex]
        }
    }

    private fun correlation(first: DoubleArray, second: DoubleArray): Double {
        if (first.size != second.size || first.isEmpty()) return -1.0
        val firstMean = first.average()
        val secondMean = second.average()
        var numerator = 0.0
        var firstVariance = 0.0
        var secondVariance = 0.0
        first.indices.forEach { index ->
            val firstDelta = first[index] - firstMean
            val secondDelta = second[index] - secondMean
            numerator += firstDelta * secondDelta
            firstVariance += firstDelta * firstDelta
            secondVariance += secondDelta * secondDelta
        }
        val denominator = sqrt(firstVariance * secondVariance)
        return if (denominator > 0.0) numerator / denominator else -1.0
    }

    private fun vivoVideoTransform(
        image: DisplayOrientation,
        video: DisplayOrientation,
        contentRotation: Int?,
    ): VideoTransform? {
        val comparable = setOf(DisplayDirection.PORTRAIT, DisplayDirection.LANDSCAPE)
        if (image.direction !in comparable || video.direction !in comparable) return null

        // OriginOS 原生相机通常把竖屏实况视频保存为“横向像素 + 90° Display Matrix”。
        // 只比较最终显示横竖会漏掉“竖向像素 + 0°”这种画面看似正确、实况播放却
        // 被 vivo 相册再次旋转的情况，因此在必要时把视频归一为原生存储布局。
        val alignmentRotation = contentRotation ?: if (image.direction == video.direction) 0 else 90
        val alignedVideoAspect = if (alignmentRotation == 90 || alignmentRotation == 270) {
            1.0 / video.aspectRatio
        } else {
            video.aspectRatio
        }
        val aspectMatches = relativeDifference(image.aspectRatio, alignedVideoAspect) <=
            ASPECT_RATIO_TOLERANCE
        val targetRotation = if (image.direction == DisplayDirection.PORTRAIT) 90 else 0
        val alreadyNativeLayout = alignmentRotation == 0 && aspectMatches &&
            image.direction == video.direction &&
            video.rawDirection == DisplayDirection.LANDSCAPE &&
            video.rotation == targetRotation
        if (alreadyNativeLayout) return null

        val filters = mutableListOf<String>()
        when (alignmentRotation) {
            90 -> filters += "transpose=clock"
            180 -> filters += listOf("hflip", "vflip")
            270 -> filters += "transpose=cclock"
        }
        if (!aspectMatches) {
            filters += cropFilter(image.aspectRatio)
        }
        if (image.direction == DisplayDirection.PORTRAIT) {
            filters += "transpose=cclock"
        }
        return VideoTransform(
            filter = filters.takeIf { it.isNotEmpty() }?.joinToString(","),
            androidRotation = targetRotation,
        )
    }

    private fun relativeDifference(first: Double, second: Double): Double {
        if (first <= 0.0 || second <= 0.0) return Double.POSITIVE_INFINITY
        return abs(first - second) / first
    }

    private fun cropFilter(targetAspect: Double): String {
        val ratio = String.format(Locale.US, "%.8f", targetAspect)
        return "crop='trunc(if(gt(a,$ratio),ih*$ratio,iw)/2)*2':" +
            "'trunc(if(gt(a,$ratio),ih,iw/$ratio)/2)*2'"
    }

    private fun ffmpegRotation(androidRotation: Int): Int = when (normalizeRotation(androidRotation)) {
        90 -> -90
        180 -> 180
        270 -> 90
        else -> 0
    }

    private fun normalizeRotation(rotation: Int): Int {
        val degrees = (rotation % 360 + 360) % 360
        return ((degrees + 45) / 90 * 90) % 360
    }

    private fun bundledLibraryPath(context: Context): String {
        val packageRoot = File(context.noBackupFilesDir, "youtubedl-android/packages")
        return listOf(
            context.applicationInfo.nativeLibraryDir,
            File(packageRoot, "python/usr/lib").absolutePath,
            File(packageRoot, "ffmpeg/usr/lib").absolutePath,
            System.getenv("LD_LIBRARY_PATH").orEmpty(),
        ).filter(String::isNotBlank).joinToString(":")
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
