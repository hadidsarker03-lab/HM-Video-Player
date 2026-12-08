package com.hm.hmplayer.extras

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.provider.OpenableColumns
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.metadata.MetadataOutput
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.video.VideoRendererEventListener
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorsFactory

/** এই এক্সটেনশনের ফাইল ExoPlayer পারে না, তাই FFmpeg ডেমাক্সার নেবে */
private val EXTRA_EXT = setOf("wmv", "asf", "wma", "rm", "rmvb", "ra", "mxf", "ape", "tta", "wv")

@UnstableApi
object HMEngine {
    /** সাধারণ ExoPlayer রেন্ডারার (কনফিগার করার জন্য) */
    fun renderers(context: Context): DefaultRenderersFactory =
        DefaultRenderersFactory(context.applicationContext)

    /** DefaultRenderersFactory-র সাথে FFmpeg ভিডিও রেন্ডারার জোড়ে (MediaCodec আগে, FFmpeg শেষে) */
    fun wrap(base: DefaultRenderersFactory): RenderersFactory = HMRenderersFactory(base)

    /** সাধারণ ফাইল আগের মতো; WMV/RM/MXF/APE... FFmpeg ডেমাক্সারে */
    fun extractors(context: Context): ExtractorsFactory = HMExtractorsFactory(context.applicationContext)
}

@UnstableApi
internal class HMRenderersFactory(private val base: DefaultRenderersFactory) : RenderersFactory {
    override fun createRenderers(
        eventHandler: Handler,
        videoRendererEventListener: VideoRendererEventListener,
        audioRendererEventListener: AudioRendererEventListener,
        textRendererOutput: TextOutput,
        metadataRendererOutput: MetadataOutput,
    ): Array<Renderer> {
        val list = base.createRenderers(
            eventHandler, videoRendererEventListener, audioRendererEventListener,
            textRendererOutput, metadataRendererOutput,
        ).toMutableList()
        if (HMVideoNative.AVAILABLE) {
            // সবার আগে: WMV/VC-1/RealVideo-তে ফোনের MediaCodec-এর বদলে FFmpeg নেবে (অন্য ফরম্যাট আগের মতোই)
            list.add(0, HMVideoRenderer(5000L, eventHandler, videoRendererEventListener, 50))
        }
        return list.toTypedArray()
    }
}

@UnstableApi
internal class HMExtractorsFactory(private val ctx: Context) : ExtractorsFactory {
    private val base = DefaultExtractorsFactory()

    override fun createExtractors(): Array<Extractor> = base.createExtractors()

    override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> {
        if (HMDemuxer.available && (uri.scheme == "file" || uri.scheme == "content") && extOf(uri) in EXTRA_EXT)
            return arrayOf(HMFfmpegExtractor(ctx, uri))
        return base.createExtractors(uri, responseHeaders)
    }

    private fun extOf(uri: Uri): String {
        var name = uri.lastPathSegment ?: ""
        if (uri.scheme == "content" && !name.contains('.')) {
            try {
                ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) name = it.getString(0) ?: name
                }
            } catch (_: Exception) {}
        }
        return name.substringAfterLast('.', "").lowercase()
    }
}
