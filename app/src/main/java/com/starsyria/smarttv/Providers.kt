package com.starsyria.smarttv

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** مزوّدو الترجمة: Gemini مثبّت، وأي مزوّد آخر يُضاف بالاسم والمفتاح والعنوان */
object Providers {
  const val GEMINI_BASE = "https://generativelanguage.googleapis.com/v1beta"
  const val GEMINI_MODEL = "gemini-2.5-flash"
  private const val PROMPT = "ترجم إلى العربية. أعد الترجمة فقط دون شرح. إن لم يوجد كلام فأعد رداً فارغاً."
  private fun prefs(c: Context) = c.getSharedPreferences("app", Context.MODE_PRIVATE)

  private fun newGemini(c: Context, key: String, model: String) = JSONObject()
    .put("name", "Gemini").put("type", "gemini").put("base", GEMINI_BASE)
    .put("model", model.ifBlank { GEMINI_MODEL }).put("key", key)
    .put("on", true).put("builtin", true).put("status", "")

  fun list(c: Context): List<JSONObject> {
    val p = prefs(c)
    val raw = p.getString("providers", null)
    val old = p.getString("gkey", "") ?: ""
    val a = JSONArray(raw ?: "[]")
    val out = (0 until a.length()).map { a.getJSONObject(it) }.toMutableList()
    // ترحيل الإصدارات القديمة: Gemini هو المزوّد المثبّت الوحيد
    for (o in out) {
      if (o.optString("type") == "gemini") {
        o.put("builtin", true)
        if (o.optString("model").isBlank() || o.optString("model") == "gemini-3.8-flash") o.put("model", GEMINI_MODEL)
        if (o.optString("base").isBlank()) o.put("base", GEMINI_BASE)
      }
    }
    if (out.none { it.optBoolean("builtin") }) {
      out.add(0, newGemini(c, old, p.getString("gmodel", GEMINI_MODEL) ?: GEMINI_MODEL))
    }
    return out
  }

  fun save(c: Context, items: List<JSONObject>) =
    prefs(c).edit().putString("providers", JSONArray(items).toString()).remove("gkey").apply()

  private fun errorFor(code: Int, body: String): String {
    val detail = body.replace(Regex("\\s+"), " ").trim().take(160)
    val base = when (code) {
      429 -> "تجاوزت حد الاستخدام"
      401, 403 -> "المفتاح مرفوض"
      404 -> "العنوان أو النموذج غير صحيح"
      else -> "HTTP $code"
    }
    return if (detail.isEmpty()) base else "$base: $detail"
  }

  private fun checkHttps(url: String) {
    if (!url.startsWith("https://")) error("العنوان يجب أن يبدأ بـ https")
  }

  private fun post(url: String, type: String, body: ByteArray, header: Pair<String, String>): JSONObject {
    checkHttps(url)
    val c = URL(url).openConnection() as HttpURLConnection
    c.connectTimeout = 15000; c.readTimeout = 45000; c.doOutput = true
    c.instanceFollowRedirects = false
    c.setRequestProperty("Content-Type", type)
    if (header.second.isNotEmpty()) c.setRequestProperty(header.first, header.second)
    c.outputStream.use { it.write(body) }
    val code = c.responseCode
    if (code != 200) {
      val msg = runCatching { c.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty() }.getOrDefault("")
      c.disconnect()
      error(errorFor(code, msg))
    }
    val text = c.inputStream.bufferedReader().use { it.readText() }
    c.disconnect()
    return JSONObject(text)
  }

  /** جلب كل النماذج المتاحة داخل المنصة لاختيار واحد منها */
  fun models(p: JSONObject): List<String> {
    val base = p.getString("base").trimEnd('/')
    checkHttps("$base/models")
    val gemini = p.getString("type") == "gemini"
    val c = URL("$base/models").openConnection() as HttpURLConnection
    c.connectTimeout = 15000; c.readTimeout = 30000; c.instanceFollowRedirects = false
    if (gemini) c.setRequestProperty("x-goog-api-key", p.getString("key"))
    else if (p.getString("key").isNotEmpty()) c.setRequestProperty("Authorization", "Bearer ${p.getString("key")}")
    val code = c.responseCode
    if (code != 200) {
      val msg = runCatching { c.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty() }.getOrDefault("")
      c.disconnect()
      error(errorFor(code, msg))
    }
    val text = c.inputStream.bufferedReader().use { it.readText() }
    c.disconnect()
    val json = JSONObject(text)
    val arr = if (gemini) json.optJSONArray("models") else json.optJSONArray("data") ?: json.optJSONArray("models")
    val out = ArrayList<String>()
    if (arr != null) for (i in 0 until arr.length()) {
      val o = arr.getJSONObject(i)
      val id = if (gemini) o.optString("name").removePrefix("models/")
        else o.optString("id").ifEmpty { o.optString("name") }
      if (id.isNotEmpty()) out.add(id)
    }
    return out.distinct()
  }

  private fun chat(p: JSONObject, content: Any): String {
    val body = JSONObject().put("model", p.getString("model"))
      .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
    return post(p.getString("base").trimEnd('/') + "/chat/completions", "application/json",
      body.toString().toByteArray(), "Authorization" to "Bearer ${p.getString("key")}")
      .getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content").trim()
  }

  private fun transcribe(p: JSONObject, wav: ByteArray): String {
    val b = "star${System.nanoTime()}"
    val head = "--$b\r\nContent-Disposition: form-data; name=\"model\"\r\n\r\n${p.getString("stt")}\r\n" +
      "--$b\r\nContent-Disposition: form-data; name=\"file\"; filename=\"a.wav\"\r\nContent-Type: audio/wav\r\n\r\n"
    return post(p.getString("base").trimEnd('/') + "/audio/transcriptions", "multipart/form-data; boundary=$b",
      head.toByteArray() + wav + "\r\n--$b--\r\n".toByteArray(),
      "Authorization" to "Bearer ${p.getString("key")}").optString("text").trim()
  }

  fun translate(p: JSONObject, wav: ByteArray, test: Boolean = false): String {
    val audio = Base64.encodeToString(wav, Base64.NO_WRAP)
    return when (p.getString("type")) {
      "gemini" -> {
        val parts = JSONArray().put(JSONObject().put("text", PROMPT)).put(JSONObject().put("inline_data",
          JSONObject().put("mime_type", "audio/wav").put("data", audio)))
        val out = post("${p.getString("base").trimEnd('/')}/models/${p.getString("model")}:generateContent",
          "application/json", JSONObject().put("contents", JSONArray().put(JSONObject().put("parts", parts)))
            .toString().toByteArray(), "x-goog-api-key" to p.getString("key"))
        val r = out.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
        if (r == null) "" else (0 until r.length()).joinToString("") { r.getJSONObject(it).optString("text") }.trim()
      }
      "whisper" -> {
        var text = transcribe(p, wav)
        if (test) text = "Hello"
        if (text.isEmpty()) "" else chat(p, "$PROMPT\n\n$text")
      }
      else -> chat(p, JSONArray().put(JSONObject().put("type", "text").put("text", PROMPT))
        .put(JSONObject().put("type", "input_audio")
          .put("input_audio", JSONObject().put("data", audio).put("format", "wav"))))
    }
  }

  /** المزوّدون المشغّلون والجاهزون للترجمة، الأساسي أولاً ثم من نجح فحصه */
  fun ready(c: Context): List<JSONObject> = list(c).filter {
    it.optBoolean("on") && (it.optString("type") != "gemini" || it.optString("key").isNotEmpty())
  }

  /** يجرّب المزوّدين المشغّلين بالترتيب حتى ينجح أحدهم */
  fun translateAny(c: Context, wav: ByteArray): String {
    val all = ready(c)
    if (all.isEmpty()) error("أضف مفتاح Gemini أو مزوّداً آخر من قائمة المزوّدين")
    val ordered = listOf(all.first()) + all.drop(1).sortedBy {
      when (it.optString("status")) { "ok" -> 0; "fail" -> 2; else -> 1 }
    }
    var last = "لا يوجد مزوّد مشغّل"
    for (p in ordered) {
      try { return translate(p, wav) } catch (e: Exception) { last = "${p.optString("name")}: ${e.message}" }
    }
    error(last)
  }
}
