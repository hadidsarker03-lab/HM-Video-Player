package com.hm.hmplayer.extras

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorsFactory
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.NextRenderersFactory

/** এই এক্সটেনশনের ফাইল ExoPlayer পারে না, তাই FFmpeg ডেমাক্সার নেবে */
private val EXTRA_EXT = setOf("wmv", "asf", "wma", "rm", "rmvb", "ra", "mxf", "ape", "tta", "wv")

@UnstableApi
object HMEngine {
    /** MediaCodec আগে; ফোন না পারলে FFmpeg ডিকোডার */
    fun renderers(context: Context): DefaultRenderersFactory =
        NextRenderersFactory(context.applicationContext)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)

    /** সাধারণ ফাইল আগের মতো; WMV/RM/MXF/APE... FFmpeg ডেমাক্সারে */
    fun extractors(context: Context): ExtractorsFactory = HMExtractorsFactory(context.applicationContext)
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
