package com.starsyria.smarttv

import android.app.Activity
import android.app.AlertDialog
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import kotlin.concurrent.thread

class ProviderMenu(private val a: Activity) {
  private val kinds = listOf(
    Triple("chat", "صوت مباشر (OpenAI متوافق)", "مثل OpenRouter أو أي منصة تقبل الصوت"),
    Triple("whisper", "تفريغ صوت ثم ترجمة (OpenAI متوافق)", "مثل Groq أو OpenAI"),
    Triple("fasterwhisper", "تفريغ محلي سريع (faster-whisper)", "خادم faster-whisper محلي بواجهة OpenAI"),
    Triple("text", "ترجمة نص فقط (متوافق OpenAI)", "نماذج نصية مثل DeepSeek؛ تفريغ الصوت يتولاه Gemini أو Whisper"),
    Triple("libretranslate", "ترجمة نص محلية مجانية (LibreTranslate)", "خادم LibreTranslate على جهازك أو الشبكة، بلا مفتاح: http://192.168.1.5:5000"),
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
      mark(it) + (if (!it.optBoolean("on")) "⛔ " else "") + it.optString("name") +
        Providers.modelList(it).size.let { n -> if (n > 1) " ($n نماذج)" else "" } + (if (i == 0 && it.optBoolean("on")) " ⭐" else "")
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
    if (p.optString("type") != "libretranslate") acts.add("جلب النماذج")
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
      val result = runCatching { Providers.check(p) }
      a.runOnUiThread {
        if (a.isFinishing) return@runOnUiThread
        val ok = result.getOrNull()?.first == true
        update(p) { it.put("status", if (ok) "ok" else "fail") }
        val msg = result.fold({ (good, report) -> (if (good) "✅ يعمل، وأي نموذج يتعطل يكمل بعده التالي تلقائياً\n\n" else "") + report },
          { "❌ ${it.message}" })
        AlertDialog.Builder(a).setTitle(p.optString("name")).setMessage(msg)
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
          } else chooseModels(p, list)
        }, {
          AlertDialog.Builder(a).setTitle(p.optString("name")).setMessage("❌ تعذّر الجلب: ${it.message}")
            .setPositiveButton("حسناً") { _, _ -> show() }.show()
        })
      }
    }
  }

  /** اختيار عدة نماذج: الأول أساسي والباقي احتياط يُستخدم تلقائياً عند تعطل ما قبله */
  private fun chooseModels(p: JSONObject, list: List<String>) {
    val chosen = Providers.modelList(p).filter { it in list }.toMutableList()
    val checked = BooleanArray(list.size) { list[it] in chosen }
    AlertDialog.Builder(a).setTitle("النماذج (الأول أساسي والباقي احتياط)")
      .setMultiChoiceItems(list.toTypedArray(), checked) { _, i, on ->
        if (on) { if (list[i] !in chosen) chosen.add(list[i]) } else chosen.remove(list[i])
      }
      .setPositiveButton("حفظ") { _, _ ->
        if (chosen.isEmpty()) show() else {
          val picked = chosen.toList()
          update(p) { it.put("models", JSONArray(picked)).put("model", picked[0]).put("status", "") }
          if (p.optString("type") in setOf("whisper", "fasterwhisper")) pick("نموذج تفريغ الصوت", list) { j ->
            update(p) { it.put("stt", list[j]).put("status", "") }; show()
          } else show()
        }
      }.setNegativeButton("إلغاء") { _, _ -> show() }.show()
  }

  private fun edit(index: Int, p: JSONObject) {
    val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 16, 40, 0) }
    val libre = p.optString("type") == "libretranslate"
    val labels = mutableListOf("name" to "الاسم", "key" to (if (libre) "مفتاح API (اختياري)" else "مفتاح API"),
      "base" to "عنوان المنصة (https، وhttp مسموح للخوادم المحلية)")
    if (!libre) labels.add("model" to "النماذج (افصل بفاصلة، الأول أساسي)")
    if (p.optString("type") in setOf("whisper", "fasterwhisper")) labels.add("stt" to "نموذج تفريغ الصوت")
    val fields = labels.map { (k, h) ->
      k to EditText(a).apply {
        hint = h; setSingleLine()
        setText(if (k == "model") Providers.modelList(p).joinToString(", ") else p.optString(k)); box.addView(this)
      }
    }
    AlertDialog.Builder(a).setTitle("بيانات المزوّد")
      .setView(ScrollView(a).apply { addView(box) })
      .setPositiveButton("حفظ") { _, _ ->
        fields.forEach { (k, f) -> p.put(k, f.text.toString().trim()) }
        p.remove("models")
        val ml = Providers.modelList(p)
        p.put("models", JSONArray(ml)).put("model", ml.firstOrNull() ?: "")
        if (p.optString("name").isBlank()) p.put("name", p.optString("base").ifBlank { "مزوّد" })
        p.put("status", "")
        val items = Providers.list(a).toMutableList()
        if (index < 0) items.add(p)
        else if (index < items.size) items[index] = p else items.add(p)
        Providers.save(a, items)
        // مزوّد جديد بلا نموذج: اجلب النماذج فوراً ليختار المستخدم منها
        if (index < 0 && !libre && ml.isEmpty() && p.optString("base").isNotBlank()) fetchModels(p) else show()
      }.setNegativeButton("إلغاء", null).show()
  }
}
