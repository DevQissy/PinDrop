package com.devqissy.pindrop.engine

/**
 * Emitted by [DownloadEngine] on a SharedFlow so the foreground service can
 * drive the notification without polling the database.
 */
sealed interface DownloadEvent {

    data class Queued(val id: String, val url: String) : DownloadEvent

    data class Progress(
        val id: String,
        val url: String,
        val downloadedBytes: Long,
        val totalBytes: Long,
        val progress: Float
    ) : DownloadEvent

    data class Paused(val id: String) : DownloadEvent

    data class Completed(
        val id: String,
        val url: String,
        val fileName: String,
        val mediaStoreUri: String
    ) : DownloadEvent

    data class Failed(val id: String, val errorMessage: String) : DownloadEvent

    data class Cancelled(val id: String) : DownloadEvent
}