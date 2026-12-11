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
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

class EspnLoginActivity : Activity() {

    companion object {
        const val EXTRA_CONNECTED = "connected"
        const val EXTRA_LEAGUES = "leagues"
        const val EXTRA_ERROR = "error"
        const val EXTRA_DISCOVERY_ONLY = "discovery_only"

        private const val LOGIN_URL = "https://www.espn.com/fantasy/football"
        private const val FANTASY_HOME_URL = "https://www.espn.com/fantasy/football/"
        private const val COOKIE_URL = "https://www.espn.com/"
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

    private enum class Stage { SIGN_IN, DISCOVERING, FINISHING }

    private lateinit var webView: WebView
    private lateinit var statusText: TextView
    private lateinit var actionButton: Button
    private lateinit var sessionStore: SecureSessionStore

    private val handler = Handler(Looper.getMainLooper())

    private var stage = Stage.SIGN_IN
    private var discoveryStarted = false
    private var mainFrameFailed = false
    private var webDataCleared = false
    private var lastUpgradedUrl: String? = null
    private var fantasyBounceDone = false
    private val navigationLog = mutableListOf<String>()

    private val sessionWatcher = object : Runnable {
        override fun run() {
            if (stage != Stage.SIGN_IN || isFinishing) return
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

        val storedSession =
            if (intent.getBooleanExtra(EXTRA_DISCOVERY_ONLY, false)) {
                sessionStore.getSession()
            } else {
                null
            }

        if (storedSession != null) {
            openFantasyWithSession(storedSession)
        } else {
            startSignIn()
        }
    }

    private fun startSignIn() {
        stage = Stage.SIGN_IN
        discoveryStarted = false
        fantasyBounceDone = true
        navigationLog.clear()
        showSignInStatus()

        val cookies = CookieManager.getInstance()
        cookies.removeAllCookies {
            cookies.flush()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                webView.loadUrl(LOGIN_URL)
                handler.postDelayed(sessionWatcher, SESSION_POLL_MS)
            }
        }
    }

    private fun openFantasyWithSession(session: EspnSession) {
        stage = Stage.DISCOVERING
        discoveryStarted = false
        showStatus("Opening your ESPN Fantasy leagues…")

        val cookies = CookieManager.getInstance()
        cookies.removeAllCookies {
            cookies.setCookie(COOKIE_URL, "SWID=${session.swid}; Domain=.espn.com; Path=/; Secure")
            cookies.setCookie(COOKIE_URL, "espn_s2=${session.espnS2}; Domain=.espn.com; Path=/; Secure")
            cookies.flush()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                webView.loadUrl(FANTASY_HOME_URL)
            }
        }
    }

    private fun captureSession(userInitiated: Boolean): Boolean {
        if (stage != Stage.SIGN_IN) return true

        val cookieManager = CookieManager.getInstance()
        val allCookies = COOKIE_SOURCES
            .mapNotNull { cookieManager.getCookie(it) }
            .joinToString("; ")

        val espnS2 = findCookie(allCookies, "espn_s2")
        val swid = findCookie(allCookies, "SWID")

        if (espnS2 == null || swid == null) {
            if (userInitiated) {
                statusText.text =
                    "espn_s2: ${if (espnS2 != null) "found" else "missing"}, " +
                            "SWID: ${if (swid != null) "found" else "missing"}\n" +
                            navigationLog.joinToString("\n").ifEmpty { "(no navigation recorded)" }
            }
            return false
        }

        handler.removeCallbacks(sessionWatcher)

        if (!sessionStore.saveSession(espnS2 = espnS2, swid = swid)) {
            finishWithError("Your ESPN session couldn't be stored securely on this device.")
            return true
        }

        stage = Stage.DISCOVERING
        discoveryStarted = false
        showStatus("Opening your ESPN Fantasy leagues…")
        webView.loadUrl(FANTASY_HOME_URL)
        return true
    }

    private fun discoverLeagues() {
        val script = """
            (function() {
                const result = [];
                const seen = new Set();
                const add = (href) => {
                    try {
                        const u = new URL(href, window.location.href);
                        if (u.protocol !== 'https:' || u.hostname.toLowerCase() !== 'fantasy.espn.com') return;
                        const leagueId = u.searchParams.get('leagueId');
                        if (!leagueId || !/^[0-9]+$/.test(leagueId)) return;
                        const seasonId = u.searchParams.get('seasonId') || String(new Date().getFullYear());
                        if (!/^[0-9]{4}$/.test(seasonId)) return;
                        const key = seasonId + ':' + leagueId;
                        if (!seen.has(key)) {
                            seen.add(key);
                            result.push({leagueId: leagueId, season: seasonId});
                        }
                    } catch (_) {}
                };
                add(window.location.href);
                document.querySelectorAll('a[href]').forEach(a => add(a.href));
                return JSON.stringify(result.slice(0, 25));
            })();
        """.trimIndent()

        webView.evaluateJavascript(script) { rawResult ->
            if (stage != Stage.DISCOVERING) return@evaluateJavascript

            val candidates = parseCandidates(rawResult)

            if (candidates.isEmpty()) {
                showStatus(
                    "No Fantasy Football leagues were found on this page. Open your league in ESPN, then tap Try Again.",
                    "Try Again"
                ) {
                    discoveryStarted = true
                    showStatus("Finding your Fantasy league…")
                    discoverLeagues()
                }
                return@evaluateJavascript
            }

            finishWithCandidates(candidates)
        }
    }

    private fun parseCandidates(rawResult: String?): List<EspnLeagueCandidate> {
        return runCatching {
            val decoded = JSONTokener(rawResult ?: return@runCatching emptyList())
                .nextValue() as? String
                ?: return@runCatching emptyList()

            val array = JSONArray(decoded)

            buildList {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val leagueId = item.optString("leagueId").toLongOrNull() ?: continue
                    val season = item.optString("season").toIntOrNull() ?: continue
                    if (leagueId > 0 && season in 2020..2100) {
                        add(EspnLeagueCandidate(leagueId, season))
                    }
                }
            }.distinctBy { "${it.season}:${it.leagueId}" }
        }.getOrElse { emptyList() }
    }

    private fun finishWithCandidates(candidates: List<EspnLeagueCandidate>) {
        val encoded = JSONArray().apply {
            candidates.forEach { candidate ->
                put(
                    JSONObject().apply {
                        put("leagueId", candidate.leagueId)
                        put("season", candidate.season)
                    }
                )
            }
        }.toString()

        setResult(
            RESULT_OK,
            Intent()
                .putExtra(EXTRA_CONNECTED, true)
                .putExtra(EXTRA_LEAGUES, encoded)
        )

        cleanupAndFinish()
    }

    private fun finishWithError(message: String) {
        setResult(RESULT_CANCELED, Intent().putExtra(EXTRA_ERROR, message))
        cleanupAndFinish()
    }

    private fun cleanupAndFinish() {
        stage = Stage.FINISHING
        handler.removeCallbacksAndMessages(null)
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
            "Sign in to ESPN. This screen continues automatically once you're signed in.",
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

    private fun isFantasyPage(uri: Uri): Boolean {
        val host = uri.host?.lowercase() ?: return false
        return host == "fantasy.espn.com" ||
                ((host == "www.espn.com" || host == "espn.com") &&
                        uri.path?.startsWith("/fantasy") == true)
    }

    private fun describeOneIdCookie(cookieHeader: String): String {
        val raw = findCookie(cookieHeader, "ESPN-ONESITE.WEB-PROD.api") ?: return "absent"
        val decoded = runCatching { Uri.decode(raw) }.getOrDefault(raw)
        val parts = decoded.split('.')

        val texts = listOfNotNull(
            decoded,
            runCatching {
                String(android.util.Base64.decode(decoded, android.util.Base64.DEFAULT))
            }.getOrNull(),
            if (parts.size == 3) {
                runCatching {
                    String(android.util.Base64.decode(parts[1], android.util.Base64.URL_SAFE))
                }.getOrNull()
            } else {
                null
            }
        )

        for (text in texts) {
            val json = runCatching { JSONObject(text) }.getOrNull() ?: continue
            return describeKeys(json, depth = 0)
        }

        return "not JSON (${raw.length} chars, ${parts.size - 1} dots)"
    }

    private fun describeKeys(json: JSONObject, depth: Int): String {
        return json.keys().asSequence().map { key ->
            val child = json.optJSONObject(key)
            if (child != null && depth < 1) "$key{${describeKeys(child, depth + 1)}}" else key
        }.joinToString(", ")
    }

    private fun logNavigation(tag: String, uri: Uri) {
        val entry = "$tag ${uri.scheme}://${uri.host.orEmpty()}${uri.path.orEmpty()}"
        if (navigationLog.lastOrNull() != entry) {
            navigationLog += entry
        }
        if (navigationLog.size > 25) {
            navigationLog.removeAt(0)
        }
    }

    private inner class LoginWebViewClient : WebViewClient() {

        override fun shouldOverrideUrlLoading(
            view: WebView,
            request: WebResourceRequest
        ): Boolean {
            val uri = request.url
            val frameTag = if (request.isForMainFrame) "" else "-FRAME"

            if (isAllowedUri(uri, request.isForMainFrame)) return false

            if (request.isForMainFrame && uri.scheme.equals("http", ignoreCase = true)) {
                val secure = uri.buildUpon().scheme("https").build()
                val secureUrl = secure.toString()

                if (isAllowedUri(secure, isMainFrame = true) && secureUrl != lastUpgradedUrl) {
                    lastUpgradedUrl = secureUrl
                    logNavigation("UPGRADED", uri)
                    view.loadUrl(secureUrl)
                    return true
                }
            }

            logNavigation("BLOCKED$frameTag", uri)

            if (request.isForMainFrame && stage != Stage.FINISHING) {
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

            if (stage == Stage.FINISHING || mainFrameFailed || url.isNullOrBlank()) return

            val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return
            logNavigation("PAGE", uri)
            val host = uri.host?.lowercase()

            when (stage) {
                Stage.SIGN_IN -> {
                    if (captureSession(userInitiated = false)) return

                    val onEspn = host != null && (host == "espn.com" || host.endsWith(".espn.com"))
                    val leftLoginPage = onEspn && uri.path?.startsWith("/login") != true

                    if (leftLoginPage && !fantasyBounceDone) {
                        fantasyBounceDone = true
                        showStatus("Finishing sign-in on ESPN Fantasy…")
                        view.loadUrl(FANTASY_HOME_URL)
                    } else if (fantasyBounceDone && isFantasyPage(uri)) {
                        showStatus(
                            "Tap the profile icon at the top of ESPN Fantasy and choose Log In. This screen continues automatically.",
                            "Continue"
                        ) {
                            captureSession(userInitiated = true)
                        }
                    } else {
                        showSignInStatus()
                    }
                }

                Stage.DISCOVERING -> {
                    if (isFantasyPage(uri) && !discoveryStarted) {
                        discoveryStarted = true
                        showStatus("Finding your Fantasy league…")
                        discoverLeagues()
                    }
                }

                Stage.FINISHING -> Unit
            }
        }

        override fun onReceivedError(
            view: WebView,
            request: WebResourceRequest,
            error: WebResourceError
        ) {
            if (!request.isForMainFrame || stage == Stage.FINISHING) return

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