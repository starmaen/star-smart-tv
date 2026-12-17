package com.starsyria.smarttv

import android.net.Uri
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** أعمال الملكية العامة والمشاع الإبداعي من Internet Archive */
object Archive {
  fun get(url: String): String {
    val c = URL(url).openConnection() as HttpURLConnection
    c.connectTimeout = 20000; c.readTimeout = 60000
    c.setRequestProperty("User-Agent", "StarSmartTV/1.1")
    if (c.responseCode !in 200..299) error("HTTP ${c.responseCode}")
    return c.inputStream.bufferedReader().use { it.readText() }
  }

  private fun search(collection: String, group: String, type: Int): List<Item> {
    val q = "collection:$collection AND mediatype:movies AND licenseurl:(*publicdomain* OR *creativecommons*)"
    val json = get("https://archive.org/advancedsearch.php?q=${Uri.encode(q)}" +
      "&fl[]=identifier&fl[]=title&sort[]=downloads+desc&rows=300&output=json")
    val docs = JSONObject(json).getJSONObject("response").getJSONArray("docs")
    return (0 until docs.length()).map {
      val d = docs.getJSONObject(it)
      val id = d.getString("identifier")
      Item(d.optString("title", id), group, "ia:$id", type)
    }
  }

  fun library() =
    runCatching { search("feature_films", "أفلام كلاسيكية مجانية", Playlist.MOVIE) }.getOrDefault(emptyList()) +
    runCatching { search("animationandcartoons", "رسوم متحركة", Playlist.MOVIE) }.getOrDefault(emptyList()) +
    runCatching { search("classic_tv", "مسلسلات كلاسيكية", Playlist.SERIES) }.getOrDefault(emptyList())

  /** ملفات الفيديو (الحلقات) داخل العمل */
  fun videos(id: String): List<Pair<String, String>> {
    val files = JSONObject(get("https://archive.org/metadata/$id")).getJSONArray("files")
    return (0 until files.length()).map { files.getJSONObject(it).getString("name") }
      .filter { it.endsWith(".mp4", true) }.sorted()
      .map { it.substringAfterLast('/').dropLast(4) to "https://archive.org/download/$id/${Uri.encode(it, "/")}" }
  }
}
