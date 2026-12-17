package com.starsyria.smarttv

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** المفضلة وآخر المشاهدة، ودمج الروابط المكررة للقناة الواحدة */
object Shelf {
  private fun prefs(c: Context) = c.getSharedPreferences("app", Context.MODE_PRIVATE)
  private val noise = Regex("\\(.*?\\)|\\[.*?]|\\b(FHD|UHD|HD|SD|4K)\\b", RegexOption.IGNORE_CASE)
  private fun key(i: Item) = noise.replace(i.name, "").trim().lowercase().ifEmpty { i.name } + "|" + i.channel
  private fun height(name: String) = Regex("(\\d{3,4})p").find(name)?.groupValues?.get(1)?.toInt() ?: 720

  /** قناة واحدة لكل اسم، وبقية الروابط احتياطية. مع التوفير نبدأ بالأخف */
  fun merge(c: Context, items: List<Item>): List<Item> {
    val saver = prefs(c).getBoolean("saver", true)
    return items.groupBy { key(it) }.values.map { g ->
      val sorted = g.sortedBy { if (saver) height(it.name) else -height(it.name) }
      Queue.alts[sorted[0].url] = sorted.map { it.url }.distinct()
      val logo = sorted.firstOrNull { it.logo.isNotEmpty() }?.logo.orEmpty()
      if (sorted[0].logo == logo) sorted[0] else sorted[0].copy(logo = logo)
    }
  }

  private fun raw(c: Context, shelf: String): List<JSONObject> {
    val a = JSONArray(prefs(c).getString(shelf, "[]"))
    return (0 until a.length()).map { a.getJSONObject(it) }
  }

  private fun save(c: Context, shelf: String, items: List<JSONObject>) =
    prefs(c).edit().putString(shelf, JSONArray(items).toString()).apply()

  private fun json(i: Item) = JSONObject().put("name", i.name).put("group", i.group).put("url", i.url)
    .put("type", i.type).put("logo", i.logo).put("alts", JSONArray(Queue.alts[i.url] ?: listOf(i.url)))

  fun list(c: Context, shelf: String) = raw(c, shelf).map { o ->
    val url = o.getString("url")
    o.optJSONArray("alts")?.let { a -> Queue.alts[url] = (0 until a.length()).map { a.getString(it) } }
    Item(o.getString("name"), o.optString("group"), url, o.optInt("type"), logo = o.optString("logo"))
  }

  fun recent(c: Context, i: Item) =
    save(c, "recent", (listOf(json(i)) + raw(c, "recent").filter { it.optString("url") != i.url }).take(30))

  /** يعيد true إذا أضيف، و false إذا حُذف */
  fun toggle(c: Context, i: Item): Boolean {
    val old = raw(c, "fav")
    val kept = old.filter { it.optString("url") != i.url }
    val add = kept.size == old.size
    save(c, "fav", if (add) listOf(json(i)) + kept else kept)
    return add
  }
}
