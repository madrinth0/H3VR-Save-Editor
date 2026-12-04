package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddCircleOutline
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.storage.BackupSnapshot
import com.example.ui.components.ConfirmRestoreDialog
import com.example.ui.components.CreateBackupDialog
import com.example.ui.components.StatusBadgePill
import com.example.ui.components.VendosSectionHeader
import com.example.ui.components.formatByteSize
import com.example.ui.theme.SteelCyan
import com.example.ui.theme.VaultEmerald
import com.example.ui.theme.VendosAmber
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BackupsScreen(
    isConnected: Boolean,
    isSingleFileMode: Boolean,
    activeProfileTitle: String,
    activeFileCount: Int,
    backups: List<BackupSnapshot>,
    autoBackupBeforeSave: Boolean,
    onToggleAutoBackup: (Boolean) -> Unit,
    onCreateBackup: (label: String) -> Unit,
    onRestoreBackup: (BackupSnapshot) -> Unit,
    onExportBackup: (BackupSnapshot) -> Unit,
    onImportBackup: () -> Unit,
    onDeleteBackup: (BackupSnapshot) -> Unit,
    modifier: Modifier = Modifier
) {
    var showCreateDialog by remember { mutableStateOf(false) }
    var pendingRestore by remember { mutableStateOf<BackupSnapshot?>(null) }
    val dateFormat = remember { SimpleDateFormat("MMM d, yyyy • HH:mm:ss", Locale.US) }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("backups_screen_list"),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Raid Checkpoint Hero Action Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Shield,
                            contentDescription = null,
                            tint = VendosAmber,
                            modifier = Modifier.size(30.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Raid Checkpoint Vault",
                                style = MaterialTheme.typography.titleLarge
                            )
                            Text(
                                text = "Back up your profile before entering the Facility. If you die and lose your gear, restore in one tap directly on your headset.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = { showCreateDialog = true },
                            enabled = isConnected && activeFileCount > 0,
                            modifier = Modifier
                                .heightIn(min = 52.dp)
                                .testTag("snapshot_before_raid_button")
                        ) {
                            Icon(Icons.Rounded.AddCircleOutline, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.action_snapshot_now))
                        }

                        OutlinedButton(
                            onClick = onImportBackup,
                            modifier = Modifier
                                .heightIn(min = 52.dp)
                                .testTag("import_backup_zip_button")
                        ) {
                            Icon(Icons.Rounded.FileUpload, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.action_import_zip))
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Auto-Backup Before Saving Edits",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                text = "Automatically packs a safety ZIP before writing modified .json.gz files",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Switch(
                            checked = autoBackupBeforeSave,
                            onCheckedChange = onToggleAutoBackup,
                            modifier = Modifier.testTag("auto_backup_switch")
                        )
                    }
                }
            }
        }

        item {
            VendosSectionHeader(
                title = "Saved Snapshots (${backups.size})",
                subtitle = "Stored locally inside VendOS Editor private vault",
                accentColor = VaultEmerald
            )
        }

        if (backups.isEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Backup,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(36.dp)
                        )
                        Text(
                            text = "No Snapshots Yet",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = "Tap 'Snapshot Before Raid' to archive your current profile files before heading out.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            items(backups, key = { it.id }) { snapshot ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("backup_card_${snapshot.id}"),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Top
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = snapshot.label,
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                    if (snapshot.isAutomatic) {
                                        StatusBadgePill(
                                            text = "AUTO",
                                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "${snapshot.profileTitle} • ${dateFormat.format(Date(snapshot.createdAtEpochMs))}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(
                                onClick = { onDeleteBackup(snapshot) },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = stringResource(R.string.cd_delete_item),
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            StatusBadgePill(
                                text = "${snapshot.fileCount} files",
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                contentColor = SteelCyan
                            )
                            StatusBadgePill(
                                text = formatByteSize(snapshot.sizeBytes),
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (snapshot.summary.isNotBlank()) {
                                StatusBadgePill(
                                    text = snapshot.summary,
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    contentColor = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = { pendingRestore = snapshot },
                                enabled = isConnected && !isSingleFileMode,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                            ) {
                                Icon(Icons.Rounded.Restore, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(stringResource(R.string.action_restore))
                            }
                            FilledTonalButton(
                                onClick = { onExportBackup(snapshot) },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                            ) {
                                Icon(Icons.Rounded.FileDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(stringResource(R.string.action_export_zip))
                            }
                        }
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(64.dp)) }
    }

    if (showCreateDialog) {
        CreateBackupDialog(
            profileTitle = activeProfileTitle.ifBlank { "Active Profile" },
            onDismiss = { showCreateDialog = false },
            onCreate = { label ->
                showCreateDialog = false
                onCreateBackup(label)
            }
        )
    }

    pendingRestore?.let { snap ->
        ConfirmRestoreDialog(
            snapshot = snap,
            targetProfileTitle = activeProfileTitle.ifBlank { "Active Profile" },
            onDismiss = { pendingRestore = null },
            onConfirm = {
                pendingRestore = null
                onRestoreBackup(snap)
            }
        )
    }
}
