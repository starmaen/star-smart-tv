package com.starsyria.smarttv

import androidx.media3.common.C
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** يأخذ صوت المشغّل نفسه (دون ميكروفون) ويترجمه على مقاطع قصيرة عبر Gemini */
class LiveTranslator(private val engine: (ByteArray) -> String, private val onText: (String) -> Unit) : TeeAudioProcessor.AudioBufferSink {
  @Volatile var enabled = false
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
        try { val t = engine(wav(data, outRate)); if (enabled) onText(t) }
        catch (e: Exception) { if (enabled) onText("تعذّرت الترجمة: ${e.message}") }
        finally { busy.set(false) }
      }
    }
  }

  companion object {
  fun wav(data: ByteArray, r: Int): ByteArray {
    val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
    h.put("RIFF".toByteArray()).putInt(36 + data.size).put("WAVEfmt ".toByteArray())
    h.putInt(16).putShort(1).putShort(1).putInt(r).putInt(r * 2).putShort(2).putShort(16)
    h.put("data".toByteArray()).putInt(data.size)
    return h.array() + data
  }
  }
}
