package cn.wyu.timetable.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import cn.wyu.timetable.AcademicReadClient
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.R
import cn.wyu.timetable.net.CookieJar
import java.io.ByteArrayInputStream
import java.util.concurrent.ExecutorService

/** 直接展示教务完整校历，不用本地周次推测节假日、补课或考试周。 */
internal class AcademicCalendarPage(context: Context, private val executor: ExecutorService,
    private val onLogin: () -> Unit) : FrameLayout(context) {
    private val opacity = SurfaceOpacity()
    init { setWillNotDraw(false); clipChildren = false; clipToPadding = false }
    override fun onSetAlpha(alpha: Int) = opacity.set(alpha)
    override fun draw(canvas: Canvas) = opacity.draw(this, canvas) { super.draw(it) }
    private var token = 0
    private var loading = false
    private var owner: String? = null
    private var calendarUrl: String? = null
    private var browser: WebView? = null
    private var night = Glass.isNight(context)
    private val palette = ThemePalette(context)
    private val heading = TextView(context).apply {
        text = "校历"; textSize = 24f; setTypeface(typeface, android.graphics.Typeface.BOLD)
        setTextColor(context.getColor(R.color.on_surface))
    }
    private val status = TextView(context).apply {
        text = "教务完整校历"; textSize = 13f; setTextColor(context.getColor(R.color.on_surface_muted))
        setPadding(0, Glass.dp(context, 8), 0, Glass.dp(context, 12))
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val refresh = DockRefreshButton(context, "刷新校历") { load(true) }
    private val bodyScene = GlassSceneLayout(context)
    private val webHost = FrameLayout(context)

    init {
        bodyScene.addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(Glass.dp(context, 20), Glass.dp(context, 16), Glass.dp(context, 14), 0)
                addView(heading, LinearLayout.LayoutParams(0, -2, 1f))
            })
            addView(status, LinearLayout.LayoutParams(-1, -2).apply { marginStart = Glass.dp(context, 20); marginEnd = Glass.dp(context, 20) })
            addView(webHost, LinearLayout.LayoutParams(-1, 0, 1f))
        }, LayoutParams(-1, -1))
        addView(bodyScene, LayoutParams(-1, -1))
        addView(refresh, LayoutParams(Glass.dp(context, 60), Glass.dp(context, 60), Gravity.BOTTOM or Gravity.END).apply {
            bottomMargin = Glass.dp(context, 14); rightMargin = Glass.dp(context, 12)
        })
        refresh.bind(bodyScene)
    }

    fun alignWithDock(placement: DockPlacement) {
        refresh.alignWithDock(placement)
        webHost.setPadding(0, 0, 0, placement.contentBottomPadding(1, Glass.dp(context, 72), Glass.dp(context, 14)))
    }

    fun resume() { browser?.onResume(); load(false) }
    fun pause() { browser?.onPause() }

    private fun load(force: Boolean) {
        if (loading) return
        loading = true
        val request = ++token
        refresh.setBusy(true)
        executor.execute {
            val current = AppCore.account.get()?.username
            if (!force && current != null && current == owner && calendarUrl != null) {
                post { if (request == token) { loading = false; refresh.setBusy(false) } }
                return@execute
            }
            post { if (request == token) status.text = "正在读取校历…" }
            val result = runCatching {
                check(current != null) { "请先在设置中登录教务系统，点击前往" }
                if (!AppCore.session.ensureSession(silent = true))
                    throw cn.wyu.timetable.net.HttpEngine.SessionExpired("教务登录已失效，点击前往设置重新登录")
                val url = AcademicReadClient(AppCore.engine).calendarUrl()
                url to AppCore.cookieJar.snapshot().filter { !AppCore.cookieJar.isExpired(it) &&
                    (it.domain.removePrefix(".") == "jxgl.wyu.edu.cn" || it.domain.removePrefix(".") == "wyu.edu.cn") }
            }
            post {
                if (request != token || !isAttachedToWindow) return@post
                loading = false; refresh.setBusy(false)
                if (AppCore.account.get()?.username != current) { clear(); load(false); return@post }
                if (owner != current) clear()
                owner = current
                result.onSuccess { (url, cookies) ->
                    calendarUrl = url
                    val web = browser ?: createBrowser().also { browser = it; webHost.addView(it, LayoutParams(-1, -1)) }
                    val manager = CookieManager.getInstance()
                    manager.setAcceptThirdPartyCookies(web, false)
                    // 仅向教务域内的校历共享本应用会话，不建立 JavaScript bridge。
                    var pending = cookies.size
                    fun open() { if (request == token && isAttachedToWindow) web.loadUrl(url) }
                    if (pending == 0) open() else cookies.forEach { cookie ->
                        manager.setCookie("https://jxgl.wyu.edu.cn", "${cookie.name}=${cookie.value}; Path=${cookie.path}; Secure; HttpOnly") {
                            pending--; if (pending == 0) open()
                        }
                    }
                    status.text = "正在加载教务完整校历…"
                    status.setOnClickListener(null)
                }.onFailure {
                    status.text = it.message ?: "校历读取失败，请点击刷新重试"
                    status.setOnClickListener(if (current == null || it is cn.wyu.timetable.net.HttpEngine.SessionExpired)
                        OnClickListener { onLogin() } else null)
                }
            }
        }
    }

    @Suppress("SetJavaScriptEnabled")
    private fun createBrowser() = WebView(context).apply {
        setBackgroundColor(Color.TRANSPARENT)
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = false; settings.allowContentAccess = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.setSupportZoom(true); settings.builtInZoomControls = true; settings.displayZoomControls = false
        settings.useWideViewPort = true; settings.loadWithOverviewMode = true
        settings.mediaPlaybackRequiresUserGesture = true
        isVerticalScrollBarEnabled = false
        webViewClient = object : WebViewClient() {
            private var mainFrameFailed = false
            private fun trusted(url: Uri) = url.scheme == "https" && url.host == "jxgl.wyu.edu.cn" && url.userInfo == null
            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                if (view !== browser) return
                mainFrameFailed = false
                status.text = "正在加载教务完整校历…"; status.setOnClickListener(null)
            }
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (view !== browser) return true
                if (request.isForMainFrame && (request.url.host == "authserver.wyu.edu.cn" ||
                        request.url.path?.contains("login", ignoreCase = true) == true)) {
                    mainFrameFailed = true
                    status.text = "教务登录已失效，点击前往设置重新登录"
                    status.setOnClickListener { onLogin() }
                    return true
                }
                val allowedPath = calendarUrl?.let { Uri.parse(it).path?.substringBeforeLast('/') }.orEmpty()
                return !trusted(request.url) || request.url.path?.startsWith("$allowedPath/") != true
            }
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                if (trusted(request.url)) null else WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(byteArrayOf()))
            override fun onPageFinished(view: WebView, url: String) {
                if (view === browser && !mainFrameFailed && url == calendarUrl) {
                    status.text = "教务完整校历 · 可双指缩放"; status.setOnClickListener(null)
                }
            }
            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
                if (view === browser && request.isForMainFrame) {
                    mainFrameFailed = true; status.text = "校历加载失败，请点击刷新重试"
                    status.setOnClickListener(null)
                }
            }
            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                if (view === browser && request.isForMainFrame) {
                    mainFrameFailed = true; status.text = "校历暂时无法访问，请稍后刷新重试"
                    status.setOnClickListener(null)
                }
            }
        }
        applyWebTheme(this)
    }

    private fun applyWebTheme(web: WebView) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING))
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(web.settings, night)
    }

    fun retheme(fraction: Float, from: Boolean, to: Boolean) {
        heading.setTextColor(palette.color(R.color.on_surface, fraction, from, to))
        status.setTextColor(palette.color(R.color.on_surface_muted, fraction, from, to))
        refresh.retheme(fraction, from, to)
        if (fraction == 1f) { night = to; browser?.let(::applyWebTheme) }
    }

    private fun clear() { browser?.stopLoading(); webHost.removeAllViews(); browser?.destroy(); browser = null; calendarUrl = null }
    override fun onDetachedFromWindow() { token++; loading = false; clear(); super.onDetachedFromWindow() }
}
