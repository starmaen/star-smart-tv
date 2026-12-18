package com.starsyria.smarttv

object Classify {
  val sections = listOf("الكل", "عربي", "أجنبي مترجم", "أجنبي كلاسيكي", "كاوبوي أمريكي")

  private fun r(p: String) = Regex(p, RegexOption.IGNORE_CASE)
  val genres = listOf(
    "أكشن" to r("أكشن|اكشن|action"), "دراما" to r("دراما|drama"),
    "كوميديا" to r("كوميدي|كوميديا|comedy"), "رعب" to r("رعب|horror"),
    "عائلي" to r("عائلي|عائلة|family"), "رسوم متحركة" to r("رسوم|كرتون|انمي|أنمي|animation|cartoon|anime|kids"),
    "كاوبوي" to r("غربي|كاوبوي|western"), "خيال علمي" to r("خيال|sci-?fi|science fiction|fantasy"),
    "جريمة وغموض" to r("جريمة|غموض|إثارة|اثارة|crime|mystery|thriller|noir"),
    "مغامرة" to r("مغامر|adventure"), "حرب" to r("حرب|حروب|\\bwar\\b"),
    "رومانسي" to r("رومانس|رومانسي|romance"), "وثائقي" to r("وثائقي|documentary"), "تاريخي" to r("تاريخ|history"))

  private val translated = r("مترجم|مترجمة|subbed|\\bsub\\b")
  private val arabic = r("عربي|عربية|arab|\\bar\\b|مصر|egypt|سوري|خليج|لبنان|مغرب")

  fun section(i: Item) = when {
    i.library == Archive.ARABIC || i.library == Archive.ARABIC_SERIES || i.library == Archive.ARABIC_PLAYS -> 1
    i.library == Archive.TRANSLATED || i.library == Archive.TRANSLATED_SERIES -> 2
    i.library == Archive.FOREIGN_PLAYS -> 3
    i.library == Archive.WESTERN -> 4
    i.url.startsWith("ia:") -> 3
    translated.containsMatchIn("${i.group} ${i.name} ${i.tags}") -> 2
    arabic.containsMatchIn("${i.group} ${i.tags}") -> 1
    else -> 0
  }

  fun genre(i: Item) = genres.firstOrNull { it.second.containsMatchIn("${i.group} ${i.name} ${i.tags}") }?.first
}
