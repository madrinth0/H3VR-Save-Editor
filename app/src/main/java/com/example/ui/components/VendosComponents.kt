package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.codec.DetectedNumericField
import com.example.data.storage.BackupSnapshot
import com.example.ui.theme.BioCrimson
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.SteelCyan
import com.example.ui.theme.VaultEmerald
import com.example.ui.theme.VendosAmber
import java.text.NumberFormat
import java.util.Locale

@Composable
fun VendosSectionHeader(
    title: String,
    subtitle: String,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f)
        ) {
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .height(28.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(accentColor)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (actionLabel != null && onActionClick != null) {
            Spacer(modifier = Modifier.width(12.dp))
            FilledTonalButton(
                onClick = onActionClick,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(actionLabel)
            }
        }
    }
}

@Composable
fun StatusBadgePill(
    text: String,
    containerColor: Color,
    contentColor: Color,
    dotColor: Color? = null,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        color = containerColor,
        shape = RoundedCornerShape(999.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (dotColor != null) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NumericFieldCard(
    field: DetectedNumericField,
    icon: ImageVector,
    accentColor: Color,
    onValueChange: (Double) -> Unit,
    modifier: Modifier = Modifier
) {
    val formattedCurrent = remember(field.value, field.isIntegral) {
        if (field.isIntegral) {
            NumberFormat.getIntegerInstance(Locale.US).format(field.value.toLong())
        } else {
            String.format(Locale.US, "%.2f", field.value)
        }
    }
    var draftText by remember(field.id) {
        mutableStateOf(
            if (field.isIntegral) field.value.toLong().toString() else field.value.toString()
        )
    }

    LaunchedEffect(field.value) {
        val parsed = draftText.toDoubleOrNull()
        if (parsed == null || parsed != field.value) {
            draftText = if (field.isIntegral) field.value.toLong().toString() else field.value.toString()
        }
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("numeric_card_${field.label.lowercase(Locale.US).replace(' ', '_')}"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        color = accentColor.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = accentColor,
                            modifier = Modifier
                                .padding(10.dp)
                                .size(22.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = field.label,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = field.subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = formattedCurrent,
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold
                    ),
                    color = accentColor
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            OutlinedTextField(
                value = draftText,
                onValueChange = { raw ->
                    draftText = raw
                    raw.toDoubleOrNull()?.let { parsed ->
                        onValueChange(parsed)
                    }
                },
                singleLine = true,
                label = { Text("Exact value") },
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (field.isIntegral) KeyboardType.Number else KeyboardType.Decimal
                ),
                textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = JetBrainsMonoFamily),
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(10.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(100L, 1_000L, 10_000L, 100_000L).forEach { delta ->
                    AssistChip(
                        onClick = { onValueChange((field.value + delta).coerceAtLeast(0.0)) },
                        label = {
                            Text(
                                text = "+${formatCompactDelta(delta)}",
                                style = MaterialTheme.typography.labelMedium
                            )
                        },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }
                AssistChip(
                    onClick = { onValueChange(999_999.0) },
                    label = {
                        Text(
                            text = "Max 999K",
                            style = MaterialTheme.typography.labelMedium,
                            color = accentColor
                        )
                    },
                    modifier = Modifier.heightIn(min = 48.dp)
                )
                AssistChip(
                    onClick = { onValueChange(0.0) },
                    label = {
                        Text(
                            text = "Zero",
                            style = MaterialTheme.typography.labelMedium
                        )
                    },
                    modifier = Modifier.heightIn(min = 48.dp)
                )
            }
        }
    }
}

fun resourceAccentColor(hint: String): Color {
    val lower = hint.lowercase(Locale.US)
    return when {
        lower.contains("meat") || lower.contains("bio") -> BioCrimson
        lower.contains("mustard") || lower.contains("money") || lower.contains("cash") || lower.contains("atm") || lower.contains("gold") || lower.contains("squoin") -> VendosAmber
        lower.contains("metal") || lower.contains("steel") || lower.contains("electronic") || lower.contains("scrap") -> SteelCyan
        else -> VaultEmerald
    }
}

fun formatCompactDelta(delta: Long): String = when {
    delta >= 1_000_000L -> "${delta / 1_000_000L}M"
    delta >= 1_000L -> "${delta / 1_000L}K"
    else -> delta.toString()
}

fun formatByteSize(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    else -> "$bytes B"
}

@Composable
fun QuestPathGuideDialog(
    onDismiss: () -> Unit,
    onSelectFolder: () -> Unit,
    onOpenSingleFile: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.Info, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text("Meta Quest Save Path Guide") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "H3VR2 stores compressed .json.gz saves directly on your headset at:",
                    style = MaterialTheme.typography.bodyMedium
                )
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(
                        text = stringResource(R.string.quest_save_path),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(12.dp)
                    )
                }
                Text(
                    text = "• Profile0 = Save Slot 1\n• Profile1 = Save Slot 2\n• Profile2 = Save Slot 3\n• Inside each profile, footlong.base/ contains Economy.json.gz and progression archives.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "1. Best for Quest (Android 12–14): Start Shizuku on your headset (via Wireless Debugging) and tap 'Authorize Shizuku & Load'. VendOS Editor immediately reads and writes Android/data directly with zero Files app needed.\n2. Storage Permission: Tap 'Grant All Files Storage Permission' to let VendOS Editor scan headset storage directly.\n3. Always close H3VR2 before saving edits or restoring a snapshot.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onDismiss()
                    onSelectFolder()
                }
            ) {
                Text(stringResource(R.string.action_select_folder))
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    onClick = {
                        onDismiss()
                        onOpenSingleFile()
                    }
                ) {
                    Text("Single File")
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.action_close))
                }
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CreateBackupDialog(
    profileTitle: String,
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit
) {
    var label by remember { mutableStateOf("Pre-Raid Checkpoint") }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.Backup, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text("Snapshot $profileTitle") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "Packs every file in this profile into a local ZIP archive so you can roll back immediately if you lose your gear.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Checkpoint label") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf("Pre-Raid Gear", "Fresh Hub", "Post-Edit Safe").forEach { preset ->
                        AssistChip(
                            onClick = { label = preset },
                            label = { Text(preset) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onCreate(label) },
                modifier = Modifier.testTag("confirm_create_backup_button")
            ) {
                Text("Create Snapshot")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

@Composable
fun ConfirmRestoreDialog(
    snapshot: BackupSnapshot,
    targetProfileTitle: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
        title = { Text("Restore Snapshot?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "This will overwrite ${snapshot.fileCount} file(s) in $targetProfileTitle with '${snapshot.label}'.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    text = "An automatic safety backup of your current profile will be taken first. Make sure H3VR2 is closed before restoring.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
            ) {
                Text("Restore Now")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

@Composable
fun AddStringEntryDialog(
    title: String,
    placeholder: String,
    onDismiss: () -> Unit,
    onAdd: (String) -> Unit
) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text(placeholder) },
                singleLine = false,
                minLines = 2,
                maxLines = 5,
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFamily),
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(
                onClick = {
                    if (text.isNotBlank()) {
                        onAdd(text.trim())
                        onDismiss()
                    }
                },
                enabled = text.isNotBlank()
            ) {
                Text(stringResource(R.string.action_add_entry))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}
