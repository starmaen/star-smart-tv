package com.starsyria.smarttv

import androidx.media3.common.C
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors

/**
 * يأخذ صوت المشغّل نفسه (دون ميكروفون) ويترجمه على مقاطع قصيرة عبر مزوّدي الترجمة.
 * - كل مقطع 5 ثوانٍ ومعها آخر 0.6 ثانية من المقطع السابق حتى لا تنقطع الكلمة عند الحد.
 * - المقاطع التي تصل أثناء انشغال الترجمة لا تُرمى كلها: يُحتفظ بأحدث مقطعين ثم يُترجما بالترتيب.
 */
class LiveTranslator(private val engine: (ByteArray) -> String, private val onText: (String) -> Unit) : TeeAudioProcessor.AudioBufferSink {
  @Volatile var enabled = false
  private var rate = 48000
  private var channels = 2
  private var pcm16 = true
  private var step = 0
  private val chunk = ByteArrayOutputStream()
  private val lock = Any()
  private val queue = ArrayDeque<ByteArray>()
  private var running = false
  private var carry = ByteArray(0)
  private val worker = Executors.newSingleThreadExecutor()

  override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
    rate = sampleRateHz; channels = channelCount; pcm16 = encoding == C.ENCODING_PCM_16BIT
    synchronized(lock) { chunk.reset(); carry = ByteArray(0); queue.clear() }
    step = 0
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
    val chunkBytes = outRate * 2 * CHUNK_MS / 1000
    val overlapBytes = outRate * 2 * OVERLAP_MS / 1000
    if (chunk.size() < chunkBytes) return
    val all = chunk.toByteArray()
    chunk.reset()
    // الفائض عن حجم المقطع يبدأ المقطع التالي بدل ضياعه
    if (all.size > chunkBytes) chunk.write(all, chunkBytes, all.size - chunkBytes)
    val fresh = all.copyOfRange(0, chunkBytes)
    val data = carry + fresh
    carry = if (overlapBytes in 1 until chunkBytes) fresh.copyOfRange(chunkBytes - overlapBytes, chunkBytes) else ByteArray(0)
    submit(wav(data, outRate))
  }

  /** يضيف مقطعاً للطابور؛ عند تأخر الترجمة يُبقي أحدث مقطعين فقط حتى لا يتراكم التأخير */
  private fun submit(wavBytes: ByteArray) {
    synchronized(lock) {
      if (!enabled) return
      while (queue.size >= 2) queue.removeFirst()
      queue.addLast(wavBytes)
      if (running) return
      running = true
    }
    worker.execute { drain() }
  }

  private fun drain() {
    while (true) {
      val wavBytes = synchronized(lock) {
        if (!enabled) { queue.clear(); running = false; null }
        else queue.removeFirstOrNull() ?: run { running = false; null }
      } ?: return
      try {
        val t = engine(wavBytes)
        if (enabled && t.isNotBlank()) onText(t)
      } catch (e: Exception) {
        if (enabled) onText("تعذّرت الترجمة: ${e.message}")
      }
    }
  }

  companion object {
  private const val CHUNK_MS = 5000
  private const val OVERLAP_MS = 600

  fun wav(data: ByteArray, r: Int): ByteArray {
    val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
    h.put("RIFF".toByteArray()).putInt(36 + data.size).put("WAVEfmt ".toByteArray())
    h.putInt(16).putShort(1).putShort(1).putInt(r).putInt(r * 2).putShort(2).putShort(16)
    h.put("data".toByteArray()).putInt(data.size)
    return h.array() + data
  }
  }
}
