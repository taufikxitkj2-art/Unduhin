package com.jax.unduhin

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.webkit.MimeTypeMap
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.jax.unduhin.databinding.ActivityMainBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding

    private val queueAdapter = QueueAdapter { task ->
        DownloadStore.cancelOrDismiss(task.id)
    }

    private val historyAdapter = HistoryAdapter(
        onOpen = { entry -> openEntry(entry) },
        onShare = { entry -> shareEntry(entry) },
        onDelete = { entry -> confirmDelete(entry) }
    )

    private var pendingRun: PendingRun? = null
    private var askedNotificationPermission = false
    private var engineReady = false

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val storagePermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val run = pendingRun
            pendingRun = null
            if (granted && run != null) {
                submitQueue(run)
            } else if (!granted) {
                toast(getString(R.string.toast_storage_needed))
            }
        }

    private val cookiesPicker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) importCookies(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.toolbar.inflateMenu(R.menu.main_menu)
        binding.toolbar.setOnMenuItemClickListener { item ->
            if (item.itemId == R.id.action_update_ytdlp) {
                updateYoutubeDL()
                true
            } else {
                false
            }
        }

        setupLists()
        setupFormatSpinner()
        setupActions()
        refreshCookiesLabel()
        observeState()
    }

    private fun setupLists() {
        binding.queueList.layoutManager = LinearLayoutManager(this)
        binding.queueList.adapter = queueAdapter
        binding.queueList.itemAnimator = null
        binding.historyList.layoutManager = LinearLayoutManager(this)
        binding.historyList.adapter = historyAdapter
        binding.historyList.itemAnimator = null
    }

    private fun setupFormatSpinner() {
        val adapter = ArrayAdapter(
            this,
            R.layout.item_spinner,
            DownloadFormat.labels
        )
        adapter.setDropDownViewResource(R.layout.item_spinner_dropdown)
        binding.formatSpinner.adapter = adapter
    }

    private fun setupActions() {
        binding.pasteButton.setOnClickListener { pasteFromClipboard() }
        binding.downloadButton.setOnClickListener { onDownloadClicked() }
        binding.retryEngineButton.setOnClickListener { Engine.retry(applicationContext) }
        binding.urlInput.doAfterTextChanged { updateDownloadButtonState() }
        binding.chooseCookiesButton.setOnClickListener {
            cookiesPicker.launch(arrayOf("text/plain", "text/*", "application/octet-stream"))
        }
        binding.clearCookiesButton.setOnClickListener { clearCookies() }
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    DownloadStore.queue.collect { tasks ->
                        queueAdapter.submitList(tasks)
                        binding.queueEmpty.isVisible = tasks.isEmpty()
                    }
                }
                launch {
                    DownloadStore.history.collect { entries ->
                        historyAdapter.submitList(entries)
                        binding.historyEmpty.isVisible = entries.isEmpty()
                    }
                }
                launch {
                    DownloadStore.engine.collect { state ->
                        when (state) {
                            is EngineState.Loading -> {
                                engineReady = false
                                binding.retryEngineButton.isVisible = false
                                binding.engineStatus.text = getString(R.string.engine_loading)
                                updateDownloadButtonState()
                            }
                            is EngineState.Ready -> {
                                engineReady = true
                                binding.retryEngineButton.isVisible = false
                                binding.engineStatus.text =
                                    getString(R.string.engine_ready, state.ytdlpVersion)
                                updateDownloadButtonState()
                            }
                            is EngineState.Error -> {
                                engineReady = false
                                binding.retryEngineButton.isVisible = true
                                binding.engineStatus.text =
                                    getString(R.string.engine_error_detail, state.message)
                                updateDownloadButtonState()
                            }
                        }
                    }
                }
            }
        }
    }

    private fun updateDownloadButtonState() {
        val hasValidUrl = parseUrls(binding.urlInput.text?.toString().orEmpty())
            .valid.isNotEmpty()
        binding.downloadButton.isEnabled = engineReady && hasValidUrl
    }

    private fun pasteFromClipboard() {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = clipboard.primaryClip
            ?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)
            ?.coerceToText(this)
            ?.toString()
            ?.trim()
            .orEmpty()
        if (text.isEmpty()) {
            toast(getString(R.string.toast_clipboard_empty))
            return
        }
        binding.urlInput.setText(text)
        binding.urlInput.setSelection(binding.urlInput.text?.length ?: 0)
    }

    private fun onDownloadClicked() {
        if (!engineReady) {
            toast(getString(R.string.toast_engine_not_ready))
            return
        }
        val parsed = parseUrls(binding.urlInput.text?.toString().orEmpty())
        if (parsed.valid.isEmpty()) {
            if (parsed.invalid.isNotEmpty()) {
                toast(getString(R.string.invalid_links, parsed.invalid.first()))
            } else {
                toast(getString(R.string.toast_url_empty))
            }
            return
        }
        if (parsed.invalid.isNotEmpty()) {
            toast(getString(R.string.invalid_links, parsed.invalid.first()))
        }

        val run = PendingRun(
            urls = parsed.valid,
            format = DownloadFormat.fromPosition(binding.formatSpinner.selectedItemPosition),
            allowPlaylist = binding.playlistSwitch.isChecked
        )

        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingRun = run
            storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !askedNotificationPermission &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            askedNotificationPermission = true
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        submitQueue(run)
    }

    private fun submitQueue(run: PendingRun) {
        val cookiesPath = cookiesFile().takeIf { it.isFile }?.absolutePath
        run.urls.forEach { url ->
            DownloadStore.enqueue(url, run.format, run.allowPlaylist, cookiesPath)
        }
        binding.urlInput.setText("")
        toast(getString(R.string.queue_added, run.urls.size))
        ContextCompat.startForegroundService(
            this,
            Intent(this, DownloadService::class.java)
        )
    }

    private fun parseUrls(text: String): ParsedUrls {
        val raw = URL_REGEX.findAll(text).map { it.value }.toList()
        val valid = LinkedHashSet<String>()
        val invalid = mutableListOf<String>()
        raw.forEach { candidate ->
            val trimmed = candidate.trimEnd { it in TRAILING_PUNCTUATION }
            if (isValidUrl(trimmed)) valid.add(trimmed) else invalid.add(trimmed)
        }
        return ParsedUrls(valid.toList(), invalid)
    }

    private fun isValidUrl(url: String): Boolean {
        return runCatching {
            val uri = Uri.parse(url)
            (uri.scheme == "http" || uri.scheme == "https") &&
                !uri.host.isNullOrBlank()
        }.getOrDefault(false)
    }

    private fun updateYoutubeDL() {
        if (!engineReady) {
            toast(getString(R.string.toast_engine_not_ready))
            return
        }
        toast(getString(R.string.toast_update_running))
        Engine.updateYoutubeDL(this) { result ->
            result.onSuccess { toast(it) }
                .onFailure { error ->
                    toast(
                        getString(
                            R.string.update_failed,
                            error.message ?: error.javaClass.simpleName
                        )
                    )
                }
        }
    }

    private fun cookiesFile(): File = File(filesDir, "cookies.txt")

    private fun refreshCookiesLabel() {
        val file = cookiesFile()
        if (file.isFile) {
            binding.cookiesLabel.text =
                getString(R.string.cookies_active_size, formatBytes(file.length()))
            binding.clearCookiesButton.isVisible = true
        } else {
            binding.cookiesLabel.setText(R.string.cookies_label_none)
            binding.clearCookiesButton.isVisible = false
        }
    }

    private fun importCookies(uri: Uri) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = contentResolver.openInputStream(uri)?.use { input ->
                        val output = ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            if (output.size() + read > MAX_COOKIES_BYTES) {
                                throw IOException("Berkas cookies terlalu besar")
                            }
                            output.write(buffer, 0, read)
                        }
                        output.toByteArray()
                    } ?: throw IOException("Tidak dapat membaca berkas")
                    val text = bytes.toString(Charsets.UTF_8)
                    if (text.isBlank()) throw IOException("Berkas cookies kosong")
                    if (text.trimStart().startsWith("[")) {
                        throw IOException("Gunakan format Netscape cookies.txt")
                    }
                    val destination = cookiesFile()
                    val temporary = File(filesDir, "cookies.txt.tmp")
                    temporary.writeBytes(bytes)
                    if (!temporary.renameTo(destination)) {
                        destination.writeBytes(bytes)
                        temporary.delete()
                    }
                }
            }
            result.onSuccess {
                refreshCookiesLabel()
                toast(getString(R.string.toast_cookies_saved))
            }.onFailure { error ->
                toast(getString(R.string.toast_cookies_failed))
            }
        }
    }

    private fun clearCookies() {
        val file = cookiesFile()
        if (file.exists() && !file.delete()) {
            toast(getString(R.string.toast_cookies_failed))
            return
        }
        refreshCookiesLabel()
        toast(getString(R.string.toast_cookies_removed))
    }

    private fun resolveShareUri(entry: HistoryEntry): Uri {
        return if (entry.isContentUri) {
            Uri.parse(entry.uri)
        } else {
            FileProvider.getUriForFile(
                this,
                "$packageName.fileprovider",
                File(entry.uri)
            )
        }
    }

    private fun openEntry(entry: HistoryEntry) {
        val uri = runCatching { resolveShareUri(entry) }.getOrNull()
        if (uri == null) {
            toast(getString(R.string.toast_file_missing))
            return
        }
        val mime = entry.mime.takeIf { it.isNotBlank() }
            ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(
                uri.toString().substringAfterLast('.', "").lowercase()
            )
            ?: "*/*"
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            toast(getString(R.string.toast_no_file_handler))
        } catch (e: SecurityException) {
            toast(getString(R.string.toast_file_missing))
        }
    }

    private fun shareEntry(entry: HistoryEntry) {
        val uri = runCatching { resolveShareUri(entry) }.getOrNull()
        if (uri == null) {
            toast(getString(R.string.toast_file_missing))
            return
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = entry.mime.takeIf { it.isNotBlank() } ?: "*/*"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newUri(contentResolver, entry.title, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(Intent.createChooser(intent, getString(R.string.share_chooser)))
        } catch (e: ActivityNotFoundException) {
            toast(getString(R.string.toast_no_file_handler))
        }
    }

    private fun confirmDelete(entry: HistoryEntry) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.delete_title)
            .setMessage(R.string.delete_message)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.delete_confirm) { _, _ ->
                lifecycleScope.launch {
                    val removed = withContext(Dispatchers.IO) {
                        MediaExporter.delete(this@MainActivity, entry)
                    }
                    if (removed) {
                        DownloadStore.removeHistory(entry.id)
                    } else {
                        toast(getString(R.string.toast_delete_failed))
                    }
                }
            }
            .show()
    }

    private fun toast(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    private data class PendingRun(
        val urls: List<String>,
        val format: DownloadFormat,
        val allowPlaylist: Boolean
    )

    private data class ParsedUrls(
        val valid: List<String>,
        val invalid: List<String>
    )

    companion object {
        private const val MAX_COOKIES_BYTES = 5 * 1024 * 1024
        private const val TRAILING_PUNCTUATION = ".,;:!?)]}\"'"
        private val URL_REGEX = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)
    }
}
