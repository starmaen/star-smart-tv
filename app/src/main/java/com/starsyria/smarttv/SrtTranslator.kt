package com.starsyria.smarttv

/** يترجم نص ملف SRT/VTT على دفعات مرقمة مع إبقاء التوقيت كما هو */
object SrtTranslator {
  fun translate(src: String, engine: (String) -> String, progress: (Int) -> Unit): Pair<String, Int> {
    val blocks = src.replace("\r", "").split(Regex("\n{2,}")).map { it.trim('\n').split("\n") }
    val cues = blocks.indices.filter { i -> blocks[i].any { "-->" in it } }
    val done = HashMap<Int, String>()
    var fails = 0
    fun body(i: Int) = blocks[i].dropWhile { "-->" !in it }.drop(1).joinToString(" ").replace(Regex("<[^>]+>"), "")
    var n = 0
    for (group in cues.chunked(20)) {
      if (fails >= 3) break // المزوّدون متوقفون أو انتهت الحصة
      val ask = group.mapIndexed { k, i -> "[${k + 1}] ${body(i)}" }.joinToString("\n")
      try {
        Regex("\\[(\\d+)]\\s*([^\\[]+)").findAll(engine(ask)).forEach { m ->
          val i = group.getOrNull((m.groupValues[1].toIntOrNull() ?: 0) - 1)
          if (i != null) done[i] = m.groupValues[2].trim()
        }
        fails = 0
      } catch (e: Exception) { fails++; Thread.sleep(5000) }
      n += group.size
      progress(n * 100 / cues.size)
    }
    val out = blocks.indices.joinToString("\n\n") { i ->
      val t = done[i]
      if (t == null) blocks[i].joinToString("\n")
      else (blocks[i].takeWhile { "-->" !in it } + blocks[i].first { "-->" in it } + t).joinToString("\n")
    }
    return out + "\n" to cues.size - done.size
  }
}
