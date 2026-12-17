package com.starsyria.smarttv

import android.app.Activity
import android.app.AlertDialog
import android.widget.*
import org.json.JSONObject
import kotlin.concurrent.thread

class ProviderMenu(private val a: Activity) {
  private val kinds = listOf(
    Triple("chat", "صوت مباشر (OpenAI متوافق)", "مثل OpenRouter أو أي منصة تقبل الصوت"),
    Triple("whisper", "تفريغ صوت ثم ترجمة (OpenAI متوافق)", "مثل Groq أو OpenAI"),
    Triple("gemini", "Gemini (متوافق)", "أي عنوان بنفس واجهة Google Gemini"))

  private fun pick(title: String, names: List<String>, done: (Int) -> Unit) {
    AlertDialog.Builder(a).setTitle(title).setItems(names.toTypedArray()) { _, i -> done(i) }.show()
  }

  private fun mark(p: JSONObject) = when (p.optString("status")) {
    "ok" -> "🟢 "
    "fail" -> "🔴 "
    else -> "⚪ "
  }

  fun show() {
    val items = Providers.list(a)
    val names = items.mapIndexed { i, it ->
      mark(it) + (if (!it.optBoolean("on")) "⛔ " else "") + it.optString("name") + (if (i == 0 && it.optBoolean("on")) " ⭐" else "")
    } + "➕ إضافة مزوّد"
    pick("مزوّدو الترجمة", names) { i ->
      if (i < items.size) actions(i) else add()
    }
  }

  private fun add() {
    pick("نوع المنصة", kinds.map { it.second }) { n ->
      val k = kinds[n].first
      edit(-1, JSONObject().put("name", "").put("type", k).put("base", "").put("model", "")
        .put("stt", "").put("key", "").put("on", true).put("status", ""))
    }
  }

  private fun actions(i: Int) {
    val items = Providers.list(a).toMutableList()
    val p = items[i]
    val acts = mutableListOf("فحص الاتصال", if (p.optBoolean("on")) "إيقاف" else "تشغيل")
    if (i != 0) acts.add("اجعله الأساسي للترجمة")
    acts.add("جلب النماذج")
    acts.add("تعديل")
    if (!p.optBoolean("builtin")) acts.add("حذف")
    pick(p.optString("name"), acts) { n ->
      when (acts[n]) {
        "فحص الاتصال" -> test(p)
        "إيقاف" -> { items[i].put("on", false); Providers.save(a, items); show() }
        "تشغيل" -> { items[i].put("on", true); Providers.save(a, items); show() }
        "اجعله الأساسي للترجمة" -> { items.removeAt(i); items.add(0, p.put("on", true)); Providers.save(a, items); show() }
        "جلب النماذج" -> fetchModels(p)
        "تعديل" -> edit(i, p)
        "حذف" -> { items.removeAt(i); Providers.save(a, items); show() }
      }
    }
  }

  /** يحدّث بيانات مزوّد محفوظ ثم يحفظ القائمة */
  private fun update(p: JSONObject, block: (JSONObject) -> Unit) {
    val items = Providers.list(a).toMutableList()
    val idx = items.indexOfFirst { it.optString("name") == p.optString("name") && it.optString("base") == p.optString("base") }
    if (idx < 0) return
    block(items[idx])
    Providers.save(a, items)
  }

  private fun test(p: JSONObject) {
    Toast.makeText(a, "جارٍ فحص ${p.optString("name")}…", Toast.LENGTH_SHORT).show()
    thread {
      // ثانية صمت بصيغة WAV للتأكد من المفتاح والعنوان والنموذج
      val result = runCatching { Providers.translate(p, LiveTranslator.wav(ByteArray(32000), 16000), true) }
      a.runOnUiThread {
        if (a.isFinishing) return@runOnUiThread
        update(p) { it.put("status", if (result.isSuccess) "ok" else "fail") }
        AlertDialog.Builder(a).setTitle(p.optString("name"))
          .setMessage(result.fold({ "✅ المزوّد يعمل والترجمة ستستخدمه" }, { "❌ لا يعمل: ${it.message}" }))
          .setPositiveButton("حسناً") { _, _ -> show() }.show()
      }
    }
  }

  private fun fetchModels(p: JSONObject) {
    Toast.makeText(a, "جارٍ جلب النماذج…", Toast.LENGTH_SHORT).show()
    thread {
      val result = runCatching { Providers.models(p) }
      a.runOnUiThread {
        if (a.isFinishing) return@runOnUiThread
        result.fold({ list ->
          if (list.isEmpty()) {
            AlertDialog.Builder(a).setTitle(p.optString("name")).setMessage("لا توجد نماذج متاحة")
              .setPositiveButton("حسناً") { _, _ -> show() }.show()
          } else pick("نموذج الترجمة (${p.optString("name")})", list) { i ->
            update(p) { it.put("model", list[i]).put("status", "") }
            if (p.optString("type") == "whisper") pick("نموذج تفريغ الصوت", list) { j ->
              update(p) { it.put("stt", list[j]).put("status", "") }; show()
            } else show()
          }
        }, {
          AlertDialog.Builder(a).setTitle(p.optString("name")).setMessage("❌ تعذّر الجلب: ${it.message}")
            .setPositiveButton("حسناً") { _, _ -> show() }.show()
        })
      }
    }
  }

  private fun edit(index: Int, p: JSONObject) {
    val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 16, 40, 0) }
    val labels = mutableListOf("name" to "الاسم", "key" to "مفتاح API", "base" to "عنوان المنصة (https)",
      "model" to "نموذج الترجمة")
    if (p.optString("type") == "whisper") labels.add("stt" to "نموذج تفريغ الصوت")
    val fields = labels.map { (k, h) ->
      k to EditText(a).apply { hint = h; setSingleLine(); setText(p.optString(k)); box.addView(this) }
    }
    AlertDialog.Builder(a).setTitle("بيانات المزوّد")
      .setView(ScrollView(a).apply { addView(box) })
      .setPositiveButton("حفظ") { _, _ ->
        fields.forEach { (k, f) -> p.put(k, f.text.toString().trim()) }
        if (p.optString("name").isBlank()) p.put("name", p.optString("base").ifBlank { "مزوّد" })
        p.put("status", "")
        val items = Providers.list(a).toMutableList()
        if (index < 0) items.add(p)
        else if (index < items.size) items[index] = p else items.add(p)
        Providers.save(a, items); show()
      }.setNegativeButton("إلغاء", null).show()
  }
}
