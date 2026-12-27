package com.starsyria.smarttv

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.*
import kotlin.concurrent.thread

/** الشاشة الرئيسية: كل مربع يفتح وظيفة حقيقية في التطبيق */
class HomeActivity : Activity() {
  private val prefs by lazy { getSharedPreferences("app", MODE_PRIVATE) }
  private fun dp(v: Int) = Ui.px(this, v)

  override fun onCreate(saved: Bundle?) {
    super.onCreate(saved)
    Sites.seed(this)
    window.statusBarColor = Color.BLACK
    window.navigationBarColor = Color.BLACK
    val page = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL; layoutDirection = View.LAYOUT_DIRECTION_RTL
      setPadding(dp(10), dp(8), dp(10), dp(16))
    }
    val head = FrameLayout(this)
    head.addView(Header(this), FrameLayout.LayoutParams(-1, -1))
    head.addView(Ui.chip(this, "☰") { settings() }, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START))
    page.addView(head, LinearLayout.LayoutParams(-1, 0, 2.6f).apply { height = 0 })
    head.minimumHeight = dp(120)
    // الارتفاعات نسب من الشاشة فتلائم أي حجم، وعلى الشاشات الصغيرة جداً يبقى تمرير بسيط
    fun row(height: Int, vararg tiles: View) = LinearLayout(this).also { r ->
      tiles.forEach { r.addView(it, LinearLayout.LayoutParams(0, -1, 1f).apply { setMargins(dp(6), dp(6), dp(6), dp(6)) }) }
      r.minimumHeight = dp(height * 55 / 100)
      page.addView(r, LinearLayout.LayoutParams(-1, 0, height / 100f))
    }
    row(110, tile("live", "قنوات مباشرة", "رياضة · أخبار · أطفال", 68) { browse(Playlist.LIVE) })
    row(150, tile("movie", "أفلام", "عربية وأجنبية") { browse(Playlist.MOVIE) },
      tile("series", "مسلسلات", "حسب القسم والنوع") { browse(Playlist.SERIES) })
    row(150, tile("youtube", "يوتيوب", "تصنيفات وبحث") { youtube() },
      tile("web", "المواقع", "رياضة · أخبار · فن") { siteCats() })
    row(100, tile("fav", "المفضلة", "اضغط مطولاً على قناة", 44) { browse(Playlist.LIVE, "fav") },
      tile("recent", "الأخيرة", "آخر ما شاهدت", 44) { browse(Playlist.LIVE, "recent") })
    row(100, tile("pack", "الباقات", "إضافة وتعديل وتحديث", 44) { browse(Playlist.LIVE, "packages") })
    setContentView(ScrollView(this).apply {
      background = Ui.background(); fitsSystemWindows = true; isFillViewport = true; addView(page, FrameLayout.LayoutParams(-1, -1))
    })
  }

  private fun tile(icon: String, title: String, sub: String, size: Int = 56, go: () -> Unit) = LinearLayout(this).apply {
    val wide = size != 56
    orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
    gravity = Gravity.CENTER
    background = Ui.glass(context); isFocusable = true; isClickable = true
    setOnClickListener { go() }
    addView(ImageView(context).apply { setImageDrawable(Icon(context, icon, size)) })
    addView(LinearLayout(context).apply {
      orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(6), dp(14), 0)
      listOf(Triple(title, 18f, 0xFFFFB347.toInt()), Triple(sub, 12f, 0x99FFFFFF.toInt())).forEach { (t, s, color) ->
        addView(TextView(context).apply {
          text = t; textSize = s; setTextColor(color)
          gravity = if (wide) Gravity.START else Gravity.CENTER
          if (s > 14f) typeface = Typeface.DEFAULT_BOLD
        }, LinearLayout.LayoutParams(if (wide) -2 else -1, -2))
      }
    }, LinearLayout.LayoutParams(-2, -2))
  }

  private fun browse(type: Int, action: String = "") = startActivity(
    Intent(this, MainActivity::class.java).putExtra("type", type).putExtra("action", action))

  private fun pick(title: String, names: List<String>, done: (Int) -> Unit) {
    AlertDialog.Builder(this).setTitle(title).setItems(names.toTypedArray()) { _, i -> done(i) }.show()
  }

  private fun ask(title: String, hints: List<String>, values: List<String>, done: (List<String>) -> Unit) {
    val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 16, 40, 0) }
    val fields = hints.mapIndexed { i, h -> EditText(this).apply { hint = h; setSingleLine(); setText(values[i]); box.addView(this) } }
    AlertDialog.Builder(this).setTitle(title).setView(box)
      .setPositiveButton("موافق") { _, _ -> done(fields.map { it.text.toString().trim() }) }
      .setNegativeButton("إلغاء", null).show()
  }

  private fun youtube() {
    val q = listOf("أفلام عربية كاملة", "أفلام أجنبية مترجمة", "مسلسلات عربية", "ملخص مباريات", "أخبار مباشر", "وثائقي عربي", "برامج أطفال")
    pick("يوتيوب", listOf("🔍 بحث") + q) { i ->
      fun open(s: String) = startActivity(Intent(this, YouTubeActivity::class.java).putExtra("q", s))
      if (i == 0) ask("بحث في يوتيوب", listOf("اكتب هنا"), listOf("")) { open(it[0]) } else open(q[i - 1])
    }
  }

  private fun siteCats() = pick("تصنيفات المواقع", Sites.CATS) { sites(Sites.CATS[it]) }

  private fun sites(cat: String) {
    val items = Sites.list(this).filter { Sites.cat(it) == cat }
    pick(cat, items.map { it.optString("name") } + "➕ إضافة موقع") { i ->
      if (i == items.size) editSite(cat, null) else {
        val o = items[i]
        pick(o.optString("name"), listOf("فتح", "تعديل", "حذف")) { n ->
          when (n) {
            0 -> startActivity(Intent(this, SiteActivity::class.java)
              .putExtra("name", o.optString("name")).putExtra("url", o.optString("url")))
            1 -> editSite(cat, o.optString("url"))
            else -> { Sites.save(this, Sites.list(this).filter { it.optString("url") != o.optString("url") }); sites(cat) }
          }
        }
      }
    }
  }

  private fun editSite(cat: String, old: String?) {
    val o = Sites.list(this).firstOrNull { it.optString("url") == old }
    ask(if (o == null) "إضافة موقع" else "تعديل موقع", listOf("الاسم", "الرابط"),
      listOf(o?.optString("name").orEmpty(), old.orEmpty())) { (name, url) ->
      if (url.isEmpty()) return@ask
      if (old != null) Sites.save(this, Sites.list(this).filter { it.optString("url") != old })
      Sites.add(this, url, name, cat); sites(cat)
    }
  }

  private fun choose(title: String, key: String, names: List<String>, values: List<Any>) = pick(title, names) { i ->
    val e = prefs.edit()
    when (val v = values[i]) { is Int -> e.putInt(key, v); is Boolean -> e.putBoolean(key, v); else -> e.putString(key, v.toString()) }
    if (key == "scale") e.remove("scale_p").remove("scale_l")
    e.apply()
    Toast.makeText(this, "تم الحفظ", Toast.LENGTH_SHORT).show()
  }

  private fun settings() = pick("الإعدادات",
    listOf("الترجمة", "الترجمة المباشرة (المجانية)", "الترجمة بالذكاء", "إعدادات المشغل", "مزوّدو الذكاء", "الباقات", "توفير الإنترنت", "التشغيل في الخلفية", "حول")) { i ->
    when (i) {
      0 -> pick("الترجمة", listOf("لغة الترجمة المفضلة", "حجم نص الترجمة الذكية", "لونه", "موقعه")) { n ->
        when (n) {
          0 -> choose("اللغة", "sublang", listOf("العربية", "الإنكليزية", "الفرنسية", "التركية"), listOf("ar", "en", "fr", "tr"))
          1 -> choose("الحجم", "size", listOf("صغير", "متوسط", "كبير", "كبير جداً"), listOf(15, 20, 26, 34))
          2 -> choose("اللون", "color", listOf("أبيض", "أصفر", "أخضر", "سماوي"),
            listOf(-1, 0xFFFFEB3B.toInt(), 0xFF69F0AE.toInt(), 0xFF40C4FF.toInt()))
          else -> choose("الموقع", "pos", listOf("أسفل", "وسط", "أعلى"), listOf(0, 1, 2))
        }
      }
      1 -> directSettings()
      2 -> choose("تشغيل الترجمة الذكية تلقائياً", "ai_auto", listOf("نعم", "لا"), listOf(true, false))
      3 -> pick("المشغل", listOf("أبعاد الصورة", "اتجاه الشاشة")) { n ->
        if (n == 0) Toast.makeText(this, "اضبط العرض من زري ⛶ العرض و 🎚 ضبط داخل المشغل، ويُحفظ لكل وضع", Toast.LENGTH_LONG).show()
        else choose("الاتجاه", "landscape", listOf("تلقائي", "أفقي دائماً"), listOf(false, true))
      }
      4 -> ProviderMenu(this).show()
      5 -> browse(Playlist.LIVE, "packages")
      6 -> choose("توفير الإنترنت (أخف جودة وتخزين أكبر)", "saver", listOf("تشغيل", "إيقاف"), listOf(true, false))
      7 -> choose("استمرار الصوت عند الخروج من التطبيق", "bg", listOf("تشغيل", "إيقاف"), listOf(true, false))
      else -> AlertDialog.Builder(this).setTitle("Star Smart TV").setMessage("Star Syria\nstarsyria2500@gmail.com").show()
    }
  }

  /** الترجمة المباشرة المجانية: تثبيت النموذج وفحصه من الإعدادات (بدون تشغيل اللاعب) */
  private fun directSettings() {
    val installed = DirectTranslator.verifyModel(this)
    pick("الترجمة المباشرة (المجانية)", listOf(
      if (installed) "✓ النموذج مثبّت وجاهز" else "✗ النموذج غير مثبّت",
      "تثبيت / تحديث النموذج", "التحقق من النموذج", "حذف النموذج", "معلومات",
      "تغيير النموذج (الحالي: " + when (DirectTranslator.selected(this)) {
        DirectTranslator.WHISPER -> "Whisper (الأدق)"
        DirectTranslator.LIGHT -> "خفيف"
        DirectTranslator.PHONE -> "محرك الهاتف"
        else -> "متدفق كبير"
      } + ")",
      "تمييز المتحدثين: " + if (DirectTranslator.speakersOn(this)) "مفعّل ✓" else "متوقف"
    )) { i ->
      when (i) {
        0 -> Toast.makeText(this,
          if (installed) "النموذج مثبّت على الجهاز وجاهز، استخدم الترجمة المباشرة من المشغل"
          else "لم يتم تثبيت النموذج بعد. اختر «تثبيت / تحديث النموذج»", Toast.LENGTH_LONG).show()
        1 -> installModelDialog()
        2 -> verifyModelDialog()
        3 -> deleteModel()
        5 -> chooseModel()
        6 -> toggleSpeakers()
        else -> AlertDialog.Builder(this).setTitle("الترجمة المباشرة (المجانية)")
          .setMessage("ترجمة صوتية مباشرة مجانية بالكامل على الجهاز:\n\n• التفريغ الصوتي لحظي ومباشر على الجهاز (sherpa-onnx).\n• لا تحتاج شبكة أثناء التشغيل بعد التثبيت.\n• الخفيف (57 م.ب): للشاشات، يفهم الكلام الإنجليزي فقط.\n• الكبير (259 م.ب): متعدد اللغات، للأجهزة القوية.\n• المزوّدون الحاليون يظلون كخيار ثانٍ.\n\nثبّت النموذج من هنا، ثم شغّله من قائمة «ترجمة AI» في المشغل.").show()
      }
    }
  }

  private fun toggleSpeakers() {
    if (DirectTranslator.speakersOn(this)) { DirectTranslator.setSpeakers(this, false); return directSettings() }
    val dlg = AlertDialog.Builder(this).setTitle("تمييز المتحدثين").setMessage("جارٍ التجهيز…").setCancelable(false).show()
    var last = ""
    kotlin.concurrent.thread {
      val ok = DirectTranslator.ensureSpeaker(this) { m -> last = m; runOnUiThread { dlg.setMessage(m.replace("النموذج", "نموذج المتحدث")) } }
      runOnUiThread {
        if (isDestroyed) return@runOnUiThread
        dlg.dismiss()
        if (ok) DirectTranslator.setSpeakers(this, true)
        else Toast.makeText(this, last, Toast.LENGTH_LONG).show()
        directSettings()
      }
    }
  }

  private fun chooseModel() {
    pick("اختر النموذج", listOf("خفيف: إنجليزي فقط، 57 م.ب (للشاشات)", "كبير: متعدد اللغات، 259 م.ب", "Whisper: جمل كاملة، الأدق للأفلام، 208 م.ب", "محرك الهاتف (تجريبي، إنجليزي، أندرويد 13+)")) { i ->
      DirectTranslator.select(this, when (i) { 0 -> DirectTranslator.LIGHT; 1 -> DirectTranslator.BIG; 2 -> DirectTranslator.WHISPER; else -> DirectTranslator.PHONE })
      if (i == 3) requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), 5)
      if (i in 1..2 && android.os.Build.SUPPORTED_64_BIT_ABIS.isEmpty())
        Toast.makeText(this, "هذا الجهاز 32 بت: يعمل عليه النموذج الخفيف فقط", Toast.LENGTH_LONG).show()
      directSettings()
    }
  }

  /** تثبيت/تحديث النموذج مع عرض تقدم واضح */
  private fun installModelDialog() {
    val dlg = android.app.ProgressDialog(this)
    dlg.setTitle("تثبيت النموذج")
    dlg.setMessage("جارٍ التحضير…")
    dlg.setCancelable(false)
    dlg.show()
    window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    val ctx = this
    var last = ""
    thread {
      val ok = DirectTranslator.installModel(ctx) { m ->
        last = m
        runOnUiThread { dlg.setMessage(m) }
      }
      runOnUiThread {
        dlg.dismiss()
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (ok) {
          Toast.makeText(ctx, "تم تثبيت النموذج بنجاح. شغّل الترجمة المباشرة من المشغل.", Toast.LENGTH_LONG).show()
          directSettings()
        } else {
          AlertDialog.Builder(ctx).setTitle("تعذّر تثبيت النموذج").setMessage(last)
            .setPositiveButton("حسناً", null).show()
        }
      }
    }
  }

  /** التحقق من أن النموذج مثبّت وسليم */
  private fun verifyModelDialog() {
    val ok = DirectTranslator.verifyModel(this)
    AlertDialog.Builder(this).setTitle("التحقق من النموذج")
      .setMessage(if (ok) "✓ النموذج مثبّت وسليم على الجهاز.\n\nيمكنك شغّل الترجمة المباشرة من قائمة «ترجمة AI» في المشغل."
      else "✗ النموذج غير مثبّت أو غير سليم.\n\nاختر «تثبيت / تحديث النموذج» لتثبيته.").show()
  }

  /** حذف النموذج فقط (لا يلمس باقات/مزوّدين) */
  private fun deleteModel() {
    AlertDialog.Builder(this).setTitle("حذف النموذج")
      .setMessage("سيتم حذف نموذج الترجمة المباشرة فقط (المختار حالياً).\n\nباقاتك ومزوّداتك لا تتأثر. هل تريد المتابعة؟")
      .setPositiveButton("حذف") { _, _ ->
        thread {
          DirectTranslator.modelDir(this).deleteRecursively()
          runOnUiThread {
            Toast.makeText(this, "تم حذف النموذج.", Toast.LENGTH_SHORT).show()
            directSettings()
          }
        }
      }
      .setNegativeButton("إلغاء", null).show()
  }
}

/** نجمة في الوسط واسم التطبيق حولها على شكل نصف دائرة */
private class Header(c: Context) : View(c) {
  private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = 0xFFFF9F1C.toInt(); textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD
  }
  override fun onDraw(canvas: Canvas) {
    val d = resources.displayMetrics.density
    val x = width / 2f
    // التصميم الأصلي ارتفاعه 176dp وعرضه 330dp، ويتكيف مع المساحة المتاحة
    val k = minOf(height / (176 * d), width / (330 * d), 1.6f)
    canvas.save()
    canvas.translate(0f, (height - 176 * d * k) / 2f)
    canvas.scale(k, k, x, 0f)
    val y = 112 * d
    val glow = Paint().apply { shader = RadialGradient(x, y, 130 * d, 0x55FF8A00, 0, Shader.TileMode.CLAMP) }
    canvas.drawCircle(x, y, 130 * d, glow)
    p.textSize = 26 * d; p.letterSpacing = 0.12f
    val arc = Path().apply { addArc(RectF(x - 76 * d, y - 76 * d, x + 76 * d, y + 76 * d), 180f, 180f) }
    canvas.drawTextOnPath("STAR SMART TV", arc, 0f, 0f, p)
    val star = Path()
    for (i in 0 until 10) {
      val r = (if (i % 2 == 0) 46 else 20) * d
      val a = Math.toRadians(-90.0 + i * 36)
      val px = x + r * Math.cos(a).toFloat()
      val py = y + r * Math.sin(a).toFloat()
      if (i == 0) star.moveTo(px, py) else star.lineTo(px, py)
    }
    star.close()
    p.setShadowLayer(18 * d, 0f, 0f, p.color)
    canvas.drawPath(star, p)
    p.clearShadowLayer()
    canvas.restore()
    p.textSize = 11 * d; p.letterSpacing = 0.4f
    canvas.drawText("STAR SYRIA", x, 168 * d, p)
  }
  init { setLayerType(LAYER_TYPE_SOFTWARE, null) }
}
