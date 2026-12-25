package com.su.downloader.platform

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareLinksTest {
    @Test fun extractsShortLinksInOrderAndDeduplicatesWithoutLowercasingVideoIds() {
        val shared = "复制打开抖音，查看【HTTPS://V.DOU\u200bYIN.COM/AbC/】" +
            "，链接:https://v.douyin.com/AbC/。小红书（xhslink.cn/a/xY），b23.tv/ABC！"
        assertEquals(
            listOf("https://v.douyin.com/AbC/", "https://xhslink.cn/a/xY", "https://b23.tv/ABC"),
            extractSharedLinks(shared),
        )
    }

    @Test fun preservesQueriesEscapesAndBalancedParentheses() {
        val url = "https://example.com/video(1)?sig=Ab+Cd%2B%3D&next=https%3A%2F%2Fexample.org%2Fv"
        assertEquals(listOf(url), extractSharedLinks("作品 ($url)"))
        assertEquals(
            listOf("https://www.youtube.com/watch?v=ABC&t=3", "http://example.com/path"),
            extractSharedLinks("www.youtube.com/watch?v=ABC&amp;t=3\nhttp://example.com/path."),
        )
    }

    @Test fun rejectsTextSchemesCredentialsAndNonPublicHostForms() {
        listOf(
            "", "打开看看，分享结束", "not a link", "https:///no-host", "ftp://www.example.com/a",
            "file:///sdcard/movies/a.mp4", "content://b23.tv/x", "javascript:https://example.com",
            "https://youtube.com:password@evil.example/v", "http://@example.com/",
            "http://127.0.0.1/", "http://127.1/", "http://[::1]/", "http://192.168.0.42/",
            "http://localhost/", "http://sub.localhost/", "http://router.local./",
            "http://intranet/", "https://example.com:65536/video", "https://example.com:0/",
            "mailto:user@x.com/profile", "https://example.com/%zz",
        ).forEach { assertTrue(it, extractSharedLinks(it).isEmpty()) }
    }

    @Test fun boundsInputAndResultsWithoutTruncatingAUrl() {
        assertTrue(extractSharedLinks("https://example.com/" + "x".repeat(65536)).isEmpty())
        assertEquals(
            listOf("https://youtu.be/b"),
            extractSharedLinks("https://example.com/" + "x".repeat(8192) + " https://youtu.be/b"),
        )
        val links = (1..21).map { "https://b23.tv/$it" }
        assertEquals(links.take(20), extractSharedLinks(links.joinToString(" ")))
    }

    @Test fun shareParsePreservesSignedQueriesAndBalancedParentheses() {
        val url = "https://example.com/video(1)?sig=Ab+Cd%2B%3D&next=https%3A%2F%2Fexample.org%2Fv"
        assertEquals(url, prepareParseUrl("  $url  ", isShare = true))
        assertNotEquals(url, prepareParseUrl("  $url  ", isShare = false))
    }
}
