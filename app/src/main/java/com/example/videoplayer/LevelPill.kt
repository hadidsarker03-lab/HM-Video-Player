package com.example.videoplayer

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.core.content.ContextCompat
import kotlin.math.roundToInt

// Volume pill can show volume and Sound Booster together; brightness keeps its single slider.
class LevelPill @JvmOverloads constructor(
    ctx: Context, attrs: AttributeSet? = null
) : View(ctx, attrs) {

    private val d = resources.displayMetrics.density
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xD91E1F22.toInt() }
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x38FFFFFF }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFF003C.toInt() }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x38FFFFFF; strokeWidth = 1.5f * d }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt(); textAlign = Paint.Align.CENTER
        textSize = 10f * resources.displayMetrics.scaledDensity; isFakeBoldText = true
    }
    private val rect = RectF()
    private var icon: Drawable? = null
    private var shown = 0f
    private var target = 0f
    private var boostShown = 0f
    private var boostTarget = 0f
    private var anim: ValueAnimator? = null
    private var boostAnim: ValueAnimator? = null
    private var fromEnd = true
    private var dualControl = false

    var onBoostChanged: ((Int) -> Unit)? = null
    var onVolumeChanged: ((Float) -> Unit)? = null

    fun setSide(end: Boolean) { fromEnd = end }
    fun setDualControl(enabled: Boolean) { dualControl = enabled; invalidate() }

    fun setIcon(res: Int) {
        icon = ContextCompat.getDrawable(context, res)?.mutate()?.also { it.setTint(0xFFFFFFFF.toInt()) }
        invalidate()
    }

    fun setLevel(v: Float) {
        target = v.coerceIn(0f, 1f)
        anim?.cancel()
        anim = ValueAnimator.ofFloat(shown, target).apply {
            duration = 80
            interpolator = DecelerateInterpolator()
            addUpdateListener { shown = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    fun setBoostLevel(v: Int) {
        boostTarget = v.coerceIn(0, 100) / 100f
        boostAnim?.cancel()
        boostAnim = ValueAnimator.ofFloat(boostShown, boostTarget).apply {
            duration = 100
            interpolator = DecelerateInterpolator()
            addUpdateListener { boostShown = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    fun slideIn() {
        animate().cancel()
        if (visibility != VISIBLE) {
            visibility = VISIBLE
            alpha = 0f
            translationX = (if (fromEnd) 1 else -1) * 36 * d
            scaleX = 0.9f; scaleY = 0.9f
        }
        animate().alpha(1f).translationX(0f).scaleX(1f).scaleY(1f)
            .setDuration(260).setInterpolator(android.view.animation.OvershootInterpolator(0.9f)).withEndAction(null).start()
    }

    fun slideOut() {
        animate().cancel()
        animate().alpha(0f).translationX((if (fromEnd) 1 else -1) * 36 * d)
            .setDuration(240).setInterpolator(DecelerateInterpolator()).withEndAction { visibility = GONE }.start()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!dualControl) return super.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                val top = 42f * d
                val bottom = height - 55f * d
                val value = (1f - ((event.y - top) / (bottom - top)).coerceIn(0f, 1f))
                if (event.x < width / 2f) {
                    onVolumeChanged?.invoke(value)
                    setLevel(value)
                } else {
                    val boost = (value * 100).roundToInt()
                    onBoostChanged?.invoke(boost)
                    setBoostLevel(boost)
                }
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                performClick()
                return true
            }
        }
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        rect.set(0f, 0f, w, h)
        c.drawRoundRect(rect, w / 2f, w / 2f, bg)
        if (dualControl) {
            drawColumn(c, w * 0.29f, shown, "VOL", false, h)
            drawColumn(c, w * 0.71f, boostShown, "BOOST", true, h)
        } else {
            val tw = 6f * d
            val top = 40f * d
            val bottom = h - 66f * d
            val cx = w / 2f
            rect.set(cx - tw / 2, top, cx + tw / 2, bottom)
            c.drawRoundRect(rect, tw / 2, tw / 2, track)
            val fy = bottom - (bottom - top) * shown
            rect.set(cx - tw / 2, fy, cx + tw / 2, bottom)
            c.drawRoundRect(rect, tw / 2, tw / 2, fill)
            txt.textSize = 13f * resources.displayMetrics.scaledDensity
            c.drawText("${(shown * 100).roundToInt()}", cx, 26f * d, txt)
            val ly = h - 54f * d
            c.drawLine(cx - 14f * d, ly, cx + 14f * d, ly, line)
            icon?.let {
                val s = (24f * d).toInt()
                val ix = (cx - s / 2f).toInt()
                val iy = (h - 28f * d - s / 2f).toInt()
                it.setBounds(ix, iy, ix + s, iy + s); it.draw(c)
            }
        }
    }

    private fun sliderColor(value: Float, isBoost: Boolean): Int {
        val normal = intArrayOf(
            Color.rgb(22, 163, 74),   // green
            Color.rgb(34, 197, 94),   // emerald
            Color.rgb(6, 214, 190),   // turquoise
            Color.rgb(6, 182, 212),   // cyan
            Color.rgb(59, 130, 246),  // blue
            Color.rgb(124, 89, 235),  // indigo
            Color.rgb(168, 85, 247)   // purple
        )
        val boosted = intArrayOf(
            Color.rgb(168, 85, 247),  // purple
            Color.rgb(217, 70, 239),  // magenta
            Color.rgb(236, 72, 153),  // pink
            Color.rgb(249, 115, 22),  // orange
            Color.rgb(255, 87, 51),   // vermilion
            Color.rgb(255, 23, 79),   // bright red
            Color.rgb(255, 0, 60)     // neon red
        )
        val colors = if (isBoost) boosted else normal
        val position = value.coerceIn(0f, 1f) * (colors.size - 1)
        val index = position.toInt().coerceAtMost(colors.size - 2)
        val fraction = position - index
        return blendColor(colors[index], colors[index + 1], fraction)
    }

    private fun blendColor(start: Int, end: Int, fraction: Float): Int {
        val t = fraction.coerceIn(0f, 1f)
        val a = (Color.alpha(start) + (Color.alpha(end) - Color.alpha(start)) * t).toInt()
        val r = (Color.red(start) + (Color.red(end) - Color.red(start)) * t).toInt()
        val g = (Color.green(start) + (Color.green(end) - Color.green(start)) * t).toInt()
        val b = (Color.blue(start) + (Color.blue(end) - Color.blue(start)) * t).toInt()
        return Color.argb(a, r, g, b)
    }

    private fun drawColumn(c: Canvas, cx: Float, value: Float, label: String, isBoost: Boolean, h: Float) {
        val tw = 5f * d
        val top = 43f * d
        val bottom = h - 58f * d
        rect.set(cx - tw / 2, top, cx + tw / 2, bottom)
        c.drawRoundRect(rect, tw / 2, tw / 2, track)
        val fy = bottom - (bottom - top) * value
        rect.set(cx - tw / 2, fy, cx + tw / 2, bottom)
        // Smoothly blend through the volume palette; the booster continues into
        // violet, pink, orange and neon red instead of switching at hard steps.
        val activeColor = sliderColor(value, isBoost)
        fill.color = activeColor
        fill.setShadowLayer(9f * d, 0f, 0f, activeColor)
        c.drawRoundRect(rect, tw / 2, tw / 2, fill)
        fill.clearShadowLayer()
        txt.textSize = 10f * resources.displayMetrics.scaledDensity
        c.drawText("${(value * 100).roundToInt()}%", cx, 27f * d, txt)
        c.drawText(label, cx, h - 34f * d, txt)
    }
}
