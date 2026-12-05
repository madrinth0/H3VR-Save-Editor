package com.example.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.HelpOutline
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.MilitaryTech
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material.icons.rounded.SystemUpdateAlt
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.R
import com.example.data.storage.BackupSnapshot
import com.example.data.storage.SafSaveRepository
import com.example.data.update.UpdateState
import com.example.ui.components.AppUpdateBanner
import com.example.ui.components.AppUpdateDialog
import com.example.ui.components.QuestPathGuideDialog
import com.example.ui.components.StatusBadgePill
import com.example.ui.screens.BackupsScreen
import com.example.ui.screens.ConnectScreen
import com.example.ui.screens.EconomyScreen
import com.example.ui.screens.InspectorScreen
import com.example.ui.screens.ProgressScreen
import com.example.ui.screens.UnlocksScreen
import com.example.ui.theme.VendosAmber
import com.example.ui.theme.VendosEditorTheme

private class OpenH3vrFolderContract : ActivityResultContract<Uri?, Uri?>() {
    override fun createIntent(context: Context, input: Uri?): Intent {
        return SafSaveRepository.createOpenDocumentTreeIntent(input)
    }

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? {
        return if (resultCode == Activity.RESULT_OK) intent?.data else null
    }
}

private data class NavItem(
    val tab: EditorTab,
    val labelRes: Int,
    val icon: ImageVector,
    val testTag: String
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VendosApp(
    viewModel: EditorViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.onAppResumed()
    }

    var showQuestGuide by remember { mutableStateOf(false) }
    var showUpdateDialog by remember { mutableStateOf(false) }
    var viewingVaultWithoutConnection by remember { mutableStateOf(false) }
    var pendingExportSnapshot by remember { mutableStateOf<BackupSnapshot?>(null) }
    var pendingExportJsonFile by remember { mutableStateOf<String?>(null) }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = OpenH3vrFolderContract()
    ) { uri ->
        if (uri != null) {
            viewingVaultWithoutConnection = false
            viewModel.linkFolderUri(uri)
        }
    }

    val singleFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewingVaultWithoutConnection = false
            viewModel.openSingleFileUri(uri)
        }
    }

    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importSnapshot(uri)
        }
    }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        val snap = pendingExportSnapshot
        pendingExportSnapshot = null
        if (uri != null && snap != null) {
            viewModel.exportSnapshot(snap, uri)
        }
    }

    val exportJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val filePath = pendingExportJsonFile
        pendingExportJsonFile = null
        if (uri != null && filePath != null) {
            viewModel.exportDecompressedJson(filePath, uri)
        }
    }

    val exportSchemaLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) {
            viewModel.exportSaveSchema(uri)
        }
    }

    val copySaveSchemaToClipboard: () -> Unit = {
        viewModel.buildSaveSchemaAsync { report ->
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("H3VR2 Save Schema", report))
            viewModel.showMessage("Copied Deep Save Schema (${report.length / 1024} KB) to clipboard!")
        }
    }

    val launchExportSchema: () -> Unit = {
        val slotName = state.activeProfile?.id ?: "Profile"
        exportSchemaLauncher.launch("H3VR2_${slotName}_Schema.txt")
    }

    LaunchedEffect(state.snackbarMessage) {
        state.snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    val launchFolderPicker = {
        folderPickerLauncher.launch(viewModel.safRepository.buildH3vrInitialHintUri())
    }
    val launchSingleFilePicker = {
        singleFileLauncher.launch(arrayOf("*/*"))
    }

    val navItems = remember {
        listOf(
            NavItem(EditorTab.ECONOMY, R.string.nav_economy, Icons.Rounded.AccountBalanceWallet, "nav_economy"),
            NavItem(EditorTab.PROGRESS, R.string.nav_progress, Icons.Rounded.MilitaryTech, "nav_progress"),
            NavItem(EditorTab.UNLOCKS, R.string.nav_unlocks, Icons.Rounded.Storefront, "nav_unlocks"),
            NavItem(EditorTab.INSPECTOR, R.string.nav_inspector, Icons.Rounded.Code, "nav_inspector"),
            NavItem(EditorTab.BACKUPS, R.string.nav_backups, Icons.Rounded.Backup, "nav_backups")
        )
    }

    VendosEditorTheme(darkTheme = state.darkTheme) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useRail = maxWidth >= 680.dp
            val showWorkspace = state.isConnected || viewingVaultWithoutConnection

            Scaffold(
                contentWindowInsets = WindowInsets.safeDrawing,
                snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                topBar = {
                    Column {
                        TopAppBar(
                            colors = TopAppBarDefaults.topAppBarColors(
                                containerColor = MaterialTheme.colorScheme.surface
                            ),
                            title = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Text(
                                        text = stringResource(R.string.app_name),
                                        style = MaterialTheme.typography.titleLarge,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (state.isConnected) {
                                        StatusBadgePill(
                                            text = state.linkedLabel.ifBlank { "Linked" },
                                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                            dotColor = VendosAmber
                                        )
                                    }
                                }
                            },
                            actions = {
                                if (state.isConnected) {
                                    IconButton(
                                        onClick = { viewModel.reloadActiveSource() },
                                        modifier = Modifier
                                            .size(48.dp)
                                            .testTag("reload_files_button")
                                    ) {
                                        Icon(
                                            Icons.Rounded.Refresh,
                                            contentDescription = stringResource(R.string.cd_reload_files)
                                        )
                                    }
                                    IconButton(
                                        onClick = launchFolderPicker,
                                        modifier = Modifier
                                            .size(48.dp)
                                            .testTag("change_folder_button")
                                    ) {
                                        Icon(
                                            Icons.Rounded.FolderOpen,
                                            contentDescription = stringResource(R.string.cd_change_folder)
                                        )
                                    }
                                } else if (viewingVaultWithoutConnection) {
                                    OutlinedButton(
                                        onClick = { viewingVaultWithoutConnection = false },
                                        modifier = Modifier.padding(end = 4.dp)
                                    ) {
                                        Text("Connect")
                                    }
                                }
                                val hasPendingUpdate = state.updateState is UpdateState.UpdateAvailable ||
                                    state.updateState is UpdateState.ReadyToInstall
                                IconButton(
                                    onClick = { showUpdateDialog = true },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("topbar_update_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.SystemUpdateAlt,
                                        contentDescription = stringResource(R.string.cd_check_updates),
                                        tint = if (hasPendingUpdate) VendosAmber else MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                IconButton(
                                    onClick = { showQuestGuide = true },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("topbar_guide_button")
                                ) {
                                    Icon(
                                        Icons.Rounded.HelpOutline,
                                        contentDescription = stringResource(R.string.cd_help_guide)
                                    )
                                }
                                IconButton(
                                    onClick = { viewModel.toggleDarkTheme() },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("theme_toggle_button")
                                ) {
                                    Icon(
                                        imageVector = if (state.darkTheme) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                                        contentDescription = stringResource(R.string.cd_theme_toggle)
                                    )
                                }
                            }
                        )

                        // Auto-Update Banner (when a newer GitHub Release is available/downloading/ready/installing)
                        val showUpdateBanner = !state.updateBannerDismissed &&
                            (state.updateState is UpdateState.UpdateAvailable ||
                                state.updateState is UpdateState.Downloading ||
                                state.updateState is UpdateState.ReadyToInstall ||
                                state.updateState is UpdateState.Installing)
                        AnimatedVisibility(visible = showUpdateBanner) {
                            AppUpdateBanner(
                                updateState = state.updateState,
                                onDownload = { release -> viewModel.downloadUpdate(release) },
                                onInstall = { path ->
                                    viewModel.installDownloadedUpdate(path) { intent ->
                                        context.startActivity(intent)
                                    }
                                },
                                onGrantInstallPermission = {
                                    val opened = runCatching {
                                        context.startActivity(viewModel.buildUnknownSourcesIntent())
                                    }.isSuccess || runCatching {
                                        context.startActivity(viewModel.buildAppDetailsIntent())
                                    }.isSuccess
                                    if (!opened) {
                                        viewModel.reportUpdateError(
                                            "Meta Quest does not expose 'Install unknown apps' here. Start Shizuku for 1-tap direct updates."
                                        )
                                        showUpdateDialog = true
                                    }
                                },
                                onOpenDetails = { showUpdateDialog = true },
                                onDismiss = { viewModel.dismissUpdateBanner() }
                            )
                        }

                        // Profile Slot Switcher Bar when linked to SaveData
                        if (state.isConnected && state.profiles.isNotEmpty()) {
                            Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
                                LazyRow(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    items(state.profiles, key = { it.id }) { profile ->
                                        val selected = profile.id == state.activeProfile?.id
                                        FilterChip(
                                            selected = selected,
                                            onClick = { viewModel.selectProfile(profile) },
                                            label = { Text(profile.displayTitle) },
                                            modifier = Modifier
                                                .heightIn(min = 44.dp)
                                                .testTag("profile_chip_${profile.id}")
                                        )
                                    }
                                }
                            }
                        }

                        // Sticky Unsaved Changes Bar
                        AnimatedVisibility(visible = state.hasUnsavedChanges) {
                            Surface(color = MaterialTheme.colorScheme.primaryContainer) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "${state.dirtyFileCount} modified archive(s) ready to write",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedButton(
                                            onClick = { viewModel.revertAllChanges() },
                                            modifier = Modifier
                                                .heightIn(min = 48.dp)
                                                .testTag("revert_all_button")
                                        ) {
                                            Icon(Icons.Rounded.Restore, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(stringResource(R.string.action_revert_changes))
                                        }
                                        Button(
                                            onClick = { viewModel.saveDirtyFiles() },
                                            modifier = Modifier
                                                .heightIn(min = 48.dp)
                                                .testTag("save_to_headset_button")
                                        ) {
                                            Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(stringResource(R.string.action_save_changes))
                                        }
                                    }
                                }
                            }
                        }

                        // H3VR2 Running Guard Banner (prevents in-memory game from overwriting disk saves!)
                        AnimatedVisibility(visible = state.isConnected && state.isH3vrRunning) {
                            Surface(color = MaterialTheme.colorScheme.tertiaryContainer) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        modifier = Modifier.weight(1f),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Warning,
                                            contentDescription = null,
                                            tint = VendosAmber,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Text(
                                            text = "H3VR2 is running in the background — close it before saving so it doesn't overwrite your edits.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onTertiaryContainer
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Button(
                                        onClick = { viewModel.forceStopH3vr() },
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("force_stop_h3vr_button")
                                    ) {
                                        Text("Close H3VR2")
                                    }
                                }
                            }
                        }

                        // Inline Error Banner
                        AnimatedVisibility(visible = state.isConnected && !state.errorMessage.isNullOrBlank()) {
                            Surface(color = MaterialTheme.colorScheme.errorContainer) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = state.errorMessage.orEmpty(),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                        modifier = Modifier.weight(1f)
                                    )
                                    OutlinedButton(onClick = { viewModel.clearError() }) {
                                        Text("Dismiss")
                                    }
                                }
                            }
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                },
                bottomBar = {
                    if (showWorkspace && !useRail) {
                        NavigationBar {
                            navItems.forEach { item ->
                                NavigationBarItem(
                                    selected = state.activeTab == item.tab,
                                    onClick = { viewModel.selectTab(item.tab) },
                                    icon = { Icon(item.icon, contentDescription = null) },
                                    label = { Text(stringResource(item.labelRes)) },
                                    modifier = Modifier.testTag(item.testTag)
                                )
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (!showWorkspace) {
                        ConnectScreen(
                            backupCount = state.backups.size,
                            shizukuStatus = state.shizukuStatus,
                            hasAllFilesAccess = state.hasAllFilesAccess,
                            autoDetectStatus = state.autoDetectStatus,
                            errorMessage = state.errorMessage,
                            onConnectShizuku = { viewModel.requestShizukuOrLoad() },
                            onRequestAllFilesAccess = {
                                if (state.hasAllFilesAccess) {
                                    viewModel.autoDetectSaves()
                                } else {
                                    runCatching {
                                        context.startActivity(viewModel.safRepository.buildAllFilesAccessIntent())
                                    }
                                }
                            },
                            onAutoDetect = { viewModel.autoDetectSaves() },
                            onSelectFolder = launchFolderPicker,
                            onOpenSingleFile = launchSingleFilePicker,
                            onShowGuide = { showQuestGuide = true },
                            onOpenBackupsOnly = {
                                viewingVaultWithoutConnection = true
                                viewModel.selectTab(EditorTab.BACKUPS)
                            }
                        )
                    } else {
                        Row(modifier = Modifier.fillMaxSize()) {
                            if (useRail) {
                                NavigationRail(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                                ) {
                                    Spacer(modifier = Modifier.padding(top = 8.dp))
                                    navItems.forEach { item ->
                                        NavigationRailItem(
                                            selected = state.activeTab == item.tab,
                                            onClick = { viewModel.selectTab(item.tab) },
                                            icon = { Icon(item.icon, contentDescription = null) },
                                            label = { Text(stringResource(item.labelRes)) },
                                            modifier = Modifier.testTag(item.testTag)
                                        )
                                    }
                                }
                                VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            }

                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                            ) {
                                when (state.activeTab) {
                                    EditorTab.ECONOMY -> EconomyScreen(
                                        inspected = state.inspected,
                                        fileCount = state.loadedFiles.size,
                                        onUpdateNumeric = { file, path, value, isInt ->
                                            viewModel.updateNumericField(file, path, value, isInt)
                                        },
                                        onMaxCategory = { cat -> viewModel.maxAllInCategory(cat) },
                                        onOpenInspector = { viewModel.selectTab(EditorTab.INSPECTOR) }
                                    )

                                    EditorTab.PROGRESS -> ProgressScreen(
                                        inspected = state.inspected,
                                        fileCount = state.loadedFiles.size,
                                        lastUnlockSummary = state.lastUnlockSummary,
                                        onToggleBool = { file, path, unlocked ->
                                            viewModel.toggleBoolField(file, path, unlocked)
                                        },
                                        onUpdateTier = { file, path, lvl ->
                                            viewModel.updateTierField(file, path, lvl)
                                        },
                                        onAddStringEntries = { file, path, raw ->
                                            viewModel.addMultipleStringListEntries(file, path, raw)
                                        },
                                        onRemoveStringEntry = { file, path, entry ->
                                            viewModel.removeStringListEntry(file, path, entry)
                                        },
                                        onUnlockCategory = { cat -> viewModel.unlockAllInCategory(cat) },
                                        onUnlockEverything = { viewModel.unlockEverythingInProfile() },
                                        onUnlockFashionMeatAndAllies = { viewModel.unlockAllHubAlliesAndFashionMeat() },
                                        onUnlockAllFreeplayLevels = { viewModel.unlockAllFreeplayLevels() },
                                        onMaxAllUpgradr = { viewModel.maxAllUpgradrUpgrades() },
                                        onRepairVrTurning = { turnMode, resetComfort ->
                                            viewModel.repairVrTurning(turnMode, resetComfort)
                                        },
                                        onSanitizeCorruptedSaves = { viewModel.sanitizeCorruptedSaveValues() },
                                        onCopySaveSchema = copySaveSchemaToClipboard,
                                        onExportSaveSchema = launchExportSchema,
                                        onOpenInspector = { viewModel.selectTab(EditorTab.INSPECTOR) }
                                    )

                                    EditorTab.UNLOCKS -> UnlocksScreen(
                                        inspected = state.inspected,
                                        fileCount = state.loadedFiles.size,
                                        onToggleBool = { file, path, unlocked ->
                                            viewModel.toggleBoolField(file, path, unlocked)
                                        },
                                        onUpdateTier = { file, path, lvl ->
                                            viewModel.updateTierField(file, path, lvl)
                                        },
                                        onAddStringEntry = { file, path, entry ->
                                            viewModel.addStringListEntry(file, path, entry)
                                        },
                                        onRemoveStringEntry = { file, path, entry ->
                                            viewModel.removeStringListEntry(file, path, entry)
                                        },
                                        onUnlockAll = { cat -> viewModel.unlockAllInCategory(cat) },
                                        onUnlockFashionMeatAndAllies = { viewModel.unlockAllHubAlliesAndFashionMeat() },
                                        onOpenInspector = { viewModel.selectTab(EditorTab.INSPECTOR) }
                                    )

                                    EditorTab.INSPECTOR -> InspectorScreen(
                                        files = state.loadedFiles,
                                        parseWarnings = state.parseWarnings,
                                        selectedFilePath = state.selectedInspectorFilePath,
                                        onSelectFile = { viewModel.selectInspectorFile(it) },
                                        onUpdateNode = { file, path, node ->
                                            viewModel.updateJsonNode(file, path, node)
                                        },
                                        onApplyRawJson = { file, raw, onResult ->
                                            viewModel.applyRawJsonAsync(file, raw, onResult)
                                        },
                                        onRevertFile = { file -> viewModel.revertFile(file) },
                                        onExportJson = { file ->
                                            pendingExportJsonFile = file
                                            val suggested = file.substringAfterLast('/').removeSuffix(".gz")
                                            exportJsonLauncher.launch(
                                                if (suggested.endsWith(".json")) suggested else "$suggested.json"
                                            )
                                        },
                                        onCopySaveSchema = copySaveSchemaToClipboard,
                                        onExportSaveSchema = launchExportSchema
                                    )

                                    EditorTab.BACKUPS -> BackupsScreen(
                                        isConnected = state.isConnected,
                                        isSingleFileMode = state.isSingleFileMode,
                                        activeProfileTitle = state.activeProfile?.displayTitle.orEmpty(),
                                        activeFileCount = state.allEntries.size,
                                        backups = state.backups,
                                        autoBackupBeforeSave = state.autoBackupBeforeSave,
                                        onToggleAutoBackup = { viewModel.setAutoBackupBeforeSave(it) },
                                        onCreateBackup = { label -> viewModel.createBackupSnapshot(label) },
                                        onRestoreBackup = { snap -> viewModel.restoreSnapshot(snap) },
                                        onExportBackup = { snap ->
                                            pendingExportSnapshot = snap
                                            exportBackupLauncher.launch("${snap.id}.zip")
                                        },
                                        onImportBackup = {
                                            importBackupLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
                                        },
                                        onDeleteBackup = { snap -> viewModel.deleteSnapshot(snap) }
                                    )
                                }
                            }
                        }
                    }

                    // Busy Overlay
                    if (state.isBusy) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = 0.55f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                tonalElevation = 6.dp
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                                ) {
                                    CircularProgressIndicator(modifier = Modifier.size(28.dp))
                                    Text(
                                        text = state.busyMessage.ifBlank { "Working..." },
                                        style = MaterialTheme.typography.titleSmall
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (showQuestGuide) {
                QuestPathGuideDialog(
                    onDismiss = { showQuestGuide = false },
                    onSelectFolder = launchFolderPicker,
                    onOpenSingleFile = launchSingleFilePicker
                )
            }

            if (showUpdateDialog) {
                AppUpdateDialog(
                    currentVersionName = state.currentVersionName,
                    currentVersionCode = state.currentVersionCode,
                    repoSlug = state.updateRepoSlug,
                    autoCheckUpdates = state.autoCheckUpdates,
                    updateState = state.updateState,
                    onRepoSlugChange = { viewModel.setUpdateRepoSlug(it) },
                    onToggleAutoCheck = { viewModel.setAutoCheckUpdates(it) },
                    onCheckNow = { typedRepo -> viewModel.checkForUpdates(silent = false, repoOverride = typedRepo) },
                    onDownload = { release -> viewModel.downloadUpdate(release) },
                    onInstall = { path ->
                        viewModel.installDownloadedUpdate(path) { intent ->
                            context.startActivity(intent)
                        }
                    },
                    onGrantInstallPermission = {
                        val opened = runCatching {
                            context.startActivity(viewModel.buildUnknownSourcesIntent())
                        }.isSuccess || runCatching {
                            context.startActivity(viewModel.buildAppDetailsIntent())
                        }.isSuccess
                        if (!opened) {
                            viewModel.reportUpdateError(
                                "Meta Quest does not expose 'Install unknown apps' here. Start Shizuku for 1-tap direct updates."
                            )
                        }
                    },
                    onDismiss = { showUpdateDialog = false }
                )
            }
        }
    }
}
