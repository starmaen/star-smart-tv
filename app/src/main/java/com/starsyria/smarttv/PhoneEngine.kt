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

  // تقطيع فوري: عدد الكلمات المرسلة من المقطع الجاري
  private var sent = 0
  private var partial = emptyList<String>()
  @Volatile private var hasPartials = false
  private var spokenMs = 0L
  private var quietMs = 0L
  private val commitAll = Runnable { commit(partial.size) }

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
    var energy = 0f
    for (v in x) energy += v * v
    val ms = x.size * 1000L / sampleRate
    if (kotlin.math.sqrt(energy / x.size) < 0.012f) quietMs += ms else { quietMs = 0; spokenMs += ms }
    val cut = !hasPartials && ((spokenMs > 3500 && quietMs >= 200) || spokenMs > 6500)
    try { o.write(b); if (cut) { o.write(ByteArray(sampleRate * 2 * 7 / 10)); spokenMs = 0 } } catch (e: java.io.IOException) { out = null }
  }

  private fun start() {
    if (closed) return
    stopSession()
    sent = 0; partial = emptyList()
    try {
      if (!SpeechRecognizer.isRecognitionAvailable(c)) return onStatus("لا يوجد محرك تعرف على الكلام في هذا الجهاز")
      val pipe = ParcelFileDescriptor.createPipe()
      readSide = pipe[0]
      out = ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])
      val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
        .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 500)
        .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pipe[0])
        .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
        .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
        .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, rate)
        .putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
      rec = SpeechRecognizer.createSpeechRecognizer(c).apply { setRecognitionListener(listener); startListening(i) }
    } catch (e: Exception) { onStatus("تعذّر تشغيل محرك الهاتف: ${e.message}") }
  }

  private fun words(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
    ?.firstOrNull()?.split(' ')?.filter { it.isNotBlank() } ?: emptyList()

  private fun commit(upTo: Int) {
    if (upTo > sent && upTo <= partial.size) {
      onSentence(partial.subList(sent, upTo).joinToString(" "))
      sent = upTo
    }
  }

  private fun emit(b: Bundle) {
    errors = 0
    main.removeCallbacks(commitAll)
    val w = words(b)
    if (w.isNotEmpty()) { partial = w; commit(w.size) }
    sent = 0; partial = emptyList(); spokenMs = 0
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
    override fun onPartialResults(partialResults: Bundle?) {
      val w = words(partialResults)
      if (w.isEmpty()) return
      hasPartials = true
      if (w.size < sent) sent = 0 // بدأ المحرك مقطعاً جديداً
      val changed = w != partial
      partial = w
      // كل نحو 10 كلمات، مع ترك آخر كلمتين لأنهما قد تتغيران
      if (w.size - sent >= 12) commit(w.size - 2)
      if (changed) { main.removeCallbacks(commitAll); main.postDelayed(commitAll, 1000) }
    }
    override fun onEvent(eventType: Int, params: Bundle?) {}
  }

  private fun stopSession() {
    main.removeCallbacks(commitAll)
    runCatching { rec?.destroy() }; rec = null
    runCatching { out?.close() }; out = null
    runCatching { readSide?.close() }; readSide = null
  }

  fun close() { closed = true; main.post { stopSession() } }
}
