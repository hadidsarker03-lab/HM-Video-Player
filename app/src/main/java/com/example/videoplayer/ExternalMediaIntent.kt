package com.example.videoplayer

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.util.Locale

/** Normalizes media intents without converting content:// URIs to filesystem paths. */
internal object ExternalMediaIntent {
    data class Media(val uri: Uri, val mimeType: String, val title: String, val isAudio: Boolean)

    fun resolve(context: Context, intent: Intent?): Media? {
        if (intent == null) return null
        val uri = when (intent.action) {
            Intent.ACTION_SEND -> {
                @Suppress("DEPRECATION")
                (intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM) ?: intent.clipData?.getItemAt(0)?.uri ?: intent.data)
            }
            Intent.ACTION_VIEW, Intent.ACTION_EDIT -> intent.data ?: intent.clipData?.getItemAt(0)?.uri
            else -> null
        } ?: return null

        val name = queryName(context, uri) ?: uri.lastPathSegment?.substringAfterLast('/') ?: ""
        val fromResolver = runCatching { context.contentResolver.getType(uri) }.getOrNull()
        val fromIntent = intent.type?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)
        val extension = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val inferred = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
        val mime = sequenceOf(fromResolver, fromIntent, inferred)
            .filterNotNull().map { it.substringBefore(';').trim().lowercase(Locale.ROOT) }
            .firstOrNull { it.startsWith("video/") || it.startsWith("audio/") }
            ?: return null
        val audio = mime.startsWith("audio/")
        return Media(uri, mime, name.ifBlank { if (audio) "Audio" else "Video" }, audio)
    }

    private fun queryName(context: Context, uri: Uri): String? = try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    } catch (_: Exception) { null }
}
