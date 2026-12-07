#include <jni.h>
#include <string.h>
#include <stdlib.h>
#include <libavformat/avformat.h>

typedef struct { AVFormatContext *fmt; AVPacket *pkt; } Ctx;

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

// ফেরত: [streamIndex, ptsUs, isKeyframe, size] অথবা null (ফাইল শেষ); size > capacity হলে ডেটা কপি হয় না
JNIEXPORT jlongArray JNICALL FN(nRead)(JNIEnv *e, jclass c, jlong h, jobject buf) {
    Ctx *x = CTX(h);
    av_packet_unref(x->pkt);
    if (av_read_frame(x->fmt, x->pkt) < 0) return NULL;
    AVStream *st = x->fmt->streams[x->pkt->stream_index];
    int64_t pts = x->pkt->pts != AV_NOPTS_VALUE ? x->pkt->pts : x->pkt->dts;
    int64_t us = pts == AV_NOPTS_VALUE ? 0 : av_rescale_q(pts, st->time_base, (AVRational){1, 1000000});
    jlong cap = (*e)->GetDirectBufferCapacity(e, buf);
    if (x->pkt->size <= cap) memcpy((*e)->GetDirectBufferAddress(e, buf), x->pkt->data, x->pkt->size);
    jlong v[4] = { x->pkt->stream_index, us, (x->pkt->flags & AV_PKT_FLAG_KEY) ? 1 : 0, x->pkt->size };
    jlongArray a = (*e)->NewLongArray(e, 4);
    (*e)->SetLongArrayRegion(e, a, 0, 4, v);
    return a;
}

JNIEXPORT void JNICALL FN(nSeek)(JNIEnv *e, jclass c, jlong h, jlong us) {
    av_seek_frame(CTX(h)->fmt, -1, us, AVSEEK_FLAG_BACKWARD);
}

JNIEXPORT void JNICALL FN(nClose)(JNIEnv *e, jclass c, jlong h) {
    Ctx *x = CTX(h);
    if (x->pkt) av_packet_free(&x->pkt);
    if (x->fmt) avformat_close_input(&x->fmt);
    free(x);
}
