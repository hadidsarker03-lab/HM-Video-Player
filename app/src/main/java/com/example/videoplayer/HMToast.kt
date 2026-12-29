package com.example.videoplayer

import android.app.Activity
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.lang.ref.WeakReference

// অ্যাপের নিজস্ব সুন্দর টোস্ট। স্ক্রিন সামনে না থাকলে বা ডায়ালগ খোলা থাকলে সিস্টেম টোস্ট দেখায়।
class HMToast private constructor(private val ctx: Context, private val msg: CharSequence, private val length: Int) {

    fun show() {
        val act = current?.get()
        if (act == null || act.isFinishing || act.isDestroyed || !act.hasWindowFocus() || act.isInPictureInPictureMode) {
            Toast.makeText(ctx.applicationContext, msg, length).show()
            return
        }
        act.runOnUiThread { showIn(act) }
    }

    private fun showIn(act: Activity) {
        val root = act.window.decorView as? ViewGroup ?: return
        root.findViewWithTag<View>(TAG)?.let { root.removeView(it) }
        val d = { v: Int -> UiKit.dp(act, v) }

        val box = LinearLayout(act).apply {
            tag = TAG
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(d(12), d(10), d(18), d(10))
            elevation = d(8).toFloat()
            background = GradientDrawable().apply {
                setColor(0xF215121B.toInt())
                cornerRadius = d(26).toFloat()
                setStroke(d(1), 0xFF651027.toInt())
            }
        }
        val icon = ImageView(act).apply {
            setImageResource(R.drawable.ic_info)
            setColorFilter(0xFFFFFFFF.toInt())
            setPadding(d(5), d(5), d(5), d(5))
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(UiKit.accent(act)) }
        }
        box.addView(icon, LinearLayout.LayoutParams(d(28), d(28)))
        val text = TextView(act).apply {
            this.text = msg
            textSize = 13.5f
            setTextColor(0xFFFFFFFF.toInt())
            maxLines = 4
        }
        box.addView(text, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { marginStart = d(10) })

        val lp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        ).apply { setMargins(d(24), 0, d(24), d(96)) }
        root.addView(box, lp)
        box.alpha = 0f
        box.translationY = d(18).toFloat()
        box.animate().alpha(1f).translationY(0f).setDuration(220).start()
        text.sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_FOCUSED)
        text.announceForAccessibility(msg)
        box.postDelayed({
            box.animate().alpha(0f).translationY(d(12).toFloat()).setDuration(180)
                .withEndAction { root.removeView(box) }.start()
        }, if (length == Toast.LENGTH_LONG) 3500L else 2000L)
    }

    companion object {
        private const val TAG = "hm_toast"
        var current: WeakReference<Activity>? = null

        fun makeText(ctx: Context, msg: CharSequence, length: Int) = HMToast(ctx, msg, length)
        fun makeText(ctx: Context, res: Int, length: Int) = HMToast(ctx, ctx.getText(res), length)
    }
}
