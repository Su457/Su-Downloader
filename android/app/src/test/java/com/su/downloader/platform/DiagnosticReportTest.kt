package com.su.downloader.platform

import com.su.downloader.data.CookieStore
import com.su.downloader.data.model.AppConfig
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticReportTest {
    @Test
    fun onlyCountsProtocolAndFailureCategoriesLeaveTheDevice() {
        val proxy = "user:pass@1.2.3.4:7890"
        DiagnosticReport.recordParseFailure(
            "timeout https://hidden.example/private/path?token=access123&sig=signed456\n" +
                "Cookie: sessionid=abcdef; tracking=tracking-value",
        )
        DiagnosticReport.recordTaskFailure("proxy error socks5://$proxy /home/alice/Downloads/video.mp4")
        val config = AppConfig(
            proxyEnabled = true, proxyType = "socks5", proxyUrl = proxy,
            customTreeUri = "content://hidden.example/alice", ytDlpArgs = "--password abcdef",
        )
        val sites = listOf("valid", "expiring", "expired", "unverified").map {
            CookieStore.SiteStatus("hidden.example", "hidden.example", it)
        }
        val report = DiagnosticReport.summary(config, sites)
        assertTrue(report.contains("enabled=true protocol=socks5"))
        assertTrue(report.contains("valid=1 expiring=1 expired=1"))
        assertTrue(report.contains("parse/network"))
        assertTrue(report.contains("task/proxy"))
        for (secret in listOf(
            "http", "hidden.example", "/private/path", "token", "access123", "sig=", "signed456",
            "Cookie:", "sessionid", "abcdef", "tracking", "user", "pass", "1.2.3.4", "7890",
            "alice", "video.mp4", "unverified",
        )) assertFalse(secret, report.contains(secret, ignoreCase = true))
        assertFalse(DiagnosticReport.summary(config.copy(proxyType = proxy), null).contains(proxy))
    }
}
