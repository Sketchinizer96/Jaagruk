package com.drivealert

import android.app.Activity
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.*

val BG = Color.parseColor("#0B0F14")
val SURFACE = Color.parseColor("#161D26")
val TEXT = Color.parseColor("#F2F5F8")
val MUTED = Color.parseColor("#A9B4C2")
val LINE = Color.parseColor("#5B6878")
val GREEN = Color.parseColor("#3DDC97")
val GREEN_INK = Color.parseColor("#062016")
val AMBER = Color.parseColor("#FFB020")
val AMBER_INK = Color.parseColor("#1C1300")
val RED = Color.parseColor("#B81524")
val RED_INK = Color.parseColor("#8A0F1B")
val NIGHT = Color.parseColor("#FFE2B8")

fun Activity.dp(v: Int) = (v * resources.displayMetrics.density).toInt()

fun Activity.shape(fill: Int, radius: Int, stroke: Int? = null, dashed: Boolean = false) = GradientDrawable().apply {
    setColor(fill); cornerRadius = dp(radius).toFloat()
    if (stroke != null) setStroke(dp(1), stroke, if (dashed) dp(5).toFloat() else 0f, if (dashed) dp(4).toFloat() else 0f)
}

fun Activity.column(fill: Int = BG, pad: Int = 24) = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    setBackgroundColor(fill)
    setPadding(dp(pad), dp(pad), dp(pad), dp(pad))
}

fun Activity.row() = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }

fun Activity.card() = column(Color.TRANSPARENT, 16).apply { background = shape(SURFACE, 16) }

fun Activity.label(value: String, size: Float = 16f, color: Int = TEXT, bold: Boolean = false) = TextView(this).apply {
    text = value; textSize = size; setTextColor(color)
    if (bold) typeface = Typeface.DEFAULT_BOLD
}

fun Activity.button(
    value: String, fill: Int = Color.TRANSPARENT, ink: Int = TEXT, size: Float = 16f,
    height: Int = 56, stroke: Int? = null, dashed: Boolean = false, onTap: () -> Unit,
) = Button(this).apply {
    text = value; isAllCaps = false; textSize = size; setTextColor(ink); typeface = Typeface.DEFAULT_BOLD
    background = shape(fill, if (height > 100) 28 else 16, stroke, dashed)
    stateListAnimator = null
    minHeight = dp(height); minimumHeight = dp(height); gravity = Gravity.CENTER
    setOnClickListener { onTap() }
}

fun LinearLayout.add(v: View, height: Int = LinearLayout.LayoutParams.WRAP_CONTENT, weight: Float = 0f, gap: Int = 12) {
    val top = (gap * resources.displayMetrics.density).toInt()
    addView(v, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, height, weight).apply { topMargin = top })
}

/** Empty space that pushes what follows to the bottom. */
fun LinearLayout.spacer() = add(View(context), 0, 1f, 0)
