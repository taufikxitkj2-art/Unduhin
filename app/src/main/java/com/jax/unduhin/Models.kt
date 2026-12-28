package com.jax.unduhin

import org.json.JSONObject

enum class TaskStatus { QUEUED, RUNNING, FAILED, CANCELLED }

data class DownloadTask(
    val id: String,
    val url: String,
    val format: DownloadFormat,
    val allowPlaylist: Boolean,
    val cookiesPath: String?,
    val displayTitle: String,
    val status: TaskStatus = TaskStatus.QUEUED,
    val progress: Float = -1f,
    val etaSeconds: Long = -1L,
    val detail: String? = null,
    val error: String? = null
)

sealed class EngineState {
    object Loading : EngineState()
    data class Ready(val ytdlpVersion: String) : EngineState()
    data class Error(val message: String) : EngineState()
}

data class HistoryEntry(
    val id: String,
    val title: String,
    val sourceUrl: String,
    val uri: String,
    val isContentUri: Boolean,
    val mime: String,
    val sizeBytes: Long,
    val createdAt: Long,
    val kind: String
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("sourceUrl", sourceUrl)
        put("uri", uri)
        put("isContentUri", isContentUri)
        put("mime", mime)
        put("sizeBytes", sizeBytes)
        put("createdAt", createdAt)
        put("kind", kind)
    }

    companion object {
        fun fromJson(json: JSONObject): HistoryEntry? {
            val id = json.optString("id").takeIf { it.isNotEmpty() } ?: return null
            val uri = json.optString("uri").takeIf { it.isNotEmpty() } ?: return null
            val mime = json.optString("mime").takeIf { it.isNotEmpty() } ?: return null
            return HistoryEntry(
                id = id,
                title = json.optString("title", "Tanpa judul"),
                sourceUrl = json.optString("sourceUrl"),
                uri = uri,
                isContentUri = json.optBoolean("isContentUri", true),
                mime = mime,
                sizeBytes = json.optLong("sizeBytes", 0L),
                createdAt = json.optLong("createdAt", 0L),
                kind = json.optString("kind", "video")
            )
        }
    }
}
