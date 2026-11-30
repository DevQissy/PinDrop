package com.devqissy.pindrop.services

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.devqissy.pindrop.data.local.DownloadEntity
import com.devqissy.pindrop.data.local.DownloadState
import com.devqissy.pindrop.engine.DownloadEngine
import java.util.UUID

/**
 * WorkManager entry point. It doesn't download anything itself — it only
 * enqueues on [DownloadEngine], which is the single owner of the pipeline.
 */
class DownloadWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    companion object {
        const val KEY_URL = "download_url"
        const val KEY_TASK_ID = "task_id"
        const val KEY_PRIORITY = "priority"
    }

    override suspend fun doWork(): Result {
        val url = inputData.getString(KEY_URL)?.trim().orEmpty()
        if (url.isEmpty()) return Result.failure()

        val taskId = inputData.getString(KEY_TASK_ID)?.takeIf { it.isNotBlank() }
            ?: UUID.randomUUID().toString()
        val priority = inputData.getInt(KEY_PRIORITY, 0)

        return try {
            DownloadService.start(applicationContext)
            DownloadEngine.get(applicationContext).enqueue(
                DownloadEntity(
                    id = taskId,
                    url = url,
                    pinUrl = url,
                    state = DownloadState.QUEUED,
                    priority = priority
                )
            )
            Result.success()
        } catch (t: Throwable) {
            Result.retry()
        }
    }
}