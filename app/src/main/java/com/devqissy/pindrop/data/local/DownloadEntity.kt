package com.devqissy.pindrop.data.local

import kotlinx.serialization.Serializable

@Serializable
enum class DownloadState {
    PENDING,
    QUEUED,
    CONNECTING,
    DOWNLOADING,
    PAUSED,
    COMPLETED,
    FAILED,
    CANCELLED;

    val isTerminal: Boolean
        get() = this == COMPLETED || this == FAILED || this == CANCELLED

    val isRunning: Boolean
        get() = this == CONNECTING || this == DOWNLOADING
}

/**
 * Single source of truth for one download task: the engine owns it, the UI
 * only observes it.
 */
@Serializable
data class DownloadEntity(
    val id: String,
    val url: String,
    val fileName: String = "",
    val mimeType: String = "",
    val totalBytes: Long = -1,
    val downloadedBytes: Long = 0,
    val state: DownloadState = DownloadState.PENDING,
    val errorMessage: String = "",
    val retryCount: Int = 0,
    val maxRetries: Int = 3,
    val priority: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val completedAt: Long = 0,
    val mediaStoreUri: String = "",
    val isVideo: Boolean = false,
    val pinUrl: String = "",
    val totalFiles: Int = 1,
    val fileIndex: Int = 0
) {
    val progress: Float
        get() = when {
            totalBytes > 0 -> (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            state == DownloadState.COMPLETED -> 1f
            else -> 0f
        }

    val isActive: Boolean
        get() = state == DownloadState.QUEUED || state == DownloadState.CONNECTING ||
                state == DownloadState.DOWNLOADING

    val isTerminal: Boolean get() = state.isTerminal

    fun copyWith(
        fileName: String = this.fileName,
        mimeType: String = this.mimeType,
        totalBytes: Long = this.totalBytes,
        downloadedBytes: Long = this.downloadedBytes,
        state: DownloadState = this.state,
        errorMessage: String = this.errorMessage,
        retryCount: Int = this.retryCount,
        priority: Int = this.priority,
        updatedAt: Long = System.currentTimeMillis(),
        completedAt: Long = this.completedAt,
        mediaStoreUri: String = this.mediaStoreUri,
        isVideo: Boolean = this.isVideo,
        pinUrl: String = this.pinUrl,
        totalFiles: Int = this.totalFiles,
        fileIndex: Int = this.fileIndex
    ): DownloadEntity = copy(
        fileName = fileName,
        mimeType = mimeType,
        totalBytes = totalBytes,
        downloadedBytes = downloadedBytes,
        state = state,
        errorMessage = errorMessage,
        retryCount = retryCount,
        priority = priority,
        updatedAt = updatedAt,
        completedAt = completedAt,
        mediaStoreUri = mediaStoreUri,
        isVideo = isVideo,
        pinUrl = pinUrl,
        totalFiles = totalFiles,
        fileIndex = fileIndex
    )
}