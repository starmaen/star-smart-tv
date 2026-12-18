package com.starsyria.smarttv

import android.app.*
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.IBinder
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerNotificationManager

/** حالة التشغيل في الخلفية: المشغّل نفسه يبقى حياً أثناء غياب الشاشة، وهذه الخدمة تمنع النظام من إيقافه */
object Background {
  var player: ExoPlayer? = null
  var title = ""
  var holding = false   // الخدمة تعمل
  var detached = false  // الشاشة غابت والمشغّل يعمل وحده
  var owner = 0

  fun start(c: Context, p: ExoPlayer, t: String) {
    player = p; title = t; holding = true
    val i = Intent(c, BackgroundService::class.java)
    if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i) else c.startService(i)
  }

  fun stopService(c: Context) {
    holding = false
    c.stopService(Intent(c, BackgroundService::class.java))
  }

  /** إيقاف نهائي: يحرّر المشغّل الذي يعمل في الخلفية */
  fun releaseDetached(c: Context) {
    if (!detached) return
    detached = false
    player?.release(); player = null
    stopService(c)
  }
}

class BackgroundService : Service() {
  private var manager: PlayerNotificationManager? = null
  private val channel = "playback"

  override fun onBind(i: Intent?): IBinder? = null

  override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
    val p = Background.player ?: run { stopSelf(); return START_NOT_STICKY }
    if (manager == null) {
      if (Build.VERSION.SDK_INT >= 26) getSystemService(NotificationManager::class.java)
        .createNotificationChannel(NotificationChannel(channel, "التشغيل في الخلفية", NotificationManager.IMPORTANCE_LOW))
      manager = PlayerNotificationManager.Builder(this, 7, channel)
        .setMediaDescriptionAdapter(object : PlayerNotificationManager.MediaDescriptionAdapter {
          override fun getCurrentContentTitle(player: Player): CharSequence = Background.title
          override fun getCurrentContentText(player: Player): CharSequence? = "Star Smart TV"
          override fun getCurrentLargeIcon(player: Player, cb: PlayerNotificationManager.BitmapCallback): Bitmap? = null
          override fun createCurrentContentIntent(player: Player): PendingIntent? = PendingIntent.getActivity(
            this@BackgroundService, 0, Intent(this@BackgroundService, HomeActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        })
        .setNotificationListener(object : PlayerNotificationManager.NotificationListener {
          override fun onNotificationPosted(notificationId: Int, notification: Notification, ongoing: Boolean) {
            startForeground(notificationId, notification)
          }
          // زر الإيقاف أو إزالة الإشعار: نُنهي التشغيل (لا يحدث هذا أثناء عودة الشاشة لأن detached تُصفَّر قبلها)
          override fun onNotificationCancelled(notificationId: Int, dismissedByUser: Boolean) {
            Background.releaseDetached(this@BackgroundService)
            stopSelf()
          }
        })
        .setSmallIconResourceId(R.drawable.logo).build().apply {
          setUseNextAction(false); setUsePreviousAction(false); setUseStopAction(true); setPlayer(p)
        }
    }
    return START_NOT_STICKY
  }

  override fun onDestroy() {
    manager?.setPlayer(null)
    manager = null
    super.onDestroy()
  }
}
