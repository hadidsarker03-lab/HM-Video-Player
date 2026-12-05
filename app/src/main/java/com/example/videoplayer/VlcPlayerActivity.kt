package com.example.videoplayer

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.PlaybackException
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout
import java.io.File

// libVLC ইঞ্জিনে চলা ব্যাকআপ প্লেয়ার: ExoPlayer যে ফাইল চালাতে পারে না (অচেনা কনটেইনার/কোডেক),
// সেগুলো এখানে চলে। UI কোড দিয়ে বানানো, তাই নতুন res ফাইল লাগে না।
class VlcPlayerActivity : AppCompatActivity() {

    private var libVlc: LibVLC? = null
    private var mp: MediaPlayer? = null
    private var pfd: ParcelFileDescriptor? = null

    private lateinit var root: FrameLayout
    private lateinit var videoLayout: VLCVideoLayout
    private lateinit var topBar: View
    private lateinit var bottomBar: View
    private lateinit var titleView: TextView
    private lateinit var btnPlay: ImageView
    private lateinit var seek: SeekBar
    private lateinit var posText: TextView
    private lateinit var durText: TextView
    private lateinit var speedBtn: TextView

    private var uris: List<String> = emptyList()
    private var titles: List<String> = emptyList()
    private var index = 0
    private var startPos = 0L
    private var pendingSeek = 0L
    private var length = 0L
    private var dragging = false
    private var controlsShown = true
    private var started = false
    private var resumePlay = true
    private var speedIdx = 2
    private val speeds = floatArrayOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
    private val handler = Handler(Looper.getMainLooper())
    private val hideRun = Runnable { setControls(false) }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val list = intent.getStringArrayListExtra(X_URIS)
        if (list.isNullOrEmpty()) {
            finish()
            return
        }
        uris = list
        titles = intent.getStringArrayListExtra(X_TITLES) ?: list
        index = intent.getIntExtra(X_INDEX, 0).coerceIn(0, list.size - 1)
        startPos = intent.getLongExtra(X_POS, 0L)
        if (savedInstanceState != null) {
            index = savedInstanceState.getInt(X_INDEX, index).coerceIn(0, list.size - 1)
            startPos = savedInstanceState.getLong(X_POS, startPos)
        }

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        buildUi()
        setContentView(root)
        hideSystemBars()

        try {
            val opts = ArrayList<String>()
            opts.add("--audio-time-stretch")
            val lib = LibVLC(this, opts)
            libVlc = lib
            val player = MediaPlayer(lib)
            mp = player
            player.setEventListener { ev -> onVlcEvent(ev) }
        } catch (e: Throwable) {
            Dbg.w("VlcPlayerActivity.init", e)
            Toast.makeText(this, R.string.vlc_err, Toast.LENGTH_LONG).show()
            finish()
        }

        val gd = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                setControls(!controlsShown)
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                val half = videoLayout.width / 2f
                seekBy(if (e.x < half) -10_000L else 10_000L)
                return true
            }
        })
        videoLayout.setOnTouchListener { _, e -> gd.onTouchEvent(e); true }
    }

    // ---------- UI (কোড দিয়ে) ----------
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun icon(res: Int, onClick: () -> Unit): ImageView {
        val v = ImageView(this)
        v.setImageResource(res)
        v.setColorFilter(Color.WHITE)
        v.setPadding(dp(10), dp(10), dp(10), dp(10))
        v.layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
        v.isClickable = true
        v.setOnClickListener { onClick(); scheduleHide() }
        return v
    }

    private fun buildUi() {
        root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)

        videoLayout = VLCVideoLayout(this)
        root.addView(
            videoLayout,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )

        // উপরের বার: ব্যাক + নাম
        val top = LinearLayout(this)
        top.orientation = LinearLayout.HORIZONTAL
        top.gravity = Gravity.CENTER_VERTICAL
        top.setBackgroundColor(0x99000000.toInt())
        top.addView(icon(R.drawable.ic_back) { finish() })
        titleView = TextView(this)
        titleView.setTextColor(Color.WHITE)
        titleView.textSize = 15f
        titleView.maxLines = 1
        titleView.ellipsize = android.text.TextUtils.TruncateAt.END
        titleView.text = titles.getOrElse(index) { "" }
        top.addView(titleView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val badge = TextView(this)
        badge.text = "VLC"
        badge.setTextColor(0xFFFF8800.toInt())
        badge.textSize = 12f
        badge.setPadding(dp(8), 0, dp(8), 0)
        top.addView(badge)
        topBar = top
        root.addView(
            top,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP)
        )

        // নিচের বার: সিকবার + বাটন
        val bottom = LinearLayout(this)
        bottom.orientation = LinearLayout.VERTICAL
        bottom.setBackgroundColor(0x99000000.toInt())

        val seekRow = LinearLayout(this)
        seekRow.orientation = LinearLayout.HORIZONTAL
        seekRow.gravity = Gravity.CENTER_VERTICAL
        posText = TextView(this)
        posText.setTextColor(Color.WHITE)
        posText.textSize = 12f
        posText.text = fmt(0)
        durText = TextView(this)
        durText.setTextColor(Color.WHITE)
        durText.textSize = 12f
        durText.text = fmt(0)
        seek = SeekBar(this)
        seek.max = 0
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) posText.text = fmt(progress.toLong())
            }

            override fun onStartTrackingTouch(sb: SeekBar) {
                dragging = true
                handler.removeCallbacks(hideRun)
            }

            override fun onStopTrackingTouch(sb: SeekBar) {
                dragging = false
                mp?.setTime(sb.progress.toLong())
                scheduleHide()
            }
        })
        seekRow.addView(posText)
        seekRow.addView(seek, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        seekRow.addView(durText)
        bottom.addView(seekRow)

        val btnRow = LinearLayout(this)
        btnRow.orientation = LinearLayout.HORIZONTAL
        btnRow.gravity = Gravity.CENTER_VERTICAL
        btnRow.addView(icon(R.drawable.ic_prev) { if (index > 0) playIndex(index - 1, 0L) })
        btnPlay = icon(R.drawable.ic_play) { togglePlay() }
        btnRow.addView(btnPlay)
        btnRow.addView(icon(R.drawable.ic_next) { if (index < uris.size - 1) playIndex(index + 1, 0L) })
        btnRow.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        btnRow.addView(icon(R.drawable.ic_audiotrack) { pickTrack(true) })
        btnRow.addView(icon(R.drawable.ic_subtitles) { pickTrack(false) })
        speedBtn = TextView(this)
        speedBtn.text = "1x"
        speedBtn.setTextColor(Color.WHITE)
        speedBtn.textSize = 14f
        speedBtn.gravity = Gravity.CENTER
        speedBtn.setOnClickListener { cycleSpeed(); scheduleHide() }
        btnRow.addView(speedBtn, LinearLayout.LayoutParams(dp(52), dp(48)))
        bottom.addView(btnRow)
        bottomBar = bottom
        root.addView(
            bottom,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
        )

        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val b = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            topBar.setPadding(b.left + dp(8), b.top + dp(4), b.right + dp(8), dp(4))
            bottomBar.setPadding(b.left + dp(12), dp(4), b.right + dp(12), b.bottom + dp(8))
            insets
        }
    }

    private fun hideSystemBars() {
        val c = WindowInsetsControllerCompat(window, root)
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        c.hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun setControls(show: Boolean) {
        controlsShown = show
        val v = if (show) View.VISIBLE else View.GONE
        topBar.visibility = v
        bottomBar.visibility = v
        handler.removeCallbacks(hideRun)
        if (show) scheduleHide()
    }

    private fun scheduleHide() {
        handler.removeCallbacks(hideRun)
        if (controlsShown && mp?.isPlaying() == true) handler.postDelayed(hideRun, 3500)
    }

    // ---------- প্লেব্যাক ----------
    private fun openMedia(lib: LibVLC, raw: String): Media {
        val u = Uri.parse(raw)
        return when (u.scheme) {
            "content" -> {
                val d = contentResolver.openFileDescriptor(u, "r")
                    ?: throw IllegalStateException("fd")
                pfd = d
                Media(lib, d.fileDescriptor)
            }
            null, "" -> Media(lib, Uri.fromFile(File(raw)))
            else -> Media(lib, u)
        }
    }

    private fun playIndex(i: Int, pos: Long) {
        val player = mp ?: return
        val lib = libVlc ?: return
        saveProgress()
        index = i.coerceIn(0, uris.size - 1)
        titleView.text = titles.getOrElse(index) { "" }
        try { pfd?.close() } catch (_: Exception) {}
        pfd = null
        length = 0L
        seek.max = 0
        seek.progress = 0
        posText.text = fmt(0)
        durText.text = fmt(0)
        val media = try {
            openMedia(lib, uris[index])
        } catch (e: Exception) {
            Dbg.w("VlcPlayerActivity.openMedia", e)
            Toast.makeText(this, R.string.vlc_err, Toast.LENGTH_LONG).show()
            return
        }
        pendingSeek = pos
        player.setMedia(media)
        media.release()
        player.play()
        player.setRate(speeds[speedIdx])
    }

    private fun togglePlay() {
        val p = mp ?: return
        if (p.isPlaying()) p.pause() else p.play()
    }

    private fun seekBy(deltaMs: Long) {
        val p = mp ?: return
        if (!p.isSeekable()) return
        val max = if (length > 0) length else Long.MAX_VALUE
        p.setTime((p.getTime() + deltaMs).coerceIn(0L, max))
    }

    private fun cycleSpeed() {
        speedIdx = (speedIdx + 1) % speeds.size
        mp?.setRate(speeds[speedIdx])
        val s = speeds[speedIdx]
        speedBtn.text = (if (s == s.toInt().toFloat()) s.toInt().toString() else s.toString()) + "x"
    }

    private fun onVlcEvent(ev: MediaPlayer.Event) {
        when (ev.type) {
            MediaPlayer.Event.Playing -> {
                if (pendingSeek > 0L) {
                    mp?.setTime(pendingSeek)
                    pendingSeek = 0L
                }
                btnPlay.setImageResource(R.drawable.ic_pause)
                scheduleHide()
            }
            MediaPlayer.Event.Paused, MediaPlayer.Event.Stopped -> {
                btnPlay.setImageResource(R.drawable.ic_play)
                handler.removeCallbacks(hideRun)
            }
            MediaPlayer.Event.EndReached -> {
                if (index < uris.size - 1) {
                    playIndex(index + 1, 0L)
                } else {
                    btnPlay.setImageResource(R.drawable.ic_play)
                    setControls(true)
                }
            }
            MediaPlayer.Event.EncounteredError -> {
                Toast.makeText(this, R.string.vlc_err, Toast.LENGTH_LONG).show()
            }
            MediaPlayer.Event.LengthChanged -> {
                length = ev.lengthChanged
                seek.max = length.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                durText.text = fmt(length)
            }
            MediaPlayer.Event.TimeChanged -> {
                if (!dragging) {
                    seek.progress = ev.timeChanged.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                    posText.text = fmt(ev.timeChanged)
                }
            }
        }
    }

    private fun pickTrack(audio: Boolean) {
        val p = mp ?: return
        val tracks = (if (audio) p.getAudioTracks() else p.getSpuTracks())?.toList() ?: emptyList()
        if (tracks.isEmpty()) {
            Toast.makeText(this, R.string.vlc_no_tracks, Toast.LENGTH_SHORT).show()
            return
        }
        val cur = if (audio) p.getAudioTrack() else p.getSpuTrack()
        val names = tracks.map { it.name ?: ("#" + it.id) }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle(if (audio) R.string.vlc_audio else R.string.vlc_subs)
            .setSingleChoiceItems(names, tracks.indexOfFirst { it.id == cur }) { d, which ->
                val id = tracks[which].id
                if (audio) p.setAudioTrack(id) else p.setSpuTrack(id)
                d.dismiss()
            }
            .show()
    }

    private fun fmt(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) String.format("%d:%02d:%02d", h, m, sec) else String.format("%d:%02d", m, sec)
    }

    // মেইন প্লেয়ারের সাথে একই কী-তে পজিশন রাখা, যাতে পরে "আগের জায়গা থেকে চালানো" কাজ করে
    private fun saveProgress() {
        val p = mp ?: return
        if (index !in uris.indices) return
        val pos = p.getTime()
        val keep = if (length > 0 && pos < length - 5_000L) pos else 0L
        try { Store.savePos(this, uris[index], keep) } catch (e: Exception) { Dbg.w("VlcPlayerActivity.saveProgress", e) }
    }

    // ---------- লাইফসাইকেল ----------
    override fun onStart() {
        super.onStart()
        val p = mp ?: return
        try {
            p.attachViews(videoLayout, null, true, false)
        } catch (e: Throwable) {
            Dbg.w("VlcPlayerActivity.attachViews", e)
        }
        if (!started) {
            started = true
            playIndex(index, startPos)
        } else if (resumePlay) {
            p.play()
        }
    }

    override fun onStop() {
        val p = mp
        if (p != null) {
            resumePlay = p.isPlaying()
            saveProgress()
            p.pause()
            try { p.detachViews() } catch (e: Throwable) { Dbg.w("VlcPlayerActivity.detachViews", e) }
        }
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(X_INDEX, index)
        outState.putLong(X_POS, mp?.getTime() ?: startPos)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        val p = mp
        val l = libVlc
        val d = pfd
        mp = null
        libVlc = null
        pfd = null
        // release ধীর হতে পারে, তাই UI থ্রেডের বাইরে
        Thread {
            try {
                p?.setEventListener(null)
                p?.stop()
                p?.release()
                l?.release()
            } catch (e: Throwable) {
                Dbg.w("VlcPlayerActivity.release", e)
            }
            try { d?.close() } catch (_: Exception) {}
        }.start()
        super.onDestroy()
    }

    companion object {
        private const val X_URIS = "vlc_uris"
        private const val X_TITLES = "vlc_titles"
        private const val X_INDEX = "vlc_index"
        private const val X_POS = "vlc_pos"

        // ExoPlayer এই ধরনের এরর দিলে অটো VLC-তে যাওয়া হয়
        val FALLBACK_ERRORS: Set<Int> = setOf(
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED
        )

        fun intent(ctx: Context, uris: ArrayList<String>, titles: ArrayList<String>, index: Int, pos: Long): Intent =
            Intent(ctx, VlcPlayerActivity::class.java)
                .putStringArrayListExtra(X_URIS, uris)
                .putStringArrayListExtra(X_TITLES, titles)
                .putExtra(X_INDEX, index)
                .putExtra(X_POS, pos)

        // ভল্টের এনক্রিপ্টেড ফাইল শুধু ExoPlayer-এর VaultDataSource পড়তে পারে, VLC পারে না
        fun canPlay(raw: String): Boolean {
            val u = Uri.parse(raw)
            val path = when (u.scheme) {
                "file" -> u.path
                null, "" -> raw
                else -> null
            } ?: return true
            return !(PrivacyStore.isVaultPath(path) && VaultCrypto.isEncrypted(File(path)))
        }
    }
}
