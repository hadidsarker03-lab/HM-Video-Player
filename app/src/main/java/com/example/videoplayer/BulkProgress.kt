package com.example.videoplayer

import android.content.DialogInterface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import kotlinx.coroutines.MainScope

// কাজ চলার পপআপ: আইকন, শিরোনাম, শতাংশ, গোল অগ্রগতি-বার, ফাইলের নাম। total = 0 হলে চলমান (অনির্দিষ্ট) বার।
class BulkProgress(
    private val act: AppCompatActivity,
    private val total: Int,
    cancellable: Boolean = true,
    title: Int = R.string.privacy_working,
    icon: Int = R.drawable.ic_info,
    private val showCount: Boolean = true,
    closeOnCancel: Boolean = false
) {
    @Volatile var stopped = false
        private set
    private val percent = TextView(act)
    private val count = TextView(act)
    private val name = TextView(act)
    private val bar = LinearProgressIndicator(act)
    private val dlg: androidx.appcompat.app.AlertDialog

    init {
        val d = { v: Int -> UiKit.dp(act, v) }
        val accent = UiKit.accent(act)
        val textC = UiKit.textColor(act)
        val subC = ColorUtils.setAlphaComponent(textC, 0xA6)

        val box = LinearLayout(act)
        box.orientation = LinearLayout.VERTICAL
        box.gravity = Gravity.CENTER_HORIZONTAL
        box.setPadding(d(24), d(24), d(24), d(8))

        val badge = FrameLayout(act)
        badge.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(ColorUtils.setAlphaComponent(accent, 0x2E))
        }
        val img = ImageView(act)
        img.setImageResource(icon)
        img.setColorFilter(accent)
        badge.addView(img, FrameLayout.LayoutParams(d(28), d(28), Gravity.CENTER))
        box.addView(badge, LinearLayout.LayoutParams(d(62), d(62)))

        fun line(v: TextView, size: Float, color: Int, top: Int) {
            v.textSize = size
            v.setTextColor(color)
            v.gravity = Gravity.CENTER
            box.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = d(top) })
        }
        val head = TextView(act)
        head.setText(title)
        head.typeface = UiKit.mediumFont()
        line(head, 17f, textC, 14)

        if (total > 0) {
            percent.typeface = UiKit.mediumFont()
            line(percent, 28f, accent, 6)
        }

        bar.max = if (total > 0) total else 100
        bar.isIndeterminate = total <= 0
        bar.trackThickness = d(8)
        bar.trackCornerRadius = d(4)
        bar.setIndicatorColor(accent)
        bar.trackColor = ColorUtils.setAlphaComponent(accent, 0x2E)
        box.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = d(12) })

        if (total > 0 && showCount) line(count, 13f, subC, 10)
        name.maxLines = 1
        name.ellipsize = TextUtils.TruncateAt.MIDDLE
        if (total > 0 && showCount) line(name, 12f, subC, 2)

        val b = MaterialAlertDialogBuilder(act).setView(box).setCancelable(false)
        if (cancellable) b.setNegativeButton(R.string.btn_cancel, null)
        dlg = b.show()
        // ফাইলের কাজে চলমান ফাইলটা শেষ করে থামে, তাই ডায়ালগ সাথে সাথে বন্ধ হয় না
        dlg.getButton(DialogInterface.BUTTON_NEGATIVE)?.setOnClickListener {
            stopped = true
            it.isEnabled = false
            if (closeOnCancel) close()
        }
        act.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        update(0)
    }

    // যেকোনো থ্রেড থেকে ডাকা যায়। done = শেষ হওয়া সংখ্যা, current = এখন যেটা চলছে
    fun update(done: Int, current: String = "") {
        if (total <= 0) return
        act.runOnUiThread {
            bar.setProgressCompat(done, true)
            percent.text = act.getString(R.string.bulk_percent, (done * 100L / total).toInt())
            count.text = act.getString(R.string.bulk_progress, done, total)
            name.text = current
        }
    }

    fun close() {
        act.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        try { dlg.dismiss() } catch (e: Exception) { Dbg.w("BulkProgress.close", e) }
    }

    companion object {
        // স্ক্রিন (Activity) বন্ধ হলেও ফাইলের কাজ মাঝপথে থামে না
        val scope = MainScope()
    }
}
