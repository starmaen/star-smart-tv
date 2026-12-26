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
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors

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
    // مرآتان للنموذج: نبدأ بـ GitHub، وإذا فشل ننتقل إلى HuggingFace المرآة
    private val MODEL_URLS = listOf(
      "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/$MODEL_FILE",
      "https://huggingface.co/xumo/onnx_models/resolve/main/$MODEL_FILE"
    )

    fun modelDir(c: Context) = File(c.filesDir, "sherpa/$MODEL_DIR")

    /** هل النموذج موجود ومكتمل؟ */
    fun hasModel(c: Context): Boolean {
      val d = modelDir(c)
      if (!d.isDirectory) return false
      if (!File(d, "tokens.txt").exists() || File(d, "tokens.txt").length() == 0L) return false
      return listOf("encoder", "decoder", "joiner").all {
        d.listFiles()?.any { f ->
          f.isFile && f.length() > 0L &&
            f.name.startsWith(it) && f.name.endsWith(".onnx")
        } == true
      }
    }

    /**
     * ينزّل النموذج (مرة واحدة) ويفرّغه. يعمل على أي thread خلفية.
     * - إذا وُجد النموذج مكتملاً يُعيد true مباشرةً (لا يُنزّل مجدداً).
     * - يُجرّب المرآتين (GitHub ثم HuggingFace)، مع استئناف (resume) وإعادة محاولة.
     * يُرجع true عند النجاح، ويُرسل رسالة التقدم عبر onMsg.
     */
    fun ensureModel(c: Context, onMsg: (String) -> Unit): Boolean {
      if (hasModel(c)) { onMsg("النموذج محفوظ على الجهاز، لا حاجة للتنزيل"); return true }
      val dir = modelDir(c).apply { if (!exists()) mkdirs() }
      val tmp = File(c.filesDir, "sherpa/model.tar.bz2")

      // فحص المساحة أولاً: النموذج يحتاج ~259 م.ب (ملف التنزيل) + ~250 م.ب (الفك) + هامش.
      // إذا كانت المساحة قليلة، نخبر المستخدم بدقة بدل أن يفشل الفك ثم يُمسح ويُعاد التنزيل من الصفر.
      val usable = c.getFilesDir().getUsableSpace()
      val need = 700L * 1024 * 1024
      if (usable < need) {
        onMsg("المساحة المتوفرة غير كافية لتثبيت النموذج. المطلوب ~700 م.ب، المتوفر ${(usable / 1048576).toInt()} م.ب. رجاءً وفّر مساحة ثم حاول مجدداً.")
        return false
      }

      var lastErr = ""
      for (url in MODEL_URLS) {
        // المرحلة 1: ضمان وجود ملف tar سليم ومكتمل (باستئناف). لا نعيده إذا كان موجوداً وسليماً.
        var haveTar = false
        var attempt = 0
        while (attempt < 3 && !haveTar) {
          attempt++
          try {
            // إذا كان الملف موجوداً ومكتملاً وسليماً مسبقاً، لا نعيد تنزيله (لا نمسح لفشل فك سابق)
            if (tmp.exists() && tmp.length() > 0L && verifyArchive(tmp)) {
              haveTar = true
              onMsg("الملف محفوظ سليم، جارٍ فك النموذج…")
              break
            }
            onMsg("جارٍ تنزيل نموذج التفريغ (259 م.ب، مرة واحدة فقط)…")
            download(tmp, url, onMsg)
            if (!verifyArchive(tmp)) {
              tmp.delete()
              throw java.io.IOException("ملف النموذج تالف (bzip2/tar غير صالح)")
            }
            haveTar = true
          } catch (e: Exception) {
            lastErr = e.message ?: e.javaClass.simpleName
            onMsg("تعذّر التنزيل (المحاولة $attempt): $lastErr")
            // لا تحذف الملف الجزئي: احتفظ به ليُستأنف منه في المحاولة التالية
            if (tmp.exists() && tmp.length() == 0L) tmp.delete()
          }
        }
        if (!haveTar) {
          onMsg("تعذّر تنزيل النموذج من هذه المرآة: $lastErr")
          continue
        }

        // المرحلة 2: فك النموذج. هذا هو الاختبار الحقيقي لسلامة الملف.
        // إذا فشل الفك ⇒ الملف تالف/ناقص فعلاً ⇒ نحذف tar فقط ونعيد التنزيل (صحيح).
        // إذا نجح الفك لكن hasModel يفشل ⇒ الملف سليم والسبب برمجيّ/مساحة ⇒ نعرض السبب ولا نعيد التنزيل.
        onMsg("جارٍ فك النموذج… (قد يستغرق بضع دقائق)")
        try {
          dir.deleteRecursively()
          dir.mkdirs()
          extract(tmp, dir)
          tmp.delete()
          if (!hasModel(c)) {
            val present = dir.listFiles()?.joinToString { "${it.name} (${it.length()} ب.)" } ?: "لا ملفات"
            lastErr = "استخراج النموذج غير مكتمل. الملفات الحالية: $present"
            onMsg(lastErr)
            // لا نعيد التنزيل تلقائياً: الملف قد يكون سليماً والمشكلة في الفك/المساحة.
            // نترك النموذج المفكوك لفحصه، ونطلب من المستخدم توفير مساحة أو إعادة المحاولة.
            return false
          }
          return true
        } catch (e: Exception) {
          lastErr = e.message ?: e.javaClass.simpleName
          onMsg("تعذّر فك النموذج: $lastErr")
          // الفك فشل ⇒ الملف تالف/ناقص فعلاً ⇒ احذف tar لتستأنف التنزيل من نقطة التوقف
          // (لا نمسح الاستخراج الجزئي هنا، سيُمسح في المحاولة التالية قبل الفك)
          if (tmp.exists()) tmp.delete()
          // لا نعود للتنزيل من الصفر إذا كان الملف سليماً؛ ننتقل للمرآة الأخرى فقط إذا استمرت المشكلة
          return false
        }
      }
      onMsg("تعذّر تنزيل النموذج من المرآتين: $lastErr")
      return false
    }

    /** ينزّل الملف باستئناف من الملف الجزئي إن وُجد، مع تحقق التكامل في النهاية (لا ينتج ملفاً تالفاً) */
    private fun download(tmp: File, url: String, onMsg: (String) -> Unit) {
      var cur = url
      var existing = tmp.takeIf { it.exists() && it.length() > 0 }?.length() ?: 0
      // معالجة إعادة التوجيه يدوياً لأن HttpURLConnection يلغي رأس Range عند redirect
      var open: HttpURLConnection? = null
      try {
        // نتبع redirects يدوياً (حتى 5 مستويات)، مع الحفاظ على رأس Range في كل خطوة
        var conn: HttpURLConnection? = null
        for (hop in 0..5) {
          val c = (URL(cur).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 20000
            readTimeout = 300000
            instanceFollowRedirects = false // نتحكم نحن في إعادة التوجيه
            setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) StarSmartTV/1.0")
            if (existing > 0) setRequestProperty("Range", "bytes=$existing-")
          }
          open = c
          val code = c.responseCode
          // إعادة التوجيه: نتبع الـ Location ونحتفظ بـ Range
          if (code in 301..308) {
            val loc = c.getHeaderField("Location") ?: break
            cur = URL(c.getURL(), loc).toString()
            c.disconnect()
            continue
          }
          // 416: الملف الجزئي أكبر من الحجم الكامل (تلف) → يحذفه ويعيد من الصفر
          if (code == 416) { tmp.delete(); existing = 0; throw java.io.IOException("HTTP 416 (ملف جزئي تالف)") }
          if (code != 200 && code != 206) throw java.io.IOException("HTTP $code")
          conn = c
          break
        }
        val c = conn ?: throw java.io.IOException("لم يتم الحصول على استجابة")
        val resume = c.responseCode == 206 && existing > 0
        val total = if (resume) existing + c.contentLength.toLong() else c.contentLength.toLong()
        val input = c.inputStream
        FileOutputStream(tmp, resume).use { out ->
          val buf = ByteArray(32768)
          var read = existing
          while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            read += n
            if (total > 0) onMsg("جارٍ تنزيل النموذج… ${(read * 100 / total).toInt()}%")
            else if (read % (1024 * 1024 * 4) < 32768) onMsg("جارٍ تنزيل النموذج…")
          }
          // تحقق التكامل: حجم الملف النهائي يجب أن يساوي الحجم الكلي المتوقع
          if (total > 0 && tmp.length() != total) {
            throw java.io.IOException("ملف النموذج غير مكتمل: المطلوب $total ب.، الموجود ${tmp.length()} ب.")
          }
        }
        input.close()
      } finally {
        open?.disconnect()
      }
    }

    /** يتحقق من صلاحية الملف (bzip2 + tar) بقراءة أول عنصر؛ يُرجع true إذا كان سليماً */
    private fun verifyArchive(f: File): Boolean = try {
      TarArchiveInputStream(BZip2CompressorInputStream(FileInputStream(f))).use { tar -> tar.nextEntry }
      true
    } catch (e: Exception) { false }

    /** يستخرج الملفات المطلوبة فقط (encoder/decoder/joiner/tokens) إلى المجلد المحدد */
    private fun extract(tmp: File, dir: File) {
      TarArchiveInputStream(BZip2CompressorInputStream(FileInputStream(tmp))).use { tar ->
        var entry = tar.nextEntry
        while (entry != null) {
          if (entry.isFile) {
            val name = entry.name
            val keep = name.endsWith("tokens.txt") ||
              (name.endsWith(".onnx") &&
                (name.contains("encoder") || name.contains("decoder") || name.contains("joiner")))
            if (keep) FileOutputStream(File(dir, File(name).name)).use { f -> tar.copyTo(f) }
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
      } catch (e: Exception) {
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
        val enc = d.listFiles()?.firstOrNull { it.name.startsWith("encoder") && it.name.endsWith(".onnx") }
          ?: error("ملف الـ encoder غير موجود")
        val dec = d.listFiles()?.firstOrNull { it.name.startsWith("decoder") && it.name.endsWith(".onnx") }
          ?: error("ملف الـ decoder غير موجود")
        val join = d.listFiles()?.firstOrNull { it.name.startsWith("joiner") && it.name.endsWith(".onnx") }
          ?: error("ملف الـ joiner غير موجود")
        val config = OnlineRecognizerConfig(
          modelConfig = OnlineModelConfig(
            transducer = OnlineTransducerModelConfig(
              encoder = enc.absolutePath, decoder = dec.absolutePath, joiner = join.absolutePath
            ),
            tokens = File(d, "tokens.txt").absolutePath,
            numThreads = 2, provider = "cpu",
            modelType = "zipformer"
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
    } catch (e: Exception) {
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
    // كل 100 مللي ثانية (1600 عينة @16kHz) نُدخل الصوت للـ recognizer، والفائض يُحمل للمقطع التالي
    val all = pending.toByteArray(); pending.reset()
    if (all.size < 3200) { pending.write(all); return }
    val head = all.copyOfRange(0, 3200)
    if (all.size > 3200) pending.write(all, 3200, all.size - 3200)
    val samples = toFloat(head, 1600)
    synchronized(lock) { stream?.acceptWaveform(samples, 16000) }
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
    while (true) {
      val rec = recognizer; val st = stream
      if (!enabled || rec == null || st == null) return
      synchronized(lock) {
        if (!enabled) return
        if (rec.isReady(st)) rec.decode(st)
        val r = rec.getResult(st)
        val text = r.text.trim()
        if (text.isNotEmpty()) {
          if (rec.isEndpoint(st)) {
            // نهاية الجملة: نترجم النص المفرغ ونُعدّل الـ stream
            submitTr(text)
            rec.reset(st)
          } else {
            // نص جزئي متجدد: يُعرض فوراً (النص الأصلي كما يُفرغ)
            if (enabled) onText(text)
          }
        }
      }
      Thread.sleep(60)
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
