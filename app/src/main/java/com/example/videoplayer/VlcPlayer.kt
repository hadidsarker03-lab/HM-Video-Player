package com.example.videoplayer

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes as PlatformAudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.TextureView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.SimpleBasePlayer.MediaItemData
import androidx.media3.common.SimpleBasePlayer.State
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.ListenableFuture
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.interfaces.IMedia
import org.videolan.libvlc.interfaces.IVLCVout
import java.io.File
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

// libVLC ইঞ্জিন একটাই থাকে (তৈরি করা ভারী), সেশন আইডি দিয়ে অডিও ইফেক্ট (EQ/বাস) VLC-র শব্দেও লাগে
object VlcEngine {
    private var lib: LibVLC? = null
    @Volatile var sessionId = 0
        private set

    @Synchronized
    fun get(ctx: Context): LibVLC? {
        lib?.let { return it }
        return try {
            val app = ctx.applicationContext
            val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val sid = am.generateAudioSessionId()
            val opts = ArrayList<String>()
            opts.add("--audio-time-stretch")
            if (sid > 0) {
                opts.add("--audiotrack-session-id=$sid")
                sessionId = sid
            }
            LibVLC(app, opts).also { lib = it }
        } catch (e: Throwable) {
            Dbg.w("VlcEngine.get", e)
            null
        }
    }

    // সার্ভিস চালুর সময় ব্যাকগ্রাউন্ডে তৈরি করে রাখা, যাতে বদলানোর সময় দেরি না হয়
    fun warm(ctx: Context) {
        Thread { get(ctx) }.start()
    }

    // ভল্টের এনক্রিপ্টেড ফাইল শুধু ExoPlayer-এর VaultDataSource পড়তে পারে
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

private object DoneFuture : ListenableFuture<Any?> {
    override fun cancel(mayInterruptIfRunning: Boolean) = false
    override fun isCancelled() = false
    override fun isDone() = true
    override fun get(): Any? = null
    override fun get(timeout: Long, unit: TimeUnit): Any? = null
    override fun addListener(listener: Runnable, executor: Executor) {
        executor.execute(listener)
    }
}

// VLC ইঞ্জিনকে media3 Player হিসেবে দেখানো: তাই MediaSession ও PlayerActivity-র সব ফিচার
// (জেসচার, কিউ, ট্র্যাক বাছাই, নোটিফিকেশন ইত্যাদি) ExoPlayer-এর মতোই VLC-তেও কাজ করে।
@androidx.annotation.OptIn(UnstableApi::class)
class VlcPlayer(private val app: Context, private val lib: LibVLC) :
    SimpleBasePlayer(Looper.getMainLooper()) {

    private class Entry(val item: MediaItem, val uid: Long)

    private val main = Handler(Looper.getMainLooper())
    private var mp: MediaPlayer? = MediaPlayer(lib)
    private var pfd: ParcelFileDescriptor? = null

    private val entries = ArrayList<Entry>()
    private var uidCounter = 0L
    private var index = 0
    private var playWhenReady = false
    private var pwrReason = Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST
    private var state = Player.STATE_IDLE
    private var error: PlaybackException? = null
    private var speed = 1f
    private var volume = 1f
    private var repeat = Player.REPEAT_MODE_OFF
    private var shuffle = false
    private var videoSize = VideoSize.UNKNOWN
    private var trackParams: TrackSelectionParameters = TrackSelectionParameters.DEFAULT_WITHOUT_CONTEXT
    private var tracks: Tracks = Tracks.EMPTY
    private var durationMs = C.TIME_UNSET
    private var seekable = false
    private var positionMs = 0L
    private var pendingSeek = -1L
    private var started = false      // VLC-তে মিডিয়া দেওয়া হয়েছে
    private var atEnd = false        // আইটেমের শেষে থেমে আছে (pauseAtEnd) বা VLC থেমে গেছে
    private var lastSync = 0L
    private var firstPlay = true
    // PlayerView-র কালো পর্দা (shutter) শুধু "প্রথম ফ্রেম এসেছে" সংকেতে সরে: VLC নিজে সেটা পাঠায় না, তাই এখানে পাঠাই
    private var firstFramePending = false
    // বদলানোর সময় ভিডিওর পর্দা (Surface) একটু পরে আসে: VLC-কে ভিডিও আউটপুট ছাড়া চালু করলে শুধু শব্দ আসে,
    // তাই পর্দা না আসা পর্যন্ত (সর্বোচ্চ ১.৫ সেকেন্ড) চালু করা আটকে রাখা হয়
    private var awaitSurface = true
    private var waitingSurface = false
    private val startRun = Runnable { startPlayback() }
    private var videoWasDisabled = false
    private var released = false
    @Volatile var pauseAtEnd = false

    // ভিডিও আউটপুট
    private var surface: Surface? = null
    private var winW = 0
    private var winH = 0
    private var holderCb: SurfaceHolder.Callback? = null

    // অডিও ফোকাস, হেডফোন খুললে থামা, ওয়েক লক (ExoPlayer যা নিজে করে)
    private val audioManager = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var focusReq: AudioFocusRequest? = null
    private var resumeOnFocus = false
    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                resumeOnFocus = false
                setPlayWhenReadyInternal(false, Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS)
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                resumeOnFocus = playWhenReady
                setPlayWhenReadyInternal(false, Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS)
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                if (resumeOnFocus) {
                    resumeOnFocus = false
                    setPlayWhenReadyInternal(true, Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS)
                }
            }
        }
    }
    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            setPlayWhenReadyInternal(false, Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY)
        }
    }
    private var noisyRegistered = false
    private var wakeLock: PowerManager.WakeLock? = null

    private val layoutListener = IVLCVout.OnNewVideoLayoutListener { _, width, height, visibleWidth, visibleHeight, sarNum, sarDen ->
        runMain {
            if (visibleWidth > 0 && visibleHeight > 0) {
                val w = if (sarNum > 0 && sarDen > 0) (visibleWidth.toLong() * sarNum / sarDen).toInt() else visibleWidth
                videoSize = VideoSize(w.coerceAtLeast(1), visibleHeight)
                firstFramePending = true
                rebuildTracks()
                invalidateState()
            }
        }
    }

    init {
        mp?.setEventListener { ev -> runMain { onVlcEvent(ev) } }
    }

    private fun runMain(r: () -> Unit) {
        if (released) return
        if (Looper.myLooper() === Looper.getMainLooper()) r() else main.post { if (!released) r() }
    }

    // ---------- ExoPlayer থেকে অবস্থা নিয়ে আসা (বদলানো বোঝা না যাওয়ার জন্য) ----------
    fun mirrorFrom(
        items: List<MediaItem>, startIndex: Int, startPos: Long, playWhenReady: Boolean,
        speed: Float, volume: Float, repeat: Int, shuffle: Boolean,
        params: TrackSelectionParameters, pauseAtEnd: Boolean
    ) {
        entries.clear()
        for (it in items) entries.add(Entry(it, uidCounter++))
        index = startIndex.coerceIn(0, (entries.size - 1).coerceAtLeast(0))
        positionMs = startPos.coerceAtLeast(0L)
        this.playWhenReady = playWhenReady
        this.speed = speed
        this.volume = volume
        this.repeat = repeat
        this.shuffle = shuffle
        this.trackParams = params
        this.pauseAtEnd = pauseAtEnd
    }

    fun setWindowSize(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        winW = w
        winH = h
        applyVout()
    }

    // ---------- State ----------
    override fun getState(): State {
        val items = ArrayList<MediaItemData>(entries.size)
        for (i in entries.indices) {
            val e = entries[i]
            val cur = i == index
            items.add(
                MediaItemData.Builder(e.uid)
                    .setMediaItem(e.item)
                    .setDurationUs(if (cur && durationMs != C.TIME_UNSET) durationMs * 1000 else C.TIME_UNSET)
                    .setIsSeekable(cur && seekable)
                    .setTracks(if (cur) tracks else Tracks.EMPTY)
                    .build()
            )
        }
        // তালিকা ফাঁকা থাকলে শুধু IDLE/ENDED চলে; ত্রুটি শুধু IDLE-এ
        val ps = if (entries.isEmpty() && state != Player.STATE_ENDED) Player.STATE_IDLE else state
        val newFrame = firstFramePending && ps != Player.STATE_IDLE
        if (newFrame) firstFramePending = false
        val b = State.Builder()
            .setNewlyRenderedFirstFrame(newFrame)
            .setAvailableCommands(COMMANDS)
            .setPlayWhenReady(playWhenReady, pwrReason)
            .setPlaybackState(ps)
            .setIsLoading(ps == Player.STATE_BUFFERING)
            .setRepeatMode(repeat)
            .setShuffleModeEnabled(shuffle)
            .setPlaybackParameters(PlaybackParameters(speed))
            .setTrackSelectionParameters(trackParams)
            .setAudioAttributes(AudioAttributes.DEFAULT)
            .setVolume(volume)
            .setVideoSize(videoSize)
            .setSeekBackIncrementMs(5_000)
            .setSeekForwardIncrementMs(15_000)
            .setMaxSeekToPreviousPositionMs(3_000)
            .setPlaylist(items)
            .setCurrentMediaItemIndex(if (entries.isEmpty()) C.INDEX_UNSET else index)
            .setContentPositionMs(positionMs.coerceAtLeast(0L))
        val err = error
        if (err != null && ps == Player.STATE_IDLE) b.setPlayerError(err)
        return b.build()
    }

    // ---------- কমান্ড হ্যান্ডলার ----------
    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        setPlayWhenReadyInternal(playWhenReady, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST, notify = false)
        return DoneFuture
    }

    override fun handlePrepare(): ListenableFuture<*> {
        if (entries.isNotEmpty() && !started) openCurrent(positionMs)
        return DoneFuture
    }

    override fun handleStop(): ListenableFuture<*> {
        stopMedia()
        state = Player.STATE_IDLE
        return DoneFuture
    }

    override fun handleRelease(): ListenableFuture<*> {
        releaseEngine()
        return DoneFuture
    }

    override fun handleSetRepeatMode(repeatMode: Int): ListenableFuture<*> {
        repeat = repeatMode
        return DoneFuture
    }

    override fun handleSetShuffleModeEnabled(shuffleModeEnabled: Boolean): ListenableFuture<*> {
        shuffle = shuffleModeEnabled
        return DoneFuture
    }

    override fun handleSetPlaybackParameters(playbackParameters: PlaybackParameters): ListenableFuture<*> {
        speed = playbackParameters.speed
        try { mp?.setRate(speed) } catch (e: Throwable) { Dbg.w("VlcPlayer.rate", e) }
        return DoneFuture
    }

    override fun handleSetVolume(volume: Float): ListenableFuture<*> {
        this.volume = volume.coerceIn(0f, 1f)
        applyVolume()
        return DoneFuture
    }

    override fun handleSetTrackSelectionParameters(parameters: TrackSelectionParameters): ListenableFuture<*> {
        trackParams = parameters
        applyTrackSelection()
        rebuildTracks()
        return DoneFuture
    }

    override fun handleSetVideoOutput(videoOutput: Any): ListenableFuture<*> {
        clearHolderCallback()
        when (videoOutput) {
            is Surface -> surface = videoOutput
            is SurfaceView -> {
                val h = videoOutput.holder
                surface = if (h.surface?.isValid == true) h.surface else null
                val cb = object : SurfaceHolder.Callback {
                    override fun surfaceCreated(holder: SurfaceHolder) {
                        surface = holder.surface
                        applyVout()
                    }

                    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                        surface = holder.surface
                        setWindowSize(width, height)
                    }

                    override fun surfaceDestroyed(holder: SurfaceHolder) {
                        surface = null
                        applyVout()
                    }
                }
                h.addCallback(cb)
                holderCb = cb
                if (videoOutput.width > 0) { winW = videoOutput.width; winH = videoOutput.height }
            }
            is SurfaceHolder -> {
                surface = videoOutput.surface
            }
            is TextureView -> {
                texView = videoOutput
                videoOutput.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(st: android.graphics.SurfaceTexture, width: Int, height: Int) {
                        surface = Surface(st)
                        winW = width
                        winH = height
                        applyVout()
                    }

                    override fun onSurfaceTextureSizeChanged(st: android.graphics.SurfaceTexture, width: Int, height: Int) {
                        setWindowSize(width, height)
                    }

                    override fun onSurfaceTextureDestroyed(st: android.graphics.SurfaceTexture): Boolean {
                        surface = null
                        applyVout()
                        return true
                    }

                    override fun onSurfaceTextureUpdated(st: android.graphics.SurfaceTexture) {}
                }
                val st = videoOutput.surfaceTexture
                surface = if (st != null) Surface(st) else null
                if (videoOutput.width > 0) { winW = videoOutput.width; winH = videoOutput.height }
            }
        }
        applyVout()
        return DoneFuture
    }

    override fun handleClearVideoOutput(videoOutput: Any?): ListenableFuture<*> {
        clearHolderCallback()
        surface = null
        applyVout()
        return DoneFuture
    }

    override fun handleSetMediaItems(mediaItems: List<MediaItem>, startIndex: Int, startPositionMs: Long): ListenableFuture<*> {
        stopMedia()
        entries.clear()
        for (it in mediaItems) entries.add(Entry(it, uidCounter++))
        index = if (startIndex == C.INDEX_UNSET) 0 else startIndex.coerceIn(0, (entries.size - 1).coerceAtLeast(0))
        positionMs = if (startPositionMs == C.TIME_UNSET) 0L else startPositionMs
        state = Player.STATE_IDLE
        error = null
        return DoneFuture
    }

    override fun handleAddMediaItems(index: Int, mediaItems: List<MediaItem>): ListenableFuture<*> {
        val add = mediaItems.map { Entry(it, uidCounter++) }
        entries.addAll(index.coerceIn(0, entries.size), add)
        if (index <= this.index && entries.size > add.size) this.index += add.size
        return DoneFuture
    }

    override fun handleMoveMediaItems(fromIndex: Int, toIndex: Int, newIndex: Int): ListenableFuture<*> {
        val cur = entries.getOrNull(index)
        val moved = ArrayList(entries.subList(fromIndex, toIndex))
        for (i in toIndex - 1 downTo fromIndex) entries.removeAt(i)
        entries.addAll(newIndex.coerceIn(0, entries.size), moved)
        if (cur != null) index = entries.indexOf(cur).coerceAtLeast(0)
        return DoneFuture
    }

    override fun handleRemoveMediaItems(fromIndex: Int, toIndex: Int): ListenableFuture<*> {
        val cur = entries.getOrNull(index)
        val end = toIndex.coerceAtMost(entries.size)
        for (i in end - 1 downTo fromIndex) entries.removeAt(i)
        if (entries.isEmpty()) {
            stopMedia()
            index = 0
            positionMs = 0L
            state = Player.STATE_ENDED
        } else if (cur != null && entries.contains(cur)) {
            index = entries.indexOf(cur)
        } else {
            index = fromIndex.coerceAtMost(entries.size - 1)
            openCurrent(0L)
        }
        return DoneFuture
    }

    override fun handleReplaceMediaItems(fromIndex: Int, toIndex: Int, mediaItems: List<MediaItem>): ListenableFuture<*> {
        val cur = entries.getOrNull(index)
        val old = if (cur != null && index in fromIndex until toIndex) cur.item.mediaId else null
        val add = mediaItems.map { Entry(it, uidCounter++) }
        val end = toIndex.coerceAtMost(entries.size)
        for (i in end - 1 downTo fromIndex) entries.removeAt(i)
        entries.addAll(fromIndex.coerceIn(0, entries.size), add)
        if (cur != null) {
            val at = entries.indexOf(cur)
            if (at >= 0) {
                index = at
            } else if (old != null) {
                // একই ফাইল, শুধু সাবটাইটেল যোগ হয়েছে: রিলোড ছাড়াই সাবটাইটেল জুড়ে দেওয়া
                val ni = fromIndex.coerceIn(0, (entries.size - 1).coerceAtLeast(0))
                index = ni
                val newItem = entries.getOrNull(ni)?.item
                if (newItem != null && newItem.mediaId == old && started) {
                    addSubtitles(newItem)
                } else {
                    openCurrent(positionMs)
                }
            }
        }
        return DoneFuture
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        val target = if (positionMs == C.TIME_UNSET) 0L else positionMs.coerceAtLeast(0L)
        if (mediaItemIndex != index || !started || atEnd) {
            index = mediaItemIndex.coerceIn(0, (entries.size - 1).coerceAtLeast(0))
            openCurrent(target)
        } else {
            this.positionMs = target
            try { mp?.setTime(target) } catch (e: Throwable) { Dbg.w("VlcPlayer.seek", e) }
        }
        return DoneFuture
    }

    // ---------- প্লেব্যাক ----------
    private fun uriOf(item: MediaItem): String? = item.localConfiguration?.uri?.toString()

    private fun buildMedia(item: MediaItem): Media? {
        val raw = uriOf(item) ?: return null
        val u = Uri.parse(raw)
        val m = when (u.scheme) {
            "content" -> {
                val d = app.contentResolver.openFileDescriptor(u, "r") ?: return null
                pfd = d
                Media(lib, d.fileDescriptor)
            }
            null, "" -> Media(lib, Uri.fromFile(File(raw)))
            else -> Media(lib, u)
        }
        m.setHWDecoderEnabled(true, false)
        if (u.scheme == "http" || u.scheme == "https" || u.scheme == "rtsp") {
            m.addOption(":network-caching=1500")
        }
        return m
    }

    private fun closePfd() {
        try { pfd?.close() } catch (_: Exception) {}
        pfd = null
    }

    private fun openCurrent(startMs: Long) {
        val player = mp ?: return
        val e = entries.getOrNull(index)
        if (e == null) {
            state = Player.STATE_ENDED
            return
        }
        try { player.stop() } catch (_: Throwable) {}
        closePfd()
        error = null
        atEnd = false
        firstPlay = true
        videoSize = VideoSize.UNKNOWN
        tracks = Tracks.EMPTY
        durationMs = C.TIME_UNSET
        seekable = false
        positionMs = startMs.coerceAtLeast(0L)
        pendingSeek = if (startMs > 0L) startMs else -1L
        val media = try { buildMedia(e.item) } catch (t: Throwable) { Dbg.w("VlcPlayer.buildMedia", t); null }
        if (media == null) {
            fail("open")
            return
        }
        state = Player.STATE_BUFFERING
        started = true
        player.setMedia(media)
        media.release()
        applyVout()
        val voutReady = try { player.getVLCVout().areViewsAttached() } catch (_: Throwable) { false }
        val videoOff = trackParams.disabledTrackTypes.contains(C.TRACK_TYPE_VIDEO)
        if (awaitSurface && !voutReady && !videoOff) {
            waitingSurface = true
            main.removeCallbacks(startRun)
            main.postDelayed(startRun, 1500)
        } else {
            startPlayback()
        }
    }

    private fun startPlayback() {
        main.removeCallbacks(startRun)
        waitingSurface = false
        awaitSurface = false
        val player = mp ?: return
        if (!started) return
        try { player.play() } catch (e: Throwable) { Dbg.w("VlcPlayer.startPlayback", e) }
        if (playWhenReady) acquireFocus()
    }

    // ভিডিও চলার পরে পর্দা জুড়লে VLC-র ভিডিও আউটপুট নতুন করে তৈরি করানো (ভিডিও ট্র্যাক বন্ধ করে আবার চালু)
    private fun scheduleVideoRecreate() {
        main.postDelayed({
            val p = mp ?: return@postDelayed
            val off = trackParams.disabledTrackTypes.contains(C.TRACK_TYPE_VIDEO)
            if (started && !waitingSurface && !off && videoSize == VideoSize.UNKNOWN) {
                try {
                    p.setVideoTrackEnabled(false)
                    p.setVideoTrackEnabled(true)
                } catch (e: Throwable) { Dbg.w("VlcPlayer.recreateVideo", e) }
            }
        }, 400)
    }

    private fun stopMedia() {
        started = false
        waitingSurface = false
        main.removeCallbacks(startRun)
        atEnd = false
        pendingSeek = -1L
        try { mp?.stop() } catch (_: Throwable) {}
        closePfd()
        releaseWake()
    }

    private fun fail(why: String) {
        started = false
        state = Player.STATE_IDLE
        error = PlaybackException("VLC: $why", null, PlaybackException.ERROR_CODE_UNSPECIFIED)
        invalidateState()
    }

    private fun setPlayWhenReadyInternal(p: Boolean, reason: Int, notify: Boolean = true) {
        if (released) return
        playWhenReady = p
        pwrReason = reason
        if (p) {
            acquireFocus()
            if (atEnd) {
                advanceFromEnd()
            } else if (started && !waitingSurface) {
                try { mp?.play() } catch (e: Throwable) { Dbg.w("VlcPlayer.play", e) }
            } else if (entries.isNotEmpty() && state != Player.STATE_IDLE) {
                openCurrent(positionMs)
            }
        } else {
            try { mp?.pause() } catch (e: Throwable) { Dbg.w("VlcPlayer.pause", e) }
            releaseWake()
        }
        if (notify) invalidateState()
    }

    private fun nextIndexAfterEnd(): Int {
        if (repeat == Player.REPEAT_MODE_ONE) return index
        if (shuffle && entries.size > 1) {
            var n = index
            while (n == index) n = (0 until entries.size).random()
            return n
        }
        return if (index + 1 < entries.size) index + 1
        else if (repeat == Player.REPEAT_MODE_ALL) 0
        else -1
    }

    private fun advanceFromEnd() {
        val n = nextIndexAfterEnd()
        if (n < 0) {
            state = Player.STATE_ENDED
        } else {
            index = n
            openCurrent(0L)
        }
    }

    private fun onEnded() {
        val len = durationMs
        started = false
        if (pauseAtEnd) {
            // এই আইটেম শেষে প্লেয়ার নিজে থামে (এন্ড কার্ড দেখানোর জন্য)
            atEnd = true
            if (len != C.TIME_UNSET) positionMs = len
            playWhenReady = false
            pwrReason = Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM
            state = Player.STATE_READY
            releaseWake()
            invalidateState()
            return
        }
        val n = nextIndexAfterEnd()
        if (n < 0) {
            atEnd = true
            if (len != C.TIME_UNSET) positionMs = len
            state = Player.STATE_ENDED
            releaseWake()
            invalidateState()
        } else {
            index = n
            openCurrent(0L)
            invalidateState()
        }
    }

    private fun onVlcEvent(ev: MediaPlayer.Event) {
        val player = mp ?: return
        when (ev.type) {
            MediaPlayer.Event.Playing -> {
                if (pendingSeek >= 0L) {
                    player.setTime(pendingSeek)
                    pendingSeek = -1L
                }
                applyVolume()
                try { player.setRate(speed) } catch (_: Throwable) {}
                applyTrackSelection()
                val firstTime = firstPlay
                firstPlay = false
                state = Player.STATE_READY
                if (!playWhenReady) {
                    // বাইরে থেকে "পজ" অবস্থায় শুরু: প্রথম ফ্রেম দেখিয়ে থামা
                    player.pause()
                } else {
                    acquireWake()
                }
                if (firstTime) {
                    addSubtitles(entries.getOrNull(index)?.item)
                    AudioFx.attach(app, VlcEngine.sessionId)
                }
                rebuildTracks()
                invalidateState()
            }
            MediaPlayer.Event.Paused -> {
                positionMs = player.getTime().coerceAtLeast(0L)
                invalidateState()
            }
            MediaPlayer.Event.EndReached -> onEnded()
            MediaPlayer.Event.EncounteredError -> fail("error")
            MediaPlayer.Event.LengthChanged -> {
                durationMs = if (ev.lengthChanged > 0) ev.lengthChanged else C.TIME_UNSET
                invalidateState()
            }
            MediaPlayer.Event.SeekableChanged -> {
                seekable = ev.seekable
                invalidateState()
            }
            MediaPlayer.Event.TimeChanged -> {
                positionMs = ev.timeChanged.coerceAtLeast(0L)
                val now = System.currentTimeMillis()
                if (now - lastSync >= 1000L) {
                    lastSync = now
                    invalidateState()
                }
            }
            MediaPlayer.Event.Buffering -> {
                // লোকাল ফাইলে বাফারিং ধরা হয় না; শুধু অনলাইন স্ট্রিমে
                val raw = entries.getOrNull(index)?.let { uriOf(it.item) } ?: ""
                if (raw.startsWith("http") || raw.startsWith("rtsp")) {
                    val st = if (ev.buffering < 100f) Player.STATE_BUFFERING else Player.STATE_READY
                    if (state != Player.STATE_ENDED && state != Player.STATE_IDLE && st != state) {
                        state = st
                        invalidateState()
                    }
                }
            }
            MediaPlayer.Event.Vout -> {
                if (ev.voutCount > 0) {
                    if (videoSize == VideoSize.UNKNOWN) {
                        try {
                            val vt = player.getCurrentVideoTrack()
                            if (vt != null && vt.width > 0 && vt.height > 0) videoSize = VideoSize(vt.width, vt.height)
                        } catch (e: Throwable) { Dbg.w("VlcPlayer.vout", e) }
                    }
                    firstFramePending = true
                    rebuildTracks()
                    invalidateState()
                }
            }
            MediaPlayer.Event.ESAdded, MediaPlayer.Event.ESDeleted, MediaPlayer.Event.ESSelected -> {
                rebuildTracks()
                invalidateState()
            }
        }
    }

    // ---------- ভিডিও/অডিও/সাবটাইটেল ----------
    private fun applyVout() {
        val player = mp ?: return
        val vout = try { player.getVLCVout() } catch (_: Throwable) { return }
        val s = surface
        try {
            if (s == null || !s.isValid) {
                if (vout.areViewsAttached()) vout.detachViews()
                return
            }
            if (winW <= 0 || winH <= 0) return
            if (!vout.areViewsAttached()) {
                vout.setVideoSurface(s, null)
                vout.setWindowSize(winW, winH)
                vout.attachViews(layoutListener)
                player.setVideoScale(MediaPlayer.ScaleType.SURFACE_FILL)
                if (waitingSurface) startPlayback()
                else if (started && videoSize == VideoSize.UNKNOWN) scheduleVideoRecreate()
                return
            } else {
                vout.setWindowSize(winW, winH)
            }
            player.setVideoScale(MediaPlayer.ScaleType.SURFACE_FILL)
        } catch (e: Throwable) {
            Dbg.w("VlcPlayer.applyVout", e)
        }
    }

    private var texView: TextureView? = null

    private fun clearHolderCallback() {
        holderCb = null
        try { texView?.surfaceTextureListener = null } catch (_: Throwable) {}
        texView = null
    }

    private fun applyVolume() {
        try { mp?.setVolume((volume * 100f).toInt().coerceIn(0, 100)) } catch (_: Throwable) {}
    }

    private fun applyTrackSelection() {
        val player = mp ?: return
        try {
            val videoOff = trackParams.disabledTrackTypes.contains(C.TRACK_TYPE_VIDEO)
            if (videoOff != videoWasDisabled) {
                player.setVideoTrackEnabled(!videoOff)
                videoWasDisabled = videoOff
            }
            if (trackParams.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)) {
                player.setSpuTrack(-1)
            }
            for (o in trackParams.overrides.values) {
                val gid = o.mediaTrackGroup.id
                val id = gid.substring(2).toIntOrNull() ?: continue
                if (gid.startsWith("a:") && !trackParams.disabledTrackTypes.contains(C.TRACK_TYPE_AUDIO)) {
                    player.setAudioTrack(id)
                } else if (gid.startsWith("s:") && !trackParams.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)) {
                    player.setSpuTrack(id)
                }
            }
        } catch (e: Throwable) {
            Dbg.w("VlcPlayer.applyTrackSelection", e)
        }
    }

    private fun addSubtitles(item: MediaItem?) {
        val player = mp ?: return
        val subs = item?.localConfiguration?.subtitleConfigurations ?: return
        for (s in subs) {
            try { player.addSlave(IMedia.Slave.Type.Subtitle, s.uri, true) } catch (e: Throwable) { Dbg.w("VlcPlayer.sub", e) }
        }
    }

    private fun group(id: String, mime: String, label: String?, selected: Boolean, w: Int = Format.NO_VALUE, h: Int = Format.NO_VALUE): Tracks.Group {
        val f = Format.Builder().setId(id).setSampleMimeType(mime).setLabel(label).setWidth(w).setHeight(h).build()
        return Tracks.Group(TrackGroup(id, f), false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(selected))
    }

    private fun rebuildTracks() {
        val player = mp ?: return
        val groups = ArrayList<Tracks.Group>()
        try {
            if (videoSize != VideoSize.UNKNOWN) {
                groups.add(group("v:0", "video/x-unknown", null, true, videoSize.width, videoSize.height))
            }
            val curA = player.getAudioTrack()
            player.getAudioTracks()?.forEach { t ->
                if (t.id >= 0) groups.add(group("a:" + t.id, "audio/x-unknown", t.name, t.id == curA))
            }
            val curS = player.getSpuTrack()
            player.getSpuTracks()?.forEach { t ->
                if (t.id >= 0) groups.add(group("s:" + t.id, "text/x-unknown", t.name, t.id == curS))
            }
        } catch (e: Throwable) {
            Dbg.w("VlcPlayer.rebuildTracks", e)
        }
        tracks = Tracks(groups)
    }

    // ---------- অডিও ফোকাস / ওয়েক লক ----------
    @Suppress("DEPRECATION")
    private fun acquireFocus() {
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                if (focusReq == null) {
                    focusReq = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                        .setAudioAttributes(
                            PlatformAudioAttributes.Builder()
                                .setUsage(PlatformAudioAttributes.USAGE_MEDIA)
                                .setContentType(PlatformAudioAttributes.CONTENT_TYPE_MOVIE)
                                .build()
                        )
                        .setOnAudioFocusChangeListener(focusListener)
                        .build()
                }
                audioManager.requestAudioFocus(focusReq!!)
            } else {
                audioManager.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
            }
            if (!noisyRegistered) {
                app.registerReceiver(noisyReceiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
                noisyRegistered = true
            }
        } catch (e: Throwable) {
            Dbg.w("VlcPlayer.focus", e)
        }
    }

    @Suppress("DEPRECATION")
    private fun abandonFocus() {
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                focusReq?.let { audioManager.abandonAudioFocusRequest(it) }
            } else {
                audioManager.abandonAudioFocus(focusListener)
            }
            if (noisyRegistered) {
                app.unregisterReceiver(noisyReceiver)
                noisyRegistered = false
            }
        } catch (e: Throwable) {
            Dbg.w("VlcPlayer.abandonFocus", e)
        }
    }

    private fun acquireWake() {
        try {
            if (wakeLock == null) {
                val pm = app.getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "hmplayer:vlc")
                wakeLock?.setReferenceCounted(false)
            }
            if (wakeLock?.isHeld != true) wakeLock?.acquire(6 * 60 * 60 * 1000L)
        } catch (e: Throwable) {
            Dbg.w("VlcPlayer.wake", e)
        }
    }

    private fun releaseWake() {
        try { if (wakeLock?.isHeld == true) wakeLock?.release() } catch (_: Throwable) {}
    }

    // ExoPlayer-এ ফেরার সময় পুরো VLC প্লেয়ার ছেড়ে দেওয়া (LibVLC নিজে থেকে যায়)
    fun releaseEngine() {
        if (released) return
        released = true
        main.removeCallbacksAndMessages(null)
        val p = mp
        mp = null
        surface = null
        abandonFocus()
        releaseWake()
        closePfd()
        // release ধীর হতে পারে, তাই UI থ্রেডের বাইরে
        Thread {
            try {
                p?.setEventListener(null)
                try { p?.getVLCVout()?.let { if (it.areViewsAttached()) it.detachViews() } } catch (_: Throwable) {}
                p?.stop()
                p?.release()
            } catch (e: Throwable) {
                Dbg.w("VlcPlayer.release", e)
            }
        }.start()
    }

    companion object {
        private val COMMANDS: Player.Commands = Player.Commands.Builder().addAll(
            Player.COMMAND_PLAY_PAUSE,
            Player.COMMAND_PREPARE,
            Player.COMMAND_STOP,
            Player.COMMAND_SET_SPEED_AND_PITCH,
            Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_DEFAULT_POSITION,
            Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_PREVIOUS,
            Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_NEXT,
            Player.COMMAND_SEEK_TO_MEDIA_ITEM,
            Player.COMMAND_SEEK_BACK,
            Player.COMMAND_SEEK_FORWARD,
            Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
            Player.COMMAND_GET_TIMELINE,
            Player.COMMAND_GET_METADATA,
            Player.COMMAND_SET_MEDIA_ITEM,
            Player.COMMAND_CHANGE_MEDIA_ITEMS,
            Player.COMMAND_GET_AUDIO_ATTRIBUTES,
            Player.COMMAND_GET_VOLUME,
            Player.COMMAND_SET_VOLUME,
            Player.COMMAND_SET_VIDEO_SURFACE,
            Player.COMMAND_GET_TRACKS,
            Player.COMMAND_SET_TRACK_SELECTION_PARAMETERS,
            Player.COMMAND_SET_REPEAT_MODE,
            Player.COMMAND_SET_SHUFFLE_MODE,
            Player.COMMAND_RELEASE
        ).build()
    }
}
