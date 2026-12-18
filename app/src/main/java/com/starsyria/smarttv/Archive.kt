package com.starsyria.smarttv

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** أعمال الملكية العامة والمشاع الإبداعي من Internet Archive */
object Archive {
  const val ARABIC = "مكتبة الأفلام العربية"
  const val TRANSLATED = "مكتبة الأفلام الأجنبية المترجمة"
  private const val CACHE = "archive_library.json"
  private const val CACHE_MS = 12 * 3600_000L

  fun get(url: String): String {
    val c = URL(url).openConnection() as HttpURLConnection
    c.connectTimeout = 20000; c.readTimeout = 45000
    c.setRequestProperty("User-Agent", "StarSmartTV/1.2")
    if (c.responseCode !in 200..299) error("HTTP ${c.responseCode}")
    return c.inputStream.bufferedReader().use { it.readText() }
  }

  private val ignore = RegexOption.IGNORE_CASE
  private val junkTitle = Regex(
    "(مسلسل|حلقة|الحلقة|الحلقه|الموسم|كرتون|انمي|أنمي|انيمي|مدبلج|مصحف|قرآن|القران|القرآن|قرءان|سورة|تراويح|خطب|خطبة|محاضرة|محاضرات|دروس|اغاني|أغاني|اغنية|أغنية|موسيقى|غناء|اناشيد|أناشيد|انشودة|أنشودة|بث مباشر|مباراة|مباريات|رياضة|سكس|إباحي|اباحي|عاري|porn|xxx|sex|ديدات|الزرقاوي|جهاد|أوبرا|اوبرا|opera|حفلة|حفلات|مهرجان|تلاوة|تلاوات|اذكار|أذكار|قراءة|تعلم|تعليم|وظائف|وصفات|طبخ|كليب|مقطع|مقاطع|لقطة|مشهد|مشاهد|تتر|برومو|إعلان|اعلان|ترند|تيك توك|يوتيوب|youtube|تحدي|فلوق|vlog|بودكاست|podcast|حصريا|اون لاين|egybest|ايجي بست|egydead|سينما 4|mycima|موقع|هتلر|نازي|hitler|nazi|القاعدة|الدولة الإسلامية|داعش|ولاية|السديس|الشريم|عبد الباسط|للاندونوسي|مراجعة|review|%|\\.com|\\.net|\\.club|www\\.|للغة|الاردية|انجليزي|إنجليزي|انكليزي|قصص الأنبياء|قصص الانبياء|رسول الله|غزوة|معركة|الثورة|درعا|السورية|الوباء|الاحتكار|كورونا|corona|covid|العولقي|العراق الاسلامية|تنظيم|براءة المسلمين|Enrique Iglesias|يا أماه|أثبتي|العقيدة|عقيدة|الفيلم الأعلى|كامل ومترجم|افلام اكشن جديدة|ماذا قال الغرب)",
    ignore)
  private val junkSubject = Regex(
    "(quran|koran|lecture|sermon|debate|\\bmusic\\b|\\bsongs?\\b|nasheed|anime|cartoon|tv series|television series|season|episode|ramadan|porn|\\bsex\\b|adult|playlist|mixtape|podcast|\\bsinger\\b|\\bclip(s)?\\b|muhammad|bible|jesus|allah|islam|muslim|zionist|gaza|palestin|9/11|wtc|hitler|nazi|jihad|terror|\\bopera\\b|salome|turandot|carmen|\\bconcert\\b|\\breview\\b|trailer|teaser|\\bscene\\b|intro|\\bnews\\b|politics|اغاني|أغاني|اغنية|أغنية|موسيقى|غناء|تلاوة|قرآن|قران|قرءان|مصحف|خطبة|محاضرة|محاضرات|مسلسل|حلقة|حلقه|الموسم|كرتون|انمي|أنمي|أنيمي|مدبلج|رياضة|مباراة|سكس|إباحي|اباحي|جهاد|داعش|القاعدة|هتلر|نازي|أوبرا|اوبرا|أناشيد|اناشيد|قصص الأنبياء|عقيدة|دولة العراق)",
    ignore)
  private val series = Regex(
    "(\\bS\\d{1,2}\\s?E\\d{1,3}\\b|\\bS\\d{2}\\b|\\bEP\\.?\\s*\\d+|episode|season|الحلقة|حلقة|الموسم|الحلقه|FullPack|treasure map)",
    ignore)
  private val movieWords = Regex("(فيلم|أفلام|افلام|film|movie|cinema)", ignore)
  private val latin = Regex("[A-Za-z]{2,}")
  private val arabicCountry = Regex("(عربي|عربية|مصري|مصرية|سوري|سورية|خليجي|لبناني|مغربي|جزائري|تونسي|سوداني|عراقي|فلسطيني|أردني|اردني|يمني|سعودي|كويتي)", ignore)
  private val foreignMarker = Regex("(أجنبي|اجنبي|هندي|تركي|ايراني|إيراني|كوري|ياباني|صيني|فرنسي|أمريكي|امريكي|إيطالي|ايطالي|بريطاني|ألماني|الماني|روسي|أسباني|اسباني|مكسيكي|برازيلي|تايلاندي|عالمي|انجليزي|إنجليزي|انكليزي)", ignore)
  private val egyptian = Regex("(egypt|مصري|مصرية|فيلم عربي|فيلم مصري|أفلام عربية|افلام عربية|سينما عربية|سينما مصرية)", ignore)
  private val translatedToArabic = Regex("مترجم(ة|ه)?\\s*(عربي|للعربية|للعربي|للغة العربية)", ignore)
  private val arabicFilmTitle = Regex("(فيلم|أفلام|افلام)\\s*(عربي|مصري)", ignore)

  private fun baseOk(title: String, subject: String): Boolean {
    if (title.isBlank()) return false
    val s = subject.trim().removePrefix("[").removeSuffix("]")
    if (junkTitle.containsMatchIn(title) || junkSubject.containsMatchIn(title)) return false
    if (junkSubject.containsMatchIn(s)) return false
    if (series.containsMatchIn(title) || series.containsMatchIn(s)) return false
    return true
  }

  private fun arabicOk(title: String, subject: String, requireMovie: Boolean): Boolean {
    if (!baseOk(title, subject)) return false
    return !requireMovie || movieWords.containsMatchIn("$title $subject")
  }

  private fun translatedOk(title: String, subject: String): Boolean {
    if (!baseOk(title, subject)) return false
    if (arabicCountry.containsMatchIn(title) && !foreignMarker.containsMatchIn(title)) {
      if (!translatedToArabic.containsMatchIn(title) || arabicFilmTitle.containsMatchIn(title)) return false
    }
    if (egyptian.containsMatchIn(subject) && !foreignMarker.containsMatchIn(title)) return false
    return latin.containsMatchIn(title) || title.contains("فيلم")
  }

  /** تنفيذ استعلام بحث في archive.org وتحويل النتائج إلى عناصر مصنّفة */
  private fun search(query: String, library: String, type: Int, rows: Int,
                     accept: (String, String) -> Boolean): List<Item> {
    val json = get("https://archive.org/advancedsearch.php?q=${Uri.encode(query)}" +
      "&fl[]=identifier&fl[]=title&fl[]=subject&sort[]=downloads+desc&rows=$rows&output=json")
    val docs = JSONObject(json).getJSONObject("response").getJSONArray("docs")
    val out = ArrayList<Item>()
    val seen = HashSet<String>()
    for (n in 0 until docs.length()) {
      val d = docs.getJSONObject(n)
      val id = d.optString("identifier")
      if (id.isEmpty() || !seen.add(id)) continue
      val title = d.optString("title", id).trim().ifEmpty { id }
      val subject = d.optString("subject", "")
      if (!accept(title, subject)) continue
      val genre = Classify.genre(Item(title, "", "ia:$id", type, library, subject)) ?: "منوعات"
      out.add(Item(title, genre, "ia:$id", type, library, subject))
    }
    return out
  }

  private val arabicCollection =
    "mediatype:movies AND format:(MPEG4 OR \"h.264\") AND " +
      "collection:(feature_films OR SciFi_Horror OR Film_Noir OR Comedy_Films OR silent_films OR animationandcartoons OR classic_cartoons) AND " +
      "(language:ara OR language:Arabic OR subject:arabic OR subject:egyptian OR subject:\"arabic film\" OR subject:\"egyptian cinema\")"

  private val arabicSubject =
    "mediatype:movies AND format:(MPEG4 OR \"h.264\") AND " +
      "(subject:(\"arabic film\" OR \"arabic movie\" OR \"arabic cinema\" OR \"classic arabic film\" OR \"egyptian film\" OR \"egyptian movie\" OR " +
      "\"egyptian cinema\" OR \"egyptian films\" OR \"arabic films\" OR \"فيلم عربي\" OR \"فيلم مصري\" OR \"افلام عربية\" OR \"أفلام عربية\" OR " +
      "\"افلام مصرية\" OR \"أفلام مصرية\" OR \"سينما مصرية\" OR \"سينما عربية\")) AND " +
      "NOT (title:(مصحف OR قرآن OR القران OR سورة OR تراويح OR خطبة OR محاضرة) OR subject:(quran OR lecture OR خطبة OR محاضرة))"

  private val translatedSubtitles =
    "mediatype:movies AND format:(MPEG4 OR \"h.264\") AND " +
      "(subject:(\"فيلم مترجم\" OR \"أفلام مترجمة\" OR \"افلام مترجمة\" OR \"فيلم اجنبي مترجم\" OR \"فيلم أجنبي مترجم\" OR " +
      "\"arabic subtitles\" OR \"arabic subtitle\" OR \"subtitled in arabic\") OR " +
      "title:(\"فيلم مترجم\" OR \"أفلام مترجمة\" OR \"افلام مترجمة\" OR \"arabic subtitles\" OR \"arabic subtitle\")) AND " +
      "NOT (title:(مسلسل OR حلقة OR الحلقة OR مصحف OR قرآن OR القران OR سورة OR تراويح OR انمي OR ديدات OR الزرقاوي) OR " +
      "subject:(quran OR مسلسل OR حلقة OR lecture OR debate OR deedat))"

  private val translatedTitle =
    "mediatype:movies AND format:(MPEG4 OR \"h.264\") AND " +
      "(title:(مترجم OR مترجمة OR مترجمه) OR subject:(مترجم OR مترجمة OR مترجمه OR \"افلام مترجمة\" OR \"أفلام مترجمة\" OR \"فيلم مترجم\")) AND " +
      "NOT (title:(مسلسل OR حلقة OR الحلقة OR الموسم OR كرتون OR انمي OR أنمي OR مصحف OR قرآن OR القران OR سورة OR خطب OR محاضرة OR " +
      "اغاني OR أغاني OR بث OR مباراة OR مباريات OR مدبلج OR دروس OR سكس) OR " +
      "subject:(quran OR anime OR cartoon OR music OR lecture OR \"tv series\" OR series OR season OR ramadan OR porn OR sex))"

  private val licensedFilms =
    "mediatype:movies AND format:(MPEG4 OR \"h.264\") AND " +
      "collection:(feature_films OR SciFi_Horror OR Film_Noir OR Comedy_Films OR silent_films OR animationandcartoons OR classic_cartoons) AND " +
      "licenseurl:(*publicdomain* OR *creativecommons*)"

  // مسلسلات كلاسيكية من أرشيف الإنترنت، ومسلسلات عربية برخصة مفتوحة صريحة فقط
  private val classicSeries =
    "mediatype:movies AND format:(MPEG4 OR \"h.264\") AND collection:classic_tv"
  private val openArabicSeries =
    "mediatype:movies AND format:(MPEG4 OR \"h.264\") AND licenseurl:(*publicdomain* OR *creativecommons*) AND " +
      "(language:ara OR language:Arabic) AND (title:(مسلسل OR حلقة OR الحلقة) OR subject:(مسلسل OR series))"
  private val seriesBad = Regex("(quran|قرآن|قران|مصحف|تلاوة|porn|\\bsex\\b|سكس|إباحي|اباحي|xxx)", ignore)
  private fun seriesOk(t: String, s: String) = t.isNotBlank() && !seriesBad.containsMatchIn("$t $s")

  private fun fetchAll(): List<Item> {
    val pool = Executors.newFixedThreadPool(6)
    try {
      val tasks = listOf<Callable<List<Item>>>(
        Callable { search(arabicCollection, ARABIC, Playlist.MOVIE, 200) { t, s -> arabicOk(t, s, false) } },
        Callable { search(arabicSubject, ARABIC, Playlist.MOVIE, 300) { t, s -> arabicOk(t, s, true) } },
        Callable { search(translatedSubtitles, TRANSLATED, Playlist.MOVIE, 200) { t, s -> translatedOk(t, s) } },
        Callable { search(translatedTitle, TRANSLATED, Playlist.MOVIE, 400) { t, s -> translatedOk(t, s) } },
        Callable { search(licensedFilms, "", Playlist.MOVIE, 500) { t, s -> baseOk(t, s) } },
        Callable { search(classicSeries, "مسلسلات كلاسيكية", Playlist.SERIES, 300) { t, s -> seriesOk(t, s) } },
        Callable { search(openArabicSeries, ARABIC, Playlist.SERIES, 200) { t, s -> seriesOk(t, s) } }
      )
      val results = pool.invokeAll(tasks, 110, TimeUnit.SECONDS).map { f ->
        runCatching { if (f.isCancelled) emptyList() else f.get() }.getOrDefault(emptyList())
      }
      val main = results[0] + results[1] + results[2] + results[3]
      val taken = main.map { it.url }.toHashSet()
      val classics = results[4].filter { it.url !in taken }.map {
        it.copy(library = if (it.group == "منوعات") "أفلام كلاسيكية" else "أفلام ${it.group}")
      }
      return (main + classics + results[5] + results[6]).distinctBy { it.url }
    } finally {
      pool.shutdownNow()
    }
  }

  fun cached(c: Context): List<Item> = runCatching {
    val a = JSONArray(File(c.filesDir, CACHE).readText())
    (0 until a.length()).map {
      val j = a.getJSONObject(it)
      Item(j.getString("name"), j.optString("group"), j.getString("url"), j.getInt("type"),
        j.optString("library"), j.optString("tags"))
    }
  }.getOrDefault(emptyList())

  private fun save(c: Context, items: List<Item>) = runCatching {
    val a = JSONArray()
    items.forEach {
      val j = JSONObject()
      j.put("name", it.name); j.put("group", it.group); j.put("url", it.url)
      j.put("type", it.type); j.put("library", it.library); j.put("tags", it.tags)
      a.put(j)
    }
    File(c.filesDir, CACHE).writeText(a.toString())
  }

  /** مكتبة الأفلام المصنّفة حسب النوع، مع حفظ مؤقت للعمل دون إنترنت */
  fun library(c: Context, force: Boolean = false): List<Item> {
    val file = File(c.filesDir, CACHE)
    val old = if (file.exists()) cached(c) else emptyList()
    if (!force && old.isNotEmpty() && System.currentTimeMillis() - file.lastModified() < CACHE_MS) return old
    val fresh = runCatching { fetchAll() }.getOrDefault(emptyList())
    if (fresh.isNotEmpty()) {
      save(c, fresh)
      return fresh
    }
    return old
  }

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
