package com.devqissy.pindrop.data.local

import android.content.Context
import com.devqissy.pindrop.data.model.DownloadHistoryItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Process-wide history holder: the engine writes on terminal state, the UI
 * only observes. This keeps history complete even when no screen is alive
 * (download finishing in the background).
 */
object HistoryStore {

    private const val MAX_ITEMS = 100

    private val _items = MutableStateFlow<List<DownloadHistoryItem>>(emptyList())
    val items: StateFlow<List<DownloadHistoryItem>> = _items.asStateFlow()

    @Volatile
    private var manager: DownloadHistoryManager? = null

    fun init(context: Context) {
        if (manager != null) return
        synchronized(this) {
            if (manager != null) return
            val created = DownloadHistoryManager(context.applicationContext)
            manager = created
            _items.value = runCatching { created.loadHistory() }.getOrDefault(emptyList())
        }
    }

    fun record(context: Context, item: DownloadHistoryItem) {
        init(context)
        val store = manager ?: return
        runCatching { store.addHistoryItem(item) }
        _items.update { current -> (listOf(item) + current).take(MAX_ITEMS) }
    }

    fun clear(context: Context) {
        init(context)
        runCatching { manager?.clearHistory() }
        _items.value = emptyList()
    }
}