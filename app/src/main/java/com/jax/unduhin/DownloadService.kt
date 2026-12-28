package com.jax.unduhin

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.webkit.MimeTypeMap
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import kotlin.math.roundToInt

class DownloadService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queueLock = Any()

    @Volatile
    private var processing = false

    private var lastStoreUpdate = 0L
    private var lastNotificationUpdate = 0L
    private var lastNotificationPercent = -2

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        synchronized(queueLock) {
            if (!processing) {
                processing = true
                startForegroundCompat(
                    buildProgressNotification(
                        getString(R.string.app_name),
                        getString(R.string.notif_preparing),
                        -1
                    )
                )
                serviceScope.launch { downloadLoop(startId) }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    private suspend fun downloadLoop(startId: Int) {
        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        val wake = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Unduhin:download")
        wake.setReferenceCounted(true)
        wake.acquire(WAKE_LOCK_TIMEOUT_MS)
        var succeeded = 0
        var failed = 0
        try {
            File(filesDir, "pending").listFiles()?.forEach { it.deleteRecursively() }
            Engine.start(applicationContext)
            Engine.awaitReady()
            while (true) {
                val task = synchronized(queueLock) {
                    val next = DownloadStore.nextQueued()
                    if (next == null) processing = false
                    next
                } ?: break
                if (DownloadStore.isCancelled(task.id)) {
                    DownloadStore.clearCancelled(task.id)
                    DownloadStore.remove(task.id)
                    continue
                }
                val ok = runTask(task)
                DownloadStore.clearCancelled(task.id)
                if (ok) {
                    succeeded++
                } else if (DownloadStore.find(task.id)?.status == TaskStatus.FAILED) {
                    failed++
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            val engine = DownloadStore.engine.value
            val reason = if (engine is EngineState.Error) {
                engine.message
            } else {
                t.message ?: "Gagal menyiapkan mesin unduhan"
            }
            DownloadStore.failQueued(reason)
            synchronized(queueLock) { processing = false }
        } finally {
            if (wake.isHeld) wake.release()
            val stopping = stopSelfResult(startId)
            if (stopping) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                if (succeeded + failed > 0) notifyFinished(succeeded, failed)
            }
        }
    }

    private suspend fun runTask(task: DownloadTask): Boolean {
        val tempDirectory = File(filesDir, "pending/${task.id}")
        tempDirectory.deleteRecursively()
        tempDirectory.mkdirs()
        lastStoreUpdate = 0L
        lastNotificationUpdate = 0L
        lastNotificationPercent = -2
        DownloadStore.update(task.id) {
            it.copy(
                status = TaskStatus.RUNNING,
                progress = 0f,
                etaSeconds = -1L,
                detail = getString(R.string.notif_preparing),
                error = null
            )
        }
        updateForeground(task, 0f, force = true)

        val request = YoutubeDLRequest(task.url)
        request.addOption(
            "-o",
            File(tempDirectory, "%(title).120s [%(id)s].%(ext)s").absolutePath
        )
        if (task.allowPlaylist) {
            request.addOption("--yes-playlist")
        } else {
            request.addOption("--no-playlist")
        }
        request.addOption("--newline")
        request.addOption("--no-mtime")
        request.addOption("--restrict-filenames")
        request.addOption("--no-warnings")
        request.addOption("--socket-timeout", "30")
        task.cookiesPath?.let { path ->
            if (File(path).isFile) request.addOption("--cookies", path)
        }
        task.format.applyTo(request)

        val callback: (Float, Long, String) -> Unit = { progress, etaInSeconds, line ->
            if (!DownloadStore.isCancelled(task.id)) {
                val now = SystemClock.elapsedRealtime()
                if (now - lastStoreUpdate >= 250) {
                    lastStoreUpdate = now
                    DownloadStore.update(task.id) { current ->
                        if (current.status != TaskStatus.RUNNING) {
                            current
                        } else {
                            current.copy(
                                progress = progress,
                                etaSeconds = etaInSeconds,
                                detail = cleanLine(line) ?: current.detail
                            )
                        }
                    }
                }
                updateForeground(task, progress, force = false)
            }
        }

        try {
            YoutubeDL.execute(request, task.id, callback)
            if (DownloadStore.isCancelled(task.id)) {
                tempDirectory.deleteRecursively()
                DownloadStore.remove(task.id)
                return false
            }

            val files = collectMediaFiles(tempDirectory)
            if (files.isEmpty()) throw IOException("Tidak ada berkas media hasil unduhan")

            var imported = 0
            for (file in files) {
                if (DownloadStore.isCancelled(task.id)) break
                val mime = mimeFor(file, task.format.isAudio)
                val entry = MediaExporter.export(this, file, task, mime)
                DownloadStore.addHistory(entry)
                imported++
            }
            if (imported == 0) {
                tempDirectory.deleteRecursively()
                DownloadStore.remove(task.id)
                return false
            }
            tempDirectory.deleteRecursively()
            DownloadStore.remove(task.id)
            return true
        } catch (e: CancellationException) {
            tempDirectory.deleteRecursively()
            throw e
        } catch (e: YoutubeDL.CanceledException) {
            tempDirectory.deleteRecursively()
            DownloadStore.remove(task.id)
            return false
        } catch (e: InterruptedException) {
            tempDirectory.deleteRecursively()
            DownloadStore.remove(task.id)
            return false
        } catch (e: Exception) {
            if (DownloadStore.isCancelled(task.id)) {
                tempDirectory.deleteRecursively()
                DownloadStore.remove(task.id)
                return false
            }
            val message = readableError(e, DownloadStore.find(task.id)?.detail)
            DownloadStore.update(task.id) {
                it.copy(
                    status = TaskStatus.FAILED,
                    progress = -1f,
                    detail = null,
                    error = message
                )
            }
            tempDirectory.deleteRecursively()
            return false
        }
    }

    private fun collectMediaFiles(directory: File): List<File> {
        return directory.walkTopDown()
            .filter { file ->
                file.isFile && file.extension.lowercase() in MEDIA_EXTENSIONS
            }
            .sortedBy { it.name }
            .toList()
    }

    private fun mimeFor(file: File, audio: Boolean): String {
        val extension = file.extension.lowercase()
        val mapped = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
        return if (audio) {
            when (extension) {
                "mp3" -> "audio/mpeg"
                "m4a" -> "audio/mp4"
                "webm" -> "audio/webm"
                "opus", "ogg" -> "audio/ogg"
                "aac" -> "audio/aac"
                "wav" -> "audio/wav"
                "flac" -> "audio/flac"
                else -> mapped?.takeIf { it.startsWith("audio/") } ?: "audio/mp4"
            }
        } else {
            when (extension) {
                "mp4", "m4v" -> "video/mp4"
                "webm" -> "video/webm"
                "mkv" -> "video/x-matroska"
                "mov" -> "video/quicktime"
                "3gp" -> "video/3gpp"
                else -> mapped?.takeIf { it.startsWith("video/") } ?: "video/mp4"
            }
        }
    }

    private fun cleanLine(line: String?): String? {
        val text = line?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return text.take(160)
    }

    private fun readableError(error: Throwable, lastDetail: String?): String {
        val raw = listOfNotNull(error.message, lastDetail).joinToString("\n")
        val lines = raw.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        val line = lines.lastOrNull { it.contains("ERROR", ignoreCase = true) }
            ?: lines.lastOrNull()
            ?: return "Unduhan gagal"
        val cleaned = line.substringAfter("ERROR:", line).trim()
        return (cleaned.ifEmpty { line }).take(240)
    }

    // Callers gate every notify() call through canPostNotifications().
    @SuppressLint("MissingPermission")
    private fun updateForeground(task: DownloadTask, progress: Float, force: Boolean) {
        val now = SystemClock.elapsedRealtime()
        val percent = if (progress < 0f) -1 else progress.roundToInt().coerceIn(0, 100)
        if (!force) {
            if (now - lastNotificationUpdate < 400) return
            if (percent == lastNotificationPercent) return
        }
        lastNotificationUpdate = now
        lastNotificationPercent = percent
        val detail = DownloadStore.find(task.id)?.detail ?: task.detail
        val notification = buildProgressNotification(
            getString(R.string.notif_downloading, task.displayTitle),
            detail ?: getString(R.string.status_downloading),
            percent
        )
        if (canPostNotifications()) {
            runCatching { NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, notification) }
        }
    }

    private fun buildProgressNotification(title: String, text: String, percent: Int): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openAppIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setProgress(100, if (percent < 0) 0 else percent, percent < 0)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    @SuppressLint("MissingPermission")
    private fun notifyFinished(succeeded: Int, failed: Int) {
        if (!canPostNotifications()) return
        val text = if (failed == 0) {
            getString(R.string.notif_done_text_success, succeeded)
        } else {
            getString(R.string.notif_done_text, succeeded, failed)
        }
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.notif_done_title))
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent())
            .build()
        runCatching { NotificationManagerCompat.from(this).notify(COMPLETE_ID, notification) }
    }

    private fun canPostNotifications(): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
    }

    private fun openAppIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        return PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.channel_name),
                    NotificationManager.IMPORTANCE_LOW
                )
                channel.description = getString(R.string.channel_desc)
                channel.setShowBadge(false)
                manager.createNotificationChannel(channel)
            }
        }
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        private const val CHANNEL_ID = "downloads"
        private const val NOTIFICATION_ID = 1001
        private const val COMPLETE_ID = 1002
        private const val WAKE_LOCK_TIMEOUT_MS = 6 * 60 * 60 * 1000L
        private val MEDIA_EXTENSIONS = setOf(
            "mp4", "webm", "mkv", "mov", "m4v", "3gp",
            "mp3", "m4a", "opus", "ogg", "wav", "aac", "flac"
        )
    }
}
