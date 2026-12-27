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
import java.util.concurrent.Callable
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import android.os.SystemClock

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
  private val audio = LinkedBlockingDeque<Pair<FloatArray, Int>>(75) // 15 ثانية: لا يضيع صوت أثناء تفريغ الجملة

  private var recognizer: OnlineRecognizer? = null
  private var stream: OnlineStream? = null
  private var modelReady = false

  private val asr = Executors.newSingleThreadExecutor()

  // ------------------------------------------------------------------ النموذج

  companion object {
    class Model(
      val id: String, val dir: String, val size: Long, val sha256: String,
      val encoder: String, val decoder: String, val joiner: String,
      /** الأحجام الدقيقة للملفات المطلوبة: أي ملف ناقص يُكشف قبل أن يصل للمحرك */
      val files: Map<String, Long>, val mirrors: List<String>
    ) {
      val archive = "$dir.tar.bz2"
      val urls = listOf("https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/$archive") + mirrors
    }

    private const val BIG_DIR = "sherpa-onnx-streaming-zipformer-ar_en_id_ja_ru_th_vi_zh-2025-02-10"
    private const val BIG_ENC = "encoder-epoch-75-avg-11-chunk-16-left-128.int8.onnx"
    private const val BIG_DEC = "decoder-epoch-75-avg-11-chunk-16-left-128.onnx"
    private const val BIG_JOIN = "joiner-epoch-75-avg-11-chunk-16-left-128.int8.onnx"
    val BIG = Model("big", BIG_DIR, 259051665L, "7c970c8bbc872a863c92377f79781cbd93cf38c39bf5bbde9c54bcdc9c64054d",
      BIG_ENC, BIG_DEC, BIG_JOIN,
      mapOf(BIG_ENC to 296583597L, BIG_DEC to 33837085L, BIG_JOIN to 8257421L, "tokens.txt" to 195244L),
      listOf("https://huggingface.co/xumo/onnx_models/resolve/main/$BIG_DIR.tar.bz2"))

    /** خفيف للشاشات: إنجليزي فقط، 57 م.ب */
    val LIGHT = Model("light", "sherpa-onnx-streaming-zipformer-en-kroko-2025-08-06", 57267600L,
      "c8676e5ff9ac2a85296e53ee0fd4d5fb1db6770e7a7647166eeafe349ade6834",
      "encoder.onnx", "decoder.onnx", "joiner.onnx",
      mapOf("encoder.onnx" to 70092599L, "decoder.onnx" to 617488L, "joiner.onnx" to 336817L, "tokens.txt" to 6310L),
      emptyList())

    private const val MAX_LATE_MS = 20000L
    private const val VAD = "silero_vad.onnx"
    private const val VAD_SHA256 = "9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6"

    /** الأدق للأفلام: جمل كاملة، لغات كثيرة */
    val WHISPER = Model("whisper", "sherpa-onnx-whisper-base", 207557382L, "911b2083efd7c0dca2ac3b358b75222660dc09fb716d64fbfc417ba6c99ff3de",
      "base-encoder.int8.onnx", "base-decoder.int8.onnx", "",
      mapOf("base-encoder.int8.onnx" to 29120534L, "base-decoder.int8.onnx" to 130672026L,
        "base-tokens.txt" to 816730L, VAD to 643854L),
      emptyList())

    private const val SPEAKER_SIZE = 26485264L
    private const val SPEAKER_SHA256 = "c4947caf150b8502fdd75bbe4089b971ab1ec42e90ee3ba547faca2cde44d9ee"
    private const val SPEAKER_URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/3dspeaker_speech_eres2net_sv_en_voxceleb_16k.onnx"
    private val MARKS = listOf("⚪", "🟡", "🔵", "🟢", "🟣", "🟠", "🔴", "🟤")

    private fun speakerFile(c: Context) = File(c.filesDir, "sherpa/speaker.onnx")

    fun speakersOn(c: Context) = prefs(c).getBoolean("speakers", false) && speakerFile(c).length() == SPEAKER_SIZE

    fun setSpeakers(c: Context, on: Boolean) = prefs(c).edit().putBoolean("speakers", on).apply()

    /** ينزّل نموذج بصمة المتحدث مرة واحدة. على خيط خلفي */
    fun ensureSpeaker(c: Context, onMsg: (String) -> Unit): Boolean {
      val f = speakerFile(c)
      if (f.length() == SPEAKER_SIZE) return true
      return try {
        f.parentFile?.mkdirs()
        val tmp = File(f.path + ".part")
        if (tmp.length() != SPEAKER_SIZE) download(tmp, SPEAKER_URL, SPEAKER_SIZE, onMsg)
        if (sha256(tmp) != SPEAKER_SHA256) { tmp.delete(); throw java.io.IOException("ملف غير سليم") }
        tmp.renameTo(f)
      } catch (e: Exception) { onMsg("تعذّر التنزيل: ${e.message}"); false }
    }

    /** محرك الهاتف: لا ملفات للتنزيل */
    val PHONE = Model("phone", "phone", 0L, "", "", "", "", emptyMap(), emptyList())

    private fun prefs(c: Context) = c.getSharedPreferences("direct", Context.MODE_PRIVATE)

    private fun is64() = android.os.Build.SUPPORTED_64_BIT_ABIS.isNotEmpty()

    /** النموذج المختار. الافتراضي: الخفيف على الشاشات وأجهزة 32 بت، والكبير على الهاتف */
    fun selected(c: Context): Model {
      if (!is64()) return LIGHT
      val tv = (c.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_TYPE_MASK) ==
        android.content.res.Configuration.UI_MODE_TYPE_TELEVISION
      return when (prefs(c).getString("model", null) ?: if (tv) "light" else "big") {
        "whisper" -> WHISPER
        "phone" -> PHONE
        "light" -> LIGHT
        else -> BIG
      }
    }

    fun select(c: Context, m: Model) = prefs(c).edit().putString("model", m.id).apply()

    fun modelDir(c: Context, m: Model = selected(c)) = File(c.filesDir, "sherpa/${m.dir}")

    private fun complete(d: File, m: Model) = m.files.all { (name, size) -> File(d, name).length() == size }

    /** هل النموذج موجود ومكتمل؟ */
    fun hasModel(c: Context, m: Model = selected(c)): Boolean = complete(modelDir(c, m), m)

    /** ينزّل النموذج (مرة واحدة) ويتحقق منه ثم يفكه. يعمل على thread خلفية. */
    @Synchronized
    fun ensureModel(c: Context, onMsg: (String) -> Unit): Boolean {
      val m = selected(c)
      if (hasModel(c, m)) { onMsg("النموذج محفوظ على الجهاز، لا حاجة للتنزيل"); return true }
      val root = File(c.filesDir, "sherpa").apply { mkdirs() }
      val tmp = File(root, "${m.id}.tar.bz2")
      val staging = File(root, "staging")
      staging.deleteRecursively()
      modelDir(c, m).deleteRecursively() // بقايا ناقصة من محاولة سابقة

      val need = (m.size - tmp.length()).coerceAtLeast(0) + m.files.values.sum() + 50L * 1024 * 1024
      val usable = c.filesDir.usableSpace
      if (usable < need) {
        onMsg("المساحة غير كافية: المطلوب ${need / 1048576} م.ب، المتوفر ${usable / 1048576} م.ب")
        return false
      }

      var lastErr = ""
      var attempt = 0
      while (tmp.length() != m.size && attempt < 6) {
        val url = m.urls[(attempt / 3) % m.urls.size]
        attempt++
        try {
          if (tmp.length() > m.size) tmp.delete()
          download(tmp, url, m.size, onMsg)
        } catch (e: Exception) {
          lastErr = e.message ?: e.javaClass.simpleName
          onMsg("انقطع التنزيل (المحاولة $attempt): $lastErr")
          Thread.sleep(2000)
        }
      }
      if (tmp.length() != m.size) {
        onMsg("لم يكتمل التنزيل (${tmp.length() / 1048576} من ${m.size / 1048576} م.ب). أعد المحاولة وسيُستأنف من حيث توقف.\n$lastErr")
        return false
      }

      onMsg("جارٍ التحقق من سلامة الملف…")
      if (sha256(tmp) != m.sha256) {
        tmp.delete()
        onMsg("الملف المنزّل لا يطابق النموذج الأصلي (بصمة SHA-256 مختلفة) وحُذف. أعد المحاولة.")
        return false
      }

      return try {
        staging.mkdirs()
        extract(tmp, staging, m, onMsg)
        if (VAD in m.files) {
          val vad = File(staging, VAD)
          download(vad, "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/$VAD", m.files.getValue(VAD), onMsg)
          if (sha256(vad) != VAD_SHA256) throw java.io.IOException("ملف كاشف الكلام غير سليم")
        }
        if (!complete(staging, m)) throw java.io.IOException("ملفات ناقصة بعد الفك")
        if (!staging.renameTo(modelDir(c, m))) throw java.io.IOException("تعذّر نقل ملفات النموذج")
        tmp.delete()
        true
      } catch (e: Throwable) {
        // الملف المضغوط سليم (البصمة مطابقة) فنحتفظ به: المحاولة التالية تعيد الفك فقط دون تنزيل
        staging.deleteRecursively()
        onMsg("تعذّر فك النموذج: ${e.javaClass.simpleName}: ${e.message}")
        false
      }
    }

    private fun download(tmp: File, url: String, size: Long, onMsg: (String) -> Unit) {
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
                val pct = read * 100 / size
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
    private fun extract(tmp: File, dir: File, m: Model, onMsg: (String) -> Unit) {
      val total = m.files.values.sum()
      var done = 0L
      var shown = -1L
      TarArchiveInputStream(BZip2CompressorInputStream(BufferedInputStream(FileInputStream(tmp), 1 shl 16))).use { tar ->
        var entry: TarArchiveEntry? = tar.nextEntry
        while (entry != null) {
          val name = entry.name.substringAfterLast('/')
          if (!entry.isDirectory && name in m.files) {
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
        val m = selected(c)
        val d = modelDir(c, m)
        if (m === PHONE) {
          if (android.os.Build.VERSION.SDK_INT < 33) { onMsg("محرك الهاتف يحتاج أندرويد 13 أو أحدث"); return@synchronized false }
          phone = PhoneEngine(c.applicationContext, { submitTr(it) }, { onText(it) })
          modelReady = true
          startLocked()
          return@synchronized true
        }
        if (m === WHISPER) {
          whisper = WhisperEngine(d)
          modelReady = true
          startLocked()
          return@synchronized true
        }
        val config = OnlineRecognizerConfig(
          modelConfig = OnlineModelConfig(
            transducer = OnlineTransducerModelConfig(
              encoder = File(d, m.encoder).absolutePath,
              decoder = File(d, m.decoder).absolutePath,
              joiner = File(d, m.joiner).absolutePath
            ),
            tokens = File(d, "tokens.txt").absolutePath,
            numThreads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4), provider = "cpu",
            modelType = "zipformer2"
          ),
          enableEndpoint = true,
          blankPenalty = 1.0f
        )
        tagger = if (speakersOn(c)) runCatching { SpeakerTagger(speakerFile(c)) }.getOrNull() else null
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

  @Volatile private var whisper: WhisperEngine? = null
  @Volatile private var phone: PhoneEngine? = null
  @Volatile private var tagger: SpeakerTagger? = null
  private val lengths = ArrayDeque<Int>() // طول النص قبل كل مقطع صوتي، لتحديد موضع القطع

  private fun startLocked() {
    if (!enabled) { enabled = true; asr.execute { loop() } }
  }

  fun release() {
    synchronized(lock) {
      enabled = false
      modelReady = false
      phone?.close(); phone = null
      tagger?.let { t -> tagger = null; asr.execute { t.release() } }
      // يُحرَّر على خيط التفريغ نفسه بعد خروج الحلقة، لا أثناء عمله
      whisper?.let { w -> whisper = null; asr.execute { w.release() } }
      stream?.let { runCatching { it.release() } }; stream = null
      recognizer?.let { runCatching { it.release() } }; recognizer = null
      pending.reset()
      audio.clear()
      sent = 0; seenLen = 0; stillMs = 0; shownSeq = seq; workers.queue.clear()
      workers.queue.clear()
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
      val start = b.position()
      b.position(start + 2 * channels)
      if (stepN++ % every == 0) {
        val v = if (channels >= 6) {
          // الترتيب: يسار، يمين، مركز… نأخذ المركز كاملاً مع قليل من الأمامية
          b.getShort(start + 4) + (b.getShort(start) + b.getShort(start + 2)) * 35 / 100
        } else {
          var sum = 0
          for (ch in 0 until channels) sum += b.getShort(start + 2 * ch)
          sum / channels
        }
        val s = v.coerceIn(-32768, 32767)
        pending.write(s and 0xFF); pending.write((s shr 8) and 0xFF)
      }
    }
    // كل 100 مللي ثانية نرسل المقطع لخيط التفريغ دون تعطيل خيط الصوت
    val outRate = rate / every // 44.1kHz تعطي 22050 وليس 16000، و sherpa يعيد التشكيل بنفسه
    if (pending.size() < outRate / 5) return
    val all = pending.toByteArray(); pending.reset()
    val chunk = toFloat(all, all.size / 2) to outRate
    while (!audio.offerLast(chunk)) {
      audio.pollFirst()
      // تشخيص: ضياع صوت هنا يعني أن المعالج لا يلاحق النموذج
      if (SystemClock.elapsedRealtime() - warnedAt > 30_000) {
        warnedAt = SystemClock.elapsedRealtime()
        onText("⚠️ الهاتف أبطأ من الصوت، يضيع جزء من الكلام")
      }
    }
  }

  private var stepN = 0

  // ما أُرسل للترجمة من النص الحالي، ومنذ متى لم يتغير
  private var sent = 0
  private var seenLen = 0
  private var stillMs = 0L
  private var seq = 0L
  @Volatile private var shownSeq = 0L
  private val workers = ThreadPoolExecutor(3, 3, 0L, TimeUnit.MILLISECONDS, LinkedBlockingQueue<Runnable>())
  private val display = Executors.newSingleThreadExecutor()
  private var nextShowAt = 0L
  private var lastLine = ""
  private var warnedAt = 0L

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
    phone?.let { p ->
      while (enabled && phone === p) {
        val chunk = audio.poll(100, TimeUnit.MILLISECONDS) ?: continue
        p.feed(chunk.first, chunk.second)
      }
      return
    }
    whisper?.let { w ->
      try {
        while (enabled && whisper === w) {
          val chunk = audio.poll(100, TimeUnit.MILLISECONDS) ?: continue
          w.feed(chunk.first, chunk.second) { submitTr(it) }
        }
      } catch (e: Throwable) { onText("خطأ في التفريغ: ${e.message}") }
      return
    }
    while (enabled) {
      val chunk = audio.poll(100, TimeUnit.MILLISECONDS) ?: continue
      synchronized(lock) {
        val rec = recognizer; val st = stream
        if (!enabled || rec == null || st == null) return
        val tg = tagger
        val before = tg?.current ?: -1
        val changed = tg?.feed(chunk.first, chunk.second) == true
        st.acceptWaveform(chunk.first, chunk.second)
        while (rec.isReady(st)) rec.decode(st)
        val text = rec.getResult(st).text.trim()
        if (text.length != seenLen) { seenLen = text.length; stillMs = 0 }
        else stillMs += chunk.first.size * 1000L / chunk.second
        val end = rec.isEndpoint(st)
        val rest = text.drop(sent).trim()
        // نرسل المقطع دون تصفير المحرك حتى لا تضيع الكلمات عند موضع القطع
        // تغيّر المتحدث: ما قبل نحو 1.2 ثانية يخص المتحدث السابق
        if (changed && lengths.size > 0) {
          val old = minOf(lengths.first(), text.length)
          val space = text.lastIndexOf(' ', old)
          val at = if (space > sent) space else old
          if (at > sent) { submitTr(text.substring(sent, at).trim(), before); sent = at }
        }
        lengths.addLast(text.length)
        if (lengths.size > 6) lengths.removeFirst()
        var cut = -1
        if (end || (rest.isNotEmpty() && (stillMs >= 900 || rest.last() in ".?!؟。？！"))) cut = text.length
        else if (rest.length >= 100 || rest.split(' ').size >= 18) {
          val space = text.lastIndexOf(' ')
          cut = if (space > sent) space else text.length // الكلمة الأخيرة قد تكون ناقصة
        }
        if (cut >= 0) {
          val part = text.substring(minOf(sent, cut), cut).trim()
          if (part.any { it.isLetterOrDigit() }) submitTr(part, tg?.current ?: -1)
          sent = cut
        }
        if (end) { lengths.clear(); rec.reset(st); sent = 0; seenLen = 0; stillMs = 0 }
      }
    }
  }

  /** الترجمة متوازية والعرض بترتيب الكلام: لا تُرمى جملة لأن التي بعدها سبقتها */
  private fun submitTr(text: String, speaker: Int = -1) {
    if (!enabled || text.isBlank()) return
    val id = ++seq
    val born = SystemClock.elapsedRealtime()
    val src = if (text == text.uppercase()) text.lowercase() else text
    val job = workers.submit(Callable {
      if (!enabled || id <= shownSeq || SystemClock.elapsedRealtime() - born > MAX_LATE_MS) ""
      else runCatching { engine(src) }.getOrElse { engine(src) } // إعادة محاولة واحدة
    })
    display.execute {
      if (!enabled || id <= shownSeq) return@execute
      try {
        val t = job.get(MAX_LATE_MS, TimeUnit.MILLISECONDS).trim()
        // مهلة قراءة للجملة السابقة، وتُلغى عند تراكم الانتظار
        if (seq - id < 2) Thread.sleep((nextShowAt - SystemClock.elapsedRealtime()).coerceIn(0L, 2500L))
        if (enabled && id > shownSeq && t.isNotEmpty()) {
          val line = if (speaker >= 0) "${MARKS[speaker % MARKS.size]} $t" else t
          onText(if (SystemClock.elapsedRealtime() < nextShowAt) "$lastLine\n$line" else line)
          lastLine = line
          nextShowAt = SystemClock.elapsedRealtime() + 800L + 35L * t.length
        }
      } catch (e: Exception) {
        if (enabled && id > shownSeq) onText("تعذّرت الترجمة: ${e.cause?.message ?: "المزوّد بطيء"}")
      }
    }
  }
}
