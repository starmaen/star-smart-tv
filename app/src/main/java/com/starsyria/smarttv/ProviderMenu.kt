package com.starsyria.smarttv

import android.app.Activity
import android.app.AlertDialog
import android.widget.*
import org.json.JSONObject
import kotlin.concurrent.thread

class ProviderMenu(private val a: Activity) {
  private class Preset(val name: String, val type: String, val base: String, val model: String, val stt: String = "")

  private val presets = listOf(
    Preset("Gemini", "gemini", "https://generativelanguage.googleapis.com/v1beta", "gemini-3.8-flash"),
    Preset("Groq", "whisper", "https://api.groq.com/openai/v1", "llama-3.3-70b-versatile", "whisper-large-v3"),
    Preset("OpenAI", "whisper", "https://api.openai.com/v1", "gpt-4o-mini", "whisper-1"),
    Preset("OpenRouter", "chat", "https://openrouter.ai/api/v1", ""),
    Preset("منصة أخرى (تفريغ ثم ترجمة)", "whisper", "", "", ""),
    Preset("منصة أخرى (صوت مباشر)", "chat", "", ""))

  private fun pick(title: String, names: List<String>, done: (Int) -> Unit) {
    AlertDialog.Builder(a).setTitle(title).setItems(names.toTypedArray()) { _, i -> done(i) }.show()
  }

  fun show() {
    val items = Providers.list(a)
    val names = items.map { (if (it.optBoolean("on")) "✅ " else "⛔ ") + it.optString("name") } + "➕ إضافة مزوّد"
    pick("مزوّدو الترجمة", names) { i ->
      if (i < items.size) actions(i)
      else pick("المنصة", presets.map { it.name }) { n ->
        val p = presets[n]
        edit(-1, JSONObject().put("name", p.name).put("type", p.type).put("base", p.base)
          .put("model", p.model).put("stt", p.stt).put("key", "").put("on", true))
      }
    }
  }

  private fun actions(i: Int) {
    val items = Providers.list(a).toMutableList()
    val p = items[i]
    pick(p.optString("name"), listOf("فحص", if (p.optBoolean("on")) "إيقاف" else "تشغيل",
      "اجعله الأساسي", "تعديل", "حذف")) { n ->
      when (n) {
        0 -> test(p)
        1 -> { p.put("on", !p.optBoolean("on")); Providers.save(a, items); show() }
        2 -> { items.removeAt(i); items.add(0, p.put("on", true)); Providers.save(a, items); show() }
        3 -> edit(i, p)
        4 -> { items.removeAt(i); Providers.save(a, items); show() }
      }
    }
  }

  private fun test(p: JSONObject) {
    Toast.makeText(a, "جارٍ فحص ${p.optString("name")}…", Toast.LENGTH_SHORT).show()
    thread {
      // ثانية صمت بصيغة WAV للتأكد من المفتاح والعنوان والنموذج
      val result = runCatching { Providers.translate(p, LiveTranslator.wav(ByteArray(32000), 16000), true) }
      a.runOnUiThread {
        if (!a.isFinishing) AlertDialog.Builder(a).setTitle(p.optString("name"))
          .setMessage(result.fold({ "✅ المزوّد يعمل" }, { "❌ لا يعمل: ${it.message}" }))
          .setPositiveButton("حسناً") { _, _ -> show() }.show()
      }
    }
  }

  private fun edit(index: Int, p: JSONObject) {
    val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 16, 40, 0) }
    val labels = mutableListOf("name" to "الاسم", "key" to "مفتاح API", "base" to "عنوان المنصة (https)",
      "model" to "نموذج الترجمة")
    if (p.getString("type") == "whisper") labels.add("stt" to "نموذج تفريغ الصوت")
    val fields = labels.map { (k, h) ->
      k to EditText(a).apply { hint = h; setSingleLine(); setText(p.optString(k)); box.addView(this) }
    }
    AlertDialog.Builder(a).setTitle("بيانات المزوّد")
      .setView(ScrollView(a).apply { addView(box) })
      .setPositiveButton("حفظ") { _, _ ->
        fields.forEach { (k, f) -> p.put(k, f.text.toString().trim()) }
        val items = Providers.list(a).toMutableList()
        if (index < 0) items.add(p) else items[index] = p
        Providers.save(a, items); show()
      }.setNegativeButton("إلغاء", null).show()
  }
}
