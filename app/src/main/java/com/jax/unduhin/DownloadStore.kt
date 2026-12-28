package com.jax.unduhin

import android.content.Context
import android.net.Uri
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

object DownloadStore {
    private const val HISTORY_FILE = "history.json"
    private const val MAX_HISTORY_ENTRIES = 300
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val ioLock = Any()

    private val _queue = MutableStateFlow<List<DownloadTask>>(emptyList())
    val queue: StateFlow<List<DownloadTask>> = _queue.asStateFlow()

    private val _history = MutableStateFlow<List<HistoryEntry>>(emptyList())
    val history: StateFlow<List<HistoryEntry>> = _history.asStateFlow()

    private val _engine = MutableStateFlow<EngineState>(EngineState.Loading)
    val engine: StateFlow<EngineState> = _engine.asStateFlow()

    private val cancelled = ConcurrentHashMap.newKeySet<String>()

    @Volatile
    private var appContext: Context? = null

    fun attach(context: Context) {
        appContext = context.applicationContext
        loadHistory()
    }

    fun enqueue(url: String, format: DownloadFormat, allowPlaylist: Boolean, cookiesPath: String?) {
        val task = DownloadTask(
            id = UUID.randomUUID().toString(),
            url = url,
            format = format,
            allowPlaylist = allowPlaylist,
            cookiesPath = cookiesPath,
            displayTitle = hostOfUrl(url)
        )
        _queue.update { it + task }
    }

    fun update(id: String, transform: (DownloadTask) -> DownloadTask) {
        _queue.update { list ->
            if (list.none { it.id == id }) list
            else list.map { if (it.id == id) transform(it) else it }
        }
    }

    fun find(id: String): DownloadTask? = _queue.value.firstOrNull { it.id == id }

    fun nextQueued(): DownloadTask? = _queue.value.firstOrNull { it.status == TaskStatus.QUEUED }

    fun remove(id: String) {
        _queue.update { list -> list.filterNot { it.id == id } }
    }

    fun failQueued(message: String) {
        _queue.update { list ->
            list.map { task ->
                if (task.status == TaskStatus.QUEUED) {
                    task.copy(status = TaskStatus.FAILED, error = message)
                } else {
                    task
                }
            }
        }
    }

    fun cancelOrDismiss(id: String) {
        val task = find(id) ?: return
        when (task.status) {
            TaskStatus.QUEUED -> {
                cancelled.remove(id)
                remove(id)
            }
            TaskStatus.RUNNING -> {
                cancelled.add(id)
                update(id) {
                    it.copy(status = TaskStatus.CANCELLED, progress = -1f, detail = null)
                }
                scope.launch {
                    runCatching { YoutubeDL.destroyProcessById(id) }
                }
            }
            TaskStatus.FAILED, TaskStatus.CANCELLED -> remove(id)
        }
    }

    fun isCancelled(id: String): Boolean = cancelled.contains(id)

    fun clearCancelled(id: String) {
        cancelled.remove(id)
    }

    fun setEngine(state: EngineState) {
        _engine.value = state
    }

    fun addHistory(entry: HistoryEntry) {
        _history.update { list ->
            (listOf(entry) + list.filterNot { it.id == entry.id }).take(MAX_HISTORY_ENTRIES)
        }
        persistHistory()
    }

    fun removeHistory(id: String) {
        _history.update { list -> list.filterNot { it.id == id } }
        persistHistory()
    }

    private fun hostOfUrl(url: String): String {
        return runCatching { Uri.parse(url).host }
            .getOrNull()
            ?.removePrefix("www.")
            ?.takeIf { it.isNotBlank() }
            ?: "Tautan"
    }

    private fun loadHistory() {
        val context = appContext ?: return
        scope.launch {
            val loaded = synchronized(ioLock) {
                val file = File(context.filesDir, HISTORY_FILE)
                if (!file.exists()) return@synchronized null
                runCatching {
                    val array = JSONArray(file.readText())
                    val entries = ArrayList<HistoryEntry>(array.length())
                    for (index in 0 until array.length()) {
                        array.optJSONObject(index)
                            ?.let { HistoryEntry.fromJson(it) }
                            ?.let { entries.add(it) }
                    }
                    entries
                }.getOrNull()
            }
            if (loaded != null) {
                _history.update { current ->
                    (loaded + current)
                        .distinctBy { it.id }
                        .sortedByDescending { it.createdAt }
                        .take(MAX_HISTORY_ENTRIES)
                }
            }
        }
    }

    private fun persistHistory() {
        val context = appContext ?: return
        scope.launch {
            synchronized(ioLock) {
                val array = JSONArray()
                _history.value.forEach { array.put(it.toJson()) }
                runCatching {
                    val file = File(context.filesDir, HISTORY_FILE)
                    val temporary = File(context.filesDir, "$HISTORY_FILE.tmp")
                    temporary.writeText(array.toString())
                    if (!temporary.renameTo(file)) {
                        file.writeText(array.toString())
                        temporary.delete()
                    }
                }
            }
        }
    }
}
