package com.starsyria.smarttv

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.*
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.IBinder
import androidx.media3.common.C
import java.nio.ByteBuffer
import kotlin.concurrent.thread

/** يلتقط صوت تطبيقنا فقط (صفحة يوتيوب) ويمرره للترجمة المباشرة. أندرويد 10+ */
class CaptureService : Service() {
  companion object {
    var sink: DirectTranslator? = null
    var data: Intent? = null
    var onError: (String) -> Unit = {}
  }
  @Volatile private var running = false
  private var projection: MediaProjection? = null

  override fun onBind(i: Intent?): IBinder? = null

  @android.annotation.SuppressLint("MissingPermission", "NewApi")
  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    val grant = data
    if (grant == null || running) return START_NOT_STICKY
    try {
      getSystemService(NotificationManager::class.java)
        .createNotificationChannel(NotificationChannel("capture", "الترجمة", NotificationManager.IMPORTANCE_LOW))
      val note = Notification.Builder(this, "capture").setContentTitle("ترجمة يوتيوب تعمل")
        .setSmallIcon(android.R.drawable.ic_btn_speak_now).build()
      startForeground(7, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
      val p = getSystemService(MediaProjectionManager::class.java).getMediaProjection(Activity.RESULT_OK, grant)!!
      projection = p
      val config = AudioPlaybackCaptureConfiguration.Builder(p)
        .addMatchingUsage(AudioAttributes.USAGE_MEDIA).addMatchingUid(applicationInfo.uid).build()
      val rec = AudioRecord.Builder().setAudioPlaybackCaptureConfig(config)
        .setAudioFormat(AudioFormat.Builder().setSampleRate(16000).setChannelMask(AudioFormat.CHANNEL_IN_MONO)
          .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
        .setBufferSizeInBytes(64000).build()
      running = true
      sink?.flush(16000, 1, C.ENCODING_PCM_16BIT)
      rec.startRecording()
      thread {
        val buf = ByteArray(3200)
        while (running) {
          val n = rec.read(buf, 0, buf.size)
          if (n > 0) sink?.handleBuffer(ByteBuffer.wrap(buf, 0, n)) else if (n < 0) break
        }
        runCatching { rec.stop() }; rec.release()
      }
    } catch (e: Exception) {
      onError("تعذّر التقاط الصوت: ${e.message}"); stopSelf()
    }
    return START_NOT_STICKY
  }

  override fun onDestroy() { running = false; projection?.stop(); data = null; super.onDestroy() }
}
