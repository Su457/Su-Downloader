package com.su.downloader.data.model

import org.junit.Assert.assertEquals
import org.junit.Test

class SiteDirectoriesTest {

    @Test
    fun `xiaohongshu uses dedicated directory for extractor and share urls`() {
        assertEquals("小红书", SiteDirectories.forSite("Xiaohongshu"))
        assertEquals(
            "小红书",
            SiteDirectories.forUrl("https://www.xiaohongshu.com/explore/example"),
        )
        assertEquals("小红书", SiteDirectories.forUrl("https://xhslink.com/a/example"))
    }
}
