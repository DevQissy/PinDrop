package com.devqissy.pindrop.data.local

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Persistence for the download queue.
 *
 * Why not Room: Room needs kapt or KSP, and this project's toolchain (AGP 9
 * built-in Kotlin, no kapt, Room 2.6.1 without KSP2) can't run either. A plain
 * SQLite table plus an in-memory StateFlow gives the same reactive behaviour
 * with zero codegen.
 *
 * The in-memory list is the observable state; SQLite exists only so the queue
 * survives process death.
 */
private const val DB_NAME = "pindrop_downloads.db"
private const val DB_VERSION = 3
private const val TABLE = "downloads"

class DownloadStore private constructor(context: Context) {

    private val helper = Helper(context.applicationContext)
    private val writeMutex = Mutex()

    private val _items = MutableStateFlow<List<DownloadEntity>>(emptyList())
    val items: StateFlow<List<DownloadEntity>> = _items.asStateFlow()

    @Volatile
    private var loaded = false

    suspend fun ensureLoaded() {
        if (loaded) return
        writeMutex.withLock { loadLocked() }
    }

    suspend fun getById(id: String): DownloadEntity? {
        ensureLoaded()
        return _items.value.firstOrNull { it.id == id }
    }

    suspend fun getByStates(states: Collection<DownloadState>, limit: Int = Int.MAX_VALUE): List<DownloadEntity> {
        ensureLoaded()
        return _items.value
            .filter { it.state in states }
            .sortedBy { it.createdAt }
            .take(limit)
    }

    suspend fun countByStates(states: Collection<DownloadState>): Int {
        ensureLoaded()
        return _items.value.count { it.state in states }
    }

    suspend fun upsert(entity: DownloadEntity) {
        writeMutex.withLock {
            loadLocked()
            withContext(Dispatchers.IO) {
                runCatching {
                    helper.writableDatabase.insertWithOnConflict(
                        TABLE, null, entity.toValues(), SQLiteDatabase.CONFLICT_REPLACE
                    )
                }
            }
            _items.update { current ->
                if (current.any { it.id == entity.id }) {
                    current.map { if (it.id == entity.id) entity else it }
                } else {
                    current + entity
                }
            }
        }
    }

    suspend fun upsertAll(entities: List<DownloadEntity>) {
        entities.forEach { upsert(it) }
    }

    suspend fun updateProgress(
        id: String,
        state: DownloadState,
        downloadedBytes: Long,
        totalBytes: Long,
        updatedAt: Long = System.currentTimeMillis()
    ) {
        mutate(id) {
            it.copyWith(
                state = state,
                downloadedBytes = downloadedBytes,
                totalBytes = totalBytes,
                updatedAt = updatedAt
            )
        }
    }

    suspend fun markFailed(id: String, errorMessage: String) {
        mutate(id) {
            it.copyWith(
                state = DownloadState.FAILED,
                errorMessage = errorMessage,
                retryCount = it.retryCount + 1,
                updatedAt = System.currentTimeMillis()
            )
        }
    }

    suspend fun delete(id: String) {
        writeMutex.withLock {
            loadLocked()
            withContext(Dispatchers.IO) {
                runCatching { helper.writableDatabase.delete(TABLE, "id = ?", arrayOf(id)) }
            }
            _items.update { current -> current.filterNot { it.id == id } }
        }
    }

    suspend fun deleteByStateOlderThan(state: DownloadState, cutoff: Long): Int {
        writeMutex.withLock {
            loadLocked()
            val victims = _items.value.filter { it.state == state && it.createdAt < cutoff }
            if (victims.isEmpty()) return 0
            withContext(Dispatchers.IO) {
                runCatching {
                    helper.writableDatabase.delete(
                        TABLE, "state = ? AND createdAt < ?",
                        arrayOf(state.name, cutoff.toString())
                    )
                }
            }
            _items.update { current -> current - victims.toSet() }
            return victims.size
        }
    }

    private suspend fun mutate(id: String, transform: (DownloadEntity) -> DownloadEntity) {
        writeMutex.withLock {
            loadLocked()
            val current = _items.value.firstOrNull { it.id == id } ?: return
            val updated = transform(current)
            withContext(Dispatchers.IO) {
                runCatching {
                    helper.writableDatabase.insertWithOnConflict(
                        TABLE, null, updated.toValues(), SQLiteDatabase.CONFLICT_REPLACE
                    )
                }
            }
            _items.update { list -> list.map { if (it.id == id) updated else it } }
        }
    }

    private suspend fun loadLocked() {
        if (loaded) return
        val rows = withContext(Dispatchers.IO) { runCatching { readAll() }.getOrDefault(emptyList()) }
        _items.value = rows
        loaded = true
    }

    private fun readAll(): List<DownloadEntity> {
        val result = ArrayList<DownloadEntity>()
        helper.readableDatabase.query(
            TABLE, null, null, null, null, null, "createdAt ASC"
        ).use { cursor ->
            while (cursor.moveToNext()) result.add(cursor.toEntity())
        }
        return result
    }

    private fun Cursor.toEntity(): DownloadEntity = DownloadEntity(
        id = string("id"),
        url = string("url"),
        fileName = string("fileName"),
        mimeType = string("mimeType"),
        totalBytes = long("totalBytes", -1),
        downloadedBytes = long("downloadedBytes", 0),
        state = runCatching { DownloadState.valueOf(string("state")) }.getOrDefault(DownloadState.PENDING),
        errorMessage = string("errorMessage"),
        retryCount = long("retryCount", 0).toInt(),
        maxRetries = long("maxRetries", 3).toInt(),
        priority = long("priority", 0).toInt(),
        createdAt = long("createdAt", 0),
        updatedAt = long("updatedAt", 0),
        completedAt = long("completedAt", 0),
        mediaStoreUri = string("mediaStoreUri"),
        isVideo = long("isVideo", 0) == 1L,
        pinUrl = string("pinUrl"),
        totalFiles = long("totalFiles", 1).toInt(),
        fileIndex = long("fileIndex", 0).toInt()
    )

    private fun Cursor.string(column: String): String {
        val index = getColumnIndex(column)
        return if (index < 0 || isNull(index)) "" else getString(index) ?: ""
    }

    private fun Cursor.long(column: String, fallback: Long): Long {
        val index = getColumnIndex(column)
        return if (index < 0 || isNull(index)) fallback else getLong(index)
    }

    private fun DownloadEntity.toValues(): ContentValues = ContentValues().apply {
        put("id", id)
        put("url", url)
        put("fileName", fileName)
        put("mimeType", mimeType)
        put("totalBytes", totalBytes)
        put("downloadedBytes", downloadedBytes)
        put("state", state.name)
        put("errorMessage", errorMessage)
        put("retryCount", retryCount)
        put("maxRetries", maxRetries)
        put("priority", priority)
        put("createdAt", createdAt)
        put("updatedAt", updatedAt)
        put("completedAt", completedAt)
        put("mediaStoreUri", mediaStoreUri)
        put("isVideo", if (isVideo) 1 else 0)
        put("pinUrl", pinUrl)
        put("totalFiles", totalFiles)
        put("fileIndex", fileIndex)
    }

    private class Helper(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

        init {
            // Progress is written several times per second; WAL makes those
            // small writes much cheaper than the default rollback journal.
            runCatching { setWriteAheadLoggingEnabled(true) }
        }

        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS $TABLE (
                    id TEXT PRIMARY KEY NOT NULL,
                    url TEXT NOT NULL,
                    fileName TEXT NOT NULL DEFAULT '',
                    mimeType TEXT NOT NULL DEFAULT '',
                    totalBytes INTEGER NOT NULL DEFAULT -1,
                    downloadedBytes INTEGER NOT NULL DEFAULT 0,
                    state TEXT NOT NULL DEFAULT 'PENDING',
                    errorMessage TEXT NOT NULL DEFAULT '',
                    retryCount INTEGER NOT NULL DEFAULT 0,
                    maxRetries INTEGER NOT NULL DEFAULT 3,
                    priority INTEGER NOT NULL DEFAULT 0,
                    createdAt INTEGER NOT NULL DEFAULT 0,
                    updatedAt INTEGER NOT NULL DEFAULT 0,
                    completedAt INTEGER NOT NULL DEFAULT 0,
                    mediaStoreUri TEXT NOT NULL DEFAULT '',
                    isVideo INTEGER NOT NULL DEFAULT 0,
                    pinUrl TEXT NOT NULL DEFAULT '',
                    totalFiles INTEGER NOT NULL DEFAULT 1,
                    fileIndex INTEGER NOT NULL DEFAULT 0
                )
                """.trimIndent()
            )
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            // The queue is transient data; a clean rebuild is safe here.
            db.execSQL("DROP TABLE IF EXISTS $TABLE")
            onCreate(db)
        }

        override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            onUpgrade(db, oldVersion, newVersion)
        }
    }

    companion object {
        @Volatile
        private var instance: DownloadStore? = null

        fun get(context: Context): DownloadStore =
            instance ?: synchronized(this) {
                instance ?: DownloadStore(context).also { instance = it }
            }
    }
}