package com.starsyria.smarttv

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/** خطأ من المنصة مع رمز HTTP (0 = تعذّر الاتصال أصلاً) */
class ApiError(val code: Int, message: String) : Exception(message)

/** مزوّدو الترجمة: Gemini مثبّت، وأي مزوّد آخر يُضاف بالاسم والمفتاح والعنوان، ولكل مزوّد عدة نماذج احتياطية */
object Providers {
  const val GEMINI_BASE = "https://generativelanguage.googleapis.com/v1beta"
  const val GEMINI_MODEL = "gemini-2.5-flash"
  private const val PROMPT = "ترجم إلى العربية. أعد الترجمة فقط دون شرح. إن لم يوجد كلام فأعد رداً فارغاً."
  private const val STT_PROMPT = "اكتب نص الكلام المسموع في هذا المقطع كما هو بلغته الأصلية فقط دون ترجمة أو شرح. إن لم يوجد كلام فأعد رداً فارغاً."
  private const val UA = "Mozilla/5.0 (Linux; Android 13) StarSmartTV/1.0"
  private fun prefs(c: Context) = c.getSharedPreferences("app", Context.MODE_PRIVATE)

  /** نموذج/مزوّد فشل مؤخراً: يُؤجَّل مؤقتاً ليكمل التالي بلا انتظار */
  private val cooldown = ConcurrentHashMap<String, Long>()
  private fun idOf(p: JSONObject, m: String) = p.optString("name") + "|" + p.optString("base") + "|" + m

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

  /** قائمة نماذج المزوّد بالترتيب: الأول أساسي والباقي احتياط */
  fun modelList(p: JSONObject): List<String> {
    val l = ArrayList<String>()
    val arr = p.optJSONArray("models")
    if (arr != null) for (i in 0 until arr.length()) {
      val s = arr.optString(i).trim()
      if (s.isNotEmpty()) l.add(s)
    }
    if (l.isEmpty()) l.addAll(p.optString("model").split(Regex("[,،\\s]+")).filter { it.isNotEmpty() })
    return l.distinct()
  }

    private fun errorFor(code: Int, body: String, url: String, loc: String?): String {
    // الرد قد يكون صفحة HTML كاملة (مثل صفحة 403 من Google) فلا تُعرض وسومها للمستخدم
    val raw = if (body.contains("<html", true) || body.contains("<!doctype", true) || body.contains("<body", true)) {
      Regex("<title[^>]*>(.*?)</title>", RegexOption.DOT_MATCHES_ALL).find(body)?.groupValues?.getOrNull(1)
        ?: body.replace(Regex("<[^>]*>"), " ")
    } else body
    val isHtml = raw !== body
    val jsonMsg = if (isHtml) null else runCatching { JSONObject(body).optJSONObject("error")?.optString("message") }.getOrNull()
    val detail = (if (!jsonMsg.isNullOrBlank()) jsonMsg else raw).replace(Regex("\\s+"), " ").trim().take(160)
    val base = when (code) {
      301, 302, 307, 308 -> "تحويل إلى ${loc ?: "عنوان آخر"} (صحّح عنوان المنصة)"
      400 -> "طلب مرفوض (النموذج لا يدعم هذا النوع أو الصيغة غير مقبولة)"
      429 -> "تجاوزت حد الاستخدام"
      401 -> "المفتاح غير صالح أو منتهي (تحقق من مفتاح API)"
      403 -> if (isHtml) "الطلب حُجب قبل فحص المفتاح (الرد صفحة HTML وليس JSON): غالباً حجب شبكة/منطقة أو ترويسة مرفوضة وليس خطأ في المفتاح أو النموذج (403)"
        else "المفتاح غير صالح أو لا يملك صلاحية لهذا النموذج (403)"
      404 -> "العنوان أو النموذج غير صحيح"
      else -> "HTTP $code"
    }
    val where = url.substringAfter("://").take(70)
    return if (detail.isEmpty()) "$base [$where]" else "$base: $detail [$where]"
  }

    /** https إلزامي لكل عنوان خارجي، وhttp مسموح للخوادم المحلية فقط (faster-whisper محلي) */
  private fun checkHttps(url: String) {
    if (url.startsWith("https://")) return
    if (url.startsWith("http://")) {
      val host = url.removePrefix("http://").substringBefore('/').substringBefore(':').lowercase()
      val local = host == "localhost" || host == "127.0.0.1" || host == "10.0.2.2" || host == "::1" ||
        host.startsWith("192.168.") || host.startsWith("10.") || host.startsWith("172.16.") ||
        host.startsWith("172.17.") || host.startsWith("172.18.") || host.startsWith("172.19.") ||
        host.startsWith("172.2") || host.startsWith("172.30.") || host.startsWith("172.31.")
      if (local) return
    }
    error("العنوان يجب أن يبدأ بـ https (يُسمح بـ http للخوادم المحلية فقط)")
  }

  /** يوحّد عنوان المنصة: يزيل ما يلصقه المستخدم من مسارات كاملة ويضيف /v1 إن كتب الدومين فقط */
  fun baseOf(p: JSONObject): String {
    var b = p.optString("base").trim().trimEnd('/')
    if (b.isEmpty()) error("عنوان المنصة فارغ")
    for (s in listOf("/chat/completions", "/audio/transcriptions", "/models")) {
      if (b.endsWith(s)) b = b.removeSuffix(s).trimEnd('/')
    }
    checkHttps(b)
    val path = b.substringAfter("://").substringAfter('/', "")
    if (path.isEmpty()) b += when (p.optString("type")) { "gemini" -> "/v1beta"; "libretranslate" -> ""; else -> "/v1" }
    return b
  }

  private fun call(method: String, url: String, type: String?, body: ByteArray?, header: Pair<String, String>?, readMs: Int): JSONObject {
    checkHttps(url)
    val c = URL(url).openConnection() as HttpURLConnection
    try {
      c.requestMethod = method
      c.connectTimeout = 10000; c.readTimeout = readMs
      c.instanceFollowRedirects = false
      // Google يرفض أحياناً الطلبات ذات ترويسات متصفح مزيّفة (رد HTML 403)، فلا نضيف شيئاً لعناوين Google
      // كما كان في النسخة التي كانت تعمل. باقي المنصات (Cloudflare وغيرها) تحتاج User-Agent.
      if (!url.contains("googleapis.com")) {
        c.setRequestProperty("User-Agent", UA)
        c.setRequestProperty("Accept", "application/json")
      }
      if (type != null) c.setRequestProperty("Content-Type", type)
      if (header != null && header.second.isNotEmpty()) c.setRequestProperty(header.first, header.second)
      if (body != null) { c.doOutput = true; c.outputStream.use { it.write(body) } }
      val code = c.responseCode
      if (code != 200) {
        val msg = runCatching { c.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty() }.getOrDefault("")
        throw ApiError(code, errorFor(code, msg, url, c.getHeaderField("Location")))
      }
      val text = c.inputStream.bufferedReader().use { it.readText() }
      return try { JSONObject(text) } catch (e: Exception) {
        throw ApiError(200, "الرد ليس JSON، العنوان غير صحيح غالباً: ${text.replace(Regex("\\s+"), " ").take(80)}")
      }
    } catch (e: IOException) {
      throw ApiError(0, "تعذّر الاتصال (${e.javaClass.simpleName}): ${e.message ?: ""}")
    } finally {
      c.disconnect()
    }
  }

  private fun auth(p: JSONObject): Pair<String, String>? {
    val key = p.optString("key")
    if (key.isEmpty()) return null
    return if (p.optString("type") == "gemini") "x-goog-api-key" to key else "Authorization" to "Bearer $key"
  }

  /** جلب كل النماذج المتاحة داخل المنصة لاختيار واحد أو أكثر منها */
  fun models(p: JSONObject): List<String> {
    val gemini = p.optString("type") == "gemini"
    val url = baseOf(p) + "/models" + if (gemini) "?pageSize=1000" else ""
    val json = call("GET", url, null, null, auth(p), 30000)
    val arr = if (gemini) json.optJSONArray("models") else json.optJSONArray("data") ?: json.optJSONArray("models")
    val out = ArrayList<String>()
    if (arr != null) for (i in 0 until arr.length()) {
      val o = arr.optJSONObject(i) ?: continue
      val id = if (gemini) o.optString("name").removePrefix("models/")
        else o.optString("id").ifEmpty { o.optString("name") }
      if (id.isNotEmpty()) out.add(id)
    }
    return out.distinct()
  }

  private fun need(v: String, what: String): String {
    if (v.isBlank()) error("لم يُحدَّد $what (افتح تعديل أو جلب النماذج)")
    return v
  }

  private fun chat(p: JSONObject, model: String, content: Any, readMs: Int): String {
    val body = JSONObject().put("model", need(model, "نموذج"))
      .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
    val out = call("POST", baseOf(p) + "/chat/completions", "application/json", body.toString().toByteArray(), auth(p), readMs)
    val msg = out.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
    val c = msg?.opt("content")
    return when (c) {
      is String -> c.trim()
      is JSONArray -> (0 until c.length()).joinToString("") { c.optJSONObject(it)?.optString("text").orEmpty() }.trim()
      else -> ""
    }
  }

  private fun transcribe(p: JSONObject, wav: ByteArray, readMs: Int): String {
    val stt = need(p.optString("stt"), "نموذج تفريغ الصوت")
    val b = "star${System.nanoTime()}"
    val head = "--$b\r\nContent-Disposition: form-data; name=\"model\"\r\n\r\n$stt\r\n" +
      "--$b\r\nContent-Disposition: form-data; name=\"file\"; filename=\"a.wav\"\r\nContent-Type: audio/wav\r\n\r\n"
    return call("POST", baseOf(p) + "/audio/transcriptions", "multipart/form-data; boundary=$b",
      head.toByteArray() + wav + "\r\n--$b--\r\n".toByteArray(), auth(p), readMs).optString("text").trim()
  }

  private fun geminiCall(p: JSONObject, model: String, parts: JSONArray, readMs: Int): String {
    val m = need(model, "نموذج").removePrefix("models/")
    val out = call("POST", "${baseOf(p)}/models/$m:generateContent", "application/json",
      JSONObject().put("contents", JSONArray().put(JSONObject().put("parts", parts))).toString().toByteArray(), auth(p), readMs)
    val r = out.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
    return if (r == null) "" else (0 until r.length()).joinToString("") { r.getJSONObject(it).optString("text") }.trim()
  }

  /** ترجمة نص عبر LibreTranslate (مجاني ومحلي، بلا نموذج ولا مفتاح إلزامي) */
  private fun libreTranslate(p: JSONObject, text: String, readMs: Int): String {
    if (text.isBlank()) return ""
    val body = JSONObject().put("q", text).put("source", "auto").put("target", "ar").put("format", "text")
    if (p.optString("key").isNotBlank()) body.put("api_key", p.optString("key"))
    val out = call("POST", baseOf(p) + "/translate", "application/json", body.toString().toByteArray(), null, readMs)
    return out.optString("translatedText").trim()
  }

  /** ترجمة مقطع صوتي بنموذج محدد من مزوّد محدد */
  fun translateOne(p: JSONObject, model: String, wav: ByteArray, test: Boolean = false, readMs: Int = 25000, transcript: String? = null): String {
    val audio = Base64.encodeToString(wav, Base64.NO_WRAP)
    return when (p.optString("type")) {
      // مزوّد نصي فقط: يترجم نصاً فُرّغ مسبقاً من مزوّد آخر ولا يستقبل الصوت أبداً
      "text" -> {
        val src = if (test) "Hello" else (transcript ?: error("لا يوجد نص مفرَّغ"))
        if (src.isEmpty()) "" else chat(p, model, "$PROMPT\n\n$src", readMs)
      }
      "gemini" -> geminiCall(p, model, JSONArray().put(JSONObject().put("text", PROMPT)).put(JSONObject().put("inline_data",
        JSONObject().put("mime_type", "audio/wav").put("data", audio))), readMs)
            "whisper" -> {
        val text = try { transcribe(p, wav, readMs) } catch (e: ApiError) { throw ApiError(e.code, "تفريغ الصوت: ${e.message}") }
        val src = if (test) "Hello" else text
        if (src.isEmpty()) "" else chat(p, model, "$PROMPT\n\n$src", readMs)
      }
            "fasterwhisper" -> {
        // خادم faster-whisper المحلي يخدم /audio/transcriptions فقط ولا يملك /chat/completions،
        // فهو مصدر تفريغ لا مترجم: transcribeAny يأخذ منه النص ثم يترجمه Gemini أو مزوّد نصي (text) أو LibreTranslate
        throw ApiError(0, "faster-whisper للتفريغ فقط: يُستخدم تلقائياً لتحويل الصوت إلى نص ثم يترجم Gemini أو مزوّد نصي (text) أو LibreTranslate")
      }
      "libretranslate" -> {
        val src = if (test) "Hello" else (transcript ?: error("لا يوجد نص مفرَّغ"))
        libreTranslate(p, src, readMs)
      }
      else -> chat(p, model, JSONArray().put(JSONObject().put("type", "text").put("text", PROMPT))
        .put(JSONObject().put("type", "input_audio")
          .put("input_audio", JSONObject().put("data", audio).put("format", "wav"))), readMs)
    }
  }

  /** طلب نصي بسيط للتمييز بين "الاتصال سليم" و"النموذج لا يقبل الصوت" */
  private fun textPing(p: JSONObject, model: String): String =
    if (p.optString("type") == "gemini") geminiCall(p, model, JSONArray().put(JSONObject().put("text", "hi")), 30000)
    else chat(p, model, "hi", 30000)

  /** فحص مفصّل: المفتاح والعنوان ثم كل نموذج على حدة. يعيد (يعمل؟، تقرير) */
  fun check(p: JSONObject): Pair<Boolean, String> {
    val sb = StringBuilder()
    if (p.optString("type") != "libretranslate") try {
      sb.append("✅ الاتصال والمفتاح سليم (").append(models(p).size).append(" نموذج)\n")
    } catch (e: Exception) {
      if (e is ApiError && (e.code == 401 || e.code == 403 || e.code == 0)) return false to "❌ ${e.message}"
      sb.append("⚠️ تعذّر جلب القائمة (لا يمنع العمل): ${e.message}\n")
    }
        val ms = modelList(p).ifEmpty {
      when (p.optString("type")) {
        "fasterwhisper" -> if (p.optString("stt").isNotBlank()) listOf(p.optString("stt")) else emptyList()
        "libretranslate" -> listOf("")
        else -> emptyList()
      }
    }
    if (ms.isEmpty()) return false to (sb.toString() + "❌ لم يُختر أي نموذج. اختر «جلب النماذج».").trim()
    val silence = LiveTranslator.wav(ByteArray(32000), 16000)
    var ok = false
    for (m in ms) {
      cooldown.remove(idOf(p, m))
            try {
        if (p.optString("type") == "fasterwhisper") {
          // خادم تفريغ محلي: نجاح التفريغ وحده يعني أنه يعمل (لا يملك /chat/completions)
          transcribe(p, silence, 45000)
          sb.append("✅ ").append(m).append(": التفريغ يعمل\n"); ok = true
        } else {
          translateOne(p, m, silence, true, 45000)
          sb.append("✅ ").append(m).append(": يعمل\n"); ok = true
        }
      } catch (e: Exception) {
        val textOk = runCatching { textPing(p, m) }.isSuccess
        sb.append("❌ ").append(m).append(": ")
        if (textOk) sb.append("الاتصال سليم لكن الصوت فشل: ")
        sb.append(e.message).append("\n")
      }
    }
    return ok to sb.toString().trim()
  }

  /** المزوّدون المشغّلون والجاهزون للترجمة، الأساسي أولاً ثم من نجح فحصه */
    fun ready(c: Context): List<JSONObject> = list(c).filter {
    it.optBoolean("on") &&
      (it.optString("type") != "gemini" || it.optString("key").isNotEmpty()) &&
      (it.optString("type") !in setOf("whisper", "fasterwhisper") || it.optString("stt").isNotBlank())
  }

  /** هل يوجد مزوّد ترجمة فعلي؟ faster-whisper وحده للتفريغ فقط ولا يترجم */
  fun canTranslate(c: Context): Boolean = ready(c).any { it.optString("type") != "fasterwhisper" }

  private fun coolFor(e: Exception): Long = when ((e as? ApiError)?.code) {
    401, 403, 404 -> 600_000L
    400 -> 120_000L
    429 -> 90_000L
    else -> 30_000L
  }

  /** تفريغ الصوت إلى نص بأول مصدر صالح: مزوّد Whisper أو Gemini (للمزوّدين النصيين) */
  fun transcribeAny(c: Context, wav: ByteArray): String {
    val now = System.currentTimeMillis()
            val sources = ready(c).filter {
      it.optString("type") == "gemini" ||
        (it.optString("type") in setOf("whisper", "fasterwhisper") && it.optString("stt").isNotBlank())
    }
    if (sources.isEmpty()) error("المزوّد النصي يحتاج مصدراً لتفريغ الصوت: أضف مزوّد Whisper (مثل Groq) أو فعّل Gemini")
    val live = sources.filter { (cooldown[idOf(it, "stt")] ?: 0L) <= now }
    val errors = ArrayList<String>()
    for (p in (if (live.isEmpty()) sources else live).take(2)) {
      try {
        val t = if (p.optString("type") == "gemini") {
          val m = modelList(p).firstOrNull() ?: GEMINI_MODEL
          geminiCall(p, m, JSONArray().put(JSONObject().put("text", STT_PROMPT)).put(JSONObject().put("inline_data",
            JSONObject().put("mime_type", "audio/wav").put("data", Base64.encodeToString(wav, Base64.NO_WRAP)))), 20000)
        } else transcribe(p, wav, 20000)
        cooldown.remove(idOf(p, "stt"))
        return t
      } catch (e: Exception) {
        cooldown[idOf(p, "stt")] = System.currentTimeMillis() + coolFor(e)
        errors.add("تفريغ ${p.optString("name")}: ${e.message}")
      }
    }
    error(errors.joinToString(" | ").take(300))
  }

  /** يجرّب النماذج والمزوّدين بالترتيب: ما فشل يُؤجَّل مؤقتاً فيكمل التالي فوراً دون توقف */
  fun translateAny(c: Context, wav: ByteArray): String {
    val all = ready(c)
    if (all.isEmpty()) error("أضف مفتاح Gemini أو مزوّداً آخر من قائمة المزوّدين")
    val ordered = listOf(all.first()) + all.drop(1).sortedBy {
      when (it.optString("status")) { "ok" -> 0; "fail" -> 2; else -> 1 }
    }
    val pairs = ordered.flatMap { p -> modelList(p).ifEmpty { listOf("") }.map { m -> p to m } }
    val now = System.currentTimeMillis()
    val live = pairs.filter { (cooldown[idOf(it.first, it.second)] ?: 0L) <= now }
    val errors = ArrayList<String>()
    var transcript: String? = null
    for ((p, m) in (if (live.isEmpty()) pairs else live).take(4)) {
            try {
        // مزوّد التفريغ المحلي لا يترجم: نأخذ منه النص ثم نكمل لمزوّد ترجمة (Gemini أو text)
        if (p.optString("type") == "fasterwhisper") {
          if (transcript == null) transcript = transcribeAny(c, wav)
          continue
        }
        if (p.optString("type") in setOf("text", "libretranslate") && transcript == null) transcript = transcribeAny(c, wav)
        val t = translateOne(p, m, wav, transcript = transcript)
        cooldown.remove(idOf(p, m))
        return t
      } catch (e: Exception) {
        cooldown[idOf(p, m)] = System.currentTimeMillis() + coolFor(e)
        errors.add("${p.optString("name")}/$m: ${e.message}")
      }
    }
    error(errors.joinToString(" | ").ifEmpty {
      "مزوّد التفريغ faster-whisper يحتاج مزوّد ترجمة: أضف Gemini أو مزوّد نصي (text) أو LibreTranslate"
    }.take(300))
  }

  /**
   * ترجمة نص جاهز (يأتي من التفريغ المحلي في الترجمة المباشرة المجانية).
   * يجرّد المزوّدين النصيين بالترتيب: LibreTranslate (بلا مفتاح) أولاً، ثم Gemini النصي، ثم نماذج text.
   * يُستخدم في وضع "الترجمة المباشرة المجانية" كخيار أساسي، والمزوّدون الحاليون بدورهم خيار ثانٍ.
   */
  fun translateText(c: Context, text: String): String {
    val src = text.trim()
    if (src.isEmpty()) return ""
    val now = System.currentTimeMillis()
    val providers = ready(c).filter { it.optString("type") in setOf("libretranslate", "gemini", "text") }
    if (providers.isEmpty()) error("لا يوجد مزوّد ترجمة نصية: أضف LibreTranslate (مجاني) أو Gemini أو مزوّد text")
    val ordered = listOf(providers.first()) + providers.drop(1).sortedBy {
      when (it.optString("status")) { "ok" -> 0; "fail" -> 2; else -> 1 }
    }
    val pairs = ordered.flatMap { p -> modelList(p).ifEmpty { listOf("") }.map { m -> p to m } }
    val live = pairs.filter { (cooldown[idOf(it.first, it.second)] ?: 0L) <= now }
    val errors = ArrayList<String>()
    for ((p, m) in (if (live.isEmpty()) pairs else live).take(3)) {
      try {
        val t = when (p.optString("type")) {
          "libretranslate" -> libreTranslate(p, src, 20000)
          "gemini" -> geminiCall(p, m, JSONArray().put(JSONObject().put("text", PROMPT)).put(JSONObject().put("text", src)), 20000)
          else -> chat(p, m, "$PROMPT\n\n$src", 20000)
        }
        cooldown.remove(idOf(p, m))
        if (t.isNotBlank()) return t
      } catch (e: Exception) {
        cooldown[idOf(p, m)] = System.currentTimeMillis() + coolFor(e)
        errors.add("${p.optString("name")}/$m: ${e.message}")
      }
    }
    error(errors.joinToString(" | ").ifEmpty { "لا يوجد مزوّد ترجمة نصية يعمل" }.take(300))
  }
}
