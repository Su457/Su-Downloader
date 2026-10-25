package com.su.downloader

import com.su.downloader.platform.FlutterBridge
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import kotlinx.coroutines.launch

/** Debug-only preview until functional parity is verified. */
class FlutterPreviewActivity : FlutterActivity() {
    private var bridge: FlutterBridge? = null
    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        bridge = FlutterBridge(this, flutterEngine)
    }
    override fun cleanUpFlutterEngine(flutterEngine: FlutterEngine) {
        bridge?.dispose(); bridge = null
        super.cleanUpFlutterEngine(flutterEngine)
    }
    override fun onStop() {
        super.onStop()
        if (SuApp.queueManager.hasActiveWork) runCatching { com.su.downloader.service.DownloadService.start(this) }
        SuApp.instance.appScope.launch { SuApp.queueManager.persistNow() }
    }
}
