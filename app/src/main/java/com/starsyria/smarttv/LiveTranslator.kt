package com.starsyria.smarttv

import android.util.Base64
import androidx.media3.common.C
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** يأخذ صوت المشغّل نفسه (دون ميكروفون) ويترجمه على مقاطع قصيرة عبر Gemini */
class LiveTranslator(private val onText: (String) -> Unit) : TeeAudioProcessor.AudioBufferSink {
  @Volatile var enabled = false
  @Volatile var key = ""
  @Volatile var model = ""
  private var rate = 48000
  private var channels = 2
  private var pcm16 = true
  private var step = 0
  private val chunk = ByteArrayOutputStream()
  private val worker = Executors.newSingleThreadExecutor()
  private val busy = AtomicBoolean(false)

  override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
    rate = sampleRateHz; channels = channelCount; pcm16 = encoding == C.ENCODING_PCM_16BIT
    chunk.reset()
  }

  override fun handleBuffer(buffer: ByteBuffer) {
    if (!enabled || !pcm16) return
    val b = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
    // دمج القنوات وخفض التردد إلى 16 كيلوهرتز تقريباً
    val every = maxOf(1, rate / 16000)
    while (b.remaining() >= 2 * channels) {
      var sum = 0
      repeat(channels) { sum += b.short }
      if (step++ % every == 0) {
        val s = sum / channels
        chunk.write(s and 0xFF); chunk.write((s shr 8) and 0xFF)
      }
    }
    val outRate = rate / every
    if (chunk.size() >= outRate * 2 * 6) {
      val data = chunk.toByteArray()
      chunk.reset()
      if (busy.compareAndSet(false, true)) worker.execute {
        try { val t = translate(wav(data, outRate)); if (enabled) onText(t) }
        catch (e: Exception) { if (enabled) onText("تعذّرت الترجمة: ${e.message}") }
        finally { busy.set(false) }
      }
    }
  }

  private fun wav(data: ByteArray, r: Int): ByteArray {
    val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
    h.put("RIFF".toByteArray()).putInt(36 + data.size).put("WAVEfmt ".toByteArray())
    h.putInt(16).putShort(1).putShort(1).putInt(r).putInt(r * 2).putShort(2).putShort(16)
    h.put("data".toByteArray()).putInt(data.size)
    return h.array() + data
  }

  private fun translate(audio: ByteArray): String {
    val prompt = "ترجم الكلام المسموع في هذا المقطع إلى العربية. أعد الترجمة فقط دون أي شرح. إن لم يوجد كلام فأعد رداً فارغاً."
    val parts = JSONArray()
      .put(JSONObject().put("text", prompt))
      .put(JSONObject().put("inline_data", JSONObject().put("mime_type", "audio/wav")
        .put("data", Base64.encodeToString(audio, Base64.NO_WRAP))))
    val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("parts", parts)))
    val c = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
      .openConnection() as HttpURLConnection
    c.connectTimeout = 15000; c.readTimeout = 30000; c.doOutput = true
    c.setRequestProperty("Content-Type", "application/json")
    c.setRequestProperty("x-goog-api-key", key)
    c.outputStream.use { it.write(body.toString().toByteArray()) }
    if (c.responseCode != 200) error(when (c.responseCode) {
      429 -> "تجاوزت حد الاستخدام"; 400, 403 -> "تحقق من المفتاح"; 404 -> "اسم النموذج غير صحيح"
      else -> "HTTP ${c.responseCode}" })
    val out = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
    val p = out.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
      ?: return ""
    return (0 until p.length()).joinToString("") { p.getJSONObject(it).optString("text") }.trim()
  }
}
