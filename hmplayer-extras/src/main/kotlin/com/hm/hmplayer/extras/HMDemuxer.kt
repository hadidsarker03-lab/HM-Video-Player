package com.hm.hmplayer.extras

import java.nio.ByteBuffer

/** FFmpeg ডেমাক্সারের JNI ব্রিজ। লাইব্রেরি না থাকলে (32-বিট ফোন) available = false */
internal object HMDemuxer {
    val available: Boolean = try { System.loadLibrary("hmdemux"); true } catch (t: Throwable) { false }

    @JvmStatic external fun nOpen(path: String): Long
    @JvmStatic external fun nStreamCount(h: Long): Int
    @JvmStatic external fun nDurationUs(h: Long): Long
    @JvmStatic external fun nStreamInfo(h: Long, i: Int): LongArray
    @JvmStatic external fun nCodecName(h: Long, i: Int): String
    @JvmStatic external fun nExtraData(h: Long, i: Int): ByteArray
    @JvmStatic external fun nOpenDecoder(h: Long, i: Int): Boolean
    @JvmStatic external fun nDecoderInfo(h: Long, i: Int): LongArray
    @JvmStatic external fun nRead(h: Long, buf: ByteBuffer): LongArray?
    @JvmStatic external fun nSeek(h: Long, us: Long)
    @JvmStatic external fun nClose(h: Long)
}
