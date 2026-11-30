package com.devqissy.pindrop.ui.viewmodel

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavHostController
import com.devqissy.pindrop.R
import com.devqissy.pindrop.data.local.DownloadEntity
import com.devqissy.pindrop.data.local.DownloadState
import com.devqissy.pindrop.data.local.DownloadStore
import com.devqissy.pindrop.data.local.HistoryStore
import com.devqissy.pindrop.data.model.DownloadHistoryItem
import com.devqissy.pindrop.data.model.DownloadStatus
import com.devqissy.pindrop.data.model.DownloadTask
import com.devqissy.pindrop.data.model.toDownloadStatus
import com.devqissy.pindrop.engine.DownloadEngine
import com.devqissy.pindrop.engine.DownloadEvent
import com.devqissy.pindrop.services.DownloadService
import com.devqissy.pindrop.utils.RatingManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Thin layer between the UI and [DownloadEngine].
 *
 * UI state is derived from the store, never from callbacks: a download that
 * finishes while the screen is closed still shows up correctly when it
 * reopens, and the list cannot drift out of sync with the real state.
 */
class DownloadViewModel(application: Application) : AndroidViewModel(application) {

    private val context: Context = application.applicationContext
    private val store = DownloadStore.get(context)
    private val engine = DownloadEngine.get(context)
    private val ratingManager = RatingManager(context)

    // Failures that never reached the engine (e.g. no connectivity).
    private val transientFailures = MutableStateFlow<List<DownloadTask>>(emptyList())

    val downloads: StateFlow<List<DownloadTask>> =
        combine(store.items, transientFailures) { rows, transient ->
            val active = rows
                .asSequence()
                .filter { it.state != DownloadState.COMPLETED && it.state != DownloadState.CANCELLED }
                .sortedBy { it.createdAt }
                .map { it.toTask() }
                .toList()
            transient + active
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList()
        )

    val history: StateFlow<List<DownloadHistoryItem>> = HistoryStore.items

    init {
        HistoryStore.init(context)

        // The engine owns history; the "rate the app" counter is a UI concern,
        // so completion events are observed here instead.
        viewModelScope.launch {
            engine.events.collect { event ->
                if (event is DownloadEvent.Completed) ratingManager.recordSuccessfulDownload()
            }
        }

        viewModelScope.launch {
            store.ensureLoaded()
            val hasInterrupted = store.items.value.any {
                it.state == DownloadState.QUEUED ||
                        it.state == DownloadState.CONNECTING ||
                        it.state == DownloadState.DOWNLOADING
            }
            if (hasInterrupted) DownloadService.start(context)
        }
    }

    fun addDownload(pinUrl: String, @Suppress("UNUSED_PARAMETER") navController: NavHostController) {
        val trimmed = pinUrl.trim()
        if (trimmed.isEmpty()) return

        if (!isNetworkAvailable()) {
            reportTransientFailure(trimmed, getString(R.string.vm_no_internet))
            return
        }

        val entity = DownloadEntity(
            id = UUID.randomUUID().toString(),
            url = trimmed,
            pinUrl = trimmed,
            state = DownloadState.QUEUED
        )

        DownloadService.start(context)
        engine.enqueue(entity)
    }

    fun cancelDownload(taskId: String) {
        engine.cancel(taskId)
    }

    fun pauseDownload(taskId: String) {
        engine.pause(taskId)
    }

    fun resumeDownload(taskId: String) {
        engine.resume(taskId)
    }

    fun retryDownload(taskId: String) {
        engine.retry(taskId)
    }

    fun clearHistory() {
        HistoryStore.clear(context)
    }

    fun markUserRated() {
        ratingManager.markUserRated()
    }

    fun markRatingDialogDismissed() {
        ratingManager.markDialogDismissed()
    }

    fun shouldShowRatingDialog(): Boolean = ratingManager.shouldShowRatingDialog()

    private fun reportTransientFailure(url: String, message: String) {
        val task = DownloadTask(
            id = UUID.randomUUID().toString(),
            url = url,
            status = DownloadStatus.FAILED,
            currentMessage = message,
            totalFiles = 1,
            completedFiles = 0,
            progress = 0f,
            pinUrl = url
        )

        transientFailures.update { listOf(task) + it }

        // Show the failure briefly in the list, then move it to history so the
        // transient list doesn't grow while the user watches.
        viewModelScope.launch {
            delay(3_000)
            transientFailures.update { list -> list.filterNot { it.id == task.id } }
            HistoryStore.record(
                context,
                DownloadHistoryItem(
                    id = task.id,
                    url = url,
                    status = DownloadStatus.FAILED,
                    message = message,
                    totalFiles = 1,
                    completedFiles = 0,
                    timestamp = System.currentTimeMillis()
                )
            )
        }
    }

    private fun DownloadEntity.toTask(): DownloadTask = DownloadTask(
        id = id,
        url = pinUrl.ifBlank { url },
        fileName = fileName,
        progress = progress,
        status = state.toDownloadStatus(),
        totalFiles = totalFiles,
        completedFiles = fileIndex,
        currentMessage = statusMessage(),
        downloadedBytes = downloadedBytes,
        totalBytes = totalBytes,
        errorMessage = errorMessage,
        mediaStoreUri = mediaStoreUri,
        isVideo = isVideo,
        pinUrl = pinUrl,
        fileIndex = fileIndex
    )

    private fun DownloadEntity.statusMessage(): String = when (state) {
        DownloadState.PENDING -> getString(R.string.vm_pending)
        DownloadState.QUEUED -> getString(R.string.vm_queued)
        DownloadState.CONNECTING -> getString(R.string.vm_connecting)
        DownloadState.DOWNLOADING -> getString(
            R.string.vm_downloading,
            downloadedBytes.formatBytes(),
            totalBytes.formatBytes()
        )
        DownloadState.PAUSED -> getString(R.string.vm_paused)
        DownloadState.COMPLETED -> getString(R.string.vm_completed)
        DownloadState.FAILED -> errorMessage.ifBlank { getString(R.string.download_failed) }
        DownloadState.CANCELLED -> getString(R.string.vm_cancelled)
    }

    private fun getString(resId: Int): String = context.getString(resId)

    private fun getString(resId: Int, vararg args: Any): String = context.getString(resId, *args)

    private fun isNetworkAvailable(): Boolean {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return true

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val network = manager.activeNetwork ?: return false
            val capabilities = manager.getNetworkCapabilities(network) ?: return false
            return capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
                    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        }

        @Suppress("DEPRECATION")
        val info = manager.activeNetworkInfo
        return info != null && info.isConnected
    }
}

private fun Long.formatBytes(): String = when {
    this < 0 -> "?"
    this < 1024 -> "${this}B"
    this < 1024 * 1024 -> String.format("%.1f KB", this / 1024.0)
    this < 1024 * 1024 * 1024 -> String.format("%.1f MB", this / (1024.0 * 1024))
    else -> String.format("%.1f GB", this / (1024.0 * 1024 * 1024))
}