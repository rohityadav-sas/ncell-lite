package com.ncell.mod.ui.screens

import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import com.ncell.mod.api.AccountApi
import com.ncell.mod.ui.AppNavigator
import com.ncell.mod.ui.MainTab
import com.ncell.mod.ui.Screen
import com.ncell.mod.ui.Theme
import com.ncell.mod.ui.Ui

/** The hosted portal owns its styling and motion. Create its WebView only when opened. */
class GamesScreen(app: AppNavigator) : Screen(app) {

    private var webView: WebView? = null
    private lateinit var hostFrame: FrameLayout
    private lateinit var progressBar: View
    private lateinit var loadingSpinner: ProgressBar
    private var errorOverlay: View? = null
    private var requestedAccount: String? = null
    private var pendingUrl: String? = null
    private var entered = false
    private var visible = false

    override fun buildView(): View {
        val root = Ui.vBox(ctx).apply {
            setBackgroundColor(Theme.WHITE)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }

        root.addView(Ui.topBar(ctx, "Play&Win", onBack = null))
        root.addView(Ui.hDivider(ctx))

        hostFrame = FrameLayout(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }

        loadingSpinner = ProgressBar(ctx).apply {
            indeterminateTintList = ColorStateList.valueOf(Theme.PURPLE)
            visibility = View.GONE
        }
        val spinSz = Theme.dp(ctx, 36f)
        hostFrame.addView(loadingSpinner, FrameLayout.LayoutParams(spinSz, spinSz, Gravity.CENTER))

        // Ultra-lightweight GPU scaleX progress bar (zero relayout)
        progressBar = View(ctx).apply {
            setBackgroundColor(Theme.PINK)
            pivotX = 0f
            scaleX = 0f
            visibility = View.INVISIBLE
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
        // ViewPropertyAnimator finishes inside traversal. Submit the final frame
        // before asking Chromium to initialize its provider on the UI thread.
        hostFrame.post {
            entered = true
            attachPortal()
        }
    }

    private fun attachPortal() {
        if (!entered || !visible || errorOverlay != null || requestedAccount == null) return
        val portal = webView ?: createOptimizedWebView().also {
            webView = it
            hostFrame.addView(it, 0, FrameLayout.LayoutParams(-1, -1))
        }
        pendingUrl?.let {
            pendingUrl = null
            portal.loadUrl(it)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createOptimizedWebView(): WebView {
        PortalPolicy.install()
        return WebView(ctx).apply {
            setBackgroundColor(Color.WHITE)
            overScrollMode = View.OVER_SCROLL_NEVER
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)

            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                cacheMode = WebSettings.LOAD_DEFAULT
                loadsImagesAutomatically = true
                mediaPlaybackRequiresUserGesture = true
                setGeolocationEnabled(false)
                useWideViewPort = true
                loadWithOverviewMode = true
                setSupportZoom(false)
                builtInZoomControls = false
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
                    if (newProgress == 100) finishInitialLoader()
                    else {
                        progressBar.visibility = View.VISIBLE
                        progressBar.scaleX = maxOf(progressBar.scaleX, newProgress / 100f)
                    }
                }
            }

            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) =
                    PortalPolicy.shouldInterceptRequest(request)

                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                    !PortalPolicy.allowed(request.url)

                override fun onPageCommitVisible(view: WebView, url: String?) {
                    view.evaluateJavascript(PortalPolicy.LIGHT_PAGE, null)
                    finishInitialLoader()
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    view.evaluateJavascript(PortalPolicy.LIGHT_PAGE, null)
                    finishInitialLoader()
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: WebResourceError?,
                ) {
                    if (request?.isForMainFrame == true) {
                        finishInitialLoader()
                        val msg = error?.description?.toString()?.takeIf { it.isNotBlank() }
                            ?: "Unable to load Play & Win"
                        showError(msg)
                    }
                }
            }
        }
    }

    private fun loadGamePortal() {
        val msisdn = app.store.activeMsisdnHint() ?: return
        requestedAccount = msisdn
        pendingUrl = null
        clearError()
        loadingSpinner.visibility = View.VISIBLE
        progressBar.scaleX = .08f
        progressBar.visibility = View.VISIBLE
        launch(
            work = { app.auth.authenticated { AccountApi.checkInUrl(it) } },
            onSuccess = { url ->
                if (msisdn != requestedAccount || msisdn != app.store.activeMsisdnHint()) return@launch
                pendingUrl = url
                attachPortal()
            },
            onError = { err ->
                if (msisdn != requestedAccount) return@launch
                finishInitialLoader()
                showError(err.message ?: "Failed to authenticate Play & Win")
            },
        )
    }

    private fun finishInitialLoader() {
        loadingSpinner.visibility = View.GONE
        progressBar.visibility = View.INVISIBLE
        progressBar.scaleX = 0f
    }

    private fun showError(message: String) {
        clearError()
        val overlay = Ui.emptyView(ctx, message, "Retry") {
            loadGamePortal()
        }.apply {
            setBackgroundColor(Theme.WHITE)
        }
        errorOverlay = overlay
        hostFrame.addView(
            overlay,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
    }

    private fun clearError() {
        errorOverlay?.let { hostFrame.removeView(it) }
        errorOverlay = null
    }

    override fun onAppear() {
        visible = true
        webView?.onResume()
        val msisdn = app.store.activeMsisdnHint()
        if (msisdn != null && requestedAccount != msisdn) loadGamePortal()
        attachPortal()
    }

    override fun onDisappear() {
        visible = false
        webView?.onPause()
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
        pendingUrl = null
        requestedAccount = null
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
}
