package com.su.downloader.engine

import com.su.downloader.data.model.DownloadBackend
import com.su.downloader.data.model.DownloadTask
import com.su.downloader.data.model.GallerySelection
import com.su.downloader.data.model.MediaKind
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class TwitterMediaTest {
    private val url = "https://x.com/example/status/123"

    private fun graph(vararg types: String): TwitterMedia.StatusInfo {
        val media = JSONArray()
        types.forEachIndexed { index, type ->
            val variants = JSONArray()
                .put(JSONObject().put("url", "https://video.twimg.com/$index/master.m3u8"))
                .put(JSONObject().put("url", "https://video.twimg.com/$index/720x1280/low.mp4").put("bitrate", 800000))
                .put(JSONObject().put("url", "https://video.twimg.com/$index/1080x1920/high.mp4?tag=2").put("bitrate", 2000000))
            val item = JSONObject()
                .put("type", type)
                .put("id_str", "item$index")
                .put("media_url_https", "https://pbs.twimg.com/media/$index.jpg?name=small")
            if (type != "photo") item.put("video_info", JSONObject().put("variants", variants))
            media.put(item)
        }
        val legacy = JSONObject().put("extended_entities", JSONObject().put("media", media))
            .put("entities", JSONObject().put("media", JSONArray().put(media.getJSONObject(0))))
        val data = JSONObject().put("tweetResult", JSONObject().put("result", JSONObject().put("legacy", legacy)))
        return TwitterMedia.parseGraphQlStatus(JSONObject().put("data", data), "123")
    }

    private fun task(status: TwitterMedia.StatusInfo): DownloadTask {
        val parsed = requireNotNull(TwitterMedia.parsedVideo(status, url))
        assertEquals(DownloadBackend.TWITTER_MEDIA, parsed.downloadBackend)
        return DownloadTask(
            url = url, title = "X", filename = "X", outputDir = "test",
            downloadBackend = parsed.downloadBackend, mediaKind = parsed.mediaKind,
            imageCount = parsed.imageCount, videoCount = parsed.videoCount, gifCount = parsed.gifCount,
            twitterKeys = parsed.twitterKeys,
        )
    }

    @Test
    fun `graphql GIF collections do not fall back or count animations as videos`() {
        val gif = "animated_gif"
        for (count in 2..4) {
            val gifs = task(graph(*Array(count) { gif }))
            assertEquals(MediaKind.GIF, gifs.mediaKind)
            assertEquals(count, gifs.gifCount)
            assertEquals(0, gifs.videoCount)
        }
        for (types in listOf(listOf("photo", gif), listOf(gif, "video"), listOf("video", gif, "video"))) {
            val mixed = task(graph(*types.toTypedArray()))
            assertEquals(MediaKind.MIXED_MEDIA, mixed.mediaKind)
            assertEquals(1, mixed.gifCount)
            assertEquals(types.count { it == "photo" }, mixed.imageCount)
            assertEquals(types.count { it == "video" }, mixed.videoCount)
        }
    }

    @Test
    fun `restored mixed tasks preserve order and quality after refreshing URLs`() {
        val status = graph("photo", "animated_gif", "video", "animated_gif")
        val task = task(status)
        assertTrue(task.twitterKeys.none { '?' in it || "https:" in it })
        val refreshed = status.assets.reversed().map { it.copy(url = it.url.substringBefore('?')) }
        fun plan(selection: GallerySelection) = TwitterMedia.plan(task.copy(gallerySelection = selection), refreshed)
        val all = plan(GallerySelection.ALL)
        assertEquals(listOf("01_image", "02_gif", "03_video", "04_gif"), all.map { it.stem })
        assertEquals(listOf("02_gif", "04_gif"), plan(GallerySelection.GIF_ONLY).map { it.stem })
        val gifTask = task.copy(gallerySelection = GallerySelection.GIF_ONLY)
        assertEquals(2, TwitterMedia.plan(gifTask, refreshed.filter { it.type == "animated_gif" }).size)
        assertEquals("01_image", plan(GallerySelection.STATIC_ONLY).single().stem)
        assertEquals("03_video", plan(GallerySelection.MOTION_ONLY).single().stem)
        assertEquals(720, all[2].asset.preferredVariant("720")?.edge)
        assertEquals(1080, all[2].asset.preferredVariant("best")?.edge)
        assertEquals(1080, all[1].asset.preferredVariant("720")?.edge)
        assertTrue(runCatching { TwitterMedia.plan(task, refreshed.drop(1)) }.isFailure)
        assertNull(TwitterMedia.matchingAsset(task.twitterKeys[0], listOf(refreshed.last().copy(mediaId = "wrong"))))
    }

    @Test
    fun `incomplete sources can supply missing items but cannot replace other items`() = runBlocking {
        val status = graph("animated_gif", "photo", "animated_gif")
        val task = task(status)
        val first = status.assets.first()
        val last = status.assets.last()
        var fallbackCalled = false
        val items = TwitterMedia.resolvePlan(task, listOf(
            { listOf(first, status.assets[1], last.copy(variants = emptyList())) },
            { listOf(last.copy(mediaId = ""), first.copy(url = "https://pbs.twimg.com/other.jpg")) },
            { fallbackCalled = true; emptyList() },
        ))
        assertEquals(listOf("01_gif", "02_image", "03_gif"), items.map { it.stem })
        assertEquals(first, items.first().asset)
        assertEquals(last.variants, items.last().asset.variants)
        assertTrue(!fallbackCalled)
        val missing = runCatching { TwitterMedia.resolvePlan(task, listOf({ listOf(first) })) }
        assertTrue(missing.exceptionOrNull() is TwitterMedia.TwitterMediaException)
    }

    @Test
    fun `fx and yt-dlp identify each animation and retain its playback URL`() {
        val entries = JSONArray()
        val media = JSONArray()
        for (index in 0..2) {
            val gif = index != 1
            val path = if (gif) "tweet_video" else "ext_tw_video"
            val source = "https://video.twimg.com/$path/$index.mp4"
            entries.put(JSONObject().put("formats", JSONArray().put(JSONObject().put("url", source))))
            media.put(JSONObject().put("url", source).put("type", if (gif) "gif" else "video"))
        }
        val root = JSONObject().put("tweet", JSONObject().put("media", JSONObject().put("all", media)))
        val fx = TwitterMedia.parseFxTwitterStatus(root, "123")
        val playlist = TwitterMedia.parsePlaylist(JSONObject().put("entries", entries), url)
        for (status in listOf(fx, playlist)) {
            val task = task(status)
            assertEquals(2, task.gifCount)
            assertEquals(1, task.videoCount)
            assertEquals("https://video.twimg.com/tweet_video/2.mp4", status.assets.last().preferredVariant("best")?.url)
        }
        entries.remove(1)
        val gifs = task(TwitterMedia.parsePlaylist(JSONObject().put("entries", entries), url))
        assertEquals(MediaKind.GIF, gifs.mediaKind)
        assertEquals(2, gifs.gifCount)
        assertEquals(0, gifs.videoCount)
    }

    @Test
    fun `collection cleanup leaves unrelated files and rejects mislabeled GIFs`() {
        val folder = Files.createTempDirectory("x-collection").toFile()
        try {
            val output = folder.resolve("02_gif.gif")
            output.writeText("not an animated gif")
            assertTrue(!TwitterMedia.validMedia(output))
            val other = folder.resolve("personal.jpg").apply { writeText("unrelated") }
            val nested = folder.resolve("folder").apply { mkdir() }
            TwitterMedia.clearOutputs(folder)
            assertTrue(!output.exists())
            assertTrue(other.isFile && nested.isDirectory)
        } finally {
            folder.deleteRecursively()
        }
    }


    @Test
    fun `recognizes x and twitter status links only`() {
        assertEquals(
            "2092181048792678613",
            TwitterMedia.statusIdFromUrl("https://x.com/aestheticzhub/status/2092181048792678613"),
        )
        assertEquals(
            "2092137397852975360",
            TwitterMedia.statusIdFromUrl("https://twitter.com/i/web/status/2092137397852975360"),
        )
        assertNull(TwitterMedia.statusIdFromUrl("https://example.com/user/status/2092137397852975360"))
    }

    @Test
    fun `classifies all requested x collection shapes`() {
        assertEquals(MediaKind.GALLERY, TwitterMedia.mediaKindForCounts(1, 0))
        assertEquals(MediaKind.GALLERY, TwitterMedia.mediaKindForCounts(4, 0))
        assertEquals(MediaKind.MULTI_VIDEO, TwitterMedia.mediaKindForCounts(0, 2))
        assertEquals(MediaKind.MIXED_MEDIA, TwitterMedia.mediaKindForCounts(2, 2))
        assertNull(TwitterMedia.mediaKindForCounts(0, 1))
    }

    @Test
    fun `parses graphql multi photo tweet and note text`() {
        val media = JSONArray()
            .put(
                JSONObject()
                    .put("type", "photo")
                    .put("media_url_https", "https://pbs.twimg.com/media/one.jpg")
                    .put("original_info", JSONObject().put("width", 1148).put("height", 2048)),
            )
            .put(
                JSONObject()
                    .put("type", "photo")
                    .put("media_url_https", "https://pbs.twimg.com/media/two.png")
                    .put("sizes", JSONObject().put("large", JSONObject().put("w", 1200).put("h", 900))),
            )
        val root = JSONObject().put(
            "data",
            JSONObject().put(
                "tweetResult",
                JSONObject().put(
                    "result",
                    JSONObject()
                        .put("__typename", "Tweet")
                        .put("rest_id", "2134663223785947524")
                        .put(
                            "core",
                            JSONObject().put(
                                "user_results",
                                JSONObject().put(
                                    "result",
                                    JSONObject().put(
                                        "core",
                                        JSONObject().put("name", "Core Author").put("screen_name", "core_user"),
                                    ),
                                ),
                            ),
                        )
                        .put(
                            "note_tweet",
                            JSONObject().put(
                                "note_tweet_results",
                                JSONObject().put("result", JSONObject().put("text", "Full note text https://t.co/abc")),
                            ),
                        )
                        .put(
                            "legacy",
                            JSONObject()
                                .put("id_str", "2134663223785947524")
                                .put("full_text", "short https://t.co/abc")
                                .put("extended_entities", JSONObject().put("media", media)),
                        ),
                ),
            ),
        )
        val status = TwitterMedia.parseGraphQlStatus(root, "fallback")
        assertEquals("2134663223785947524", status.id)
        assertEquals("Core Author", status.uploader)
        assertEquals("Full note text", status.text)
        assertEquals(2, status.assets.size)
        assertEquals(1200, status.assets[1].width)
        assertEquals(900, status.assets[1].height)

        val parsed = TwitterMedia.parsedVideo(status, "https://x.com/kurosawart/status/2134663223785947524")
        assertEquals(MediaKind.GALLERY, parsed?.mediaKind)
        assertEquals(DownloadBackend.TWITTER_MEDIA, parsed?.downloadBackend)
        assertEquals(2, parsed?.imageCount)
        assertEquals(0, parsed?.videoCount)
    }

    @Test
    fun `unwraps visibility wrapper and retweeted status and delegates unplayable animated gif`() {
        val innerTweet = JSONObject()
            .put("__typename", "Tweet")
            .put("rest_id", "999")
            .put(
                "core",
                JSONObject().put(
                    "user_results",
                    JSONObject().put(
                        "result",
                        JSONObject().put("legacy", JSONObject().put("name", "Original")),
                    ),
                ),
            )
            .put(
                "legacy",
                JSONObject()
                    .put("id_str", "999")
                    .put("full_text", "gif tweet")
                    .put(
                        "extended_entities",
                        JSONObject().put(
                            "media",
                            JSONArray().put(
                                JSONObject()
                                    .put("type", "animated_gif")
                                    .put("media_url_https", "https://pbs.twimg.com/tweet_video_thumb/g.jpg"),
                            ),
                        ),
                    ),
            )
        val root = JSONObject().put(
            "data",
            JSONObject().put(
                "tweetResult",
                JSONObject().put(
                    "result",
                    JSONObject()
                        .put("__typename", "TweetWithVisibilityResults")
                        .put(
                            "tweet",
                            JSONObject().put(
                                "legacy",
                                JSONObject().put(
                                    "retweeted_status_result",
                                    JSONObject().put("result", innerTweet),
                                ),
                            ),
                        ),
                ),
            ),
        )
        val status = TwitterMedia.parseGraphQlStatus(root, "100")
        assertEquals("999", status.id)
        assertEquals("Original", status.uploader)
        assertEquals(1, status.assets.size)
        assertEquals("animated_gif", status.assets.single().type)
        assertEquals(false, status.assets.single().hasPlayableUrl)
        assertNull(TwitterMedia.parsedVideo(status, "https://x.com/u/status/100"))
    }

    @Test(expected = TwitterMedia.TwitterMediaException::class)
    fun `throws unavailable exception for tweet unavailable`() {
        val root = JSONObject().put(
            "data",
            JSONObject().put(
                "tweetResult",
                JSONObject().put(
                    "result",
                    JSONObject().put("__typename", "TweetUnavailable").put("reason", "NsfwLoggedOut"),
                ),
            ),
        )
        try {
            TwitterMedia.parseGraphQlStatus(root, "123")
        } catch (e: TwitterMedia.TwitterMediaException) {
            assertTrue(e.isUnavailable)
            throw e
        }
    }

    @Test(expected = TwitterMedia.TwitterMediaException::class)
    fun `throws unavailable exception for tweet tombstone`() {
        val root = JSONObject().put(
            "data",
            JSONObject().put(
                "tweetResult",
                JSONObject().put(
                    "result",
                    JSONObject()
                        .put("__typename", "TweetTombstone")
                        .put("tombstone", JSONObject().put("text", JSONObject().put("text", "Deleted. Learn more"))),
                ),
            ),
        )
        try {
            TwitterMedia.parseGraphQlStatus(root, "123")
        } catch (e: TwitterMedia.TwitterMediaException) {
            assertTrue(e.isUnavailable)
            throw e
        }
    }

    @Test
    fun `parses fxtwitter mixed media and single video fallback`() {
        val mixedRoot = JSONObject().put(
            "tweet",
            JSONObject()
                .put("id", "42")
                .put("text", "mix https://t.co/xyz")
                .put("author", JSONObject().put("name", "MixAuthor"))
                .put(
                    "media",
                    JSONObject().put(
                        "all",
                        JSONArray()
                            .put(
                                JSONObject()
                                    .put("type", "photo")
                                    .put("url", "https://pbs.twimg.com/media/a.jpg?name=orig")
                                    .put("width", 1000)
                                    .put("height", 1500),
                            )
                            .put(
                                JSONObject()
                                    .put("type", "video")
                                    .put("url", "https://video.twimg.com/v.mp4")
                                    .put("thumbnail_url", "https://pbs.twimg.com/thumb/v.jpg")
                                    .put("width", 1080)
                                    .put("height", 1920)
                                    .put("duration", 12.5),
                            ),
                    ),
                ),
        )
        val mixedStatus = TwitterMedia.parseFxTwitterStatus(mixedRoot, "0")
        assertEquals("42", mixedStatus.id)
        assertEquals("MixAuthor", mixedStatus.uploader)
        assertEquals("mix", mixedStatus.text)
        assertEquals("https://pbs.twimg.com/thumb/v.jpg", mixedStatus.assets[1].url)
        assertEquals(12_500L, mixedStatus.assets[1].durationMillis)

        val mixedParsed = TwitterMedia.parsedVideo(mixedStatus, "https://x.com/u/status/42")
        assertEquals(MediaKind.MIXED_MEDIA, mixedParsed?.mediaKind)
        assertEquals(1, mixedParsed?.imageCount)
        assertEquals(1, mixedParsed?.videoCount)
        assertEquals(1080, mixedParsed?.bestVideoEdge)

        val singleVideoRoot = JSONObject().put(
            "tweet",
            JSONObject()
                .put("id", "43")
                .put("text", "vid")
                .put(
                    "media",
                    JSONObject().put(
                        "videos",
                        JSONArray().put(
                            JSONObject()
                                .put("type", "video")
                                .put("url", "https://video.twimg.com/v.mp4")
                                .put("thumbnail_url", "https://pbs.twimg.com/thumb/v43.jpg")
                                .put("width", 1280)
                                .put("height", 720)
                                .put("duration", 10.0)
                                .put("bitrate", 1_600_000L),
                        ),
                    ),
                ),
        )
        val singleVideoStatus = TwitterMedia.parseFxTwitterStatus(singleVideoRoot, "0")
        val singleVideoParsed = TwitterMedia.parsedVideo(singleVideoStatus, "https://x.com/u/status/43")
        assertEquals(MediaKind.VIDEO, singleVideoParsed?.mediaKind)
        assertEquals(DownloadBackend.YTDLP, singleVideoParsed?.downloadBackend)
        assertEquals("mp4", singleVideoParsed?.sourceExtension)
        assertEquals(1, singleVideoParsed?.videoCount)
        assertEquals(0, singleVideoParsed?.imageCount)
        assertEquals(720, singleVideoParsed?.bestVideoEdge)
        assertEquals(10L, singleVideoParsed?.duration)
        assertEquals(2_000_000L, singleVideoParsed?.estimatedSize)
    }

    @Test
    fun `parses graphql single video and animated gif fast paths and falls back when unplayable or empty`() {
        val singleVideoRoot = JSONObject().put(
            "data",
            JSONObject().put(
                "tweetResult",
                JSONObject().put(
                    "result",
                    JSONObject()
                        .put("__typename", "Tweet")
                        .put("rest_id", "501")
                        .put(
                            "core",
                            JSONObject().put(
                                "user_results",
                                JSONObject().put(
                                    "result",
                                    JSONObject().put("legacy", JSONObject().put("name", "VideoAuthor")),
                                ),
                            ),
                        )
                        .put(
                            "legacy",
                            JSONObject()
                                .put("id_str", "501")
                                .put("full_text", "hello video https://t.co/vid")
                                .put(
                                    "extended_entities",
                                    JSONObject().put(
                                        "media",
                                        JSONArray().put(
                                            JSONObject()
                                                .put("type", "video")
                                                .put("media_url_https", "https://pbs.twimg.com/thumb/501.jpg")
                                                .put("original_info", JSONObject().put("width", 1920).put("height", 1080))
                                                .put(
                                                    "video_info",
                                                    JSONObject()
                                                        .put("duration_millis", 8_000L)
                                                        .put(
                                                            "variants",
                                                            JSONArray()
                                                                .put(JSONObject().put("url", "https://video.twimg.com/low.mp4").put("bitrate", 800_000L))
                                                                .put(JSONObject().put("url", "https://video.twimg.com/high.mp4").put("bitrate", 2_000_000L)),
                                                        ),
                                                ),
                                        ),
                                    ),
                                ),
                        ),
                ),
            ),
        )
        val videoParsed = TwitterMedia.parsedVideo(
            TwitterMedia.parseGraphQlStatus(singleVideoRoot, "0"),
            "https://x.com/u/status/501",
        )
        assertEquals(MediaKind.VIDEO, videoParsed?.mediaKind)
        assertEquals(DownloadBackend.YTDLP, videoParsed?.downloadBackend)
        assertEquals("mp4", videoParsed?.sourceExtension)
        assertEquals(1, videoParsed?.videoCount)
        assertEquals(1080, videoParsed?.bestVideoEdge)
        assertEquals(8L, videoParsed?.duration)
        assertEquals(2_000_000L, videoParsed?.estimatedSize)

        val gifGraphQlRoot = JSONObject().put(
            "data",
            JSONObject().put(
                "tweetResult",
                JSONObject().put(
                    "result",
                    JSONObject()
                        .put("__typename", "Tweet")
                        .put("rest_id", "502")
                        .put(
                            "legacy",
                            JSONObject()
                                .put("id_str", "502")
                                .put("full_text", "hello gif")
                                .put(
                                    "extended_entities",
                                    JSONObject().put(
                                        "media",
                                        JSONArray().put(
                                            JSONObject()
                                                .put("type", "animated_gif")
                                                .put("media_url_https", "https://pbs.twimg.com/tweet_video_thumb/502.jpg")
                                                .put("original_info", JSONObject().put("width", 480).put("height", 360))
                                                .put(
                                                    "video_info",
                                                    JSONObject().put(
                                                        "variants",
                                                        JSONArray().put(
                                                            JSONObject()
                                                                .put("url", "https://video.twimg.com/tweet_video/502.mp4")
                                                                .put("bitrate", 0L),
                                                        ),
                                                    ),
                                                ),
                                        ),
                                    ),
                                ),
                        ),
                ),
            ),
        )
        val gifParsed = TwitterMedia.parsedVideo(
            TwitterMedia.parseGraphQlStatus(gifGraphQlRoot, "0"),
            "https://x.com/u/status/502",
        )
        assertEquals(MediaKind.ANIMATED_GIF, gifParsed?.mediaKind)
        assertEquals(DownloadBackend.YTDLP, gifParsed?.downloadBackend)
        assertEquals("mp4", gifParsed?.sourceExtension)
        assertEquals(0, gifParsed?.videoCount)
        assertEquals(360, gifParsed?.bestVideoEdge)

        val fxGifRoot = JSONObject().put(
            "tweet",
            JSONObject()
                .put("id", "503")
                .put("text", "fx gif")
                .put(
                    "media",
                    JSONObject().put(
                        "videos",
                        JSONArray().put(
                            JSONObject()
                                .put("type", "gif")
                                .put("url", "https://video.twimg.com/tweet_video/503.mp4")
                                .put("thumbnail_url", "https://pbs.twimg.com/tweet_video_thumb/503.jpg")
                                .put("width", 640)
                                .put("height", 480),
                        ),
                    ),
                ),
        )
        val fxGifParsed = TwitterMedia.parsedVideo(
            TwitterMedia.parseFxTwitterStatus(fxGifRoot, "0"),
            "https://x.com/u/status/503",
        )
        assertEquals(MediaKind.ANIMATED_GIF, fxGifParsed?.mediaKind)
        assertEquals(DownloadBackend.YTDLP, fxGifParsed?.downloadBackend)
        assertEquals("mp4", fxGifParsed?.sourceExtension)

        val unplayableVideo = TwitterMedia.StatusInfo(
            id = "504",
            uploader = "Author",
            text = "no variants",
            assets = listOf(TwitterMedia.Asset("video", "https://pbs.twimg.com/t.jpg", 1280, 720, 5000L)),
        )
        assertNull(TwitterMedia.parsedVideo(unplayableVideo, "https://x.com/u/status/504"))

        val textOnly = TwitterMedia.StatusInfo(
            id = "505",
            uploader = "Author",
            text = "just text",
            assets = emptyList(),
        )
        assertNull(TwitterMedia.parsedVideo(textOnly, "https://x.com/u/status/505"))
    }

    @Test
    fun `originalPhotoUrl avoids duplicate name parameter`() {
        assertEquals(
            "https://pbs.twimg.com/media/abc.jpg?name=orig",
            TwitterMedia.originalPhotoUrl("https://pbs.twimg.com/media/abc.jpg"),
        )
        assertEquals(
            "https://pbs.twimg.com/media/abc.jpg?name=orig",
            TwitterMedia.originalPhotoUrl("https://pbs.twimg.com/media/abc.jpg?name=orig"),
        )
        assertEquals(
            "https://pbs.twimg.com/media/abc?format=jpg&name=orig",
            TwitterMedia.originalPhotoUrl("https://pbs.twimg.com/media/abc?format=jpg&name=large"),
        )
        assertEquals(
            "https://pbs.twimg.com/media/abc?format=png&name=orig",
            TwitterMedia.originalPhotoUrl("https://pbs.twimg.com/media/abc?format=png"),
        )
    }

    @Test
    fun `extractXAuth prefers x domain ignores expired and requires both tokens`() {
        val temp = Files.createTempFile("x-cookies", ".txt").toFile()
        try {
            val now = 1_700_000_000L
            temp.writeText(
                listOf(
                    "# Netscape HTTP Cookie File",
                    ".twitter.com\tTRUE\t/\tTRUE\t0\tauth_token\told-auth",
                    ".twitter.com\tTRUE\t/\tTRUE\t0\tct0\told-ct0",
                    "#HttpOnly_.x.com\tTRUE\t/\tTRUE\t${now + 3600}\tauth_token\tnew-auth",
                    ".x.com\tTRUE\t/\tTRUE\t0\tct0\tnew-ct0",
                    ".x.com\tTRUE\t/\tTRUE\t${now - 10}\tguest_id\texpired",
                ).joinToString("\n"),
            )
            val auth = TwitterMedia.extractXAuth(temp, nowSeconds = now)
            assertEquals("new-ct0", auth?.ct0)
            assertTrue(auth?.cookieHeader.orEmpty().contains("auth_token=new-auth"))
            assertTrue(auth?.cookieHeader.orEmpty().contains("ct0=new-ct0"))
            assertTrue(!auth?.cookieHeader.orEmpty().contains("expired"))

            temp.writeText(".x.com\tTRUE\t/\tTRUE\t0\tauth_token\tonly-auth\n")
            assertNull(TwitterMedia.extractXAuth(temp, nowSeconds = now))
        } finally {
            temp.delete()
        }
    }
}
