package com.hm.hmplayer.extras

/**
 * FFmpeg কোডেক নাম -> Media3 MIME টাইপ।
 * এই টেবিল দিয়েই ঠিক হয় কোন ডিকোডার (MediaCodec/FFmpeg) ট্র্যাকটা নেবে।
 * কোনো কোডেক না চললে এখানকার MIME nextlib-এর সাপোর্টেড তালিকার সাথে মিলিয়ে নিন।
 */
internal object CodecMap {
    val audio = mapOf(
        "wmav1" to "audio/x-ms-wma", "wmav2" to "audio/x-ms-wma",
        "wmapro" to "audio/x-ms-wma", "wmalossless" to "audio/x-ms-wma",
        "ape" to "audio/x-ape", "tta" to "audio/x-tta", "wavpack" to "audio/x-wavpack",
        "cook" to "audio/x-realaudio", "ac3" to "audio/ac3", "eac3" to "audio/eac3",
        "dts" to "audio/vnd.dts", "truehd" to "audio/true-hd",
        "aac" to "audio/mp4a-latm", "mp3" to "audio/mpeg", "flac" to "audio/flac",
        "pcm_s16le" to "audio/raw", "pcm_s24le" to "audio/raw",
    )
    val video = mapOf(
        "wmv1" to "video/x-ms-wmv", "wmv2" to "video/x-ms-wmv", "wmv3" to "video/x-ms-wmv",
        "vc1" to "video/wvc1", "rv10" to "video/x-pn-realvideo", "rv20" to "video/x-pn-realvideo",
        "rv30" to "video/x-pn-realvideo", "rv40" to "video/x-pn-realvideo",
        "mpeg4" to "video/mp4v-es", "h264" to "video/avc", "hevc" to "video/hevc",
        "mpeg2video" to "video/mpeg2", "mpeg1video" to "video/mpeg",
    )
}
