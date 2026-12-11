package com.keiranhaas.fantasymatchupnotifications

import android.annotation.SuppressLint
import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.SafeBrowsingResponse
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

class EspnLoginActivity : Activity() {

    companion object {
        const val EXTRA_CONNECTED = "connected"
        const val EXTRA_LEAGUES = "leagues"

        private const val LOGIN_URL = "https://www.espn.com/login"
        private const val FANTASY_HOME_URL = "https://fantasy.espn.com/football/"

        private val ALLOWED_HOSTS = setOf(
            "espn.com",
            "www.espn.com",
            "fantasy.espn.com",
            "cdn.registerdisney.go.com",
            "registerdisney.go.com",
            "ha.registerdisney.go.com"
        )
    }

    private lateinit var webView: WebView
    private lateinit var statusText: TextView
    private lateinit var continueButton: Button

    private var sessionSaved = false
    private var discoveryStarted = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = FrameLayout(this)

        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.loadsImagesAutomatically = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.allowFileAccessFromFileURLs = false
            settings.allowUniversalAccessFromFileURLs = false
            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.setSupportMultipleWindows(false)
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.saveFormData = false

            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                settings.safeBrowsingEnabled = true
            }

            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest
                ): Boolean {
                    return !isAllowedHttpsUrl(request.url.toString())
                }

                @Suppress("DEPRECATION")
                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    url: String
                ): Boolean {
                    return !isAllowedHttpsUrl(url)
                }

                override fun onSafeBrowsingHit(
                    view: WebView,
                    request: WebResourceRequest,
                    threatType: Int,
                    callback: SafeBrowsingResponse
                ) {
                    callback.backToSafety(true)
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    if (url.isNullOrBlank()) return

                    val host = runCatching {
                        android.net.Uri.parse(url).host?.lowercase()
                    }.getOrNull()

                    if (host == "fantasy.espn.com" && sessionSaved && !discoveryStarted) {
                        discoveryStarted = true
                        statusText.text = "Finding your Fantasy league…"
                        continueButton.isEnabled = false
                        discoverLeagues()
                    } else if (!sessionSaved) {
                        statusText.text = "Sign in to ESPN, then tap Continue."
                    }
                }
            }

            webChromeClient = WebChromeClient()
        }

        root.addView(
            webView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        val panel = FrameLayout(this)

        statusText = TextView(this).apply {
            text = "Sign in to ESPN, then tap Continue."
            setTextColor(android.graphics.Color.WHITE)
            setBackgroundColor(0xDD111111.toInt())
            setPadding(24, 16, 24, 16)
        }

        panel.addView(
            statusText,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.TOP
            }
        )

        continueButton = Button(this).apply {
            text = "Continue"
            setOnClickListener { extractSessionAndOpenFantasy() }
        }

        panel.addView(
            continueButton,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                bottomMargin = 32
            }
        )

        root.addView(
            panel,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        setContentView(root)
        clearWebSessionThenLoad()
    }

    private fun clearWebSessionThenLoad() {
        val cookies = CookieManager.getInstance()
        cookies.removeAllCookies {
            cookies.flush()
            runOnUiThread {
                webView.loadUrl(LOGIN_URL)
            }
        }
    }

    private fun extractSessionAndOpenFantasy() {
        val cookieManager = CookieManager.getInstance()

        val cookieSources = listOf(
            "https://www.espn.com/",
            "https://fantasy.espn.com/",
            "https://lm-api-reads.fantasy.espn.com/"
        )

        val allCookies = cookieSources
            .mapNotNull { cookieManager.getCookie(it) }
            .joinToString("; ")

        val espnS2 = findCookie(allCookies, "espn_s2")
        val swid = findCookie(allCookies, "SWID")

        if (espnS2.isNullOrBlank() || swid.isNullOrBlank()) {
            Toast.makeText(
                this,
                "ESPN session cookies were not found. Make sure you finished signing in.",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        SecureSessionStore(this).saveSession(
            espnS2 = espnS2,
            swid = swid
        )

        sessionSaved = true
        discoveryStarted = false
        continueButton.isEnabled = false
        statusText.text = "Opening your ESPN Fantasy leagues…"
        webView.loadUrl(FANTASY_HOME_URL)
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
            val candidates = parseCandidates(rawResult)

            if (candidates.isEmpty()) {
                statusText.text = "No Fantasy leagues were detected. Open your ESPN Fantasy Football league, then tap Continue."
                continueButton.text = "Detect League"
                continueButton.isEnabled = true
                discoveryStarted = false
                continueButton.setOnClickListener {
                    discoveryStarted = false
                    statusText.text = "Finding your Fantasy league…"
                    continueButton.isEnabled = false
                    discoverLeagues()
                }
                return@evaluateJavascript
            }

            finishWithCandidates(candidates)
        }
    }

    private fun parseCandidates(rawResult: String): List<EspnLeagueCandidate> {
        return runCatching {
            val decoded = JSONTokener(rawResult).nextValue() as? String ?: return@runCatching emptyList()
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

        val result = intent
            .putExtra(EXTRA_CONNECTED, true)
            .putExtra(EXTRA_LEAGUES, encoded)

        setResult(RESULT_OK, result)
        cleanupWebSession()
    }

    private fun cleanupWebSession() {
        val cookies = CookieManager.getInstance()
        cookies.removeAllCookies {
            cookies.flush()
            runOnUiThread {
                webView.stopLoading()
                webView.loadUrl("about:blank")
                webView.clearHistory()
                webView.clearCache(true)
                finish()
            }
        }
    }

    private fun isAllowedHttpsUrl(url: String): Boolean {
        val uri = runCatching { android.net.Uri.parse(url) }.getOrNull() ?: return false
        if (uri.scheme != "https") return false
        return uri.host?.lowercase() in ALLOWED_HOSTS
    }

    private fun findCookie(cookieHeader: String, name: String): String? {
        return cookieHeader
            .split(';')
            .asSequence()
            .map { it.trim() }
            .firstOrNull { it.startsWith("$name=", ignoreCase = true) }
            ?.substringAfter('=', "")
            ?.takeIf { it.isNotBlank() }
    }

    override fun onDestroy() {
        if (::webView.isInitialized) {
            webView.destroy()
        }
        super.onDestroy()
    }
}