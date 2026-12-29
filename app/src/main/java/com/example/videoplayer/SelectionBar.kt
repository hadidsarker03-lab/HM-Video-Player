package com.example.videoplayer

import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.color.MaterialColors

// বাছাই মোড: উপরে ছোট কার্ড (বন্ধ, কয়টা, সব বাছাই), নিচে আইকন + নামসহ অ্যাকশন কার্ড
class SelectionBar(
    private val act: MediaActivity,
    private val root: LinearLayout,
    private val adapter: VideoAdapter,
    private val privateMode: Boolean = false,
    private val afterChange: () -> Unit
) {
    private val top = card(LinearLayout.HORIZONTAL)
    private val actions = card(LinearLayout.HORIZONTAL)
    private val count = TextView(act)
    private var btnRename: View? = null
    private val nav: View? = root.findViewById(R.id.nav)
    private var navBefore = View.VISIBLE
    private var shown = false

    init {
        top.gravity = Gravity.CENTER_VERTICAL
        top.addView(round(R.drawable.ic_close, R.string.btn_cancel) { adapter.clearSelection() })
        count.setTextColor(UiKit.textColor(act))
        count.textSize = 16f
        count.typeface = UiKit.mediumFont()
        count.maxLines = 1
        top.addView(count, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(8)
        })
        top.addView(round(R.drawable.ic_check, R.string.select_all) { adapter.selectAll() })

        if (privateMode) {
            action(R.drawable.ic_unlock, R.string.menu_unhide, R.string.menu_unhide) {
                PrivacyOps.unhide(act, adapter.selectedVideos()) { done() }
            }
            action(R.drawable.ic_delete, R.string.btn_delete, R.string.btn_delete, danger = true) {
                PrivacyOps.deleteForever(act, adapter.selectedVideos()) { done() }
            }
        } else {
            btnRename = action(R.drawable.ic_edit, R.string.sel_rename, R.string.menu_rename) {
                adapter.selectedVideos().firstOrNull()?.let { MediaActions.rename(act, it) { done() } }
            }
            action(R.drawable.ic_favorite, R.string.sel_fav, R.string.menu_fav) {
                MediaActions.favoriteMany(act, adapter.selectedVideos())
                done()
            }
            action(R.drawable.ic_playlist_add, R.string.sel_playlist, R.string.menu_add_playlist) {
                MediaActions.addManyToPlaylist(act, adapter.selectedVideos()) { done() }
            }
            action(R.drawable.ic_share, R.string.sel_share, R.string.menu_share) {
                MediaActions.shareMany(act, adapter.selectedVideos())
            }
            action(R.drawable.ic_lock, R.string.sel_hide, R.string.menu_hide) {
                PrivacyOps.hide(act, adapter.selectedVideos()) { done() }
            }
            action(R.drawable.ic_delete, R.string.btn_delete, R.string.btn_delete, danger = true) {
                MediaActions.delete(act, adapter.selectedVideos()) { done() }
            }
        }

        root.addView(top, 1, margins(6, 6))
        root.addView(actions, margins(6, 8))
        adapter.onSelectionChanged = { update() }
    }

    private fun dp(v: Int) = UiKit.dp(act, v)

    private fun margins(t: Int, b: Int) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply { setMargins(dp(12), dp(t), dp(12), dp(b)) }

    // ওয়ালপেপার থিমেও পড়া যায় এমন ভরাট রং
    private fun card(dir: Int) = LinearLayout(act).apply {
        orientation = dir
        visibility = View.GONE
        setPadding(dp(6), dp(6), dp(6), dp(6))
        elevation = dp(6).toFloat()
        background = GradientDrawable().apply {
            setColor(MaterialColors.getColor(
                act, com.google.android.material.R.attr.colorSurfaceContainer, 0xFF15121B.toInt()
            ))
            cornerRadius = dp(24).toFloat()
            setStroke(dp(1), ColorUtils.setAlphaComponent(UiKit.textColor(act), 0x22))
        }
    }

    private fun round(icon: Int, desc: Int, onClick: () -> Unit) = ImageView(act).apply {
        layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        setPadding(dp(11), dp(11), dp(11), dp(11))
        setImageResource(icon)
        setColorFilter(UiKit.textColor(act))
        setBackgroundResource(UiKit.ripple(act))
        contentDescription = act.getString(desc)
        setOnClickListener { onClick() }
    }

    private fun action(icon: Int, label: Int, desc: Int, danger: Boolean = false, onClick: () -> Unit): View {
        val tint = if (danger) 0xFFFF174F.toInt() else UiKit.accent(act)
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(6), 0, dp(4))
            setBackgroundResource(UiKit.ripple(act))
            contentDescription = act.getString(desc)
            setOnClickListener { onClick() }
        }
        val img = ImageView(act).apply {
            setImageResource(icon)
            setColorFilter(tint)
            setPadding(dp(9), dp(9), dp(9), dp(9))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(ColorUtils.setAlphaComponent(tint, 0x2E))
            }
        }
        col.addView(img, LinearLayout.LayoutParams(dp(40), dp(40)))
        val text = TextView(act).apply {
            setText(label)
            textSize = 10.5f
            setTextColor(UiKit.textColor(act))
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        col.addView(text, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(4) })
        actions.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        return col
    }

    private fun done() {
        adapter.clearSelection()
        afterChange()
    }

    fun update() {
        count.text = act.getString(R.string.selected_count, adapter.selected.size)
        btnRename?.visibility = if (adapter.selected.size == 1) View.VISIBLE else View.GONE
        if (adapter.selecting == shown) return
        shown = adapter.selecting
        if (shown) {
            // বাছাইয়ের সময় নিচের ট্যাবের জায়গায় অ্যাকশন কার্ড বসে
            nav?.let { navBefore = it.visibility; it.visibility = View.GONE }
            val bottom = ViewCompat.getRootWindowInsets(root)
                ?.getInsets(WindowInsetsCompat.Type.systemBars())?.bottom ?: 0
            (actions.layoutParams as LinearLayout.LayoutParams).bottomMargin =
                dp(8) + maxOf(0, bottom - root.paddingBottom)
            top.visibility = View.VISIBLE
            actions.visibility = View.VISIBLE
            actions.alpha = 0f
            actions.translationY = dp(24).toFloat()
            actions.animate().alpha(1f).translationY(0f).setDuration(220).start()
        } else {
            nav?.visibility = navBefore
            top.visibility = View.GONE
            actions.visibility = View.GONE
        }
    }

    fun active() = adapter.selecting
    fun exit() = adapter.clearSelection()
}
