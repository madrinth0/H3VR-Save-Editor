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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material.icons.rounded.Upgrade
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.example.data.codec.DetectedUnlockField
import com.example.data.codec.InspectedProfileData
import com.example.data.codec.JsonPath
import com.example.data.codec.UnlockCategory
import com.example.ui.components.AddStringEntryDialog
import com.example.ui.components.VendosSectionHeader
import com.example.ui.theme.BioCrimson
import com.example.ui.theme.SteelCyan
import com.example.ui.theme.VaultEmerald
import com.example.ui.theme.VendosAmber
import java.util.Locale

private enum class ProgressFilter {
    ALL, FREEPLAY, UPGRADES, PURCHASES, STORY, OTHER
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProgressScreen(
    inspected: InspectedProfileData,
    fileCount: Int,
    lastUnlockSummary: String?,
    onToggleBool: (fileRelativePath: String, jsonPath: JsonPath, unlocked: Boolean) -> Unit,
    onUpdateTier: (fileRelativePath: String, jsonPath: JsonPath, newLevel: Long) -> Unit,
    onAddStringEntries: (fileRelativePath: String, jsonPath: JsonPath, rawInput: String) -> Unit,
    onRemoveStringEntry: (fileRelativePath: String, jsonPath: JsonPath, entryToRemove: String) -> Unit,
    onUnlockCategory: (UnlockCategory) -> Unit,
    onUnlockEverything: () -> Unit,
    onUnlockFashionMeatAndAllies: () -> Unit,
    onUnlockAllFreeplayLevels: () -> Unit,
    onMaxAllUpgradr: () -> Unit,
    onRepairVrTurning: (targetTurnMode: Long, resetComfortToggles: Boolean) -> Unit,
    onSanitizeCorruptedSaves: () -> Unit,
    onCopySaveSchema: () -> Unit,
    onExportSaveSchema: () -> Unit,
    onOpenInspector: () -> Unit,
    modifier: Modifier = Modifier
) {
    var searchQuery by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(ProgressFilter.ALL) }
    var addDialogTarget by remember { mutableStateOf<DetectedUnlockField.StringList?>(null) }
    var showMasterUnlockConfirm by remember { mutableStateOf(false) }

    val queryLower = searchQuery.trim().lowercase(Locale.US)

    fun matches(item: DetectedUnlockField): Boolean {
        if (queryLower.isEmpty()) return true
        if (item.label.lowercase(Locale.US).contains(queryLower)) return true
        if (item.subtitle.lowercase(Locale.US).contains(queryLower)) return true
        if (item is DetectedUnlockField.StringList) {
            return item.entries.any { it.lowercase(Locale.US).contains(queryLower) }
        }
        return false
    }

    val freeplay = remember(inspected.freeplayLevels, queryLower) { inspected.freeplayLevels.filter(::matches) }
    val upgrades = remember(inspected.upgrades, queryLower) { inspected.upgrades.filter(::matches) }
    val purchases = remember(inspected.purchases, queryLower) { inspected.purchases.filter(::matches) }
    val story = remember(inspected.gameProgress, queryLower) { inspected.gameProgress.filter(::matches) }
    val other = remember(inspected.otherFlags, queryLower) { inspected.otherFlags.filter(::matches) }

    val totalDetected = inspected.totalProgressFields

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("progress_screen_list"),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // VR Locomotion & Turning Repair Banner (catches invalid turnMode, teleportMode=5, smoothMoveMode=5, comfort toggles)
        inspected.turningIssue?.let { issue ->
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.6f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Build,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Text(
                                text = "Corrupted VR Locomotion / Turning Detected",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                        Text(
                            text = "Found invalid settings in ${issue.fileRelativePath} (${issue.summaryItems}). Settings.json.gz is now strictly protected from Unlock All. Tap below to restore valid VR movement & turning:",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { onRepairVrTurning(1L, true) },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("repair_snap_turn_button")
                            ) {
                                Text("Repair (Snap Turn)")
                            }
                            OutlinedButton(
                                onClick = { onRepairVrTurning(2L, true) },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("repair_smooth_turn_button")
                            ) {
                                Text("Repair (Smooth Turn)")
                            }
                        }
                    }
                }
            }
        }

        // Corrupted Save Values Cleanup Card (fixes 999999 flags/workorders, bogus Bunker_2_* keys, MaxReachedHammerPos: 10.0)
        if (inspected.corruptedValueCount > 0) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
                    border = BorderStroke(1.dp, VendosAmber.copy(alpha = 0.6f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "${inspected.corruptedValueCount} Corrupted / Risky Save Value(s) Found",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                            Text(
                                text = "Fixes H3VR2 'STATS TEXT' profile load errors: strips invalid/speculative extref flags, clamps Int32 overflows (>2B) in Economy & XP, resets 999999 work-order targets, and repairs firearm hammer states.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Button(
                            onClick = onSanitizeCorruptedSaves,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("sanitize_corrupted_saves_button")
                        ) {
                            Text("Clean Now")
                        }
                    }
                }
            }
        }

        // Master One-Tap Power Card + H3VR2 Quick Catalog Presets
        if (fileCount > 0) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Master Progression Unlocker",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = "Unlocks all 6 Facility Freeplay levels, maxes UPGRADR tiers (10/10 & 5/5), injects Fashion Meat & HUB Allies, and marks progression complete. VR Turning & CONFIGUR settings are strictly protected.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Button(
                                onClick = { showMasterUnlockConfirm = true },
                                modifier = Modifier
                                    .heightIn(min = 50.dp)
                                    .testTag("unlock_everything_button")
                            ) {
                                Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Unlock All")
                            }
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilledTonalButton(
                                onClick = onUnlockFashionMeatAndAllies,
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("preset_unlock_fashion_meat_button")
                            ) {
                                Icon(Icons.Rounded.Storefront, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Fashion Meat & Allies (5/5)")
                            }
                            FilledTonalButton(
                                onClick = onUnlockAllFreeplayLevels,
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("preset_unlock_freeplay_button")
                            ) {
                                Icon(Icons.Rounded.Map, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("All 6 Facility Levels")
                            }
                            FilledTonalButton(
                                onClick = onMaxAllUpgradr,
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("preset_max_upgradr_button")
                            ) {
                                Icon(Icons.Rounded.Upgrade, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Max UPGRADR (55/55)")
                            }
                        }

                        if (!lastUnlockSummary.isNullOrBlank()) {
                            Text(
                                text = lastUnlockSummary,
                                style = MaterialTheme.typography.bodySmall,
                                color = VendosAmber
                            )
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = onCopySaveSchema,
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("copy_save_schema_button")
                            ) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Copy Save Schema")
                            }
                            OutlinedButton(
                                onClick = onExportSaveSchema,
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("export_save_schema_button")
                            ) {
                                Icon(Icons.Rounded.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Export Schema .txt")
                            }
                        }

                        if (inspected.totalProtectedFileCount > 0) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Shield,
                                    contentDescription = null,
                                    tint = VaultEmerald,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "${inspected.totalProtectedFileCount} VR settings & runtime/stats file(s) protected from auto-edit",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = VaultEmerald
                                )
                            }
                        }
                    }
                }
            }
        }

        if (totalDetected == 0) {
            item {
                EmptyDetectionCard(
                    fileCount = fileCount,
                    message = if (fileCount == 0) {
                        "No save files found in this profile."
                    } else {
                        "No Freeplay levels, Upgrades, Purchases, or Story Progress flags were detected across your $fileCount loaded file(s). Open the Inspector tab to inspect every raw key."
                    },
                    onOpenInspector = onOpenInspector
                )
            }
        } else {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        singleLine = true,
                        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(onClick = { searchQuery = "" }) {
                                    Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.cd_clear_search))
                                }
                            }
                        },
                        placeholder = { Text("Search freeplay levels, upgrades, purchases, progress...") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("progress_search_input")
                    )

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilterChip(
                            selected = filter == ProgressFilter.ALL,
                            onClick = { filter = ProgressFilter.ALL },
                            label = { Text("All ($totalDetected)") },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                        FilterChip(
                            selected = filter == ProgressFilter.FREEPLAY,
                            onClick = { filter = ProgressFilter.FREEPLAY },
                            label = { Text("Freeplay (${inspected.freeplayLevels.size})") },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                        FilterChip(
                            selected = filter == ProgressFilter.UPGRADES,
                            onClick = { filter = ProgressFilter.UPGRADES },
                            label = { Text("Upgrades (${inspected.upgrades.size})") },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                        FilterChip(
                            selected = filter == ProgressFilter.PURCHASES,
                            onClick = { filter = ProgressFilter.PURCHASES },
                            label = { Text("Purchases (${inspected.purchases.size})") },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                        FilterChip(
                            selected = filter == ProgressFilter.STORY,
                            onClick = { filter = ProgressFilter.STORY },
                            label = { Text("Game Progress (${inspected.gameProgress.size})") },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                        if (inspected.otherFlags.isNotEmpty()) {
                            FilterChip(
                                selected = filter == ProgressFilter.OTHER,
                                onClick = { filter = ProgressFilter.OTHER },
                                label = { Text("Other Flags (${inspected.otherFlags.size})") },
                                modifier = Modifier.heightIn(min = 48.dp)
                            )
                        }
                    }
                }
            }

            if ((filter == ProgressFilter.ALL || filter == ProgressFilter.FREEPLAY) && freeplay.isNotEmpty()) {
                item {
                    VendosSectionHeader(
                        title = "Freeplay Levels & Scenes",
                        subtitle = "Maps, ranges, arenas, modes & sector unlocks (${freeplay.size})",
                        accentColor = VendosAmber,
                        actionLabel = stringResource(R.string.action_unlock_all),
                        onActionClick = { onUnlockCategory(UnlockCategory.FREEPLAY_LEVEL) }
                    )
                }
                items(freeplay.size, key = { freeplay[it].id }) { idx ->
                    UnlockFieldCard(
                        item = freeplay[idx],
                        queryLower = queryLower,
                        onToggleBool = onToggleBool,
                        onUpdateTier = onUpdateTier,
                        onRequestAddEntry = { addDialogTarget = it },
                        onRemoveEntry = onRemoveStringEntry
                    )
                }
            }

            if ((filter == ProgressFilter.ALL || filter == ProgressFilter.UPGRADES) && upgrades.isNotEmpty()) {
                item {
                    VendosSectionHeader(
                        title = "Facility & Recycler Upgrades",
                        subtitle = "Efficiency, storage expansions, rigs & station tiers (${upgrades.size})",
                        accentColor = SteelCyan,
                        actionLabel = "Max All",
                        onActionClick = { onUnlockCategory(UnlockCategory.UPGRADE) }
                    )
                }
                items(upgrades.size, key = { upgrades[it].id }) { idx ->
                    UnlockFieldCard(
                        item = upgrades[idx],
                        queryLower = queryLower,
                        onToggleBool = onToggleBool,
                        onUpdateTier = onUpdateTier,
                        onRequestAddEntry = { addDialogTarget = it },
                        onRemoveEntry = onRemoveStringEntry
                    )
                }
            }

            if ((filter == ProgressFilter.ALL || filter == ProgressFilter.PURCHASES) && purchases.isNotEmpty()) {
                item {
                    VendosSectionHeader(
                        title = "Purchases & Owned Gear",
                        subtitle = "Store items, weapons, attachments, keycards & cosmetics (${purchases.size})",
                        accentColor = VaultEmerald,
                        actionLabel = stringResource(R.string.action_unlock_all),
                        onActionClick = { onUnlockCategory(UnlockCategory.PURCHASE) }
                    )
                }
                items(purchases.size, key = { purchases[it].id }) { idx ->
                    UnlockFieldCard(
                        item = purchases[idx],
                        queryLower = queryLower,
                        onToggleBool = onToggleBool,
                        onUpdateTier = onUpdateTier,
                        onRequestAddEntry = { addDialogTarget = it },
                        onRemoveEntry = onRemoveStringEntry
                    )
                }
            }

            if ((filter == ProgressFilter.ALL || filter == ProgressFilter.STORY) && story.isNotEmpty()) {
                item {
                    VendosSectionHeader(
                        title = "Game Progress & Milestones",
                        subtitle = "Campaign flags, certifications, quests, challenges & completions (${story.size})",
                        accentColor = BioCrimson,
                        actionLabel = "Complete All",
                        onActionClick = { onUnlockCategory(UnlockCategory.GAME_PROGRESS) }
                    )
                }
                items(story.size, key = { story[it].id }) { idx ->
                    UnlockFieldCard(
                        item = story[idx],
                        queryLower = queryLower,
                        onToggleBool = onToggleBool,
                        onUpdateTier = onUpdateTier,
                        onRequestAddEntry = { addDialogTarget = it },
                        onRemoveEntry = onRemoveStringEntry
                    )
                }
            }

            if ((filter == ProgressFilter.ALL || filter == ProgressFilter.OTHER) && other.isNotEmpty()) {
                item {
                    VendosSectionHeader(
                        title = "Additional Save Flags & Lists",
                        subtitle = "Other toggleable flags & ID lists found in your profile (${other.size})",
                        accentColor = MaterialTheme.colorScheme.secondary,
                        actionLabel = "Enable All",
                        onActionClick = { onUnlockCategory(UnlockCategory.OTHER_FLAG) }
                    )
                }
                items(other.size, key = { other[it].id }) { idx ->
                    UnlockFieldCard(
                        item = other[idx],
                        queryLower = queryLower,
                        onToggleBool = onToggleBool,
                        onUpdateTier = onUpdateTier,
                        onRequestAddEntry = { addDialogTarget = it },
                        onRemoveEntry = onRemoveStringEntry
                    )
                }
            }
        }

        item { Spacer(modifier = Modifier.height(64.dp)) }
    }

    addDialogTarget?.let { listField ->
        AddStringEntryDialog(
            title = "Add to ${listField.label}",
            placeholder = "ID(s) separated by comma or newline",
            onDismiss = { addDialogTarget = null },
            onAdd = { raw ->
                onAddStringEntries(listField.fileRelativePath, listField.jsonPath, raw)
            }
        )
    }

    if (showMasterUnlockConfirm) {
        AlertDialog(
            onDismissRequest = { showMasterUnlockConfirm = false },
            icon = { Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = VendosAmber) },
            title = { Text("Unlock & Max All Progress?") },
            text = {
                Text(
                    "This will unlock all 6 Facility Freeplay levels, max UPGRADR tiers (10/10 & 5/5), inject Fashion Meat & all 5 HUB Allies, and mark Purchases, Loadouts, SpawnR, and Story milestones complete in memory. VR Turning and CONFIGUR settings are strictly protected and never modified. Tap 'Save to Headset' afterwards to write your changes."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showMasterUnlockConfirm = false
                        onUnlockEverything()
                    }
                ) {
                    Text("Unlock Everything")
                }
            },
            dismissButton = {
                TextButton(onClick = { showMasterUnlockConfirm = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
}
