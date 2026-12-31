package com.su.downloader.platform

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.su.downloader.BuildConfig
import com.su.downloader.SuApp
import com.su.downloader.data.model.AppConfig
import com.su.downloader.engine.ProxyPolicy
import java.io.File
import java.io.InputStream
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject

private const val PROJECT = "https://github.com/Su457/Su-Downloader"
private const val RELEASES_API = "https://api.github.com/repos/Su457/Su-Downloader/releases?per_page=15"
private val assetHosts = setOf("github.com", "objects.githubusercontent.com", "release-assets.githubusercontent.com")

internal fun isProjectUrl(url: String): Boolean =
    (url == PROJECT || url.startsWith("$PROJECT/")) &&
        url.none { it == '\\' || it == '%' || it.isWhitespace() || it.isISOControl() } &&
        url.split('/', '?', '#').none { it == ".." || it == "." }

private fun trustedAsset(url: String): Boolean {
    val uri = runCatching { URI(url) }.getOrNull() ?: return false
    return uri.scheme == "https" && uri.host?.lowercase() in assetHosts &&
        uri.userInfo == null && (uri.port == -1 || uri.port == 443)
}

private val semver = Regex(
    """[vV]?(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)""" +
        """(?:-([a-zA-Z0-9-]+(?:\.[a-zA-Z0-9-]+)*))?(?:\+[a-zA-Z0-9-]+(?:\.[a-zA-Z0-9-]+)*)?""",
)

private fun versionParts(version: String): List<String> =
    requireNotNull(semver.matchEntire(version.trim())) { "无法识别版本号" }.groupValues

private fun compareIdentifier(a: String, b: String): Int {
    val left = a.all(Char::isDigit)
    val right = b.all(Char::isDigit)
    if (left != right) return if (left) -1 else 1
    if (left && a.length != b.length) return a.length.compareTo(b.length)
    return a.compareTo(b)
}

internal fun compareAppVersions(a: String, b: String): Int {
    val left = versionParts(a)
    val right = versionParts(b)
    for (i in 1..3) {
        val order = compareIdentifier(left[i], right[i])
        if (order != 0) return order
    }
    if (left[4].isEmpty() || right[4].isEmpty()) {
        return left[4].isEmpty().compareTo(right[4].isEmpty())
    }
    val preA = left[4].split('.')
    val preB = right[4].split('.')
    for (i in 0 until minOf(preA.size, preB.size)) {
        val order = compareIdentifier(preA[i], preB[i])
        if (order != 0) return order
    }
    return preA.size.compareTo(preB.size)
}

internal data class AppReleaseInfo(
    val version: String,
    val hasUpdate: Boolean,
    val releaseNotes: String,
    val releaseUrl: String,
    val assetName: String,
    val assetUrl: String,
    val assetSize: Long,
    val expectedSha256: String?,
    val checksumUrl: String?,
)

private val shaHex = Regex("""(?i)\b[0-9a-f]{64}\b""")
private val labelledSha = Regex("""(?i)\bSHA-?256[:：\s]+([0-9a-f]{64})\b""")
private val checksumManifests = setOf("sha256sums.txt", "sha256sums", "checksums.txt")

internal fun checksumFor(text: String, name: String, allowBare: Boolean = false): String? {
    val filename = Regex("""(?<![\w.-])${Regex.escape(name)}(?![\w.-])""")
    var hasNamedHashes = false
    for (line in text.lineSequence()) {
        val hash = shaHex.find(line) ?: continue
        if (filename.containsMatchIn(line)) return hash.value
        if (line.contains(".apk", ignoreCase = true)) hasNamedHashes = true
    }
    // Never borrow a checksum from a different APK in a multi-asset manifest.
    if (hasNamedHashes) return null
    if (allowBare && shaHex.matches(text.trim())) return text.trim()
    return labelledSha.findAll(text).singleOrNull()?.groupValues?.get(1)
}

private fun JSONArray.objects() = (0 until length()).mapNotNull { optJSONObject(it) }

private fun chooseApk(assets: List<JSONObject>, abi: String): JSONObject? {
    val apks = assets.filter { it.optString("name").endsWith(".apk", ignoreCase = true) }
    val arch = Regex("""(?i)arm64-v8a|armeabi-v7a|x86_64|x86""")
    return apks.firstOrNull { arch.find(it.optString("name"))?.value.equals(abi, ignoreCase = true) }
        ?: apks.firstOrNull { it.optString("name").contains("universal", ignoreCase = true) }
        ?: apks.firstOrNull { !arch.containsMatchIn(it.optString("name")) }
        ?: apks.singleOrNull()
}

internal fun selectAppRelease(
    releasesJson: String,
    currentVersion: String,
    channel: String,
    preferredAbi: String = "arm64-v8a",
): AppReleaseInfo? = JSONArray(releasesJson).objects().mapNotNull { release ->
    val tag = release.optString("tag_name").trim()
    val parts = semver.matchEntire(tag)?.groupValues ?: return@mapNotNull null
    if (release.optBoolean("draft")) return@mapNotNull null
    if (channel != "prerelease" && (release.optBoolean("prerelease") || parts[4].isNotEmpty())) {
        return@mapNotNull null
    }
    val assets = release.optJSONArray("assets")?.objects()?.filter {
        trustedAsset(it.optString("browser_download_url"))
    } ?: return@mapNotNull null
    val apk = chooseApk(assets, preferredAbi) ?: return@mapNotNull null
    val name = apk.getString("name")
    val notes = release.optString("body").takeUnless { release.isNull("body") }.orEmpty()
    val digest = apk.optString("digest").removePrefix("sha256:").takeIf(shaHex::matches)
        ?: checksumFor(notes, name)
    val checksum = assets.firstOrNull { it.optString("name").equals("$name.sha256", true) }
        ?: assets.firstOrNull { it.optString("name").equals(name.dropLast(4) + ".sha256", true) }
        ?: assets.firstOrNull { it.optString("name").lowercase() in checksumManifests }
        ?: assets.singleOrNull { it.optString("name").endsWith(".sha256", true) }
            ?.takeIf { assets.count { item -> item.optString("name").endsWith(".apk", true) } == 1 }
    AppReleaseInfo(
        version = tag.trimStart('v', 'V'),
        hasUpdate = compareAppVersions(tag, currentVersion) > 0,
        releaseNotes = notes,
        releaseUrl = release.optString("html_url").takeIf(::isProjectUrl) ?: "$PROJECT/releases",
        assetName = name,
        assetUrl = apk.getString("browser_download_url"),
        assetSize = apk.optLong("size").coerceAtLeast(0),
        expectedSha256 = digest,
        checksumUrl = checksum?.getString("browser_download_url"),
    )
}.maxWithOrNull { a, b -> compareAppVersions(a.version, b.version) }

internal fun verifyApkIdentity(
    apkPackageName: String?,
    apkCertDigests: Set<String>,
    installedPackageName: String,
    installedCertDigests: Set<String>,
): String? = when {
    apkPackageName.isNullOrBlank() -> "无法读取安装包应用标识，已拒绝安装"
    apkPackageName != installedPackageName -> "安装包应用标识不一致（$apkPackageName），无法直接覆盖当前版本"
    apkCertDigests.isEmpty() || apkCertDigests.any(String::isBlank) -> "无法读取安装包签名证书，已拒绝安装"
    apkCertDigests != installedCertDigests -> "安装包签名证书与当前应用不一致，已拒绝安装并删除文件"
    else -> null
}

internal fun verifySha256(actualHex: String, expectedHex: String?): Boolean =
    expectedHex == null || (shaHex.matches(expectedHex) && actualHex.equals(expectedHex, ignoreCase = true))

internal data class AppUpdateState(
    val status: String = "idle",
    val currentVersion: String = BuildConfig.VERSION_NAME,
    val latestVersion: String = "",
    val channel: String = "stable",
    val releaseNotes: String = "",
    val releaseUrl: String = "$PROJECT/releases",
    val assetName: String = "",
    val assetSize: Long = 0,
    val downloadedBytes: Long = 0,
    val progress: Int = 0,
    val downloadedPath: String? = null,
    val error: String? = null,
    val checkedAt: Long = 0,
)

private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

@Suppress("DEPRECATION")
private fun PackageInfo.signerDigests(): Set<String> {
    val signers = if (Build.VERSION.SDK_INT >= 28) signingInfo?.apkContentsSigners else signatures
    return signers.orEmpty().map { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).hex() }.toSet()
}

private class UpdateFailure(message: String) : Exception(message)

private fun InputStream.readTextLimited(limit: Int): String {
    val buffer = ByteArray(limit + 1)
    var used = 0
    while (used < buffer.size) {
        val count = read(buffer, used, buffer.size - used)
        if (count < 0) return String(buffer, 0, used, Charsets.UTF_8)
        used += count
    }
    throw UpdateFailure("更新信息过大，请前往发布页查看")
}

/** Commands run on the bridge's main dispatcher. Network and archive work run on IO. */
internal class AppUpdater(private val app: SuApp) {
    private val mutableState = MutableStateFlow(AppUpdateState())
    val state: StateFlow<AppUpdateState> = mutableState
    private val directory get() = File(app.cacheDir, "apk-updates")
    private val client by lazy {
        OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    }
    private var release: AppReleaseInfo? = null
    private var verifiedHash: String? = null
    private var download: Job? = null
    private var installing = false
    @Volatile private var activeCall: Call? = null

    fun checkForUpdate(channel: String? = null) {
        require(channel == null || channel in AppConfig.UPDATE_CHANNELS) { "无效的应用更新通道" }
        if (installing || download != null || state.value.status == "checking") return
        release = null
        verifiedHash = null
        mutableState.value = AppUpdateState(status = "checking", channel = channel ?: state.value.channel)
        app.appScope.launch(Dispatchers.Main.immediate) {
            try {
                val config = app.configStore.config.first()
                val selected = channel ?: config.updateChannel
                mutableState.value = state.value.copy(channel = selected)
                val info = withContext(Dispatchers.IO) {
                    selectAppRelease(
                        releases(config), BuildConfig.VERSION_NAME, selected,
                        Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64-v8a",
                    ) ?: throw UpdateFailure("未找到可用的 Android 安装包，请前往发布页查看")
                }
                release = info
                mutableState.value = state.value.copy(
                    status = if (info.hasUpdate) "available" else "upToDate",
                    latestVersion = info.version, releaseNotes = info.releaseNotes, releaseUrl = info.releaseUrl,
                    assetName = info.assetName, assetSize = info.assetSize, checkedAt = System.currentTimeMillis(),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(e, "检查更新失败，请检查网络和代理设置后重试")
            }
        }
    }

    private fun fail(e: Exception, fallback: String) {
        mutableState.value = state.value.copy(
            status = "error", downloadedPath = null, error = (e as? UpdateFailure)?.message ?: fallback,
        )
    }

    private suspend fun releases(config: AppConfig): String {
        val prefs = app.getSharedPreferences("app_updater", Context.MODE_PRIVATE)
        val cached = prefs.getString("json", null)
        val etag = if (cached != null) prefs.getString("etag", null) else null
        return request(config, RELEASES_API, etag) { response ->
            if (response.code == 304) return@request cached ?: throw UpdateFailure("更新缓存已失效，请重试")
            val json = requireNotNull(response.body).byteStream().readTextLimited(4 * 1024 * 1024)
            JSONArray(json) // Do not cache an invalid response under a valid ETag.
            prefs.edit().putString("json", json).putString("etag", response.header("ETag")).apply()
            json
        }
    }

    private suspend fun <T> request(
        config: AppConfig,
        initialUrl: String,
        etag: String? = null,
        consume: suspend (Response) -> T,
    ): T {
        var url = initialUrl
        repeat(6) {
            val api = url == RELEASES_API
            if (!api && !trustedAsset(url)) throw UpdateFailure("安装包下载地址不受信任")
            val request = Request.Builder().url(url)
                .header("User-Agent", "Su-Downloader-Android/${BuildConfig.VERSION_NAME}")
                .apply {
                    if (api) header("Accept", "application/vnd.github+json")
                    if (api && etag != null) header("If-None-Match", etag)
                }.build()
            val call = client.newBuilder().proxy(ProxyPolicy.javaProxy(config, url)).build().newCall(request)
            activeCall = call
            try {
                currentCoroutineContext().ensureActive()
                call.execute().use { response ->
                    when (response.code) {
                        200 -> return consume(response)
                        304 -> if (api) return consume(response) else throw UpdateFailure("安装包响应无效")
                        301, 302, 303, 307, 308 -> {
                            val next = response.header("Location")?.let { request.url.resolve(it) }
                            if (api || next == null || !trustedAsset(next.toString())) {
                                throw UpdateFailure("更新下载重定向地址不受信任")
                            }
                            url = next.toString()
                        }
                        403, 429 -> throw UpdateFailure("GitHub 接口请求频繁，请稍后重试或前往发布页查看")
                        else -> throw UpdateFailure("GitHub 请求失败（HTTP ${response.code}），请稍后重试")
                    }
                }
            } finally {
                activeCall = null
            }
        }
        throw UpdateFailure("下载重定向次数过多，请稍后重试")
    }

    fun downloadUpdate() {
        val info = release ?: return
        if (installing || download != null || state.value.status != "available") return
        val available = state.value
        mutableState.value = available.copy(status = "downloading")
        download = app.appScope.launch(Dispatchers.Main.immediate, start = CoroutineStart.LAZY) {
            try {
                val (file, hash) = withContext(Dispatchers.IO) { fetchApk(info) }
                verifiedHash = hash
                mutableState.value = state.value.copy(status = "ready", progress = 100, downloadedPath = file.absolutePath)
            } catch (e: Exception) {
                if (!isActive || e is CancellationException) mutableState.value = available
                else fail(e, "下载更新失败，请检查网络或可用存储空间后重试")
            } finally {
                download = null
            }
        }
        download?.start()
    }

    fun cancelDownload() {
        val job = download ?: return
        job.cancel()
        activeCall?.cancel()
    }

    private suspend fun fetchApk(info: AppReleaseInfo): Pair<File, String> {
        val config = app.configStore.config.first()
        val dir = directory.apply { mkdirs() }
        dir.listFiles()?.filter { it.isFile && it.extension in setOf("apk", "part") }?.forEach { it.delete() }
        val expected = info.expectedSha256 ?: info.checksumUrl?.let { url ->
            request(config, url) { response ->
                val text = requireNotNull(response.body).byteStream().readTextLimited(64 * 1024)
                checksumFor(text, info.assetName, allowBare = true)
                    ?: throw UpdateFailure("无法读取该安装包的 SHA-256 校验值，已停止下载")
            }
        }
        val part = File.createTempFile("su-", ".part", dir)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            request(config, info.assetUrl) { response ->
                val body = requireNotNull(response.body)
                val total = info.assetSize.takeIf { it > 0 } ?: body.contentLength().coerceAtLeast(0)
                val input = body.byteStream()
                var downloaded = 0L
                var lastUpdate = 0L
                part.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        digest.update(buffer, 0, count)
                        downloaded += count
                        if (total > 0 && downloaded > total) throw UpdateFailure("安装包大小不符，已停止下载")
                        val now = System.nanoTime()
                        if (now - lastUpdate >= 150_000_000L) {
                            lastUpdate = now
                            mutableState.value = state.value.copy(
                                downloadedBytes = downloaded, assetSize = total,
                                progress = if (total > 0) (downloaded * 100 / total).toInt() else 0,
                            )
                        }
                    }
                }
                if (total > 0 && downloaded != total) throw UpdateFailure("安装包下载不完整，请重试")
                mutableState.value = state.value.copy(downloadedBytes = downloaded, assetSize = downloaded)
            }
            val hash = digest.digest().hex()
            if (!verifySha256(hash, expected)) throw UpdateFailure("安装包 SHA-256 校验失败，已删除文件")
            currentCoroutineContext().ensureActive()
            verifyArchive(part)
            currentCoroutineContext().ensureActive()
            val apk = File(dir, part.nameWithoutExtension + ".apk")
            if (!part.renameTo(apk)) throw UpdateFailure("无法保存安装包，请重试")
            return apk to hash
        } finally {
            part.delete()
        }
    }

    @Suppress("DEPRECATION")
    private fun verifyArchive(file: File) {
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES
            else PackageManager.GET_SIGNATURES
        val manager = app.packageManager
        val archive = manager.getPackageArchiveInfo(file.absolutePath, flags)
        val installed = manager.getPackageInfo(app.packageName, flags)
        verifyApkIdentity(
            archive?.packageName, archive?.signerDigests().orEmpty(), app.packageName, installed.signerDigests(),
        )?.let { throw UpdateFailure(it) }
    }

    suspend fun installUpdate(activity: Activity): String {
        val path = state.value.downloadedPath
        check(!installing && state.value.status == "ready" && path != null) { "请等待安装包校验完成" }
        installing = true
        try {
            val apk = File(path)
            try {
                withContext(Dispatchers.IO) {
                    if (!apk.isFile) throw UpdateFailure("安装包已丢失，请重新下载")
                    val digest = MessageDigest.getInstance("SHA-256")
                    apk.inputStream().use { input ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            digest.update(buffer, 0, count)
                        }
                    }
                    if (digest.digest().hex() != verifiedHash) throw UpdateFailure("安装包已被修改，已删除文件")
                    verifyArchive(apk)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                apk.delete()
                fail(e, "安装包校验失败，请重新下载")
                return "error"
            }
            if (Build.VERSION.SDK_INT >= 26 && !activity.packageManager.canRequestPackageInstalls()) {
                activity.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.fromParts("package", activity.packageName, null)))
                return "needs_permission"
            }
            val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", apk)
            activity.startActivity(Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
            return "launched"
        } finally {
            installing = false
        }
    }
}
