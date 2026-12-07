package com.hm.hmplayer.extras;

import android.os.Handler;
import android.view.Surface;
import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.decoder.CryptoConfig;
import androidx.media3.decoder.Decoder;
import androidx.media3.decoder.DecoderException;
import androidx.media3.decoder.DecoderInputBuffer;
import androidx.media3.decoder.VideoDecoderOutputBuffer;
import androidx.media3.exoplayer.RendererCapabilities;
import androidx.media3.exoplayer.video.DecoderVideoRenderer;
import androidx.media3.exoplayer.video.VideoRendererEventListener;
import java.nio.ByteBuffer;

/** ExoPlayer-এর ভিডিও রেন্ডারার: ফোন যে ভিডিও পারে না (WMV, VC-1, RealVideo) সেটা FFmpeg-এ চালায় */
@UnstableApi
public final class HMVideoRenderer extends DecoderVideoRenderer {

    private HMVideoDecoder decoder;

    public HMVideoRenderer(long allowedJoiningTimeMs, @Nullable Handler eventHandler,
                           @Nullable VideoRendererEventListener eventListener, int maxDroppedFramesToNotify) {
        super(allowedJoiningTimeMs, eventHandler, eventListener, maxDroppedFramesToNotify);
    }

    @Override public String getName() { return "HMFfmpegVideoRenderer"; }

    @Override
    public int supportsFormat(Format format) {
        if (!HMVideoNative.AVAILABLE || format.codecs == null
                || !HMVideoNative.isFfmpegVideoMime(format.sampleMimeType)) {
            return RendererCapabilities.create(C.FORMAT_UNSUPPORTED_TYPE);
        }
        return RendererCapabilities.create(C.FORMAT_HANDLED);
    }

    @Override
    protected Decoder<DecoderInputBuffer, ? extends VideoDecoderOutputBuffer, ? extends DecoderException> createDecoder(
            Format format, @Nullable CryptoConfig cryptoConfig) throws DecoderException {
        decoder = new HMVideoDecoder(format);
        return decoder;
    }

    @Override
    protected void renderOutputBufferToSurface(VideoDecoderOutputBuffer outputBuffer, Surface surface)
            throws DecoderException {
        ByteBuffer[] p = outputBuffer.yuvPlanes;
        int[] s = outputBuffer.yuvStrides;
        if (p == null || s == null) throw new HMVideoDecoder.HMDecoderException("No frame data");
        int r = HMVideoNative.nRender(surface, p[0], p[1], p[2], outputBuffer.width, outputBuffer.height, s[0], s[1]);
        if (r < 0) throw new HMVideoDecoder.HMDecoderException("Surface render failed");
    }

    @Override
    protected void setDecoderOutputMode(int outputMode) {
        if (decoder != null) decoder.setOutputMode(outputMode);
    }
}
