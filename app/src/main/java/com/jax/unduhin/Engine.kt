package com.jax.unduhin

import android.content.Context
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

object Engine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val started = AtomicBoolean(false)
    private val ready = CompletableDeferred<Unit>()

    fun start(context: Context) {
        if (!started.compareAndSet(false, true)) return
        val appContext = context.applicationContext
        scope.launch {
            try {
                YoutubeDL.init(appContext)
                FFmpeg.init(appContext)
                val version = YoutubeDL.version(appContext) ?: "-"
                DownloadStore.setEngine(EngineState.Ready(version))
                ready.complete(Unit)
            } catch (t: Throwable) {
                val message = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
                DownloadStore.setEngine(EngineState.Error(message))
                ready.completeExceptionally(t)
            }
        }
    }

    suspend fun awaitReady() {
        ready.await()
    }

    fun updateYoutubeDL(context: Context, onResult: (Result<String>) -> Unit) {
        val appContext = context.applicationContext
        scope.launch {
            val result = runCatching {
                ready.await()
                val status = YoutubeDL.updateYoutubeDL(appContext, YoutubeDL.UpdateChannel.STABLE)
                val version = YoutubeDL.version(appContext) ?: "-"
                DownloadStore.setEngine(EngineState.Ready(version))
                val label = when (status) {
                    YoutubeDL.UpdateStatus.DONE -> "diperbarui"
                    YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE -> "sudah terbaru"
                    null -> "tidak ada perubahan"
                }
                "$label ($version)"
            }
            withContext(Dispatchers.Main) { onResult(result) }
        }
    }
}
