package moe.antimony.hoshi.webviewupgrade

import android.app.Activity
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.DialogInterface.BUTTON_NEGATIVE
import android.content.DialogInterface.BUTTON_POSITIVE
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import androidx.core.net.toUri
import android.os.Process
import android.text.SpannableString
import android.text.Spanned
import android.text.format.Formatter
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.util.Log
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import java.io.IOException
import kotlin.concurrent.thread

private const val TAG = "HoshiWebViewUpgrade"

private val WEBVIEW_DOWNLOAD_LINKS = listOf(
    "APKMirror" to "https://www.apkmirror.com/apk/google-inc/android-system-webview/",
    "Uptodown" to "https://android-system-webview.en.uptodown.com/android",
)

/**
 * Schedules a one-shot AppCompat dialog on the first resumed root Activity when
 * the device WebView is outdated and no upgraded provider is available yet.
 */
internal class OutdatedWebViewNotice(
    private val store: WebViewStore,
    private val download: WebViewDownload?,
) {
    fun schedule(app: Application) {
        app.registerActivityLifecycleCallbacks(object : ActivityCallbacks {
            private var shown = false

            override fun onActivityResumed(activity: Activity) {
                if (shown) return
                if (activity.isFinishing || activity.isDestroyed || !activity.isTaskRoot) return
                shown = true
                app.unregisterActivityLifecycleCallbacks(this)
                if (download == null) {
                    val message = activity.getString(R.string.hoshi_webview_upgrade_outdated_message)
                    showDialog(activity, withLinks(activity, message), null)
                } else {
                    offer(activity, download)
                }
            }
        })
    }

    private fun offer(activity: Activity, download: WebViewDownload) {
        val size = formatSize(activity, download.size)
        val dialog = showDialog(
            activity,
            activity.getString(R.string.hoshi_webview_upgrade_offer_message, download.version, size),
            activity.getString(R.string.hoshi_webview_upgrade_download_button),
        )
        dialog.getButton(BUTTON_POSITIVE)?.setOnClickListener { start(activity, dialog, download) }
    }

    private fun start(activity: Activity, dialog: AlertDialog, download: WebViewDownload) {
        val text = dialog.findViewById<TextView>(android.R.id.message) ?: return
        val button = dialog.getButton(BUTTON_POSITIVE)
        fun show(percent: Int) {
            text.text = activity.getString(R.string.hoshi_webview_upgrade_progress_message, percent)
        }
        show(0)
        button?.visibility = View.GONE
        dialog.setCanceledOnTouchOutside(false)
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        thread(name = "hoshi-webview-download") {
            try {
                val done = store.fetch(
                    download,
                    progress = { percent -> activity.runOnUiThread { show(percent) } },
                    cancelled = { !dialog.isShowing },
                )
                if (done) {
                    activity.runOnUiThread {
                        if (dialog.isShowing) restart(activity)
                    }
                }
            } catch (e: IOException) {
                Log.w(TAG, "WebView download failed", e)
                activity.runOnUiThread {
                    text.text = if (e is NoSpaceException) {
                        val missing = formatSize(activity, e.missing)
                        activity.getString(R.string.hoshi_webview_upgrade_no_space_message, missing)
                    } else {
                        withLinks(activity, activity.getString(R.string.hoshi_webview_upgrade_failed_message))
                    }
                    button?.setText(R.string.hoshi_webview_upgrade_retry_button)
                    button?.visibility = View.VISIBLE
                    dialog.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }
        }
    }

    private fun formatSize(context: Context, bytes: Long): String =
        Formatter.formatShortFileSize(context, bytes).replace(' ', '\u00A0')

    private fun restart(activity: Activity) {
        val intent = Intent.makeRestartActivityTask(activity.componentName)
        activity.startActivity(intent)
        Process.killProcess(Process.myPid())
    }

    private fun withLinks(activity: Activity, message: String): SpannableString {
        val download = activity.getString(
            R.string.hoshi_webview_upgrade_download_message,
            WEBVIEW_DOWNLOAD_LINKS[0].first,
            WEBVIEW_DOWNLOAD_LINKS[1].first,
        )
        val text = SpannableString("$message\n\n$download")
        for ((label, url) in WEBVIEW_DOWNLOAD_LINKS) {
            val start = text.indexOf(label, message.length)
            if (start < 0) continue
            text.setSpan(
                object : ClickableSpan() {
                    override fun onClick(widget: View) = openLink(activity, url)
                },
                start,
                start + label.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }
        return text
    }

    private fun openLink(activity: Activity, url: String) {
        try {
            activity.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
        } catch (e: ActivityNotFoundException) {
            Log.w(TAG, "Cannot open $url", e)
            val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText("webview-download-url", url))
            Toast.makeText(activity, R.string.hoshi_webview_upgrade_no_browser_toast, Toast.LENGTH_LONG).show()
        } catch (t: Throwable) {
            Log.w(TAG, "Cannot open $url", t)
        }
    }

    private fun showDialog(activity: Activity, text: CharSequence, action: String?): AlertDialog {
        val density = activity.resources.displayMetrics.density.coerceAtLeast(1f)
        val dialog = AlertDialog.Builder(activity)
            .setTitle(R.string.hoshi_webview_upgrade_title)
            .setMessage(text)
            .apply {
                if (action == null) {
                    setPositiveButton(android.R.string.ok, null)
                } else {
                    setPositiveButton(action, null)
                    setNegativeButton(android.R.string.cancel, null)
                }
            }
            .create()
        dialog.window?.setDimAmount(0f)
        dialog.window?.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        dialog.show()
        val panel = GradientDrawable().apply {
            setColor(Color.WHITE)
            cornerRadius = 16f * density
            setStroke((1.5f * density).toInt().coerceAtLeast(1), Color.BLACK)
        }
        dialog.window?.setBackgroundDrawable(panel)
        dialog.window?.setElevation(0f)
        dialog.findViewById<TextView>(android.R.id.message)?.apply {
            setTextColor(Color.BLACK)
            movementMethod = LinkMovementMethod.getInstance()
        }
        dialog.getButton(BUTTON_POSITIVE)?.setTextColor(Color.BLACK)
        dialog.getButton(BUTTON_NEGATIVE)?.setTextColor(Color.BLACK)
        return dialog
    }
}

internal interface ActivityCallbacks : Application.ActivityLifecycleCallbacks {
    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
