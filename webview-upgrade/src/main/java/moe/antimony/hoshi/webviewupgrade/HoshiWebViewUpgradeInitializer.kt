package moe.antimony.hoshi.webviewupgrade

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.content.pm.PackageInfo
import android.os.Build
import android.os.Process
import android.util.Log
import android.webkit.WebView
import androidx.startup.Initializer
import com.norman.webviewup.lib.WebViewReplace
import com.norman.webviewup.lib.WebViewReplaceException
import java.io.File

/**
 * Bootstraps an in-process Chromium WebView provider swap on devices whose
 * system WebView is outdated (such as unrooted Android 11 e-ink devices like
 * Supernote Nomad).
 *
 * Runs via androidx.startup during ContentProvider initialization — strictly
 * before HoshiApplication.onCreate() and before any WebView is instantiated.
 *
 * Supports both:
 * 1. A per-app downloaded Chromium WebView stored in `noBackupFilesDir/webview/<version>/`
 *    (matching Readest's mechanism with crash-loop rollback protection).
 * 2. A sideloaded monolithic standalone WebView APK (`com.google.android.webview`
 *    or its `.beta` / `.dev` / `.canary` channels).
 *
 * All failure paths degrade safely back to the system WebView without crashing startup.
 */
class HoshiWebViewUpgradeInitializer : Initializer<Unit> {

    override fun create(context: Context) {
        if (!isMainProcess(context)) return
        try {
            maybeUpgradeWebView(context)
        } catch (t: Throwable) {
            Log.w(TAG, "WebView upgrade skipped due to unexpected error", t)
        }
    }

    override fun dependencies(): List<Class<out Initializer<*>>> = emptyList()

    private fun maybeUpgradeWebView(context: Context) {
        Log.i(
            TAG,
            "Device: manufacturer=${Build.MANUFACTURER} model=${Build.MODEL} " +
                "sdk=${Build.VERSION.SDK_INT} abis=${Build.SUPPORTED_ABIS.joinToString(",")}",
        )
        Log.i(
            TAG,
            "Config: minUpgradeMajor=${HoshiWebViewUpgradeConfig.MIN_UPGRADE_MAJOR} " +
                "minSupportedMajor=${HoshiWebViewUpgradeConfig.MIN_SUPPORTED_MAJOR}",
        )

        val systemPkg = try {
            WebView.getCurrentWebViewPackage()
        } catch (t: Throwable) {
            Log.w(TAG, "getCurrentWebViewPackage failed", t)
            null
        }
        if (systemPkg != null) {
            Log.i(
                TAG,
                "System WebView: package=${systemPkg.packageName} " +
                    "versionName=${systemPkg.versionName} " +
                    "versionCode=${versionCodeCompat(systemPkg)}",
            )
        } else {
            Log.w(TAG, "System WebView: NONE / could not query")
        }

        for (pkg in PROBED_PACKAGES) {
            describeInstalled(context, pkg)
        }

        val systemMajor = majorOf(systemPkg?.versionName)
        val androidWebViewMajor = installedPackageMajor(context, ANDROID_WEBVIEW_PKG)
        val upgradeCandidates = UPGRADE_CANDIDATES.map { pkg ->
            pkg to installedPackageMajor(context, pkg)
        }

        val store = WebViewStore(File(context.noBackupFilesDir, "webview"))
        val otherMajor = if (systemMajor >= HoshiWebViewUpgradeConfig.MIN_UPGRADE_MAJOR) {
            systemMajor
        } else {
            maxOf(systemMajor, upgradeCandidates.maxOf { (_, major) -> major })
        }
        if (maybeUseDownloaded(context, store, otherMajor)) {
            logActiveWebView("downloaded")
            return
        }

        val upgradedSuccessfully = maybeRunUpgrade(context, systemMajor, upgradeCandidates)
        if (upgradedSuccessfully) {
            logActiveWebView("installed")
        }

        if (!upgradedSuccessfully &&
            systemMajor < HoshiWebViewUpgradeConfig.MIN_SUPPORTED_MAJOR &&
            androidWebViewMajor < HoshiWebViewUpgradeConfig.MIN_SUPPORTED_MAJOR &&
            upgradeCandidates.all { (_, major) -> major < HoshiWebViewUpgradeConfig.MIN_SUPPORTED_MAJOR }
        ) {
            val download = pickDownload(store)
            Log.w(TAG, "Scheduling outdated-WebView notice, download=${download?.version}")
            val app = context.applicationContext as? Application
            if (app != null) {
                OutdatedWebViewNotice(store, download).schedule(app)
            }
        } else {
            store.clear()
        }
    }

    private fun maybeUseDownloaded(
        context: Context,
        store: WebViewStore,
        otherMajor: Int,
    ): Boolean {
        val dir = store.newest()?.takeIf {
            HoshiWebViewUpgradeConfig.DOWNLOADS.isNotEmpty() && majorOf(it.name) > otherMajor
        }
        store.keepOnly(dir)
        if (dir == null) return false
        if (!store.beginStart(dir)) {
            Log.e(TAG, "Downloaded WebView ${dir.name} failed to start twice; removed")
            return false
        }
        try {
            WebViewReplace.replace(context, "$dir/base.apk", "$dir/lib")
        } catch (e: WebViewReplaceException) {
            Log.e(TAG, "Could not use downloaded WebView ${dir.name}; removed", e)
            store.reject(dir)
            return false
        }
        store.endStart()
        Log.i(
            TAG,
            "Using downloaded WebView package=${WebViewReplace.getReplaceWebViewPackageName()} " +
                "version=${WebViewReplace.getReplaceWebViewVersion()}",
        )
        val app = context.applicationContext as? Application
        if (app != null) {
            StartWatch(store, dir, pickDownload(store)).register(app)
        }
        return true
    }

    private fun maybeRunUpgrade(
        context: Context,
        systemMajor: Int,
        candidates: List<Pair<String, Int>>,
    ): Boolean {
        if (systemMajor < 0) {
            Log.i(TAG, "Could not determine system WebView major version; leaving as-is")
            return false
        }
        if (systemMajor >= HoshiWebViewUpgradeConfig.MIN_UPGRADE_MAJOR) {
            Log.i(
                TAG,
                "System WebView major=$systemMajor >= ${HoshiWebViewUpgradeConfig.MIN_UPGRADE_MAJOR}; " +
                    "no upgrade needed",
            )
            return true
        }
        val viable = candidates.firstOrNull { (_, major) ->
            major >= HoshiWebViewUpgradeConfig.MIN_UPGRADE_MAJOR
        }
        if (viable == null) {
            val summary = candidates.joinToString { (pkg, major) -> "$pkg=$major" }
            Log.w(
                TAG,
                "System WebView major=$systemMajor < ${HoshiWebViewUpgradeConfig.MIN_UPGRADE_MAJOR}, " +
                    "and no sideloaded WebView candidate is viable ($summary).",
            )
            return false
        }
        val (pkg, major) = viable
        Log.i(TAG, "Upgrading WebView: system major=$systemMajor -> $pkg major=$major")
        return try {
            WebViewReplace.replace(context, context.packageManager.getPackageInfo(pkg, 0))
            Log.i(
                TAG,
                "WebView upgraded to ${WebViewReplace.getReplaceWebViewPackageName()} " +
                    "${WebViewReplace.getReplaceWebViewVersion()}",
            )
            true
        } catch (e: WebViewReplaceException) {
            Log.w(TAG, "WebView upgrade to $pkg failed; falling back to system WebView", e)
            false
        }
    }

    private fun logActiveWebView(source: String) {
        val current = try {
            WebView.getCurrentWebViewPackage()
        } catch (_: Throwable) {
            null
        }
        Log.i(
            TAG,
            "Active WebView ($source): package=${current?.packageName} versionName=${current?.versionName}",
        )
    }

    private fun pickDownload(store: WebViewStore): WebViewDownload? {
        val abis = if (Process.is64Bit()) Build.SUPPORTED_64_BIT_ABIS else Build.SUPPORTED_32_BIT_ABIS
        val primaryAbi = abis.firstOrNull() ?: return null
        return store.pick(HoshiWebViewUpgradeConfig.DOWNLOADS, primaryAbi, Build.VERSION.SDK_INT)
    }

    private fun describeInstalled(context: Context, pkg: String) {
        val info = try {
            context.packageManager.getPackageInfo(pkg, 0)
        } catch (_: Throwable) {
            null
        }
        if (info == null) {
            Log.i(TAG, "Candidate $pkg: NOT installed (or hidden by package visibility)")
            return
        }
        val major = majorOf(info.versionName)
        val sourceDir = info.applicationInfo?.sourceDir
        Log.i(
            TAG,
            "Candidate $pkg: installed versionName=${info.versionName} major=$major sourceDir=$sourceDir",
        )
    }

    private fun installedPackageMajor(context: Context, pkg: String): Int = try {
        majorOf(context.packageManager.getPackageInfo(pkg, 0).versionName)
    } catch (_: Throwable) {
        -1
    }

    @Suppress("DEPRECATION")
    private fun versionCodeCompat(info: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode
        else info.versionCode.toLong()

    private fun isMainProcess(context: Context): Boolean {
        val expected = context.packageName
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return expected == Application.getProcessName()
        }
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return true
        val pid = Process.myPid()
        val processes = am.runningAppProcesses ?: return true
        return processes.firstOrNull { it.pid == pid }?.processName == expected
    }

    companion object {
        private const val TAG = "HoshiWebViewUpgrade"
        private const val GOOGLE_WEBVIEW_PKG = "com.google.android.webview"
        private const val GOOGLE_WEBVIEW_BETA_PKG = "com.google.android.webview.beta"
        private const val GOOGLE_WEBVIEW_DEV_PKG = "com.google.android.webview.dev"
        private const val GOOGLE_WEBVIEW_CANARY_PKG = "com.google.android.webview.canary"
        private const val ANDROID_WEBVIEW_PKG = "com.android.webview"

        private val UPGRADE_CANDIDATES = listOf(
            GOOGLE_WEBVIEW_PKG,
            GOOGLE_WEBVIEW_BETA_PKG,
            GOOGLE_WEBVIEW_DEV_PKG,
            GOOGLE_WEBVIEW_CANARY_PKG,
        )

        private val PROBED_PACKAGES = listOf(
            GOOGLE_WEBVIEW_PKG,
            GOOGLE_WEBVIEW_BETA_PKG,
            GOOGLE_WEBVIEW_DEV_PKG,
            GOOGLE_WEBVIEW_CANARY_PKG,
            ANDROID_WEBVIEW_PKG,
            "com.android.chrome",
            "com.huawei.webview",
        )
    }
}
