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
  override fun onDestroy() { web.destroy(); super.onDestroy() }
}
