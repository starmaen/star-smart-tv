package com.starsyria.smarttv

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.*
import androidx.media3.common.*
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.media3.ui.TrackSelectionDialogBuilder
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.Charset
import kotlin.concurrent.thread

object Queue { var items = listOf<Item>(); val alts = HashMap<String, List<String>>() }

class PlayerActivity : Activity() {
  private var player: ExoPlayer? = null
  private lateinit var view: PlayerView
  private lateinit var drawer: ListView
    private var stream: String? = null
  private var referer = ""
  private var subs = listOf<Uri>()
  private var position = 0L
  private var links = listOf<String>()
  private var link = 0
  private var current = 0
  private val sleep = Runnable { finish() }
  private val stalled = Runnable { if (player?.playbackState == Player.STATE_BUFFERING) failover() }
  private var request = 0
  private lateinit var caption: TextView
  private val prefs by lazy { getSharedPreferences("app", MODE_PRIVATE) }
  private val translator = LiveTranslator({ Providers.translateAny(this, it) }) { t -> runOnUiThread { showCaption(t) } }
  private val hideCaption = Runnable { caption.visibility = View.GONE }

  override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
    referer = intent.getStringExtra("referer").orEmpty()
    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR
    if (prefs.getBoolean("landscape", false)) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    view = PlayerView(this).apply { setShowSubtitleButton(true) }
    val bar = LinearLayout(this)
    fun add(label: String, action: () -> Unit) = bar.addView(Ui.chip(this, label) { action() })
    add("↩ الرئيسية") { Screen.home(this) }
    add("☰ القائمة") {
      drawer.visibility = if (drawer.visibility == View.VISIBLE) View.GONE else View.VISIBLE
      if (drawer.visibility == View.VISIBLE) drawer.requestFocus()
    }
    add("الترجمة") { subtitleMenu() }
    add("ترجمة AI") { aiMenu() }
    add("الجودة") { tracks("الجودة", C.TRACK_TYPE_VIDEO) }
    add("⛶ العرض") { nextLevel() }
    applyLevel()
    fun saverLabel() = if (prefs.getBoolean("saver", true)) "📶 توفير ✓" else "📶 توفير ✗"
    bar.addView(Ui.chip(this, saverLabel()) { chip ->
      val on = !prefs.getBoolean("saver", true)
      prefs.edit().putBoolean("saver", on).apply()
      chip.text = saverLabel()
      player?.let { it.trackSelectionParameters = it.trackSelectionParameters.buildUpon().setForceLowestBitrate(on).build() }
    })
    add("⏮ السابق") { step(-1) }
    add("التالي ⏭") { step(1) }
    add("⏲ نوم") {
      val minutes = listOf(15, 30, 60, 90, 0)
      choose("إيقاف التشغيل بعد", arrayOf("15 دقيقة", "30 دقيقة", "ساعة", "ساعة ونصف", "إلغاء المؤقت")) { i ->
        caption.removeCallbacks(sleep)
        if (minutes[i] > 0) caption.postDelayed(sleep, minutes[i] * 60_000L)
        Toast.makeText(this, if (minutes[i] > 0) "تم ضبط المؤقت" else "أُلغي المؤقت", Toast.LENGTH_SHORT).show()
      }
    }
    add("تدوير") {
      requestedOrientation = if (resources.configuration.orientation == 2)
        ActivityInfo.SCREEN_ORIENTATION_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }
    val scroll = HorizontalScrollView(this).apply { addView(bar) }
    view.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { scroll.visibility = it })

    drawer = ListView(this).apply { setBackgroundColor(0xEE0B0704.toInt()); visibility = View.GONE }
    drawer.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, Queue.items.map { it.name })
    drawer.setOnItemClickListener { _, _, i, _ -> drawer.visibility = View.GONE; select(i) }

    val root = FrameLayout(this)
    root.addView(view)
    root.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or2, ob ->
      if (r - l != or2 - ol || b - t != ob - ot) applyLevel()
    }
    root.addView(drawer, FrameLayout.LayoutParams(Ui.px(this, 260), -1, Gravity.START).apply { topMargin = Ui.px(this@PlayerActivity, 56) })
    root.addView(scroll, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
    caption = TextView(this).apply {
      gravity = Gravity.CENTER; setShadowLayer(6f, 0f, 0f, 0xFF000000.toInt())
      setBackgroundColor(0x88000000.toInt()); setPadding(24, 12, 24, 12); visibility = View.GONE
    }
    root.addView(caption)
    styleCaption()
    setContentView(root)
    select(intent.getIntExtra("index", 0))
    if (prefs.getBoolean("ai_auto", false) && Providers.ready(this).isNotEmpty()) enableAi()
  }

  // مستوى مستقل لكل وضع، ويُطبَّق على إطار الفيديو الحقيقي عبر أوضاع المشغل الأصلية
  private fun sideways() = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
  private fun key() = if (sideways()) "scale_l" else "scale_p"
  private fun level() = prefs.getInt(key(), prefs.getInt("scale", if (sideways()) 2 else 0)).coerceIn(0, 3)

  /** أقصى تكبير مقبول: أفقياً قص خفيف، وعمودياً أكبر لأن الفيديو العريض صغير في الشاشة الطولية */
  private fun cover(): Float {
    val v = player?.videoSize ?: return 1f
    val host = view.parent as? View ?: return 1f
    if (v.width == 0 || v.height == 0 || host.width == 0 || host.height == 0) return 1f
    val a = v.width.toFloat() / v.height
    val s = host.width.toFloat() / host.height
    return minOf(maxOf(a / s, s / a), if (sideways()) 1.35f else 1.9f)
  }

  // التكبير الحقيقي: نكبّر إطار الفيديو نفسه (أكبر من الشاشة ومتمركز) ونبقيه بنسبة أبعاده،
  // أما "تمديد" فيملأ الشاشة كلها بتغيير النسبة
  private fun applyLevel() {
    val host = view.parent as? View ?: return
    if (host.width == 0 || host.height == 0) return
    val l = level()
    val c = cover()
    val z = when (l) { 1 -> 1 + (c - 1) / 2; 2 -> c; else -> 1f }
    view.resizeMode = if (l == 3) AspectRatioFrameLayout.RESIZE_MODE_FILL else AspectRatioFrameLayout.RESIZE_MODE_FIT
    val w = (host.width * z).toInt()
    val h = (host.height * z).toInt()
    val p = view.layoutParams
    if (p == null || p.width != w || p.height != h)
      view.layoutParams = FrameLayout.LayoutParams(w, h, Gravity.CENTER)
  }

  private fun nextLevel() {
    val n = (level() + 1) % 4
    prefs.edit().putInt(key(), n).apply()
    applyLevel()
    Toast.makeText(this, listOf("ملائم (العرض كاملاً)", "موسّع", "ملء (قص من الجانبين)", "تمديد كامل (يغيّر الأبعاد)")[n], Toast.LENGTH_SHORT).show()
  }

  override fun onConfigurationChanged(config: android.content.res.Configuration) {
    super.onConfigurationChanged(config)
    applyLevel()
    Screen.immersive(this, true)
  }

  private fun styleCaption() {
    caption.textSize = prefs.getInt("size", 20).toFloat()
    caption.setTextColor(prefs.getInt("color", -1))
    val at = listOf(Gravity.BOTTOM, Gravity.CENTER_VERTICAL, Gravity.TOP)[prefs.getInt("pos", 0)]
    caption.layoutParams = FrameLayout.LayoutParams(-2, -2, at or Gravity.CENTER_HORIZONTAL).apply {
      val m = Ui.px(this@PlayerActivity, 64); setMargins(24, m, 24, m)
    }
  }

  private fun showCaption(text: String) {
    caption.removeCallbacks(hideCaption)
    caption.text = text
    caption.visibility = if (text.isBlank()) View.GONE else View.VISIBLE
    caption.postDelayed(hideCaption, 9000)
  }

  private fun choose(title: String, names: Array<String>, done: (Int) -> Unit) {
    AlertDialog.Builder(this).setTitle(title).setItems(names) { _, i -> done(i) }.show()
  }

  private fun aiMenu() {
    val toggle = if (translator.enabled) "إيقاف الترجمة" else "تشغيل الترجمة"
    choose("ترجمة AI", arrayOf(toggle, "المزوّدون (فحص واختيار)", "حجم النص", "لون النص", "موقع النص")) { i ->
      when (i) {
        0 -> if (translator.enabled) { translator.enabled = false; showCaption("") } else enableAi()
        1 -> ProviderMenu(this).show()
        2 -> choose("الحجم", arrayOf("صغير", "متوسط", "كبير", "كبير جداً")) {
          prefs.edit().putInt("size", listOf(15, 20, 26, 34)[it]).apply(); styleCaption() }
        3 -> choose("اللون", arrayOf("أبيض", "أصفر", "أخضر", "سماوي")) {
          prefs.edit().putInt("color", listOf(-1, 0xFFFFEB3B.toInt(), 0xFF69F0AE.toInt(), 0xFF40C4FF.toInt())[it]).apply()
          styleCaption() }
        4 -> choose("الموقع", arrayOf("أسفل", "وسط", "أعلى")) { prefs.edit().putInt("pos", it).apply(); styleCaption() }
      }
    }
  }

  private fun enableAi() {
    if (Providers.ready(this).isEmpty()) { ProviderMenu(this).show(); return }
    translator.enabled = true
    showCaption("الترجمة تعمل… يظهر النص بعد عدة ثوانٍ")
  }

  private fun tracks(label: String, kind: Int) {
    player?.let { TrackSelectionDialogBuilder(this, label, it, kind).build().show() }
  }

  private fun select(index: Int) {
    val item = Queue.items.getOrNull(index) ?: return finish()
    val id = ++request
    savePosition()
    current = index
    stream = null; subs = emptyList(); position = 0
    Shelf.recent(this, item)
    links = Queue.alts[item.url] ?: listOf(item.url); link = 0
    caption.removeCallbacks(stalled)
    showCaption("")
    player?.stop()
    player?.clearMediaItems()
    if (!item.url.startsWith("ia:")) { start(links[0]); return }
    Toast.makeText(this, "جارٍ فتح ${item.name}…", Toast.LENGTH_SHORT).show()
    thread {
      val key = item.url.drop(3)
      val videos = runCatching { Archive.videos(key) }.getOrDefault(emptyList())
      val found = runCatching { Archive.subtitles(key).map { Uri.parse(it) } }.getOrDefault(emptyList())
      runOnUiThread {
        if (id != request || isFinishing) return@runOnUiThread
        subs = found
        when (videos.size) {
          0 -> Toast.makeText(this, "لا يوجد ملف قابل للتشغيل", Toast.LENGTH_LONG).show()
          1 -> start(videos[0].second)
          else -> AlertDialog.Builder(this).setTitle(item.name)
            .setItems(videos.map { it.first }.toTypedArray()) { _, i -> start(videos[i].second) }.show()
        }
      }
    }
  }

  private fun failover(): Boolean {
    if (link + 1 >= links.size) return false
    Toast.makeText(this, "الرابط ضعيف، جارٍ تجربة رابط آخر…", Toast.LENGTH_SHORT).show()
    position = 0
    start(links[++link])
    return true
  }

  private fun step(by: Int) {
    val n = Queue.items.size
    if (n > 0) select((current + by + n) % n)
  }

  // الأفلام والمسلسلات تُستأنف من حيث توقفت (البث المباشر لا يُحفظ)
  private fun savePosition() {
    val p = player ?: return
    val url = stream ?: return
    if (p.isCurrentMediaItemLive || p.duration <= 0) return
    val at = p.currentPosition
    val e = prefs.edit()
    if (at > p.duration - 60_000) e.remove("at:$url") else if (at > 60_000) e.putLong("at:$url", at)
    e.apply()
  }

  private fun start(url: String) {
    stream = url
    if (position == 0L) {
      position = prefs.getLong("at:$url", 0)
      if (position > 0) Toast.makeText(this, "متابعة من حيث توقفت", Toast.LENGTH_SHORT).show()
    }
    prepare()
  }

  private fun prepare() {
    val p = player ?: return
    val url = stream ?: return
    val configs = subs.map { uri ->
      val name = uri.lastPathSegment.orEmpty().lowercase()
      val arabic = uri.scheme == "file" || "arabic" in name || Regex("[._ -]ara?[._ -]").containsMatchIn(name)
      MediaItem.SubtitleConfiguration.Builder(uri)
        .setMimeType(if (name.endsWith(".vtt")) MimeTypes.TEXT_VTT else MimeTypes.APPLICATION_SUBRIP)
        .setLanguage(if (arabic) "ar" else "und")
        .setLabel(if (arabic) "العربية" else uri.lastPathSegment)
        .build()
    }
    p.setMediaItem(MediaItem.Builder().setUri(url).setSubtitleConfigurations(configs).build())
    p.seekTo(position)
    p.prepare()
    p.play()
  }

  private fun subtitleMenu() {
    AlertDialog.Builder(this).setTitle("الترجمة")
      .setItems(arrayOf("اختيار من الترجمات المتوفرة", "تحميل ملف ترجمة SRT من الجهاز")) { _, i ->
        if (i == 0) tracks("الترجمة", C.TRACK_TYPE_TEXT)
        else startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT)
          .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 1)
      }.show()
  }

  override fun onActivityResult(code: Int, result: Int, data: Intent?) {
    val uri = data?.data ?: return
    if (code != 1 || result != RESULT_OK) return
    try {
      val bytes = contentResolver.openInputStream(uri)!!.use { it.readBytes() }
      // ملفات عربية كثيرة بترميز Windows-1256 فنحوّلها إلى UTF-8
      val text = try { Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString() }
        catch (e: Exception) { String(bytes, Charset.forName("windows-1256")) }
      val vtt = text.trimStart('\uFEFF').startsWith("WEBVTT")
      val file = File(cacheDir, if (vtt) "local.vtt" else "local.srt")
      file.writeText(text)
      subs = listOf(Uri.fromFile(file))
      player?.let { if (!it.isCurrentMediaItemLive && it.currentPosition > 0) position = it.currentPosition }
      prepare()
    } catch (e: Exception) {
      Toast.makeText(this, "تعذّرت قراءة الملف", Toast.LENGTH_LONG).show()
    }
  }

  override fun onStart() {
    super.onStart()
    val renderers = object : DefaultRenderersFactory(this) {
      override fun buildAudioSink(context: Context, enableFloatOutput: Boolean,
          enableAudioTrackPlaybackParams: Boolean): AudioSink =
        DefaultAudioSink.Builder(context)
          .setAudioProcessors(arrayOf<AudioProcessor>(TeeAudioProcessor(translator))).build()
    }
        val http = androidx.media3.datasource.DefaultHttpDataSource.Factory()
      .setUserAgent("Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36")
    // ترويسات الموقع الأصلي (المرجع والكوكيز والمتصفح) حتى لا يرفض الخادم الطلب
    val headers = HashMap<String, String>()
    if (referer.isNotBlank()) headers["Referer"] = referer
    intent.getStringExtra("cookie")?.takeIf { it.isNotBlank() }?.let { headers["Cookie"] = it }
    intent.getStringExtra("ua")?.takeIf { it.isNotBlank() }?.let { http.setUserAgent(it) }
    if (headers.isNotEmpty()) http.setDefaultRequestProperties(headers)
    val p = ExoPlayer.Builder(this, renderers)
      .setMediaSourceFactory(androidx.media3.exoplayer.source.DefaultMediaSourceFactory(this).setDataSourceFactory(http))
      .setLoadControl(androidx.media3.exoplayer.DefaultLoadControl.Builder().apply {
        if (prefs.getBoolean("saver", true)) setBufferDurationsMs(30_000, 90_000, 4_000, 8_000)
      }.build())
      .build()
    player = p
    view.player = p
    p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setPreferredTextLanguage(prefs.getString("sublang", "ar")).setForceLowestBitrate(prefs.getBoolean("saver", true)).build()
    p.addListener(object : Player.Listener {
      override fun onVideoSizeChanged(size: androidx.media3.common.VideoSize) { applyLevel() }
      override fun onPlaybackStateChanged(state: Int) {
        caption.removeCallbacks(stalled)
        if (state == Player.STATE_BUFFERING) caption.postDelayed(stalled, 25_000)
      }
      override fun onPlayerError(error: PlaybackException) {
        if (failover()) return
        Toast.makeText(this@PlayerActivity, "تعذّر التشغيل: ${error.errorCodeName}", Toast.LENGTH_LONG).show()
      }
    })
    prepare()
  }

  override fun onDestroy() {
    caption.removeCallbacks(sleep)
    super.onDestroy()
  }

  override fun onStop() {
    savePosition()
    caption.removeCallbacks(stalled)
    player?.let {
      if (it.mediaItemCount > 0) position = if (it.isCurrentMediaItemLive) 0 else it.currentPosition
      it.release()
    }
    player = null
    super.onStop()
  }

  @Deprecated("Deprecated in Java")
  override fun onBackPressed() {
    if (drawer.visibility == View.VISIBLE) drawer.visibility = View.GONE else super.onBackPressed()
  }

  override fun onWindowFocusChanged(focus: Boolean) {
    super.onWindowFocusChanged(focus)
    if (focus) Screen.immersive(this, true)
  }
}
