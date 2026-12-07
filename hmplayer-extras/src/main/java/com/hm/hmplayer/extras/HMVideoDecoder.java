package com.hm.hmplayer.extras;

import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.decoder.DecoderException;
import androidx.media3.decoder.DecoderInputBuffer;
import androidx.media3.decoder.DecoderOutputBuffer;
import androidx.media3.decoder.SimpleDecoder;
import androidx.media3.decoder.VideoDecoderOutputBuffer;
import java.nio.ByteBuffer;

/** FFmpeg দিয়ে WMV / VC-1 / RealVideo ডিকোড করে YUV420 ফ্রেম বানায় */
@UnstableApi
public final class HMVideoDecoder
        extends SimpleDecoder<DecoderInputBuffer, VideoDecoderOutputBuffer, HMVideoDecoder.HMDecoderException> {

    public static final class HMDecoderException extends DecoderException {
        public HMDecoderException(String message) { super(message); }
        public HMDecoderException(String message, Throwable cause) { super(message, cause); }
    }

    private final long handle;
    private volatile int outputMode = C.VIDEO_OUTPUT_MODE_NONE;

    public HMVideoDecoder(Format format) throws HMDecoderException {
        super(new DecoderInputBuffer[4], new VideoDecoderOutputBuffer[4]);
        byte[] extra = format.initializationData.isEmpty() ? null : format.initializationData.get(0);
        long h = HMVideoNative.nCreate(format.codecs, extra, format.width, format.height);
        if (h == 0) {
            release();
            throw new HMDecoderException("FFmpeg decoder open failed: " + format.codecs);
        }
        handle = h;
        setInitialInputBufferSize(1024 * 1024);
    }

    @Override public String getName() { return "HMFfmpegVideoDecoder"; }

    void setOutputMode(int mode) { outputMode = mode; }

    @Override
    protected DecoderInputBuffer createInputBuffer() {
        return new DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_DIRECT);
    }

    @Override
    protected VideoDecoderOutputBuffer createOutputBuffer() {
        return new VideoDecoderOutputBuffer(this::releaseOutputBuffer);
    }

    @Override
    protected HMDecoderException createUnexpectedDecodeException(Throwable error) {
        return new HMDecoderException("Unexpected decode error", error);
    }

    @Nullable
    @Override
    protected HMDecoderException decode(DecoderInputBuffer inputBuffer, VideoDecoderOutputBuffer outputBuffer, boolean reset) {
        if (reset) HMVideoNative.nFlush(handle);
        ByteBuffer data = inputBuffer.data;
        if (data == null) { markSkipped(outputBuffer); return null; }
        int r = HMVideoNative.nDecode(handle, data, data.limit(), inputBuffer.timeUs);
        if (r < 0) return new HMDecoderException("FFmpeg decode failed");
        if (r == 0) { markSkipped(outputBuffer); return null; }

        int w = HMVideoNative.nFrameWidth(handle);
        int h = HMVideoNative.nFrameHeight(handle);
        long timeUs = HMVideoNative.nFrameTimeUs(handle);
        int uvStride = (w + 1) / 2;
        outputBuffer.init(timeUs, outputMode, null);
        if (!outputBuffer.initForYuvFrame(w, h, w, uvStride, 0)) {
            HMVideoNative.nDropFrame(handle);
            return new HMDecoderException("Output buffer init failed");
        }
        ByteBuffer[] p = outputBuffer.yuvPlanes;
        if (p == null || !HMVideoNative.nGetFrame(handle, p[0], p[1], p[2], w, uvStride)) {
            return new HMDecoderException("Frame copy failed");
        }
        return null;
    }

    /** আউটপুট নেই (ডিকোডারের দেরি): এই বাফার দেখানো হবে না */
    private static void markSkipped(DecoderOutputBuffer out) {
        try {
            out.getClass().getField("shouldBeSkipped").setBoolean(out, true);
        } catch (Throwable t) {
            out.addFlag(0x80000000); // পুরনো Media3-এর DECODE_ONLY পতাকা
        }
    }

    @Override
    public void release() {
        super.release();
        if (handle != 0) HMVideoNative.nRelease(handle);
    }
}
