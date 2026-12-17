package com.starsyria.smarttv

import android.app.Activity
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.*
import androidx.media3.common.*
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.media3.ui.TrackSelectionDialogBuilder

class PlayerActivity : Activity() {
  private var player: ExoPlayer? = null
  private lateinit var view: PlayerView
  private var position = 0L

  override fun onCreate(saved: Bundle?) {
    super.onCreate(saved)
    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR
    view = PlayerView(this)
    val bar = LinearLayout(this)
    fun add(label: String, action: () -> Unit) =
      bar.addView(Button(this).apply { text = label; setOnClickListener { action() } })
    add("الجودة") {
      player?.let { TrackSelectionDialogBuilder(this, "الجودة", it, C.TRACK_TYPE_VIDEO).build().show() }
    }
    val modes = listOf(AspectRatioFrameLayout.RESIZE_MODE_FIT,
      AspectRatioFrameLayout.RESIZE_MODE_ZOOM, AspectRatioFrameLayout.RESIZE_MODE_FILL)
    var mode = 0
    add("ملء الشاشة") { mode = (mode + 1) % modes.size; view.resizeMode = modes[mode] }
    add("تدوير") {
      requestedOrientation = if (resources.configuration.orientation == 2)
        ActivityInfo.SCREEN_ORIENTATION_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }
    view.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { bar.visibility = it })
    val root = FrameLayout(this)
    root.addView(view)
    root.addView(bar, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
    setContentView(root)
    title = intent.getStringExtra("name")
  }

  override fun onStart() {
    super.onStart()
    val p = ExoPlayer.Builder(this).build()
    player = p
    view.player = p
    p.addListener(object : Player.Listener {
      override fun onPlayerError(error: PlaybackException) {
        Toast.makeText(this@PlayerActivity, "تعذّر التشغيل: ${error.errorCodeName}", Toast.LENGTH_LONG).show()
      }
    })
    p.setMediaItem(MediaItem.fromUri(intent.getStringExtra("url") ?: return))
    p.seekTo(position)
    p.prepare()
    p.play()
  }

  override fun onStop() {
    player?.let { position = if (it.isCurrentMediaItemLive) 0 else it.currentPosition; it.release() }
    player = null
    super.onStop()
  }

  override fun onWindowFocusChanged(focus: Boolean) {
    super.onWindowFocusChanged(focus)
    @Suppress("DEPRECATION")
    if (focus) window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
      View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
  }
}
