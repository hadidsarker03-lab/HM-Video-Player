package com.hm.hmplayer.extras;

import android.view.Surface;
import java.nio.ByteBuffer;

/** FFmpeg ভিডিও ডিকোডারের JNI ব্রিজ (hm_video.c) */
public final class HMVideoNative {
    /** নেটিভ লাইব্রেরি লোড হয়েছে কিনা (32-বিট ফোনে false) */
    public static final boolean AVAILABLE;
    static {
        boolean ok;
        try { System.loadLibrary("hmdemux"); ok = true; } catch (Throwable t) { ok = false; }
        AVAILABLE = ok;
    }

    private HMVideoNative() {}

    /** যে ভিডিও MIME ফোনের MediaCodec পারে না, তাই FFmpeg ডিকোড করবে */
    public static boolean isFfmpegVideoMime(String mime) {
        return "video/x-ms-wmv".equals(mime) || "video/wvc1".equals(mime) || "video/x-pn-realvideo".equals(mime);
    }

    static native long nCreate(String codecName, byte[] extra, int width, int height);
    static native int nDecode(long h, ByteBuffer data, int size, long timeUs);
    static native int nFrameWidth(long h);
    static native int nFrameHeight(long h);
    static native long nFrameTimeUs(long h);
    static native void nDropFrame(long h);
    static native boolean nGetFrame(long h, ByteBuffer y, ByteBuffer u, ByteBuffer v, int yStride, int uvStride);
    static native void nFlush(long h);
    static native void nRelease(long h);
    static native int nRender(Surface surface, ByteBuffer y, ByteBuffer u, ByteBuffer v,
                              int width, int height, int yStride, int uvStride);
}
