package com.hm.hmplayer.extras

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.*
import java.nio.ByteBuffer

/**
 * FFmpeg ডেমাক্সার দিয়ে ফাইল পড়ে ExoPlayer-কে ডেটা দেয়।
 * ভিডিও: সংকুচিত প্যাকেট (ডিকোড করে HMVideoRenderer বা MediaCodec)।
 * অডিও: aac/mp3 ছাড়া সবকিছু FFmpeg এখানেই PCM-এ ডিকোড করে।
 * file:// এবং content:// দুটোই চলে।
 */
@UnstableApi
internal class HMFfmpegExtractor(private val ctx: Context, private val uri: Uri) : Extractor {

    private var handle = 0L
    private var pfd: ParcelFileDescriptor? = null
    private val tracks = HashMap<Int, TrackOutput>()
    private val buf: ByteBuffer = ByteBuffer.allocateDirect(8 * 1024 * 1024)

    override fun sniff(input: ExtractorInput) = true // ফ্যাক্টরি আগেই এক্সটেনশন দেখে নিয়েছে

    private fun openNative(): Long {
        val path = if (uri.scheme == "content") {
            pfd = ctx.contentResolver.openFileDescriptor(uri, "r") ?: return 0
            "/proc/self/fd/${pfd!!.fd}"
        } else uri.path ?: return 0
        return HMDemuxer.nOpen(path)
    }

    override fun init(output: ExtractorOutput) {
        handle = try { openNative() } catch (e: Exception) { 0 }
        if (handle == 0L) { output.endTracks(); output.seekMap(SeekMap.Unseekable(C.TIME_UNSET)); return }
        for (i in 0 until HMDemuxer.nStreamCount(handle)) {
            val info = HMDemuxer.nStreamInfo(handle, i)
            val name = HMDemuxer.nCodecName(handle, i)
            val extra = HMDemuxer.nExtraData(handle, i)
            val b = Format.Builder()
            val type: Int
            when (info[0].toInt()) {
                0 -> {
                    type = C.TRACK_TYPE_AUDIO
                    val pass = CodecMap.audioPassthrough[name]
                    if (pass != null) {
                        b.setSampleMimeType(pass).setSampleRate(info[3].toInt()).setChannelCount(info[4].toInt())
                        if (extra.isNotEmpty()) b.setInitializationData(listOf(extra))
                    } else {
                        // FFmpeg ডিকোড করে 16-বিট PCM দেবে
                        if (!HMDemuxer.nOpenDecoder(handle, i)) continue
                        val di = HMDemuxer.nDecoderInfo(handle, i)
                        if (di[0] <= 0 || di[1] <= 0) continue
                        b.setSampleMimeType(MimeTypes.AUDIO_RAW).setPcmEncoding(C.ENCODING_PCM_16BIT)
                            .setSampleRate(di[0].toInt()).setChannelCount(di[1].toInt())
                    }
                }
                1 -> {
                    type = C.TRACK_TYPE_VIDEO
                    val mime = CodecMap.video[name] ?: continue
                    b.setSampleMimeType(mime).setWidth(info[1].toInt()).setHeight(info[2].toInt())
                    if (HMVideoNative.isFfmpegVideoMime(mime)) b.setCodecs(name) // FFmpeg ডিকোডারের নাম
                    if (extra.isNotEmpty()) b.setInitializationData(listOf(extra))
                }
                else -> continue
            }
            if (info[5] > 0) b.setAverageBitrate(info[5].toInt())
            tracks[i] = output.track(i, type).also { it.format(b.build()) }
        }
        output.endTracks()
        val dur = HMDemuxer.nDurationUs(handle).let { if (it > 0) it else C.TIME_UNSET }
        output.seekMap(object : SeekMap {
            override fun isSeekable() = dur != C.TIME_UNSET
            override fun getDurationUs() = dur
            override fun getSeekPoints(timeUs: Long) = SeekMap.SeekPoints(SeekPoint(timeUs, 0))
        })
    }

    override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int {
        if (handle == 0L) return Extractor.RESULT_END_OF_INPUT
        buf.clear()
        val r = HMDemuxer.nRead(handle, buf) ?: return Extractor.RESULT_END_OF_INPUT
        val size = r[3].toInt()
        val track = tracks[r[0].toInt()] ?: return Extractor.RESULT_CONTINUE // অচেনা স্ট্রিম বাদ
        if (size <= 0 || size > buf.capacity()) return Extractor.RESULT_CONTINUE
        val bytes = ByteArray(size).also { buf.position(0); buf.get(it) }
        track.sampleData(ParsableByteArray(bytes), size)
        track.sampleMetadata(r[1], if (r[2] == 1L) C.BUFFER_FLAG_KEY_FRAME else 0, size, 0, null)
        return Extractor.RESULT_CONTINUE
    }

    override fun seek(position: Long, timeUs: Long) { if (handle != 0L) HMDemuxer.nSeek(handle, timeUs) }

    override fun release() {
        if (handle != 0L) { HMDemuxer.nClose(handle); handle = 0 }
        try { pfd?.close() } catch (_: Exception) {}
        pfd = null
    }
}
