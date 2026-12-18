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
  const val ARABIC_SERIES = "مكتبة المسلسلات العربية"
  const val TRANSLATED_SERIES = "مكتبة المسلسلات الأجنبية المترجمة"
  const val ARABIC_PLAYS = "مكتبة المسرحيات العربية"
  const val FOREIGN_PLAYS = "مكتبة المسرحيات الأجنبية"
  const val WESTERN = "مكتبة أفلام الغرب الأمريكي (كاوبوي)"
  private const val CACHE = "archive_library_v5.json"
  private const val CACHE_MS = 12 * 3600_000L

  fun get(url: String): String {
    val c = URL(url).openConnection() as HttpURLConnection
    c.connectTimeout = 20000; c.readTimeout = 45000
    c.setRequestProperty("User-Agent", "StarSmartTV/1.2")
    if (c.responseCode !in 200..299) error("HTTP ${c.responseCode}")
    return c.inputStream.bufferedReader().use { it.readText() }
  }

  private val ignore = RegexOption.IGNORE_CASE
  private const val JUNK_TITLE = "كرتون|انمي|أنمي|انيمي|مدبلج|مصحف|قرآن|القران|القرآن|قرءان|سورة|تراويح|خطب|خطبة|محاضرة|محاضرات|دروس|اغاني|أغاني|اغنية|أغنية|موسيقى|غناء|اناشيد|أناشيد|انشودة|أنشودة|بث مباشر|مباراة|مباريات|رياضة|سكس|إباحي|اباحي|عاري|porn|xxx|sex|ديدات|الزرقاوي|جهاد|أوبرا|اوبرا|opera|حفلة|حفلات|مهرجان|تلاوة|تلاوات|اذكار|أذكار|قراءة|تعلم|تعليم|وظائف|وصفات|طبخ|كليب|مقطع|مقاطع|لقطة|مشهد|مشاهد|تتر|برومو|إعلان|اعلان|ترند|تيك توك|يوتيوب|youtube|تحدي|فلوق|vlog|بودكاست|podcast|حصريا|اون لاين|egybest|ايجي بست|egydead|سينما 4|mycima|موقع|هتلر|نازي|hitler|nazi|القاعدة|الدولة الإسلامية|داعش|ولاية|السديس|الشريم|عبد الباسط|للاندونوسي|مراجعة|review|%|\\.com|\\.net|\\.club|www\\.|للغة|الاردية|انجليزي|إنجليزي|انكليزي|قصص الأنبياء|قصص الانبياء|رسول الله|غزوة|معركة|الثورة|درعا|السورية|الوباء|الاحتكار|كورونا|corona|covid|العولقي|العراق الاسلامية|تنظيم|براءة المسلمين|Enrique Iglesias|يا أماه|أثبتي|العقيدة|عقيدة|الفيلم الأعلى|كامل ومترجم|افلام اكشن جديدة|ماذا قال الغرب"
  private const val JUNK_SUBJECT = "quran|koran|lecture|sermon|debate|\\bmusic\\b|\\bsongs?\\b|nasheed|anime|cartoon|ramadan|porn|\\bsex\\b|adult|playlist|mixtape|podcast|\\bsinger\\b|\\bclip(s)?\\b|muhammad|bible|jesus|allah|islam|muslim|zionist|gaza|palestin|9/11|wtc|hitler|nazi|jihad|terror|\\bopera\\b|salome|turandot|carmen|\\bconcert\\b|\\breview\\b|trailer|teaser|\\bscene\\b|intro|\\bnews\\b|politics|اغاني|أغاني|اغنية|أغنية|موسيقى|غناء|تلاوة|قرآن|قران|قرءان|مصحف|خطبة|محاضرة|محاضرات|كرتون|انمي|أنمي|أنيمي|مدبلج|رياضة|مباراة|سكس|إباحي|اباحي|جهاد|داعش|القاعدة|هتلر|نازي|أوبرا|اوبرا|أناشيد|اناشيد|قصص الأنبياء|عقيدة|دولة العراق"
  private val junkTitle = Regex("(مسلسل|حلقة|الحلقة|الحلقه|الموسم|$JUNK_TITLE)", ignore)
  private val junkSeriesTitle = Regex("($JUNK_TITLE)", ignore)
  private val junkSubject = Regex("(tv series|television series|season|episode|مسلسل|حلقة|حلقه|الموسم|$JUNK_SUBJECT)", ignore)
  private val junkSeriesSubject = Regex("($JUNK_SUBJECT)", ignore)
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
  private val seriesWord = Regex("(مسلسل|مسلسلات)", ignore)
  private val translatedWord = Regex("(مترجم|مترجمة|مترجمه|مدبلج|subbed|subtitled)", ignore)
  private val playWord = Regex("(مسرحية|مسرحيات|مسرحيه)", ignore)
  private val westernWord = Regex("(western|cowboy|cowboys|wild west|gunslinger|spaghetti western|american western|classic western|cavalry|frontier|ranch)", ignore)
  private val foreignPlayWord = Regex("(stage play|stage plays|one act play|one-act play|theatrical play|full play|theatre production|stage production|broadway play|shakespeare|hamlet|macbeth|othello|king lear|julius caesar|twelfth night|the tempest|merchant of venice|midsummer night|romeo and juliet|taming of the shrew|much ado|antony and cleopatra|richard iii|henry v|as you like it|winter's tale|measure for measure|comedy of errors|titus andronicus|cymbeline|all's well that ends well)", ignore)
  private val playBad = Regex("(discussion|interview|featurette|trailer|documentary|lecture|class|analysis|audiobook|podcast|episode|review|scene|concert|opera|musical|striptease|burlesque|gentlemen|nude|naked|sex|adult|mystery science|double feature|rehearsal|gameplay|play-through|video game|walkthrough|presents|girls)", ignore)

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

  private fun seriesBaseOk(title: String, subject: String): Boolean {
    if (title.isBlank()) return false
    val s = subject.trim().removePrefix("[").removeSuffix("]")
    if (junkSeriesTitle.containsMatchIn(title) || junkSeriesSubject.containsMatchIn(title)) return false
    if (junkSeriesSubject.containsMatchIn(s)) return false
    return true
  }

  private fun arabicSeriesOk(title: String, subject: String): Boolean {
    if (!seriesBaseOk(title, subject)) return false
    return seriesWord.containsMatchIn(title) && !translatedWord.containsMatchIn(title)
  }

  private fun translatedSeriesOk(title: String, subject: String): Boolean {
    if (!seriesBaseOk(title, subject)) return false
    if (!translatedWord.containsMatchIn("$title $subject")) return false
    return series.containsMatchIn(title) || seriesWord.containsMatchIn(title) ||
      seriesWord.containsMatchIn(subject) || series.containsMatchIn(subject)
  }

  private fun arabicPlayOk(title: String, subject: String): Boolean {
    if (!baseOk(title, subject)) return false
    return playWord.containsMatchIn(title)
  }

  private fun foreignPlayOk(title: String, subject: String): Boolean {
    if (!baseOk(title, subject)) return false
    if (playBad.containsMatchIn("$title $subject")) return false
    return foreignPlayWord.containsMatchIn("$title $subject")
  }

  private fun westernOk(title: String, subject: String): Boolean {
    if (!baseOk(title, subject)) return false
    return westernWord.containsMatchIn("$title $subject")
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

  // مسلسلات مصنّفة صراحةً "ملكية عامة" فقط، دون إعلانات أو تسجيلات أخبار.
  // لا نضيف مسلسلات عربية من هذا المصدر لأن المتاح منها منسوخ من مواقع قرصنة
  private val publicDomainSeries =
    "mediatype:movies AND format:(MPEG4 OR \"h.264\") AND collection:classic_tv AND licenseurl:*publicdomain* AND " +
      "NOT title:(commercial OR commercials OR election OR campaign OR news)"
  private val seriesBad = Regex("(commercial|campaign|election|\\bnews\\b|porn|\\bsex\\b|xxx)", ignore)
  private fun seriesOk(t: String, s: String) = t.isNotBlank() && !seriesBad.containsMatchIn("$t $s")

  private val arabicSeriesQuery =
    "mediatype:movies AND format:(MPEG4 OR \"h.264\") AND title:(مسلسل OR مسلسلات) AND " +
      "(language:ara OR subject:arabic OR subject:مصري OR subject:عربي OR subject:سوري OR subject:خليجي) AND " +
      "NOT (title:(مترجم OR مترجمة OR مترجمه OR مدبلج OR قرآن OR مصحف OR خطبة OR محاضرة) OR subject:(quran OR lecture))"

  private val translatedSeriesQuery =
    "mediatype:movies AND format:(MPEG4 OR \"h.264\") AND " +
      "(title:(مترجم OR مترجمة OR مترجمه) OR subject:(مترجم OR مترجمة OR مترجمه)) AND " +
      "(title:(مسلسل OR مسلسلات OR حلقة OR الحلقة OR الموسم OR S01 OR S02 OR S03 OR S04 OR S05) OR subject:(مسلسل OR \"tv series\" OR series)) AND " +
      "NOT (title:(قرآن OR مصحف OR خطبة OR محاضرة OR أغاني OR اغاني OR كرتون OR انمي OR أنمي) OR subject:(quran OR lecture OR music OR anime OR cartoon))"

  private val arabicPlaysQuery =
    "mediatype:movies AND format:(MPEG4 OR \"h.264\") AND title:(مسرحية OR مسرحيات OR مسرحيه) AND " +
      "NOT (title:(مسلسل OR حلقة OR الحلقة OR الموسم OR قرآن OR مصحف OR خطبة OR محاضرة OR أغاني OR اغاني) OR subject:(quran OR lecture))"

  private val foreignPlaysQuery =
    "mediatype:movies AND format:(MPEG4 OR \"h.264\") AND " +
      "subject:(\"stage play\" OR \"stage plays\" OR \"one act play\" OR \"one-act play\" OR \"theatrical play\" OR \"full play\" OR \"theatre production\" OR \"stage production\" OR \"broadway play\" OR \"play (theatre)\") AND " +
      "licenseurl:(*publicdomain* OR *creativecommons*)"

  private val shakespearePlaysQuery =
    "mediatype:movies AND format:(MPEG4 OR \"h.264\") AND " +
      "subject:(\"shakespeare\" OR \"william shakespeare\" OR \"shakespeare play\") AND " +
      "licenseurl:(*publicdomain* OR *creativecommons*)"

  private val westernQuery =
    "mediatype:movies AND format:(MPEG4 OR \"h.264\") AND " +
      "collection:(feature_films OR SciFi_Horror OR Film_Noir OR Comedy_Films OR silent_films OR classic_tv) AND " +
      "(subject:(western OR \"western film\" OR \"western movie\" OR cowboy OR cowboys OR \"wild west\" OR \"american western\" OR \"classic western\" OR \"spaghetti western\") OR " +
      "title:(western OR cowboy OR cowboys OR \"wild west\")) AND " +
      "NOT (title:(مسلسل OR حلقة OR الحلقة OR الموسم OR قرآن OR مصحف OR خطبة OR محاضرة OR اغاني OR أغاني OR كرتون OR انمي OR أنمي) OR " +
      "subject:(quran OR lecture OR music OR anime OR cartoon OR \"tv series\" OR series))"

  private val westernQuery2 =
    "mediatype:movies AND format:(MPEG4 OR \"h.264\") AND " +
      "subject:(\"western film\" OR \"western movie\" OR \"classic western\" OR \"american western\" OR \"spaghetti western\" OR \"wild west\" OR \"cowboy movie\") AND " +
      "licenseurl:(*publicdomain* OR *creativecommons*) AND " +
      "NOT (title:(مسلسل OR حلقة OR الحلقة OR الموسم OR قرآن OR مصحف OR خطبة OR محاضرة OR اغاني OR أغاني OR كرتون OR انمي OR أنمي) OR " +
      "subject:(quran OR lecture OR music OR anime OR cartoon OR \"tv series\" OR series))"

  private fun fetchAll(): List<Item> {
    val pool = Executors.newFixedThreadPool(10)
    try {
      val tasks = listOf<Callable<List<Item>>>(
        Callable { search(arabicCollection, ARABIC, Playlist.MOVIE, 200) { t, s -> arabicOk(t, s, false) } },
        Callable { search(arabicSubject, ARABIC, Playlist.MOVIE, 300) { t, s -> arabicOk(t, s, true) } },
        Callable { search(translatedSubtitles, TRANSLATED, Playlist.MOVIE, 200) { t, s -> translatedOk(t, s) } },
        Callable { search(translatedTitle, TRANSLATED, Playlist.MOVIE, 400) { t, s -> translatedOk(t, s) } },
        Callable { search(licensedFilms, "", Playlist.MOVIE, 500) { t, s -> baseOk(t, s) } },
        Callable { search(publicDomainSeries, "مسلسلات كلاسيكية", Playlist.SERIES, 500) { t, s -> seriesOk(t, s) } },
        Callable { search(arabicSeriesQuery, ARABIC_SERIES, Playlist.SERIES, 300) { t, s -> arabicSeriesOk(t, s) } },
        Callable { search(translatedSeriesQuery, TRANSLATED_SERIES, Playlist.SERIES, 400) { t, s -> translatedSeriesOk(t, s) } },
        Callable { search(arabicPlaysQuery, ARABIC_PLAYS, Playlist.MOVIE, 200) { t, s -> arabicPlayOk(t, s) } },
        Callable { search(foreignPlaysQuery, FOREIGN_PLAYS, Playlist.MOVIE, 200) { t, s -> foreignPlayOk(t, s) } },
        Callable { search(shakespearePlaysQuery, FOREIGN_PLAYS, Playlist.MOVIE, 200) { t, s -> foreignPlayOk(t, s) } },
        Callable { search(westernQuery, WESTERN, Playlist.MOVIE, 300) { t, s -> westernOk(t, s) } },
        Callable { search(westernQuery2, WESTERN, Playlist.MOVIE, 300) { t, s -> westernOk(t, s) } }
      )
      val results = pool.invokeAll(tasks, 120, TimeUnit.SECONDS).map { f ->
        runCatching { if (f.isCancelled) emptyList() else f.get() }.getOrDefault(emptyList())
      }
      val main = results[0] + results[1] + results[2] + results[3]
      val taken = main.map { it.url }.toHashSet()
      val classics = results[4].filter { it.url !in taken }.map {
        it.copy(library = if (it.group == "منوعات") "أفلام كلاسيكية" else "أفلام ${it.group}")
      }
      return (main + classics + results[5] + results[6] + results[7] + results[8] + results[9] + results[10] + results[11] + results[12]).distinctBy { it.url }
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
