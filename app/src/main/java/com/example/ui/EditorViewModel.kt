package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.codec.DetectedNumericField
import com.example.data.codec.DetectedUnlockField
import com.example.data.codec.H3vrSaveInspector
import com.example.data.codec.InspectedProfileData
import com.example.data.codec.JsonAstCodec
import com.example.data.codec.JsonNode
import com.example.data.codec.JsonPath
import com.example.data.codec.LoadedSaveFile
import com.example.data.codec.NumericCategory
import com.example.data.codec.UnlockCategory
import com.example.data.shizuku.ShizukuBridge
import com.example.data.shizuku.ShizukuStatus
import com.example.data.storage.AutoDetectResult
import com.example.data.storage.BackupSnapshot
import com.example.data.storage.BackupVaultRepository
import com.example.data.storage.EditorPreferences
import com.example.data.storage.ProfileDescriptor
import com.example.data.storage.RawProfileEntry
import com.example.data.storage.SafSaveRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.nio.charset.StandardCharsets

enum class EditorTab {
    ECONOMY,
    PROGRESS,
    UNLOCKS,
    INSPECTOR,
    BACKUPS
}

data class EditorUiState(
    val isConnected: Boolean = false,
    val isSingleFileMode: Boolean = false,
    val linkedLabel: String = "",
    val linkedTreeUri: String? = null,
    val linkedSingleFileUri: String? = null,
    val linkedLocalPath: String? = null,
    val linkedShizukuPath: String? = null,
    val shizukuStatus: ShizukuStatus = ShizukuStatus.NOT_RUNNING,
    val hasAllFilesAccess: Boolean = false,
    val autoDetectStatus: String? = null,
    val profiles: List<ProfileDescriptor> = emptyList(),
    val activeProfile: ProfileDescriptor? = null,
    val loadedFiles: List<LoadedSaveFile> = emptyList(),
    val allEntries: List<RawProfileEntry> = emptyList(),
    val inspected: InspectedProfileData = InspectedProfileData.EMPTY,
    val parseWarnings: List<String> = emptyList(),
    val activeTab: EditorTab = EditorTab.ECONOMY,
    val selectedInspectorFilePath: String? = null,
    val backups: List<BackupSnapshot> = emptyList(),
    val autoBackupBeforeSave: Boolean = true,
    val darkTheme: Boolean = true,
    val isBusy: Boolean = false,
    val busyMessage: String = "",
    val errorMessage: String? = null,
    val snackbarMessage: String? = null
) {
    val dirtyFileCount: Int get() = loadedFiles.count { it.isDirty }
    val hasUnsavedChanges: Boolean get() = dirtyFileCount > 0
}

class EditorViewModel(application: Application) : AndroidViewModel(application) {

    private val shizukuBridge = ShizukuBridge(application.applicationContext)
    val safRepository = SafSaveRepository(application.applicationContext, shizukuBridge)
    private val backupVault = BackupVaultRepository(application.applicationContext, safRepository)
    private val preferences = EditorPreferences(application.applicationContext)

    private val _uiState = MutableStateFlow(EditorUiState())
    val uiState: StateFlow<EditorUiState> = _uiState.asStateFlow()

    init {
        // Observe live Shizuku binder / permission changes
        viewModelScope.launch {
            shizukuBridge.status.collect { status ->
                _uiState.update { it.copy(shizukuStatus = status) }
                if (status == ShizukuStatus.READY && !_uiState.value.isConnected && !_uiState.value.isBusy) {
                    autoDetectSavesInternal(preferredProfileId = null, userInitiated = false)
                }
            }
        }

        shizukuBridge.setOnPermissionResult { granted ->
            if (granted) {
                autoDetectSaves()
            } else {
                _uiState.update {
                    it.copy(snackbarMessage = "Shizuku permission was denied. Tap 'Connect via Shizuku' to retry.")
                }
            }
        }

        viewModelScope.launch {
            val settings = preferences.settingsFlow.first()
            val backups = runCatching { backupVault.listBackups() }.getOrDefault(emptyList())
            val shizukuNow = shizukuBridge.refreshStatus()
            val allFilesNow = safRepository.hasAllFilesAccess()

            _uiState.update {
                it.copy(
                    autoBackupBeforeSave = settings.autoBackupBeforeSave,
                    darkTheme = settings.darkTheme,
                    backups = backups,
                    shizukuStatus = shizukuNow,
                    hasAllFilesAccess = allFilesNow
                )
            }

            // Always try Shizuku / direct headset auto-detect first so user never has to pick anything!
            var loaded = false
            if (shizukuNow == ShizukuStatus.READY) {
                loaded = autoDetectSavesInternal(preferredProfileId = settings.lastProfileId, userInitiated = false)
            }

            if (!loaded && !settings.linkedLocalPath.isNullOrBlank()) {
                val localDir = File(settings.linkedLocalPath)
                if (localDir.exists() && localDir.canRead()) {
                    loaded = loadLocalDirectoryInternal(
                        directory = localDir,
                        label = settings.linkedLabel.ifBlank { localDir.name },
                        preferredProfileId = settings.lastProfileId,
                        silent = true
                    )
                }
            }

            if (!loaded && !settings.linkedTreeUri.isNullOrBlank()) {
                loaded = loadLinkedTreeInternal(
                    uri = Uri.parse(settings.linkedTreeUri),
                    preferredProfileId = settings.lastProfileId,
                    silentOnPermissionLoss = true
                )
            }

            if (!loaded && !settings.linkedSingleFileUri.isNullOrBlank()) {
                loaded = loadSingleFileInternal(
                    uri = Uri.parse(settings.linkedSingleFileUri),
                    silentOnPermissionLoss = true
                )
            }

            if (!loaded) {
                autoDetectSavesInternal(preferredProfileId = settings.lastProfileId, userInitiated = false)
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        shizukuBridge.close()
    }

    /**
     * Called when the activity resumes (e.g. after returning from All Files Access settings
     * or after starting the Shizuku service on the headset).
     */
    fun onAppResumed() {
        val shizukuNow = shizukuBridge.refreshStatus()
        val allFilesNow = safRepository.hasAllFilesAccess()
        val prev = _uiState.value
        val newlyGranted = (!prev.hasAllFilesAccess && allFilesNow) ||
            (prev.shizukuStatus != ShizukuStatus.READY && shizukuNow == ShizukuStatus.READY)

        _uiState.update {
            it.copy(
                shizukuStatus = shizukuNow,
                hasAllFilesAccess = allFilesNow
            )
        }

        if ((!prev.isConnected && newlyGranted) || (!prev.isConnected && shizukuNow == ShizukuStatus.READY)) {
            autoDetectSaves()
        }
    }

    fun requestShizukuOrLoad() {
        when (shizukuBridge.refreshStatus()) {
            ShizukuStatus.READY -> autoDetectSaves()
            ShizukuStatus.PERMISSION_REQUIRED -> {
                val requested = shizukuBridge.requestPermission()
                if (!requested) {
                    _uiState.update {
                        it.copy(errorMessage = "Could not launch Shizuku permission prompt. Open Shizuku on your headset and ensure it is running.")
                    }
                }
            }
            ShizukuStatus.NOT_RUNNING -> {
                _uiState.update {
                    it.copy(
                        autoDetectStatus = "Shizuku is installed but not running yet. Open Shizuku on your headset, start it via Wireless Debugging, then return here — VendOS Editor will connect automatically."
                    )
                }
            }
            ShizukuStatus.NOT_INSTALLED -> {
                _uiState.update {
                    it.copy(
                        autoDetectStatus = "Shizuku is not installed on this headset. Sideload Shizuku (or grant All Files Access below) so VendOS Editor can directly read Android/data/com.rustltd.h3vr2/files/SaveData/."
                    )
                }
            }
        }
    }

    fun autoDetectSaves() {
        viewModelScope.launch {
            autoDetectSavesInternal(
                preferredProfileId = _uiState.value.activeProfile?.id,
                userInitiated = true
            )
        }
    }

    fun selectTab(tab: EditorTab) {
        _uiState.update { it.copy(activeTab = tab) }
    }

    fun selectInspectorFile(relativePath: String?) {
        _uiState.update { it.copy(selectedInspectorFilePath = relativePath) }
    }

    fun clearSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun toggleDarkTheme() {
        val next = !_uiState.value.darkTheme
        _uiState.update { it.copy(darkTheme = next) }
        viewModelScope.launch { preferences.setDarkTheme(next) }
    }

    fun setAutoBackupBeforeSave(enabled: Boolean) {
        _uiState.update { it.copy(autoBackupBeforeSave = enabled) }
        viewModelScope.launch { preferences.setAutoBackupBeforeSave(enabled) }
    }

    fun linkFolderUri(uri: Uri) {
        viewModelScope.launch {
            safRepository.takePersistablePermissions(uri)
            val label = safRepository.resolveDisplayName(uri)
            preferences.saveLinkedTree(uri.toString(), label)
            loadLinkedTreeInternal(uri = uri, preferredProfileId = null, silentOnPermissionLoss = false)
        }
    }

    fun openSingleFileUri(uri: Uri) {
        viewModelScope.launch {
            safRepository.takePersistablePermissions(uri)
            val label = safRepository.resolveDisplayName(uri)
            preferences.saveLinkedSingleFile(uri.toString(), label)
            loadSingleFileInternal(uri = uri, silentOnPermissionLoss = false)
        }
    }

    fun disconnectSource() {
        viewModelScope.launch {
            preferences.clearLinkedSource()
            _uiState.update {
                it.copy(
                    isConnected = false,
                    isSingleFileMode = false,
                    linkedLabel = "",
                    linkedTreeUri = null,
                    linkedSingleFileUri = null,
                    linkedLocalPath = null,
                    linkedShizukuPath = null,
                    profiles = emptyList(),
                    activeProfile = null,
                    loadedFiles = emptyList(),
                    allEntries = emptyList(),
                    inspected = InspectedProfileData.EMPTY,
                    parseWarnings = emptyList(),
                    selectedInspectorFilePath = null,
                    errorMessage = null
                )
            }
        }
    }

    fun selectProfile(profile: ProfileDescriptor) {
        viewModelScope.launch {
            preferences.setLastProfileId(profile.id)
            loadProfileBundle(profile)
        }
    }

    fun reloadActiveSource() {
        val state = _uiState.value
        viewModelScope.launch {
            if (!state.linkedShizukuPath.isNullOrBlank()) {
                loadShizukuDirectoryInternal(
                    path = state.linkedShizukuPath,
                    label = state.linkedLabel.ifBlank { "H3VR2 • Shizuku" },
                    preferredProfileId = state.activeProfile?.id,
                    silent = false
                )
            } else if (state.isSingleFileMode && !state.linkedSingleFileUri.isNullOrBlank()) {
                loadSingleFileInternal(Uri.parse(state.linkedSingleFileUri), silentOnPermissionLoss = false)
            } else if (!state.linkedLocalPath.isNullOrBlank()) {
                loadLocalDirectoryInternal(
                    directory = File(state.linkedLocalPath),
                    label = state.linkedLabel,
                    preferredProfileId = state.activeProfile?.id,
                    silent = false
                )
            } else if (!state.linkedTreeUri.isNullOrBlank()) {
                loadLinkedTreeInternal(
                    uri = Uri.parse(state.linkedTreeUri),
                    preferredProfileId = state.activeProfile?.id,
                    silentOnPermissionLoss = false
                )
            } else {
                autoDetectSavesInternal(preferredProfileId = null, userInitiated = true)
            }
        }
    }

    fun updateNumericField(
        fileRelativePath: String,
        jsonPath: JsonPath,
        newValue: Double,
        isIntegral: Boolean
    ) {
        val newNode = if (isIntegral) {
            JsonNode.Num.ofLong(newValue.toLong())
        } else {
            JsonNode.Num.ofDouble(newValue)
        }
        mutateFileNode(fileRelativePath) { root ->
            JsonAstCodec.setAtPath(root, jsonPath, newNode)
        }
    }

    fun maxAllInCategory(category: NumericCategory, targetAmount: Long = 999_999L) {
        val fields: List<DetectedNumericField> = when (category) {
            NumericCategory.CURRENCY -> _uiState.value.inspected.currencies
            NumericCategory.RESOURCE -> _uiState.value.inspected.resources
            NumericCategory.PROGRESSION -> _uiState.value.inspected.progression
        }
        if (fields.isEmpty()) return

        val byFile = fields.groupBy { it.fileRelativePath }
        val updatedFiles = _uiState.value.loadedFiles.map { file ->
            val targets = byFile[file.relativePath] ?: return@map file
            var nextRoot = file.root
            for (field in targets) {
                val node = if (field.isIntegral) JsonNode.Num.ofLong(targetAmount) else JsonNode.Num.ofDouble(targetAmount.toDouble())
                nextRoot = JsonAstCodec.setAtPath(nextRoot, field.jsonPath, node)
            }
            file.copy(root = nextRoot)
        }
        commitLoadedFiles(updatedFiles, snackbar = "Boosted ${fields.size} field(s) to $targetAmount")
    }

    fun toggleBoolField(fileRelativePath: String, jsonPath: JsonPath, unlocked: Boolean) {
        mutateFileNode(fileRelativePath) { root ->
            JsonAstCodec.setAtPath(root, jsonPath, JsonNode.Bool(unlocked))
        }
    }

    fun updateTierField(fileRelativePath: String, jsonPath: JsonPath, newLevel: Long) {
        val clamped = newLevel.coerceAtLeast(0L)
        mutateFileNode(fileRelativePath) { root ->
            JsonAstCodec.setAtPath(root, jsonPath, JsonNode.Num.ofLong(clamped))
        }
    }

    fun addStringListEntry(fileRelativePath: String, jsonPath: JsonPath, newEntry: String) {
        addMultipleStringListEntries(fileRelativePath, jsonPath, newEntry)
    }

    fun addMultipleStringListEntries(fileRelativePath: String, jsonPath: JsonPath, rawInput: String) {
        val entries = rawInput
            .split('\n', ',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (entries.isEmpty()) return
        mutateFileNode(fileRelativePath) { root ->
            JsonAstCodec.updateAtPath(root, jsonPath) { node ->
                val arr = node as? JsonNode.Arr ?: return@updateAtPath node
                val existing = arr.items.mapNotNull { (it as? JsonNode.Str)?.value }.toMutableSet()
                val appended = arr.items.toMutableList()
                for (entry in entries) {
                    if (existing.add(entry)) {
                        appended.add(JsonNode.Str(entry))
                    }
                }
                JsonNode.Arr(appended)
            }
        }
    }

    fun removeStringListEntry(fileRelativePath: String, jsonPath: JsonPath, entryToRemove: String) {
        mutateFileNode(fileRelativePath) { root ->
            JsonAstCodec.updateAtPath(root, jsonPath) { node ->
                val arr = node as? JsonNode.Arr ?: return@updateAtPath node
                JsonNode.Arr(arr.items.filterNot { (it as? JsonNode.Str)?.value == entryToRemove })
            }
        }
    }

    fun unlockAllInCategory(category: UnlockCategory) {
        val items: List<DetectedUnlockField> = when (category) {
            UnlockCategory.FREEPLAY_LEVEL -> _uiState.value.inspected.freeplayLevels
            UnlockCategory.UPGRADE -> _uiState.value.inspected.upgrades
            UnlockCategory.PURCHASE -> _uiState.value.inspected.purchases
            UnlockCategory.GAME_PROGRESS -> _uiState.value.inspected.gameProgress
            UnlockCategory.MERCHANT -> _uiState.value.inspected.merchants
            UnlockCategory.LOADOUT -> _uiState.value.inspected.loadouts
            UnlockCategory.SPAWNR_RECIPE -> _uiState.value.inspected.spawnrRecipes
            UnlockCategory.OTHER_FLAG -> _uiState.value.inspected.otherFlags
        }
        applyUnlockBatch(items, label = "category")
    }

    fun unlockEverythingInProfile() {
        val ins = _uiState.value.inspected
        val allItems = ins.freeplayLevels + ins.upgrades + ins.purchases +
            ins.gameProgress + ins.merchants + ins.loadouts + ins.spawnrRecipes
        applyUnlockBatch(allItems, label = "profile")
    }

    private fun applyUnlockBatch(items: List<DetectedUnlockField>, label: String) {
        val toggles = items.filterIsInstance<DetectedUnlockField.BoolToggle>()
        val tiers = items.filterIsInstance<DetectedUnlockField.TierLevel>()
        if (toggles.isEmpty() && tiers.isEmpty()) {
            _uiState.update { it.copy(snackbarMessage = "No toggleable flags or upgrade tiers detected in this $label.") }
            return
        }

        val updatedFiles = _uiState.value.loadedFiles.map { file ->
            var nextRoot = file.root
            for (t in toggles) {
                if (t.fileRelativePath == file.relativePath) {
                    nextRoot = JsonAstCodec.setAtPath(nextRoot, t.jsonPath, JsonNode.Bool(true))
                }
            }
            for (tier in tiers) {
                if (tier.fileRelativePath == file.relativePath && tier.level < tier.maxSuggested) {
                    nextRoot = JsonAstCodec.setAtPath(nextRoot, tier.jsonPath, JsonNode.Num.ofLong(tier.maxSuggested))
                }
            }
            file.copy(root = nextRoot)
        }
        commitLoadedFiles(updatedFiles, snackbar = "Unlocked & maxed ${toggles.size + tiers.size} item(s)")
    }

    fun updateJsonNode(fileRelativePath: String, jsonPath: JsonPath, newNode: JsonNode) {
        mutateFileNode(fileRelativePath) { root ->
            JsonAstCodec.setAtPath(root, jsonPath, newNode)
        }
    }

    fun applyRawJson(fileRelativePath: String, rawText: String): String? {
        return try {
            val parsed = JsonAstCodec.parse(rawText)
            mutateFileNode(fileRelativePath) { parsed }
            _uiState.update { it.copy(snackbarMessage = "Applied JSON edits to $fileRelativePath") }
            null
        } catch (e: Exception) {
            e.message ?: "Invalid JSON syntax"
        }
    }

    fun revertFile(fileRelativePath: String) {
        val updated = _uiState.value.loadedFiles.map { file ->
            if (file.relativePath == fileRelativePath) file.copy(root = file.originalRoot) else file
        }
        commitLoadedFiles(updated, snackbar = "Reverted $fileRelativePath")
    }

    fun revertAllChanges() {
        val updated = _uiState.value.loadedFiles.map { it.copy(root = it.originalRoot) }
        commitLoadedFiles(updated, snackbar = "Reverted all unsaved edits")
    }

    fun saveDirtyFiles() {
        val state = _uiState.value
        val dirtyFiles = state.loadedFiles.filter { it.isDirty }
        if (dirtyFiles.isEmpty()) {
            _uiState.update { it.copy(snackbarMessage = "No unsaved changes to write.") }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, busyMessage = "Compressing & writing .json.gz saves...", errorMessage = null) }
            try {
                if (state.autoBackupBeforeSave && state.activeProfile != null && state.allEntries.isNotEmpty()) {
                    backupVault.createSnapshot(
                        profile = state.activeProfile,
                        entries = state.allEntries,
                        label = "Auto Pre-Save",
                        summary = buildProfileSummary(state.inspected, state.allEntries.size),
                        isAutomatic = true
                    )
                }

                val savedSizeMap = mutableMapOf<String, Int>()
                for (file in dirtyFiles) {
                    val newBytes = safRepository.saveFile(file)
                    savedSizeMap[file.relativePath] = newBytes
                }

                val updatedFiles = state.loadedFiles.map { file ->
                    val newSize = savedSizeMap[file.relativePath]
                    if (newSize != null) {
                        file.copy(
                            originalRoot = file.root,
                            rawByteSize = newSize
                        )
                    } else {
                        file
                    }
                }
                val backups = backupVault.listBackups()
                val inspected = H3vrSaveInspector.inspect(updatedFiles)
                _uiState.update {
                    it.copy(
                        loadedFiles = updatedFiles,
                        inspected = inspected,
                        backups = backups,
                        isBusy = false,
                        busyMessage = "",
                        snackbarMessage = "Saved ${dirtyFiles.size} file(s) to headset storage."
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        busyMessage = "",
                        errorMessage = "Save failed: ${e.message ?: "Write access denied"}"
                    )
                }
            }
        }
    }

    fun createBackupSnapshot(label: String) {
        val state = _uiState.value
        val profile = state.activeProfile ?: return
        if (state.allEntries.isEmpty()) {
            _uiState.update { it.copy(snackbarMessage = "No save files loaded to back up.") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, busyMessage = "Packing profile snapshot...", errorMessage = null) }
            try {
                val created = backupVault.createSnapshot(
                    profile = profile,
                    entries = state.allEntries,
                    label = label,
                    summary = buildProfileSummary(state.inspected, state.allEntries.size),
                    isAutomatic = false
                )
                val allBackups = backupVault.listBackups()
                _uiState.update {
                    it.copy(
                        backups = allBackups,
                        isBusy = false,
                        busyMessage = "",
                        snackbarMessage = "Saved checkpoint '${created.label}' (${created.fileCount} files)"
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        busyMessage = "",
                        errorMessage = "Backup failed: ${e.message}"
                    )
                }
            }
        }
    }

    fun restoreSnapshot(snapshot: BackupSnapshot) {
        val state = _uiState.value
        val profile = state.activeProfile
        if (profile == null || state.isSingleFileMode) {
            _uiState.update {
                it.copy(errorMessage = "Connect via Shizuku or a SaveData folder first to restore a full snapshot.")
            }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, busyMessage = "Restoring '${snapshot.label}'...", errorMessage = null) }
            try {
                if (state.allEntries.isNotEmpty()) {
                    backupVault.createSnapshot(
                        profile = profile,
                        entries = state.allEntries,
                        label = "Auto Pre-Restore",
                        summary = buildProfileSummary(state.inspected, state.allEntries.size),
                        isAutomatic = true
                    )
                }

                val filesToWrite = backupVault.readSnapshotContents(snapshot)
                val restoredCount = safRepository.restoreFilesToProfile(profile, filesToWrite)
                val reloaded = safRepository.loadProfile(profile)
                val inspected = H3vrSaveInspector.inspect(reloaded.editableFiles)
                val backups = backupVault.listBackups()

                _uiState.update {
                    it.copy(
                        loadedFiles = reloaded.editableFiles,
                        allEntries = reloaded.allEntries,
                        inspected = inspected,
                        parseWarnings = reloaded.parseWarnings,
                        backups = backups,
                        isBusy = false,
                        busyMessage = "",
                        snackbarMessage = "Restored $restoredCount file(s) from '${snapshot.label}'."
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        busyMessage = "",
                        errorMessage = "Restore failed: ${e.message}"
                    )
                }
            }
        }
    }

    fun deleteSnapshot(snapshot: BackupSnapshot) {
        viewModelScope.launch {
            runCatching { backupVault.deleteSnapshot(snapshot) }
            val backups = runCatching { backupVault.listBackups() }.getOrDefault(emptyList())
            _uiState.update {
                it.copy(
                    backups = backups,
                    snackbarMessage = "Deleted snapshot '${snapshot.label}'"
                )
            }
        }
    }

    fun exportSnapshot(snapshot: BackupSnapshot, destinationUri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, busyMessage = "Exporting ZIP archive...") }
            try {
                backupVault.exportSnapshot(snapshot, destinationUri)
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        busyMessage = "",
                        snackbarMessage = "Exported '${snapshot.label}.zip'"
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        busyMessage = "",
                        errorMessage = "Export failed: ${e.message}"
                    )
                }
            }
        }
    }

    fun importSnapshot(sourceUri: Uri) {
        val active = _uiState.value.activeProfile
        val targetId = active?.id ?: "Profile0"
        val targetTitle = active?.displayTitle ?: "Imported Profile"
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, busyMessage = "Importing ZIP backup...") }
            try {
                val imported = backupVault.importSnapshot(sourceUri, targetId, targetTitle)
                val backups = backupVault.listBackups()
                _uiState.update {
                    it.copy(
                        backups = backups,
                        isBusy = false,
                        busyMessage = "",
                        snackbarMessage = "Imported '${imported.label}' (${imported.fileCount} files)"
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        busyMessage = "",
                        errorMessage = "Import failed: ${e.message}"
                    )
                }
            }
        }
    }

    fun exportDecompressedJson(fileRelativePath: String, destinationUri: Uri) {
        val file = _uiState.value.loadedFiles.firstOrNull { it.relativePath == fileRelativePath } ?: return
        viewModelScope.launch {
            try {
                val prettyJson = JsonAstCodec.serialize(file.root, pretty = true)
                safRepository.exportBytes(destinationUri, prettyJson.toByteArray(StandardCharsets.UTF_8))
                _uiState.update { it.copy(snackbarMessage = "Exported formatted JSON for ${file.displayName}") }
            } catch (e: Exception) {
                _uiState.update { it.copy(errorMessage = "Export failed: ${e.message}") }
            }
        }
    }

    private suspend fun autoDetectSavesInternal(
        preferredProfileId: String?,
        userInitiated: Boolean
    ): Boolean {
        _uiState.update {
            it.copy(
                isBusy = true,
                busyMessage = "Scanning headset for H3VR2 saves...",
                errorMessage = null
            )
        }
        return when (val result = safRepository.autoDetectH3vrSaves()) {
            is AutoDetectResult.FoundShizukuDirectory -> {
                val ok = loadShizukuDirectoryInternal(
                    path = result.path,
                    label = result.label,
                    preferredProfileId = preferredProfileId,
                    silent = !userInitiated
                )
                if (ok) {
                    _uiState.update {
                        it.copy(
                            autoDetectStatus = "Auto-connected via Shizuku to ${result.path}",
                            snackbarMessage = "Auto-loaded ${result.profiles.size} H3VR2 profile(s) via Shizuku"
                        )
                    }
                }
                ok
            }

            is AutoDetectResult.FoundLocalDirectory -> {
                preferences.saveLinkedLocalPath(result.directory.absolutePath, result.label)
                val ok = loadLocalDirectoryInternal(
                    directory = result.directory,
                    label = result.label,
                    preferredProfileId = preferredProfileId,
                    silent = !userInitiated
                )
                if (ok) {
                    _uiState.update {
                        it.copy(
                            autoDetectStatus = "Auto-detected ${result.profiles.size} profile(s) in ${result.label}",
                            snackbarMessage = "Auto-detected H3VR2 saves in ${result.label}"
                        )
                    }
                }
                ok
            }

            is AutoDetectResult.FoundPersistedSafTree -> {
                preferences.saveLinkedTree(result.treeUri.toString(), result.label)
                val ok = loadLinkedTreeInternal(
                    uri = result.treeUri,
                    preferredProfileId = preferredProfileId,
                    silentOnPermissionLoss = !userInitiated
                )
                if (ok) {
                    _uiState.update {
                        it.copy(
                            autoDetectStatus = "Auto-connected to ${result.label}",
                            snackbarMessage = "Auto-detected H3VR2 saves in ${result.label}"
                        )
                    }
                }
                ok
            }

            is AutoDetectResult.PermissionNeeded -> {
                val msg = when (result.shizukuStatus) {
                    ShizukuStatus.PERMISSION_REQUIRED ->
                        "Shizuku is running! Tap 'Authorize Shizuku' below to auto-load Android/data/com.rustltd.h3vr2/files/SaveData/ directly with zero file picking."
                    ShizukuStatus.READY ->
                        "Shizuku is connected, but no H3VR2 saves were found yet in Android/data/com.rustltd.h3vr2/files/SaveData/. Launch H3VR2 once to create a save slot, then tap Re-Scan."
                    ShizukuStatus.NOT_RUNNING ->
                        "Shizuku is installed on your headset! Open Shizuku and start it (Wireless Debugging), or grant All Files Access below so VendOS Editor can auto-detect your saves."
                    ShizukuStatus.NOT_INSTALLED ->
                        if (result.hasAllFilesAccess) {
                            "All Files Access is granted, but Android 12+ still hides Android/data/com.rustltd.h3vr2 from normal apps. Install & start Shizuku on your headset for instant zero-picker editing of H3VR2 saves."
                        } else {
                            "Android blocks the Files app from opening Android/data. Grant All Files Access or start Shizuku below so VendOS Editor automatically finds and edits your H3VR2 saves."
                        }
                }
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        busyMessage = "",
                        shizukuStatus = result.shizukuStatus,
                        hasAllFilesAccess = result.hasAllFilesAccess,
                        autoDetectStatus = msg,
                        snackbarMessage = if (userInitiated) "Permission needed to read Android/data." else null
                    )
                }
                false
            }
        }
    }

    private suspend fun loadShizukuDirectoryInternal(
        path: String,
        label: String,
        preferredProfileId: String?,
        silent: Boolean
    ): Boolean {
        _uiState.update { it.copy(isBusy = true, busyMessage = "Loading H3VR2 via Shizuku...", errorMessage = null) }
        return try {
            val profiles = safRepository.discoverProfilesFromShizukuPath(path)
            if (profiles.isEmpty()) {
                _uiState.update { it.copy(isBusy = false, busyMessage = "") }
                return false
            }
            val chosen = profiles.firstOrNull { it.id == preferredProfileId } ?: profiles.first()
            preferences.setLastProfileId(chosen.id)

            val bundle = safRepository.loadProfile(chosen)
            val inspected = H3vrSaveInspector.inspect(bundle.editableFiles)
            val backups = backupVault.listBackups()

            _uiState.update {
                it.copy(
                    isConnected = true,
                    isSingleFileMode = false,
                    linkedLabel = label,
                    linkedTreeUri = null,
                    linkedSingleFileUri = null,
                    linkedLocalPath = null,
                    linkedShizukuPath = path,
                    profiles = profiles,
                    activeProfile = chosen,
                    loadedFiles = bundle.editableFiles,
                    allEntries = bundle.allEntries,
                    inspected = inspected,
                    parseWarnings = bundle.parseWarnings,
                    selectedInspectorFilePath = bundle.editableFiles.firstOrNull()?.relativePath,
                    backups = backups,
                    isBusy = false,
                    busyMessage = ""
                )
            }
            true
        } catch (e: Exception) {
            _uiState.update {
                it.copy(
                    isBusy = false,
                    busyMessage = "",
                    errorMessage = if (silent) null else "Shizuku load failed: ${e.message}"
                )
            }
            false
        }
    }

    private suspend fun loadLocalDirectoryInternal(
        directory: File,
        label: String,
        preferredProfileId: String?,
        silent: Boolean
    ): Boolean {
        _uiState.update { it.copy(isBusy = true, busyMessage = "Loading headset profiles...", errorMessage = null) }
        return try {
            val profiles = safRepository.discoverProfilesFromLocalDir(directory)
            if (profiles.isEmpty()) {
                _uiState.update { it.copy(isBusy = false, busyMessage = "") }
                return false
            }
            val chosen = profiles.firstOrNull { it.id == preferredProfileId } ?: profiles.first()
            preferences.setLastProfileId(chosen.id)

            val bundle = safRepository.loadProfile(chosen)
            val inspected = H3vrSaveInspector.inspect(bundle.editableFiles)
            val backups = backupVault.listBackups()

            _uiState.update {
                it.copy(
                    isConnected = true,
                    isSingleFileMode = false,
                    linkedLabel = label,
                    linkedTreeUri = null,
                    linkedSingleFileUri = null,
                    linkedLocalPath = directory.absolutePath,
                    linkedShizukuPath = null,
                    profiles = profiles,
                    activeProfile = chosen,
                    loadedFiles = bundle.editableFiles,
                    allEntries = bundle.allEntries,
                    inspected = inspected,
                    parseWarnings = bundle.parseWarnings,
                    selectedInspectorFilePath = bundle.editableFiles.firstOrNull()?.relativePath,
                    backups = backups,
                    isBusy = false,
                    busyMessage = ""
                )
            }
            true
        } catch (e: Exception) {
            _uiState.update {
                it.copy(
                    isBusy = false,
                    busyMessage = "",
                    errorMessage = if (silent) null else "Could not read folder: ${e.message}"
                )
            }
            false
        }
    }

    private suspend fun loadLinkedTreeInternal(
        uri: Uri,
        preferredProfileId: String?,
        silentOnPermissionLoss: Boolean
    ): Boolean {
        _uiState.update { it.copy(isBusy = true, busyMessage = "Scanning SaveData profiles...", errorMessage = null) }
        return try {
            val profiles = safRepository.discoverProfiles(uri)
            val label = safRepository.resolveDisplayName(uri)
            val chosen = profiles.firstOrNull { it.id == preferredProfileId } ?: profiles.first()
            preferences.setLastProfileId(chosen.id)

            val bundle = safRepository.loadProfile(chosen)
            val inspected = H3vrSaveInspector.inspect(bundle.editableFiles)
            val backups = backupVault.listBackups()

            _uiState.update {
                it.copy(
                    isConnected = true,
                    isSingleFileMode = false,
                    linkedLabel = label,
                    linkedTreeUri = uri.toString(),
                    linkedSingleFileUri = null,
                    linkedLocalPath = null,
                    linkedShizukuPath = null,
                    profiles = profiles,
                    activeProfile = chosen,
                    loadedFiles = bundle.editableFiles,
                    allEntries = bundle.allEntries,
                    inspected = inspected,
                    parseWarnings = bundle.parseWarnings,
                    selectedInspectorFilePath = bundle.editableFiles.firstOrNull()?.relativePath,
                    backups = backups,
                    isBusy = false,
                    busyMessage = ""
                )
            }
            true
        } catch (e: Exception) {
            _uiState.update {
                it.copy(
                    isBusy = false,
                    busyMessage = "",
                    errorMessage = if (silentOnPermissionLoss) null else "Could not open folder: ${e.message}"
                )
            }
            false
        }
    }

    private suspend fun loadSingleFileInternal(uri: Uri, silentOnPermissionLoss: Boolean): Boolean {
        _uiState.update { it.copy(isBusy = true, busyMessage = "Decompressing .json.gz...", errorMessage = null) }
        return try {
            val bundle = safRepository.loadSingleFile(uri)
            val inspected = H3vrSaveInspector.inspect(bundle.editableFiles)
            val backups = backupVault.listBackups()
            _uiState.update {
                it.copy(
                    isConnected = true,
                    isSingleFileMode = true,
                    linkedLabel = bundle.profile.displayTitle,
                    linkedTreeUri = null,
                    linkedSingleFileUri = uri.toString(),
                    linkedLocalPath = null,
                    linkedShizukuPath = null,
                    profiles = listOf(bundle.profile),
                    activeProfile = bundle.profile,
                    loadedFiles = bundle.editableFiles,
                    allEntries = bundle.allEntries,
                    inspected = inspected,
                    parseWarnings = bundle.parseWarnings,
                    selectedInspectorFilePath = bundle.editableFiles.firstOrNull()?.relativePath,
                    backups = backups,
                    isBusy = false,
                    busyMessage = ""
                )
            }
            true
        } catch (e: Exception) {
            _uiState.update {
                it.copy(
                    isBusy = false,
                    busyMessage = "",
                    errorMessage = if (silentOnPermissionLoss) null else "Could not open save file: ${e.message}"
                )
            }
            false
        }
    }

    private suspend fun loadProfileBundle(profile: ProfileDescriptor) {
        _uiState.update { it.copy(isBusy = true, busyMessage = "Loading ${profile.displayTitle}...", errorMessage = null) }
        try {
            val bundle = safRepository.loadProfile(profile)
            val inspected = H3vrSaveInspector.inspect(bundle.editableFiles)
            _uiState.update {
                it.copy(
                    activeProfile = profile,
                    loadedFiles = bundle.editableFiles,
                    allEntries = bundle.allEntries,
                    inspected = inspected,
                    parseWarnings = bundle.parseWarnings,
                    selectedInspectorFilePath = bundle.editableFiles.firstOrNull()?.relativePath,
                    isBusy = false,
                    busyMessage = ""
                )
            }
        } catch (e: Exception) {
            _uiState.update {
                it.copy(
                    isBusy = false,
                    busyMessage = "",
                    errorMessage = "Failed loading ${profile.displayTitle}: ${e.message}"
                )
            }
        }
    }

    private fun mutateFileNode(fileRelativePath: String, transform: (JsonNode) -> JsonNode) {
        val updatedFiles = _uiState.value.loadedFiles.map { file ->
            if (file.relativePath == fileRelativePath) {
                file.copy(root = transform(file.root))
            } else {
                file
            }
        }
        commitLoadedFiles(updatedFiles, snackbar = null)
    }

    private fun commitLoadedFiles(updatedFiles: List<LoadedSaveFile>, snackbar: String?) {
        val inspected = H3vrSaveInspector.inspect(updatedFiles)
        _uiState.update {
            it.copy(
                loadedFiles = updatedFiles,
                inspected = inspected,
                snackbarMessage = snackbar ?: it.snackbarMessage
            )
        }
    }

    private fun buildProfileSummary(inspected: InspectedProfileData, fileCount: Int): String {
        val parts = mutableListOf<String>()
        inspected.currencies.firstOrNull()?.let { c ->
            parts.add("${c.label}: ${c.value.toLong()}")
        }
        if (inspected.resources.isNotEmpty()) {
            parts.add("${inspected.resources.size} resources")
        }
        parts.add("$fileCount files")
        return parts.joinToString(" • ")
    }
}
