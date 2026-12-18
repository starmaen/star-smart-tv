package com.starsyria.smarttv

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.util.LruCache
import android.widget.TextView
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** شعارات القنوات: تحميل في الخلفية بحجم صغير مع ذاكرة مؤقتة */
object Logos {
  private val pool = Executors.newFixedThreadPool(3)
  private val cache = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
    override fun sizeOf(key: String, value: Bitmap) = value.byteCount
  }
  private val failed = java.util.Collections.synchronizedSet(HashSet<String>())

  fun bind(row: TextView, url: String, sizeDp: Int = 44) {
    row.tag = url
    val size = Ui.px(row.context, sizeDp)
    fun show(b: Bitmap?) {
      // مربع فارغ بنفس الحجم حتى تبقى الأسماء مصطفة
      val d = if (b == null) android.graphics.drawable.ColorDrawable(0x22FF9F1C) else BitmapDrawable(row.resources, b)
      d.setBounds(0, 0, size, size)
      row.setCompoundDrawablesRelative(d, null, null, null)
    }
    row.compoundDrawablePadding = Ui.px(row.context, 12)
    show(cache.get(url))
    if (!url.startsWith("http") || cache.get(url) != null || url in failed) return
    pool.execute {
      if (row.tag != url) return@execute
      val bitmap = runCatching {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 6000; c.readTimeout = 6000
        val bytes = c.inputStream.use { it.readBytes() }
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        o.inSampleSize = maxOf(1, maxOf(o.outWidth, o.outHeight) / size)
        o.inJustDecodeBounds = false
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
      }.getOrNull()
      if (bitmap == null) failed.add(url) else {
        cache.put(url, bitmap)
        row.post { if (row.tag == url) show(bitmap) }
      }
    }
  }
}
