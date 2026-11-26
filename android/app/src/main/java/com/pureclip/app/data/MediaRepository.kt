package com.pureclip.app.data

import android.net.Uri
import com.pureclip.app.BuildConfig
import com.pureclip.app.domain.VideoPlatform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class ResolvedMedia(
    val id: String,
    val platform: VideoPlatform,
    val title: String,
    val author: String,
    val qualityLabel: String,
    val fileName: String,
    val downloadUrl: String,
    val expectedBytes: Long
)

sealed interface DownloadProgress {
    data object Resolving : DownloadProgress
    data class Downloading(
        val media: ResolvedMedia,
        val bytesDownloaded: Long,
        val totalBytes: Long
    ) : DownloadProgress

    data class SavingToGallery(val media: ResolvedMedia) : DownloadProgress
    data class Completed(
        val media: ResolvedMedia,
        val savedUri: Uri,
        val savedBytes: Long
    ) : DownloadProgress

    data class Failed(val message: String) : DownloadProgress
}

class MediaRepository(
    private val mediaStoreSaver: MediaStoreSaver,
    private val baseUrl: String = BuildConfig.BACKEND_BASE_URL
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    fun downloadVideo(normalizedUrl: String): Flow<DownloadProgress> = channelFlow {
        send(DownloadProgress.Resolving)

        val media = resolveMedia(normalizedUrl)
        val encodedStreamUrl = URLEncoder.encode(media.downloadUrl, "UTF-8")
        val encodedFileName = URLEncoder.encode(media.fileName, "UTF-8")
        val streamEndpoint = "$baseUrl/api/download?url=$encodedStreamUrl&filename=$encodedFileName"

        val request = Request.Builder()
            .url(streamEndpoint)
            .get()
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Failed to download video stream (HTTP ${response.code}).")
            }

            val body = response.body ?: throw IOException("Video stream returned empty body.")
            val totalBytes = body.contentLength().takeIf { it > 0 } ?: media.expectedBytes
            var finalBytes = 0L

            send(DownloadProgress.Downloading(media, 0L, totalBytes))

            val savedUri = body.byteStream().use { inputStream ->
                mediaStoreSaver.saveVideoStream(
                    inputStream = inputStream,
                    contentLength = totalBytes,
                    fileName = media.fileName,
                    onProgress = { progress ->
                        finalBytes = progress.bytesWritten
                        trySend(
                            DownloadProgress.Downloading(
                                media = media,
                                bytesDownloaded = progress.bytesWritten,
                                totalBytes = progress.totalBytes
                            )
                        )
                    }
                )
            }

            send(DownloadProgress.SavingToGallery(media))
            send(
                DownloadProgress.Completed(
                    media = media,
                    savedUri = savedUri,
                    savedBytes = if (finalBytes > 0) finalBytes else totalBytes
                )
            )
        }
    }.buffer(Channel.CONFLATED).flowOn(Dispatchers.IO)

    private fun resolveMedia(normalizedUrl: String): ResolvedMedia {
        val payload = JSONObject().apply {
            put("url", normalizedUrl)
        }.toString()

        val request = Request.Builder()
            .url("$baseUrl/api/resolve")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        client.newCall(request).execute().use { response ->
            val rawBody = response.body?.string().orEmpty()
            val json = try {
                JSONObject(rawBody)
            } catch (_: Exception) {
                throw IOException("Server returned an unexpected response.")
            }

            if (!response.isSuccessful) {
                val errorMessage = json.optString("error")
                    .ifBlank { "Could not resolve this video link." }
                throw IOException(errorMessage)
            }

            val platformStr = json.optString("platform", "tiktok").lowercase()
            val platform = if (platformStr == "instagram") {
                VideoPlatform.INSTAGRAM
            } else {
                VideoPlatform.TIKTOK
            }

            val downloadUrl = json.optString("downloadUrl")
            if (downloadUrl.isBlank()) {
                throw IOException("No watermark-free video stream found for this post.")
            }

            return ResolvedMedia(
                id = json.optString("id", System.currentTimeMillis().toString()),
                platform = platform,
                title = json.optString("title", "Video"),
                author = json.optString("author", "@creator"),
                qualityLabel = json.optString("qualityLabel", "1080p Full HD"),
                fileName = json.optString("fileName", "pureclip_${System.currentTimeMillis()}.mp4"),
                downloadUrl = downloadUrl,
                expectedBytes = json.optLong("sizeBytes", -1L)
            )
        }
    }
}
