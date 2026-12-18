package com.starsyria.smarttv

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.concurrent.thread

class MainActivity : Activity() {
  private val freeList = "https://iptv-org.github.io/iptv/languages/ara.m3u"
  private val foreignList = "https://iptv-org.github.io/iptv/languages/eng.m3u"
  private val smartList = "https://raw.githubusercontent.com/starmaen/star-smart-tv/main/smart/smart.m3u"
  private var all = listOf<Item>()
  private var shown = listOf<Item>()
  private var type = Playlist.LIVE
  private var group: String? = null
  private var shelf: String? = null
  private var request = 0
  private val tabs = ArrayList<TextView>()
    private var section = 0
  private var genre: String? = null
  private var channel: String? = null
  private val sectionChips = ArrayList<TextView>()
  private val genreChips = ArrayList<TextView>()
  private val channelChips = ArrayList<TextView>()
  private lateinit var sectionRow: LinearLayout
  private lateinit var genreRow: LinearLayout
  private lateinit var channelRow: LinearLayout
  private lateinit var filters: LinearLayout
  private lateinit var groupChip: TextView
  private lateinit var search: EditText
  private lateinit var list: ListView
  private lateinit var status: TextView
  private val prefs by lazy { getSharedPreferences("app", MODE_PRIVATE) }

  override fun onCreate(saved: Bundle?) {
    super.onCreate(saved)
    window.statusBarColor = 0xFF000000.toInt()
    type = intent.getIntExtra("type", Playlist.LIVE)
    shelf = intent.getStringExtra("action")?.takeIf { it == "fav" || it == "recent" }
    val root = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL; fitsSystemWindows = true; background = Ui.background()
    }
    val bar = LinearLayout(this)
    bar.addView(Ui.chip(this, "↩") { Screen.home(this) })
    listOf("مباشر", "أفلام", "مسلسلات").forEachIndexed { i, t ->
            val c = Ui.chip(this, t) { shelf = null; type = i; group = null; channel = null; filter() }
      tabs.add(c); bar.addView(c)
    }
        bar.addView(Ui.chip(this, "▶ يوتيوب") {
      startActivity(Intent(this, YouTubeActivity::class.java).putExtra("q", youtubeQuery()))
    })
    bar.addView(Ui.chip(this, "🎬 مواقع الأفلام") { sitesMenu() })
    groupChip = Ui.chip(this, "") { pickGroup() }
    bar.addView(groupChip)
    bar.addView(Ui.chip(this, "🩺 فحص") { healthMenu() })
    bar.addView(Ui.chip(this, "⭐ المفضلة") { shelf = "fav"; filter() })
    bar.addView(Ui.chip(this, "🕘 الأخيرة") { shelf = "recent"; filter() })
    bar.addView(Ui.chip(this, "الباقات") { packages() })
    bar.addView(Ui.chip(this, "حول") {
      AlertDialog.Builder(this).setTitle("Star Smart TV")
        .setMessage("Star Syria\nstarsyria2500@gmail.com").show()
    })
    val scroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(bar) }
        sectionRow = LinearLayout(this)
    Classify.sections.forEachIndexed { i, t ->
      val c = Ui.chip(this, t) { section = i; filter() }
      sectionChips.add(c); sectionRow.addView(c)
    }
    genreRow = LinearLayout(this)
    (listOf("كل الأنواع") + Classify.genres.map { it.first } + "منوعات").forEachIndexed { i, t ->
      val c = Ui.chip(this, t) { genre = if (i == 0) null else t; filter() }
      genreChips.add(c); genreRow.addView(c)
    }
    channelRow = LinearLayout(this)
    (listOf("كل الفئات") + ChannelClassifier.categories).forEachIndexed { i, t ->
      val c = Ui.chip(this, t) { channel = if (i == 0) null else t; filter() }
      channelChips.add(c); channelRow.addView(c)
    }
    filters = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    listOf(sectionRow, genreRow, channelRow).forEach { row ->
      filters.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(row) })
    }
    search = EditText(this).apply {
      hint = "بحث"; setSingleLine(); background = Ui.glass(context)
      setTextColor(-1); setHintTextColor(0xAAFFFFFF.toInt())
      setPadding(Ui.px(context, 16), Ui.px(context, 10), Ui.px(context, 16), Ui.px(context, 10))
    }
    search.addTextChangedListener(object : TextWatcher {
      override fun afterTextChanged(s: Editable?) = filter()
      override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
      override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
    })
    status = TextView(this).apply { setTextColor(-1); setPadding(32, 12, 32, 4) }
    list = ListView(this).apply { divider = null; dividerHeight = Ui.px(context, 6); setPadding(16, 0, 16, 0) }
    list.setOnItemClickListener { _, _, i, _ -> open(i) }
    list.setOnItemLongClickListener { _, _, i, _ ->
      val added = Shelf.toggle(this, shown[i])
      Toast.makeText(this, if (added) "أضيفت إلى المفضلة ⭐" else "حذفت من المفضلة", Toast.LENGTH_SHORT).show()
      if (shelf == "fav") filter()
      true
    }
    root.addView(scroll)
    root.addView(search, LinearLayout.LayoutParams(-1, -2).apply { setMargins(16, 4, 16, 0) })
    root.addView(filters)
    root.addView(status)
    root.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
    setContentView(root)
    load(false)
    intent.data?.let { if (saved == null) importFile(it) }
    if (saved == null && intent.getStringExtra("action") == "packages") packages()
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    intent.data?.let { importFile(it) }
  }

  override fun onActivityResult(code: Int, result: Int, data: Intent?) {
    if (code == 1 && result == RESULT_OK) data?.data?.let { importFile(it) }
  }

  private fun importFile(uri: Uri) {
    status.text = "جارٍ استيراد الملف…"
    thread {
      try {
        val title = runCatching {
          contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull() ?: "باقة من الجهاز"
        val bytes = contentResolver.openInputStream(uri)!!.use { it.readBytes() }
        val text = try {
          Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString()
        } catch (e: Exception) { String(bytes, java.nio.charset.Charset.forName("windows-1256")) }
        val file = "local${System.currentTimeMillis()}.m3u"
        File(filesDir, file).writeText(text)
        if (Playlist.parse(File(filesDir, file)).isEmpty()) {
          File(filesDir, file).delete(); error("الملف ليس قائمة M3U")
        }
        runOnUiThread {
          val a = saved().put(JSONObject().put("name", title).put("url", "file:$file"))
          prefs.edit().putString("packs", a.toString()).putString("active", "file:$file").apply()
          group = null; load(false)
        }
      } catch (e: Throwable) {
        runOnUiThread { status.text = "تعذّر الاستيراد: ${e.message}" }
      }
    }
  }

  private fun youtubeQuery(): String {
    val typed = search.text.toString()
    if (typed.isNotBlank() || type == Playlist.LIVE) return typed
    val kind = if (type == Playlist.MOVIE) "أفلام" else "مسلسلات"
    val lang = when (section) { 1 -> "عربية"; 2, 3 -> "أجنبية مترجمة"; 4 -> "أجنبية"; else -> "" }
    return "$kind ${genre.orEmpty()} $lang كاملة"
  }

  private fun open(index: Int) {
    Queue.items = shown
    startActivity(Intent(this, PlayerActivity::class.java).putExtra("index", index))
  }

  private fun saved(): JSONArray = JSONArray(prefs.getString("packs", "[]"))

  private fun packages() {
    val a = saved()
    val names = listOf("⭐ Smart (ثابتة)", "قنوات عربية مجانية", "قنوات أجنبية مجانية") + (0 until a.length()).map { a.getJSONObject(it).getString("name") } + "✏️ تعديل الحالية"
    AlertDialog.Builder(this).setTitle("الباقات")
      .setItems(names.toTypedArray()) { _, i ->
        if (i == names.size - 1) { editPackage(); return@setItems }
        val url = when (i) { 0 -> smartList; 1 -> freeList; 2 -> foreignList; else -> a.getJSONObject(i - 3).getString("url") }
        prefs.edit().putString("active", url).apply()
        group = null; load(false)
      }
      .setPositiveButton("إضافة") { _, _ ->
        AlertDialog.Builder(this).setTitle("إضافة باقة")
          .setItems(arrayOf("رابط M3U أو Xtream", "ملف من الجهاز")) { _, i ->
            if (i == 0) addPackage() else startActivityForResult(
              Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 1)
          }.show()
      }
      .setNeutralButton("تحديث") { _, _ -> load(true) }
      .setNegativeButton("حذف الحالية") { _, _ ->
        val active = prefs.getString("active", smartList)
        val kept = JSONArray()
        for (i in 0 until a.length()) if (a.getJSONObject(i).getString("url") != active) kept.put(a.get(i))
        prefs.edit().putString("packs", kept.toString()).remove("active").apply()
        load(false)
      }.show()
  }

  private fun editPackage() {
    val a = saved()
    val active = prefs.getString("active", smartList)
    val o = (0 until a.length()).map { a.getJSONObject(it) }.firstOrNull { it.getString("url") == active }
    if (o == null) { Toast.makeText(this, "اختر باقة أضفتها أولاً", Toast.LENGTH_SHORT).show(); return }
    val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 16, 40, 0) }
    fun field(v: String) = EditText(this).apply { setText(v); setSingleLine(); box.addView(this) }
    val name = field(o.getString("name"))
    val url = field(o.getString("url"))
    AlertDialog.Builder(this).setTitle("تعديل الباقة").setView(box)
      .setPositiveButton("حفظ") { _, _ ->
        val u = url.text.toString().trim()
        if (u.isEmpty()) return@setPositiveButton
        o.put("name", name.text.toString().trim()).put("url", u)
        prefs.edit().putString("packs", a.toString()).putString("active", u).apply()
        group = null; load(true)
      }.setNegativeButton("إلغاء", null).show()
  }

  private fun addPackage() {
    val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 16, 40, 0) }
    fun field(h: String) = EditText(this).apply { hint = h; setSingleLine(); box.addView(this) }
    val name = field("اسم الباقة")
    val url = field("رابط M3U أو عنوان سيرفر Xtream")
    val user = field("اسم المستخدم (Xtream فقط)")
    val pass = field("كلمة المرور (Xtream فقط)")
    AlertDialog.Builder(this).setTitle("إضافة باقة").setView(box)
      .setPositiveButton("حفظ") { _, _ ->
        var u = url.text.toString().trim()
        if (u.isEmpty()) return@setPositiveButton
        val n = user.text.toString().trim()
        if (n.isNotEmpty()) u = "${u.trimEnd('/')}/get.php?username=${Uri.encode(n)}" +
          "&password=${Uri.encode(pass.text.toString().trim())}&type=m3u_plus&output=m3u8"
        val title = name.text.toString().trim().ifEmpty { "باقة ${saved().length() + 1}" }
        val a = saved().put(JSONObject().put("name", title).put("url", u))
        prefs.edit().putString("packs", a.toString()).putString("active", u).apply()
        group = null; load(false)
      }.setNegativeButton("إلغاء", null).show()
  }

  private fun load(refresh: Boolean) {
    val source = prefs.getString("active", smartList)!!
    val id = ++request
    all = emptyList(); filter()
    status.text = "جارٍ التحميل…"
    thread {
      var error: String? = null
      val items = ArrayList<Item>()
      try {
        val local = source.startsWith("file:")
        val cache = File(filesDir, if (local) source.drop(5) else "p${source.hashCode()}.m3u")
        if (!local && (refresh || !cache.exists() || System.currentTimeMillis() - cache.lastModified() > 12 * 3600_000L)) {
          try {
            val text = Archive.get(source)
            if ("#EXTINF" !in text) error("الرابط ليس قائمة M3U")
            cache.writeText(text)
          } catch (e: Exception) {
            if (!cache.exists()) {
              // نسخة مدمجة من Smart تعمل حتى لو تعذّر الوصول إلى GitHub
              if (source != smartList) throw e
              assets.open("smart.m3u").use { i -> cache.outputStream().use { i.copyTo(it) } }
              cache.setLastModified(0)
            }
          }
        }
        items.addAll(Playlist.parse(cache))
      } catch (e: Throwable) { error = e.message }
      val old = Archive.cached(this)
      publish(id, items + old, error, if (old.isEmpty()) "جارٍ تحميل مكتبة الأفلام…" else "")
      val library = Archive.library(this, refresh)
      publish(id, items + library, error, if (library.isEmpty()) "تعذّر تحميل المكتبة المجانية" else "")
    }
  }

  private fun publish(id: Int, items: List<Item>, error: String?, note: String) = runOnUiThread {
    if (id != request) return@runOnUiThread
    all = items; filter()
    val e = if (error != null) "تعذّر تحميل الباقة: $error  " else ""
    status.text = "$e${shown.size} عنصر  $note"
  }

  private var checking = false

  private fun healthMenu() {
    AlertDialog.Builder(this).setTitle("فاحص القنوات")
      .setItems(arrayOf("فحص المعروضة (أول 100)", "إظهار القنوات المخفية")) { _, i ->
        if (i == 1) { Health.reset(this); filter() } else checkShown()
      }.show()
  }

  private fun checkShown() {
    if (checking) return
    val channels = shown.filter { it.type == Playlist.LIVE }.take(100).map { Queue.alts[it.url] ?: listOf(it.url) }
    if (channels.isEmpty()) { Toast.makeText(this, "الفحص للقنوات المباشرة", Toast.LENGTH_SHORT).show(); return }
    checking = true
    thread {
      val bad = Health.check(applicationContext, channels) { n ->
        runOnUiThread { status.text = "جارٍ الفحص $n من ${channels.size}…" }
      }
      runOnUiThread {
        checking = false
        filter()
        Toast.makeText(this, if (bad < 0) "فشلت كلها، تحقق من الإنترنت" else "أُخفيت $bad قناة معطلة", Toast.LENGTH_LONG).show()
      }
    }
  }

  private fun pickGroup() {
    val items = all.filter { it.type == type }
    val g = listOf("الكل") + items.map { it.library }.filter { it.isNotEmpty() }.distinct() +
      items.map { it.group }.distinct().sorted()
    AlertDialog.Builder(this).setTitle("النوع أو المكتبة")
      .setItems(g.toTypedArray()) { _, i -> group = if (i == 0) null else g[i]; filter() }.show()
  }

    private fun sitesMenu() {
    val items = Sites.list(this)
    val names = items.map { it.optString("name") } + "➕ إضافة موقع"
    AlertDialog.Builder(this).setTitle("مواقع الأفلام")
      .setItems(names.toTypedArray()) { _, i ->
        if (i < items.size) openSite(items[i]) else addSite()
      }
      .setNeutralButton("حذف موقع") { _, _ -> removeSite() }
      .show()
  }

  private fun openSite(o: JSONObject) {
    startActivity(Intent(this, SiteActivity::class.java)
      .putExtra("name", o.optString("name"))
      .putExtra("url", o.optString("url")))
  }

  private fun addSite() {
    val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 16, 40, 0) }
    fun field(h: String) = EditText(this).apply { hint = h; setSingleLine(); box.addView(this) }
    val name = field("اسم الموقع (اختياري)")
    val url = field("رابط الموقع (https://...)")
    AlertDialog.Builder(this).setTitle("إضافة موقع").setView(box)
      .setPositiveButton("حفظ") { _, _ ->
        val u = url.text.toString().trim()
        if (u.isEmpty()) return@setPositiveButton
        openSite(Sites.add(this, u, name.text.toString()))
      }.setNegativeButton("إلغاء", null).show()
  }

  private fun removeSite() {
    val items = Sites.list(this)
    if (items.isEmpty()) return
    AlertDialog.Builder(this).setTitle("حذف موقع")
      .setItems(items.map { it.optString("name") }.toTypedArray()) { _, i ->
        val kept = items.toMutableList().also { it.removeAt(i) }
        Sites.save(this, kept)
      }.show()
  }

  private fun filter() {
    tabs.forEachIndexed { i, c -> c.isSelected = i == type }
    groupChip.text = "${group ?: "كل التصنيفات"} ▾"
    val q = search.text.toString()
        val vod = type != Playlist.LIVE
    // في «مباشر» نعرض صف فئات القنوات فقط، وفي الأفلام/المسلسلات نعرض صفَّي القسم والنوع
    filters.visibility = android.view.View.VISIBLE
    sectionRow.visibility = if (vod) android.view.View.VISIBLE else android.view.View.GONE
    genreRow.visibility = if (vod) android.view.View.VISIBLE else android.view.View.GONE
    channelRow.visibility = if (vod) android.view.View.GONE else android.view.View.VISIBLE
    sectionChips.forEachIndexed { i, c -> c.isSelected = i == section }
    genreChips.forEachIndexed { i, c -> c.isSelected = if (i == 0) genre == null else c.text == genre }
    channelChips.forEachIndexed { i, c -> c.isSelected = if (i == 0) channel == null else c.text == channel }
        shown = all.filter {
      it.type == type &&
        (if (vod) ((section == 0 || it.section == section) && (genre == null || it.genre == genre))
         else (channel == null || it.channel == channel)) &&
        (group == null || it.group == group || it.library == group) &&
        it.name.contains(q, true)
    }
    if (shelf == null && !vod) shown = Shelf.merge(this, shown)
    val dead = Health.dead(this)
    if (shelf == null && !vod && dead.isNotEmpty())
      shown = shown.filter { i -> (Queue.alts[i.url] ?: listOf(i.url)).any { it !in dead } }
    shelf?.let { s -> shown = Shelf.list(this, s).filter { it.name.contains(q, true) } }
    filters.visibility = if (shelf == null) android.view.View.VISIBLE else android.view.View.GONE
    if (shelf != null) tabs.forEach { it.isSelected = false }
    list.adapter = object : ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, shown.map { it.name }) {
      override fun getView(i: Int, v: android.view.View?, p: android.view.ViewGroup) =
        (super.getView(i, v, p) as TextView).apply { setTextColor(0xFFFFE0B2.toInt()); background = Ui.glass(context); textSize = 15f; gravity = android.view.Gravity.CENTER_VERTICAL; Logos.bind(this, shown[i].logo.ifEmpty {
          if (shown[i].url.startsWith("ia:")) "https://archive.org/services/img/" + shown[i].url.drop(3) else "" }, if (vod) 64 else 44)
          compoundDrawablePadding = Ui.px(context, 12)
          setCompoundDrawablesRelativeWithIntrinsicBounds(Icon(context, "play", 34), null, null, null) }
    }
    status.text = if (shown.isEmpty()) "لا يوجد محتوى هنا. أضف باقة أو جرّب زر يوتيوب" else "${shown.size} عنصر"
  }
}
