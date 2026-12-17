package com.starsyria.smarttv

import java.io.File

data class Item(val name: String, val group: String, val url: String, val type: Int, val library: String = "", val tags: String = "", val logo: String = "") {
    val section by lazy { Classify.section(this) }
  val genre by lazy { Classify.genre(this) }
  val channel by lazy { ChannelClassifier.category(this) }
}

object Playlist {
  const val LIVE = 0
  const val MOVIE = 1
  const val SERIES = 2
  private val groupAttr = Regex("group-title=\"([^\"]*)\"")
  private val logoAttr = Regex("tvg-logo=\"([^\"]*)\"")
  private val episode = Regex("S\\d{1,2}\\s?E\\d{1,3}", RegexOption.IGNORE_CASE)

  fun parse(file: File): List<Item> {
    val out = ArrayList<Item>()
    var name = ""
    var group = ""
    var logo = ""
    file.forEachLine { raw ->
      val line = raw.trim()
      if (line.startsWith("#EXTINF")) {
        group = groupAttr.find(line)?.groupValues?.get(1)?.ifBlank { null } ?: "عام"
        logo = logoAttr.find(line)?.groupValues?.get(1).orEmpty()
        // الاسم بعد أول فاصلة خارج علامات الاقتباس
        var quoted = false
        var at = -1
        for (i in line.indices) {
          if (line[i] == '"') quoted = !quoted
          else if (line[i] == ',' && !quoted) { at = i; break }
        }
        name = if (at >= 0) line.substring(at + 1).trim() else "بدون اسم"
      } else if (line.isNotEmpty() && !line.startsWith("#") && name.isNotEmpty()) {
        out.add(Item(name, group, line, typeOf(name, line), logo = logo))
        name = ""
      }
    }
    return out
  }

  private fun typeOf(name: String, url: String): Int {
    val u = url.lowercase()
    return when {
      "/series/" in u || episode.containsMatchIn(name) -> SERIES
      "/movie/" in u || u.endsWith(".mp4") || u.endsWith(".mkv") || u.endsWith(".avi") -> MOVIE
      else -> LIVE
    }
  }
}
