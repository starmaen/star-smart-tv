package com.starsyria.smarttv

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import android.webkit.*
import android.widget.*

/** تصفح أي موقع أفلام يضيفه المستخدم داخل التطبيق، والتقاط روابط البث لتشغيلها في مشغل التطبيق */
class SiteActivity : Activity() {
  private lateinit var web: WebView
  private lateinit var page: LinearLayout
  private lateinit var root: FrameLayout
  private lateinit var title: TextView
  private lateinit var playChip: TextView
  private var full: View? = null
  private var fit: View? = null
  private var fullDone: WebChromeClient.CustomViewCallback? = null
  private val found = LinkedHashSet<String>()
  private val prefs by lazy { getSharedPreferences("app", MODE_PRIVATE) }
  private val ads = Regex("(doubleclick|adserver|/ads?/|preroll|vast|imasdk|googlesyndication|analytics|banner)", RegexOption.IGNORE_CASE)
  private var siteName = ""

  @SuppressLint("SetJavaScriptEnabled")
  override fun onCreate(saved: Bundle?) {
    super.onCreate(saved)
    siteName = intent.getStringExtra("name").orEmpty()
    val start = intent.getStringExtra("url").orEmpty()
    root = FrameLayout(this)
    page = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL; fitsSystemWindows = true; background = Ui.background()
    }
    val bar = LinearLayout(this)
    bar.addView(Ui.chip(this, "↩ الرئيسية") { Screen.home(this) })
    bar.addView(Ui.chip(this, "◀ رجوع") { if (web.canGoBack()) web.goBack() })
    bar.addView(Ui.chip(this, "⟳ تحديث") { web.reload() })
    playChip = Ui.chip(this, "▶ تشغيل في مشغل التطبيق") { playPending() }
    playChip.visibility = View.GONE
    bar.addView(playChip)
    fun autoLabel() = if (prefs.getBoolean("site_auto", false)) "⚡ تلقائي ✓" else "⚡ تلقائي ✗"
    bar.addView(Ui.chip(this, autoLabel()) { chip ->
      prefs.edit().putBoolean("site_auto", !prefs.getBoolean("site_auto", false)).apply()
      chip.text = autoLabel()
    })
    title = TextView(this).apply {
      setTextColor(-1); textSize = 13f
      setPadding(Ui.px(context, 12), Ui.px(context, 8), Ui.px(context, 12), Ui.px(context, 8))
      text = siteName
    }
    val input = EditText(this).apply {
      hint = "رابط صفحة أو بحث"; setSingleLine(); imeOptions = EditorInfo.IME_ACTION_GO
      setTextColor(-1); setHintTextColor(0xAAFFFFFF.toInt()); background = Ui.glass(context)
      setPadding(Ui.px(context, 16), Ui.px(context, 10), Ui.px(context, 16), Ui.px(context, 10))
      setOnEditorActionListener { v, _, _ -> go(v.text.toString().trim()); true }
    }
    web = WebView(this)
    web.settings.javaScriptEnabled = true
    web.settings.domStorageEnabled = true
    web.settings.databaseEnabled = true
    web.settings.loadWithOverviewMode = true
    web.settings.useWideViewPort = true
    web.settings.mediaPlaybackRequiresUserGesture = false
    web.webViewClient = object : WebViewClient() {
      override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
        val u = r.url
        if (u.scheme != "http" && u.scheme != "https") return true
        if (isMedia(u.toString())) { offer(u.toString()); return true }
        return false
      }

      override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? {
        val u = r.url?.toString().orEmpty()
        if (isMedia(u)) offer(u)
        return null
      }

      override fun onPageStarted(v: WebView, url: String, icon: android.graphics.Bitmap?) {
        found.clear(); playChip.visibility = View.GONE
      }

      override fun onPageFinished(v: WebView, url: String) {
        scan()
        title.text = v.title?.take(60)?.ifBlank { siteName } ?: siteName
      }
    }
    web.webChromeClient = object : WebChromeClient() {
      override fun onShowCustomView(view: View, callback: CustomViewCallback) {
        full = view; fullDone = callback
        page.visibility = View.GONE
        root.addView(view, FrameLayout.LayoutParams(-1, -1))
        view.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> Screen.web(v, Screen.level(this@SiteActivity)) }
        val button = Ui.chip(this@SiteActivity, "⛶ العرض") { Screen.next(this@SiteActivity); Screen.web(view, Screen.level(this@SiteActivity)) }
        val group = LinearLayout(this@SiteActivity).apply {
          addView(Ui.chip(this@SiteActivity, "↩ الرئيسية") { Screen.home(this@SiteActivity) }); addView(button); alpha = 0.6f
        }
        fit = group
        root.addView(group, FrameLayout.LayoutParams(-2, -2, android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL))
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        Screen.immersive(this@SiteActivity, true)
      }
      override fun onHideCustomView() = closeFull()
    }
    page.addView(HorizontalScrollView(this).apply { addView(bar) })
    page.addView(title)
    page.addView(input)
    page.addView(web, LinearLayout.LayoutParams(-1, 0, 1f))
    root.addView(page)
    setContentView(root)
    if (start.isNotBlank()) web.loadUrl(Sites.normalize(start))
  }

  private fun isMedia(u: String): Boolean {
    val s = u.lowercase()
    return s.contains(".m3u8") || s.contains(".mpd") || s.contains(".mp4")
  }

  // يقرأ روابط الفيديو المباشرة من عناصر video و source في الصفحة (وبعد انتظار تحميل المشغل)
  private fun scan(times: Int = 6) {
    if (times == 0) return
    web.evaluateJavascript("(function(){var r=[];document.querySelectorAll('video,source').forEach(function(e){var s=e.currentSrc||e.src;if(s&&s.indexOf('http')==0)r.push(s)});return r.join('\\n')})()") { v ->
      v?.trim('"')?.split("\\n")?.filter { it.startsWith("http") && !it.contains("blob:") }?.forEach { offer(it) }
    }
    web.postDelayed({ scan(times - 1) }, 3000)
  }

  private fun offer(url: String) {
    if (ads.containsMatchIn(url) || !found.add(url)) return
    runOnUiThread {
      playChip.visibility = View.VISIBLE
      playChip.text = if (found.size > 1) "▶ تشغيل في مشغل التطبيق (${found.size})" else "▶ تشغيل في مشغل التطبيق"
      if (found.size == 1 && prefs.getBoolean("site_auto", false)) play(url)
    }
  }

  private fun playPending() {
    val all = found.toList().reversed()
    when {
      all.isEmpty() -> return
      all.size == 1 -> play(all[0])
      else -> AlertDialog.Builder(this).setTitle("اختر الرابط")
        .setItems(all.map { Uri.parse(it).let { u -> (u.host ?: "") + "/…" + (u.lastPathSegment ?: "").takeLast(28) } }.toTypedArray()) { _, i -> play(all[i]) }
        .show()
    }
  }

  private fun play(url: String) {
    val pageUrl = web.url.orEmpty()
    val label = title.text?.toString()?.ifBlank { siteName } ?: siteName
    Queue.items = listOf(Item(label, "", url, Playlist.MOVIE))
    startActivity(Intent(this, PlayerActivity::class.java)
      .putExtra("index", 0)
      .putExtra("referer", pageUrl)
      .putExtra("cookie", CookieManager.getInstance().getCookie(url) ?: CookieManager.getInstance().getCookie(pageUrl))
      .putExtra("ua", web.settings.userAgentString))
  }

  private fun go(text: String) {
    if (text.isBlank()) return
    val u = when {
      text.startsWith("http://") || text.startsWith("https://") -> text
      text.contains(".") && !text.contains(" ") -> "https://$text"
      else -> "https://www.google.com/search?q=${Uri.encode(text)}"
    }
    web.loadUrl(u)
  }

  private fun closeFull() {
    val v = full ?: return
    full = null
    root.removeView(v)
    page.visibility = View.VISIBLE
    fullDone?.onCustomViewHidden()
    requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    fit?.let { root.removeView(it) }
    Screen.immersive(this, false)
    Screen.refreshInsets(root)
  }

  override fun onConfigurationChanged(c: android.content.res.Configuration) {
    super.onConfigurationChanged(c)
    Screen.refreshInsets(root)
  }

  override fun onWindowFocusChanged(focus: Boolean) {
    super.onWindowFocusChanged(focus)
    if (focus && full != null) Screen.immersive(this, true)
  }

  @Deprecated("Deprecated in Java")
  override fun onBackPressed() {
    when {
      full != null -> closeFull()
      web.canGoBack() -> web.goBack()
      else -> super.onBackPressed()
    }
  }

  override fun onPause() { web.onPause(); super.onPause() }
  override fun onResume() { super.onResume(); web.onResume() }
  override fun onDestroy() { web.destroy(); super.onDestroy() }
}
