package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.HelpOutline
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.SdStorage
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.shizuku.ShizukuStatus
import com.example.ui.components.StatusBadgePill
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.SteelCyan
import com.example.ui.theme.VaultEmerald
import com.example.ui.theme.VendosAmber

@Composable
fun ConnectScreen(
    backupCount: Int,
    shizukuStatus: ShizukuStatus,
    hasAllFilesAccess: Boolean,
    autoDetectStatus: String?,
    errorMessage: String?,
    onConnectShizuku: () -> Unit,
    onRequestAllFilesAccess: () -> Unit,
    onAutoDetect: () -> Unit,
    onSelectFolder: () -> Unit,
    onOpenSingleFile: () -> Unit,
    onShowGuide: () -> Unit,
    onOpenBackupsOnly: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shizukuButtonText = when (shizukuStatus) {
        ShizukuStatus.READY -> "Auto-Load via Shizuku"
        ShizukuStatus.PERMISSION_REQUIRED -> "Authorize Shizuku & Load"
        ShizukuStatus.NOT_RUNNING -> "Connect Shizuku (Start Service)"
        ShizukuStatus.NOT_INSTALLED -> "Connect via Shizuku"
    }

    val shizukuBadgeText = when (shizukuStatus) {
        ShizukuStatus.READY -> "SHIZUKU READY"
        ShizukuStatus.PERMISSION_REQUIRED -> "SHIZUKU DETECTED"
        ShizukuStatus.NOT_RUNNING -> "SHIZUKU STOPPED"
        ShizukuStatus.NOT_INSTALLED -> "SHIZUKU NOT INSTALLED"
    }

    val shizukuBadgeColor = when (shizukuStatus) {
        ShizukuStatus.READY -> VaultEmerald
        ShizukuStatus.PERMISSION_REQUIRED -> VendosAmber
        else -> SteelCyan
    }

    BoxWithConstraints(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        val isWide = maxWidth >= 680.dp
        Column(
            modifier = Modifier
                .widthIn(max = 920.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            // Hero VendOS Terminal Banner
            Card(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(if (isWide) 235.dp else 200.dp)
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.img_vendos_banner_1796414526775),
                        contentDescription = stringResource(R.string.cd_banner_art),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.horizontalGradient(
                                    colors = listOf(
                                        Color(0xF00E1217),
                                        Color(0xCC0E1217),
                                        Color(0x4D0E1217)
                                    )
                                )
                            )
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(22.dp),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            StatusBadgePill(
                                text = shizukuBadgeText,
                                containerColor = Color(0xCC161C24),
                                contentColor = shizukuBadgeColor,
                                dotColor = shizukuBadgeColor
                            )
                            StatusBadgePill(
                                text = if (hasAllFilesAccess) "STORAGE GRANTED" else "ALL FILES OFF",
                                containerColor = Color(0xCC102830),
                                contentColor = if (hasAllFilesAccess) VaultEmerald else SteelCyan
                            )
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.displaySmall,
                                color = Color(0xFFECEFF4)
                            )
                            Text(
                                text = "Automatically finds and edits H3VR2 saves directly inside Android/data via Shizuku or Storage Permission — no Android Files app or PC ADB needed.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color(0xFFCBD5E1),
                                modifier = Modifier.widthIn(max = 580.dp)
                            )
                        }
                    }
                }
            }

            if (!errorMessage.isNullOrBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }

            // Direct Auto-Access Card (Shizuku + All Files Access)
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Direct Android/data Access",
                                style = MaterialTheme.typography.titleLarge
                            )
                            Text(
                                text = "Bypass the Android Files app restriction completely. Grant Shizuku (recommended for Quest Android 12–14) or All Files Access to auto-detect Profile0–Profile2 immediately.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        TextButton(
                            onClick = onShowGuide,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("quest_guide_button")
                        ) {
                            Icon(Icons.Rounded.HelpOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.action_quest_guide))
                        }
                    }

                    if (!autoDetectStatus.isNullOrBlank()) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Radar,
                                    contentDescription = null,
                                    tint = VendosAmber,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = autoDetectStatus,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }

                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "AUTO-DETECTED H3VR2 SAVE DIRECTORY",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "/storage/emulated/0/${stringResource(R.string.quest_save_path)}",
                                style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFamily),
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }

                    if (isWide) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Button(
                                onClick = onConnectShizuku,
                                modifier = Modifier
                                    .weight(1.2f)
                                    .heightIn(min = 56.dp)
                                    .testTag("connect_shizuku_button")
                            ) {
                                Icon(Icons.Rounded.AdminPanelSettings, contentDescription = null)
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(shizukuButtonText)
                            }
                            FilledTonalButton(
                                onClick = onRequestAllFilesAccess,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 56.dp)
                                    .testTag("grant_storage_permission_button")
                            ) {
                                Icon(Icons.Rounded.SdStorage, contentDescription = null)
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(if (hasAllFilesAccess) "Storage Granted • Scan" else "Grant Storage Access")
                            }
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = onConnectShizuku,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 54.dp)
                                    .testTag("connect_shizuku_button")
                            ) {
                                Icon(Icons.Rounded.AdminPanelSettings, contentDescription = null)
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(shizukuButtonText)
                            }
                            FilledTonalButton(
                                onClick = onRequestAllFilesAccess,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 52.dp)
                                    .testTag("grant_storage_permission_button")
                            ) {
                                Icon(Icons.Rounded.SdStorage, contentDescription = null)
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(if (hasAllFilesAccess) "All Files Granted • Scan Now" else "Grant All Files Storage Permission")
                            }
                        }
                    }

                    // Secondary manual options row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = onAutoDetect,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("auto_detect_saves_button")
                        ) {
                            Icon(Icons.Rounded.Radar, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Re-Scan")
                        }
                        OutlinedButton(
                            onClick = onSelectFolder,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("link_savedata_folder_button")
                        ) {
                            Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Pick Folder")
                        }
                        OutlinedButton(
                            onClick = onOpenSingleFile,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("open_single_file_button")
                        ) {
                            Icon(Icons.Rounded.Description, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Single File")
                        }
                    }

                    if (backupCount > 0) {
                        OutlinedButton(
                            onClick = onOpenBackupsOnly,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("view_local_vault_button")
                        ) {
                            Icon(Icons.Rounded.Backup, contentDescription = null, tint = VaultEmerald)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Browse $backupCount Local Backup Snapshot(s)")
                        }
                    }
                }
            }

            // Feature Overview Grid
            val features = listOf(
                Triple(
                    Icons.Rounded.AccountBalanceWallet,
                    "Economy & VendOS",
                    "Edit ATM cash, Meat, Metal, Mustard, and progression XP with instant boost chips."
                ),
                Triple(
                    Icons.Rounded.Storefront,
                    "HUB, Loadouts & SpawnR",
                    "Toggle HUB merchants, unlock loadout kits, and manage SpawnR recipe lists."
                ),
                Triple(
                    Icons.Rounded.Code,
                    "Lossless .json.gz Inspector",
                    "Auto-decompresses and re-gzips every file in Profile0–Profile2 while preserving unknown fields."
                ),
                Triple(
                    Icons.Rounded.Backup,
                    "1-Tap Raid Backup Vault",
                    "Snapshot your profile before Facility runs and restore lost gear right on your headset."
                )
            )

            if (isWide) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    features.chunked(2).forEach { rowItems ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            rowItems.forEach { (icon, title, desc) ->
                                FeatureCapabilityCard(
                                    icon = icon,
                                    title = title,
                                    description = desc,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    features.forEach { (icon, title, desc) ->
                        FeatureCapabilityCard(
                            icon = icon,
                            title = title,
                            description = desc,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun FeatureCapabilityCard(
    icon: ImageVector,
    title: String,
    description: String,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .padding(10.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(20.dp)
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
