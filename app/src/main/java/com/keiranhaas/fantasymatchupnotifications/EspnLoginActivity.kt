package com.keiranhaas.fantasymatchupnotifications

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.webkit.CookieManager
import android.webkit.SafeBrowsingResponse
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView

class EspnLoginActivity : Activity() {

    companion object {
        const val EXTRA_ERROR = "error"

        private const val START_URL = "https://www.espn.com/fantasy/football/"
        private const val SESSION_POLL_MS = 1_500L

        private val COOKIE_SOURCES = listOf(
            "https://www.espn.com/",
            "https://fantasy.espn.com/"
        )

        private val ALLOWED_HOSTS = setOf(
            "espn.com",
            "www.espn.com",
            "fantasy.espn.com",
            "registerdisney.go.com",
            "cdn.registerdisney.go.com",
            "ha.registerdisney.go.com"
        )

        private val ALLOWED_HOST_SUFFIXES = listOf(
            ".espn.com",
            ".registerdisney.go.com"
        )
    }

    private lateinit var webView: WebView
    private lateinit var statusText: TextView
    private lateinit var actionButton: Button
    private lateinit var sessionStore: SecureSessionStore

    private val handler = Handler(Looper.getMainLooper())

    private var finishing = false
    private var mainFrameFailed = false
    private var webDataCleared = false
    private var lastUpgradedUrl: String? = null

    private val sessionWatcher = object : Runnable {
        override fun run() {
            if (finishing || isFinishing) return
            if (!captureSession(userInitiated = false)) {
                handler.postDelayed(this, SESSION_POLL_MS)
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        sessionStore = SecureSessionStore(this)

        val root = FrameLayout(this)

        root.setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.getInsets(
                WindowInsets.Type.systemBars() or
                        WindowInsets.Type.displayCutout() or
                        WindowInsets.Type.ime()
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsets.CONSUMED
        }

        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.loadsImagesAutomatically = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.setSupportMultipleWindows(false)
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.safeBrowsingEnabled = true
            settings.setGeolocationEnabled(false)
            settings.userAgentString = settings.userAgentString
                .replace("; wv)", ")")
                .replace(Regex("Version/\\d+(\\.\\d+)* "), "")

            webViewClient = LoginWebViewClient()
            webChromeClient = WebChromeClient()
        }

        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(webView, true)
        }

        root.addView(
            webView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        statusText = TextView(this).apply {
            setTextColor(android.graphics.Color.WHITE)
            setBackgroundColor(0xDD111111.toInt())
            setPadding(24, 16, 24, 16)
        }

        root.addView(
            statusText,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { gravity = Gravity.TOP }
        )

        actionButton = Button(this)

        root.addView(
            actionButton,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                bottomMargin = 32
            }
        )

        setContentView(root)
        startSignIn()
    }

    private fun startSignIn() {
        showSignInStatus()

        val cookies = CookieManager.getInstance()
        cookies.removeAllCookies {
            cookies.flush()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                webView.loadUrl(START_URL)
                handler.postDelayed(sessionWatcher, SESSION_POLL_MS)
            }
        }
    }

    private fun captureSession(userInitiated: Boolean): Boolean {
        if (finishing) return true

        val cookieManager = CookieManager.getInstance()
        val allCookies = COOKIE_SOURCES
            .mapNotNull { cookieManager.getCookie(it) }
            .joinToString("; ")

        val espnS2 = findCookie(allCookies, "espn_s2")
        val swid = findCookie(allCookies, "SWID")

        if (espnS2 == null || swid == null) {
            if (userInitiated) {
                statusText.text =
                    "ESPN hasn't signed you in yet. Tap the profile icon, choose Log In, and finish signing in."
            }
            return false
        }

        handler.removeCallbacks(sessionWatcher)

        if (!sessionStore.saveSession(espnS2 = espnS2, swid = swid)) {
            finishWithError("Your ESPN session couldn't be stored securely on this device.")
            return true
        }

        setResult(RESULT_OK)
        cleanupAndFinish()
        return true
    }

    private fun finishWithError(message: String) {
        setResult(RESULT_CANCELED, Intent().putExtra(EXTRA_ERROR, message))
        cleanupAndFinish()
    }

    private fun cleanupAndFinish() {
        finishing = true
        handler.removeCallbacksAndMessages(null)
        showStatus("Signed in. Finishing up…")
        clearWebData { finish() }
    }

    private fun clearWebData(onDone: (() -> Unit)?) {
        if (webDataCleared) {
            onDone?.invoke()
            return
        }
        webDataCleared = true

        webView.stopLoading()
        webView.loadUrl("about:blank")
        webView.clearHistory()
        webView.clearCache(true)
        webView.clearFormData()
        WebStorage.getInstance().deleteAllData()

        val cookies = CookieManager.getInstance()
        cookies.removeAllCookies {
            cookies.flush()
            onDone?.let { runOnUiThread(it) }
        }
    }

    private fun showSignInStatus() {
        showStatus(
            "Tap the profile icon at the top of ESPN Fantasy, choose Log In, and sign in. This screen closes automatically once you're signed in.",
            "Continue"
        ) {
            captureSession(userInitiated = true)
        }
    }

    private fun showStatus(
        message: String,
        buttonText: String? = null,
        onClick: (() -> Unit)? = null
    ) {
        statusText.text = message

        if (buttonText == null || onClick == null) {
            actionButton.visibility = View.GONE
            actionButton.setOnClickListener(null)
        } else {
            actionButton.text = buttonText
            actionButton.visibility = View.VISIBLE
            actionButton.isEnabled = true
            actionButton.setOnClickListener { onClick() }
        }
    }

    private fun isAllowedUri(uri: Uri, isMainFrame: Boolean): Boolean {
        val scheme = uri.scheme?.lowercase()

        if (!isMainFrame && scheme == "about") {
            return uri.toString() == "about:blank" || uri.toString() == "about:srcdoc"
        }

        if (scheme != "https") return false

        val host = uri.host?.lowercase() ?: return false

        return host in ALLOWED_HOSTS || ALLOWED_HOST_SUFFIXES.any { host.endsWith(it) }
    }

    private fun findCookie(cookieHeader: String, name: String): String? {
        return cookieHeader
            .split(';')
            .asSequence()
            .map { it.trim() }
            .firstOrNull { it.startsWith("$name=") }
            ?.substringAfter('=', "")
            ?.takeIf { it.isNotBlank() }
    }

    private inner class LoginWebViewClient : WebViewClient() {

        override fun shouldOverrideUrlLoading(
            view: WebView,
            request: WebResourceRequest
        ): Boolean {
            val uri = request.url

            if (isAllowedUri(uri, request.isForMainFrame)) return false

            if (request.isForMainFrame && uri.scheme.equals("http", ignoreCase = true)) {
                val secure = uri.buildUpon().scheme("https").build()
                val secureUrl = secure.toString()

                if (isAllowedUri(secure, isMainFrame = true) && secureUrl != lastUpgradedUrl) {
                    lastUpgradedUrl = secureUrl
                    view.loadUrl(secureUrl)
                    return true
                }
            }

            if (request.isForMainFrame && !finishing) {
                statusText.text =
                    "Blocked a page outside ESPN sign-in (${uri.scheme}://${uri.host.orEmpty()})."
            }
            return true
        }

        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
            mainFrameFailed = false
        }

        override fun onPageFinished(view: WebView, url: String?) {
            lastUpgradedUrl = null

            if (finishing || mainFrameFailed) return

            if (!captureSession(userInitiated = false)) {
                showSignInStatus()
            }
        }

        override fun onReceivedError(
            view: WebView,
            request: WebResourceRequest,
            error: WebResourceError
        ) {
            if (!request.isForMainFrame || finishing) return

            mainFrameFailed = true
            showStatus("Couldn't load ESPN. Check your connection and try again.", "Retry") {
                view.reload()
            }
        }

        override fun onSafeBrowsingHit(
            view: WebView,
            request: WebResourceRequest,
            threatType: Int,
            callback: SafeBrowsingResponse
        ) {
            callback.backToSafety(false)
            finishWithError("ESPN sign-in was stopped because Safe Browsing flagged a page.")
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)

        if (::webView.isInitialized) {
            clearWebData(null)
            webView.destroy()
        }

        super.onDestroy()
    }
}