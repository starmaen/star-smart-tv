package com.starsyria.smarttv

import android.content.Context
import androidx.media3.common.C
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.TimeUnit

/**
 * ترجمة مباشرة مجانية بالكامل:
 * 1) التفريغ الصوتي يتم على الجهاز نفسه عبر sherpa-onnx (متدفق، لحظي، بلا شبكة ولا تكلفة).
 * 2) النص المفرغ يُترجم فور انتهاء الجملة بمزوّد نصي (LibreTranslate أو Gemini نصي أو أي مزوّد "text").
 *
 * النموذج يُنزّل مرة واحدة (259 م.ب تقريباً) ويُحفظ داخل التطبيق، ثم يعمل إلى الأبد دون اتصال.
 * المزوّدون الحاليون (LiveTranslator) يبقون كما هم كخيار ثانٍ.
 */
class DirectTranslator(
  private val engine: (String) -> String,
  private val onText: (String) -> Unit
) : TeeAudioProcessor.AudioBufferSink {
  @Volatile var enabled = false
    private set
  private val lock = Any()
  private var rate = 48000
  private var channels = 2
  private var pcm16 = true
  private val pending = ByteArrayOutputStream()
  private val audio = LinkedBlockingDeque<Pair<FloatArray, Int>>(50)

  private var recognizer: OnlineRecognizer? = null
  private var stream: OnlineStream? = null
  private var modelReady = false

  private val asr = Executors.newSingleThreadExecutor()
  private val tr = Executors.newSingleThreadExecutor()
  private val trQueue = ArrayDeque<String>()
  private var trRunning = false

  // ------------------------------------------------------------------ النموذج

  companion object {
    private const val MODEL_DIR = "sherpa-onnx-streaming-zipformer-ar_en_id_ja_ru_th_vi_zh-2025-02-10"
    private const val MODEL_FILE = "sherpa-onnx-streaming-zipformer-ar_en_id_ja_ru_th_vi_zh-2025-02-10.tar.bz2"
    // مرآتان لنفس الملف؛ يُقبل الملف فقط إذا طابق الحجم والبصمة
    private val MODEL_URLS = listOf(
      "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/$MODEL_FILE",
      "https://huggingface.co/xumo/onnx_models/resolve/main/$MODEL_FILE"
    )
    private const val ARCHIVE_SIZE = 259051665L
    private const val ARCHIVE_SHA256 = "7c970c8bbc872a863c92377f79781cbd93cf38c39bf5bbde9c54bcdc9c64054d"
    private const val ENCODER = "encoder-epoch-75-avg-11-chunk-16-left-128.int8.onnx"
    private const val DECODER = "decoder-epoch-75-avg-11-chunk-16-left-128.onnx"
    private const val JOINER = "joiner-epoch-75-avg-11-chunk-16-left-128.int8.onnx"
    /** الأحجام الدقيقة للملفات المطلوبة: أي ملف ناقص يُكشف قبل أن يصل للمحرك ويُسقط التطبيق */
    private val FILES = mapOf(ENCODER to 296583597L, DECODER to 33837085L, JOINER to 8257421L, "tokens.txt" to 195244L)

    fun modelDir(c: Context) = File(c.filesDir, "sherpa/$MODEL_DIR")

    private fun complete(d: File) = FILES.all { (name, size) -> File(d, name).length() == size }

    /** هل النموذج موجود ومكتمل؟ */
    fun hasModel(c: Context): Boolean = complete(modelDir(c))

    /** ينزّل النموذج (مرة واحدة) ويتحقق منه ثم يفكه. يعمل على thread خلفية. */
    @Synchronized
    fun ensureModel(c: Context, onMsg: (String) -> Unit): Boolean {
      if (hasModel(c)) { onMsg("النموذج محفوظ على الجهاز، لا حاجة للتنزيل"); return true }
      val root = File(c.filesDir, "sherpa").apply { mkdirs() }
      val tmp = File(root, "model.tar.bz2")
      val staging = File(root, "staging")
      staging.deleteRecursively()
      modelDir(c).deleteRecursively() // بقايا ناقصة من محاولة سابقة

      val need = (ARCHIVE_SIZE - tmp.length()).coerceAtLeast(0) + FILES.values.sum() + 50L * 1024 * 1024
      val usable = c.filesDir.usableSpace
      if (usable < need) {
        onMsg("المساحة غير كافية: المطلوب ${need / 1048576} م.ب، المتوفر ${usable / 1048576} م.ب")
        return false
      }

      var lastErr = ""
      var attempt = 0
      while (tmp.length() != ARCHIVE_SIZE && attempt < 6) {
        val url = MODEL_URLS[(attempt / 3) % MODEL_URLS.size]
        attempt++
        try {
          if (tmp.length() > ARCHIVE_SIZE) tmp.delete()
          download(tmp, url, onMsg)
        } catch (e: Exception) {
          lastErr = e.message ?: e.javaClass.simpleName
          onMsg("انقطع التنزيل (المحاولة $attempt): $lastErr")
          Thread.sleep(2000)
        }
      }
      if (tmp.length() != ARCHIVE_SIZE) {
        onMsg("لم يكتمل التنزيل (${tmp.length() / 1048576} من ${ARCHIVE_SIZE / 1048576} م.ب). أعد المحاولة وسيُستأنف من حيث توقف.\n$lastErr")
        return false
      }

      onMsg("جارٍ التحقق من سلامة الملف…")
      if (sha256(tmp) != ARCHIVE_SHA256) {
        tmp.delete()
        onMsg("الملف المنزّل لا يطابق النموذج الأصلي (بصمة SHA-256 مختلفة) وحُذف. أعد المحاولة.")
        return false
      }

      return try {
        staging.mkdirs()
        extract(tmp, staging, onMsg)
        if (!complete(staging)) throw java.io.IOException("ملفات ناقصة بعد الفك")
        if (!staging.renameTo(modelDir(c))) throw java.io.IOException("تعذّر نقل ملفات النموذج")
        tmp.delete()
        true
      } catch (e: Throwable) {
        // الملف المضغوط سليم (البصمة مطابقة) فنحتفظ به: المحاولة التالية تعيد الفك فقط دون تنزيل
        staging.deleteRecursively()
        onMsg("تعذّر فك النموذج: ${e.javaClass.simpleName}: ${e.message}")
        false
      }
    }

    private fun download(tmp: File, url: String, onMsg: (String) -> Unit) {
      var cur = url
      val existing = tmp.length()
      // إعادة التوجيه يدوياً للحفاظ على رأس Range
      for (hop in 0..5) {
        val c = (URL(cur).openConnection() as HttpURLConnection).apply {
          connectTimeout = 20000
          readTimeout = 60000
          instanceFollowRedirects = false
          setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) StarSmartTV/1.0")
          setRequestProperty("Accept-Encoding", "identity")
          if (existing > 0) setRequestProperty("Range", "bytes=$existing-")
        }
        try {
          val code = c.responseCode
          if (code in 301..308) {
            cur = URL(c.url, c.getHeaderField("Location") ?: throw java.io.IOException("HTTP $code")).toString()
            continue
          }
          if (code != 200 && code != 206) throw java.io.IOException("HTTP $code")
          val resume = code == 206
          var read = if (resume) existing else 0L
          var shown = -1L
          c.inputStream.use { input ->
            FileOutputStream(tmp, resume).use { out ->
              val buf = ByteArray(65536)
              while (true) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                read += n
                val pct = read * 100 / ARCHIVE_SIZE
                if (pct != shown) { shown = pct; onMsg("جارٍ تنزيل النموذج… $pct%") }
              }
            }
          }
          return
        } finally {
          c.disconnect()
        }
      }
      throw java.io.IOException("إعادة توجيه متكررة")
    }

    private fun sha256(f: File): String {
      val md = java.security.MessageDigest.getInstance("SHA-256")
      FileInputStream(f).use { input ->
        val buf = ByteArray(65536)
        while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
      }
      return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** يستخرج الملفات المطلوبة فقط. التخزين المؤقت ضروري: bzip2 يقرأ بايتاً بايتاً */
    private fun extract(tmp: File, dir: File, onMsg: (String) -> Unit) {
      val total = FILES.values.sum()
      var done = 0L
      var shown = -1L
      TarArchiveInputStream(BZip2CompressorInputStream(BufferedInputStream(FileInputStream(tmp), 1 shl 16))).use { tar ->
        var entry: TarArchiveEntry? = tar.nextEntry
        while (entry != null) {
          val name = entry.name.substringAfterLast('/')
          if (!entry.isDirectory && name in FILES) {
            FileOutputStream(File(dir, name)).use { out ->
              val buf = ByteArray(65536)
              while (true) {
                val n = tar.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                done += n
                val pct = done * 100 / total
                if (pct != shown) { shown = pct; onMsg("جارٍ فك النموذج… $pct% (لا تغلق التطبيق)") }
              }
            }
          }
          entry = tar.nextEntry
        }
      }
    }

    /**
     * تثبيت النموذج من الإعدادات (بدون تشغيل اللاعب): ينزّل ويستخرج ويتحقّق.
     * يعمل على thread خلفية. يُرسل التقدم عبر onMsg، ويُرجع true عند النجاح.
     * هذه الدالة آمنة: تحذف ONLY مجلد النموذج عند الحاجة، ولا تلمس باقات/مزوّدين.
     */
    fun installModel(c: Context, onMsg: (String) -> Unit): Boolean {
      return try {
        ensureModel(c, onMsg)
      } catch (e: Throwable) {
        onMsg("تعذّر تثبيت النموذج: ${e.message ?: e.javaClass.simpleName}")
        false
      }
    }

    /** فحص سريع: هل النموذج مثبّت وسليم (ملفات موجودة غير صفرية)؟ */
    fun verifyModel(c: Context): Boolean = hasModel(c)
  }

  /**
   * الإعداد النهائي: يضمن وجود النموذج وينشئ الـ recognizer والـ stream.
   * يجب استدعاؤه من thread خلفية (لأن التنزيل قد يستغرق وقتاً).
   *
   * السلامة: لا يمسح النموذج تلقائياً عند فشل إنشاء الـ recognizer. إذا كان النموذج
   * مثبتاً (hasModel) لكن إنشاء الـ recognizer فشل، فالسبب غالباً ذاكرة/توافق وليس تلفاً،
   * وإعادة التنزيل من الصفر لن تحل المشكلة وسترهق الباقة. نعرض السبب الحقيقي فقط،
   * ونترك النموذج المثبت. يمكن للمستخدم حذف/إعادة تثبيت النموذج يدوياً من الإعدادات إذا رغب.
   * مجلد النموذج منفصل تماماً عن بيانات التطبيق (الباقات والمزوّدين) فلا يتأثرون أبداً.
   */
  fun prepare(c: Context, onMsg: (String) -> Unit): Boolean {
    synchronized(lock) {
      if (modelReady) { startLocked(); return true }
    }
    // المحاولة الأولى: تنزيل إن لزم ثم إنشاء الـ recognizer
    var ok = tryCreateRecognizer(c, onMsg)
    if (ok) return true

    // فشل إنشاء الـ recognizeر: لا نمسح النموذج ولا نعيد التنزيل من الصفر.
    // إذا كان النموذج مثبتاً (hasModel) فالسبب ذاكرة/توافق، وإعادة التنزيل تضر الباقة دون جدوى.
    // نعرض السبب الحقيقي ونترك النموذج. يمكن للمستخدم فحص/حذف/إعادة تثبيته من الإعدادات.
    if (hasModel(c)) {
      onMsg("النموذج مثبت على الجهاز، لكن تعذّر إنشاء الـ recognizer. السبب غالباً ذاكرة الجهاز أو توافق النموذج. حاول إيقاف التطبيقات الأخرى، أو احذف النموذج وأعد تثبيته من: الإعدادات › الترجمة المباشرة.")
    } else {
      onMsg("تعذّر تشغيل الترجمة المباشرة: فشل إعداد النموذج. حاول تثبيته من: الإعدادات › الترجمة المباشرة.")
    }
    return false
  }

  /** يضمن النموذج (ينزّل إن لم يكن موجوداً) وينشئ الـ recognizer؛ يُرجع true عند النجاح */
  private fun tryCreateRecognizer(c: Context, onMsg: (String) -> Unit): Boolean {
    return try {
      val okModel = ensureModel(c, onMsg)
      if (!okModel) { onMsg("تعذّر إعداد النموذج"); return false }
      synchronized(lock) {
        val d = modelDir(c)
        val config = OnlineRecognizerConfig(
          modelConfig = OnlineModelConfig(
            transducer = OnlineTransducerModelConfig(
              encoder = File(d, ENCODER).absolutePath,
              decoder = File(d, DECODER).absolutePath,
              joiner = File(d, JOINER).absolutePath
            ),
            tokens = File(d, "tokens.txt").absolutePath,
            numThreads = 2, provider = "cpu",
            modelType = "zipformer2"
          ),
          enableEndpoint = true
        )
        val rec = OnlineRecognizer(null, config)
        stream = rec.createStream()
        recognizer = rec
        modelReady = true
        startLocked()
        true
      }
    } catch (e: Throwable) {
      onMsg("تعذّر إنشاء الـ recognizer: ${e.message ?: e.javaClass.simpleName}")
      false
    }
  }

  private fun startLocked() {
    if (!enabled) { enabled = true; asr.execute { loop() } }
  }

  fun release() {
    synchronized(lock) {
      enabled = false
      modelReady = false
      stream?.let { runCatching { it.release() } }; stream = null
      recognizer?.let { runCatching { it.release() } }; recognizer = null
      pending.reset()
      audio.clear()
      trQueue.clear(); trRunning = false
    }
  }

  // ------------------------------------------------------------------ الصوت

  override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
    synchronized(lock) {
      rate = sampleRateHz; channels = channelCount; pcm16 = encoding == C.ENCODING_PCM_16BIT
      pending.reset(); stepN = 0
    }
  }

  override fun handleBuffer(buffer: ByteBuffer) {
    if (!enabled || !pcm16) return
    val b = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
    val every = maxOf(1, rate / 16000)
    while (b.remaining() >= 2 * channels) {
      var sum = 0
      repeat(channels) { sum += b.short }
      if (stepN++ % every == 0) {
        val s = sum / channels
        pending.write(s and 0xFF); pending.write((s shr 8) and 0xFF)
      }
    }
    // كل 100 مللي ثانية نرسل المقطع لخيط التفريغ دون تعطيل خيط الصوت
    val outRate = rate / every // 44.1kHz تعطي 22050 وليس 16000، و sherpa يعيد التشكيل بنفسه
    if (pending.size() < outRate / 5) return
    val all = pending.toByteArray(); pending.reset()
    val chunk = toFloat(all, all.size / 2) to outRate
    while (!audio.offerLast(chunk)) audio.pollFirst()
  }

  private var stepN = 0

  private fun toFloat(data: ByteArray, count: Int): FloatArray {
    val out = FloatArray(count)
    var i = 0
    while (i < count) {
      val lo = data[i * 2].toInt() and 0xFF
      val hi = data[i * 2 + 1].toInt() and 0xFF
      out[i] = (((hi shl 8) or lo).toShort()) / 32768f
      i++
    }
    return out
  }

  // ------------------------------------------------------------------ التفريغ والاستخراج

  private fun loop() {
    while (enabled) {
      val chunk = audio.poll(100, TimeUnit.MILLISECONDS) ?: continue
      synchronized(lock) {
        val rec = recognizer; val st = stream
        if (!enabled || rec == null || st == null) return
        st.acceptWaveform(chunk.first, chunk.second)
        while (rec.isReady(st)) rec.decode(st)
        val text = rec.getResult(st).text.trim()
        if (rec.isEndpoint(st)) {
          if (text.isNotEmpty()) submitTr(text)
          rec.reset(st)
        } else if (text.isNotEmpty()) onText(text)
      }
    }
  }

  /** يضيف جملة مفرغة لطابور الترجمة؛ يبقى أحدث جملة فقط لتجنب التراكم */
  private fun submitTr(text: String) {
    synchronized(lock) {
      if (!enabled) return
      while (trQueue.size >= 1) trQueue.removeFirst()
      trQueue.addLast(text)
      if (trRunning) return
      trRunning = true
    }
    tr.execute { drainTr() }
  }

  private fun drainTr() {
    while (true) {
      val text = synchronized(lock) {
        if (!enabled) { trQueue.clear(); trRunning = false; null }
        else trQueue.removeFirstOrNull() ?: run { trRunning = false; null }
      } ?: return
      try {
        if (enabled) {
          val t = engine(text)
          if (enabled && t.isNotBlank()) onText(t)
        }
      } catch (e: Exception) {
        if (enabled) onText(text) // في حال فشل الترجمة نُبقي النص الأصلي ليريه المستخدم
      }
    }
  }
}
