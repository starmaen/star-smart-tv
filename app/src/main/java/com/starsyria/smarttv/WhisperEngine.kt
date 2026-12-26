package com.starsyria.smarttv

import com.k2fsa.sherpa.onnx.*
import java.io.File

/** كاشف كلام يقطع عند السكتات ثم يفرّغ Whisper الجملة كاملة. بلا إنترنت وبلا حصة */
class WhisperEngine(dir: File) {
  private val vad = Vad(null, VadModelConfig(
    sileroVadModelConfig = SileroVadModelConfig(
      model = File(dir, "silero_vad.onnx").absolutePath, threshold = 0.4f,
      minSilenceDuration = 0.35f, minSpeechDuration = 0.25f, windowSize = 512, maxSpeechDuration = 9f),
    sampleRate = 16000))
  private val rec = OfflineRecognizer(null, OfflineRecognizerConfig(
    modelConfig = OfflineModelConfig(
      whisper = OfflineWhisperModelConfig(
        encoder = File(dir, "base-encoder.int8.onnx").absolutePath,
        decoder = File(dir, "base-decoder.int8.onnx").absolutePath,
        language = "", task = "transcribe", tailPaddings = 800),
      tokens = File(dir, "base-tokens.txt").absolutePath,
      numThreads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4))))
  private var rest = FloatArray(0)

  fun feed(samples: FloatArray, rate: Int, onSentence: (String) -> Unit) {
    val x = if (rate == 16000) samples else FloatArray((samples.size * 16000L / rate).toInt()) {
      val p = it * rate / 16000.0
      val i = p.toInt()
      val next = samples[minOf(i + 1, samples.size - 1)]
      samples[i] + (next - samples[i]) * (p - i).toFloat()
    }
    val all = rest + x
    var at = 0
    while (at + 512 <= all.size) { vad.acceptWaveform(all.copyOfRange(at, at + 512)); at += 512 }
    rest = all.copyOfRange(at, all.size)
    while (!vad.empty()) {
      val speech = vad.front().samples
      vad.pop()
      val s = rec.createStream()
      try {
        s.acceptWaveform(speech, 16000)
        rec.decode(s)
        val text = rec.getResult(s).text.trim()
        // Whisper يكتب أوصافاً مثل [Music] عند غياب الكلام
        if (text.any { it.isLetter() } && !text.startsWith("[") && !text.startsWith("(")) onSentence(text)
      } finally { s.release() }
    }
  }

  fun release() { vad.release(); rec.release() }
}
