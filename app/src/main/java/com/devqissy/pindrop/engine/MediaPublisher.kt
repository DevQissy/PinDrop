package com.devqissy.pindrop.engine

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * Copies a finished temp file into the user's gallery.
 *
 * Writing straight into MediaStore (as the old engine did) made pause/resume
 * impossible — a resumed download restarted at offset 0 of a fresh entry and
 * produced corrupt files — and left orphan "pending" entries on every crash.
 * Temp-file-then-publish avoids both.
 */
object MediaPublisher {

    private const val TAG = "MediaPublisher"
    private const val ALBUM = "PinDrop"
    private const val BUFFER = 64 * 1024

    suspend fun publish(
        context: Context,
        source: File,
        displayName: String,
        mimeType: String,
        isVideo: Boolean
    ): Uri? = withContext(Dispatchers.IO) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                publishToMediaStore(context, source, displayName, mimeType, isVideo)
            } else {
                publishToPublicFolder(context, source, displayName, mimeType, isVideo)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Unable to publish $displayName", t)
            null
        }
    }

    private fun publishToMediaStore(
        context: Context,
        source: File,
        displayName: String,
        mimeType: String,
        isVideo: Boolean
    ): Uri? {
        val resolver = context.contentResolver
        val collection = if (isVideo) {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        } else {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }
        val relativePath = if (isVideo) {
            "${Environment.DIRECTORY_MOVIES}/$ALBUM"
        } else {
            "${Environment.DIRECTORY_PICTURES}/$ALBUM"
        }

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType.ifBlank { if (isVideo) "video/mp4" else "image/jpeg" })
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }

        val uri = resolver.insert(collection, values) ?: return null

        try {
            val output = resolver.openOutputStream(uri) ?: throw IOException("openOutputStream returned null")
            output.use { target ->
                source.inputStream().use { input -> input.copyTo(target, BUFFER) }
                target.flush()
            }
            resolver.update(
                uri,
                ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
                null,
                null
            )
            return uri
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
    }

    // getExternalStoragePublicDirectory is deprecated on API 29+, but this
    // path only runs on older devices.
    @Suppress("DEPRECATION")
    private fun publishToPublicFolder(
        context: Context,
        source: File,
        displayName: String,
        mimeType: String,
        isVideo: Boolean
    ): Uri? {
        val base = Environment.getExternalStoragePublicDirectory(
            if (isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES
        )
        val folder = File(base, ALBUM)
        if (!folder.exists() && !folder.mkdirs()) return null

        val target = uniqueFile(folder, displayName)
        source.inputStream().use { input ->
            target.outputStream().use { output -> input.copyTo(output, BUFFER) }
        }
        MediaScannerConnection.scanFile(
            context,
            arrayOf(target.absolutePath),
            arrayOf(mimeType.ifBlank { if (isVideo) "video/mp4" else "image/jpeg" }),
            null
        )
        return Uri.fromFile(target)
    }

    private fun uniqueFile(folder: File, displayName: String): File {
        val baseName = displayName.substringBeforeLast('.', displayName)
        val extension = displayName.substringAfterLast('.', "")
        var candidate = File(folder, displayName)
        var counter = 1
        while (candidate.exists()) {
            val name = if (extension.isBlank()) "$baseName ($counter)" else "$baseName ($counter).$extension"
            candidate = File(folder, name)
            counter++
        }
        return candidate
    }
}