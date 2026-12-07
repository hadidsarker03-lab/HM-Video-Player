#include <jni.h>
#include <string.h>
#include <stdlib.h>
#include <libavformat/avformat.h>
#include <libavcodec/avcodec.h>
#include <libavutil/samplefmt.h>

typedef struct {
    AVFormatContext *fmt;
    AVPacket *pkt;
    AVFrame *frame;
    AVCodecContext **dec;   // স্ট্রিম অনুযায়ী অডিও ডিকোডার (না থাকলে NULL)
} Ctx;

#define FN(n) Java_com_hm_hmplayer_extras_HMDemuxer_##n
#define CTX(h) ((Ctx *)(intptr_t)(h))

JNIEXPORT jlong JNICALL FN(nOpen)(JNIEnv *e, jclass c, jstring path) {
    Ctx *x = calloc(1, sizeof(Ctx));
    const char *p = (*e)->GetStringUTFChars(e, path, 0);
    int r = avformat_open_input(&x->fmt, p, NULL, NULL);
    (*e)->ReleaseStringUTFChars(e, path, p);
    if (r < 0 || avformat_find_stream_info(x->fmt, NULL) < 0) {
        if (x->fmt) avformat_close_input(&x->fmt);
        free(x);
        return 0;
    }
    x->pkt = av_packet_alloc();
    x->frame = av_frame_alloc();
    x->dec = calloc(x->fmt->nb_streams, sizeof(AVCodecContext *));
    return (jlong)(intptr_t)x;
}

JNIEXPORT jint JNICALL FN(nStreamCount)(JNIEnv *e, jclass c, jlong h) { return CTX(h)->fmt->nb_streams; }
JNIEXPORT jlong JNICALL FN(nDurationUs)(JNIEnv *e, jclass c, jlong h) {
    int64_t d = CTX(h)->fmt->duration;
    return d == AV_NOPTS_VALUE ? -1 : d;
}

// [type(0=audio,1=video,2=other), width, height, sampleRate, channels, bitRate]
JNIEXPORT jlongArray JNICALL FN(nStreamInfo)(JNIEnv *e, jclass c, jlong h, jint i) {
    AVCodecParameters *cp = CTX(h)->fmt->streams[i]->codecpar;
    jlong v[6] = {
        cp->codec_type == AVMEDIA_TYPE_AUDIO ? 0 : cp->codec_type == AVMEDIA_TYPE_VIDEO ? 1 : 2,
        cp->width, cp->height, cp->sample_rate, cp->ch_layout.nb_channels, cp->bit_rate };
    jlongArray a = (*e)->NewLongArray(e, 6);
    (*e)->SetLongArrayRegion(e, a, 0, 6, v);
    return a;
}

JNIEXPORT jstring JNICALL FN(nCodecName)(JNIEnv *e, jclass c, jlong h, jint i) {
    return (*e)->NewStringUTF(e, avcodec_get_name(CTX(h)->fmt->streams[i]->codecpar->codec_id));
}

JNIEXPORT jbyteArray JNICALL FN(nExtraData)(JNIEnv *e, jclass c, jlong h, jint i) {
    AVCodecParameters *cp = CTX(h)->fmt->streams[i]->codecpar;
    jbyteArray a = (*e)->NewByteArray(e, cp->extradata_size);
    if (cp->extradata_size > 0)
        (*e)->SetByteArrayRegion(e, a, 0, cp->extradata_size, (jbyte *)cp->extradata);
    return a;
}

// অডিও স্ট্রিমের জন্য FFmpeg ডিকোডার খোলে; তখন nRead 16-বিট PCM দেয়
JNIEXPORT jboolean JNICALL FN(nOpenDecoder)(JNIEnv *e, jclass c, jlong h, jint i) {
    Ctx *x = CTX(h);
    AVCodecParameters *cp = x->fmt->streams[i]->codecpar;
    const AVCodec *codec = avcodec_find_decoder(cp->codec_id);
    if (!codec) return JNI_FALSE;
    AVCodecContext *d = avcodec_alloc_context3(codec);
    if (!d) return JNI_FALSE;
    if (avcodec_parameters_to_context(d, cp) < 0 || avcodec_open2(d, codec, NULL) < 0) {
        avcodec_free_context(&d);
        return JNI_FALSE;
    }
    x->dec[i] = d;
    return JNI_TRUE;
}

// [sampleRate, channels] (ডিকোডারের আউটপুট)
JNIEXPORT jlongArray JNICALL FN(nDecoderInfo)(JNIEnv *e, jclass c, jlong h, jint i) {
    AVCodecContext *d = CTX(h)->dec[i];
    jlong v[2] = { d ? d->sample_rate : 0, d ? d->ch_layout.nb_channels : 0 };
    jlongArray a = (*e)->NewLongArray(e, 2);
    (*e)->SetLongArrayRegion(e, a, 0, 2, v);
    return a;
}

static int16_t clip16(double v) {
    v *= 32768.0;
    if (v > 32767.0) return 32767;
    if (v < -32768.0) return -32768;
    return (int16_t)v;
}

static int16_t sample_s16(const AVFrame *f, int n, int ch, int channels) {
    enum AVSampleFormat fmt = (enum AVSampleFormat)f->format;
    int planar = av_sample_fmt_is_planar(fmt);
    const uint8_t *p = planar ? f->extended_data[ch] : f->extended_data[0];
    size_t idx = planar ? (size_t)n : (size_t)n * channels + ch;
    switch (av_get_packed_sample_fmt(fmt)) {
        case AV_SAMPLE_FMT_U8:  return (int16_t)((((const uint8_t *)p)[idx] - 128) << 8);
        case AV_SAMPLE_FMT_S16: return ((const int16_t *)p)[idx];
        case AV_SAMPLE_FMT_S32: return (int16_t)(((const int32_t *)p)[idx] >> 16);
        case AV_SAMPLE_FMT_FLT: return clip16(((const float *)p)[idx]);
        case AV_SAMPLE_FMT_DBL: return clip16(((const double *)p)[idx]);
        default: return 0;
    }
}

// ফেরত: [streamIndex, ptsUs, isKeyframe, size] অথবা null (ফাইল শেষ).
// ডিকোডার থাকলে size = PCM বাইট (0 হতে পারে). size > capacity হলে ডেটা কপি হয় না
JNIEXPORT jlongArray JNICALL FN(nRead)(JNIEnv *e, jclass c, jlong h, jobject buf) {
    Ctx *x = CTX(h);
    av_packet_unref(x->pkt);
    if (av_read_frame(x->fmt, x->pkt) < 0) return NULL;
    int si = x->pkt->stream_index;
    AVStream *st = x->fmt->streams[si];
    int64_t pts = x->pkt->pts != AV_NOPTS_VALUE ? x->pkt->pts : x->pkt->dts;
    int64_t us = pts == AV_NOPTS_VALUE ? 0 : av_rescale_q(pts, st->time_base, (AVRational){1, 1000000});
    jlong cap = (*e)->GetDirectBufferCapacity(e, buf);
    uint8_t *dst = (*e)->GetDirectBufferAddress(e, buf);
    jlong size = x->pkt->size, key = (x->pkt->flags & AV_PKT_FLAG_KEY) ? 1 : 0;
    AVCodecContext *d = x->dec[si];
    if (d) {
        size = 0; key = 1;
        if (avcodec_send_packet(d, x->pkt) >= 0) {
            while (avcodec_receive_frame(d, x->frame) >= 0) {
                int ch = x->frame->ch_layout.nb_channels, n = x->frame->nb_samples;
                jlong need = (jlong)n * ch * 2;
                if (size + need <= cap) {
                    int16_t *o = (int16_t *)(dst + size);
                    for (int i = 0; i < n; i++)
                        for (int k = 0; k < ch; k++)
                            *o++ = sample_s16(x->frame, i, k, ch);
                    size += need;
                }
                av_frame_unref(x->frame);
            }
        }
    } else if (size <= cap) {
        memcpy(dst, x->pkt->data, size);
    }
    jlong v[4] = { si, us, key, size };
    jlongArray a = (*e)->NewLongArray(e, 4);
    (*e)->SetLongArrayRegion(e, a, 0, 4, v);
    return a;
}

JNIEXPORT void JNICALL FN(nSeek)(JNIEnv *e, jclass c, jlong h, jlong us) {
    Ctx *x = CTX(h);
    av_seek_frame(x->fmt, -1, us, AVSEEK_FLAG_BACKWARD);
    for (unsigned i = 0; i < x->fmt->nb_streams; i++)
        if (x->dec[i]) avcodec_flush_buffers(x->dec[i]);
}

JNIEXPORT void JNICALL FN(nClose)(JNIEnv *e, jclass c, jlong h) {
    Ctx *x = CTX(h);
    for (unsigned i = 0; i < x->fmt->nb_streams; i++)
        if (x->dec[i]) avcodec_free_context(&x->dec[i]);
    free(x->dec);
    if (x->frame) av_frame_free(&x->frame);
    if (x->pkt) av_packet_free(&x->pkt);
    if (x->fmt) avformat_close_input(&x->fmt);
    free(x);
}
