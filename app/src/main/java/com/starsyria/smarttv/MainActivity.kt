package com.starsyria.smarttv

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.*
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

class MainActivity : Activity() {
  // قائمة عامة مجانية بالعربية من مشروع iptv-org
  private val freeList = "https://iptv-org.github.io/iptv/languages/ara.m3u"
  private var all = listOf<Item>()
  private var shown = listOf<Item>()
  private var type = Playlist.LIVE
  private var groups = listOf<String>()
  private lateinit var spinner: Spinner
  private lateinit var search: EditText
  private lateinit var list: ListView
  private lateinit var status: TextView
  private val prefs by lazy { getSharedPreferences("app", MODE_PRIVATE) }
  private val cache by lazy { File(filesDir, "list.m3u") }

  override fun onCreate(saved: Bundle?) {
    super.onCreate(saved)
    val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; fitsSystemWindows = true }
    val tabs = LinearLayout(this)
    listOf("مباشر", "أفلام", "مسلسلات").forEachIndexed { i, t ->
      tabs.addView(button(t) { type = i; refreshGroups() }, LinearLayout.LayoutParams(0, -2, 1f))
    }
    tabs.addView(button("⚙") { settings() })
    search = EditText(this).apply { hint = "بحث"; setSingleLine() }
    search.addTextChangedListener(object : TextWatcher {
      override fun afterTextChanged(s: Editable?) = filter()
      override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
      override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
    })
    spinner = Spinner(this)
    spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
      override fun onItemSelected(p: AdapterView<*>?, v: View?, i: Int, id: Long) = filter()
      override fun onNothingSelected(p: AdapterView<*>?) {}
    }
    status = TextView(this).apply { setPadding(24, 8, 24, 8) }
    list = ListView(this)
    list.setOnItemClickListener { _, _, i, _ ->
      startActivity(Intent(this, PlayerActivity::class.java)
        .putExtra("url", shown[i].url).putExtra("name", shown[i].name))
    }
    listOf(tabs, search, spinner, status).forEach { root.addView(it) }
    root.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
    setContentView(root)
    if (cache.exists()) load(null) else load(freeList)
  }

  private fun button(label: String, action: () -> Unit) =
    Button(this).apply { text = label; setOnClickListener { action() } }

  private fun settings() {
    val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 16, 40, 0) }
    fun field(h: String, key: String) = EditText(this).apply {
      hint = h; setSingleLine(); setText(prefs.getString(key, "")); box.addView(this)
    }
    val url = field("رابط M3U أو عنوان سيرفر Xtream", "url")
    val user = field("اسم المستخدم (Xtream فقط)", "user")
    val pass = field("كلمة المرور (Xtream فقط)", "pass")
    box.addView(TextView(this).apply { text = "Star Syria\nstarsyria2500@gmail.com"; setPadding(0, 24, 0, 0) })
    AlertDialog.Builder(this).setTitle("مصدر القنوات").setView(box)
      .setPositiveButton("تحميل") { _, _ ->
        val u = url.text.toString().trim()
        val n = user.text.toString().trim()
        val p = pass.text.toString().trim()
        prefs.edit().putString("url", u).putString("user", n).putString("pass", p).apply()
        val full = if (n.isEmpty()) u else
          "${u.trimEnd('/')}/get.php?username=${Uri.encode(n)}&password=${Uri.encode(p)}&type=m3u_plus&output=m3u8"
        load(full)
      }.setNeutralButton("القنوات المجانية") { _, _ -> load(freeList) }
      .setNegativeButton("إلغاء", null).show()
  }

  private fun load(source: String?) {
    status.text = "جارٍ التحميل…"
    thread {
      try {
        if (source != null) {
          val c = URL(source).openConnection() as HttpURLConnection
          c.connectTimeout = 20000
          c.readTimeout = 60000
          c.setRequestProperty("User-Agent", "StarSmartTV/1.0")
          if (c.responseCode !in 200..299) error("HTTP ${c.responseCode}")
          val tmp = File(filesDir, "tmp.m3u")
          c.inputStream.use { input -> tmp.outputStream().use { input.copyTo(it) } }
          if (Playlist.parse(tmp).isEmpty()) error("القائمة فارغة أو الرابط ليس M3U")
          tmp.renameTo(cache)
        }
        val items = Playlist.parse(cache)
        runOnUiThread { all = items; status.text = ""; refreshGroups() }
      } catch (e: Throwable) {
        runOnUiThread { status.text = "تعذّر التحميل: ${e.message}" }
      }
    }
  }

  private fun refreshGroups() {
    groups = listOf("الكل") + all.filter { it.type == type }.map { it.group }.distinct()
    spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, groups)
    filter()
  }

  private fun filter() {
    val g = spinner.selectedItemPosition
    val q = search.text.toString()
    shown = all.filter {
      it.type == type && (g <= 0 || g >= groups.size || it.group == groups[g]) && it.name.contains(q, true)
    }
    list.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, shown.map { it.name })
    if (all.isNotEmpty()) status.text = "${shown.size} عنصر"
  }
}
