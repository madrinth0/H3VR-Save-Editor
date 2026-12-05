package com.example.data.shizuku

import android.content.Context
import android.system.Os
import androidx.annotation.Keep
import com.example.shizuku.IH3vrFileService
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import kotlin.system.exitProcess

/**
 * Privileged Shizuku UserService running under shell (UID 2000) or root (UID 0).
 * Directly reads and writes /storage/emulated/0/Android/data/com.rustltd.h3vr2/files/SaveData/
 * on Meta Quest / Android 12-15 without needing the system Files app or an ADB PC tether.
 */
@Keep
class H3vrShizukuFileService : IH3vrFileService.Stub {

    @Keep
    constructor() : super()

    @Keep
    @Suppress("UNUSED_PARAMETER")
    constructor(context: Context) : super()

    override fun destroy() {
        exitProcess(0)
    }

    override fun exists(path: String): Boolean {
        return runCatching { File(path).exists() }.getOrDefault(false)
    }

    override fun isDirectory(path: String): Boolean {
        return runCatching { File(path).isDirectory }.getOrDefault(false)
    }

    override fun getFileSize(path: String): Long {
        return runCatching {
            val f = File(path)
            if (f.isFile) f.length() else -1L
        }.getOrDefault(-1L)
    }

    override fun listEntries(dirPath: String): Array<String> {
        val dir = File(dirPath)
        val children = runCatching { dir.listFiles() }.getOrNull() ?: return emptyArray()
        return children.map { child ->
            val kind = if (child.isDirectory) "D" else "F"
            val size = if (child.isFile) child.length() else 0L
            "$kind|${child.name}|$size"
        }.toTypedArray()
    }

    override fun readFileChunk(path: String, offset: Long, length: Int): ByteArray? {
        return runCatching {
            val file = File(path)
            if (!file.isFile) return null
            val remaining = (file.length() - offset).coerceAtLeast(0L)
            val toRead = minOf(remaining, length.toLong()).toInt()
            if (toRead <= 0) return ByteArray(0)
            val buffer = ByteArray(toRead)
            RandomAccessFile(file, "r").use { raf ->
                raf.seek(offset)
                var readTotal = 0
                while (readTotal < toRead) {
                    val r = raf.read(buffer, readTotal, toRead - readTotal)
                    if (r <= 0) break
                    readTotal += r
                }
                if (readTotal == toRead) buffer else buffer.copyOf(readTotal)
            }
        }.getOrNull()
    }

    override fun writeFileChunk(path: String, data: ByteArray?, append: Boolean): Boolean {
        val bytes = data ?: ByteArray(0)
        return runCatching {
            val file = File(path)
            file.parentFile?.mkdirs()
            FileOutputStream(file, append).use { fos ->
                fos.write(bytes)
                fos.flush()
                runCatching { fos.fd.sync() }
            }
            true
        }.getOrDefault(false)
    }

    override fun stageWriteChunk(stageId: String, data: ByteArray?, append: Boolean): Boolean {
        if (!STAGE_ID_REGEX.matches(stageId)) return false
        val bytes = data ?: ByteArray(0)
        return runCatching {
            val staged = File(STAGE_DIR, "vendos_stage_$stageId.tmp")
            staged.parentFile?.mkdirs()
            FileOutputStream(staged, append).use { fos ->
                fos.write(bytes)
                fos.flush()
            }
            true
        }.getOrDefault(false)
    }

    override fun commitStagedFile(
        stageId: String,
        targetPath: String,
        expectedSize: Long,
        requireGzip: Boolean
    ): String {
        if (!STAGE_ID_REGEX.matches(stageId)) return "ERR: Invalid staging identifier."
        val staged = File(STAGE_DIR, "vendos_stage_$stageId.tmp")
        return try {
            if (!staged.isFile) {
                return "ERR: Staged save file missing."
            }
            val actualStagedSize = staged.length()
            if (actualStagedSize != expectedSize) {
                return "ERR: Staged byte count mismatch ($actualStagedSize vs expected $expectedSize)."
            }
            val payload = staged.readBytes()
            if (payload.size.toLong() != expectedSize) {
                return "ERR: Incomplete read of staged save file."
            }
            if (requireGzip) {
                if (payload.size < 18 || payload[0] != 0x1F.toByte() || payload[1] != 0x8B.toByte()) {
                    return "ERR: Refused write — invalid GZIP header in staged save."
                }
            }
            val target = File(targetPath)
            target.parentFile?.mkdirs()
            // Overwrite the existing inode in one complete write + fsync so FUSE ownership is preserved
            // and no stray .tmp files are ever created inside H3VR2's SaveData directory.
            FileOutputStream(target, false).use { fos ->
                fos.write(payload)
                fos.flush()
                runCatching { fos.fd.sync() }
            }
            val finalSize = target.length()
            if (finalSize != expectedSize) {
                return "ERR: Post-write size verification failed ($finalSize vs expected $expectedSize)."
            }
            makeWorldReadWrite(targetPath)
            "OK"
        } catch (e: Exception) {
            "ERR: ${e.message ?: "Atomic save commit failed"}"
        } finally {
            runCatching { staged.delete() }
        }
    }

    override fun ensureParentDirs(filePath: String): Boolean {
        return runCatching {
            val parent = File(filePath).parentFile ?: return true
            if (parent.exists()) parent.isDirectory else parent.mkdirs()
        }.getOrDefault(false)
    }

    override fun makeWorldReadWrite(filePath: String): Boolean {
        return runCatching {
            val file = File(filePath)
            file.setReadable(true, false)
            file.setWritable(true, false)
            runCatching { Os.chmod(filePath, 0x1B6) } // 0666 octal
            true
        }.getOrDefault(false)
    }

    override fun isPackageRunning(packageName: String): Boolean {
        if (!PACKAGE_NAME_REGEX.matches(packageName)) return false
        return runCatching {
            val proc = ProcessBuilder("pidof", packageName)
                .redirectErrorStream(true)
                .start()
            val out = proc.inputStream.bufferedReader().use { it.readText().trim() }
            val exitCode = proc.waitFor()
            exitCode == 0 && out.any { it.isDigit() }
        }.getOrDefault(false)
    }

    override fun forceStopPackage(packageName: String): Boolean {
        if (!PACKAGE_NAME_REGEX.matches(packageName)) return false
        return runCatching {
            val proc = ProcessBuilder("am", "force-stop", packageName)
                .redirectErrorStream(true)
                .start()
            proc.waitFor() == 0
        }.getOrDefault(false)
    }

    override fun installApkFromTempPath(tempApkPath: String): String {
        val file = File(tempApkPath)
        val canonical = runCatching { file.canonicalPath }.getOrNull() ?: return "ERR: Invalid APK path."
        if (!canonical.startsWith("/data/local/tmp/vendos_update") || !canonical.endsWith(".apk")) {
            return "ERR: Refused untrusted APK staging path."
        }
        if (!file.isFile || file.length() <= 0L) {
            return "ERR: Staged update APK not found."
        }
        return try {
            val proc = ProcessBuilder("pm", "install", "-r", "-d", canonical)
                .redirectErrorStream(true)
                .start()
            val output = proc.inputStream.bufferedReader().use { it.readText().trim() }
            val exitCode = proc.waitFor()
            runCatching { file.delete() }
            if (exitCode == 0 && output.contains("Success", ignoreCase = true)) {
                "OK"
            } else {
                "ERR: ${output.ifBlank { "pm install failed (exit $exitCode)" }}"
            }
        } catch (e: Exception) {
            runCatching { file.delete() }
            "ERR: ${e.message ?: "Shizuku pm install error"}"
        }
    }

    companion object {
        private const val STAGE_DIR = "/data/local/tmp"
        private val STAGE_ID_REGEX = Regex("^[a-zA-Z0-9_]+$")
        private val PACKAGE_NAME_REGEX = Regex("^[a-zA-Z0-9_]+(\\.[a-zA-Z0-9_]+)+$")
    }
}
