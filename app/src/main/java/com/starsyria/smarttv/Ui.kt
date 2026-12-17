package com.starsyria.smarttv

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView

object Ui {
  fun px(c: Context, v: Int) = (v * c.resources.displayMetrics.density).toInt()

  private fun shape(c: Context, color: Long) = GradientDrawable().apply {
    setColor(color.toInt()); cornerRadius = px(c, 22).toFloat(); setStroke(px(c, 1), 0x66FF9F1C)
  }

  fun glass(c: Context) = StateListDrawable().apply {
    addState(intArrayOf(android.R.attr.state_selected), shape(c, 0xFFFF9F1C))
    addState(intArrayOf(android.R.attr.state_focused), shape(c, 0x66FF9F1C))
    addState(intArrayOf(android.R.attr.state_pressed), shape(c, 0x66FF9F1C))
    addState(intArrayOf(), shape(c, 0x1FFFFFFF))
  }

  fun chip(c: Context, label: String, action: (TextView) -> Unit) = TextView(c).apply {
    text = label; textSize = 14f; gravity = Gravity.CENTER
    setTextColor(android.content.res.ColorStateList(
      arrayOf(intArrayOf(android.R.attr.state_selected), intArrayOf()),
      intArrayOf(0xFF000000.toInt(), 0xFFFFB347.toInt())))
    background = glass(c); isFocusable = true; isClickable = true
    setPadding(px(c, 14), px(c, 9), px(c, 14), px(c, 9))
    layoutParams = LinearLayout.LayoutParams(-2, -2).apply { setMargins(px(c, 4), px(c, 4), px(c, 4), px(c, 4)) }
    setOnClickListener { action(this) }
  }

  fun background() = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
    intArrayOf(0xFF000000.toInt(), 0xFF0B0704.toInt(), 0xFF1C0F02.toInt()))
}
