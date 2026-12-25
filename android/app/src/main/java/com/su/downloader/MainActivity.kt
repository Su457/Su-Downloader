package com.su.downloader

import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
import androidx.core.view.WindowCompat
import com.su.downloader.engine.WebViewWarmUp
import com.su.downloader.platform.FlutterBridge
import com.su.downloader.platform.LaunchTheme
import com.su.downloader.service.DownloadService
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.embedding.engine.FlutterEngineGroup
import kotlinx.coroutines.launch

class MainActivity : FlutterActivity() {
    private var bridge: FlutterBridge? = null
    private val webViewWarmUp = WebViewWarmUp()

    override fun provideFlutterEngine(context: Context): FlutterEngine =
        SuApp.instance.flutterEngineGroup.createAndRunEngine(
            FlutterEngineGroup.Options(context).setInitialRoute(initialRoute),
        )

    override fun shouldDestroyEngineWithHost() = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        LaunchTheme.applyWindow(this)
        WindowCompat.setDecorFitsSystemWindows(window, false)
    }
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        if (bridge?.onDocumentResult(requestCode, resultCode, data) == true) return
        super.onActivityResult(requestCode, resultCode, data)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (bridge?.onStoragePermissionResult(requestCode, grantResults) == true) return
        if (bridge?.onNotificationPermissionResult(requestCode, grantResults) == true) return
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
    }

    override fun onFlutterUiDisplayed() {
        super.onFlutterUiDisplayed()
        lifecycle.addObserver(webViewWarmUp)
    }
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        LaunchTheme.applyWindow(this)
    }
    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        bridge = FlutterBridge(this, flutterEngine)
    }
    override fun cleanUpFlutterEngine(flutterEngine: FlutterEngine) {
        bridge?.dispose()
        bridge = null
        super.cleanUpFlutterEngine(flutterEngine)
    }
    override fun onResume() {
        super.onResume()
        SuApp.queueManager.onAppResumed()
    }
    override fun onStop() {
        super.onStop()
        // Preserve the native foreground lifecycle and pending-task persistence.
        if (SuApp.queueManager.hasActiveWork) runCatching { DownloadService.start(this) }
        SuApp.instance.appScope.launch { SuApp.queueManager.persistNow() }
    }
}
