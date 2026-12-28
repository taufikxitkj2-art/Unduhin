package com.jax.unduhin

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.IOException
import java.util.UUID

object MediaExporter {
    private const val ALBUM_DIR = "Unduhin"

    fun export(context: Context, source: File, task: DownloadTask, mime: String): HistoryEntry {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            exportScoped(context, source, task, mime)
        } else {
            exportLegacy(context, source, task, mime)
        }
    }

    private fun exportScoped(
        context: Context,
        source: File,
        task: DownloadTask,
        mime: String
    ): HistoryEntry {
        val audio = task.format.isAudio
        val resolver = context.contentResolver
        val collection = if (audio) {
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        } else {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        }
        val relativePath = if (audio) {
            "${Environment.DIRECTORY_MUSIC}/$ALBUM_DIR"
        } else {
            "${Environment.DIRECTORY_MOVIES}/$ALBUM_DIR"
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, source.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
            if (audio) put(MediaStore.Audio.Media.IS_MUSIC, 1)
        }
        val uri = resolver.insert(collection, values)
            ?: throw IOException("Gagal membuat berkas di penyimpanan")
        try {
            resolver.openOutputStream(uri)?.use { output ->
                source.inputStream().use { input ->
                    input.copyTo(output, COPY_BUFFER_SIZE)
                }
            } ?: throw IOException("Gagal membuka berkas tujuan")
            val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            resolver.update(uri, done, null, null)
            return HistoryEntry(
                id = UUID.randomUUID().toString(),
                title = source.nameWithoutExtension,
                sourceUrl = task.url,
                uri = uri.toString(),
                isContentUri = true,
                mime = mime,
                sizeBytes = source.length(),
                createdAt = System.currentTimeMillis(),
                kind = if (audio) "audio" else "video"
            )
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
    }

    @Suppress("DEPRECATION")
    private fun exportLegacy(
        context: Context,
        source: File,
        task: DownloadTask,
        mime: String
    ): HistoryEntry {
        val base = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val directory = File(base, ALBUM_DIR)
        if (!directory.exists() && !directory.mkdirs()) {
            throw IOException("Gagal membuat folder unduhan")
        }
        val destination = uniqueFile(directory, source.name)
        try {
            source.inputStream().use { input ->
                destination.outputStream().use { output ->
                    input.copyTo(output, COPY_BUFFER_SIZE)
                }
            }
        } catch (e: Exception) {
            destination.delete()
            throw e
        }
        MediaScannerConnection.scanFile(
            context,
            arrayOf(destination.absolutePath),
            arrayOf(mime),
            null
        )
        return HistoryEntry(
            id = UUID.randomUUID().toString(),
            title = destination.nameWithoutExtension,
            sourceUrl = task.url,
            uri = destination.absolutePath,
            isContentUri = false,
            mime = mime,
            sizeBytes = destination.length(),
            createdAt = System.currentTimeMillis(),
            kind = if (task.format.isAudio) "audio" else "video"
        )
    }

    private fun uniqueFile(directory: File, name: String): File {
        var candidate = File(directory, name)
        if (!candidate.exists()) return candidate
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val extension = if (dot > 0) name.substring(dot) else ""
        for (index in 1..999) {
            candidate = File(directory, "$stem ($index)$extension")
            if (!candidate.exists()) return candidate
        }
        throw IOException("Terlalu banyak berkas dengan nama yang sama")
    }

    private const val COPY_BUFFER_SIZE = 128 * 1024

    fun delete(context: Context, entry: HistoryEntry): Boolean {
        return runCatching {
            if (entry.isContentUri) {
                val uri = Uri.parse(entry.uri)
                context.contentResolver.delete(uri, null, null) > 0
            } else {
                val file = File(entry.uri)
                !file.exists() || file.delete()
            }
        }.getOrDefault(false)
    }
}
