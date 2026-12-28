package com.jax.unduhin

import android.content.Context
import android.os.Build
import android.util.Log
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.PrintWriter
import java.io.StringWriter
import java.util.Date

object Engine {
    private const val TAG = "UnduhinEngine"
    private const val ERROR_LOG = "engine-error.log"
    private const val MAX_LOG_BYTES = 64 * 1024

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private var ready: CompletableDeferred<Unit>? = null
    private var inFlight = false
    private var generation = 0

    fun start(context: Context) {
        startInternal(context, force = false)
    }

    fun retry(context: Context) {
        startInternal(context, force = true)
    }

    private fun startInternal(context: Context, force: Boolean) {
        val appContext = context.applicationContext
        val deferred: CompletableDeferred<Unit>
        val myGeneration: Int
        synchronized(lock) {
            if (!force && ready != null) return
            if (inFlight) return
            deferred = CompletableDeferred()
            ready = deferred
            inFlight = true
            myGeneration = ++generation
        }
        DownloadStore.setEngine(EngineState.Loading)
        scope.launch {
            var stage = "yt-dlp"
            try {
                YoutubeDL.init(appContext)
                stage = "FFmpeg"
                FFmpeg.init(appContext)
                stage = "versi yt-dlp"
                val version = YoutubeDL.version(appContext) ?: "-"
                if (!finish(myGeneration, deferred, EngineState.Ready(version), null)) return@launch
            } catch (t: Throwable) {
                val message = describeFailure(stage, t)
                logFailure(appContext, stage, t)
                if (!finish(myGeneration, deferred, EngineState.Error(message), t)) return@launch
            }
        }
    }

    private fun finish(
        myGeneration: Int,
        deferred: CompletableDeferred<Unit>,
        state: EngineState,
        error: Throwable?
    ): Boolean {
        synchronized(lock) {
            if (myGeneration != generation) return false
            inFlight = false
            DownloadStore.setEngine(state)
        }
        if (error == null) deferred.complete(Unit) else deferred.completeExceptionally(error)
        return true
    }

    suspend fun awaitReady() {
        val deferred = synchronized(lock) { ready }
            ?: throw IllegalStateException("Mesin unduhan belum disiapkan")
        deferred.await()
    }

    fun updateYoutubeDL(context: Context, onResult: (Result<String>) -> Unit) {
        val appContext = context.applicationContext
        scope.launch {
            val result = runCatching {
                awaitReady()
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

    private fun describeFailure(stage: String, error: Throwable): String {
        val root = rootCause(error)
        val reason = when (root) {
            is OutOfMemoryError -> "memori perangkat tidak cukup"
            is SecurityException -> "izin aplikasi ditolak"
            is IOException -> "berkas runtime gagal disiapkan"
            is NoClassDefFoundError, is ClassNotFoundException -> "komponen runtime tidak ditemukan"
            else -> root.message?.takeIf { it.isNotBlank() }
                ?: root.javaClass.simpleName.ifBlank { root.javaClass.name }
        }
        val wrapper = if (root !== error) " (${error.javaClass.simpleName})" else ""
        return "$stage: $reason$wrapper"
    }

    private fun rootCause(error: Throwable): Throwable {
        var current = error
        var depth = 0
        while (depth < 16) {
            val cause = current.cause ?: break
            if (cause === current) break
            current = cause
            depth++
        }
        return current
    }

    private fun logFailure(context: Context, stage: String, error: Throwable) {
        Log.e(TAG, "Gagal menyiapkan mesin ($stage)", error)
        runCatching {
            val stack = StringWriter()
            error.printStackTrace(PrintWriter(stack))
            val report = buildString {
                append("time=").append(Date()).append('\n')
                append("stage=").append(stage).append('\n')
                append("android=").append(Build.VERSION.RELEASE)
                    .append(" (API ").append(Build.VERSION.SDK_INT).append(")\n")
                append("device=").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append("\n\n")
                append(stack)
                append("\n\n")
            }
            val logFile = File(context.filesDir, ERROR_LOG)
            if (logFile.length() + report.length > MAX_LOG_BYTES.toLong()) logFile.writeText("")
            logFile.appendText(report)
        }.onFailure { logError ->
            Log.e(TAG, "Gagal menulis $ERROR_LOG", logError)
        }
    }
}
