package com.starsyria.smarttv

import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import java.io.File
import kotlin.math.sqrt

/** يقارن بصمة آخر ثانية من الصوت ليعرف متى تغيّر المتحدث */
class SpeakerTagger(model: File) {
  private val ex = SpeakerEmbeddingExtractor(null, SpeakerEmbeddingExtractorConfig(model = model.absolutePath, numThreads = 1))
  private val known = ArrayList<FloatArray>()
  private var cand: FloatArray? = null
  private var window = FloatArray(0)
  private var fresh = 0
  var current = -1
    private set

  /** يُرجع true عند الانتقال من متحدث إلى آخر */
  fun feed(x: FloatArray, rate: Int): Boolean {
    val all = window + x
    window = if (all.size > rate) all.copyOfRange(all.size - rate, all.size) else all
    fresh += x.size
    if (fresh < rate * 2 / 5 || window.size < rate) return false
    fresh = 0
    var energy = 0f
    for (v in window) energy += v * v
    if (sqrt(energy / window.size) < 0.01f) return false
    val s = ex.createStream()
    val e = try {
      s.acceptWaveform(window, rate); s.inputFinished(); unit(ex.compute(s))
    } finally { s.release() }
    val sims = known.map { dot(e, unit(it)) }
    if (current >= 0 && sims[current] >= 0.32f) { add(current, e); cand = null; return false }
    // نافذتان متتاليتان بصوت مختلف قبل التبديل، تفادياً للإنذار الكاذب
    val c = cand
    if (current >= 0 && (c == null || dot(e, c) < 0.3f)) { cand = e; return false }
    var best = sims.indices.maxByOrNull { sims[it] } ?: -1
    if (best >= 0 && sims[best] >= 0.32f) add(best, e)
    else if (known.size < 8) { known.add(e); best = known.size - 1 }
    val changed = current >= 0 && best != current
    current = best
    cand = null
    return changed
  }

  private fun add(i: Int, e: FloatArray) { val k = known[i]; for (j in k.indices) k[j] += e[j] }
  private fun dot(a: FloatArray, b: FloatArray): Float { var s = 0f; for (i in a.indices) s += a[i] * b[i]; return s }
  private fun unit(v: FloatArray): FloatArray { val n = sqrt(dot(v, v)) + 1e-9f; return FloatArray(v.size) { v[it] / n } }

  fun release() = ex.release()
}
