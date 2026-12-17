package com.starsyria.smarttv

/**
 * تصنيف القنوات المباشرة (LIVE) — فئات مستقلة تماماً عن تصنيفات الأفلام والمسلسلات
 * الموجودة في Classify.kt. يعتمد على group-title ثم على اسم القناة ككلمات مفتاحية.
 */
object ChannelClassifier {
  val categories = listOf(
    "أطفال", "أخبار", "رياضة", "أفلام", "مسلسلات", "دينية",
    "موسيقى", "وثائقية", "طبخ", "تعليم", "ثقافة", "ترفيه", "عام")

  private fun r(p: String) = Regex(p, RegexOption.IGNORE_CASE)

  /** الترتيب مهم: أول قاعدة مطابقة هي الفئة النهائية. */
  private val rules = listOf(
    "أطفال" to r("kids|child|أطفال|اطفال|للأطفال|cartoon|كرتون|animation|أنمي|انمي|anime|سبيستون|spacetoon|طيور الجنة|براعم|كناري|ميكي|ديزني|disney|nickelodeon|\\bnick\\b|baraem"),
    "أخبار" to r("news|أخبار|اخبار|إخبارية|اخبارية|الجزيرة|jazeera|العربية|arabiya|sky ?news|bbc|cnn|france ?24|\\bdw\\b|الشرق|الحدث|الغد|الميادين|mayadeen|extra ?news|اكسترا|العالم|الاتجاه|صدى البلد|المشهد|reuters|cnbc|bloomberg|اقتصاد|business"),
    "رياضة" to r("sport|رياض|الكأس|كأس|be ?in|الرياضية|match|مباريات|دوري|kooora|كورة|\\bssc\\b|ad ?sport|on ?sport|dmc ?sport"),
    "أفلام" to r("movie|film|cinema|أفلام|افلام|سينما|mbc ?2|mbc ?max|mbc ?action|mbc ?bollywood|fox ?movies|osn ?movies|art ?aflam|روتانا سينما|cinemax|\\btcm\\b|paramount|star ?movies|zee cinema|بوليوود|bollywood"),
    "مسلسلات" to r("series|drama|مسلسل|دراما|mbc ?drama|روتانا دراما|osn ?series|حكايات|zee ?alwan"),
    "دينية" to r("religio|islam|quran|قرآن|قران|دين|دينية|إسلام|اسلام|السنة|السنه|مكة|المدينة|مجد|رسالة|الرحمة|هدى|إقرأ|اقرأ|peace ?tv|الأقصى|aqsa|church|مسيحي|إنجيل|انجيل|gospel|coptic|ماري"),
    "موسيقى" to r("music|موسيق|أغاني|اغاني|أغنية|اغنية|طرب|روتانا|rotana|mazzika|مزيكا|نجوم|دلع|وناسة|wannasah|زمن|موال|mawal|clip"),
    "وثائقية" to r("documentary|وثائق|nat ?geo|national geographic|discovery|animal planet|history|تاريخ|\\barte\\b|nature|طبيعة|حيوانات|المعرفة|علوم|science"),
    "طبخ" to r("cook|food|طبخ|مطبخ|طعام|fatafeat|فتافيت|شيف|chef"),
    "تعليم" to r("educat|تعليم|school|مدرسة|جامعة|university|learn|لغات|math|رياضيات"),
    "ثقافة" to r("cultur|ثقاف|مسرح|theater|أدب|ادب|كتاب|تراث|heritage|فنون|متحف"),
    "ترفيه" to r("entertain|ترفيه|منوع|variety|comedy|كوميدي|\\bfun\\b|life|حياة|mbc ?1|mbc ?masr|mbc ?5|mbc ?4|دبي|abu ?dhabi|أبوظبي|النهار|on ?e|\\bdmc\\b|\\bten\\b|الرافدين|السومرية|سما")
  )

  fun category(i: Item): String {
    val text = "${i.group} ${i.name}".replace(';', ' ')
    return rules.firstOrNull { it.second.containsMatchIn(text) }?.first ?: "عام"
  }
}
