package com.starsyria.smarttv

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

/** مواقع الأفلام التي يضيفها المستخدم: تُحفظ في التفضيلات وتُفتح داخل التطبيق */
object Sites {
  private fun prefs(c: Context) = c.getSharedPreferences("app", Context.MODE_PRIVATE)

  fun list(c: Context): List<JSONObject> {
    val a = JSONArray(prefs(c).getString("sites", "[]"))
    return (0 until a.length()).map { a.getJSONObject(it) }
  }

  fun save(c: Context, items: List<JSONObject>) =
    prefs(c).edit().putString("sites", JSONArray(items).toString()).apply()

  fun add(c: Context, url: String, name: String): JSONObject {
    val u = normalize(url)
    val title = name.trim().ifEmpty { host(u) }
    val o = JSONObject().put("name", title).put("url", u)
    val items = list(c).toMutableList()
    items.removeAll { it.optString("url") == u }
    items.add(o)
    save(c, items)
    return o
  }

  fun normalize(url: String): String {
    val t = url.trim()
    return if (t.startsWith("http://") || t.startsWith("https://")) t else "https://$t"
  }

  fun host(url: String): String =
    runCatching { Uri.parse(url).host.orEmpty() }.getOrNull().orEmpty().ifEmpty { url }
}
