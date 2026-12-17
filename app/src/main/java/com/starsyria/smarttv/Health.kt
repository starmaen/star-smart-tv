package com.starsyria.smarttv

import android.content.Context
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** فاحص الروابط: تُخفى القناة فقط إذا تعطلت كل روابطها */
object Health {
  private fun prefs(c: Context) = c.getSharedPreferences("app", Context.MODE_PRIVATE)
  fun dead(c: Context): Set<String> = prefs(c).getStringSet("dead", emptySet())!!
  fun reset(c: Context) = prefs(c).edit().remove("dead").apply()

  private fun alive(url: String) = !url.startsWith("http") || runCatching {
    val c = URL(url).openConnection() as HttpURLConnection
    c.connectTimeout = 8000; c.readTimeout = 8000
    c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 10)")
    try { c.responseCode < 400 } finally { c.disconnect() }
  }.getOrDefault(false)

  /** تُستدعى من خيط خلفي. تعيد عدد المعطلة، أو -1 إذا فشلت كلها (غالباً انقطع النت) */
  fun check(c: Context, channels: List<List<String>>, progress: (Int) -> Unit): Int {
    val pool = Executors.newFixedThreadPool(6)
    val bad = java.util.Collections.synchronizedList(ArrayList<List<String>>())
    val done = AtomicInteger()
    channels.forEach { links ->
      pool.execute {
        if (links.none { alive(it) }) bad.add(links)
        progress(done.incrementAndGet())
      }
    }
    pool.shutdown()
    pool.awaitTermination(30, TimeUnit.MINUTES)
    if (channels.size > 3 && bad.size == channels.size) return -1
    val checked = channels.flatten().toSet()
    prefs(c).edit().putStringSet("dead", (dead(c) - checked) + bad.flatten()).apply()
    return bad.size
  }
}
