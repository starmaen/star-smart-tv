package com.starsyria.smarttv

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** مزوّدو الترجمة: gemini أو whisper (تفريغ ثم ترجمة) أو chat (صوت مباشر، صيغة OpenAI) */
object Providers {
  private const val PROMPT = "ترجم إلى العربية. أعد الترجمة فقط دون شرح. إن لم يوجد كلام فأعد رداً فارغاً."
  private fun prefs(c: Context) = c.getSharedPreferences("app", Context.MODE_PRIVATE)

  fun list(c: Context): List<JSONObject> {
    val p = prefs(c)
    var raw = p.getString("providers", null)
    val old = p.getString("gkey", "")!!
    if (raw == null && old.isNotEmpty()) raw = JSONArray().put(JSONObject().put("name", "Gemini")
      .put("type", "gemini").put("base", "https://generativelanguage.googleapis.com/v1beta")
      .put("model", p.getString("gmodel", "gemini-3.8-flash")).put("key", old).put("on", true)).toString()
    val a = JSONArray(raw ?: "[]")
    return (0 until a.length()).map { a.getJSONObject(it) }
  }

  fun save(c: Context, items: List<JSONObject>) =
    prefs(c).edit().putString("providers", JSONArray(items).toString()).remove("gkey").apply()

  private fun post(url: String, type: String, body: ByteArray, header: Pair<String, String>): JSONObject {
    if (!url.startsWith("https://")) error("العنوان يجب أن يبدأ بـ https")
    val c = URL(url).openConnection() as HttpURLConnection
    c.connectTimeout = 15000; c.readTimeout = 30000; c.doOutput = true
    c.instanceFollowRedirects = false
    c.setRequestProperty("Content-Type", type)
    c.setRequestProperty(header.first, header.second)
    c.outputStream.use { it.write(body) }
    val code = c.responseCode
    if (code != 200) error(when (code) {
      429 -> "تجاوزت حد الاستخدام"; 401, 403 -> "المفتاح مرفوض"; 404 -> "العنوان أو النموذج غير صحيح"
      else -> "HTTP $code" })
    return JSONObject(c.inputStream.bufferedReader().use { it.readText() })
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

  /** يجرب المزوّدين المشغّلين بالترتيب حتى ينجح أحدهم */
  fun translateAny(c: Context, wav: ByteArray): String {
    var last = "لا يوجد مزوّد مشغّل"
    for (p in list(c).filter { it.optBoolean("on") }) {
      try { return translate(p, wav) } catch (e: Exception) { last = "${p.optString("name")}: ${e.message}" }
    }
    error(last)
  }
}
