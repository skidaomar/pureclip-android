package com.pureclip.app.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream

data class SaveProgress(
    val bytesWritten: Long,
    val totalBytes: Long
)

class MediaStoreSaver(private val context: Context) {

    /**
     * Streams an MP4 InputStream directly into the device Gallery (Movies/PureClip)
     * using Scoped Storage on Android 10+ with IS_PENDING atomic visibility.
     */
    fun saveVideoStream(
        inputStream: InputStream,
        contentLength: Long,
        fileName: String,
        onProgress: (SaveProgress) -> Unit
    ): Uri {
        val safeName = fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val resolver = context.contentResolver

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, safeName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/PureClip")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }

            val collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val uri = resolver.insert(collection, values)
                ?: throw IllegalStateException("Could not create MediaStore entry for video.")

            try {
                resolver.openOutputStream(uri)?.use { out ->
                    copyWithProgress(inputStream, out, contentLength, onProgress)
                } ?: throw IllegalStateException("Could not open output stream for Gallery.")

                values.clear()
                values.put(MediaStore.Video.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                uri
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
        } else {
            @Suppress("DEPRECATION")
            val moviesDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
                "PureClip"
            ).apply { mkdirs() }

            val targetFile = File(moviesDir, safeName)
            FileOutputStream(targetFile).use { out ->
                copyWithProgress(inputStream, out, contentLength, onProgress)
            }

            val values = ContentValues().apply {
                put(MediaStore.Video.Media.TITLE, safeName)
                put(MediaStore.Video.Media.DISPLAY_NAME, safeName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                @Suppress("DEPRECATION")
                put(MediaStore.Video.Media.DATA, targetFile.absolutePath)
            }
            resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: Uri.fromFile(targetFile)
        }
    }

    private fun copyWithProgress(
        input: InputStream,
        output: java.io.OutputStream,
        totalBytes: Long,
        onProgress: (SaveProgress) -> Unit
    ) {
        val buffer = ByteArray(16 * 1024)
        var bytesCopied = 0L
        var lastEmitTime = 0L

        while (true) {
            val read = input.read(buffer)
            if (read == -1) break
            output.write(buffer, 0, read)
            bytesCopied += read

            val now = System.currentTimeMillis()
            if (now - lastEmitTime >= 60 || (totalBytes > 0 && bytesCopied >= totalBytes)) {
                lastEmitTime = now
                onProgress(SaveProgress(bytesCopied, totalBytes))
            }
        }
        output.flush()
    }
}
