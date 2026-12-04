package com.example.data.storage

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.example.data.codec.GzipJsonCodec
import com.example.data.codec.LoadedSaveFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.Locale

data class ProfileDescriptor(
    val id: String,
    val displayTitle: String,
    val folderName: String,
    val treeUriString: String,
    val rootDocumentId: String
)

data class RawProfileEntry(
    val relativePath: String,
    val displayName: String,
    val documentUriString: String,
    val sizeBytes: Long
)

data class LoadedProfileBundle(
    val profile: ProfileDescriptor,
    val editableFiles: List<LoadedSaveFile>,
    val allEntries: List<RawProfileEntry>,
    val parseWarnings: List<String>
)

/**
 * Storage Access Framework (SAF) repository that reads and writes H3VR2 .json.gz save files
 * directly on the headset without requiring broad storage permissions or an ADB tether.
 */
class SafSaveRepository(private val context: Context) {

    private val resolver: ContentResolver get() = context.contentResolver

    fun buildH3vrInitialHintUri(): Uri {
        return DocumentsContract.buildDocumentUri(
            "com.android.externalstorage.documents",
            "primary:Android/data/com.rustltd.h3vr2/files/SaveData"
        )
    }

    fun takePersistablePermissions(uri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { resolver.takePersistableUriPermission(uri, flags) }
            .onFailure {
                runCatching {
                    resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
    }

    fun resolveDisplayName(uri: Uri): String {
        val fromQuery = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
        if (!fromQuery.isNullOrBlank()) return fromQuery

        val docId = runCatching {
            if (DocumentsContract.isTreeUri(uri)) {
                DocumentsContract.getTreeDocumentId(uri)
            } else {
                DocumentsContract.getDocumentId(uri)
            }
        }.getOrNull()

        return docId?.substringAfterLast('/')?.substringAfterLast(':')?.ifBlank { "SaveData" }
            ?: uri.lastPathSegment
            ?: "SaveData"
    }

    suspend fun discoverProfiles(treeUri: Uri): List<ProfileDescriptor> = withContext(Dispatchers.IO) {
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val rootName = rootDocId.substringAfterLast('/').substringAfterLast(':').ifBlank { "SaveData" }

        val topChildren = listChildren(treeUri, rootDocId)

        // If user selected ".../files", descend automatically into "SaveData" if present.
        val saveDataChild = topChildren.firstOrNull {
            it.isDirectory && it.name.equals("SaveData", ignoreCase = true)
        }
        val effectiveParentDocId = saveDataChild?.documentId ?: rootDocId
        val effectiveParentName = saveDataChild?.name ?: rootName
        val effectiveChildren = if (saveDataChild != null) {
            listChildren(treeUri, saveDataChild.documentId)
        } else {
            topChildren
        }

        val profileDirs = effectiveChildren
            .filter { it.isDirectory && PROFILE_REGEX.matches(it.name) }
            .sortedBy { extractProfileNumber(it.name) }

        if (profileDirs.isNotEmpty()) {
            profileDirs.map { dir ->
                val num = extractProfileNumber(dir.name)
                val slotLabel = if (num >= 0) "Slot ${num + 1} (${dir.name})" else dir.name
                ProfileDescriptor(
                    id = dir.name,
                    displayTitle = slotLabel,
                    folderName = dir.name,
                    treeUriString = treeUri.toString(),
                    rootDocumentId = dir.documentId
                )
            }
        } else {
            // User selected a specific Profile folder, footlong.base, or a custom save folder directly
            val num = extractProfileNumber(effectiveParentName)
            val title = if (num >= 0) "Slot ${num + 1} ($effectiveParentName)" else effectiveParentName
            listOf(
                ProfileDescriptor(
                    id = effectiveParentName,
                    displayTitle = title,
                    folderName = effectiveParentName,
                    treeUriString = treeUri.toString(),
                    rootDocumentId = effectiveParentDocId
                )
            )
        }
    }

    suspend fun loadProfile(profile: ProfileDescriptor): LoadedProfileBundle = withContext(Dispatchers.IO) {
        val treeUri = Uri.parse(profile.treeUriString)
        val allEntries = mutableListOf<RawProfileEntry>()
        collectFilesRecursive(treeUri, profile.rootDocumentId, "", allEntries)

        val editableFiles = mutableListOf<LoadedSaveFile>()
        val warnings = mutableListOf<String>()

        val sortedEntries = allEntries.sortedWith(
            compareByDescending<RawProfileEntry> {
                it.displayName.lowercase(Locale.US).contains("economy")
            }.thenBy { it.relativePath.lowercase(Locale.US) }
        )

        for (entry in sortedEntries) {
            val lower = entry.displayName.lowercase(Locale.US)
            if (lower.endsWith(".json.gz") || lower.endsWith(".json") || lower.endsWith(".gz")) {
                try {
                    val uri = Uri.parse(entry.documentUriString)
                    val bytes = readBytes(uri)
                    val decoded = GzipJsonCodec.decode(bytes)
                    editableFiles.add(
                        LoadedSaveFile(
                            relativePath = entry.relativePath,
                            displayName = entry.displayName,
                            documentUriString = entry.documentUriString,
                            root = decoded.root,
                            originalRoot = decoded.root,
                            isGzipped = decoded.wasGzipped,
                            rawByteSize = decoded.rawByteSize,
                            decodedTextSize = decoded.decodedTextSize,
                            originalPrettyPrinted = decoded.originalPrettyPrinted
                        )
                    )
                } catch (e: Exception) {
                    warnings.add("${entry.relativePath}: ${e.message ?: "Unreadable JSON archive"}")
                }
            }
        }

        LoadedProfileBundle(
            profile = profile,
            editableFiles = editableFiles,
            allEntries = sortedEntries,
            parseWarnings = warnings
        )
    }

    suspend fun loadSingleFile(fileUri: Uri): LoadedProfileBundle = withContext(Dispatchers.IO) {
        val name = resolveDisplayName(fileUri)
        val bytes = readBytes(fileUri)
        val decoded = GzipJsonCodec.decode(bytes)
        val entry = RawProfileEntry(
            relativePath = name,
            displayName = name,
            documentUriString = fileUri.toString(),
            sizeBytes = bytes.size.toLong()
        )
        val loaded = LoadedSaveFile(
            relativePath = name,
            displayName = name,
            documentUriString = fileUri.toString(),
            root = decoded.root,
            originalRoot = decoded.root,
            isGzipped = decoded.wasGzipped,
            rawByteSize = decoded.rawByteSize,
            decodedTextSize = decoded.decodedTextSize,
            originalPrettyPrinted = decoded.originalPrettyPrinted
        )
        val profile = ProfileDescriptor(
            id = "single_file",
            displayTitle = name,
            folderName = "SingleFile",
            treeUriString = "",
            rootDocumentId = ""
        )
        LoadedProfileBundle(
            profile = profile,
            editableFiles = listOf(loaded),
            allEntries = listOf(entry),
            parseWarnings = emptyList()
        )
    }

    suspend fun saveFile(file: LoadedSaveFile): Int = withContext(Dispatchers.IO) {
        val uri = Uri.parse(file.documentUriString)
        val encoded = GzipJsonCodec.encode(
            node = file.root,
            compressAsGzip = file.isGzipped,
            pretty = file.originalPrettyPrinted
        )
        writeBytes(uri, encoded)
        encoded.size
    }

    suspend fun exportBytes(destinationUri: Uri, bytes: ByteArray) = withContext(Dispatchers.IO) {
        writeBytes(destinationUri, bytes)
    }

    suspend fun readBytes(uri: Uri): ByteArray = withContext(Dispatchers.IO) {
        resolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IOException("Unable to open input stream for $uri")
    }

    suspend fun writeBytes(uri: Uri, bytes: ByteArray) = withContext(Dispatchers.IO) {
        val stream = runCatching { resolver.openOutputStream(uri, "wt") }.getOrNull()
            ?: resolver.openOutputStream(uri, "w")
            ?: throw IOException("Unable to open output stream for $uri (read-only permissions?)")
        stream.use { out ->
            out.write(bytes)
            out.flush()
        }
    }

    /**
     * Writes a map of relativePath -> raw bytes back into a linked SAF profile directory,
     * creating missing subdirectories or files as needed.
     */
    suspend fun restoreFilesToProfile(
        profile: ProfileDescriptor,
        filesByRelativePath: Map<String, ByteArray>
    ): Int = withContext(Dispatchers.IO) {
        if (profile.treeUriString.isBlank()) {
            throw IOException("Single-file mode cannot restore a full profile snapshot. Link a SaveData folder first.")
        }
        val treeUri = Uri.parse(profile.treeUriString)
        var restoredCount = 0

        for ((relativePath, bytes) in filesByRelativePath) {
            val parts = relativePath.split('/').filter { it.isNotBlank() }
            if (parts.isEmpty()) continue

            var currentParentDocId = profile.rootDocumentId
            for (dirIndex in 0 until parts.lastIndex) {
                val dirName = parts[dirIndex]
                val existingDir = listChildren(treeUri, currentParentDocId)
                    .firstOrNull { it.isDirectory && it.name == dirName }
                currentParentDocId = if (existingDir != null) {
                    existingDir.documentId
                } else {
                    val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, currentParentDocId)
                    val createdUri = DocumentsContract.createDocument(
                        resolver,
                        parentUri,
                        DocumentsContract.Document.MIME_TYPE_DIR,
                        dirName
                    ) ?: throw IOException("Failed to create folder '$dirName' in profile")
                    DocumentsContract.getDocumentId(createdUri)
                }
            }

            val fileName = parts.last()
            val existingFile = listChildren(treeUri, currentParentDocId)
                .firstOrNull { !it.isDirectory && it.name == fileName }
            val targetUri = if (existingFile != null) {
                DocumentsContract.buildDocumentUriUsingTree(treeUri, existingFile.documentId)
            } else {
                val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, currentParentDocId)
                val mime = when {
                    fileName.endsWith(".gz", ignoreCase = true) -> "application/gzip"
                    fileName.endsWith(".json", ignoreCase = true) -> "application/json"
                    else -> "application/octet-stream"
                }
                DocumentsContract.createDocument(resolver, parentUri, mime, fileName)
                    ?: throw IOException("Failed to create file '$fileName' in profile")
            }

            writeBytes(targetUri, bytes)
            restoredCount++
        }

        restoredCount
    }

    private data class ChildDoc(
        val documentId: String,
        val name: String,
        val isDirectory: Boolean,
        val sizeBytes: Long
    )

    private fun listChildren(treeUri: Uri, parentDocId: String): List<ChildDoc> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE
        )
        val results = mutableListOf<ChildDoc>()
        resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val sizeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
            while (cursor.moveToNext()) {
                val docId = if (idCol >= 0) cursor.getString(idCol) else continue
                val name = if (nameCol >= 0) cursor.getString(nameCol) ?: "" else ""
                val mime = if (mimeCol >= 0) cursor.getString(mimeCol) ?: "" else ""
                val size = if (sizeCol >= 0 && !cursor.isNull(sizeCol)) cursor.getLong(sizeCol) else 0L
                results.add(
                    ChildDoc(
                        documentId = docId,
                        name = name,
                        isDirectory = mime == DocumentsContract.Document.MIME_TYPE_DIR,
                        sizeBytes = size
                    )
                )
            }
        }
        return results
    }

    private fun collectFilesRecursive(
        treeUri: Uri,
        parentDocId: String,
        prefix: String,
        out: MutableList<RawProfileEntry>
    ) {
        for (child in listChildren(treeUri, parentDocId)) {
            val relPath = if (prefix.isEmpty()) child.name else "$prefix/${child.name}"
            if (child.isDirectory) {
                collectFilesRecursive(treeUri, child.documentId, relPath, out)
            } else {
                val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, child.documentId)
                out.add(
                    RawProfileEntry(
                        relativePath = relPath,
                        displayName = child.name,
                        documentUriString = docUri.toString(),
                        sizeBytes = child.sizeBytes
                    )
                )
            }
        }
    }

    private fun extractProfileNumber(folderName: String): Int {
        val match = PROFILE_REGEX.matchEntire(folderName) ?: return -1
        return match.groupValues.getOrNull(1)?.toIntOrNull() ?: -1
    }

    companion object {
        private val PROFILE_REGEX = Regex("^profile(\\d+)$", RegexOption.IGNORE_CASE)

        fun createOpenDocumentTreeIntent(initialUri: Uri?): Intent {
            return Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                addFlags(
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                        Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && initialUri != null) {
                    putExtra(DocumentsContract.EXTRA_INITIAL_URI, initialUri)
                }
            }
        }
    }
}
