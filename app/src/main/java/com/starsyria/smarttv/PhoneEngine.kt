package com.starsyria.smarttv

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.*
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.io.FileOutputStream

/** محرك التعرف في الهاتف، يُغذّى بصوت التطبيق باستمرار (أندرويد 13+) دون ميكروفون */
@android.annotation.TargetApi(33)
class PhoneEngine(private val c: Context, private val onSentence: (String) -> Unit, private val onStatus: (String) -> Unit) {
  private val main = Handler(Looper.getMainLooper())
  private var rec: SpeechRecognizer? = null
  private var readSide: ParcelFileDescriptor? = null
  @Volatile private var out: FileOutputStream? = null
  private var rate = 0
  private var errors = 0
  @Volatile private var closed = false

  /** يُستدعى من خيط التفريغ */
  fun feed(x: FloatArray, sampleRate: Int) {
    if (closed) return
    if (rate == 0) { rate = sampleRate; main.post { start() } }
    val o = out ?: return
    val b = ByteArray(x.size * 2)
    for (i in x.indices) {
      val v = (x[i] * 32767).toInt().coerceIn(-32768, 32767)
      b[2 * i] = v.toByte(); b[2 * i + 1] = (v shr 8).toByte()
    }
    try { o.write(b) } catch (e: java.io.IOException) { out = null }
  }

  private fun start() {
    if (closed) return
    stopSession()
    try {
      if (!SpeechRecognizer.isRecognitionAvailable(c)) return onStatus("لا يوجد محرك تعرف على الكلام في هذا الجهاز")
      val pipe = ParcelFileDescriptor.createPipe()
      readSide = pipe[0]
      out = ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])
      val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
        .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pipe[0])
        .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
        .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
        .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, rate)
        .putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
      rec = SpeechRecognizer.createSpeechRecognizer(c).apply { setRecognitionListener(listener); startListening(i) }
    } catch (e: Exception) { onStatus("تعذّر تشغيل محرك الهاتف: ${e.message}") }
  }

  private fun emit(b: Bundle) {
    errors = 0
    b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }?.let(onSentence)
  }

  private fun restart() { if (!closed) main.postDelayed({ start() }, 200) }

  private val listener = object : RecognitionListener {
    override fun onSegmentResults(segmentResults: Bundle) = emit(segmentResults)
    override fun onResults(results: Bundle) { emit(results); restart() }
    override fun onEndOfSegmentedSession() = restart()
    override fun onError(error: Int) {
      // السكتة الطويلة ليست عطلاً
      if (error != SpeechRecognizer.ERROR_NO_MATCH && error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT) errors++
      if (errors < 4) restart() else onStatus("محرك الهاتف لا يعمل مع صوت التطبيق (رمز $error)")
    }
    override fun onReadyForSpeech(params: Bundle?) {}
    override fun onBeginningOfSpeech() {}
    override fun onRmsChanged(rmsdB: Float) {}
    override fun onBufferReceived(buffer: ByteArray?) {}
    override fun onEndOfSpeech() {}
    override fun onPartialResults(partialResults: Bundle?) {}
    override fun onEvent(eventType: Int, params: Bundle?) {}
  }

  private fun stopSession() {
    runCatching { rec?.destroy() }; rec = null
    runCatching { out?.close() }; out = null
    runCatching { readSide?.close() }; readSide = null
  }

  fun close() { closed = true; main.post { stopSession() } }
}
