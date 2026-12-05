package com.example.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.codec.DetectedNumericField
import com.example.data.codec.DetectedUnlockField
import com.example.data.codec.H3vrCatalog
import com.example.data.codec.H3vrSaveInspector
import com.example.data.codec.InspectedProfileData
import com.example.data.codec.JsonAstCodec
import com.example.data.codec.JsonNode
import com.example.data.codec.JsonPath
import com.example.data.codec.LoadedSaveFile
import com.example.data.codec.NumericCategory
import com.example.data.codec.SaveSchemaDumper
import com.example.data.codec.TurningIssueDiagnostic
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
import com.example.data.update.AppUpdateManager
import com.example.data.update.ReleaseInfo
import com.example.data.update.UpdateState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean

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
    val currentVersionName: String = "1.0.0",
    val currentVersionCode: Int = 100,
    val autoCheckUpdates: Boolean = true,
    val updateRepoSlug: String = "",
    val updateState: UpdateState = UpdateState.Idle,
    val updateBannerDismissed: Boolean = false,
    val isH3vrRunning: Boolean = false,
    val lastUnlockSummary: String? = null,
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
    val updateManager = AppUpdateManager(application.applicationContext)

    private val _uiState = MutableStateFlow(
        EditorUiState(
            currentVersionName = updateManager.currentVersionName(),
            currentVersionCode = updateManager.currentVersionCode(),
            updateRepoSlug = updateManager.defaultRepoSlug()
        )
    )
    val uiState: StateFlow<EditorUiState> = _uiState.asStateFlow()

    private val startupFinished = AtomicBoolean(false)
    private val autoDetectMutex = Mutex()
    private val mutationMutex = Mutex()
    private var updateJob: Job? = null

    init {
        // Observe live Shizuku binder / permission changes AFTER initial startup completes
        viewModelScope.launch {
            shizukuBridge.status.collect { status ->
                _uiState.update { it.copy(shizukuStatus = status) }
                if (startupFinished.get() &&
                    status == ShizukuStatus.READY &&
                    !_uiState.value.isConnected &&
                    !_uiState.value.isBusy
                ) {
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

        // Perform ALL startup I/O, binder checks, and file scans completely off the Main Thread
        viewModelScope.launch(Dispatchers.IO) {
            val settings = preferences.settingsFlow.first()
            val backups = runCatching { backupVault.listBackups() }.getOrDefault(emptyList())
            val shizukuNow = shizukuBridge.refreshStatusAsync()
            val allFilesNow = safRepository.hasAllFilesAccess()
            val h3vrRunningNow = if (shizukuNow == ShizukuStatus.READY) {
                shizukuBridge.isPackageRunning(H3VR2_PACKAGE)
            } else {
                false
            }
            val effectiveRepo = settings.customUpdateRepo.ifBlank { updateManager.defaultRepoSlug() }

            _uiState.update {
                it.copy(
                    autoBackupBeforeSave = settings.autoBackupBeforeSave,
                    darkTheme = settings.darkTheme,
                    autoCheckUpdates = settings.autoCheckUpdates,
                    updateRepoSlug = effectiveRepo,
                    backups = backups,
                    shizukuStatus = shizukuNow,
                    hasAllFilesAccess = allFilesNow,
                    isH3vrRunning = h3vrRunningNow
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

            startupFinished.set(true)

            // Non-blocking background update check after saves are ready
            if (settings.autoCheckUpdates && effectiveRepo.isNotBlank()) {
                delay(1_200L)
                checkForUpdatesInternal(repoInput = effectiveRepo, silent = true)
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        shizukuBridge.close()
    }

    /**
     * Called when the activity resumes (e.g. after returning from All Files Access settings,
     * Install Unknown Apps settings, or starting Shizuku on the headset).
     * Runs entirely off the Main Thread to prevent ANRs during Quest window transitions.
     */
    fun onAppResumed() {
        viewModelScope.launch(Dispatchers.IO) {
            val shizukuNow = shizukuBridge.refreshStatusAsync()
            val allFilesNow = safRepository.hasAllFilesAccess()
            val canInstallNow = updateManager.canRequestPackageInstalls()
            val h3vrRunningNow = if (shizukuNow == ShizukuStatus.READY) {
                shizukuBridge.isPackageRunning(H3VR2_PACKAGE)
            } else {
                false
            }
            val prev = _uiState.value
            val newlyGranted = (!prev.hasAllFilesAccess && allFilesNow) ||
                (prev.shizukuStatus != ShizukuStatus.READY && shizukuNow == ShizukuStatus.READY)

            _uiState.update { current ->
                val canUseShizuku = shizukuNow == ShizukuStatus.READY
                val updatedUpdateState = when (val u = current.updateState) {
                    is UpdateState.ReadyToInstall -> u.copy(
                        needsInstallPermission = !canInstallNow && !canUseShizuku,
                        canUseShizukuInstall = canUseShizuku
                    )
                    else -> u
                }
                current.copy(
                    shizukuStatus = shizukuNow,
                    hasAllFilesAccess = allFilesNow,
                    isH3vrRunning = h3vrRunningNow,
                    updateState = updatedUpdateState
                )
            }

            if (startupFinished.get() && !prev.isConnected && !prev.isBusy &&
                (newlyGranted || shizukuNow == ShizukuStatus.READY)
            ) {
                autoDetectSavesInternal(preferredProfileId = prev.activeProfile?.id, userInitiated = false)
            }
        }
    }

    fun requestShizukuOrLoad() {
        viewModelScope.launch(Dispatchers.IO) {
            when (shizukuBridge.refreshStatusAsync()) {
                ShizukuStatus.READY -> autoDetectSavesInternal(
                    preferredProfileId = _uiState.value.activeProfile?.id,
                    userInitiated = true
                )
                ShizukuStatus.PERMISSION_REQUIRED -> {
                    val requested = shizukuBridge.requestPermissionAsync()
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
    }

    fun autoDetectSaves() {
        viewModelScope.launch(Dispatchers.IO) {
            autoDetectSavesInternal(
                preferredProfileId = _uiState.value.activeProfile?.id,
                userInitiated = true
            )
        }
    }

    fun forceStopH3vr() {
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isBusy = true, busyMessage = "Closing H3VR2 safely via Shizuku...") }
            val ok = shizukuBridge.forceStopPackage(H3VR2_PACKAGE)
            delay(350L)
            val stillRunning = shizukuBridge.isPackageRunning(H3VR2_PACKAGE)
            _uiState.update {
                it.copy(
                    isH3vrRunning = stillRunning,
                    isBusy = false,
                    busyMessage = "",
                    snackbarMessage = if (ok && !stillRunning) {
                        "H3VR2 closed. Your save edits will not be overwritten by the game."
                    } else {
                        "Could not verify H3VR2 closed — quit H3VR2 from Quest Home before saving."
                    }
                )
            }
        }
    }

    fun buildSaveSchemaAsync(onResult: (String) -> Unit) {
        val state = _uiState.value
        viewModelScope.launch(Dispatchers.Default) {
            val report = SaveSchemaDumper.buildReport(
                profileTitle = state.activeProfile?.displayTitle.orEmpty(),
                allEntries = state.allEntries,
                loadedFiles = state.loadedFiles,
                parseWarnings = state.parseWarnings
            )
            withContext(Dispatchers.Main) {
                onResult(report)
            }
        }
    }

    fun exportSaveSchema(destinationUri: Uri) {
        val state = _uiState.value
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val report = withContext(Dispatchers.Default) {
                    SaveSchemaDumper.buildReport(
                        profileTitle = state.activeProfile?.displayTitle.orEmpty(),
                        allEntries = state.allEntries,
                        loadedFiles = state.loadedFiles,
                        parseWarnings = state.parseWarnings
                    )
                }
                safRepository.exportBytes(destinationUri, report.toByteArray(StandardCharsets.UTF_8))
                _uiState.update {
                    it.copy(snackbarMessage = "Exported Deep Save Schema (${report.length / 1024} KB).")
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(errorMessage = "Schema export failed: ${e.message}") }
            }
        }
    }

    fun checkForUpdates(silent: Boolean = false, repoOverride: String? = null) {
        if (repoOverride != null) {
            setUpdateRepoSlug(repoOverride)
        }
        val repo = (repoOverride?.let { AppUpdateManager.normalizeRepoSlug(it) ?: it.trim() }
            ?: _uiState.value.updateRepoSlug)
            .ifBlank { updateManager.defaultRepoSlug() }
        if (repo.isBlank()) {
            if (!silent) {
                _uiState.update {
                    it.copy(
                        updateState = UpdateState.Error(
                            "Enter your GitHub repository (owner/repo) above to check GitHub Releases for updates."
                        )
                    )
                }
            }
            return
        }
        updateJob?.cancel()
        updateJob = viewModelScope.launch(Dispatchers.IO) {
            checkForUpdatesInternal(repoInput = repo, silent = silent)
        }
    }

    private suspend fun checkForUpdatesInternal(repoInput: String, silent: Boolean) {
        if (!silent) {
            _uiState.update { it.copy(updateState = UpdateState.Checking, updateBannerDismissed = false) }
        }
        val result = updateManager.checkForUpdate(repoInput)
        _uiState.update { current ->
            when (result) {
                is UpdateState.UpdateAvailable -> current.copy(
                    updateState = result,
                    updateBannerDismissed = false
                )
                is UpdateState.Error -> if (silent) {
                    current
                } else {
                    current.copy(updateState = result)
                }
                is UpdateState.UpToDate -> if (silent) {
                    current.copy(updateState = result)
                } else {
                    current.copy(
                        updateState = result,
                        snackbarMessage = "VendOS Editor v${result.checkedVersionName} is already up to date."
                    )
                }
                else -> current.copy(updateState = result)
            }
        }
    }

    fun downloadUpdate(release: ReleaseInfo) {
        updateJob?.cancel()
        updateJob = viewModelScope.launch(Dispatchers.IO) {
            _uiState.update {
                it.copy(
                    updateState = UpdateState.Downloading(
                        release = release,
                        progress = 0f,
                        downloadedBytes = 0L,
                        totalBytes = release.sizeBytes
                    ),
                    updateBannerDismissed = false
                )
            }
            try {
                val apkFile = updateManager.downloadAndVerifyApk(release) { progress, downloaded, total ->
                    _uiState.update { current ->
                        current.copy(
                            updateState = UpdateState.Downloading(
                                release = release,
                                progress = progress,
                                downloadedBytes = downloaded,
                                totalBytes = total
                            )
                        )
                    }
                }
                val canUseShizuku = shizukuBridge.refreshStatus() == ShizukuStatus.READY
                val needsPerm = !updateManager.canRequestPackageInstalls() && !canUseShizuku
                _uiState.update {
                    it.copy(
                        updateState = UpdateState.ReadyToInstall(
                            release = release,
                            apkFilePath = apkFile.absolutePath,
                            needsInstallPermission = needsPerm,
                            canUseShizukuInstall = canUseShizuku
                        ),
                        snackbarMessage = if (canUseShizuku) {
                            "Update v${release.versionName} verified. Tap 'Install via Shizuku' to update."
                        } else {
                            "Update v${release.versionName} verified (SHA-256) and ready to install."
                        }
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        updateState = UpdateState.Error(
                            message = e.message ?: "Update download failed.",
                            release = release
                        )
                    )
                }
            }
        }
    }

    /**
     * Installs a verified downloaded APK.
     * On Meta Quest where Shizuku is running, uses Shizuku `pm install -r -d` directly
     * (bypasses Horizon OS's broken "Install unknown apps" UI). Otherwise hands off to Android's
     * system PackageInstaller via [launchSystemInstaller].
     */
    fun installDownloadedUpdate(
        apkFilePath: String,
        launchSystemInstaller: (Intent) -> Unit
    ) {
        val currentState = _uiState.value.updateState
        val release = when (currentState) {
            is UpdateState.ReadyToInstall -> currentState.release
            is UpdateState.Error -> currentState.release
            else -> null
        }
        viewModelScope.launch(Dispatchers.IO) {
            val apkFile = File(apkFilePath)
            if (!apkFile.isFile || apkFile.length() <= 0L) {
                _uiState.update {
                    it.copy(updateState = UpdateState.Error("Update APK file is missing. Tap Check for Updates to download again.", release))
                }
                return@launch
            }

            if (shizukuBridge.refreshStatus() == ShizukuStatus.READY) {
                if (release != null) {
                    _uiState.update { it.copy(updateState = UpdateState.Installing(release)) }
                }
                val shizukuError = shizukuBridge.installApkViaShizuku(apkFile)
                if (shizukuError == null) {
                    _uiState.update {
                        it.copy(snackbarMessage = "Update installed via Shizuku!")
                    }
                    return@launch
                }
                // Surface signature mismatch cleanly instead of confusing fallback
                if (shizukuError.contains("INSTALL_FAILED_UPDATE_INCOMPATIBLE", ignoreCase = true) ||
                    shizukuError.contains("signatures do not match", ignoreCase = true)
                ) {
                    _uiState.update {
                        it.copy(
                            updateState = UpdateState.Error(
                                message = "Signature mismatch: your current APK was signed with a different key than GitHub Releases. Uninstall once and install VendOS-Editor.apk from GitHub Releases so all future auto-updates work in-place.",
                                release = release
                            )
                        )
                    }
                    return@launch
                }
                // Try system installer as fallback if Shizuku install failed for another reason
                withContext(Dispatchers.Main) {
                    try {
                        launchSystemInstaller(updateManager.buildInstallApkIntent(apkFile))
                    } catch (e: Exception) {
                        _uiState.update {
                            it.copy(
                                updateState = UpdateState.Error(
                                    message = "Shizuku install failed ($shizukuError) and system installer could not open (${e.message}).",
                                    release = release
                                )
                            )
                        }
                    }
                }
                return@launch
            }

            withContext(Dispatchers.Main) {
                try {
                    launchSystemInstaller(updateManager.buildInstallApkIntent(apkFile))
                } catch (e: Exception) {
                    _uiState.update {
                        it.copy(
                            updateState = UpdateState.Error(
                                message = "Could not launch Quest/Android installer (${e.message ?: "unsupported"}). Start Shizuku for 1-tap in-app updates.",
                                release = release
                            )
                        )
                    }
                }
            }
        }
    }

    fun reportUpdateError(message: String) {
        val rel = (_uiState.value.updateState as? UpdateState.ReadyToInstall)?.release
        _uiState.update {
            it.copy(updateState = UpdateState.Error(message = message, release = rel))
        }
    }

    fun setAutoCheckUpdates(enabled: Boolean) {
        _uiState.update { it.copy(autoCheckUpdates = enabled) }
        viewModelScope.launch(Dispatchers.IO) { preferences.setAutoCheckUpdates(enabled) }
    }

    fun setUpdateRepoSlug(rawInput: String) {
        val normalized = AppUpdateManager.normalizeRepoSlug(rawInput) ?: rawInput.trim()
        _uiState.update { it.copy(updateRepoSlug = normalized) }
        viewModelScope.launch(Dispatchers.IO) { preferences.setCustomUpdateRepo(normalized) }
    }

    fun dismissUpdateBanner() {
        _uiState.update { it.copy(updateBannerDismissed = true) }
    }

    fun buildInstallApkIntent(apkFilePath: String): Intent {
        return updateManager.buildInstallApkIntent(File(apkFilePath))
    }

    fun buildUnknownSourcesIntent(): Intent {
        return updateManager.buildUnknownSourcesSettingsIntent()
    }

    fun buildAppDetailsIntent(): Intent {
        return updateManager.buildAppDetailsSettingsIntent()
    }

    fun selectTab(tab: EditorTab) {
        _uiState.update { it.copy(activeTab = tab) }
    }

    fun selectInspectorFile(relativePath: String?) {
        _uiState.update { it.copy(selectedInspectorFilePath = relativePath) }
    }

    fun showMessage(message: String) {
        _uiState.update { it.copy(snackbarMessage = message) }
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
        viewModelScope.launch(Dispatchers.IO) { preferences.setDarkTheme(next) }
    }

    fun setAutoBackupBeforeSave(enabled: Boolean) {
        _uiState.update { it.copy(autoBackupBeforeSave = enabled) }
        viewModelScope.launch(Dispatchers.IO) { preferences.setAutoBackupBeforeSave(enabled) }
    }

    fun linkFolderUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            safRepository.takePersistablePermissions(uri)
            val label = safRepository.resolveDisplayName(uri)
            preferences.saveLinkedTree(uri.toString(), label)
            loadLinkedTreeInternal(uri = uri, preferredProfileId = null, silentOnPermissionLoss = false)
        }
    }

    fun openSingleFileUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            safRepository.takePersistablePermissions(uri)
            val label = safRepository.resolveDisplayName(uri)
            preferences.saveLinkedSingleFile(uri.toString(), label)
            loadSingleFileInternal(uri = uri, silentOnPermissionLoss = false)
        }
    }

    fun disconnectSource() {
        viewModelScope.launch(Dispatchers.IO) {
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
        viewModelScope.launch(Dispatchers.IO) {
            preferences.setLastProfileId(profile.id)
            loadProfileBundle(profile)
        }
    }

    fun reloadActiveSource() {
        val state = _uiState.value
        viewModelScope.launch(Dispatchers.IO) {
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

    /**
     * Instant optimistic UI update + background AST mutation so typing numbers or
     * tapping +10K chips never stutters or re-walks the entire save profile on Main Thread.
     */
    fun updateNumericField(
        fileRelativePath: String,
        jsonPath: JsonPath,
        newValue: Double,
        isIntegral: Boolean
    ) {
        val safeValue = if (newValue.isFinite()) {
            newValue.coerceIn(0.0, MAX_SAFE_INT32_DOUBLE)
        } else {
            0.0
        }
        val targetId = "$fileRelativePath::${jsonPath.toDisplayString()}"
        // 1. Instant lightweight UI patch on inspected list
        _uiState.update { current ->
            current.copy(
                inspected = current.inspected.patchNumeric(targetId, safeValue)
            )
        }
        // 2. Apply AST mutation off the Main Thread (strictly within C# Int32 range!)
        val newNode = if (isIntegral) {
            JsonNode.Num.ofLong(safeValue.toLong().coerceIn(0L, MAX_SAFE_INT32))
        } else {
            JsonNode.Num.ofDouble(safeValue)
        }
        mutateFileNodeAsync(fileRelativePath, reinspect = false) { root ->
            JsonAstCodec.setAtPath(root, jsonPath, newNode)
        }
    }

    fun maxAllInCategory(category: NumericCategory, targetAmount: Long = 999_999L) {
        val safeTarget = targetAmount.coerceIn(0L, MAX_SAFE_INT32)
        val fields: List<DetectedNumericField> = when (category) {
            NumericCategory.CURRENCY -> _uiState.value.inspected.currencies
            NumericCategory.RESOURCE -> _uiState.value.inspected.resources
            NumericCategory.PROGRESSION -> _uiState.value.inspected.progression
        }
        if (fields.isEmpty()) return

        viewModelScope.launch(Dispatchers.Default) {
            mutationMutex.withLock {
                val byFile = fields.groupBy { it.fileRelativePath }
                val updatedFiles = _uiState.value.loadedFiles.map { file ->
                    val targets = byFile[file.relativePath] ?: return@map file
                    var nextRoot = file.root
                    for (field in targets) {
                        val node = if (field.isIntegral) JsonNode.Num.ofLong(safeTarget) else JsonNode.Num.ofDouble(safeTarget.toDouble())
                        nextRoot = JsonAstCodec.setAtPath(nextRoot, field.jsonPath, node)
                    }
                    file.copy(root = nextRoot, isDirty = true)
                }
                val inspected = H3vrSaveInspector.inspect(updatedFiles)
                _uiState.update {
                    it.copy(
                        loadedFiles = updatedFiles,
                        inspected = inspected,
                        snackbarMessage = "Boosted ${fields.size} field(s) to $safeTarget"
                    )
                }
            }
        }
    }

    fun toggleBoolField(fileRelativePath: String, jsonPath: JsonPath, unlocked: Boolean) {
        val targetId = "$fileRelativePath::${jsonPath.toDisplayString()}"
        val existingField = _uiState.value.inspected.findBoolToggle(targetId)
        val rawBoolValue = if (existingField?.inverted == true) !unlocked else unlocked
        _uiState.update { current ->
            current.copy(inspected = current.inspected.patchBool(targetId, unlocked))
        }
        mutateFileNodeAsync(fileRelativePath, reinspect = false) { root ->
            JsonAstCodec.setAtPath(root, jsonPath, JsonNode.Bool(rawBoolValue))
        }
    }

    fun updateTierField(fileRelativePath: String, jsonPath: JsonPath, newLevel: Long) {
        val clamped = newLevel.coerceIn(0L, MAX_SAFE_TIER)
        val targetId = "$fileRelativePath::${jsonPath.toDisplayString()}"
        _uiState.update { current ->
            current.copy(inspected = current.inspected.patchTier(targetId, clamped))
        }
        mutateFileNodeAsync(fileRelativePath, reinspect = false) { root ->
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
        mutateFileNodeAsync(fileRelativePath, reinspect = true) { root ->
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
        mutateFileNodeAsync(fileRelativePath, reinspect = true) { root ->
            JsonAstCodec.updateAtPath(root, jsonPath) { node ->
                val arr = node as? JsonNode.Arr ?: return@updateAtPath node
                JsonNode.Arr(arr.items.filterNot { (it as? JsonNode.Str)?.value == entryToRemove })
            }
        }
    }

    fun repairVrTurning(targetTurnMode: Long = 1L, resetComfortToggles: Boolean = true) {
        val diagnostic = _uiState.value.inspected.turningIssue ?: return
        viewModelScope.launch(Dispatchers.Default) {
            mutationMutex.withLock {
                val updatedFiles = H3vrCatalog.repairVrTurning(
                    files = _uiState.value.loadedFiles,
                    diagnostic = diagnostic,
                    targetTurnMode = targetTurnMode,
                    resetComfortToggles = resetComfortToggles
                )
                val inspected = H3vrSaveInspector.inspect(updatedFiles)
                val modeName = if (targetTurnMode == 1L) "Snap Turn" else "Smooth Turn"
                _uiState.update {
                    it.copy(
                        loadedFiles = updatedFiles,
                        inspected = inspected,
                        snackbarMessage = "Restored VR Locomotion & $modeName in ${diagnostic.fileRelativePath}. Tap 'Save to Headset' to apply."
                    )
                }
            }
        }
    }

    fun sanitizeCorruptedSaveValues() {
        viewModelScope.launch(Dispatchers.Default) {
            mutationMutex.withLock {
                val res = H3vrCatalog.sanitizeCorruptedSaveValues(_uiState.value.loadedFiles)
                val inspected = H3vrSaveInspector.inspect(res.updatedFiles)
                val msg = if (res.cleanedCount > 0) {
                    "Cleaned ${res.cleanedCount} corrupted save value(s) across your profile. Tap 'Save to Headset' to apply."
                } else {
                    "No corrupted save values found."
                }
                _uiState.update {
                    it.copy(
                        loadedFiles = res.updatedFiles,
                        inspected = inspected,
                        lastUnlockSummary = msg,
                        snackbarMessage = msg
                    )
                }
            }
        }
    }

    fun unlockAllHubAlliesAndFashionMeat() {
        applyUnlockBatch(
            items = _uiState.value.inspected.merchants,
            label = "HUB Allies & Fashion Meat",
            injectAllies = true,
            injectFreeplay = false,
            injectUpgrades = false
        )
    }

    fun unlockAllFreeplayLevels() {
        applyUnlockBatch(
            items = _uiState.value.inspected.freeplayLevels,
            label = "Facility Freeplay Levels",
            injectAllies = false,
            injectFreeplay = true,
            injectUpgrades = false
        )
    }

    fun maxAllUpgradrUpgrades() {
        applyUnlockBatch(
            items = _uiState.value.inspected.upgrades,
            label = "UPGRADR Upgrades",
            injectAllies = false,
            injectFreeplay = false,
            injectUpgrades = true
        )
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
        applyUnlockBatch(
            items = items,
            label = category.name.lowercase().replace('_', ' '),
            injectAllies = category == UnlockCategory.MERCHANT,
            injectFreeplay = category == UnlockCategory.FREEPLAY_LEVEL,
            injectUpgrades = category == UnlockCategory.UPGRADE
        )
    }

    fun unlockEverythingInProfile() {
        val ins = _uiState.value.inspected
        val allItems = ins.freeplayLevels + ins.upgrades + ins.purchases +
            ins.gameProgress + ins.merchants + ins.loadouts + ins.spawnrRecipes
        applyUnlockBatch(
            items = allItems,
            label = "profile",
            injectAllies = true,
            injectFreeplay = true,
            injectUpgrades = true
        )
    }

    private fun applyUnlockBatch(
        items: List<DetectedUnlockField>,
        label: String,
        injectAllies: Boolean,
        injectFreeplay: Boolean,
        injectUpgrades: Boolean
    ) {
        val toggles = items.filterIsInstance<DetectedUnlockField.BoolToggle>()
        val tiers = items.filterIsInstance<DetectedUnlockField.TierLevel>()

        viewModelScope.launch(Dispatchers.Default) {
            mutationMutex.withLock {
                val togglesByFile = toggles.groupBy { it.fileRelativePath }
                val tiersByFile = tiers.groupBy { it.fileRelativePath }
                var touchedTogglesOrTiers = 0
                var workingFiles = _uiState.value.loadedFiles.map { file ->
                    if (H3vrSaveInspector.isProtectedFromAutoEdit(file.relativePath)) {
                        return@map file
                    }
                    val fileToggles = togglesByFile[file.relativePath].orEmpty()
                    val fileTiers = tiersByFile[file.relativePath].orEmpty()
                    if (fileToggles.isEmpty() && fileTiers.isEmpty()) return@map file

                    var nextRoot = file.root
                    var changed = false
                    for (t in fileToggles) {
                        val desiredBool = !t.inverted
                        if (!t.unlocked) {
                            nextRoot = JsonAstCodec.setAtPath(nextRoot, t.jsonPath, JsonNode.Bool(desiredBool))
                            changed = true
                            touchedTogglesOrTiers++
                        }
                    }
                    for (tier in fileTiers) {
                        if (tier.level < tier.maxSuggested) {
                            nextRoot = JsonAstCodec.setAtPath(nextRoot, tier.jsonPath, JsonNode.Num.ofLong(tier.maxSuggested))
                            changed = true
                            touchedTogglesOrTiers++
                        }
                    }
                    if (changed) file.copy(root = nextRoot, isDirty = true) else file
                }

                var injectedTotal = 0
                var catalogUpgradedTotal = 0
                var cleanedTotal = 0

                if (injectAllies) {
                    val res = H3vrCatalog.injectAllHubAllies(workingFiles)
                    workingFiles = res.updatedFiles
                    injectedTotal += res.injectedCount
                    catalogUpgradedTotal += res.upgradedCount
                    cleanedTotal += res.cleanedCount
                }
                if (injectFreeplay) {
                    val res = H3vrCatalog.injectAllFreeplayLevels(workingFiles)
                    workingFiles = res.updatedFiles
                    injectedTotal += res.injectedCount
                    catalogUpgradedTotal += res.upgradedCount
                    cleanedTotal += res.cleanedCount
                }
                if (injectUpgrades) {
                    val res = H3vrCatalog.injectAndMaxUpgradrUpgrades(workingFiles)
                    workingFiles = res.updatedFiles
                    injectedTotal += res.injectedCount
                    catalogUpgradedTotal += res.upgradedCount
                    cleanedTotal += res.cleanedCount
                }

                val totalModified = touchedTogglesOrTiers + injectedTotal + catalogUpgradedTotal + cleanedTotal
                val modifiedFileNames = workingFiles
                    .filter { wf ->
                        val prev = _uiState.value.loadedFiles.firstOrNull { it.relativePath == wf.relativePath }
                        prev != null && wf.root !== prev.root
                    }
                    .map { it.displayName }

                val inspected = H3vrSaveInspector.inspect(workingFiles)
                val statusMsg = if (totalModified == 0) {
                    "All matching $label entries are already unlocked across ${workingFiles.size} file(s)."
                } else {
                    val detailParts = buildList {
                        if (injectedTotal > 0) add("+$injectedTotal injected")
                        if (cleanedTotal > 0) add("$cleanedTotal cleaned")
                    }
                    val detailSuffix = if (detailParts.isNotEmpty()) " (${detailParts.joinToString(", ")})" else ""
                    "Updated $totalModified item(s)$detailSuffix in ${modifiedFileNames.joinToString(", ")}. VR settings & stats untouched."
                }
                _uiState.update {
                    it.copy(
                        loadedFiles = workingFiles,
                        inspected = inspected,
                        lastUnlockSummary = statusMsg,
                        snackbarMessage = statusMsg
                    )
                }
            }
        }
    }

    fun updateJsonNode(fileRelativePath: String, jsonPath: JsonPath, newNode: JsonNode) {
        mutateFileNodeAsync(fileRelativePath, reinspect = true) { root ->
            JsonAstCodec.setAtPath(root, jsonPath, newNode)
        }
    }

    fun applyRawJsonAsync(
        fileRelativePath: String,
        rawText: String,
        onResult: (error: String?) -> Unit
    ) {
        viewModelScope.launch(Dispatchers.Default) {
            val error = try {
                val parsed = JsonAstCodec.parse(rawText)
                mutationMutex.withLock {
                    val updatedFiles = _uiState.value.loadedFiles.map { file ->
                        if (file.relativePath == fileRelativePath) {
                            file.copy(root = parsed, isDirty = true)
                        } else {
                            file
                        }
                    }
                    val inspected = H3vrSaveInspector.inspect(updatedFiles)
                    _uiState.update {
                        it.copy(
                            loadedFiles = updatedFiles,
                            inspected = inspected,
                            snackbarMessage = "Applied JSON edits to $fileRelativePath"
                        )
                    }
                }
                null
            } catch (e: Exception) {
                e.message ?: "Invalid JSON syntax"
            }
            withContext(Dispatchers.Main) {
                onResult(error)
            }
        }
    }

    fun revertFile(fileRelativePath: String) {
        viewModelScope.launch(Dispatchers.Default) {
            mutationMutex.withLock {
                val updated = _uiState.value.loadedFiles.map { file ->
                    if (file.relativePath == fileRelativePath) {
                        file.copy(root = file.originalRoot, isDirty = false)
                    } else {
                        file
                    }
                }
                val inspected = H3vrSaveInspector.inspect(updated)
                _uiState.update {
                    it.copy(
                        loadedFiles = updated,
                        inspected = inspected,
                        snackbarMessage = "Reverted $fileRelativePath"
                    )
                }
            }
        }
    }

    fun revertAllChanges() {
        viewModelScope.launch(Dispatchers.Default) {
            mutationMutex.withLock {
                val updated = _uiState.value.loadedFiles.map {
                    it.copy(root = it.originalRoot, isDirty = false)
                }
                val inspected = H3vrSaveInspector.inspect(updated)
                _uiState.update {
                    it.copy(
                        loadedFiles = updated,
                        inspected = inspected,
                        snackbarMessage = "Reverted all unsaved edits"
                    )
                }
            }
        }
    }

    fun saveDirtyFiles() {
        viewModelScope.launch(Dispatchers.IO) {
            val state = mutationMutex.withLock { _uiState.value }
            val dirtyFiles = state.loadedFiles.filter { it.isDirty }
            if (dirtyFiles.isEmpty()) {
                _uiState.update { it.copy(snackbarMessage = "No unsaved changes to write.") }
                return@launch
            }

            _uiState.update { it.copy(isBusy = true, busyMessage = "Compressing & writing .json.gz saves...", errorMessage = null) }
            try {
                // If H3VR2 is currently running and Shizuku is ready, force-stop it first so the game's
                // in-memory state doesn't overwrite our newly written saves when you return to H3VR2!
                val wasRunning = if (shizukuBridge.refreshStatus() == ShizukuStatus.READY) {
                    shizukuBridge.isPackageRunning(H3VR2_PACKAGE)
                } else {
                    false
                }
                if (wasRunning) {
                    _uiState.update { it.copy(busyMessage = "Closing running H3VR2 so saves stick...") }
                    shizukuBridge.forceStopPackage(H3VR2_PACKAGE)
                    delay(500L)
                    if (shizukuBridge.isPackageRunning(H3VR2_PACKAGE)) {
                        shizukuBridge.forceStopPackage(H3VR2_PACKAGE)
                        delay(400L)
                    }
                    _uiState.update { it.copy(isH3vrRunning = shizukuBridge.isPackageRunning(H3VR2_PACKAGE)) }
                }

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
                            rawByteSize = newSize,
                            isDirty = false
                        )
                    } else {
                        file
                    }
                }
                val backups = backupVault.listBackups()
                val inspected = withContext(Dispatchers.Default) {
                    H3vrSaveInspector.inspect(updatedFiles)
                }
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
        viewModelScope.launch(Dispatchers.IO) {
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

        viewModelScope.launch(Dispatchers.IO) {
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
                val inspected = withContext(Dispatchers.Default) {
                    H3vrSaveInspector.inspect(reloaded.editableFiles)
                }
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
        viewModelScope.launch(Dispatchers.IO) {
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
        viewModelScope.launch(Dispatchers.IO) {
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
        viewModelScope.launch(Dispatchers.IO) {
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
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val prettyJson = withContext(Dispatchers.Default) {
                    JsonAstCodec.serialize(file.root, pretty = true)
                }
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
    ): Boolean = autoDetectMutex.withLock {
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
            val inspected = withContext(Dispatchers.Default) {
                H3vrSaveInspector.inspect(bundle.editableFiles)
            }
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
            val profiles = withContext(Dispatchers.IO) {
                safRepository.discoverProfilesFromLocalDir(directory)
            }
            if (profiles.isEmpty()) {
                _uiState.update { it.copy(isBusy = false, busyMessage = "") }
                return false
            }
            val chosen = profiles.firstOrNull { it.id == preferredProfileId } ?: profiles.first()
            preferences.setLastProfileId(chosen.id)

            val bundle = safRepository.loadProfile(chosen)
            val inspected = withContext(Dispatchers.Default) {
                H3vrSaveInspector.inspect(bundle.editableFiles)
            }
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
            val inspected = withContext(Dispatchers.Default) {
                H3vrSaveInspector.inspect(bundle.editableFiles)
            }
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
            val inspected = withContext(Dispatchers.Default) {
                H3vrSaveInspector.inspect(bundle.editableFiles)
            }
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
            val inspected = withContext(Dispatchers.Default) {
                H3vrSaveInspector.inspect(bundle.editableFiles)
            }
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

    private fun mutateFileNodeAsync(
        fileRelativePath: String,
        reinspect: Boolean,
        transform: (JsonNode) -> JsonNode
    ) {
        viewModelScope.launch(Dispatchers.Default) {
            mutationMutex.withLock {
                val updatedFiles = _uiState.value.loadedFiles.map { file ->
                    if (file.relativePath == fileRelativePath) {
                        file.copy(root = transform(file.root), isDirty = true)
                    } else {
                        file
                    }
                }
                if (reinspect) {
                    val inspected = H3vrSaveInspector.inspect(updatedFiles)
                    _uiState.update {
                        it.copy(
                            loadedFiles = updatedFiles,
                            inspected = inspected
                        )
                    }
                } else {
                    _uiState.update { it.copy(loadedFiles = updatedFiles) }
                }
            }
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

    companion object {
        const val H3VR2_PACKAGE = "com.rustltd.h3vr2"
        const val MAX_SAFE_INT32 = 2_000_000_000L
        const val MAX_SAFE_INT32_DOUBLE = 2_000_000_000.0
        const val MAX_SAFE_TIER = 100L
    }
}

private fun InspectedProfileData.patchNumeric(targetId: String, newValue: Double): InspectedProfileData {
    fun List<DetectedNumericField>.patch() =
        if (any { it.id == targetId }) map { if (it.id == targetId) it.copy(value = newValue) else it } else this
    return copy(
        currencies = currencies.patch(),
        resources = resources.patch(),
        progression = progression.patch()
    )
}

private fun InspectedProfileData.findBoolToggle(targetId: String): DetectedUnlockField.BoolToggle? {
    val all = freeplayLevels + upgrades + purchases + gameProgress + merchants + loadouts + spawnrRecipes + otherFlags
    return all.firstOrNull { it.id == targetId } as? DetectedUnlockField.BoolToggle
}

private fun InspectedProfileData.patchBool(targetId: String, unlocked: Boolean): InspectedProfileData {
    fun List<DetectedUnlockField>.patch() =
        if (any { it.id == targetId }) {
            map { if (it.id == targetId && it is DetectedUnlockField.BoolToggle) it.copy(unlocked = unlocked) else it }
        } else {
            this
        }
    return copy(
        freeplayLevels = freeplayLevels.patch(),
        upgrades = upgrades.patch(),
        purchases = purchases.patch(),
        gameProgress = gameProgress.patch(),
        merchants = merchants.patch(),
        loadouts = loadouts.patch(),
        spawnrRecipes = spawnrRecipes.patch(),
        otherFlags = otherFlags.patch()
    )
}

private fun InspectedProfileData.patchTier(targetId: String, level: Long): InspectedProfileData {
    fun List<DetectedUnlockField>.patch() =
        if (any { it.id == targetId }) {
            map {
                if (it.id == targetId && it is DetectedUnlockField.TierLevel) {
                    it.copy(level = level, maxSuggested = maxOf(it.maxSuggested, level))
                } else {
                    it
                }
            }
        } else {
            this
        }
    return copy(
        freeplayLevels = freeplayLevels.patch(),
        upgrades = upgrades.patch(),
        purchases = purchases.patch(),
        gameProgress = gameProgress.patch(),
        merchants = merchants.patch(),
        loadouts = loadouts.patch(),
        spawnrRecipes = spawnrRecipes.patch(),
        otherFlags = otherFlags.patch()
    )
}
