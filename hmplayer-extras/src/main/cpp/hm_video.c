#include <jni.h>
#include <string.h>
#include <stdlib.h>
#include <android/native_window.h>
#include <android/native_window_jni.h>
#include <libavcodec/avcodec.h>

typedef struct {
    AVCodecContext *ctx;
    AVPacket *pkt;
    AVFrame *frame;
    int64_t last_us;
} V;

#define VN(n) Java_com_hm_hmplayer_extras_HMVideoNative_##n
#define VH(h) ((V *)(intptr_t)(h))
#define IMAGE_FORMAT_YV12 0x32315659

JNIEXPORT jlong JNICALL VN(nCreate)(JNIEnv *e, jclass c, jstring name, jbyteArray extra, jint w, jint h) {
    const char *n = (*e)->GetStringUTFChars(e, name, 0);
    const AVCodec *codec = avcodec_find_decoder_by_name(n);
    (*e)->ReleaseStringUTFChars(e, name, n);
    if (!codec) return 0;
    V *v = calloc(1, sizeof(V));
    v->ctx = avcodec_alloc_context3(codec);
    v->ctx->width = w;
    v->ctx->height = h;
    v->ctx->pkt_timebase = (AVRational){1, 1000000};
    v->ctx->thread_count = 2;
    v->ctx->thread_type = FF_THREAD_SLICE;
    if (extra) {
        jsize len = (*e)->GetArrayLength(e, extra);
        if (len > 0) {
            v->ctx->extradata = av_mallocz(len + AV_INPUT_BUFFER_PADDING_SIZE);
            (*e)->GetByteArrayRegion(e, extra, 0, len, (jbyte *)v->ctx->extradata);
            v->ctx->extradata_size = len;
        }
    }
    if (avcodec_open2(v->ctx, codec, NULL) < 0) {
        avcodec_free_context(&v->ctx);
        free(v);
        return 0;
    }
    v->pkt = av_packet_alloc();
    v->frame = av_frame_alloc();
    return (jlong)(intptr_t)v;
}

// 1 = ফ্রেম তৈরি, 0 = এখনো আউটপুট নেই, -1 = ত্রুটি
JNIEXPORT jint JNICALL VN(nDecode)(JNIEnv *e, jclass c, jlong hh, jobject buf, jint size, jlong timeUs) {
    V *v = VH(hh);
    if (size <= 0) return 0;
    for (int attempt = 0; attempt < 2; attempt++) {
        if (av_new_packet(v->pkt, size) < 0) return -1;
        memcpy(v->pkt->data, (*e)->GetDirectBufferAddress(e, buf), size);
        v->pkt->pts = timeUs;
        v->pkt->dts = timeUs;
        int r = avcodec_send_packet(v->ctx, v->pkt);
        av_packet_unref(v->pkt);
        if (r == AVERROR(EAGAIN)) {            // ডিকোডার ভরা: আগের ফ্রেম ফেলে আবার চেষ্টা
            avcodec_receive_frame(v->ctx, v->frame);
            av_frame_unref(v->frame);
            continue;
        }
        if (r == AVERROR_INVALIDDATA) return 0; // নষ্ট ফ্রেম বাদ
        if (r < 0) return -1;
        break;
    }
    if (avcodec_receive_frame(v->ctx, v->frame) < 0) return 0;
    if (v->frame->format != AV_PIX_FMT_YUV420P && v->frame->format != AV_PIX_FMT_YUVJ420P) {
        av_frame_unref(v->frame);
        return -1;
    }
    v->last_us = v->frame->pts != AV_NOPTS_VALUE ? v->frame->pts : timeUs;
    return 1;
}

JNIEXPORT jint JNICALL VN(nFrameWidth)(JNIEnv *e, jclass c, jlong h) { return VH(h)->frame->width; }
JNIEXPORT jint JNICALL VN(nFrameHeight)(JNIEnv *e, jclass c, jlong h) { return VH(h)->frame->height; }
JNIEXPORT jlong JNICALL VN(nFrameTimeUs)(JNIEnv *e, jclass c, jlong h) { return VH(h)->last_us; }

JNIEXPORT void JNICALL VN(nDropFrame)(JNIEnv *e, jclass c, jlong h) { av_frame_unref(VH(h)->frame); }

// ফ্রেম কপি করে ছাড়ে (Y, U, V আলাদা বাফারে, দেওয়া স্ট্রাইডসহ)
JNIEXPORT jboolean JNICALL VN(nGetFrame)(JNIEnv *e, jclass c, jlong h, jobject yb, jobject ub, jobject vb, jint ys, jint uvs) {
    AVFrame *f = VH(h)->frame;
    uint8_t *dy = (*e)->GetDirectBufferAddress(e, yb);
    uint8_t *du = (*e)->GetDirectBufferAddress(e, ub);
    uint8_t *dv = (*e)->GetDirectBufferAddress(e, vb);
    if (!dy || !du || !dv) { av_frame_unref(f); return JNI_FALSE; }
    int w = f->width, hh = f->height, cw = (w + 1) / 2, ch = (hh + 1) / 2;
    for (int r = 0; r < hh; r++) memcpy(dy + (size_t)r * ys, f->data[0] + (size_t)r * f->linesize[0], w);
    for (int r = 0; r < ch; r++) {
        memcpy(du + (size_t)r * uvs, f->data[1] + (size_t)r * f->linesize[1], cw);
        memcpy(dv + (size_t)r * uvs, f->data[2] + (size_t)r * f->linesize[2], cw);
    }
    av_frame_unref(f);
    return JNI_TRUE;
}

JNIEXPORT void JNICALL VN(nFlush)(JNIEnv *e, jclass c, jlong h) {
    avcodec_flush_buffers(VH(h)->ctx);
}

JNIEXPORT void JNICALL VN(nRelease)(JNIEnv *e, jclass c, jlong h) {
    V *v = VH(h);
    av_frame_free(&v->frame);
    av_packet_free(&v->pkt);
    avcodec_free_context(&v->ctx);
    free(v);
}

// YV12 হিসেবে Surface-এ আঁকে (Y, তারপর V, তারপর U)
JNIEXPORT jint JNICALL VN(nRender)(JNIEnv *e, jclass c, jobject surface, jobject yb, jobject ub, jobject vb,
                                   jint w, jint h, jint ys, jint uvs) {
    ANativeWindow *win = ANativeWindow_fromSurface(e, surface);
    if (!win) return -1;
    if (ANativeWindow_setBuffersGeometry(win, w, h, IMAGE_FORMAT_YV12) != 0) {
        ANativeWindow_release(win);
        return -1;
    }
    ANativeWindow_Buffer buf;
    if (ANativeWindow_lock(win, &buf, NULL) != 0) {
        ANativeWindow_release(win);
        return -1;
    }
    const uint8_t *sy = (*e)->GetDirectBufferAddress(e, yb);
    const uint8_t *su = (*e)->GetDirectBufferAddress(e, ub);
    const uint8_t *sv = (*e)->GetDirectBufferAddress(e, vb);
    uint8_t *dst = (uint8_t *)buf.bits;
    int ds = buf.stride, dsuv = ((ds / 2) + 15) & ~15;
    int cw = (w + 1) / 2, ch = (h + 1) / 2;
    int cy = w < ds ? w : ds;
    for (int r = 0; r < h; r++) memcpy(dst + (size_t)r * ds, sy + (size_t)r * ys, cy);
    uint8_t *dv = dst + (size_t)ds * h;
    uint8_t *du = dv + (size_t)dsuv * ch;
    int ccw = cw < dsuv ? cw : dsuv;
    for (int r = 0; r < ch; r++) {
        memcpy(dv + (size_t)r * dsuv, sv + (size_t)r * uvs, ccw);
        memcpy(du + (size_t)r * dsuv, su + (size_t)r * uvs, ccw);
    }
    ANativeWindow_unlockAndPost(win);
    ANativeWindow_release(win);
    return 0;
}
