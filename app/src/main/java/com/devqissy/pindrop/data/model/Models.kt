package com.devqissy.pindrop.data.model

import android.net.Uri
import androidx.compose.ui.graphics.Color
import com.devqissy.pindrop.data.local.DownloadState

enum class DownloadStatus { PENDING, DOWNLOADING, COMPLETED, FAILED, PAUSED, CANCELLED, QUEUED, CONNECTING }

data class DownloadTask(
    val id: String,
    val url: String,
    var fileName: String = "",
    var progress: Float = 0f,
    var status: DownloadStatus = DownloadStatus.PENDING,
    var totalFiles: Int = 1,
    var completedFiles: Int = 0,
    var currentMessage: String = "",
    var downloadedBytes: Long = 0,
    var totalBytes: Long = 0,
    var errorMessage: String = "",
    var mediaStoreUri: String = "",
    var isVideo: Boolean = false,
    var pinUrl: String = "",
    var fileIndex: Int = 0
) {
    fun copyWith(
        fileName: String = this.fileName,
        progress: Float = this.progress,
        status: DownloadStatus = this.status,
        totalFiles: Int = this.totalFiles,
        completedFiles: Int = this.completedFiles,
        currentMessage: String = this.currentMessage,
        downloadedBytes: Long = this.downloadedBytes,
        totalBytes: Long = this.totalBytes,
        errorMessage: String = this.errorMessage,
        mediaStoreUri: String = this.mediaStoreUri,
        isVideo: Boolean = this.isVideo,
        pinUrl: String = this.pinUrl,
        fileIndex: Int = this.fileIndex
    ): DownloadTask = DownloadTask(
        id = this.id,
        url = this.url,
        fileName = fileName,
        progress = progress,
        status = status,
        totalFiles = totalFiles,
        completedFiles = completedFiles,
        currentMessage = currentMessage,
        downloadedBytes = downloadedBytes,
        totalBytes = totalBytes,
        errorMessage = errorMessage,
        mediaStoreUri = mediaStoreUri,
        isVideo = isVideo,
        pinUrl = pinUrl,
        fileIndex = fileIndex
    )
}

data class MediaItem(
    val uri: Uri,
    val name: String,
    val dateAdded: Long = 0,
    val isVideo: Boolean = false
)

data class FloatingOrb(
    val radius: Float,
    val color: Color,
    val centerXFraction: Float,
    val centerYFraction: Float,
    val xAmplitude: Float,
    val yAmplitude: Float,
    val xFrequency: Float,
    val yFrequency: Float
)

data class DownloadHistoryItem(
    val id: String,
    val url: String,
    val status: DownloadStatus,
    val message: String,
    val totalFiles: Int,
    val completedFiles: Int,
    val timestamp: Long = System.currentTimeMillis()
)

internal fun DownloadState.toDownloadStatus(): DownloadStatus = when (this) {
    DownloadState.PENDING -> DownloadStatus.PENDING
    DownloadState.QUEUED -> DownloadStatus.QUEUED
    DownloadState.CONNECTING -> DownloadStatus.CONNECTING
    DownloadState.DOWNLOADING -> DownloadStatus.DOWNLOADING
    DownloadState.PAUSED -> DownloadStatus.PAUSED
    DownloadState.COMPLETED -> DownloadStatus.COMPLETED
    DownloadState.FAILED -> DownloadStatus.FAILED
    DownloadState.CANCELLED -> DownloadStatus.CANCELLED
}