package com.devqissy.pindrop.engine

import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.devqissy.pindrop.data.local.DownloadEntity
import com.devqissy.pindrop.data.local.DownloadState
import com.devqissy.pindrop.data.local.DownloadStore
import com.devqissy.pindrop.data.local.HistoryStore
import com.devqissy.pindrop.data.model.DownloadHistoryItem
import com.devqissy.pindrop.data.model.DownloadStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.coroutineContext
import kotlin.math.pow

/**
 * Download engine.
 *
 * Invariants that keep it from crashing:
 *  - one instance per process ([get]), built from the application context;
 *  - all mutable state lives in concurrent collections, never in a plain
 *    MutableList/MutableMap shared between coroutines;
 *  - each download is a coroutine whose cancellation cancels the OkHttp call,
 *    so pause/cancel/stop are immediate and leak-free;
 *  - the stream is written to a private temp file; the gallery entry is
 *    created only after the transfer finishes (safe resume, no orphans);
 *  - no infinite retry loops: a bounded number of attempts with backoff;
 *  - every terminal transition is written from NonCancellable, so a cancelled
 *    scope can never leave a task stuck in DOWNLOADING.
 */
class DownloadEngine private constructor(private val appContext: Context) {

    companion object {
        private const val TAG = "DownloadEngine"

        const val MAX_CONCURRENT_DOWNLOADS = 3

        private const val BUFFER_SIZE = 64 * 1024
        private const val PROGRESS_INTERVAL_MS = 350L
        private const val MAX_ATTEMPTS = 4
        private const val WAKE_LOCK_TIMEOUT_MS = 15 * 60 * 1000L
        private const val WORKER_JOIN_TIMEOUT_MS = 20_000L
        private const val TEMP_FOLDER = "pindrop_partial"
        private const val MAX_FILE_AGE_MS = 7L * 24 * 60 * 60 * 1000

        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) " +
                    "Chrome/122.0.0.0 Mobile Safari/537.36"

        @Volatile
        private var instance: DownloadEngine? = null

        fun get(context: Context): DownloadEngine =
            instance ?: synchronized(this) {
                instance ?: DownloadEngine(context.applicationContext).also { instance = it }
            }

        // Non-suspending access for UI/service when the engine may not exist yet.
        fun peek(): DownloadEngine? = instance
    }

    private val store: DownloadStore = DownloadStore.get(appContext)

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gate = Semaphore(MAX_CONCURRENT_DOWNLOADS)

    private val workers = ConcurrentHashMap<String, Job>()
    private val activeCalls = ConcurrentHashMap<String, okhttp3.Call>()
    private val pauseRequests: MutableSet<String> = Collections.newSetFromMap(ConcurrentHashMap())
    private val cancelRequests: MutableSet<String> = Collections.newSetFromMap(ConcurrentHashMap())
    private val running = AtomicInteger(0)
    private val recovered = AtomicBoolean(false)

    private val _events = MutableSharedFlow<DownloadEvent>(
        replay = 0,
        extraBufferCapacity = 128,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val events: SharedFlow<DownloadEvent> = _events.asSharedFlow()

    private val wakeLock: PowerManager.WakeLock =
        (appContext.getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PinDrop:DownloadEngine")
            .apply { setReferenceCounted(false) }

    private val tempFolder: File by lazy { File(appContext.cacheDir, TEMP_FOLDER).apply { mkdirs() } }

    // Errors that retrying cannot fix (wrong link, HTML page instead of a file...).
    private class PermanentFailure(message: String) : IOException(message)

    fun hasWork(): Boolean = workers.isNotEmpty()

    val activeCount: Int get() = running.get()

    val queuedCount: Int get() = (workers.size - running.get()).coerceAtLeast(0)

    // Safe on every service start: it only runs once per process.
    fun resumeInterruptedWork() {
        if (!recovered.compareAndSet(false, true)) return
        scope.launch {
            try {
                store.ensureLoaded()
                store.deleteByStateOlderThan(
                    DownloadState.FAILED,
                    System.currentTimeMillis() - MAX_FILE_AGE_MS
                )
                val pending = store.getByStates(
                    listOf(DownloadState.QUEUED, DownloadState.CONNECTING, DownloadState.DOWNLOADING)
                )
                pending.forEach { entity ->
                    if (!workers.containsKey(entity.id)) {
                        store.updateProgress(
                            entity.id,
                            DownloadState.QUEUED,
                            entity.downloadedBytes,
                            entity.totalBytes
                        )
                        launchWorker(entity.id)
                    }
                }
            } catch (t: Throwable) {
                Log.e(TAG, "resumeInterruptedWork failed", t)
            }
        }
    }

    fun enqueue(entity: DownloadEntity) {
        if (workers.containsKey(entity.id)) return
        scope.launch {
            try {
                val existing = store.getById(entity.id)
                if (existing?.state == DownloadState.COMPLETED) return@launch

                val ready = if (existing == null) {
                    entity.copy(
                        state = DownloadState.QUEUED,
                        errorMessage = "",
                        updatedAt = System.currentTimeMillis()
                    )
                } else {
                    existing.copy(
                        state = DownloadState.QUEUED,
                        errorMessage = "",
                        retryCount = 0,
                        updatedAt = System.currentTimeMillis()
                    )
                }
                store.upsert(ready)
                launchWorker(ready.id)
                _events.tryEmit(DownloadEvent.Queued(ready.id, ready.url))
            } catch (t: Throwable) {
                Log.e(TAG, "enqueue failed for ${entity.id}", t)
            }
        }
    }

    fun pause(id: String) {
        pauseRequests.add(id)
        activeCalls.remove(id)?.let { runCatching { it.cancel() } }
        val worker = workers[id]
        if (worker != null) {
            worker.cancel()
        } else {
            scope.launch { finishPaused(id) }
        }
    }

    fun resume(id: String) {
        pauseRequests.remove(id)
        cancelRequests.remove(id)
        scope.launch {
            val entity = store.getById(id) ?: return@launch
            if (entity.state == DownloadState.COMPLETED) return@launch
            store.updateProgress(id, DownloadState.QUEUED, entity.downloadedBytes, entity.totalBytes)
            launchWorker(id)
        }
    }

    fun retry(id: String) {
        pauseRequests.remove(id)
        cancelRequests.remove(id)
        scope.launch {
            val entity = store.getById(id) ?: return@launch
            if (entity.state == DownloadState.COMPLETED) return@launch
            store.upsert(
                entity.copy(
                    state = DownloadState.QUEUED,
                    errorMessage = "",
                    retryCount = 0,
                    updatedAt = System.currentTimeMillis()
                )
            )
            launchWorker(id)
        }
    }

    fun cancel(id: String) {
        cancelRequests.add(id)
        pauseRequests.remove(id)
        activeCalls.remove(id)?.let { runCatching { it.cancel() } }
        val worker = workers[id]
        if (worker != null) {
            worker.cancel()
        } else {
            scope.launch { finishCancelled(id) }
        }
    }

    fun cancelAll() {
        workers.keys.forEach { cancel(it) }
    }

    private fun launchWorker(id: String) {
        val previous = workers[id]
        if (previous != null) {
            // A worker for this id is still winding down. Wait for it,
            // otherwise two writers would touch the same temp file.
            scope.launch {
                val finished = withTimeoutOrNull(WORKER_JOIN_TIMEOUT_MS) { previous.join() }
                workers.remove(id, previous)
                if (finished == null) {
                    Log.w(TAG, "previous worker for $id did not stop in time")
                    return@launch
                }
                if (pauseRequests.contains(id) || cancelRequests.contains(id)) return@launch
                launchWorker(id)
            }
            return
        }

        val worker = scope.launch(start = CoroutineStart.LAZY) {
            var enteredTransfer = false
            try {
                gate.withPermit {
                    running.incrementAndGet()
                    acquireWakeLock()
                    enteredTransfer = true
                    try {
                        runDownload(id)
                    } finally {
                        running.decrementAndGet()
                        releaseWakeLockIfIdle()
                    }
                }
            } catch (e: CancellationException) {
                if (!enteredTransfer) {
                    // Cancelled while still waiting for a free slot.
                    finishInterrupted(id)
                }
                throw e
            } catch (t: Throwable) {
                Log.e(TAG, "worker for $id failed unexpectedly", t)
                finishFailed(id, t.message ?: "Unexpected error")
            } finally {
                workers.remove(id)
            }
        }

        if (workers.putIfAbsent(id, worker) != null) {
            worker.cancel()
            return
        }
        worker.start()
    }

    private suspend fun runDownload(id: String) {
        var entity = store.getById(id) ?: return
        if (entity.state == DownloadState.COMPLETED) return

        var attempt = 0
        while (true) {
            coroutineContext.ensureActive()

            try {
                transfer(entity)
                return
            } catch (e: CancellationException) {
                finishInterrupted(id)
                throw e
            } catch (t: Throwable) {
                if (t is PermanentFailure || t is IllegalArgumentException) {
                    finishFailed(id, t.message ?: "Invalid link")
                    return
                }
                attempt++
                if (attempt >= MAX_ATTEMPTS) {
                    finishFailed(id, readableMessage(t))
                    return
                }
                withContext(NonCancellable) {
                    store.updateProgress(
                        id,
                        DownloadState.CONNECTING,
                        entity.downloadedBytes,
                        entity.totalBytes
                    )
                }
                delay(backoff(attempt))
                entity = store.getById(id) ?: return
            }
        }
    }

    private suspend fun transfer(initial: DownloadEntity) {
        val entity = ensureMediaUrl(initial)
        val temp = tempFile(entity.id)

        var resumeFrom = 0L
        if (entity.totalBytes > 0) {
            val onDisk = if (temp.exists()) temp.length() else 0L
            if (onDisk > 0 && onDisk >= entity.totalBytes) {
                publish(entity.copy(downloadedBytes = onDisk), temp)
                return
            }
            resumeFrom = onDisk
        } else if (temp.exists()) {
            // Unknown length: a partial file can't be validated, start clean.
            temp.delete()
        }

        val httpUrl = entity.url.toHttpUrlOrNull()
            ?: throw IllegalArgumentException("Invalid link: ${entity.url}")

        val request = Request.Builder()
            .url(httpUrl)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "*/*")
            .apply {
                // Pinterest's CDN serves the video fine without it, but some
                // edges reject hotlinked media when no referer is present.
                if (httpUrl.host.endsWith("pinimg.com")) {
                    header("Referer", "https://www.pinterest.com/")
                }
            }
            .apply { if (resumeFrom > 0) header("Range", "bytes=$resumeFrom-") }
            .build()

        val call = client.newCall(request)
        activeCalls[entity.id] = call

        try {
            call.execute().use { response ->
                when {
                    response.code == 416 -> {
                        temp.delete()
                        throw IOException("Partial file was not usable, restarting")
                    }

                    !response.isSuccessful -> throw IOException("Server error (HTTP ${response.code})")
                }

                val body = response.body ?: throw IOException("Empty response")

                val contentType = response.header("Content-Type")
                    .orEmpty()
                    .substringBefore(';')
                    .trim()
                    .lowercase()

                if (contentType.startsWith("text/") || contentType.contains("html") || contentType.contains("json")) {
                    throw PermanentFailure("This link is not a direct media file")
                }

                if (response.code == 200 && resumeFrom > 0) {
                    // Server ignored the Range header: restart from scratch.
                    temp.delete()
                    resumeFrom = 0
                }

                var total = if (response.code == 206) {
                    totalFromContentRange(response.header("Content-Range")) ?: entity.totalBytes
                } else {
                    body.contentLength()
                }
                if (total <= 0) total = entity.totalBytes

                val mimeType = when {
                    contentType.isNotBlank() && !contentType.startsWith("application/octet") -> contentType
                    else -> guessMimeType(entity.url)
                }
                val isVideo = mimeType.startsWith("video/") || MediaResolver.looksLikeVideo(entity.url)
                val fileName = entity.fileName.ifBlank { buildFileName(entity.url, mimeType) }

                val current = entity.copy(
                    fileName = fileName,
                    mimeType = mimeType,
                    totalBytes = total,
                    isVideo = isVideo,
                    state = DownloadState.DOWNLOADING,
                    updatedAt = System.currentTimeMillis()
                )
                store.upsert(current)
                _events.tryEmit(
                    DownloadEvent.Progress(
                        current.id, current.url, resumeFrom, total,
                        if (total > 0) resumeFrom.toFloat() / total.toFloat() else 0f
                    )
                )

                val written = writeBody(body.byteStream(), temp, resumeFrom, current)

                if (current.totalBytes > 0 && written < current.totalBytes) {
                    throw IOException("Incomplete transfer ($written/${current.totalBytes})")
                }

                publish(current.copy(downloadedBytes = written), temp)
            }
        } catch (e: IOException) {
            if (!currentCoroutineContext().isActive) throw CancellationException("Download cancelled")
            throw e
        } finally {
            activeCalls.remove(entity.id, call)
        }
    }

    private suspend fun writeBody(
        input: InputStream,
        target: File,
        startOffset: Long,
        entity: DownloadEntity
    ): Long {
        target.parentFile?.mkdirs()

        var written = startOffset
        var lastUpdate = 0L
        FileOutputStream(target, startOffset > 0).use { output ->
            val buffer = ByteArray(BUFFER_SIZE)
            while (true) {
                coroutineContext.ensureActive()
                val read = input.read(buffer)
                if (read == -1) break
                if (read > 0) {
                    output.write(buffer, 0, read)
                    written += read
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastUpdate >= PROGRESS_INTERVAL_MS) {
                        lastUpdate = now
                        persistProgress(entity, written)
                    }
                }
            }
            output.flush()
        }
        persistProgress(entity, written)
        return written
    }

    private suspend fun persistProgress(entity: DownloadEntity, written: Long) {
        val total = if (entity.totalBytes > 0) entity.totalBytes else written
        withContext(NonCancellable) {
            store.updateProgress(entity.id, DownloadState.DOWNLOADING, written, total)
        }
        _events.tryEmit(
            DownloadEvent.Progress(
                entity.id, entity.url, written, total,
                if (total > 0) (written.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
            )
        )
        if (!wakeLock.isHeld) acquireWakeLock()
    }

    private suspend fun publish(entity: DownloadEntity, temp: File): Boolean {
        if (!temp.exists() || temp.length() == 0L) {
            throw IOException("Downloaded file is empty")
        }

        val uri = MediaPublisher.publish(appContext, temp, entity.fileName, entity.mimeType, entity.isVideo)
            ?: throw IOException("Could not save the file to the gallery")

        withContext(NonCancellable) {
            temp.delete()
            store.delete(entity.id)
            HistoryStore.record(
                appContext,
                entity.copyWith(state = DownloadState.COMPLETED).toHistoryItem(DownloadStatus.COMPLETED, "Completed")
            )
            _events.tryEmit(
                DownloadEvent.Completed(entity.id, entity.url, entity.fileName, uri.toString())
            )
        }
        return true
    }

    private suspend fun finishInterrupted(id: String) {
        withContext(NonCancellable) {
            val cancelled = cancelRequests.remove(id)
            val paused = pauseRequests.remove(id)
            when {
                cancelled -> finishCancelled(id)
                paused -> finishPaused(id)
                else -> {
                    // Interrupted by the system: keep the partial file, requeue.
                    val entity = store.getById(id) ?: return@withContext
                    if (!entity.state.isTerminal) {
                        store.updateProgress(
                            id, DownloadState.QUEUED, entity.downloadedBytes, entity.totalBytes
                        )
                    }
                }
            }
        }
    }

    private suspend fun finishPaused(id: String) {
        withContext(NonCancellable) {
            val entity = store.getById(id) ?: return@withContext
            store.updateProgress(id, DownloadState.PAUSED, entity.downloadedBytes, entity.totalBytes)
            _events.tryEmit(DownloadEvent.Paused(id))
        }
    }

    private suspend fun finishCancelled(id: String) {
        withContext(NonCancellable) {
            val entity = store.getById(id)
            tempFile(id).delete()
            if (entity != null) {
                HistoryStore.record(
                    appContext,
                    entity.toHistoryItem(DownloadStatus.CANCELLED, "Cancelled by user")
                )
            }
            store.delete(id)
            _events.tryEmit(DownloadEvent.Cancelled(id))
        }
    }

    private suspend fun finishFailed(id: String, message: String) {
        withContext(NonCancellable) {
            pauseRequests.remove(id)
            cancelRequests.remove(id)
            val entity = store.getById(id) ?: return@withContext
            if (entity.state == DownloadState.COMPLETED) return@withContext
            store.markFailed(id, message)
            HistoryStore.record(
                appContext,
                entity.copyWith(state = DownloadState.FAILED).toHistoryItem(DownloadStatus.FAILED, message)
            )
            _events.tryEmit(DownloadEvent.Failed(id, message))
        }
    }

    private suspend fun ensureMediaUrl(entity: DownloadEntity): DownloadEntity {
        // Already resolved on a previous attempt (the stored url is the media).
        if (entity.pinUrl.isNotBlank() && entity.url != entity.pinUrl) return entity
        if (MediaResolver.looksLikeDirectMedia(entity.url)) return entity

        val urls = MediaResolver.resolve(appContext, entity.url)
        if (urls.isEmpty()) {
            // Not a Pinterest page: give the transfer a chance to fetch it
            // directly; it will fail cleanly if the response isn't media.
            if (!MediaResolver.isPinterestPage(entity.url)) return entity
            throw PermanentFailure("No media file found on this link")
        }

        val primary = urls.first()
        val updated = entity.copy(
            url = primary,
            pinUrl = entity.pinUrl.ifBlank { entity.url },
            totalFiles = urls.size,
            fileIndex = 0,
            isVideo = MediaResolver.looksLikeVideo(primary),
            updatedAt = System.currentTimeMillis()
        )
        store.upsert(updated)

        urls.drop(1).forEachIndexed { index, url ->
            enqueue(
                DownloadEntity(
                    id = "${entity.id}#${index + 1}",
                    url = url,
                    pinUrl = updated.pinUrl,
                    state = DownloadState.QUEUED,
                    priority = entity.priority,
                    totalFiles = urls.size,
                    fileIndex = index + 1,
                    isVideo = MediaResolver.looksLikeVideo(url)
                )
            )
        }
        return updated
    }

    private fun tempFile(id: String): File {
        val safeName = id.replace(Regex("[^A-Za-z0-9._-]"), "_").take(64)
        return File(tempFolder, "$safeName.part")
    }

    private fun buildFileName(url: String, mimeType: String): String {
        val extension = when {
            mimeType.contains("mp4") -> "mp4"
            mimeType.contains("quicktime") -> "mov"
            mimeType.contains("webm") -> "webm"
            mimeType.contains("png") -> "png"
            mimeType.contains("webp") -> "webp"
            mimeType.contains("gif") -> "gif"
            mimeType.contains("jpeg") || mimeType.contains("jpg") -> "jpg"
            else -> url.substringBefore('?')
                .substringAfterLast('.', "jpg")
                .lowercase()
                .takeIf { it.length in 2..5 && it.all(Char::isLetterOrDigit) } ?: "jpg"
        }
        val stamp = System.currentTimeMillis()
        val random = (1000..9999).random()
        return "PinDrop_${stamp}_$random.$extension"
    }

    private fun guessMimeType(url: String): String = when {
        MediaResolver.looksLikeVideo(url) && url.substringBefore('?').endsWith(".webm", true) -> "video/webm"
        MediaResolver.looksLikeVideo(url) && url.substringBefore('?').endsWith(".mov", true) -> "video/quicktime"
        MediaResolver.looksLikeVideo(url) -> "video/mp4"
        url.substringBefore('?').endsWith(".png", true) -> "image/png"
        url.substringBefore('?').endsWith(".webp", true) -> "image/webp"
        url.substringBefore('?').endsWith(".gif", true) -> "image/gif"
        else -> "image/jpeg"
    }

    private fun totalFromContentRange(header: String?): Long? {
        if (header == null) return null
        val total = header.substringAfterLast('/', "").trim()
        return total.toLongOrNull()
    }

    private fun readableMessage(t: Throwable): String = when (t) {
        is java.net.UnknownHostException -> "No internet connection"
        is java.net.SocketTimeoutException -> "Connection timed out"
        is javax.net.ssl.SSLException -> "Secure connection failed"
        else -> t.message?.takeIf { it.isNotBlank() } ?: "Download failed"
    }

    private fun backoff(attempt: Int): Long =
        (1000L * 2.0.pow(attempt - 1).toLong()).coerceAtMost(15_000L)

    private fun acquireWakeLock() {
        try {
            if (!wakeLock.isHeld) wakeLock.acquire(WAKE_LOCK_TIMEOUT_MS)
        } catch (t: Throwable) {
            Log.w(TAG, "Unable to acquire wake lock", t)
        }
    }

    private fun releaseWakeLockIfIdle() {
        if (running.get() > 0) return
        try {
            if (wakeLock.isHeld) wakeLock.release()
        } catch (t: Throwable) {
            Log.w(TAG, "Unable to release wake lock", t)
        }
    }

    private fun DownloadEntity.toHistoryItem(status: DownloadStatus, message: String): DownloadHistoryItem =
        DownloadHistoryItem(
            id = id,
            url = pinUrl.ifBlank { url },
            status = status,
            message = message,
            totalFiles = totalFiles,
            completedFiles = if (status == DownloadStatus.COMPLETED) totalFiles else fileIndex,
            timestamp = System.currentTimeMillis()
        )
}