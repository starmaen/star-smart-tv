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

  private val genres = listOf(
    "comedy" to "كوميديا", "horror" to "رعب", "sci" to "خيال علمي", "western" to "غربي",
    "noir" to "جريمة وغموض", "crime" to "جريمة وغموض", "mystery" to "جريمة وغموض", "action" to "أكشن",
    "adventure" to "مغامرة", "war" to "حرب", "romance" to "رومانسي", "animation" to "رسوم متحركة",
    "cartoon" to "رسوم متحركة", "documentary" to "وثائقي", "drama" to "دراما", "silent" to "أفلام صامتة", "family" to "عائلي", "history" to "تاريخي")

  private fun search(collection: String, library: String, type: Int): List<Item> {
    val q = "collection:$collection AND mediatype:movies AND licenseurl:(*publicdomain* OR *creativecommons*)"
    val json = get("https://archive.org/advancedsearch.php?q=${Uri.encode(q)}" +
      "&fl[]=identifier&fl[]=title&fl[]=subject&sort[]=downloads+desc&rows=200&output=json")
    val docs = JSONObject(json).getJSONObject("response").getJSONArray("docs")
    return (0 until docs.length()).map {
      val d = docs.getJSONObject(it)
      val id = d.getString("identifier")
      val words = d.optString("subject").lowercase().split(Regex("[^a-z]+"))
      val genre = genres.firstOrNull { g -> words.any { w -> w == g.first || (g.first == "sci" && w == "scifi") } }?.second
      Item(d.optString("title", id), genre ?: "منوعات", "ia:$id", type, library)
    }
  }

  private val libraries = listOf(
    Triple("feature_films", "مكتبة الأفلام الطويلة", Playlist.MOVIE),
    Triple("Film_Noir", "مكتبة أفلام النوار", Playlist.MOVIE),
    Triple("SciFi_Horror", "مكتبة الرعب والخيال العلمي", Playlist.MOVIE),
    Triple("Comedy_Films", "مكتبة الكوميديا", Playlist.MOVIE),
    Triple("silent_films", "مكتبة الأفلام الصامتة", Playlist.MOVIE),
    Triple("animationandcartoons", "مكتبة الرسوم المتحركة", Playlist.MOVIE),
    Triple("classic_tv", "مكتبة المسلسلات الكلاسيكية", Playlist.SERIES))

  fun library(): List<Item> = libraries.flatMap {
    runCatching { search(it.first, it.second, it.third) }.getOrDefault(emptyList())
  }.distinctBy { it.url }

  /** روابط ملفات الترجمة المرفقة مع العمل */
  fun subtitles(id: String): List<String> {
    val files = JSONObject(get("https://archive.org/metadata/$id")).getJSONArray("files")
    return (0 until files.length()).map { files.getJSONObject(it).getString("name") }
      .filter { it.endsWith(".srt", true) || it.endsWith(".vtt", true) }
      .map { "https://archive.org/download/$id/${Uri.encode(it, "/")}" }
  }

  /** ملفات الفيديو (الحلقات) داخل العمل */
  fun videos(id: String): List<Pair<String, String>> {
    val files = JSONObject(get("https://archive.org/metadata/$id")).getJSONArray("files")
    return (0 until files.length()).map { files.getJSONObject(it).getString("name") }
      .filter { it.endsWith(".mp4", true) }.sorted()
      .map { it.substringAfterLast('/').dropLast(4) to "https://archive.org/download/$id/${Uri.encode(it, "/")}" }
  }
}
