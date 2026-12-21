package com.su.downloader.engine

import com.su.downloader.data.model.DownloadBackend
import com.su.downloader.data.model.MediaKind
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class TwitterMediaTest {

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
            assets = listOf(TwitterMedia.Asset("video", "https://pbs.twimg.com/t.jpg", 1280, 720, 5000L, hasPlayableUrl = false)),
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
