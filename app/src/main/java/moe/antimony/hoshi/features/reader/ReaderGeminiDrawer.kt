package moe.antimony.hoshi.features.reader

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import java.util.Locale
import moe.antimony.hoshi.R
import moe.antimony.hoshi.ui.theme.LocalHoshiEInkMode
import moe.antimony.hoshi.ui.theme.hoshiSurfaces

/**
 * Retains a single in-app Chromium WebView pointed at `https://gemini.google.com/app`
 * for the duration of a reader session so follow-up questions survive drawer hide/show
 * without reloading Gemini.
 */
internal class ReaderGeminiWebViewController {
    private var webView: WebView? = null
    private var loadedInitialUrl = false
    private var pendingAutoInsertPrompt: String? = null
    private var pendingAutoInsertAttempts = 0
    private var autoInsertRunnable: Runnable? = null

    var isLoading by mutableStateOf(false)
        private set
    var currentHost by mutableStateOf<String?>(null)
        private set
    var statusMessage by mutableStateOf<String?>(null)
        private set
    var latestPrompt by mutableStateOf<String?>(null)
        private set
    var eInkMode: Boolean = false

    val isOnSignInPage: Boolean
        get() = currentHost?.let { host ->
            host.equals("accounts.google.com", ignoreCase = true) ||
                host.endsWith(".accounts.google.com", ignoreCase = true)
        } == true

    @SuppressLint("SetJavaScriptEnabled")
    fun obtainWebView(context: Context): WebView {
        webView?.let { existing ->
            (existing.parent as? ViewGroup)?.removeView(existing)
            return existing
        }

        val created = WebView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            isFocusable = true
            isFocusableInTouchMode = true
            setBackgroundColor(android.graphics.Color.WHITE)

            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                @Suppress("DEPRECATION")
                databaseEnabled = true
                setSupportMultipleWindows(false)
                javaScriptCanOpenWindowsAutomatically = true
                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                loadWithOverviewMode = true
                useWideViewPort = true
                val sanitizedUa = GeminiWebViewUserAgent.sanitize(userAgentString)
                userAgentString = sanitizedUa
                Log.i(TAG, "Initialized Gemini WebView User-Agent=$sanitizedUa")
            }

            val cookieManager = CookieManager.getInstance()
            cookieManager.setAcceptCookie(true)
            cookieManager.setAcceptThirdPartyCookies(this, true)

            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest,
                ): Boolean {
                    val uri = request.url ?: return false
                    return handleNavigationUri(view, uri)
                }

                @Deprecated("Deprecated in Java")
                override fun shouldOverrideUrlLoading(view: WebView, url: String?): Boolean {
                    val uri = url?.toUri() ?: return false
                    return handleNavigationUri(view, uri)
                }

                override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                    isLoading = true
                    currentHost = url?.let { runCatching { it.toUri().host }.getOrNull() }
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    isLoading = false
                    currentHost = url?.let { runCatching { it.toUri().host }.getOrNull() }
                    runCatching { CookieManager.getInstance().flush() }
                    if (eInkMode && currentHost.equals(GeminiComposerInjector.GEMINI_HOST, ignoreCase = true)) {
                        view.evaluateJavascript(GeminiComposerInjector.buildEInkMotionReductionScript(), null)
                    }
                    if (pendingAutoInsertPrompt != null &&
                        currentHost.equals(GeminiComposerInjector.GEMINI_HOST, ignoreCase = true)
                    ) {
                        scheduleAutoInsert(view)
                    }
                }
            }
        }

        webView = created
        if (!loadedInitialUrl) {
            loadedInitialUrl = true
            created.loadUrl(GeminiComposerInjector.GEMINI_APP_URL)
        }
        return created
    }

    fun preparePrompt(context: Context, prompt: String) {
        val trimmed = prompt.trim()
        if (trimmed.isEmpty()) return
        latestPrompt = trimmed
        copyToClipboard(context, trimmed)
        pendingAutoInsertPrompt = trimmed
        pendingAutoInsertAttempts = 0
        statusMessage = context.getString(R.string.reader_gemini_prompt_copied)

        val view = webView ?: return
        if (currentHost.equals(GeminiComposerInjector.GEMINI_HOST, ignoreCase = true)) {
            scheduleAutoInsert(view)
        }
    }

    fun insertLatestPrompt(context: Context) {
        val prompt = latestPrompt?.takeIf { it.isNotBlank() } ?: return
        copyToClipboard(context, prompt)
        val view = webView
        if (view == null || !currentHost.equals(GeminiComposerInjector.GEMINI_HOST, ignoreCase = true)) {
            pendingAutoInsertPrompt = prompt
            pendingAutoInsertAttempts = 0
            val msg = context.getString(R.string.reader_gemini_prompt_copy_fallback)
            statusMessage = msg
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            return
        }
        view.evaluateJavascript(GeminiComposerInjector.buildInsertPromptScript(prompt)) { rawResult ->
            val result = rawResult?.trim()?.removeSurrounding("\"")
            val msg = if (result == "inserted") {
                pendingAutoInsertPrompt = null
                context.getString(R.string.reader_gemini_prompt_inserted)
            } else {
                context.getString(R.string.reader_gemini_prompt_copy_fallback)
            }
            statusMessage = msg
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
    }

    fun copyLatestPrompt(context: Context) {
        val prompt = latestPrompt?.takeIf { it.isNotBlank() } ?: return
        copyToClipboard(context, prompt)
        val msg = context.getString(R.string.reader_gemini_prompt_copied)
        statusMessage = msg
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    }

    fun reload() {
        val view = webView ?: return
        if (view.url.isNullOrBlank()) {
            view.loadUrl(GeminiComposerInjector.GEMINI_APP_URL)
        } else {
            view.reload()
        }
    }

    fun canGoBack(): Boolean = webView?.canGoBack() == true

    fun goBack() {
        webView?.goBack()
    }

    fun detachFromParent() {
        val view = webView ?: return
        cancelAutoInsert(view)
        (view.parent as? ViewGroup)?.removeView(view)
    }

    fun destroy() {
        val view = webView ?: return
        cancelAutoInsert(view)
        runCatching { CookieManager.getInstance().flush() }
        (view.parent as? ViewGroup)?.removeView(view)
        view.stopLoading()
        view.webChromeClient = null
        view.webViewClient = WebViewClient()
        view.destroy()
        webView = null
        loadedInitialUrl = false
        pendingAutoInsertPrompt = null
    }

    private fun handleNavigationUri(view: WebView, uri: Uri): Boolean {
        val scheme = uri.scheme?.lowercase(Locale.US) ?: return false
        if (scheme == "http" || scheme == "https" || scheme == "about" || scheme == "blob" || scheme == "data") {
            return false
        }
        if (scheme == "intent") {
            val fallback = runCatching {
                Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME)
                    .getStringExtra("browser_fallback_url")
            }.getOrNull()
            if (!fallback.isNullOrBlank() &&
                (fallback.startsWith("https://") || fallback.startsWith("http://"))
            ) {
                view.loadUrl(fallback)
            }
            return true
        }
        return true
    }

    private fun scheduleAutoInsert(view: WebView) {
        cancelAutoInsert(view)
        val prompt = pendingAutoInsertPrompt ?: return
        val runnable = object : Runnable {
            override fun run() {
                if (webView !== view || pendingAutoInsertPrompt != prompt) return
                if (!currentHost.equals(GeminiComposerInjector.GEMINI_HOST, ignoreCase = true)) return
                pendingAutoInsertAttempts++
                view.evaluateJavascript(GeminiComposerInjector.buildInsertPromptScript(prompt)) { rawResult ->
                    val result = rawResult?.trim()?.removeSurrounding("\"")
                    Log.i(TAG, "Auto-insert attempt=$pendingAutoInsertAttempts result=$result")
                    if (result == "inserted") {
                        pendingAutoInsertPrompt = null
                        statusMessage = view.context.getString(R.string.reader_gemini_prompt_inserted)
                    } else if (pendingAutoInsertAttempts < MAX_AUTO_INSERT_ATTEMPTS) {
                        view.postDelayed(this, AUTO_INSERT_RETRY_DELAY_MS)
                    }
                }
            }
        }
        autoInsertRunnable = runnable
        view.postDelayed(runnable, INITIAL_AUTO_INSERT_DELAY_MS)
    }

    private fun cancelAutoInsert(view: WebView) {
        autoInsertRunnable?.let { view.removeCallbacks(it) }
        autoInsertRunnable = null
    }

    private fun copyToClipboard(context: Context, text: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText("hoshi-gemini-prompt", text))
    }

    companion object {
        private const val TAG = "HoshiGemini"
        private const val INITIAL_AUTO_INSERT_DELAY_MS = 650L
        private const val AUTO_INSERT_RETRY_DELAY_MS = 850L
        private const val MAX_AUTO_INSERT_ATTEMPTS = 4
    }
}

/**
 * Persistent in-app Chromium Gemini drawer (~84% screen height) with crisp E-Ink chrome.
 * Hiding the drawer preserves the WebView session so follow-up book chat never reloads.
 */
@Composable
internal fun ReaderGeminiDrawer(
    controller: ReaderGeminiWebViewController,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val eInk = LocalHoshiEInkMode.current
    val scheme = MaterialTheme.colorScheme
    val surfaces = hoshiSurfaces
    val containerColor = if (eInk) scheme.surface else surfaces.overlay
    val contentColor = if (eInk) scheme.onSurface else surfaces.content
    val secondaryColor = if (eInk) contentColor.copy(alpha = 0.78f) else scheme.onSurfaceVariant
    val borderColor = if (eInk) contentColor else surfaces.outline
    val borderWidth = if (eInk) 1.5.dp else 1.dp

    controller.eInkMode = eInk

    BackHandler {
        if (controller.canGoBack()) {
            controller.goBack()
        } else {
            controller.detachFromParent()
            onDismiss()
        }
    }

    val closeDrawer: () -> Unit = {
        controller.detachFromParent()
        onDismiss()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(if (eInk) Color.Transparent else Color.Black.copy(alpha = 0.32f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = closeDrawer,
            ),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.84f)
                .navigationBarsPadding()
                .imePadding()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                ),
            shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
            color = containerColor,
            contentColor = contentColor,
            border = BorderStroke(borderWidth, borderColor),
            shadowElevation = if (eInk) 0.dp else 10.dp,
            tonalElevation = 0.dp,
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(1.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.reader_gemini_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = contentColor,
                            maxLines = 1,
                        )
                        val subtitle = when {
                            controller.isOnSignInPage -> stringResource(R.string.reader_gemini_sign_in_hint)
                            controller.isLoading -> stringResource(R.string.reader_gemini_loading)
                            !controller.statusMessage.isNullOrBlank() -> controller.statusMessage
                            else -> null
                        }
                        if (!subtitle.isNullOrBlank()) {
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = secondaryColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    if (!controller.latestPrompt.isNullOrBlank()) {
                        GeminiHeaderButton(
                            label = stringResource(R.string.reader_gemini_insert_prompt),
                            emphasized = true,
                            onClick = { controller.insertLatestPrompt(context) },
                        )
                        GeminiHeaderButton(
                            label = stringResource(R.string.reader_gemini_copy_prompt),
                            emphasized = false,
                            onClick = { controller.copyLatestPrompt(context) },
                        )
                    }

                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.reader_gemini_reload),
                        tint = contentColor,
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .clickable(onClick = { controller.reload() })
                            .padding(4.dp),
                    )
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.action_close),
                        tint = contentColor,
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .clickable(onClick = closeDrawer)
                            .padding(4.dp),
                    )
                }

                HorizontalDivider(thickness = 1.dp, color = borderColor)

                AndroidView(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    factory = { ctx ->
                        FrameLayout(ctx).apply {
                            setBackgroundColor(android.graphics.Color.WHITE)
                            val wv = controller.obtainWebView(ctx)
                            addView(
                                wv,
                                FrameLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                ),
                            )
                        }
                    },
                    update = { container ->
                        val wv = controller.obtainWebView(container.context)
                        if (wv.parent !== container) {
                            (wv.parent as? ViewGroup)?.removeView(wv)
                            container.removeAllViews()
                            container.addView(
                                wv,
                                FrameLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                ),
                            )
                        }
                    },
                    onRelease = { container ->
                        container.removeAllViews()
                    },
                )
            }
        }
    }
}

@Composable
private fun GeminiHeaderButton(
    label: String,
    emphasized: Boolean,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val eInk = LocalHoshiEInkMode.current
    val bg = when {
        emphasized && eInk -> scheme.onSurface
        emphasized -> scheme.primary
        else -> Color.Transparent
    }
    val fg = when {
        emphasized && eInk -> scheme.surface
        emphasized -> scheme.onPrimary
        else -> scheme.onSurface
    }
    val border = if (!emphasized) {
        BorderStroke(1.dp, if (eInk) scheme.onSurface else scheme.outline)
    } else null
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = bg,
        contentColor = fg,
        border = border,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
        )
    }
}
