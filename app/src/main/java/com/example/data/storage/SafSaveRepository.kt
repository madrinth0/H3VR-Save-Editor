package com.example.data.storage

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.provider.Settings
import com.example.data.codec.GzipJsonCodec
import com.example.data.codec.LoadedSaveFile
import com.example.data.shizuku.ShizukuBridge
import com.example.data.shizuku.ShizukuStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import java.io.File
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

sealed interface AutoDetectResult {
    data class FoundShizukuDirectory(
        val path: String,
        val label: String,
        val profiles: List<ProfileDescriptor>
    ) : AutoDetectResult

    data class FoundLocalDirectory(
        val directory: File,
        val label: String,
        val profiles: List<ProfileDescriptor>
    ) : AutoDetectResult

    data class FoundPersistedSafTree(
        val treeUri: Uri,
        val label: String,
        val profiles: List<ProfileDescriptor>
    ) : AutoDetectResult

    data class PermissionNeeded(
        val shizukuStatus: ShizukuStatus,
        val hasAllFilesAccess: Boolean,
        val checkedLocations: Int
    ) : AutoDetectResult
}

/**
 * Unified storage repository supporting:
 * 1. Shizuku privileged access (shizuku://) — directly reads/writes Android/data/com.rustltd.h3vr2
 *    on Android 12-15 / Meta Quest without needing the system Files app or PC ADB!
 * 2. Direct filesystem / All Files Access (file://) — zero folder picking when permitted.
 * 3. Storage Access Framework (content://) — optional fallback.
 */
class SafSaveRepository(
    private val context: Context,
    val shizukuBridge: ShizukuBridge
) {
    private val resolver: ContentResolver get() = context.contentResolver

    fun hasAllFilesAccess(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            true
        }
    }

    fun buildAllFilesAccessIntent(): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:${context.packageName}")
            )
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
        }
    }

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
        if (uri.scheme == SCHEME_SHIZUKU) {
            return extractShizukuPath(uri.toString()).substringAfterLast('/').ifBlank { "H3VR2 (Shizuku)" }
        }
        if (uri.scheme == "file") {
            return uri.path?.let { File(it).name }?.ifBlank { "SaveData" } ?: "SaveData"
        }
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

    /**
     * Automatically detects H3VR2 saves across Shizuku (Android/data bypass), direct headset storage
     * (All Files Access), and any previously persisted SAF folders.
     */
    suspend fun autoDetectH3vrSaves(): AutoDetectResult = withContext(Dispatchers.IO) {
        var checkedCount = 0
        val shizukuStatus = shizukuBridge.refreshStatus()

        // 1. Shizuku direct scan of /storage/emulated/0/Android/data/com.rustltd.h3vr2/files/SaveData
        if (shizukuStatus == ShizukuStatus.READY) {
            val svc = shizukuBridge.ensureConnected()
            if (svc != null) {
                val shizukuCandidates = listOf(
                    "/storage/emulated/0/Android/data/com.rustltd.h3vr2/files/SaveData" to "H3VR2 • Shizuku",
                    "/sdcard/Android/data/com.rustltd.h3vr2/files/SaveData" to "H3VR2 • Shizuku",
                    "/storage/emulated/0/Android/data/com.rustltd.h3vr2/files" to "H3VR2 • Shizuku",
                    "/storage/emulated/0/Android/data/com.rustltd.h3vr2" to "H3VR2 • Shizuku",
                    "/storage/emulated/0/SaveData" to "SaveData • Shizuku",
                    "/storage/emulated/0/Download/SaveData" to "Download/SaveData • Shizuku"
                )
                for ((path, label) in shizukuCandidates) {
                    checkedCount++
                    if (shizukuBridge.isDirectory(path)) {
                        val profiles = discoverProfilesFromShizukuPath(path)
                        if (profiles.isNotEmpty() && hasAnySaveFilesShizuku(profiles.first())) {
                            return@withContext AutoDetectResult.FoundShizukuDirectory(
                                path = path,
                                label = label,
                                profiles = profiles
                            )
                        }
                    }
                }
            }
        }

        // 2. Direct filesystem scan (works with All Files Access or accessible folders)
        val extRoot = runCatching { Environment.getExternalStorageDirectory() }.getOrNull()
        val candidateDirs = buildList {
            if (extRoot != null) {
                add(File(extRoot, "Android/data/com.rustltd.h3vr2/files/SaveData") to "H3VR2 SaveData")
                add(File(extRoot, "Android/data/com.rustltd.h3vr2/files") to "H3VR2 Files")
                add(File(extRoot, "Android/data/com.rustltd.h3vr2") to "H3VR2 Data")
                add(File(extRoot, "SaveData") to "SaveData")
                add(File(extRoot, "H3VR2/SaveData") to "H3VR2 SaveData")
                add(File(extRoot, "H3VR2") to "H3VR2")
                add(File(extRoot, "Documents/H3VR2/SaveData") to "Documents/H3VR2")
                add(File(extRoot, "Documents/H3VR2") to "Documents/H3VR2")
                add(File(extRoot, "Download/SaveData") to "Download/SaveData")
                add(File(extRoot, "Download/H3VR2") to "Download/H3VR2")
            }
            context.getExternalFilesDir(null)?.let { appExt ->
                add(File(appExt, "SaveData") to "App SaveData")
                add(appExt to "App Files")
            }
        }

        for ((dir, label) in candidateDirs) {
            checkedCount++
            val children = runCatching { dir.listFiles() }.getOrNull() ?: continue
            if (children.isEmpty()) continue
            val profiles = discoverProfilesFromLocalDir(dir)
            if (profiles.isNotEmpty() && hasAnySaveFilesLocal(profiles.first())) {
                return@withContext AutoDetectResult.FoundLocalDirectory(
                    directory = dir,
                    label = label,
                    profiles = profiles
                )
            }
        }

        // 3. Previously persisted SAF tree permissions
        val persisted = runCatching { resolver.persistedUriPermissions }.getOrDefault(emptyList())
        for (perm in persisted) {
            if (!perm.isReadPermission) continue
            checkedCount++
            val uri = perm.uri
            if (DocumentsContract.isTreeUri(uri)) {
                val profiles = runCatching { discoverProfiles(uri) }.getOrDefault(emptyList())
                if (profiles.isNotEmpty() && hasAnySaveFilesSaf(profiles.first())) {
                    return@withContext AutoDetectResult.FoundPersistedSafTree(
                        treeUri = uri,
                        label = resolveDisplayName(uri),
                        profiles = profiles
                    )
                }
            }
        }

        AutoDetectResult.PermissionNeeded(
            shizukuStatus = shizukuStatus,
            hasAllFilesAccess = hasAllFilesAccess(),
            checkedLocations = checkedCount
        )
    }

    suspend fun discoverProfilesFromShizukuPath(rootPath: String): List<ProfileDescriptor> =
        withContext(Dispatchers.IO) {
            var currentPath = rootPath.trimEnd('/')
            val drillChain = listOf("Android", "data", "com.rustltd.h3vr2", "files", "SaveData")
            for (step in drillChain) {
                val entries = shizukuBridge.listEntries(currentPath)
                val match = entries.firstOrNull { it.isDirectory && it.name.equals(step, ignoreCase = true) }
                if (match != null) {
                    currentPath = "$currentPath/${match.name}"
                }
            }

            val children = shizukuBridge.listEntries(currentPath)
            val profileDirs = children
                .filter { it.isDirectory && PROFILE_REGEX.matches(it.name) }
                .sortedBy { extractProfileNumber(it.name) }

            if (profileDirs.isNotEmpty()) {
                profileDirs.map { dir ->
                    val num = extractProfileNumber(dir.name)
                    val slotLabel = if (num >= 0) "Slot ${num + 1} (${dir.name})" else dir.name
                    val fullPath = "$currentPath/${dir.name}"
                    ProfileDescriptor(
                        id = dir.name,
                        displayTitle = slotLabel,
                        folderName = dir.name,
                        treeUriString = buildShizukuUri(fullPath),
                        rootDocumentId = fullPath
                    )
                }
            } else {
                val folderName = currentPath.substringAfterLast('/').ifBlank { "SaveData" }
                val num = extractProfileNumber(folderName)
                val title = if (num >= 0) "Slot ${num + 1} ($folderName)" else folderName
                listOf(
                    ProfileDescriptor(
                        id = folderName,
                        displayTitle = title,
                        folderName = folderName,
                        treeUriString = buildShizukuUri(currentPath),
                        rootDocumentId = currentPath
                    )
                )
            }
        }

    fun discoverProfilesFromLocalDir(rootDir: File): List<ProfileDescriptor> {
        if (!rootDir.exists() || !rootDir.isDirectory) return emptyList()

        val saveDataDir = drillToLocalSaveData(rootDir)
        val children = saveDataDir.listFiles()?.toList().orEmpty()
        val profileDirs = children
            .filter { it.isDirectory && PROFILE_REGEX.matches(it.name) }
            .sortedBy { extractProfileNumber(it.name) }

        return if (profileDirs.isNotEmpty()) {
            profileDirs.map { dir ->
                val num = extractProfileNumber(dir.name)
                val slotLabel = if (num >= 0) "Slot ${num + 1} (${dir.name})" else dir.name
                ProfileDescriptor(
                    id = dir.name,
                    displayTitle = slotLabel,
                    folderName = dir.name,
                    treeUriString = Uri.fromFile(dir).toString(),
                    rootDocumentId = dir.absolutePath
                )
            }
        } else {
            val num = extractProfileNumber(saveDataDir.name)
            val title = if (num >= 0) "Slot ${num + 1} (${saveDataDir.name})" else saveDataDir.name
            listOf(
                ProfileDescriptor(
                    id = saveDataDir.name.ifBlank { "LocalSave" },
                    displayTitle = title.ifBlank { "Headset Save" },
                    folderName = saveDataDir.name,
                    treeUriString = Uri.fromFile(saveDataDir).toString(),
                    rootDocumentId = saveDataDir.absolutePath
                )
            )
        }
    }

    private fun drillToLocalSaveData(start: File): File {
        var current = start
        val drillSteps = listOf("Android", "data", "com.rustltd.h3vr2", "files", "SaveData")
        for (step in drillSteps) {
            val next = current.listFiles()?.firstOrNull {
                it.isDirectory && it.name.equals(step, ignoreCase = true)
            }
            if (next != null) {
                current = next
            }
        }
        return current
    }

    private suspend fun hasAnySaveFilesShizuku(profile: ProfileDescriptor): Boolean {
        return containsSaveFileShizukuRecursive(profile.rootDocumentId, depth = 0, maxDepth = 3)
    }

    private suspend fun containsSaveFileShizukuRecursive(dirPath: String, depth: Int, maxDepth: Int): Boolean {
        if (depth > maxDepth) return false
        for (entry in shizukuBridge.listEntries(dirPath)) {
            if (!entry.isDirectory && isSaveFileName(entry.name)) return true
            if (entry.isDirectory && containsSaveFileShizukuRecursive("$dirPath/${entry.name}", depth + 1, maxDepth)) {
                return true
            }
        }
        return false
    }

    private fun hasAnySaveFilesLocal(profile: ProfileDescriptor): Boolean {
        val dir = File(profile.rootDocumentId)
        if (!dir.exists() || !dir.isDirectory) return false
        return dir.walkTopDown().maxDepth(4).any { f ->
            f.isFile && isSaveFileName(f.name)
        }
    }

    private fun hasAnySaveFilesSaf(profile: ProfileDescriptor): Boolean {
        val treeUri = Uri.parse(profile.treeUriString)
        return containsSaveFileSafRecursive(treeUri, profile.rootDocumentId, depth = 0, maxDepth = 3)
    }

    private fun containsSaveFileSafRecursive(
        treeUri: Uri,
        parentDocId: String,
        depth: Int,
        maxDepth: Int
    ): Boolean {
        if (depth > maxDepth) return false
        for (child in listChildren(treeUri, parentDocId)) {
            if (!child.isDirectory && isSaveFileName(child.name)) return true
            if (child.isDirectory && containsSaveFileSafRecursive(treeUri, child.documentId, depth + 1, maxDepth)) {
                return true
            }
        }
        return false
    }

    suspend fun discoverProfiles(treeUri: Uri): List<ProfileDescriptor> = withContext(Dispatchers.IO) {
        if (treeUri.scheme == SCHEME_SHIZUKU) {
            return@withContext discoverProfilesFromShizukuPath(extractShizukuPath(treeUri.toString()))
        }
        if (treeUri.scheme == "file") {
            val dir = treeUri.path?.let { File(it) } ?: return@withContext emptyList()
            return@withContext discoverProfilesFromLocalDir(dir)
        }

        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val rootName = rootDocId.substringAfterLast('/').substringAfterLast(':').ifBlank { "SaveData" }

        var currentDocId = rootDocId
        var currentName = rootName
        val drillChain = listOf("Android", "data", "com.rustltd.h3vr2", "files", "SaveData")
        for (segment in drillChain) {
            val children = listChildren(treeUri, currentDocId)
            val match = children.firstOrNull { it.isDirectory && it.name.equals(segment, ignoreCase = true) }
            if (match != null) {
                currentDocId = match.documentId
                currentName = match.name
            }
        }

        val effectiveChildren = listChildren(treeUri, currentDocId)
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
            val num = extractProfileNumber(currentName)
            val title = if (num >= 0) "Slot ${num + 1} ($currentName)" else currentName
            listOf(
                ProfileDescriptor(
                    id = currentName,
                    displayTitle = title,
                    folderName = currentName,
                    treeUriString = treeUri.toString(),
                    rootDocumentId = currentDocId
                )
            )
        }
    }

    suspend fun loadProfile(profile: ProfileDescriptor): LoadedProfileBundle = withContext(Dispatchers.IO) {
        val allEntries = mutableListOf<RawProfileEntry>()
        when {
            profile.treeUriString.startsWith("$SCHEME_SHIZUKU://") -> {
                collectShizukuFilesRecursive(profile.rootDocumentId, "", allEntries)
                // Also inspect non-profile sibling files in parent SaveData/ folder (e.g. Global/Account/Unlocks)
                if (PROFILE_REGEX.matches(profile.folderName)) {
                    val parentDir = profile.rootDocumentId.trimEnd('/').substringBeforeLast('/', "")
                    if (parentDir.isNotBlank()) {
                        for (entry in shizukuBridge.listEntries(parentDir)) {
                            if (!entry.isDirectory) {
                                val fullPath = "$parentDir/${entry.name}"
                                allEntries.add(
                                    RawProfileEntry(
                                        relativePath = "../${entry.name}",
                                        displayName = entry.name,
                                        documentUriString = buildShizukuUri(fullPath),
                                        sizeBytes = entry.sizeBytes
                                    )
                                )
                            }
                        }
                    }
                }
            }
            profile.treeUriString.startsWith("file://") -> {
                val rootDir = File(profile.rootDocumentId)
                collectLocalFilesRecursive(rootDir, "", allEntries)
                if (PROFILE_REGEX.matches(profile.folderName)) {
                    rootDir.parentFile?.listFiles()?.forEach { sibling ->
                        if (sibling.isFile) {
                            allEntries.add(
                                RawProfileEntry(
                                    relativePath = "../${sibling.name}",
                                    displayName = sibling.name,
                                    documentUriString = Uri.fromFile(sibling).toString(),
                                    sizeBytes = sibling.length()
                                )
                            )
                        }
                    }
                }
            }
            else -> {
                collectFilesRecursive(Uri.parse(profile.treeUriString), profile.rootDocumentId, "", allEntries)
            }
        }

        val editableFiles = mutableListOf<LoadedSaveFile>()
        val warnings = mutableListOf<String>()

        val sortedEntries = allEntries.sortedWith(
            compareByDescending<RawProfileEntry> {
                it.displayName.lowercase(Locale.US).contains("economy")
            }.thenBy { it.relativePath.lowercase(Locale.US) }
        )

        for (entry in sortedEntries) {
            yield()
            val knownJsonExt = isSaveFileName(entry.displayName)
            val probeUnknownExt = !knownJsonExt && !isObviouslyBinaryMedia(entry.displayName) && entry.sizeBytes in 1L..MAX_SNIFF_FILE_BYTES
            if (!knownJsonExt && !probeUnknownExt) continue

            if (entry.sizeBytes > MAX_EDITABLE_FILE_BYTES) {
                warnings.add("${entry.relativePath}: Skipped large archive (${entry.sizeBytes / (1024 * 1024)} MB)")
                continue
            }
            try {
                val bytes = readBytes(Uri.parse(entry.documentUriString))
                if (bytes.size > MAX_EDITABLE_FILE_BYTES) {
                    warnings.add("${entry.relativePath}: Skipped large archive (${bytes.size / (1024 * 1024)} MB)")
                    continue
                }
                if (!knownJsonExt && !looksLikeJsonOrGzip(bytes)) {
                    continue
                }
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
                        originalPrettyPrinted = decoded.originalPrettyPrinted,
                        isDirty = false
                    )
                )
            } catch (e: Exception) {
                if (knownJsonExt) {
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
        // Verify complete GZIP + JSON round-trip integrity BEFORE touching the file on disk
        GzipJsonCodec.decode(encoded)
        writeBytes(uri, encoded, requireGzip = file.isGzipped)
        encoded.size
    }

    suspend fun exportBytes(destinationUri: Uri, bytes: ByteArray) = withContext(Dispatchers.IO) {
        writeBytes(destinationUri, bytes, requireGzip = false)
    }

    suspend fun readBytes(uri: Uri): ByteArray = withContext(Dispatchers.IO) {
        if (uri.scheme == SCHEME_SHIZUKU) {
            return@withContext shizukuBridge.readFileBytes(extractShizukuPath(uri.toString()))
        }
        if (uri.scheme == "file") {
            val file = uri.path?.let { File(it) } ?: throw IOException("Invalid file path: $uri")
            return@withContext file.readBytes()
        }
        resolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IOException("Unable to open input stream for $uri")
    }

    suspend fun writeBytes(
        uri: Uri,
        bytes: ByteArray,
        requireGzip: Boolean = false
    ) = withContext(Dispatchers.IO) {
        if (uri.scheme == SCHEME_SHIZUKU) {
            shizukuBridge.writeFileBytes(extractShizukuPath(uri.toString()), bytes, requireGzip = requireGzip)
            return@withContext
        }
        if (uri.scheme == "file") {
            val file = uri.path?.let { File(it) } ?: throw IOException("Invalid file path: $uri")
            file.parentFile?.mkdirs()
            java.io.FileOutputStream(file, false).use { fos ->
                fos.write(bytes)
                fos.flush()
                runCatching { fos.fd.sync() }
            }
            if (file.length() != bytes.size.toLong()) {
                throw IOException("Write verification failed for ${file.name} (${file.length()} vs ${bytes.size} bytes)")
            }
            return@withContext
        }
        // Only use truncating modes ("rwt" / "wt") on SAF URIs — non-truncating "w" leaves
        // trailing bytes whenever a .json.gz archive shrinks and corrupts GZIP decompression!
        val stream = runCatching { resolver.openOutputStream(uri, "rwt") }.getOrNull()
            ?: runCatching { resolver.openOutputStream(uri, "wt") }.getOrNull()
            ?: throw IOException("Storage provider rejected safe truncating write for $uri. Connect via Shizuku for reliable Quest saves.")
        stream.use { out ->
            out.write(bytes)
            out.flush()
        }
    }

    suspend fun restoreFilesToProfile(
        profile: ProfileDescriptor,
        filesByRelativePath: Map<String, ByteArray>
    ): Int = withContext(Dispatchers.IO) {
        if (profile.treeUriString.isBlank()) {
            throw IOException("Single-file mode cannot restore a full profile snapshot. Connect via Shizuku or a SaveData folder first.")
        }

        if (profile.treeUriString.startsWith("$SCHEME_SHIZUKU://")) {
            val rootPath = profile.rootDocumentId.trimEnd('/')
            var count = 0
            for ((relativePath, bytes) in filesByRelativePath) {
                val clean = relativePath.replace('\\', '/').trimStart('/')
                if (clean.isBlank() || clean.contains("..")) continue
                shizukuBridge.writeFileBytes("$rootPath/$clean", bytes)
                count++
            }
            return@withContext count
        }

        if (profile.treeUriString.startsWith("file://")) {
            val rootDir = File(profile.rootDocumentId)
            var count = 0
            for ((relativePath, bytes) in filesByRelativePath) {
                val clean = relativePath.replace('\\', '/').trimStart('/')
                if (clean.isBlank() || clean.contains("..")) continue
                val target = File(rootDir, clean)
                target.parentFile?.mkdirs()
                target.writeBytes(bytes)
                count++
            }
            return@withContext count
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

    private fun collectLocalFilesRecursive(
        dir: File,
        prefix: String,
        out: MutableList<RawProfileEntry>
    ) {
        val children = dir.listFiles() ?: return
        for (child in children) {
            val relPath = if (prefix.isEmpty()) child.name else "$prefix/${child.name}"
            if (child.isDirectory) {
                collectLocalFilesRecursive(child, relPath, out)
            } else if (child.isFile) {
                out.add(
                    RawProfileEntry(
                        relativePath = relPath,
                        displayName = child.name,
                        documentUriString = Uri.fromFile(child).toString(),
                        sizeBytes = child.length()
                    )
                )
            }
        }
    }

    private suspend fun collectShizukuFilesRecursive(
        dirPath: String,
        prefix: String,
        out: MutableList<RawProfileEntry>
    ) {
        val cleanDir = dirPath.trimEnd('/')
        for (entry in shizukuBridge.listEntries(cleanDir)) {
            val fullPath = "$cleanDir/${entry.name}"
            val relPath = if (prefix.isEmpty()) entry.name else "$prefix/${entry.name}"
            if (entry.isDirectory) {
                collectShizukuFilesRecursive(fullPath, relPath, out)
            } else {
                out.add(
                    RawProfileEntry(
                        relativePath = relPath,
                        displayName = entry.name,
                        documentUriString = buildShizukuUri(fullPath),
                        sizeBytes = entry.sizeBytes
                    )
                )
            }
        }
    }

    private fun isSaveFileName(name: String): Boolean {
        val lower = name.lowercase(Locale.US)
        return lower.endsWith(".json.gz") || lower.endsWith(".json") || lower.endsWith(".gz")
    }

    private fun isObviouslyBinaryMedia(name: String): Boolean {
        val lower = name.lowercase(Locale.US)
        return lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg") ||
            lower.endsWith(".webp") || lower.endsWith(".wav") || lower.endsWith(".ogg") ||
            lower.endsWith(".mp3") || lower.endsWith(".mp4") || lower.endsWith(".zip") ||
            lower.endsWith(".apk") || lower.endsWith(".so") || lower.endsWith(".db") ||
            lower.endsWith(".sqlite") || lower.endsWith(".log")
    }

    private fun looksLikeJsonOrGzip(bytes: ByteArray): Boolean {
        if (bytes.size < 2) return false
        if (GzipJsonCodec.isGzipped(bytes)) return true
        var i = 0
        // Skip optional UTF-8 BOM
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) {
            i = 3
        }
        while (i < bytes.size && i < 64) {
            val c = bytes[i].toInt().toChar()
            if (!c.isWhitespace()) {
                return c == '{' || c == '['
            }
            i++
        }
        return false
    }

    private fun extractProfileNumber(folderName: String): Int {
        val match = PROFILE_REGEX.matchEntire(folderName) ?: return -1
        return match.groupValues.getOrNull(1)?.toIntOrNull() ?: -1
    }

    companion object {
        const val SCHEME_SHIZUKU = "shizuku"
        private const val MAX_EDITABLE_FILE_BYTES = 8 * 1024 * 1024 // 8 MB safety ceiling per save file
        private const val MAX_SNIFF_FILE_BYTES = 2 * 1024 * 1024 // 2 MB ceiling for unknown-extension sniffing
        private val PROFILE_REGEX = Regex("^profile(\\d+)$", RegexOption.IGNORE_CASE)

        fun buildShizukuUri(absolutePath: String): String {
            val normalized = if (absolutePath.startsWith("/")) absolutePath else "/$absolutePath"
            return "$SCHEME_SHIZUKU://$normalized"
        }

        fun extractShizukuPath(uriString: String): String {
            return uriString.removePrefix("$SCHEME_SHIZUKU://")
        }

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
