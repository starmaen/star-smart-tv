package com.starsyria.smarttv

import android.net.Uri
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** أعمال الملكية العامة والمشاع الإبداعي من Internet Archive */
object Archive {
  const val ARABIC = "مكتبة الأفلام العربية"
  const val TRANSLATED = "مكتبة الأفلام الأجنبية المترجمة"

  fun get(url: String): String {
    val c = URL(url).openConnection() as HttpURLConnection
    c.connectTimeout = 20000; c.readTimeout = 60000
    c.setRequestProperty("User-Agent", "StarSmartTV/1.2")
    if (c.responseCode !in 200..299) error("HTTP ${c.responseCode}")
    return c.inputStream.bufferedReader().use { it.readText() }
  }

  private val genres = listOf(
    "comedy" to "كوميديا", "horror" to "رعب", "sci" to "خيال علمي", "western" to "غربي",
    "noir" to "جريمة وغموض", "crime" to "جريمة وغموض", "mystery" to "جريمة وغموض", "action" to "أكشن",
    "adventure" to "مغامرة", "war" to "حرب", "romance" to "رومانسي", "animation" to "رسوم متحركة",
    "cartoon" to "رسوم متحركة", "documentary" to "وثائقي", "drama" to "دراما", "silent" to "أفلام صامتة", "family" to "عائلي", "history" to "تاريخي")

  /** تنفيذ استعلام بحث في archive.org وتحويل النتائج إلى عناصر مصنّفة */
  private fun search(query: String, library: String, type: Int): List<Item> {
    val json = get("https://archive.org/advancedsearch.php?q=${Uri.encode(query)}" +
      "&fl[]=identifier&fl[]=title&fl[]=subject&sort[]=downloads+desc&rows=200&output=json")
    val docs = JSONObject(json).getJSONObject("response").getJSONArray("docs")
    return (0 until docs.length()).map {
      val d = docs.getJSONObject(it)
      val id = d.getString("identifier")
      val title = d.optString("title", id)
      val words = d.optString("subject").lowercase().split(Regex("[^a-z]+"))
      val genre = genres.firstOrNull { g -> words.any { w -> w == g.first || (g.first == "sci" && w == "scifi") } }?.second
        ?: Classify.genre(Item(title, "", "ia:$id", type, library))
      Item(title, genre ?: "منوعات", "ia:$id", type, library)
    }
  }

  private fun licensed(collection: String) =
    "collection:$collection AND mediatype:movies AND licenseurl:(*publicdomain* OR *creativecommons*)"

  private val arabicQuery =
    "mediatype:movies AND format:(MPEG4 OR \"h.264\") AND " +
      "(subject:(\"arabic film\" OR \"arabic movie\" OR \"arabic cinema\" OR \"classic arabic film\" OR " +
      "\"egyptian film\" OR \"egyptian movie\" OR \"egyptian cinema\" OR \"فيلم عربي\" OR \"فيلم مصري\" OR " +
      "\"افلام عربية\" OR \"أفلام عربية\" OR \"افلام مصرية\" OR \"أفلام مصرية\" OR \"سينما مصرية\")) AND " +
      "NOT (title:(مصحف OR قرآن OR القران OR سورة OR تراويح OR خطبة OR محاضرة) OR " +
      "subject:(quran OR lecture OR خطبة OR محاضرة))"

  private val translatedQuery =
    "mediatype:movies AND format:(MPEG4 OR \"h.264\") AND " +
      "(subject:(\"فيلم مترجم\" OR \"أفلام مترجمة\" OR \"افلام مترجمة\" OR \"فيلم اجنبي مترجم\" OR \"فيلم أجنبي مترجم\" OR " +
      "\"arabic subtitles\" OR \"arabic subtitle\" OR \"subtitled in arabic\") OR " +
      "title:(\"فيلم مترجم\" OR \"أفلام مترجمة\" OR \"افلام مترجمة\" OR \"arabic subtitles\" OR \"arabic subtitle\")) AND " +
      "NOT (title:(مسلسل OR حلقة OR الحلقة OR مصحف OR قرآن OR القران OR سورة OR تراويح OR انمي OR ديدات OR الزرقاوي) OR " +
      "subject:(quran OR مسلسل OR حلقة OR lecture OR debate OR deedat))"

  private val libraries = listOf(
    Triple(arabicQuery, ARABIC, Playlist.MOVIE),
    Triple(translatedQuery, TRANSLATED, Playlist.MOVIE),
    Triple(licensed("feature_films"), "مكتبة الأفلام الطويلة", Playlist.MOVIE),
    Triple(licensed("Film_Noir"), "مكتبة أفلام النوار", Playlist.MOVIE),
    Triple(licensed("SciFi_Horror"), "مكتبة الرعب والخيال العلمي", Playlist.MOVIE),
    Triple(licensed("Comedy_Films"), "مكتبة الكوميديا", Playlist.MOVIE),
    Triple(licensed("silent_films"), "مكتبة الأفلام الصامتة", Playlist.MOVIE),
    Triple(licensed("animationandcartoons"), "مكتبة الرسوم المتحركة", Playlist.MOVIE),
    Triple(licensed("classic_tv"), "مكتبة المسلسلات الكلاسيكية", Playlist.SERIES))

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
