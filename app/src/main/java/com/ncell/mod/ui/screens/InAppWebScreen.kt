package com.ncell.mod.ui.screens

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import com.ncell.mod.ui.AppNavigator
import com.ncell.mod.ui.IconType
import com.ncell.mod.ui.Screen
import com.ncell.mod.ui.Theme
import com.ncell.mod.ui.Ui
import java.io.ByteArrayInputStream

internal fun openInAppUrl(app: AppNavigator, title: String, destination: String) {
    val full = if (':' in destination) destination else "https://www.ncell.com.np/en/individual/$destination"
    val uri = Uri.parse(full)
    when (uri.scheme?.lowercase()) {
        "mailto" -> {
            try { app.ctx.startActivity(Intent(Intent.ACTION_SENDTO, uri)) }
            catch (_: ActivityNotFoundException) { Ui.toast(app.ctx, "No email app available") }
        }
        "tel" -> {
            try { app.ctx.startActivity(Intent(Intent.ACTION_DIAL, uri)) }
            catch (_: ActivityNotFoundException) { Ui.toast(app.ctx, "No dialer available") }
        }
        "http", "https" -> app.push(InAppWebScreen(app, title, full))
        else -> {
            try { app.ctx.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
            catch (_: ActivityNotFoundException) { Ui.toast(app.ctx, "No app available to open this link") }
        }
    }
}

internal fun openNcellPage(app: AppNavigator, title: String, path: String) {
    openInAppUrl(app, title, "https://www.ncell.com.np/en/individual/$path")
}

/** Lightweight reusable in-app WebView with deferred Chromium init, GPU progress bar, and tracker blocking. */
class InAppWebScreen(
    app: AppNavigator,
    private val title: String,
    private val initialUrl: String,
    private val isCheckout: Boolean = false,
) : Screen(app) {

    private var webView: WebView? = null
    private lateinit var hostFrame: FrameLayout
    private lateinit var progressBar: View
    private lateinit var loadingSpinner: ProgressBar
    private var errorOverlay: View? = null
    private var entered = false
    private var visible = false
    private var loadedInitial = false

    override fun buildView(): View {
        val root = Ui.vBox(ctx).apply {
            setBackgroundColor(Theme.WHITE)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }

        val refreshBtn = Ui.circleIconBtn(ctx, IconType.REFRESH, Ui.HEADER_ICON, Ui.HEADER_CIRCLE, 36f, 18f) {
            clearError()
            showInitialLoading()
            val wv = webView
            if (wv != null) {
                if (wv.url.isNullOrBlank()) wv.loadUrl(initialUrl) else wv.reload()
            } else {
                attachWebView()
            }
        }
        root.addView(Ui.topBar(ctx, title, { app.pop() }, refreshBtn))
        root.addView(Ui.hDivider(ctx))

        hostFrame = FrameLayout(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }

        loadingSpinner = ProgressBar(ctx).apply {
            indeterminateTintList = ColorStateList.valueOf(Theme.PURPLE)
        }
        val spinSz = Theme.dp(ctx, 36f)
        hostFrame.addView(loadingSpinner, FrameLayout.LayoutParams(spinSz, spinSz, Gravity.CENTER))

        progressBar = View(ctx).apply {
            setBackgroundColor(Theme.PINK)
            pivotX = 0f
            scaleX = 0.08f
            visibility = View.VISIBLE
        }
        hostFrame.addView(
            progressBar,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Theme.dp(ctx, 2.5f).coerceAtLeast(2),
                Gravity.TOP,
            ),
        )

        root.addView(hostFrame)
        return root
    }

    override fun onEntered() {
        hostFrame.post {
            entered = true
            attachWebView()
        }
    }

    override fun onAppear() {
        visible = true
        webView?.onResume()
        attachWebView()
    }

    override fun onDisappear() {
        visible = false
        webView?.onPause()
    }

    private fun attachWebView() {
        if (!entered || !visible || errorOverlay != null) return
        val wv = webView ?: createWebView().also {
            webView = it
            hostFrame.addView(it, 0, FrameLayout.LayoutParams(-1, -1))
        }
        if (!loadedInitial) {
            loadedInitial = true
            wv.loadUrl(initialUrl)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(): WebView = WebView(ctx).apply {
        setBackgroundColor(Color.WHITE)
        overScrollMode = View.OVER_SCROLL_NEVER
        isVerticalScrollBarEnabled = false
        isHorizontalScrollBarEnabled = false
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, isCheckout)

        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            cacheMode = WebSettings.LOAD_DEFAULT
            loadsImagesAutomatically = true
            mediaPlaybackRequiresUserGesture = true
            setGeolocationEnabled(false)
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                safeBrowsingEnabled = true
            }
        }

        webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (newProgress >= 100) {
                    finishLoading()
                } else {
                    progressBar.visibility = View.VISIBLE
                    progressBar.scaleX = maxOf(progressBar.scaleX, newProgress / 100f)
                }
            }
        }

        webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val host = request.url.host?.lowercase().orEmpty()
                if (host.isNotEmpty() && TRACKER_HOSTS.any { host == it || host.endsWith(".$it") }) {
                    return WebResourceResponse("text/plain", "UTF-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))
                }
                return null
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url
                return when (uri.scheme?.lowercase()) {
                    "https", "http" -> false
                    "tel" -> {
                        try { ctx.startActivity(Intent(Intent.ACTION_DIAL, uri)) }
                        catch (_: ActivityNotFoundException) { Ui.toast(ctx, "No dialer available") }
                        true
                    }
                    "mailto" -> {
                        try { ctx.startActivity(Intent(Intent.ACTION_SENDTO, uri)) }
                        catch (_: ActivityNotFoundException) { Ui.toast(ctx, "No email app available") }
                        true
                    }
                    "intent" -> {
                        if (isCheckout) {
                            try {
                                val parsed = Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME).apply {
                                    addCategory(Intent.CATEGORY_BROWSABLE)
                                    component = null
                                    selector = null
                                }
                                try {
                                    ctx.startActivity(parsed)
                                } catch (_: ActivityNotFoundException) {
                                    val fallback = parsed.getStringExtra("browser_fallback_url")
                                    if (!fallback.isNullOrBlank() && fallback.startsWith("https://", true)) {
                                        view.loadUrl(fallback)
                                    }
                                }
                            } catch (_: Throwable) {
                            }
                        }
                        true
                    }
                    else -> {
                        if (isCheckout && !uri.scheme.isNullOrBlank()) {
                            try { ctx.startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)) }
                            catch (_: ActivityNotFoundException) { }
                        }
                        true
                    }
                }
            }

            override fun onPageCommitVisible(view: WebView, url: String?) {
                loadingSpinner.visibility = View.GONE
            }

            override fun onPageFinished(view: WebView, url: String?) {
                finishLoading()
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?,
            ) {
                if (request?.isForMainFrame == true) {
                    finishLoading()
                    val msg = error?.description?.toString()?.takeIf { it.isNotBlank() }
                        ?: "Unable to load page"
                    showError(msg)
                }
            }
        }
    }

    private fun showInitialLoading() {
        loadingSpinner.visibility = View.VISIBLE
        progressBar.scaleX = 0.08f
        progressBar.visibility = View.VISIBLE
    }

    private fun finishLoading() {
        loadingSpinner.visibility = View.GONE
        progressBar.visibility = View.INVISIBLE
        progressBar.scaleX = 0f
    }

    private fun showError(message: String) {
        clearError()
        val overlay = Ui.emptyView(ctx, message, "Retry") {
            clearError()
            showInitialLoading()
            val wv = webView
            if (wv != null) wv.loadUrl(wv.url ?: initialUrl) else {
                loadedInitial = false
                attachWebView()
            }
        }.apply {
            setBackgroundColor(Theme.WHITE)
        }
        errorOverlay = overlay
        hostFrame.addView(overlay, FrameLayout.LayoutParams(-1, -1))
    }

    private fun clearError() {
        errorOverlay?.let { hostFrame.removeView(it) }
        errorOverlay = null
    }

    override fun onBackPressed(): Boolean {
        val wv = webView ?: return false
        if (wv.canGoBack()) {
            wv.goBack()
            return true
        }
        return false
    }

    override fun onDestroy() {
        visible = false
        webView?.let { wv ->
            try {
                wv.onPause()
                wv.stopLoading()
                wv.webChromeClient = null
                wv.clearHistory()
                (wv.parent as? ViewGroup)?.removeView(wv)
                wv.removeAllViews()
                wv.destroy()
            } catch (_: Throwable) {
            }
        }
        webView = null
        super.onDestroy()
    }

    companion object {
        private val TRACKER_HOSTS = arrayOf(
            "doubleclick.net",
            "googlesyndication.com",
            "google-analytics.com",
            "googletagmanager.com",
            "googleadservices.com",
            "adservice.google.com",
            "hotjar.com",
            "clarity.ms",
            "sentry.io",
            "mixpanel.com",
            "segment.io",
            "branch.io",
            "appsflyer.com",
        )
    }
}
