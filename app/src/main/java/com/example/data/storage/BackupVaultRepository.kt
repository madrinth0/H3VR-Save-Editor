package com.example.data.storage

import android.content.Context
import android.net.Uri
import com.example.data.codec.JsonAstCodec
import com.example.data.codec.JsonNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class BackupSnapshot(
    val id: String,
    val profileId: String,
    val profileTitle: String,
    val label: String,
    val summary: String,
    val createdAtEpochMs: Long,
    val fileCount: Int,
    val sizeBytes: Long,
    val zipFilePath: String,
    val isAutomatic: Boolean
)

/**
 * Manages local ZIP snapshots of H3VR2 profiles in app-private storage so players can
 * checkpoint their gear before Facility runs and restore in one tap directly on the headset.
 */
class BackupVaultRepository(
    private val context: Context,
    private val safRepository: SafSaveRepository
) {
    private val vaultRoot: File
        get() = File(context.filesDir, "vendos_backups").apply { mkdirs() }

    suspend fun listBackups(): List<BackupSnapshot> = withContext(Dispatchers.IO) {
        val dir = vaultRoot
        val zipFiles = dir.listFiles { f -> f.isFile && f.name.endsWith(".zip") } ?: return@withContext emptyList()
        zipFiles.mapNotNull { zipFile ->
            val metaFile = File(dir, "${zipFile.nameWithoutExtension}.meta.json")
            readSnapshotMeta(zipFile, metaFile)
        }.sortedByDescending { it.createdAtEpochMs }
    }

    suspend fun createSnapshot(
        profile: ProfileDescriptor,
        entries: List<RawProfileEntry>,
        label: String,
        summary: String,
        isAutomatic: Boolean
    ): BackupSnapshot = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(now))
        val safeProfile = profile.id.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        val id = "${safeProfile}_${stamp}_${now % 1000}"
        val zipFile = File(vaultRoot, "$id.zip")
        val metaFile = File(vaultRoot, "$id.meta.json")

        var count = 0
        ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
            for (entry in entries) {
                val rawBytes = safRepository.readBytes(Uri.parse(entry.documentUriString))
                zos.putNextEntry(ZipEntry(entry.relativePath))
                zos.write(rawBytes)
                zos.closeEntry()
                count++
            }
        }

        val snapshot = BackupSnapshot(
            id = id,
            profileId = profile.id,
            profileTitle = profile.displayTitle,
            label = label.ifBlank { if (isAutomatic) "Auto Pre-Save Backup" else "Raid Checkpoint" },
            summary = summary,
            createdAtEpochMs = now,
            fileCount = count,
            sizeBytes = zipFile.length(),
            zipFilePath = zipFile.absolutePath,
            isAutomatic = isAutomatic
        )
        writeSnapshotMeta(snapshot, metaFile)
        snapshot
    }

    suspend fun readSnapshotContents(snapshot: BackupSnapshot): Map<String, ByteArray> = withContext(Dispatchers.IO) {
        val zipFile = File(snapshot.zipFilePath)
        val out = linkedMapOf<String, ByteArray>()
        ZipInputStream(FileInputStream(zipFile)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    // Guard against zip slip path traversal
                    val cleanName = entry.name.replace('\\', '/').trimStart('/')
                    if (!cleanName.contains("..")) {
                        val buffer = ByteArrayOutputStream()
                        zis.copyTo(buffer)
                        out[cleanName] = buffer.toByteArray()
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        out
    }

    suspend fun deleteSnapshot(snapshot: BackupSnapshot) = withContext(Dispatchers.IO) {
        val zipFile = File(snapshot.zipFilePath)
        val metaFile = File(vaultRoot, "${zipFile.nameWithoutExtension}.meta.json")
        zipFile.delete()
        metaFile.delete()
    }

    suspend fun exportSnapshot(snapshot: BackupSnapshot, destinationUri: Uri) = withContext(Dispatchers.IO) {
        val bytes = File(snapshot.zipFilePath).readBytes()
        safRepository.exportBytes(destinationUri, bytes)
    }

    suspend fun importSnapshot(sourceUri: Uri, targetProfileId: String, targetProfileTitle: String): BackupSnapshot =
        withContext(Dispatchers.IO) {
            val bytes = safRepository.readBytes(sourceUri)
            val now = System.currentTimeMillis()
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(now))
            val safeProfile = targetProfileId.replace(Regex("[^a-zA-Z0-9_-]"), "_")
            val id = "import_${safeProfile}_$stamp"
            val zipFile = File(vaultRoot, "$id.zip")
            val metaFile = File(vaultRoot, "$id.meta.json")
            zipFile.writeBytes(bytes)

            var fileCount = 0
            ZipInputStream(FileInputStream(zipFile)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) fileCount++
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
            if (fileCount == 0) {
                zipFile.delete()
                throw IllegalArgumentException("Selected archive contains no save files.")
            }

            val displayName = safRepository.resolveDisplayName(sourceUri).removeSuffix(".zip")
            val snapshot = BackupSnapshot(
                id = id,
                profileId = targetProfileId,
                profileTitle = targetProfileTitle,
                label = displayName.ifBlank { "Imported Backup" },
                summary = "Imported ZIP ($fileCount files)",
                createdAtEpochMs = now,
                fileCount = fileCount,
                sizeBytes = zipFile.length(),
                zipFilePath = zipFile.absolutePath,
                isAutomatic = false
            )
            writeSnapshotMeta(snapshot, metaFile)
            snapshot
        }

    private fun writeSnapshotMeta(snapshot: BackupSnapshot, metaFile: File) {
        val obj = JsonNode.Obj(
            linkedMapOf(
                "id" to JsonNode.Str(snapshot.id),
                "profileId" to JsonNode.Str(snapshot.profileId),
                "profileTitle" to JsonNode.Str(snapshot.profileTitle),
                "label" to JsonNode.Str(snapshot.label),
                "summary" to JsonNode.Str(snapshot.summary),
                "createdAtEpochMs" to JsonNode.Num.ofLong(snapshot.createdAtEpochMs),
                "fileCount" to JsonNode.Num.ofLong(snapshot.fileCount.toLong()),
                "isAutomatic" to JsonNode.Bool(snapshot.isAutomatic)
            )
        )
        metaFile.writeText(JsonAstCodec.serialize(obj, pretty = true))
    }

    private fun readSnapshotMeta(zipFile: File, metaFile: File): BackupSnapshot? {
        return runCatching {
            if (metaFile.exists()) {
                val obj = JsonAstCodec.parse(metaFile.readText()) as? JsonNode.Obj
                if (obj != null) {
                    return@runCatching BackupSnapshot(
                        id = (obj.entries["id"] as? JsonNode.Str)?.value ?: zipFile.nameWithoutExtension,
                        profileId = (obj.entries["profileId"] as? JsonNode.Str)?.value ?: "Profile0",
                        profileTitle = (obj.entries["profileTitle"] as? JsonNode.Str)?.value ?: "Profile",
                        label = (obj.entries["label"] as? JsonNode.Str)?.value ?: zipFile.nameWithoutExtension,
                        summary = (obj.entries["summary"] as? JsonNode.Str)?.value ?: "",
                        createdAtEpochMs = (obj.entries["createdAtEpochMs"] as? JsonNode.Num)?.asLongOrNull()
                            ?: zipFile.lastModified(),
                        fileCount = (obj.entries["fileCount"] as? JsonNode.Num)?.asLongOrNull()?.toInt() ?: 0,
                        sizeBytes = zipFile.length(),
                        zipFilePath = zipFile.absolutePath,
                        isAutomatic = (obj.entries["isAutomatic"] as? JsonNode.Bool)?.value ?: false
                    )
                }
            }
            BackupSnapshot(
                id = zipFile.nameWithoutExtension,
                profileId = "Profile0",
                profileTitle = "Saved Profile",
                label = zipFile.nameWithoutExtension,
                summary = "Local ZIP archive",
                createdAtEpochMs = zipFile.lastModified(),
                fileCount = 0,
                sizeBytes = zipFile.length(),
                zipFilePath = zipFile.absolutePath,
                isAutomatic = false
            )
        }.getOrNull()
    }
}
