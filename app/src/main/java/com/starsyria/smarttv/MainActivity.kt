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
  private var all = listOf<Item>()
  private var shown = listOf<Item>()
  private var type = Playlist.LIVE
  private var group: String? = null
  private var request = 0
  private val tabs = ArrayList<TextView>()
  private lateinit var groupChip: TextView
  private lateinit var search: EditText
  private lateinit var list: ListView
  private lateinit var status: TextView
  private val prefs by lazy { getSharedPreferences("app", MODE_PRIVATE) }

  override fun onCreate(saved: Bundle?) {
    super.onCreate(saved)
    window.statusBarColor = 0xFF1B4F8F.toInt()
    val root = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL; fitsSystemWindows = true; background = Ui.background()
    }
    val bar = LinearLayout(this)
    listOf("مباشر", "أفلام", "مسلسلات").forEachIndexed { i, t ->
      val c = Ui.chip(this, t) { type = i; group = null; filter() }
      tabs.add(c); bar.addView(c)
    }
    groupChip = Ui.chip(this, "") { pickGroup() }
    bar.addView(groupChip)
    bar.addView(Ui.chip(this, "الباقات") { packages() })
    bar.addView(Ui.chip(this, "حول") {
      AlertDialog.Builder(this).setTitle("Star Smart TV")
        .setMessage("Star Syria\nstarsyria2500@gmail.com").show()
    })
    val scroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(bar) }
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
    list = ListView(this).apply { divider = null }
    list.setOnItemClickListener { _, _, i, _ -> open(shown[i]) }
    root.addView(scroll)
    root.addView(search, LinearLayout.LayoutParams(-1, -2).apply { setMargins(16, 4, 16, 0) })
    root.addView(status)
    root.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
    setContentView(root)
    load(false)
  }

  private fun play(url: String, name: String) =
    startActivity(Intent(this, PlayerActivity::class.java).putExtra("url", url).putExtra("name", name))

  private fun open(item: Item) {
    if (!item.url.startsWith("ia:")) { play(item.url, item.name); return }
    status.text = "جارٍ فتح ${item.name}…"
    thread {
      val v = runCatching { Archive.videos(item.url.drop(3)) }.getOrDefault(emptyList())
      runOnUiThread {
        if (isFinishing) return@runOnUiThread
        status.text = ""
        when (v.size) {
          0 -> Toast.makeText(this, "لا يوجد ملف قابل للتشغيل", Toast.LENGTH_LONG).show()
          1 -> play(v[0].second, item.name)
          else -> AlertDialog.Builder(this).setTitle(item.name)
            .setItems(v.map { it.first }.toTypedArray()) { _, i -> play(v[i].second, v[i].first) }.show()
        }
      }
    }
  }

  private fun saved(): JSONArray = JSONArray(prefs.getString("packs", "[]"))

  private fun packages() {
    val a = saved()
    val names = listOf("المجانية") + (0 until a.length()).map { a.getJSONObject(it).getString("name") }
    AlertDialog.Builder(this).setTitle("الباقات")
      .setItems(names.toTypedArray()) { _, i ->
        prefs.edit().putString("active", if (i == 0) freeList else a.getJSONObject(i - 1).getString("url")).apply()
        group = null; load(false)
      }
      .setPositiveButton("إضافة") { _, _ -> addPackage() }
      .setNeutralButton("تحديث") { _, _ -> load(true) }
      .setNegativeButton("حذف الحالية") { _, _ ->
        val active = prefs.getString("active", freeList)
        val kept = JSONArray()
        for (i in 0 until a.length()) if (a.getJSONObject(i).getString("url") != active) kept.put(a.get(i))
        prefs.edit().putString("packs", kept.toString()).remove("active").apply()
        load(false)
      }.show()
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
    val source = prefs.getString("active", freeList)!!
    val id = ++request
    all = emptyList(); filter()
    status.text = "جارٍ التحميل…"
    thread {
      var error: String? = null
      val items = ArrayList<Item>()
      try {
        val cache = File(filesDir, "p${source.hashCode()}.m3u")
        if (refresh || !cache.exists()) {
          val text = Archive.get(source)
          if ("#EXTINF" !in text) error("الرابط ليس قائمة M3U")
          cache.writeText(text)
        }
        items.addAll(Playlist.parse(cache))
      } catch (e: Throwable) { error = e.message }
      publish(id, items.toList(), error, "جارٍ تحميل مكتبة الأفلام…")
      val library = Archive.library()
      publish(id, items + library, error, if (library.isEmpty()) "تعذّر تحميل المكتبة المجانية" else "")
    }
  }

  private fun publish(id: Int, items: List<Item>, error: String?, note: String) = runOnUiThread {
    if (id != request) return@runOnUiThread
    all = items; filter()
    val e = if (error != null) "تعذّر تحميل الباقة: $error  " else ""
    status.text = "$e${shown.size} عنصر  $note"
  }

  private fun pickGroup() {
    val g = listOf("الكل") + all.filter { it.type == type }.map { it.group }.distinct().sorted()
    AlertDialog.Builder(this).setTitle("التصنيف")
      .setItems(g.toTypedArray()) { _, i -> group = if (i == 0) null else g[i]; filter() }.show()
  }

  private fun filter() {
    tabs.forEachIndexed { i, c -> c.isSelected = i == type }
    groupChip.text = "${group ?: "كل التصنيفات"} ▾"
    val q = search.text.toString()
    shown = all.filter { it.type == type && (group == null || it.group == group) && it.name.contains(q, true) }
    list.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, shown.map { it.name })
    status.text = "${shown.size} عنصر"
  }
}
