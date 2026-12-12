package net.namsky.strinovastats

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Build
import android.view.WindowInsets
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import org.json.JSONObject

/**
 * Loads Statnova's own public profile page inside an embedded browser.
 * The page runs its normal Turnstile/session bootstrap; this app does not mint,
 * replay, or bypass Turnstile tokens. The WebView is revealed if verification
 * needs user interaction.
 */
class SessionBootstrapActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var webView: WebView
    private lateinit var overlay: LinearLayout
    private lateinit var message: TextView
    private lateinit var progress: ProgressBar
    private lateinit var revealButton: Button
    private lateinit var retryButton: Button
    private var revealed = false
    private var validating = false
    private var finished = false
    private var pollStarted = false
    private var capturingRankBadge = false
    private val startedAt = System.currentTimeMillis()
    private val pollRunnable = object : Runnable {
        override fun run() {
            if (finished || isFinishing) return
            val cookie = StatnovaRepository.currentCookieHeader()
            if (cookie != null) {
                CookieManager.getInstance().flush()
                captureProfileAssetsThenValidate()
                return
            }
            val elapsed = System.currentTimeMillis() - startedAt
            if (elapsed > 25_000L && !revealed) {
                revealVerificationPage()
            }
            handler.postDelayed(this, 700L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(18, 20, 25)
        window.navigationBarColor = Color.rgb(18, 20, 25)
        window.decorView.systemUiVisibility = 0
        if (StatnovaRepository.currentUid(this) == null) {
            startActivity(Intent(this, MainActivity::class.java))
            finish()
            return
        }
        buildView()
        configureWebView()
        message.text = "Đang kết nối hồ sơ ${StatnovaRepository.currentUid(this)}…"
        // Reuse a valid anonymous session when available. The profile page creates a
        // fresh session itself when the cookie is absent or expired; no token is replayed.
        val cookies = CookieManager.getInstance()
        cookies.setAcceptCookie(true)
        if (StatnovaRepository.requiresFreshSession(this)) {
            cookies.setCookie(
                "https://api.statnova.net",
                "sn_s=; Max-Age=0; Path=/api; Secure; HttpOnly; SameSite=Strict"
            ) {
                cookies.flush()
                if (!isFinishing) webView.loadUrl(StatnovaRepository.profileUrl(this)!!)
            }
        } else {
            cookies.flush()
            webView.loadUrl(StatnovaRepository.profileUrl(this)!!)
        }
    }

    private fun buildView() {
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.rgb(18, 20, 25))
            // Respect system bars when the verification page is revealed on Android 15+.
            setOnApplyWindowInsetsListener { view, insets ->
                val topInset = if (Build.VERSION.SDK_INT >= 30) {
                    insets.getInsets(WindowInsets.Type.statusBars()).top
                } else insets.systemWindowInsetTop
                val bottomInset = if (Build.VERSION.SDK_INT >= 30) {
                    insets.getInsets(WindowInsets.Type.navigationBars()).bottom
                } else insets.systemWindowInsetBottom
                view.setPadding(0, topInset, 0, bottomInset)
                insets
            }
        }
        webView = WebView(this).apply {
            alpha = 1f
            setBackgroundColor(Color.rgb(18, 20, 25))
        }
        root.addView(webView, FrameLayout.LayoutParams(-1, -1))

        overlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(28), dp(28), dp(28), dp(28))
            setBackgroundColor(Color.rgb(18, 20, 25))
        }
        val title = TextView(this).apply {
            text = "STRINOVA STATS"
            setTextColor(Color.WHITE)
            textSize = 18f
            typeface = android.graphics.Typeface.create("sans-serif-condensed", android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
        }
        progress = ProgressBar(this)
        message = TextView(this).apply {
            setTextColor(Color.rgb(220, 224, 230))
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(0, dp(18), 0, dp(18))
            text = "Đang kết nối Statnova…"
        }
        revealButton = Button(this).apply {
            text = "HIỆN TRANG XÁC MINH"
            visibility = View.GONE
            setOnClickListener { revealVerificationPage() }
        }
        retryButton = Button(this).apply {
            text = "KIỂM TRA LẠI SESSION"
            visibility = View.GONE
            setOnClickListener {
                if (StatnovaRepository.currentCookieHeader() != null) {
                    validating = false
                    captureProfileAssetsThenValidate()
                } else {
                    validating = false
                    pollStarted = false
                    finished = false
                    revealed = true
                    progress.visibility = View.VISIBLE
                    message.text = "Đang kiểm tra cookie phiên…"
                    handler.removeCallbacks(pollRunnable)
                    webView.reload()
                    startPolling()
                }
            }
        }
        overlay.addView(title, LinearLayout.LayoutParams(-1, -2))
        overlay.addView(progress, LinearLayout.LayoutParams(dp(42), dp(42)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(20)
        })
        overlay.addView(message, LinearLayout.LayoutParams(-1, -2))
        overlay.addView(revealButton, LinearLayout.LayoutParams(-1, -2))
        overlay.addView(retryButton, LinearLayout.LayoutParams(-1, -2))
        root.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
    }

    private fun configureWebView() {
        val settings = webView.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.loadsImagesAutomatically = true
        settings.allowContentAccess = true
        settings.allowFileAccess = true
        settings.javaScriptCanOpenWindowsAutomatically = false
        settings.setSupportMultipleWindows(false)
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        // Keep WebView's stock UA unchanged for the complete Turnstile session.
        StatnovaRepository.saveWebViewUserAgent(this, settings.userAgentString)

        val cookies = CookieManager.getInstance()
        cookies.setAcceptCookie(true)
        CookieManager.setAcceptFileSchemeCookies(false)
        cookies.setAcceptThirdPartyCookies(webView, true)

        webView.webChromeClient = WebChromeClient()
        webView.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                super.onPageStarted(view, url, favicon)
                startPolling()
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                startPolling()
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                super.onReceivedError(view, request, error)
                if (request?.isForMainFrame == true && !finished) {
                    message.text = "Không tải được trang Statnova (${error?.errorCode ?: -1}). Kiểm tra mạng rồi thử lại."
                    progress.visibility = View.GONE
                    retryButton.visibility = View.VISIBLE
                    revealButton.visibility = View.VISIBLE
                    revealButton.text = "MỞ TRANG STATNOVA"
                }
            }

            override fun onReceivedHttpError(
                view: WebView?,
                request: WebResourceRequest?,
                errorResponse: android.webkit.WebResourceResponse?
            ) {
                super.onReceivedHttpError(view, request, errorResponse)
                if (request?.isForMainFrame == true && !finished) {
                    message.text = "Statnova phản hồi HTTP ${errorResponse?.statusCode ?: -1}. Có thể cần xác minh trên trang."
                    progress.visibility = View.GONE
                    retryButton.visibility = View.VISIBLE
                    revealButton.visibility = View.VISIBLE
                    revealButton.text = "HIỆN TRANG STATNOVA"
                }
            }
        }
    }

    private fun startPolling() {
        if (finished) return
        if (!pollStarted) {
            pollStarted = true
            handler.removeCallbacks(pollRunnable)
            handler.post(pollRunnable)
        }
    }

    /**
     * Read the main-character artwork and rank badge URLs directly from Statnova's
     * rendered profile DOM. Both remain independent image assets; no composite artwork
     * or hard-coded rank-id-to-filename mapping is used.
     */
    private fun captureProfileAssetsThenValidate() {
        if (capturingRankBadge || validating || finished) return
        capturingRankBadge = true

        val script = """
            (function() {
                // Statnova does not guarantee a stable data-hero-art attribute.
                // Discover the profile's actual full artwork by its asset path instead.
                function statnovaAsset(raw, pattern) {
                    if (!raw) return '';
                    try {
                        var u = new URL(raw, document.baseURI);
                        if (u.origin !== location.origin || !pattern.test(u.pathname)) return '';
                        return u.href;
                    } catch (_) { return ''; }
                }
                function area(el) {
                    var r = el.getBoundingClientRect();
                    var rendered = Math.max(0, r.width) * Math.max(0, r.height);
                    var natural = (el.naturalWidth || 0) * (el.naturalHeight || 0);
                    return Math.max(rendered, natural * 0.01);
                }
                var artPattern = /^\/game\/art\/[0-9]+\.webp$/i;
                var badgePattern = /^\/game\/badge\/.*\.webp$/i;
                var artCandidates = [];
                var badgeCandidates = [];
                Array.prototype.forEach.call(document.querySelectorAll('img'), function(img) {
                    var artUrl = statnovaAsset(img.currentSrc || img.src || img.getAttribute('data-src'), artPattern);
                    if (artUrl) artCandidates.push({url: artUrl, alt: img.alt || '', score: area(img)});
                    var badgeUrl = statnovaAsset(img.currentSrc || img.src || img.getAttribute('data-src'), badgePattern);
                    if (badgeUrl) badgeCandidates.push({url: badgeUrl, alt: img.alt || '', score: area(img)});
                });
                // Some profile layouts paint the hero asset as a CSS background.
                if (!artCandidates.length) {
                    Array.prototype.forEach.call(document.querySelectorAll('*'), function(el) {
                        var bg = getComputedStyle(el).backgroundImage || '';
                        var match = /url\([\"']?(.*?)[\"']?\)/g;
                        var found;
                        while ((found = match.exec(bg)) !== null) {
                            var url = statnovaAsset(found[1], artPattern);
                            if (url) {
                                var r = el.getBoundingClientRect();
                                artCandidates.push({url: url, alt: '', score: Math.max(0, r.width) * Math.max(0, r.height)});
                            }
                        }
                    });
                }
                // As a final fallback, include loaded Statnova game-art resources. This
                // covers layouts that preload an image without keeping a plain <img> node.
                if (!artCandidates.length && window.performance && performance.getEntriesByType) {
                    performance.getEntriesByType('resource').forEach(function(entry) {
                        var url = statnovaAsset(entry.name, artPattern);
                        if (url) artCandidates.push({url: url, alt: '', score: 0});
                    });
                }
                // Prefer the largest rendered game-art image so small thumbnails are ignored.
                artCandidates.sort(function(a, b) { return b.score - a.score; });
                badgeCandidates.sort(function(a, b) { return b.score - a.score; });
                var hero = artCandidates[0] || null;
                var badge = badgeCandidates[0] || null;
                return {
                    characterSrc: hero ? hero.url : '',
                    characterAlt: hero ? hero.alt : '',
                    badgeSrc: badge ? badge.url : '',
                    badgeAlt: badge ? badge.alt : ''
                };
            })();
        """.trimIndent()

        fun attempt(remaining: Int) {
            if (isFinishing || finished) {
                capturingRankBadge = false
                return
            }
            webView.evaluateJavascript(script) { result ->
                val assets = runCatching {
                    if (result.isNullOrBlank() || result == "null") null else JSONObject(result)
                }.getOrNull()
                val characterSaved = assets?.let {
                    StatnovaRepository.saveCharacterArtSource(
                        applicationContext,
                        it.optString("characterSrc").takeIf(String::isNotBlank)
                    )
                } ?: false
                val badgeSaved = assets?.let {
                    StatnovaRepository.saveRankBadgeSource(
                        applicationContext,
                        it.optString("badgeSrc").takeIf(String::isNotBlank),
                        it.optString("badgeAlt")
                    )
                } ?: false

                if ((characterSaved && badgeSaved) || remaining <= 0) {
                    capturingRankBadge = false
                    validateWithNativeClient()
                } else {
                    handler.postDelayed({ attempt(remaining - 1) }, 650L)
                }
            }
        }
        attempt(10)
    }

    private fun validateWithNativeClient() {
        if (validating || finished) return
        validating = true
        message.text = "Đã nhận session. Đang kiểm tra dữ liệu người chơi…"
        progress.visibility = View.VISIBLE
        revealButton.visibility = View.GONE
        retryButton.visibility = View.GONE
        Thread {
            val outcome = StatnovaRepository.refreshAndCache(applicationContext)
            runOnUiThread {
                if (isFinishing || finished) return@runOnUiThread
                if (outcome.success) {
                    finished = true
                    progress.visibility = View.GONE
                    message.text = "Kết nối thành công · dữ liệu đã cập nhật"
                    StatsWidgetProvider.refreshWidgets(applicationContext, outcome.status)
                    StatsWidgetProvider.requestRefresh(applicationContext, fetchApi = false, status = outcome.status)
                    handler.postDelayed({ finish() }, 650L)
                } else {
                    validating = false
                    message.text = when (outcome.status) {
                        "CONNECT" -> "Session chưa hợp lệ. Có thể Turnstile chưa hoàn tất."
                        "BLOCKED" -> "Statnova hoặc Cloudflare đã từ chối yêu cầu. Không thể tự vượt xác minh này."
                        "NETWORK" -> "Lỗi kết nối: ${outcome.message}"
                        else -> "Chưa lấy được dữ liệu (${outcome.status}). ${outcome.message}"
                    }
                    progress.visibility = View.GONE
                    retryButton.visibility = View.VISIBLE
                    revealButton.visibility = View.VISIBLE
                    revealButton.text = "HIỆN TRANG STATNOVA"
                    if (!revealed) revealVerificationPage()
                }
            }
        }.start()
    }

    private fun revealVerificationPage() {
        revealed = true
        webView.alpha = 1f
        overlay.setBackgroundColor(Color.TRANSPARENT)
        overlay.gravity = Gravity.BOTTOM
        overlay.setPadding(dp(12), dp(8), dp(12), dp(8))
        message.text = "Nếu Statnova yêu cầu xác minh, hoàn tất trên trang rồi nhấn kiểm tra lại."
        message.setTextColor(Color.WHITE)
        message.setBackgroundColor(0xCC121419.toInt())
        progress.visibility = View.GONE
        revealButton.visibility = View.GONE
        retryButton.visibility = View.VISIBLE
        retryButton.text = "KIỂM TRA LẠI SESSION"
        retryButton.setBackgroundColor(0xFFCE0B29.toInt())
        retryButton.setTextColor(Color.WHITE)
        retryButton.bringToFront()
        message.bringToFront()
        overlay.bringToFront()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (::webView.isInitialized) {
            CookieManager.getInstance().flush()
            webView.stopLoading()
            webView.webChromeClient = null
            webView.webViewClient = WebViewClient()
            webView.destroy()
        }
        super.onDestroy()
    }
}
