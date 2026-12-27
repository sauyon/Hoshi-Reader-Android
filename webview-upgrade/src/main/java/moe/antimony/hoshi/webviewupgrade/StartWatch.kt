package moe.antimony.hoshi.webviewupgrade

import android.app.Activity
import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import java.io.File
import java.io.IOException
import kotlin.concurrent.thread

/**
 * Watches a start on the downloaded WebView in [dir]. Once a WebView page process
 * answers JS evaluation, marks the start successful and optionally stages any newer
 * configured WebView on an unmetered network for the next launch.
 */
internal class StartWatch(
    private val store: WebViewStore,
    private val dir: File,
    private val download: WebViewDownload?,
) : ActivityCallbacks {
    private val handler = Handler(Looper.getMainLooper())

    fun register(app: Application) = app.registerActivityLifecycleCallbacks(this)

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
        store.beginStart(dir)
    }

    override fun onActivityResumed(activity: Activity) {
        store.beginStart(dir)
        check(activity)
    }

    override fun onActivityPaused(activity: Activity) {
        handler.removeCallbacksAndMessages(null)
        store.endStart()
    }

    override fun onActivityDestroyed(activity: Activity) = store.endStart()

    private fun check(activity: Activity) {
        handler.postDelayed({
            if (activity.isFinishing || activity.isDestroyed) return@postDelayed
            val webView = findWebView(activity.window.decorView)
            if (webView != null) {
                webView.evaluateJavascript("1") { worked(activity) }
            }
            check(activity)
        }, 2_000)
    }

    private fun worked(activity: Activity) {
        handler.removeCallbacksAndMessages(null)
        activity.application.unregisterActivityLifecycleCallbacks(this)
        store.startWorked()
        fetchNewer(activity)
    }

    private fun fetchNewer(context: Context) {
        val newer = download?.takeIf { VERSION_ORDER.compare(it.version, dir.name) > 0 } ?: return
        val network = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return
        if (network.isActiveNetworkMetered) return
        thread(name = "hoshi-webview-download") {
            try {
                store.fetch(newer, {})
                Log.i(TAG, "Downloaded WebView ${newer.version} for the next start")
            } catch (e: IOException) {
                Log.w(TAG, "Could not download WebView ${newer.version}", e)
            }
        }
    }

    private fun findWebView(view: View): WebView? = when (view) {
        is WebView -> view
        is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { findWebView(view.getChildAt(it)) }
        else -> null
    }

    private companion object {
        const val TAG = "HoshiWebViewUpgrade"
    }
}
