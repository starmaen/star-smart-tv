package com.starsyria.smarttv

import android.app.Activity
import android.os.Build
import android.view.View
import android.view.WindowManager
import android.widget.Toast

/** ملء الشاشة الحقيقي ومستويات العرض الأربعة، مشتركة بين المشغل ويوتيوب والمواقع */
object Screen {
  val levels = listOf("ملائم (الأصلي)", "موسّع", "ملء الشاشة (قص خفيف)", "تمديد كامل")

  @Suppress("DEPRECATION")
  fun immersive(a: Activity, on: Boolean) {
    if (Build.VERSION.SDK_INT >= 28) a.window.attributes = a.window.attributes.apply {
      // بدونها يبقى شريط أسود مكان فتحة الكاميرا في العرض الأفقي
      layoutInDisplayCutoutMode = if (on) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
    }
    a.window.decorView.systemUiVisibility = if (!on) 0 else View.SYSTEM_UI_FLAG_FULLSCREEN or
      View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
      View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
      View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
  }

  /** سهم الرجوع: يعيدك إلى الواجهة الرئيسية ويغلق الشاشات التي فوقها */
  fun home(a: Activity) {
    a.startActivity(android.content.Intent(a, HomeActivity::class.java)
      .addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP))
    a.finish()
  }

  /** بعد العودة من ملء الشاشة تبقى هوامش الوضع الأفقي القديمة، فنطلب إعادة حسابها */
  fun refreshInsets(v: View) {
    v.requestApplyInsets()
    v.postDelayed({ v.requestApplyInsets() }, 350)
    v.postDelayed({ v.requestApplyInsets() }, 900)
  }

  fun level(a: Activity) = a.getSharedPreferences("app", 0).getInt("scale", 0)

  fun next(a: Activity) {
    val n = (level(a) + 1) % levels.size
    a.getSharedPreferences("app", 0).edit().putInt("scale", n).apply()
    Toast.makeText(a, levels[n], Toast.LENGTH_SHORT).show()
  }

  /** fillX و fillY: كم يلزم تكبير الفيديو في كل اتجاه ليبلغ حافتي الشاشة */
  fun apply(video: View, level: Int, fillX: Float, fillY: Float) {
    val cover = maxOf(fillX, fillY)
    // "ملء" يقص فقط حين يكون القص قليلاً (حتى 35%)، وإلا يبقى الفيديو كاملاً دون قص
    val even = when (level) { 1 -> 1 + (minOf(cover, 1.35f) - 1) / 2; 2 -> if (cover <= 1.35f) cover else 1f; else -> 1f }
    video.scaleX = if (level == 3) fillX else even
    video.scaleY = if (level == 3) fillY else even
  }

  /** لمشغلات الويب: لا يمكن قياس الفيديو فنفترض أبعاد 16:9 */
  fun web(video: View, level: Int) {
    if (video.width == 0 || video.height == 0) return
    val r = video.width.toFloat() / video.height / (16f / 9f)
    apply(video, level, maxOf(r, 1f), maxOf(1 / r, 1f))
  }
}
