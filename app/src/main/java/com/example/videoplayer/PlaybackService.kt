package com.example.videoplayer

import android.app.PendingIntent
import android.content.Intent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.AuxEffectInfo
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import android.os.Handler
import android.os.Looper
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

// ব্যাকগ্রাউন্ড প্লেব্যাক সার্ভিস: প্লেয়ার এখানে থাকে, তাই অ্যাপ মিনিমাইজ বা স্ক্রিন বন্ধ হলেও চলতে থাকে।
// নোটিফিকেশনে Play/Pause, Previous, Next নিজে থেকে আসে।
@androidx.annotation.OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        // HW: শুধু হার্ডওয়্যার ডিকোডার; HW+: হার্ডওয়্যার আগে, না পারলে সফটওয়্যারে ফলব্যাক
        val appCtx = applicationContext
        val selector = MediaCodecSelector { mime, secure, tunneling ->
            val all: List<MediaCodecInfo> = MediaCodecUtil.getDecoderInfos(mime, secure, tunneling)
            if (!mime.startsWith("video/")) {
                all
            } else {
                val hw = all.filter { it.hardwareAccelerated && !it.softwareOnly }
                val sw = all.filter { !(it.hardwareAccelerated && !it.softwareOnly) }
                if (AppSettings.hwMode(appCtx) == AppSettings.HW_PLUS || hw.isEmpty()) hw + sw else hw
            }
        }
        val renderers = com.hm.hmplayer.extras.HMEngine.renderers(this)
            .setMediaCodecSelector(selector)
            .setEnableDecoderFallback(true)
        // লোকাল ফাইলের জন্য: দ্রুত শুরু, আর পেছনের ২০ সেকেন্ড মেমরিতে রাখা (পেছনে সিক করলে আবার লোড হয় না)
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 50_000, 300, 1_000)
            .setBackBuffer(20_000, true)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()
        val player = ExoPlayer.Builder(this, com.hm.hmplayer.extras.HMEngine.wrap(renderers))
            .setLoadControl(loadControl)
            .setMediaSourceFactory(DefaultMediaSourceFactory(VaultDataSourceFactory(this), com.hm.hmplayer.extras.HMEngine.extractors(this)))
            .setAudioAttributes(AudioAttributes.DEFAULT, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        current = player
        exo = player
        instance = this
        // VLC ইঞ্জিন আগে থেকে তৈরি করে রাখা, যাতে দরকারে বদলাতে দেরি না হয়
        VlcEngine.warm(applicationContext)
        // ExoPlayer এই ধরনের এরর দিলে নিজে থেকে VLC ইঞ্জিনে বদলে যায় (UI একই থাকে)
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                if (error.errorCode in FALLBACK_ERRORS) uiHandler.post { switchToVlc() }
            }
        })
        AudioFx.auxHook = { id -> player.setAuxEffectInfo(AuxEffectInfo(id, 1f)) }
        // ইকুয়ালাইজার/অডিও ইফেক্ট অডিও সেশনের সাথে যুক্ত হয়
        player.addListener(object : Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                AudioFx.attach(applicationContext, audioSessionId)
            }
        })
        AudioFx.attach(applicationContext, player.audioSessionId)

        // নোটিফিকেশনে চাপলে চলমান প্লেয়ার আবার খোলে
        val intent = Intent(this, PlayerActivity::class.java).apply {
            putExtra(PlayerActivity.EXTRA_RESUME, true)
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val pending = PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        mediaSession = MediaSession.Builder(this, player)
            .setSessionActivity(pending)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    // অ্যাপ রিসেন্ট থেকে সরালে, কিছু না চললে সার্ভিস বন্ধ হয়
    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            player?.pause()
            stopSelf()
        }
    }

    override fun onDestroy() {
        SleepTimer.cancel()
        AudioFx.release()
        current = null
        instance = null
        vlc?.releaseEngine()
        vlc = null
        usingVlc = false
        mediaSession?.run {
            exo?.release()
            release()
        }
        exo = null
        mediaSession = null
        super.onDestroy()
    }

    companion object {
        // একই প্রসেস থেকে (স্লিপ টাইমার) চলমান প্লেয়ারে পৌঁছানোর জন্য
        @Volatile
        var current: Player? = null

        private var exo: ExoPlayer? = null
        private var vlc: VlcPlayer? = null

        // এখন VLC ইঞ্জিনে চলছে কি না
        @Volatile
        var usingVlc = false
            private set

        // সর্বশেষ বদলানোর সময়, যাতে ExoPlayer-এর পুরনো এরর UI-তে মেসেজ হয়ে না দেখায়
        @Volatile
        var lastSwitchAt = 0L
            private set

        // ইঞ্জিন বদলালে PlayerActivity ভিডিও ভিউ নতুন ইঞ্জিনে জুড়ে দেয়
        @Volatile
        var engineListener: (() -> Unit)? = null

        // ExoPlayer যে এরর পেলে VLC-তে যাওয়া হয়
        val FALLBACK_ERRORS: Set<Int> = setOf(
            androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            androidx.media3.common.PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            androidx.media3.common.PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
            androidx.media3.common.PlaybackException.ERROR_CODE_DECODING_FAILED,
            androidx.media3.common.PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
            androidx.media3.common.PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            androidx.media3.common.PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
            androidx.media3.common.PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED
        )

        // ExoPlayer থেকে VLC-তে বদলানো: প্লেলিস্ট, জায়গা, স্পিড, ভলিউম, ট্র্যাক বাছাই সব সাথে যায়
        fun switchToVlc(): Boolean {
            if (usingVlc) return true
            val s = instance ?: return false
            val session = s.mediaSession ?: return false
            val e = exo ?: return false
            if (e.mediaItemCount == 0) return false
            val items = (0 until e.mediaItemCount).map { e.getMediaItemAt(it) }
            val idx = e.currentMediaItemIndex.coerceIn(0, items.size - 1)
            val raw = items[idx].localConfiguration?.uri?.toString() ?: return false
            if (!VlcEngine.canPlay(raw)) return false
            val lib = VlcEngine.get(s.applicationContext) ?: return false
            return try {
                val v = VlcPlayer(s.applicationContext, lib)
                v.mirrorFrom(
                    items, idx, e.currentPosition, e.playWhenReady,
                    e.playbackParameters.speed, e.volume, e.repeatMode, e.shuffleModeEnabled,
                    e.trackSelectionParameters, pausedAtEnd
                )
                // ExoPlayer ভিডিওর পর্দা ছেড়ে দেয়, নইলে VLC সেই পর্দায় আঁকতে পারে না
                try { e.clearVideoSurface() } catch (t: Exception) { Dbg.w("PlaybackService.clearSurface", t) }
                session.setPlayer(v)
                current = v
                vlc = v
                usingVlc = true
                lastSwitchAt = android.os.SystemClock.uptimeMillis()
                try { e.stop() } catch (t: Exception) { Dbg.w("PlaybackService.stopExo", t) }
                v.prepare()
                engineListener?.invoke()
                true
            } catch (t: Throwable) {
                Dbg.w("PlaybackService.switchToVlc", t)
                false
            }
        }

        // নতুন ফাইল/তালিকা খোলার আগে আবার ExoPlayer (হার্ডওয়্যার ডিকোডিং) ব্যবহার
        fun useExo() {
            if (!usingVlc) return
            val s = instance ?: return
            val session = s.mediaSession ?: return
            val e = exo ?: return
            val v = vlc
            try {
                session.setPlayer(e)
                current = e
                usingVlc = false
                vlc = null
                lastSwitchAt = android.os.SystemClock.uptimeMillis()
                v?.releaseEngine()
                AudioFx.attach(s.applicationContext, e.audioSessionId)
                setPauseAtEnd(pausedAtEnd)
                engineListener?.invoke()
            } catch (t: Throwable) {
                Dbg.w("PlaybackService.useExo", t)
            }
        }

        private var pausedAtEnd = false

        // ভিডিওর শেষে থামা: দুই ইঞ্জিনেই একই আচরণ
        fun setPauseAtEnd(on: Boolean) {
            pausedAtEnd = on
            try { exo?.pauseAtEndOfMediaItems = on } catch (t: Exception) { Dbg.w("PlaybackService.pauseAtEnd", t) }
            vlc?.pauseAtEnd = on
        }

        // ভিডিও ভিউয়ের সাইজ জানানো (VLC-র আউটপুট উইন্ডোর মাপ লাগে)
        fun setVideoWindowSize(w: Int, h: Int) {
            vlc?.setWindowSize(w, h)
        }

        @Volatile
        private var instance: PlaybackService? = null

        // ভিডিও ট্র্যাক চালু/বন্ধ সরাসরি প্লেয়ারে (কন্ট্রোলার ছাড়ার সাথে কমান্ড হারানোর ঝুঁকি নেই)
        fun setVideoEnabled(enabled: Boolean) {
            val p = current ?: return
            try {
                p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, !enabled).build()
            } catch (e: Exception) { Dbg.w("PlaybackService.setVideoEnabled", e) }
        }

        private val uiHandler = Handler(Looper.getMainLooper())
        private val videoOffRun = Runnable { setVideoEnabled(false) }

        // ব্যাকগ্রাউন্ডে গেলে ভিডিও ট্র্যাক সঙ্গে সঙ্গে না বন্ধ করে একটু পরে বন্ধ করা:
        // অল্প সময়ে ফিরে এলে ভিডিও আবার লোড/বাফার হয় না
        fun scheduleVideoOff(delayMs: Long) {
            uiHandler.removeCallbacks(videoOffRun)
            if (delayMs <= 0L) setVideoEnabled(false) else uiHandler.postDelayed(videoOffRun, delayMs)
        }

        fun cancelVideoOff() {
            uiHandler.removeCallbacks(videoOffRun)
        }

        // ব্যাকগ্রাউন্ডে যাওয়ার আগে সার্ভিসকে ফোরগ্রাউন্ডে তোলা, যাতে সিস্টেম প্লেব্যাক না মারে
        @Suppress("DEPRECATION")
        fun ensureForeground() {
            try {
                val s = instance ?: return
                val session = s.mediaSession ?: return
                s.onUpdateNotification(session)
            } catch (e: Exception) { Dbg.w("PlaybackService.ensureForeground", e) }
        }
    }
}
