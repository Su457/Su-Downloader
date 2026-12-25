package com.su.downloader

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.core.view.WindowCompat
import androidx.fragment.app.FragmentActivity
import com.su.downloader.platform.FlutterBridge
import com.su.downloader.platform.ShareSession
import com.su.downloader.platform.extractSharedLinks
import com.su.downloader.platform.shouldAutoDownloadShare
import io.flutter.embedding.android.FlutterEngineConfigurator
import io.flutter.embedding.android.FlutterEngineProvider
import io.flutter.embedding.android.FlutterFragment
import io.flutter.embedding.android.RenderMode
import io.flutter.embedding.android.TransparencyMode
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.embedding.engine.FlutterEngineGroup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** FlutterActivity eagerly attaches an engine in super.onCreate. Mount Flutter only for a sheet. */
class ShareActivity : FragmentActivity(), FlutterEngineProvider, FlutterEngineConfigurator {
    private lateinit var session: ShareSession
    private var bridge: FlutterBridge? = null
    private var routing: Job? = null
    private val sheet get() = supportFragmentManager.findFragmentByTag(ROUTE) as? FlutterFragment

    override fun onCreate(savedInstanceState: Bundle?) {
        session = lastCustomNonConfigurationInstance as? ShareSession ?: ShareSession(
            applicationContext,
            extractSharedLinks(sharedText(intent)),
            savedInstanceState?.getBoolean(ACCEPTED) == true,
        )
        // An external sender must not be able to select a cached engine, route or Dart VM flags.
        intent = Intent(this, ShareActivity::class.java)
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        when {
            session.accepted -> finish()
            sheet != null -> return // Restored by FragmentManager.
            session.urls.size != 1 -> showSheet()
            else -> routeShare()
        }
    }

    private fun routeShare() {
        routing = SuApp.instance.appScope.launch(Dispatchers.Main.immediate) {
            // DataStore reads asynchronously, including on a cold share launch.
            val config = try {
                SuApp.configStore.config.first()
            } catch (e: java.io.IOException) {
                null
            }
            if (isFinishing || isDestroyed || supportFragmentManager.isStateSaved) return@launch
            if (config != null && shouldAutoDownloadShare(
                    config, session.urls, session.accepted, Build.VERSION.SDK_INT,
                    checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED,
                )
            ) {
                val accepted = try {
                    session.download(session.urls.single())
                } catch (_: Exception) {
                    false // Service start denied. Keep the share available for manual retry.
                }
                if (accepted) {
                    Toast.makeText(applicationContext, "已加入 Su Downloader 后台下载", Toast.LENGTH_SHORT).show()
                    finish()
                    return@launch
                }
            }
            showSheet()
        }
    }

    private fun showSheet() {
        // withNewEngine sets shouldDestroyEngineWithHost to true even for a provided engine.
        val fragment = FlutterFragment.withNewEngine()
            .initialRoute(ROUTE)
            .handleDeeplinking(false)
            .renderMode(RenderMode.texture)
            .transparencyMode(TransparencyMode.transparent)
            .shouldAutomaticallyHandleOnBackPressed(true)
            .build<FlutterFragment>()
        supportFragmentManager.beginTransaction().add(android.R.id.content, fragment, ROUTE).commitNow()
    }

    override fun provideFlutterEngine(context: Context): FlutterEngine =
        SuApp.instance.flutterEngineGroup.createAndRunEngine(
            FlutterEngineGroup.Options(context).setInitialRoute(ROUTE),
        )

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        bridge = FlutterBridge(this, flutterEngine, session)
    }

    override fun cleanUpFlutterEngine(flutterEngine: FlutterEngine) {
        bridge?.dispose()
        bridge = null
    }

    override fun onPostResume() {
        super.onPostResume()
        if (!isFinishing && sheet == null && routing?.isCompleted == true) routeShare()
        sheet?.onPostResume()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        sheet?.onUserLeaveHint()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (bridge?.onStoragePermissionResult(requestCode, grantResults) == true) return
        if (bridge?.onNotificationPermissionResult(requestCode, grantResults) == true) return
        sheet?.onRequestPermissionsResult(requestCode, permissions, grantResults)
    }

    override fun onNewIntent(intent: Intent) {
        // A sender can specify SINGLE_TOP. Never overwrite the preview underneath.
        super.onNewIntent(Intent(this, ShareActivity::class.java))
        val text = sharedText(intent)
        if (text.isNotEmpty()) startActivity(
            Intent(this, ShareActivity::class.java).apply {
                action = Intent.ACTION_SEND
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
            },
        )
    }

    override fun onRetainCustomNonConfigurationInstance(): Any = session

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(ACCEPTED, session.accepted)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        routing?.cancel()
        if (!isChangingConfigurations) session.close()
        super.onDestroy()
    }

    private companion object {
        const val ROUTE = "/share"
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
