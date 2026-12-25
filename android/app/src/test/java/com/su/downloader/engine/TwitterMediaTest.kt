package com.su.downloader.engine

import com.su.downloader.data.model.AppConfig
import com.su.downloader.data.model.DownloadBackend
import com.su.downloader.data.model.DownloadTask
import com.su.downloader.data.model.GallerySelection
import com.su.downloader.data.model.MediaKind
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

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
    fun `item metadata and sparse selection follow original keys through refresh`() = runBlocking {
        val original = graph("photo", "animated_gif", "photo", "video")
        val status = original.copy(assets = original.assets.map { it.copy(durationMillis = 2500L) })
        val items = requireNotNull(TwitterMedia.parsedVideo(status, url)).items
        assertEquals(listOf("image", "gif", "image", "video"), items.map { it.kind })
        assertEquals(status.assets.map { it.url }, items.map { it.thumbnail })
        assertEquals(status.assets.map { it.key }, items.map { it.key })
        assertEquals(2L, items.last().duration)
        val subset = task(status).copy(selectedIndices = listOf(1, 3))
        val selected = listOf(status.assets[3], status.assets[1])
        assertEquals(listOf("02_gif", "04_video"), TwitterMedia.plan(subset, selected).map { it.stem })
        val missing = sortedSetOf<Int>()
        val partial = TwitterMedia.resolvePlan(subset, listOf({ selected.take(1) }), missing)
        assertEquals("04_video", partial.single().stem)
        assertEquals(listOf(1), missing.toList())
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

    @Test
    fun `graphql and fxtwitter promote mislabeled video items with tweet_video paths to animated_gif`() {
        val graphqlMedia = JSONArray()
            .put(
                JSONObject()
                    .put("type", "video")
                    .put("id_str", "g1")
                    .put("media_url_https", "https://pbs.twimg.com/thumb/g1.jpg")
                    .put(
                        "video_info",
                        JSONObject().put(
                            "variants",
                            JSONArray().put(JSONObject().put("url", "https://video.twimg.com/tweet_video/g1.mp4")),
                        ),
                    ),
            )
            .put(
                JSONObject()
                    .put("type", "video")
                    .put("id_str", "g2")
                    .put("media_url_https", "https://pbs.twimg.com/tweet_video_thumb/g2.jpg")
                    .put(
                        "video_info",
                        JSONObject().put(
                            "variants",
                            JSONArray().put(JSONObject().put("url", "https://video.twimg.com/ext_tw_video/g2.mp4")),
                        ),
                    ),
            )
            .put(
                JSONObject()
                    .put("type", "video")
                    .put("id_str", "v1")
                    .put("media_url_https", "https://pbs.twimg.com/thumb/v1.jpg")
                    .put(
                        "video_info",
                        JSONObject().put(
                            "variants",
                            JSONArray().put(JSONObject().put("url", "https://video.twimg.com/ext_tw_video/v1.mp4")),
                        ),
                    ),
            )
        val graphqlRoot = JSONObject().put(
            "data",
            JSONObject().put(
                "tweetResult",
                JSONObject().put(
                    "result",
                    JSONObject().put(
                        "legacy",
                        JSONObject().put("extended_entities", JSONObject().put("media", graphqlMedia)),
                    ),
                ),
            ),
        )
        val graphqlStatus = TwitterMedia.parseGraphQlStatus(graphqlRoot, "700")
        assertEquals(listOf("animated_gif", "animated_gif", "video"), graphqlStatus.assets.map { it.type })
        val mixedParsed = requireNotNull(TwitterMedia.parsedVideo(graphqlStatus, url))
        assertEquals(MediaKind.MIXED_MEDIA, mixedParsed.mediaKind)
        assertEquals(2, mixedParsed.gifCount)
        assertEquals(1, mixedParsed.videoCount)

        val singleGifStatus = graphqlStatus.copy(assets = listOf(graphqlStatus.assets.first()))
        val singleGifParsed = requireNotNull(TwitterMedia.parsedVideo(singleGifStatus, url))
        assertEquals(MediaKind.ANIMATED_GIF, singleGifParsed.mediaKind)
        assertEquals(DownloadBackend.YTDLP, singleGifParsed.downloadBackend)

        val multiGifStatus = graphqlStatus.copy(assets = graphqlStatus.assets.take(2))
        val multiGifParsed = requireNotNull(TwitterMedia.parsedVideo(multiGifStatus, url))
        assertEquals(MediaKind.GIF, multiGifParsed.mediaKind)
        assertEquals(2, multiGifParsed.gifCount)
        assertEquals(0, multiGifParsed.videoCount)

        val fxMedia = JSONArray()
            .put(
                JSONObject()
                    .put("type", "video")
                    .put("id", "fg1")
                    .put("url", "https://video.twimg.com/tweet_video/fg1.mp4")
                    .put("thumbnail_url", "https://pbs.twimg.com/thumb/fg1.jpg"),
            )
            .put(
                JSONObject()
                    .put("type", "video")
                    .put("id", "fg2")
                    .put("url", "https://video.twimg.com/ext_tw_video/fg2.mp4")
                    .put("thumbnail_url", "https://pbs.twimg.com/tweet_video_thumb/fg2.jpg"),
            )
            .put(
                JSONObject()
                    .put("type", "video")
                    .put("id", "fv1")
                    .put("url", "https://video.twimg.com/ext_tw_video/fv1.mp4")
                    .put("thumbnail_url", "https://pbs.twimg.com/thumb/fv1.jpg"),
            )
        val fxStatus = TwitterMedia.parseFxTwitterStatus(
            JSONObject().put("tweet", JSONObject().put("media", JSONObject().put("all", fxMedia))),
            "701",
        )
        assertEquals(listOf("animated_gif", "animated_gif", "video"), fxStatus.assets.map { it.type })
    }

    @Test
    fun `graphql and fxtwitter fall back to quoted tweet media only when outer has none`() {
        val quotedPhotos = JSONArray()
            .put(JSONObject().put("type", "photo").put("id_str", "qp1").put("media_url_https", "https://pbs.twimg.com/media/qp1.jpg"))
            .put(JSONObject().put("type", "photo").put("id_str", "qp2").put("media_url_https", "https://pbs.twimg.com/media/qp2.jpg"))
        val wrappedQuotedTweet = JSONObject()
            .put("__typename", "TweetWithVisibilityResults")
            .put(
                "tweet",
                JSONObject().put(
                    "legacy",
                    JSONObject().put("extended_entities", JSONObject().put("media", quotedPhotos)),
                ),
            )
        fun graphqlWithQuote(outerMedia: JSONArray?, quoteResult: JSONObject): JSONObject {
            val legacy = JSONObject()
                .put("id_str", "800")
                .put("full_text", "outer quote text https://t.co/q")
            if (outerMedia != null) {
                legacy.put("extended_entities", JSONObject().put("media", outerMedia))
            }
            val result = JSONObject()
                .put("__typename", "Tweet")
                .put("rest_id", "800")
                .put(
                    "core",
                    JSONObject().put(
                        "user_results",
                        JSONObject().put("result", JSONObject().put("legacy", JSONObject().put("name", "OuterAuthor"))),
                    ),
                )
                .put("legacy", legacy)
                .put("quoted_status_result", JSONObject().put("result", quoteResult))
            return JSONObject().put("data", JSONObject().put("tweetResult", JSONObject().put("result", result)))
        }

        val quoteFallback = TwitterMedia.parseGraphQlStatus(graphqlWithQuote(null, wrappedQuotedTweet), "0")
        assertEquals("800", quoteFallback.id)
        assertEquals("OuterAuthor", quoteFallback.uploader)
        assertEquals("outer quote text", quoteFallback.text)
        assertEquals(listOf("qp1", "qp2"), quoteFallback.assets.map { it.mediaId })
        assertTrue(quoteFallback.extended)

        val outerMedia = JSONArray()
            .put(JSONObject().put("type", "photo").put("id_str", "op1").put("media_url_https", "https://pbs.twimg.com/media/op1.jpg"))
        val outerPriority = TwitterMedia.parseGraphQlStatus(graphqlWithQuote(outerMedia, wrappedQuotedTweet), "0")
        assertEquals(listOf("op1"), outerPriority.assets.map { it.mediaId })

        val tombstone = JSONObject().put("__typename", "TweetTombstone")
            .put("tombstone", JSONObject().put("text", JSONObject().put("text", "Deleted")))
        val tombstonedQuote = TwitterMedia.parseGraphQlStatus(graphqlWithQuote(null, tombstone), "0")
        assertTrue(tombstonedQuote.assets.isEmpty())

        val unavailable = JSONObject().put("__typename", "TweetUnavailable").put("reason", "Protected")
        val unavailableQuote = TwitterMedia.parseGraphQlStatus(graphqlWithQuote(null, unavailable), "0")
        assertTrue(unavailableQuote.assets.isEmpty())

        val fxQuoteMedia = JSONObject().put(
            "all",
            JSONArray().put(
                JSONObject()
                    .put("type", "gif")
                    .put("id", "qg1")
                    .put("url", "https://video.twimg.com/tweet_video/qg1.mp4")
                    .put("thumbnail_url", "https://pbs.twimg.com/tweet_video_thumb/qg1.jpg"),
            ),
        )
        val fxQuotedFallback = TwitterMedia.parseFxTwitterStatus(
            JSONObject().put(
                "tweet",
                JSONObject()
                    .put("id", "801")
                    .put("text", "fx outer")
                    .put("author", JSONObject().put("name", "FxOuter"))
                    .put("quote", JSONObject().put("media", fxQuoteMedia)),
            ),
            "0",
        )
        assertEquals("801", fxQuotedFallback.id)
        assertEquals("FxOuter", fxQuotedFallback.uploader)
        assertEquals(listOf("animated_gif"), fxQuotedFallback.assets.map { it.type })

        val fxOuterPriority = TwitterMedia.parseFxTwitterStatus(
            JSONObject().put(
                "tweet",
                JSONObject()
                    .put("id", "802")
                    .put(
                        "media",
                        JSONObject().put(
                            "photos",
                            JSONArray().put(JSONObject().put("type", "photo").put("id", "fo1").put("url", "https://pbs.twimg.com/media/fo1.jpg")),
                        ),
                    )
                    .put("quote", JSONObject().put("media", fxQuoteMedia)),
            ),
            "0",
        )
        assertEquals(listOf("fo1"), fxOuterPriority.assets.map { it.mediaId })
    }

    @Test
    fun `isHlsUrl distinguishes m3u8 from direct mp4 and preferredVariant prefers direct mp4`() {
        assertTrue(TwitterMedia.isHlsUrl("https://video.twimg.com/pl/master.m3u8"))
        assertTrue(TwitterMedia.isHlsUrl("https://video.twimg.com/pl/master.M3U8?tag=14#frag"))
        assertFalse(TwitterMedia.isHlsUrl("https://video.twimg.com/ext_tw_video/1080x1920/v.mp4?tag=14"))

        val asset = TwitterMedia.Asset(
            type = "video",
            url = "https://pbs.twimg.com/thumb.jpg",
            width = 1080,
            height = 1920,
            durationMillis = 5000L,
            variants = listOf(
                TwitterMedia.Variant("https://video.twimg.com/pl/master.m3u8?tag=1", bitrate = 5_000_000L, edge = 1080),
                TwitterMedia.Variant("https://video.twimg.com/ext_tw_video/720x1280/direct.mp4", bitrate = 900_000L, edge = 720),
            ),
        )
        assertEquals(
            "https://video.twimg.com/ext_tw_video/720x1280/direct.mp4",
            asset.preferredVariant("best")?.url,
        )
    }

    @Test
    fun `direct mp4 download photo cleanup and moveFile handle success error and overwrite`() = runBlocking {
        val validMp4 = byteArrayOf(0x00, 0x00, 0x00, 0x18) + "ftypisom".toByteArray(Charsets.ISO_8859_1) + ByteArray(64) { 0x42 }
        val validJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(64) { 0x11 }
        val invalidPayload = "not a real media file".toByteArray(Charsets.UTF_8)

        data class FakeResponse(
            val status: Int,
            val contentType: String,
            val body: ByteArray,
            val declaredLength: Int = body.size,
        )
        val routes = mapOf(
            "/ok.mp4" to FakeResponse(200, "video/mp4", validMp4),
            "/forbidden.mp4" to FakeResponse(403, "text/plain", ByteArray(0)),
            "/bad.mp4" to FakeResponse(200, "video/mp4", invalidPayload),
            "/truncated.mp4" to FakeResponse(200, "video/mp4", validMp4.copyOf(20), declaredLength = 100),
            "/bad.jpg" to FakeResponse(200, "image/jpeg", invalidPayload),
            "/ok.jpg" to FakeResponse(200, "image/jpeg", validJpeg),
        )
        val server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val running = AtomicBoolean(true)
        val serverThread = thread(isDaemon = true, name = "twitter-media-test-http") {
            while (running.get()) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                runCatching {
                    socket.use { s ->
                        val reader = s.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                        val requestLine = reader.readLine().orEmpty()
                        while (true) {
                            val header = reader.readLine() ?: break
                            if (header.isEmpty()) break
                        }
                        val path = requestLine.split(' ').getOrNull(1).orEmpty().substringBefore('?')
                        val resp = routes[path] ?: FakeResponse(404, "text/plain", ByteArray(0))
                        val reason = when (resp.status) {
                            200 -> "OK"
                            403 -> "Forbidden"
                            else -> "Not Found"
                        }
                        val head = buildString {
                            append("HTTP/1.1 ${resp.status} $reason\r\n")
                            append("Content-Type: ${resp.contentType}\r\n")
                            append("Content-Length: ${resp.declaredLength}\r\n")
                            append("Connection: close\r\n\r\n")
                        }.toByteArray(Charsets.ISO_8859_1)
                        val out = s.getOutputStream()
                        out.write(head)
                        if (resp.body.isNotEmpty()) out.write(resp.body)
                        out.flush()
                    }
                }
            }
        }
        val folder = Files.createTempDirectory("x-direct-http").toFile()
        val config = AppConfig(proxyEnabled = false)
        val base = "http://127.0.0.1:${server.localPort}"
        try {
            // 1. Valid direct MP4 download reports progress, removes .part, writes target
            val mp4Target = folder.resolve("01_video.mp4")
            val progressReports = mutableListOf<Pair<Long, Long>>()
            TwitterMedia.downloadDirectMp4("$base/ok.mp4", mp4Target, config) { bytes, total, _ ->
                progressReports += bytes to total
            }
            assertArrayEquals(validMp4, mp4Target.readBytes())
            assertTrue(progressReports.isNotEmpty())
            assertEquals(validMp4.size.toLong() to validMp4.size.toLong(), progressReports.last())
            assertTrue(folder.listFiles().orEmpty().none { it.name.contains(".part.") })

            // 2. HTTP 403 throws TwitterMediaException with httpCode=403 and no .part residue
            val forbiddenTarget = folder.resolve("02_video.mp4")
            try {
                TwitterMedia.downloadDirectMp4("$base/forbidden.mp4", forbiddenTarget, config) { _, _, _ -> }
                fail("expected HTTP 403 exception")
            } catch (e: TwitterMedia.TwitterMediaException) {
                assertEquals(403, e.httpCode)
            }
            assertFalse(forbiddenTarget.exists())
            assertTrue(folder.listFiles().orEmpty().none { it.name.contains(".part.") })

            // 3. Invalid MP4 payload throws and deletes .part
            val badMp4Target = folder.resolve("03_video.mp4")
            try {
                TwitterMedia.downloadDirectMp4("$base/bad.mp4", badMp4Target, config) { _, _, _ -> }
                fail("expected invalid MP4 exception")
            } catch (_: TwitterMedia.TwitterMediaException) {
                // expected
            }
            assertFalse(badMp4Target.exists())
            assertTrue(folder.listFiles().orEmpty().none { it.name.contains(".part.") })

            // 4. Truncated MP4 stream throws IOException, deletes .part, and does not report final progress
            val truncatedTarget = folder.resolve("04_video.mp4")
            val truncatedReports = mutableListOf<Pair<Long, Long>>()
            try {
                TwitterMedia.downloadDirectMp4("$base/truncated.mp4", truncatedTarget, config) { bytes, total, _ ->
                    truncatedReports += bytes to total
                }
                fail("expected IOException for truncated stream")
            } catch (_: java.io.IOException) {
                // expected
            }
            assertFalse(truncatedTarget.exists())
            assertTrue(folder.listFiles().orEmpty().none { it.name.contains(".part.") })
            assertTrue(truncatedReports.none { it.first == it.second && it.second == 100L })

            // 5. Invalid photo payload throws exact message and deletes .part
            val badPhotoFolder = folder.resolve("photo_bad").apply { mkdirs() }
            try {
                TwitterMedia.downloadPhoto("$base/bad.jpg", badPhotoFolder, "01_image", config) { _, _, _ -> }
                fail("expected invalid photo exception")
            } catch (e: TwitterMedia.TwitterMediaException) {
                assertEquals("X 图片内容无效或不完整", e.message)
            }
            assertTrue(badPhotoFolder.listFiles().orEmpty().isEmpty())

            // 6. Valid photo cleanly overwrites corrupt existing target
            val okPhotoFolder = folder.resolve("photo_ok").apply { mkdirs() }
            val corruptPhoto = okPhotoFolder.resolve("01_image.jpg").apply { writeText("corrupt") }
            val downloadedPhoto = TwitterMedia.downloadPhoto("$base/ok.jpg", okPhotoFolder, "01_image", config) { _, _, _ -> }
            assertEquals(corruptPhoto.absolutePath, downloadedPhoto.absolutePath)
            assertArrayEquals(validJpeg, downloadedPhoto.readBytes())
            assertTrue(okPhotoFolder.listFiles().orEmpty().none { it.name.contains(".part") })

            // 7. moveFile cleanly overwrites existing stale target and removes source
            val moveSource = folder.resolve("src.mp4").apply { writeBytes(validMp4) }
            val moveTarget = folder.resolve("dst.mp4").apply { writeText("stale") }
            TwitterMedia.moveFile(moveSource, moveTarget, "move failed")
            assertFalse(moveSource.exists())
            assertArrayEquals(validMp4, moveTarget.readBytes())
        } finally {
            running.set(false)
            runCatching { server.close() }
            serverThread.join(2_000)
            folder.deleteRecursively()
        }
    }
}
