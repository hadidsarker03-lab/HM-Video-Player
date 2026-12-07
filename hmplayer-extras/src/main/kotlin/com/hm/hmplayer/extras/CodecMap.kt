package com.hm.hmplayer.extras

/**
 * ভিডিও: FFmpeg কোডেক নাম -> MIME।
 *  - x-ms-wmv / wvc1 / x-pn-realvideo : ফোন পারে না, FFmpeg রেন্ডারার ডিকোড করে (HMVideoRenderer)
 *  - বাকিগুলো (h264, mpeg4...) ফোনের MediaCodec ডিকোড করে
 * অডিও: aac/mp3 সরাসরি ফোনকে দেওয়া হয়; বাকি সব FFmpeg ডিকোড করে PCM বানিয়ে দেয়।
 */
internal object CodecMap {
    val video = mapOf(
        "wmv1" to "video/x-ms-wmv", "wmv2" to "video/x-ms-wmv", "wmv3" to "video/x-ms-wmv",
        "vc1" to "video/wvc1",
        "rv10" to "video/x-pn-realvideo", "rv20" to "video/x-pn-realvideo",
        "rv30" to "video/x-pn-realvideo", "rv40" to "video/x-pn-realvideo",
        "mpeg4" to "video/mp4v-es", "h264" to "video/avc", "hevc" to "video/hevc",
        "mpeg2video" to "video/mpeg2", "mpeg1video" to "video/mpeg",
    )
    val audioPassthrough = mapOf(
        "aac" to "audio/mp4a-latm", "mp3" to "audio/mpeg",
    )
}
