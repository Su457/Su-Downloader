package com.su.downloader

import android.content.Intent
import android.os.Bundle
import androidx.core.view.WindowCompat
import com.su.downloader.platform.FlutterBridge
import com.su.downloader.platform.ShareSession
import com.su.downloader.platform.extractSharedLinks
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.android.FlutterActivityLaunchConfigs.BackgroundMode
import io.flutter.embedding.engine.FlutterEngine

/** Each share owns its Flutter route. Finishing it must not close or navigate MainActivity. */
class ShareActivity : FlutterActivity() {
    private lateinit var session: ShareSession
    private var bridge: FlutterBridge? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        session = lastNonConfigurationInstance as? ShareSession ?: ShareSession(
            applicationContext,
            extractSharedLinks(sharedText(intent)),
            savedInstanceState?.getBoolean(ACCEPTED) == true,
        )
        // An external sender must not be able to select a cached engine, route or Dart VM flags.
        intent = Intent(this, ShareActivity::class.java)
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (session.accepted) finish()
    }

    override fun getBackgroundMode() = BackgroundMode.transparent
    override fun getInitialRoute() = "/share"
    override fun shouldHandleDeeplinking() = false

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        bridge = FlutterBridge(this, flutterEngine, session)
    }

    override fun cleanUpFlutterEngine(flutterEngine: FlutterEngine) {
        bridge?.dispose()
        bridge = null
        super.cleanUpFlutterEngine(flutterEngine)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (bridge?.onStoragePermissionResult(requestCode, grantResults) == true) return
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
    }

    override fun onNewIntent(intent: Intent) {
        // A sender can specify SINGLE_TOP. Never overwrite the preview underneath.
        val text = sharedText(intent)
        if (text.isNotEmpty()) startActivity(
            Intent(this, ShareActivity::class.java).apply {
                action = Intent.ACTION_SEND
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
            },
        )
    }

    override fun onRetainNonConfigurationInstance(): Any = session

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(ACCEPTED, session.accepted)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        if (!isChangingConfigurations) session.close()
        super.onDestroy()
    }

    private companion object {
        const val ACCEPTED = "su.share.accepted"

        fun sharedText(source: Intent): String {
            if (source.action != Intent.ACTION_SEND ||
                !source.type?.substringBefore(';').equals("text/plain", ignoreCase = true)) return ""
            return runCatching {
                val text = source.getCharSequenceExtra(Intent.EXTRA_TEXT)
                    ?: source.clipData?.takeIf { it.itemCount == 1 }?.getItemAt(0)?.text
                text?.takeIf { it.length <= 65536 }?.toString().orEmpty()
            }.getOrDefault("")
        }
    }
}
