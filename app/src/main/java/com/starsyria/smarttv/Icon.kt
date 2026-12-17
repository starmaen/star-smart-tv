package com.starsyria.smarttv

import android.content.Context
import android.graphics.*
import android.graphics.drawable.Drawable

/** أيقونات خطية برتقالية داخل دائرة زجاجية، مرسومة على شبكة 48×48 */
class Icon(c: Context, private val kind: String, private val size: Int) : Drawable() {
  private val px = Ui.px(c, size)
  private val p = Paint(Paint.ANTI_ALIAS_FLAG)

  override fun getIntrinsicWidth() = px
  override fun getIntrinsicHeight() = px

  override fun draw(canvas: Canvas) {
    canvas.save()
    canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
    canvas.scale(bounds.width() / 48f, bounds.height() / 48f)
    p.style = Paint.Style.FILL
    p.shader = LinearGradient(0f, 0f, 0f, 48f, 0x55FFB347, 0x11FF7A00, Shader.TileMode.CLAMP)
    canvas.drawCircle(24f, 24f, 23f, p)
    p.shader = null; p.color = 0xFFFFA62B.toInt()
    p.style = Paint.Style.STROKE; p.strokeWidth = 2.4f
    p.strokeCap = Paint.Cap.ROUND; p.strokeJoin = Paint.Join.ROUND
    fun line(vararg v: Float) {
      val path = Path().apply { moveTo(v[0], v[1]); for (i in 2 until v.size step 2) lineTo(v[i], v[i + 1]) }
      canvas.drawPath(path, p)
    }
    fun box(l: Float, t: Float, r: Float, b: Float) = canvas.drawRoundRect(l, t, r, b, 4f, 4f, p)
    when (kind) {
      "live" -> { box(12f, 18f, 36f, 35f); line(18f, 11f, 24f, 18f, 30f, 11f); line(21f, 22f, 29f, 26.5f, 21f, 31f, 21f, 22f) }
      "movie" -> { box(12f, 20f, 36f, 36f); line(12f, 20f, 34f, 12f, 36f, 17f, 15f, 20f); line(19f, 17f, 21f, 20f); line(27f, 14f, 29f, 17f) }
      "series" -> { box(11f, 18f, 31f, 36f); line(17f, 13f, 36f, 13f, 36f, 30f) }
      "youtube" -> { box(10f, 14f, 38f, 34f); line(21f, 19f, 29f, 24f, 21f, 29f, 21f, 19f) }
      "web" -> { canvas.drawCircle(24f, 24f, 13f, p); canvas.drawOval(18f, 11f, 30f, 37f, p); line(11f, 24f, 37f, 24f) }
      "fav" -> line(24f, 11f, 28f, 20f, 37f, 20f, 30f, 27f, 33f, 36f, 24f, 31f, 15f, 36f, 18f, 27f, 11f, 20f, 20f, 20f, 24f, 11f)
      "recent" -> { canvas.drawCircle(24f, 24f, 13f, p); line(24f, 16f, 24f, 24f, 31f, 28f) }
      "pack" -> { line(24f, 11f, 36f, 17f, 36f, 31f, 24f, 37f, 12f, 31f, 12f, 17f, 24f, 11f); line(12f, 17f, 24f, 23f, 36f, 17f); line(24f, 23f, 24f, 37f) }
      else -> line(19f, 15f, 33f, 24f, 19f, 33f, 19f, 15f)
    }
    canvas.restore()
  }

  override fun setAlpha(alpha: Int) {}
  override fun setColorFilter(filter: ColorFilter?) {}
  @Deprecated("Deprecated in Java")
  override fun getOpacity() = PixelFormat.TRANSLUCENT
}
