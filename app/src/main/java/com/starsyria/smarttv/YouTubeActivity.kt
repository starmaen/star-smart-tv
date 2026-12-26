package com.starsyria.smarttv

import android.annotation.SuppressLint
import android.app.Activity
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import android.webkit.*
import android.widget.*

/** تصفح يوتيوب الرسمي داخل التطبيق */
class YouTubeActivity : Activity() {
  private lateinit var web: WebView
  private lateinit var page: LinearLayout
  private lateinit var root: FrameLayout
  private var full: View? = null
  private var fit: View? = null
  private var fullDone: WebChromeClient.CustomViewCallback? = null
  private lateinit var caption: TextView
  private var translating = false
  private val hide = Runnable { caption.visibility = View.GONE }
  private val direct = DirectTranslator({ Providers.translateText(this, it) }) { t -> runOnUiThread { say(t) } }

  private fun say(t: String) {
    caption.removeCallbacks(hide)
    // عمودياً: تحت الفيديو مباشرة (شريط يوتيوب 48dp ثم إطار 16:9)
    val portrait = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT
    caption.layoutParams = (caption.layoutParams as FrameLayout.LayoutParams).apply {
      if (portrait && fullDone == null) {
        gravity = android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL
        topMargin = web.top + (48 * resources.displayMetrics.density).toInt() + web.width * 9 / 16
        bottomMargin = 0
      } else {
        gravity = android.view.Gravity.BOTTOM or android.view.Gravity.CENTER_HORIZONTAL
        topMargin = 0; bottomMargin = 80
      }
    }
    caption.text = t; caption.visibility = View.VISIBLE; caption.bringToFront()
    caption.postDelayed(hide, (1500L + 60L * t.length).coerceAtMost(6000L))
  }

  private fun toggle() {
    if (translating) return stop("أُوقفت الترجمة")
    if (android.os.Build.VERSION.SDK_INT < 29) return say("ترجمة يوتيوب تحتاج أندرويد 10 أو أحدث")
    if (!DirectTranslator.hasModel(this)) return say("ثبّت النموذج أولاً من: الإعدادات ← الترجمة المباشرة")
    if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED)
      return requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), 5)
    val m = getSystemService(android.media.projection.MediaProjectionManager::class.java)
    runCatching { startActivityForResult(m.createScreenCaptureIntent(), 6) }.onFailure { say("هذا الجهاز لا يدعم الالتقاط") }
  }

  private fun stop(msg: String) {
    translating = false
    stopService(android.content.Intent(this, CaptureService::class.java))
    direct.release()
    say(msg)
  }

  override fun onRequestPermissionsResult(code: Int, p: Array<out String>, r: IntArray) {
    if (code == 5 && r.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED) toggle()
  }

  override fun onActivityResult(code: Int, result: Int, data: android.content.Intent?) {
    if (code != 6 || result != RESULT_OK || data == null) return
    translating = true
    say("جارٍ تجهيز الترجمة…")
    kotlin.concurrent.thread {
      val ok = direct.prepare(this) { m -> runOnUiThread { say(m) } }
      runOnUiThread {
        if (ok && translating && !isDestroyed) {
          CaptureService.sink = direct; CaptureService.data = data
          CaptureService.onError = { say(it) }
          startForegroundService(android.content.Intent(this, CaptureService::class.java))
          say("الترجمة تعمل… شغّل الفيديو")
        }
      }
    }
  }

  @SuppressLint("SetJavaScriptEnabled")
  override fun onCreate(saved: Bundle?) {
    super.onCreate(saved)
    root = FrameLayout(this)
    page = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL; fitsSystemWindows = true; background = Ui.background()
    }
    val bar = LinearLayout(this)
    bar.addView(Ui.chip(this, "↩ الرئيسية") { Screen.home(this) })
    listOf("مسلسلات عربية كاملة", "أفلام عربية كاملة", "أفلام أجنبية مترجمة", "مسلسلات أجنبية مترجمة",
      "دراما قصيرة مترجمة", "رسوم متحركة بالعربية").forEach { q -> bar.addView(Ui.chip(this, q) { find(q) }) }
    bar.addView(Ui.chip(this, "🌐 ترجمة مباشرة") { toggle() }, 1)
    val input = EditText(this).apply {
      hint = "ابحث في يوتيوب"; setSingleLine(); imeOptions = EditorInfo.IME_ACTION_SEARCH
      setTextColor(-1); setHintTextColor(0xAAFFFFFF.toInt()); background = Ui.glass(context)
      setPadding(Ui.px(context, 16), Ui.px(context, 10), Ui.px(context, 16), Ui.px(context, 10))
      setOnEditorActionListener { v, _, _ -> find(v.text.toString()); true }
    }
    web = WebView(this)
    web.settings.javaScriptEnabled = true
    web.settings.domStorageEnabled = true
    web.webViewClient = object : WebViewClient() {
      // روابط التطبيقات الخارجية (intent) تبقى خارج العرض
      override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = r.url.scheme != "https"
    }
    web.webChromeClient = object : WebChromeClient() {
      override fun onShowCustomView(view: View, callback: CustomViewCallback) {
        full = view; fullDone = callback
        page.visibility = View.GONE
        root.addView(view, FrameLayout.LayoutParams(-1, -1))
        view.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> Screen.web(v, Screen.level(this@YouTubeActivity)) }
        val button = Ui.chip(this@YouTubeActivity, "⛶ العرض") { Screen.next(this@YouTubeActivity); Screen.web(view, Screen.level(this@YouTubeActivity)) }
        val group = LinearLayout(this@YouTubeActivity).apply {
          addView(Ui.chip(this@YouTubeActivity, "↩ الرئيسية") { Screen.home(this@YouTubeActivity) }); addView(button); alpha = 0.6f
        }
        fit = group
        caption.bringToFront()
        root.addView(group, FrameLayout.LayoutParams(-2, -2, android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL))
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        Screen.immersive(this@YouTubeActivity, true)
      }
      override fun onHideCustomView() = closeFull()
    }
    page.addView(HorizontalScrollView(this).apply { addView(bar) })
    page.addView(input)
    page.addView(web, LinearLayout.LayoutParams(-1, 0, 1f))
    root.addView(page)
    caption = TextView(this).apply {
      setTextColor(-1); textSize = 18f; gravity = android.view.Gravity.CENTER
      setBackgroundColor(0xAA000000.toInt()); setPadding(24, 12, 24, 12); visibility = View.GONE
    }
    root.addView(caption, FrameLayout.LayoutParams(-2, -2, android.view.Gravity.BOTTOM or android.view.Gravity.CENTER_HORIZONTAL).apply { bottomMargin = 80 })
    setContentView(root)
    find(intent.getStringExtra("q").orEmpty().ifBlank { "مسلسلات عربية كاملة" })
  }

  private fun find(q: String) = web.loadUrl("https://m.youtube.com/results?search_query=${Uri.encode(q)}")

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
  override fun onDestroy() { if (translating) stop(""); web.destroy(); super.onDestroy() }
}
