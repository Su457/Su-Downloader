package com.su.downloader.engine

import com.su.downloader.data.model.AppConfig
import com.su.downloader.data.model.DownloadTask
import com.su.downloader.data.model.DownloadBackend
import com.su.downloader.data.model.DownloadType
import com.su.downloader.data.model.FormatInfo
import com.su.downloader.data.model.MediaKind
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YdlEngineRequestTest {

    @Test
    fun `Douyin fallback keeps remaining time and reserves fifteen seconds after a freeze`() {
        val second = 1_000_000_000L
        assertEquals(60 * second, YdlEngine.parseDeadlineNanos(0L, 10 * second, true))
        assertEquals(68 * second, YdlEngine.parseDeadlineNanos(0L, 53 * second, true))
        assertEquals(315 * second, YdlEngine.parseDeadlineNanos(0L, 300 * second, true))
        assertEquals(60 * second, YdlEngine.parseDeadlineNanos(0L, 300 * second, false))
    }

    @Test
    fun `portrait resolution uses short edge and ignores audio formats`() {
        val formats = listOf(
            FormatInfo("video", 1920, 1080, 30.0, "mp4", 0, "h264", "aac"),
            FormatInfo("audio", 0, 0, 0.0, "m4a", 0, "none", "aac"),
        )
        assertEquals(1080, YdlEngine.bestVideoEdge(formats))
        assertEquals(720, YdlEngine.bestVideoEdge(emptyList(), rootWidth = 720, rootHeight = 1280))
    }

    @Test
    fun `mp4 subtitle task embeds and removes sidecar when keep is off`() {
        val request = request(task(format = "mp4", embed = true, keep = false))
        assertTrue(request.hasOption("--write-subs"))
        assertTrue(request.hasOption("--write-auto-subs"))
        assertTrue(request.hasOption("--embed-subs"))
        assertEquals("srt", request.getOption("--convert-subs"))
        assertEquals("no-keep-subs", request.getOption("--compat-options"))
        assertEquals("mp4", request.getOption("--remux-video"))
        assertTrue(request.getOption("-f").orEmpty().contains("ext=mp4"))
    }

    @Test
    fun `keep switch and embed switch have independent semantics`() {
        val keep = request(task(format = "mkv", embed = true, keep = true))
        assertTrue(keep.hasOption("--embed-subs"))
        assertFalse(keep.hasOption("--compat-options"))
        assertEquals("ass/srt/vtt/best", keep.getOption("--sub-format"))
        assertFalse(keep.hasOption("--convert-subs"))

        val sidecarOnly = request(task(format = "mp4", embed = false, keep = false))
        assertTrue(sidecarOnly.hasOption("--write-subs"))
        assertFalse(sidecarOnly.hasOption("--embed-subs"))
        assertFalse(sidecarOnly.hasOption("--convert-subs"))
    }

    @Test
    fun `webm converts subtitles to vtt before embedding`() {
        val request = request(task(format = "webm", embed = true, keep = false))
        assertEquals("vtt/best", request.getOption("--sub-format"))
        assertEquals("vtt", request.getOption("--convert-subs"))
        assertEquals("webm", request.getOption("--remux-video"))
    }

    @Test
    fun `keep preference alone does not add subtitles to video or audio tasks`() {
        val video = request(task(type = DownloadType.VIDEO, format = "mp4", embed = true, keep = true))
        assertFalse(video.hasOption("--write-subs"))

        val audio = request(task(type = DownloadType.VIDEO_SUBS, format = "mp3", embed = true, keep = true))
        assertFalse(audio.hasOption("--write-subs"))
        assertFalse(audio.hasOption("--embed-subs"))
    }

    @Test
    fun `request forces structured progress after advanced options`() {
        val request = request(
            task(),
            AppConfig(ytDlpArgs = "--quiet --no-progress"),
        )
        val command = request.buildCommand()
        assertTrue(request.hasOption("--progress-template"))
        assertTrue(command.lastIndexOf("--no-quiet") > command.lastIndexOf("--quiet"))
        assertTrue(command.lastIndexOf("--progress") > command.lastIndexOf("--no-progress"))
        assertEquals("0.2", request.getOption("--progress-delta"))
    }

    @Test
    fun `resolved web media loads local info json instead of reparsing original url`() {
        val task = task().copy(
            url = "https://v.douyin.com/example/",
            downloadBackend = DownloadBackend.DOUYIN_WEB,
        )
        val info = File("build/test-temp/douyin-info.json")
        val request = YdlEngine.buildDownloadRequest(
            task,
            AppConfig(),
            null,
            File("build/test-temp"),
            info,
        )
        assertEquals(info.absolutePath, request.getOption("--load-info-json"))
        assertEquals("bv*+ba/b", request.getOption("-f"))
        assertFalse(request.buildCommand().contains(task.url))
        assertFalse(task.downloadBackend.isCollection)
    }

    @Test
    fun `parse request keeps simulation and single item after advanced options`() {
        val request = YdlEngine.buildParseRequest(
            "https://example.com/video",
            AppConfig(ytDlpArgs = "--no-simulate --yes-playlist --print %(title)s"),
            null,
        )
        val command = request.buildCommand()
        assertTrue(command.lastIndexOf("--simulate") > command.lastIndexOf("--no-simulate"))
        assertTrue(command.lastIndexOf("--no-playlist") > command.lastIndexOf("--yes-playlist"))
        assertTrue(request.hasOption("--dump-single-json"))
    }

    @Test
    fun `x parses the whole playlist but downloads one resolved asset at a time`() {
        val parse = YdlEngine.buildParseRequest(
            "https://x.com/user/status/123456789",
            AppConfig(ytDlpArgs = "--no-playlist"),
            null,
        )
        assertTrue(parse.buildCommand().lastIndexOf("--yes-playlist") > parse.buildCommand().lastIndexOf("--no-playlist"))

        val collection = request(
            task().copy(
                url = "https://video.twimg.com/ext_tw_video/123/vid/video.mp4",
                filename = "03_video",
                downloadBackend = DownloadBackend.TWITTER_MEDIA,
                mediaKind = MediaKind.MULTI_VIDEO,
                videoCount = 3,
            ),
        )
        assertTrue(collection.hasOption("--no-playlist"))
        assertFalse(collection.hasOption("--playlist-items"))
        assertTrue(collection.getOption("-o").orEmpty().contains("03_video.%(ext)s"))
    }

    @Test
    fun `parse and download retry transient webpage failures`() {
        val config = AppConfig(retries = 7)
        val parse = YdlEngine.buildParseRequest("https://www.tiktok.com/t/example", config, null)
        assertEquals("7", parse.getOption("--retries"))
        assertEquals("7", parse.getOption("--extractor-retries"))
        assertTrue(parse.buildCommand().contains("extractor:linear=1:5:1"))

        val download = request(task(), config)
        assertEquals("7", download.getOption("--retries"))
        assertEquals("7", download.getOption("--fragment-retries"))
        assertEquals("7", download.getOption("--extractor-retries"))
        assertEquals("7", download.getOption("--file-access-retries"))
        assertTrue(download.buildCommand().contains("fragment:linear=1:5:1"))
    }

    @Test
    fun `proxy is used for overseas requests but bypassed for domestic requests`() {
        val config = AppConfig(proxyEnabled = true, proxyType = "http", proxyUrl = "127.0.0.1:7890")
        val overseas = YdlEngine.buildParseRequest("https://youtube.com/watch?v=example", config, null)
        assertEquals("http://127.0.0.1:7890", overseas.getOption("--proxy"))

        val domestic = YdlEngine.buildParseRequest("https://www.bilibili.com/video/BV1example", config, null)
        assertFalse(domestic.hasOption("--proxy"))
    }

    @Test
    fun `auth fallback matcher does not mistake webpage or generic 403 for login error`() {
        assertFalse(YdlEngine.looksLikeAuthError("Unable to download webpage: HTTP Error 403"))
        assertFalse(YdlEngine.looksLikeAuthError("Failed to parse webpage data"))
        assertTrue(YdlEngine.looksLikeAuthError("Sign in to confirm your age"))
        assertTrue(YdlEngine.looksLikeAuthError("Please provide fresh cookies"))
        assertTrue(YdlEngine.looksLikeAuthError("HTTP Error 403: supplied cookie is invalid"))
    }

    @Test
    fun `transient network matcher retries connection abort but not http failures`() {
        assertTrue(
            YdlEngine.looksLikeTransientNetworkError(
                "TransportError('[Errno 103] Software caused connection abort')",
            ),
        )
        assertTrue(YdlEngine.looksLikeTransientNetworkError("Connection reset by peer"))
        assertTrue(
            YdlEngine.looksLikeTransientNetworkError(
                "[twitter] 2134663223785947524: Unable to download JSON metadata: [SSL: UNEXPECTED_EOF_WHILE_READING] EOF occurred in violation of protocol (_ssl.c:1010) (caused by SSLError(...))",
            ),
        )
        assertFalse(
            YdlEngine.looksLikeTransientNetworkError(
                "SSLError: [SSL: CERTIFICATE_VERIFY_FAILED] certificate verify failed",
            ),
        )
        assertFalse(YdlEngine.looksLikeTransientNetworkError("HTTP Error 403: Forbidden"))
        assertFalse(YdlEngine.looksLikeTransientNetworkError("Unsupported URL"))
    }

    @Test
    fun `douyin parse mode isolates cache keys and honors force HD`() {
        val douyinUrl = "https://v.douyin.com/QAXvJd9HObI/"
        val hdConfig = AppConfig(douyinParseMode = AppConfig.DOUYIN_PARSE_MODE_HD)
        val fastConfig = AppConfig(douyinParseMode = AppConfig.DOUYIN_PARSE_MODE_FAST)

        assertEquals("hd", YdlEngine.effectiveDouyinParseMode(douyinUrl, hdConfig, forceHd = false))
        assertEquals("fast", YdlEngine.effectiveDouyinParseMode(douyinUrl, fastConfig, forceHd = false))
        assertEquals("hd", YdlEngine.effectiveDouyinParseMode(douyinUrl, fastConfig, forceHd = true))
        assertEquals("", YdlEngine.effectiveDouyinParseMode("https://example.com/v", fastConfig, forceHd = false))

        val fastKey = YdlEngine.parseCacheKey(douyinUrl, fastConfig, null, "fast")
        val hdKey = YdlEngine.parseCacheKey(douyinUrl, fastConfig, null, "hd")
        assertFalse(fastKey == hdKey)
    }

    @Test
    fun `json payload ignores diagnostic lines from advanced options`() {
        val json = "{\"id\":\"42\",\"formats\":[],\"title\":\"demo\"}"
        val output = "diagnostic before\n$json\ncustom print after"
        assertEquals(json, YdlEngine.extractJsonPayload(output))
    }

    @Test
    fun `media url preference validates hostname boundaries`() {
        val raw = "广告 https://notyoutube.com/trap 正确链接 https://youtu.be/real-id"
        assertEquals("https://youtu.be/real-id", YdlEngine.extractMediaUrl(raw))
    }

    @Test
    fun `media url extraction recognizes xiaohongshu short links`() {
        val raw = "打开小红书查看笔记 https://xhslink.com/a/example 备用 https://example.com/video"
        assertEquals("https://xhslink.com/a/example", YdlEngine.extractMediaUrl(raw))
    }

    @Test
    fun `x tweet video paths distinguish animated gif from normal video`() {
        assertEquals(
            MediaKind.ANIMATED_GIF,
            YdlEngine.mediaKindForYtdlp(
                extractorKey = "Twitter",
                webpageUrl = "https://x.com/user/status/123",
                extension = "mp4",
                directUrl = "https://video.twimg.com/tweet_video/example.mp4",
                thumbnail = "https://pbs.twimg.com/tweet_video_thumb/example.jpg",
                formatUrls = emptyList(),
            ),
        )
        assertEquals(
            MediaKind.VIDEO,
            YdlEngine.mediaKindForYtdlp(
                extractorKey = "Twitter",
                webpageUrl = "https://x.com/user/status/456",
                extension = "mp4",
                directUrl = "https://video.twimg.com/ext_tw_video/example.mp4",
                thumbnail = "https://pbs.twimg.com/ext_tw_video_thumb/example.jpg",
                formatUrls = emptyList(),
            ),
        )
    }

    @Test
    fun `direct gif extension is recognized across generic extractors`() {
        assertEquals(
            MediaKind.ANIMATED_GIF,
            YdlEngine.mediaKindForYtdlp(
                extractorKey = "Generic",
                webpageUrl = "https://example.com/post",
                extension = "gif",
                directUrl = "https://cdn.example.com/animation.gif?download=1",
                thumbnail = "",
                formatUrls = emptyList(),
            ),
        )
    }

    @Test
    fun `direct gif download keeps original container without video remux`() {
        val request = request(
            task(format = "gif").copy(mediaKind = MediaKind.ANIMATED_GIF),
        )
        assertEquals("best", request.getOption("-f"))
        assertFalse(request.hasOption("--merge-output-format"))
        assertFalse(request.hasOption("--remux-video"))
    }

    @Test
    fun `result lookup accepts an original gif`() {
        val dir = java.nio.file.Files.createTempDirectory("su-gif-result-test").toFile()
        try {
            val gif = File(dir, "animation.gif").apply { writeBytes(byteArrayOf(1, 2, 3)) }
            val result = YdlEngine.findResultFile(
                task(format = "gif").copy(
                    outputDir = dir.absolutePath,
                    filename = "animation",
                    mediaKind = MediaKind.ANIMATED_GIF,
                ),
            )
            assertEquals(gif.absolutePath, result?.absolutePath)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `result lookup never chooses subtitle or thumbnail`() {
        val dir = java.nio.file.Files.createTempDirectory("su-result-test").toFile()
        try {
            File(dir, "video.srt").writeText("subtitle")
            File(dir, "video.jpg").writeText("cover")
            val media = File(dir, "video.mp4").apply { writeBytes(byteArrayOf(1, 2, 3)) }
            val exact = YdlEngine.findResultFile(
                task().copy(outputDir = dir.absolutePath),
            )
            assertEquals(media.absolutePath, exact?.absolutePath)

            val templateMedia = File(dir, "resolved.webm").apply { writeBytes(byteArrayOf(1)) }
            File(dir, "resolved.en.vtt").writeText("subtitle")
            val template = YdlEngine.findResultFile(
                task(format = "webm").copy(outputDir = dir.absolutePath, filename = "%(title)s"),
                existingBefore = setOf(media.absolutePath),
            )
            assertEquals(templateMedia.absolutePath, template?.absolutePath)
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun request(task: DownloadTask, config: AppConfig = AppConfig()) =
        YdlEngine.buildDownloadRequest(task, config, null, File("build/test-temp"))

    private fun task(
        type: DownloadType = DownloadType.VIDEO_SUBS,
        format: String = "mp4",
        embed: Boolean = true,
        keep: Boolean = false,
    ) = DownloadTask(
        url = "https://example.com/video",
        title = "video",
        outputDir = "build/test-output",
        filename = "video",
        downloadType = type,
        fileFormat = format,
        subtitleDownload = keep,
        subtitleEmbed = embed,
    )
}
