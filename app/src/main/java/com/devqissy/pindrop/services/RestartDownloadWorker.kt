package com.devqissy.pindrop.services

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.devqissy.pindrop.data.local.DownloadEntity
import com.devqissy.pindrop.data.local.DownloadState
import com.devqissy.pindrop.engine.DownloadEngine

/**
 * Recovery path for work that was scheduled before the process died. The
 * engine skips completed tasks, so re-handing a task here is idempotent.
 */
class RestartDownloadWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    companion object {
        const val KEY_URL = "url"
        const val KEY_TASK_ID = "task_id"
    }

    override suspend fun doWork(): Result {
        val url = inputData.getString(KEY_URL)?.trim().orEmpty()
        if (url.isEmpty()) return Result.failure()

        val taskId = inputData.getString(KEY_TASK_ID)?.takeIf { it.isNotBlank() } ?: return Result.success()

        return try {
            DownloadService.start(applicationContext)
            DownloadEngine.get(applicationContext).enqueue(
                DownloadEntity(
                    id = taskId,
                    url = url,
                    pinUrl = url,
                    state = DownloadState.QUEUED
                )
            )
            Result.success()
        } catch (t: Throwable) {
            Result.retry()
        }
    }
}