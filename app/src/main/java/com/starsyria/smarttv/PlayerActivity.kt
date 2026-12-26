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
  private val direct = DirectTranslator({ Providers.translateText(this, it) }) { t -> runOnUiThread { showCaption(t) } }
  private var directMode = false
  // يوجّه صوت المشغّل إلى الترجمة المباشرة (المجانية على الجهاز) أو إلى المزوّدين الحاليين بحسب الوضع
  private val sink = object : TeeAudioProcessor.AudioBufferSink {
    override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
      if (directMode) direct.flush(sampleRateHz, channelCount, encoding) else translator.flush(sampleRateHz, channelCount, encoding)
    }
    override fun handleBuffer(buffer: ByteBuffer) {
      if (directMode) direct.handleBuffer(buffer) else translator.handleBuffer(buffer)
    }
  }
  private val hideCaption = Runnable { caption.visibility = View.GONE }

  override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
    referer = intent.getStringExtra("referer").orEmpty()
    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    if (android.os.Build.VERSION.SDK_INT >= 33 && prefs.getBoolean("bg", true) && !prefs.getBoolean("asked_notif", false) &&
        checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED) {
      prefs.edit().putBoolean("asked_notif", true).apply()
      requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 11)
    }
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
    add("🎚 ضبط") { tune() }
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
    view.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or2, ob ->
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
  private fun prefKey(n: String) = n + (if (sideways()) "_l" else "_p")

  // إطار الفيديو الداخلي في المشغل: نغيّر حجمه وحده فتبقى أزرار التحكم والترجمة بمكانها
  private fun frame() = (0 until view.childCount).map { view.getChildAt(it) }
    .filterIsInstance<AspectRatioFrameLayout>().firstOrNull()

  private fun fitRect(): Pair<Float, Float>? {
    val v = player?.videoSize ?: return null
    if (v.width == 0 || v.height == 0 || view.width == 0 || view.height == 0) return null
    val a = v.width * v.pixelWidthHeightRatio / v.height
    val w = view.width.toFloat(); val h = view.height.toFloat()
    return if (w / h > a) (h * a) to h else w to (w / a)
  }

  // الافتراضي: أفقياً نملأ الشاشة إن كان القص قليلاً، وعمودياً نبدأ بالعرض الكامل
  private fun zoom(): Int = prefs.getInt(prefKey("zoom"), -1).takeIf { it >= 0 } ?: run {
    val (fw, fh) = fitRect() ?: return 0
    if (sideways() && maxOf(view.width / fw, view.height / fh) <= 1.4f) 100 else 0
  }
  private fun stretch() = prefs.getInt(prefKey("stretch"), 0)

  /** التكبير: يكبّر الصورة بنسبتها حتى تملأ الشاشة (قص دون تشويه). التمدد: يسد الفراغ المتبقي مع تغيير الأبعاد */
  private fun applyLevel() {
    val f = frame() ?: return
    val (fw, fh) = fitRect() ?: run { f.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT; return }
    val cw = view.width.toFloat(); val ch = view.height.toFloat()
    val s = 1 + zoom() / 100f * (maxOf(cw / fw, ch / fh) - 1)
    var w = fw * s; var h = fh * s
    val t = stretch() / 100f
    w += t * (maxOf(cw, w) - w); h += t * (maxOf(ch, h) - h)
    f.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FILL
    val lp = FrameLayout.LayoutParams(w.toInt(), h.toInt(), Gravity.CENTER)
    if (f.layoutParams.width != lp.width || f.layoutParams.height != lp.height) f.layoutParams = lp
  }

  private fun nextLevel() {
    val presets = listOf(0 to 0, 50 to 0, 100 to 0, 0 to 100)
    val n = (presets.indexOfFirst { it.first == zoom() && it.second == stretch() } + 1) % presets.size
    prefs.edit().putInt(prefKey("zoom"), presets[n].first).putInt(prefKey("stretch"), presets[n].second).apply()
    applyLevel()
    Toast.makeText(this, listOf("ملائم (العرض كاملاً)", "موسّع", "ملء (قص دون تشويه)", "تمديد كامل (يغيّر الأبعاد)")[n], Toast.LENGTH_SHORT).show()
  }

  private fun tune() {
    val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 24, 40, 8) }
    fun bar(label: String, now: Int, key: String) {
      box.addView(TextView(this).apply { text = label; setPadding(0, 16, 0, 0) })
      box.addView(SeekBar(this).apply {
        max = 100; progress = now
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
          override fun onProgressChanged(s: SeekBar, p: Int, user: Boolean) {
            if (user) { prefs.edit().putInt(prefKey(key), p).apply(); applyLevel() }
          }
          override fun onStartTrackingTouch(s: SeekBar) {}
          override fun onStopTrackingTouch(s: SeekBar) {}
        })
      })
    }
    bar("التكبير (قص الأطراف دون تشويه)", zoom(), "zoom")
    bar("التمدد (يملأ الفراغ لكنه يغيّر الأبعاد)", stretch(), "stretch")
    val d = android.app.AlertDialog.Builder(this).setTitle("ضبط العرض").setView(box).setPositiveButton("تم", null).create()
    d.show()
    d.window?.setDimAmount(0f)  // لترى الصورة أثناء الضبط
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
    // في الترجمة المباشرة تختفي الجملة بقدر وقت قراءتها حتى لا تبقى على مشهد آخر
    caption.postDelayed(hideCaption, if (directMode) (1500L + 60L * text.length).coerceAtMost(6000L) else 9000L)
  }

  private fun choose(title: String, names: Array<String>, done: (Int) -> Unit) {
    AlertDialog.Builder(this).setTitle(title).setItems(names) { _, i -> done(i) }.show()
  }

  private fun aiMenu() {
    val directLabel = if (directMode) "إيقاف الترجمة المباشرة" else "تشغيل الترجمة المباشرة (مجانية)"
    val toggle = if (translator.enabled) "إيقاف الترجمة" else "تشغيل الترجمة"
    choose("ترجمة AI", arrayOf(directLabel, toggle, "المزوّدون (فحص واختيار)", "حجم النص", "لون النص", "موقع النص")) { i ->
      when (i) {
        0 -> toggleDirect()
        1 -> if (translator.enabled) { translator.enabled = false; showCaption("") } else enableAi()
        2 -> ProviderMenu(this).show()
        3 -> choose("الحجم", arrayOf("صغير", "متوسط", "كبير", "كبير جداً")) {
          prefs.edit().putInt("size", listOf(15, 20, 26, 34)[it]).apply(); styleCaption() }
        4 -> choose("اللون", arrayOf("أبيض", "أصفر", "أخضر", "سماوي")) {
          prefs.edit().putInt("color", listOf(-1, 0xFFFFEB3B.toInt(), 0xFF69F0AE.toInt(), 0xFF40C4FF.toInt())[it]).apply()
          styleCaption() }
        5 -> choose("الموقع", arrayOf("أسفل", "وسط", "أعلى")) { prefs.edit().putInt("pos", it).apply(); styleCaption() }
      }
    }
  }

  /** التبديل بين الترجمة المباشرة المجانية (على الجهاز) والمزوّدين الحاليين كخيار ثانٍ */
  private fun toggleDirect() {
    if (directMode) {
      direct.release()
      directMode = false
      showCaption("")
      return
    }
    runDirect()
  }

  private fun runDirect() {
    // إذا لم يكن النموذج مثبّتاً، نُبلغ ونُرسله للإعدادات لتجنب تنزيل متكرر
    if (!DirectTranslator.verifyModel(this)) {
      showCaption("النموذج غير مثبّت. اذهب للإعدادات → الترجمة المباشرة → تثبيت النموذج")
      Toast.makeText(this, "ثبّت النموذج أولاً من: الإعدادات › الترجمة المباشرة", Toast.LENGTH_LONG).show()
      return
    }
    showCaption("جارٍ تجهيز الترجمة المباشرة…")
    var lastMsg = ""
    thread {
      // prepare يستخدم النموذج المثبت مسبقاً وينشئ الـ recognizer (لا يُنزّل إن كان موجوداً)
      val ok = runCatching { direct.prepare(this@PlayerActivity) { m -> lastMsg = m; runOnUiThread { showCaption(m) } } }
        .getOrDefault(false)
      runOnUiThread {
        if (ok) {
          directMode = true
          translator.enabled = false
          showCaption("الترجمة المباشرة تعمل… تظهر العربية بعد كل جملة")
        } else if (!directMode) {
          // نعرض آخر رسالة تفصيلية حقيقية (ليست الرسالة المعممة) لتسهيل التشخيص
          val msg = if (lastMsg.isNotBlank()) lastMsg else "تعذّر بدء الترجمة المباشرة: تحقق من النموذج"
          showCaption("تعذّر تشغيل الترجمة المباشرة — $msg")
        }
      }
    }
  }

  private fun enableAi() {
    if (Providers.ready(this).isEmpty()) { ProviderMenu(this).show(); return }
    if (!Providers.canTranslate(this)) {
      Toast.makeText(this, "faster-whisper للتفريغ فقط: أضف مزوّد ترجمة (Gemini أو نصي أو LibreTranslate)", Toast.LENGTH_LONG).show()
      ProviderMenu(this).show(); return
    }
    direct.release()
    directMode = false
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
      AlertDialog.Builder(this).setTitle("ملف الترجمة")
        .setPositiveButton("ترجمه إلى العربية") { _, _ -> translateSubs(text, file) }
        .setNegativeButton("عرضه كما هو") { _, _ -> useSubs(file) }.show()
    } catch (e: Exception) {
      Toast.makeText(this, "تعذّرت قراءة الملف", Toast.LENGTH_LONG).show()
    }
  }

  private fun useSubs(file: File) {
    subs = listOf(Uri.fromFile(file))
    player?.let { if (!it.isCurrentMediaItemLive && it.currentPosition > 0) position = it.currentPosition }
    prepare()
  }

  private fun translateSubs(text: String, file: File) {
    val dlg = AlertDialog.Builder(this).setTitle("ترجمة الملف").setMessage("0%").setCancelable(false).show()
    player?.pause()
    thread {
      val (out, missing) = SrtTranslator.translate(text, { Providers.translateText(this, it) }) { p ->
        runOnUiThread { dlg.setMessage("$p%") }
      }
      val ar = File(cacheDir, "ar." + file.extension)
      ar.writeText(out)
      runOnUiThread {
        if (isDestroyed) return@runOnUiThread
        dlg.dismiss(); useSubs(ar)
        if (missing > 0) Toast.makeText(this, "بقيت $missing جملة دون ترجمة (تحقق من المزوّد)", Toast.LENGTH_LONG).show()
      }
    }
  }

  override fun onStart() {
    super.onStart()
    val kept = player
    if (kept != null && Background.detached && Background.owner == System.identityHashCode(this)) {
      // عدنا إلى الشاشة والمشغّل ما زال يعمل: نكمل منه دون إعادة تحميل
      Background.detached = false
      Background.stopService(this)
      kept.trackSelectionParameters = kept.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false).build()
      applyLevel()
      return
    }
    player = null  // أي مشغّل قديم هنا أصبح محرَّراً
    if (Background.detached) Background.releaseDetached(this)  // مشغّل شاشة أخرى لا يخصنا
    val renderers = object : DefaultRenderersFactory(this) {
      override fun buildAudioSink(context: Context, enableFloatOutput: Boolean,
          enableAudioTrackPlaybackParams: Boolean): AudioSink =
        DefaultAudioSink.Builder(context)
          .setAudioProcessors(arrayOf<AudioProcessor>(TeeAudioProcessor(sink))).build()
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
      .setAudioAttributes(androidx.media3.common.AudioAttributes.Builder()
        .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
      .setHandleAudioBecomingNoisy(true)
      .setWakeMode(C.WAKE_MODE_NETWORK)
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

  override fun onPause() {
    val p = player
    // نبدأ الخدمة وهذه الشاشة ما زالت ظاهرة، وهو الوقت المسموح به لبدء خدمة أمامية
    if (p != null && !isFinishing && prefs.getBoolean("bg", true) && p.playWhenReady &&
        p.playbackState != Player.STATE_ENDED && p.playbackState != Player.STATE_IDLE)
      Background.start(this, p, Queue.items.getOrNull(current)?.name ?: "Star Smart TV")
    super.onPause()
  }

  override fun onResume() {
    super.onResume()
    if (Background.holding && !Background.detached) Background.stopService(this)
  }

  override fun onDestroy() {
    caption.removeCallbacks(sleep)
    direct.release()
    if (Background.detached && Background.owner == System.identityHashCode(this) && isFinishing) {
      Background.releaseDetached(this)  // مثلاً انتهى مؤقت النوم أثناء التشغيل في الخلفية
      player = null
    }
    super.onDestroy()
  }

  override fun onStop() {
    savePosition()
    caption.removeCallbacks(stalled)
    val p = player
    if (p != null && Background.holding && !isFinishing && prefs.getBoolean("bg", true)) {
      // نكمل الصوت ونوقف فك الفيديو لتوفير البطارية
      p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true).build()
      Background.detached = true
      Background.owner = System.identityHashCode(this)
      super.onStop()
      return
    }
    p?.let {
      if (it.mediaItemCount > 0) position = if (it.isCurrentMediaItemLive) 0 else it.currentPosition
      it.release()
    }
    player = null
    if (Background.holding) Background.stopService(this)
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
