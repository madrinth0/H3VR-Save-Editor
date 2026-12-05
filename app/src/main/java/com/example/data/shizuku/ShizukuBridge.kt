package com.example.data.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import com.example.BuildConfig
import com.example.shizuku.IH3vrFileService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.io.ByteArrayOutputStream
import java.io.IOException

enum class ShizukuStatus {
    NOT_INSTALLED,
    NOT_RUNNING,
    PERMISSION_REQUIRED,
    READY
}

data class ShizukuDirEntry(
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long
)

/**
 * Manages Shizuku binder lifecycle, permission requests, and chunked IPC file operations
 * against H3vrShizukuFileService.
 */
class ShizukuBridge(private val context: Context) {

    private val bridgeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _status = MutableStateFlow(ShizukuStatus.NOT_RUNNING)
    val status: StateFlow<ShizukuStatus> = _status.asStateFlow()

    @Volatile
    private var service: IH3vrFileService? = null

    @Volatile
    private var pendingBind: CompletableDeferred<IH3vrFileService?>? = null
    private val bindMutex = Mutex()
    private var onPermissionResultCallback: ((Boolean) -> Unit)? = null

    private val userServiceArgs: Shizuku.UserServiceArgs by lazy {
        Shizuku.UserServiceArgs(
            ComponentName(BuildConfig.APPLICATION_ID, H3vrShizukuFileService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix("h3vr_fs")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
            .tag("vendos_h3vr_fs")
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            bridgeScope.launch {
                val svc = if (binder != null && runCatching { binder.pingBinder() }.getOrDefault(false)) {
                    IH3vrFileService.Stub.asInterface(binder)
                } else {
                    null
                }
                service = svc
                pendingBind?.complete(svc)
                pendingBind = null
                refreshStatus()
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            pendingBind?.complete(null)
            pendingBind = null
            bridgeScope.launch { refreshStatus() }
        }
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        bridgeScope.launch { refreshStatus() }
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        service = null
        bridgeScope.launch { refreshStatus() }
    }

    private val permissionResultListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == SHIZUKU_PERMISSION_REQUEST_CODE) {
            val granted = grantResult == PackageManager.PERMISSION_GRANTED
            bridgeScope.launch {
                refreshStatus()
                onPermissionResultCallback?.invoke(granted)
            }
        }
    }

    init {
        runCatching {
            Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
            Shizuku.addBinderDeadListener(binderDeadListener)
            Shizuku.addRequestPermissionResultListener(permissionResultListener)
        }
        bridgeScope.launch { refreshStatus() }
    }

    fun setOnPermissionResult(callback: (Boolean) -> Unit) {
        onPermissionResultCallback = callback
    }

    fun isShizukuAppInstalled(): Boolean {
        return runCatching {
            context.packageManager.getPackageInfo("moe.shizuku.privileged.api", 0)
            true
        }.getOrDefault(false)
    }

    suspend fun refreshStatusAsync(): ShizukuStatus = withContext(Dispatchers.IO) {
        refreshStatus()
    }

    fun refreshStatus(): ShizukuStatus {
        val next = runCatching {
            if (!Shizuku.pingBinder()) {
                if (isShizukuAppInstalled()) ShizukuStatus.NOT_RUNNING else ShizukuStatus.NOT_INSTALLED
            } else if (Shizuku.isPreV11()) {
                ShizukuStatus.NOT_RUNNING
            } else if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                ShizukuStatus.READY
            } else {
                ShizukuStatus.PERMISSION_REQUIRED
            }
        }.getOrElse {
            if (isShizukuAppInstalled()) ShizukuStatus.NOT_RUNNING else ShizukuStatus.NOT_INSTALLED
        }
        _status.value = next
        return next
    }

    suspend fun requestPermissionAsync(): Boolean = withContext(Dispatchers.IO) {
        val current = refreshStatus()
        if (current == ShizukuStatus.READY) return@withContext true
        if (current != ShizukuStatus.PERMISSION_REQUIRED) return@withContext false
        runCatching {
            Shizuku.requestPermission(SHIZUKU_PERMISSION_REQUEST_CODE)
            true
        }.getOrDefault(false)
    }

    suspend fun ensureConnected(): IH3vrFileService? = withContext(Dispatchers.IO) {
        if (refreshStatus() != ShizukuStatus.READY) return@withContext null
        service?.takeIf { runCatching { it.asBinder().pingBinder() }.getOrDefault(false) }?.let {
            return@withContext it
        }

        bindMutex.withLock {
            service?.takeIf { runCatching { it.asBinder().pingBinder() }.getOrDefault(false) }?.let {
                return@withLock it
            }
            val deferred = CompletableDeferred<IH3vrFileService?>()
            pendingBind = deferred
            try {
                Shizuku.bindUserService(userServiceArgs, serviceConnection)
                withTimeoutOrNull(4_500L) { deferred.await() }
            } catch (_: Throwable) {
                null
            } finally {
                if (pendingBind === deferred) {
                    pendingBind = null
                }
            }
        }
    }

    suspend fun exists(path: String): Boolean = withContext(Dispatchers.IO) {
        val svc = ensureConnected() ?: return@withContext false
        runCatching { svc.exists(path) }.getOrDefault(false)
    }

    suspend fun isDirectory(path: String): Boolean = withContext(Dispatchers.IO) {
        val svc = ensureConnected() ?: return@withContext false
        runCatching { svc.isDirectory(path) }.getOrDefault(false)
    }

    suspend fun listEntries(dirPath: String): List<ShizukuDirEntry> = withContext(Dispatchers.IO) {
        val svc = ensureConnected() ?: return@withContext emptyList()
        val raw = runCatching { svc.listEntries(dirPath) }.getOrNull() ?: return@withContext emptyList()
        raw.mapNotNull { line ->
            val firstPipe = line.indexOf('|')
            val lastPipe = line.lastIndexOf('|')
            if (firstPipe <= 0 || lastPipe <= firstPipe) return@mapNotNull null
            val kind = line.substring(0, firstPipe)
            val name = line.substring(firstPipe + 1, lastPipe)
            val size = line.substring(lastPipe + 1).toLongOrNull() ?: 0L
            ShizukuDirEntry(
                name = name,
                isDirectory = kind == "D",
                sizeBytes = size
            )
        }
    }

    suspend fun readFileBytes(path: String): ByteArray = withContext(Dispatchers.IO) {
        val svc = ensureConnected() ?: throw IOException("Shizuku service is not connected.")
        val totalSize = svc.getFileSize(path)
        if (totalSize < 0L) throw IOException("File not found via Shizuku: $path")
        if (totalSize == 0L) return@withContext ByteArray(0)

        val out = ByteArrayOutputStream(totalSize.toInt().coerceAtLeast(1024))
        var offset = 0L
        while (offset < totalSize) {
            val chunk = svc.readFileChunk(path, offset, CHUNK_SIZE_BYTES)
                ?: throw IOException("Failed reading chunk at offset $offset for $path")
            if (chunk.isEmpty()) break
            out.write(chunk)
            offset += chunk.size
        }
        out.toByteArray()
    }

    suspend fun writeFileBytes(
        path: String,
        bytes: ByteArray,
        requireGzip: Boolean = false
    ) = withContext(Dispatchers.IO) {
        val svc = ensureConnected() ?: throw IOException("Shizuku service is not connected.")
        if (!svc.ensureParentDirs(path)) {
            throw IOException("Could not create parent folders via Shizuku for $path")
        }
        val stageId = "${System.currentTimeMillis()}_${path.hashCode().toUInt().toString(16)}"
        if (bytes.isEmpty()) {
            if (!svc.stageWriteChunk(stageId, ByteArray(0), false)) {
                throw IOException("Failed staging empty file via Shizuku: $path")
            }
        } else {
            var offset = 0
            while (offset < bytes.size) {
                val end = minOf(offset + CHUNK_SIZE_BYTES, bytes.size)
                val slice = bytes.copyOfRange(offset, end)
                val ok = svc.stageWriteChunk(stageId, slice, offset > 0)
                if (!ok) throw IOException("Failed staging chunk at $offset for $path")
                offset = end
            }
        }
        val commitResult = svc.commitStagedFile(stageId, path, bytes.size.toLong(), requireGzip).orEmpty()
        if (commitResult != "OK") {
            val detail = commitResult.removePrefix("ERR:").trim().ifBlank { "Commit failed" }
            throw IOException("Verified save write failed for $path: $detail")
        }
    }

    suspend fun isPackageRunning(packageName: String): Boolean = withContext(Dispatchers.IO) {
        val svc = ensureConnected() ?: return@withContext false
        runCatching { svc.isPackageRunning(packageName) }.getOrDefault(false)
    }

    suspend fun forceStopPackage(packageName: String): Boolean = withContext(Dispatchers.IO) {
        val svc = ensureConnected() ?: return@withContext false
        runCatching { svc.forceStopPackage(packageName) }.getOrDefault(false)
    }

    /**
     * Stages a SHA-256 verified update APK into /data/local/tmp/ via Shizuku chunked IPC
     * and installs it directly with `pm install -r -d` (works cleanly on Meta Quest Horizon OS
     * without requiring the missing "Install unknown apps" system settings screen).
     * Returns null on success, or an error message on failure.
     */
    suspend fun installApkViaShizuku(localApkFile: java.io.File): String? = withContext(Dispatchers.IO) {
        val svc = ensureConnected() ?: return@withContext "Shizuku service is not connected."
        if (!localApkFile.isFile || localApkFile.length() <= 0L) {
            return@withContext "Downloaded APK file is missing."
        }
        val stagedPath = "/data/local/tmp/vendos_update.apk"
        try {
            localApkFile.inputStream().use { input ->
                val buffer = ByteArray(CHUNK_SIZE_BYTES)
                var firstChunk = true
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    val slice = if (read == buffer.size) buffer else buffer.copyOf(read)
                    val ok = svc.writeFileChunk(stagedPath, slice, !firstChunk)
                    if (!ok) return@withContext "Failed staging update APK via Shizuku."
                    firstChunk = false
                }
            }
            val result = svc.installApkFromTempPath(stagedPath).orEmpty()
            if (result == "OK") null else result.removePrefix("ERR:").trim().ifBlank { "Shizuku install failed." }
        } catch (e: Exception) {
            e.message ?: "Shizuku install failed."
        }
    }

    fun close() {
        bridgeScope.cancel()
        runCatching {
            Shizuku.removeBinderReceivedListener(binderReceivedListener)
            Shizuku.removeBinderDeadListener(binderDeadListener)
            Shizuku.removeRequestPermissionResultListener(permissionResultListener)
            if (service != null) {
                Shizuku.unbindUserService(userServiceArgs, serviceConnection, true)
            }
        }
        service = null
    }

    companion object {
        private const val SHIZUKU_PERMISSION_REQUEST_CODE = 4201
        private const val CHUNK_SIZE_BYTES = 256 * 1024 // Safe well below Android Binder 1MB limit
    }
}
