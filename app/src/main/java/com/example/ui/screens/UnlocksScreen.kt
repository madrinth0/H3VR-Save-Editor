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
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.codec.DetectedUnlockField
import com.example.data.codec.InspectedProfileData
import com.example.data.codec.JsonPath
import com.example.data.codec.UnlockCategory
import com.example.ui.components.AddStringEntryDialog
import com.example.ui.components.StatusBadgePill
import com.example.ui.components.VendosSectionHeader
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.SteelCyan
import com.example.ui.theme.VaultEmerald
import com.example.ui.theme.VendosAmber
import java.util.Locale

private enum class UnlockFilter {
    ALL, MERCHANTS, LOADOUTS, SPAWNR
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UnlocksScreen(
    inspected: InspectedProfileData,
    fileCount: Int,
    onToggleBool: (fileRelativePath: String, jsonPath: JsonPath, unlocked: Boolean) -> Unit,
    onUpdateTier: (fileRelativePath: String, jsonPath: JsonPath, newLevel: Long) -> Unit,
    onAddStringEntry: (fileRelativePath: String, jsonPath: JsonPath, newEntry: String) -> Unit,
    onRemoveStringEntry: (fileRelativePath: String, jsonPath: JsonPath, entryToRemove: String) -> Unit,
    onUnlockAll: (UnlockCategory) -> Unit,
    onUnlockFashionMeatAndAllies: () -> Unit,
    onOpenInspector: () -> Unit,
    modifier: Modifier = Modifier
) {
    var searchQuery by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(UnlockFilter.ALL) }
    var addDialogTarget by remember { mutableStateOf<DetectedUnlockField.StringList?>(null) }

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

    val filteredMerchants = remember(inspected.merchants, queryLower) { inspected.merchants.filter(::matches) }
    val filteredLoadouts = remember(inspected.loadouts, queryLower) { inspected.loadouts.filter(::matches) }
    val filteredRecipes = remember(inspected.spawnrRecipes, queryLower) { inspected.spawnrRecipes.filter(::matches) }

    val totalDetected = inspected.merchants.size + inspected.loadouts.size + inspected.spawnrRecipes.size

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("unlocks_screen_list"),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (fileCount > 0) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    border = BorderStroke(1.dp, VendosAmber.copy(alpha = 0.5f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "HUB Allies & Fashion Meat",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = "Unlocks Starter Meat, Fashion Meat (gloves & preorder cosmetics), Pocket Meat, Canned Meat, and Hoarding Meat in your HUB.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Button(
                            onClick = onUnlockFashionMeatAndAllies,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("unlock_fashion_meat_hub_button")
                        ) {
                            Icon(Icons.Rounded.Storefront, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Unlock All 5")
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
                        "No HUB merchant, loadout, or SpawnR recipe keys were detected in the currently loaded files. If you opened only Economy.json.gz, link your full SaveData folder or inspect all files in the Inspector tab."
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
                                    Icon(
                                        Icons.Rounded.Close,
                                        contentDescription = stringResource(R.string.cd_clear_search)
                                    )
                                }
                            }
                        },
                        placeholder = { Text("Search merchants, loadouts, SpawnR recipes...") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("unlocks_search_input")
                    )

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilterChip(
                            selected = filter == UnlockFilter.ALL,
                            onClick = { filter = UnlockFilter.ALL },
                            label = { Text("All ($totalDetected)") },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                        FilterChip(
                            selected = filter == UnlockFilter.MERCHANTS,
                            onClick = { filter = UnlockFilter.MERCHANTS },
                            label = { Text("HUB Merchants (${inspected.merchants.size})") },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                        FilterChip(
                            selected = filter == UnlockFilter.LOADOUTS,
                            onClick = { filter = UnlockFilter.LOADOUTS },
                            label = { Text("Loadouts (${inspected.loadouts.size})") },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                        FilterChip(
                            selected = filter == UnlockFilter.SPAWNR,
                            onClick = { filter = UnlockFilter.SPAWNR },
                            label = { Text("SpawnR (${inspected.spawnrRecipes.size})") },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                    }
                }
            }

            if ((filter == UnlockFilter.ALL || filter == UnlockFilter.MERCHANTS) && filteredMerchants.isNotEmpty()) {
                item {
                    VendosSectionHeader(
                        title = "HUB Merchants & Stations",
                        subtitle = "${filteredMerchants.size} merchant setting(s)",
                        accentColor = VendosAmber,
                        actionLabel = stringResource(R.string.action_unlock_all),
                        onActionClick = { onUnlockAll(UnlockCategory.MERCHANT) }
                    )
                }
                items(filteredMerchants.size, key = { filteredMerchants[it].id }) { index ->
                    UnlockFieldCard(
                        item = filteredMerchants[index],
                        queryLower = queryLower,
                        onToggleBool = onToggleBool,
                        onUpdateTier = onUpdateTier,
                        onRequestAddEntry = { addDialogTarget = it },
                        onRemoveEntry = onRemoveStringEntry
                    )
                }
            }

            if ((filter == UnlockFilter.ALL || filter == UnlockFilter.LOADOUTS) && filteredLoadouts.isNotEmpty()) {
                item {
                    VendosSectionHeader(
                        title = "Unlocked Loadouts",
                        subtitle = "${filteredLoadouts.size} loadout entry/list(s)",
                        accentColor = SteelCyan,
                        actionLabel = stringResource(R.string.action_unlock_all),
                        onActionClick = { onUnlockAll(UnlockCategory.LOADOUT) }
                    )
                }
                items(filteredLoadouts.size, key = { filteredLoadouts[it].id }) { index ->
                    UnlockFieldCard(
                        item = filteredLoadouts[index],
                        queryLower = queryLower,
                        onToggleBool = onToggleBool,
                        onUpdateTier = onUpdateTier,
                        onRequestAddEntry = { addDialogTarget = it },
                        onRemoveEntry = onRemoveStringEntry
                    )
                }
            }

            if ((filter == UnlockFilter.ALL || filter == UnlockFilter.SPAWNR) && filteredRecipes.isNotEmpty()) {
                item {
                    VendosSectionHeader(
                        title = "SpawnR Recipes & Unlocks",
                        subtitle = "${filteredRecipes.size} recipe entry/list(s)",
                        accentColor = VaultEmerald,
                        actionLabel = stringResource(R.string.action_unlock_all),
                        onActionClick = { onUnlockAll(UnlockCategory.SPAWNR_RECIPE) }
                    )
                }
                items(filteredRecipes.size, key = { filteredRecipes[it].id }) { index ->
                    UnlockFieldCard(
                        item = filteredRecipes[index],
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
            placeholder = "Exact H3VR2 ID / Recipe Name",
            onDismiss = { addDialogTarget = null },
            onAdd = { entry ->
                onAddStringEntry(listField.fileRelativePath, listField.jsonPath, entry)
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun UnlockFieldCard(
    item: DetectedUnlockField,
    queryLower: String,
    onToggleBool: (String, JsonPath, Boolean) -> Unit,
    onUpdateTier: (String, JsonPath, Long) -> Unit,
    onRequestAddEntry: (DetectedUnlockField.StringList) -> Unit,
    onRemoveEntry: (String, JsonPath, String) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        when (item) {
            is DetectedUnlockField.BoolToggle -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.label,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = item.subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    StatusBadgePill(
                        text = if (item.unlocked) "UNLOCKED" else "LOCKED",
                        containerColor = if (item.unlocked) {
                            MaterialTheme.colorScheme.tertiaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        contentColor = if (item.unlocked) {
                            MaterialTheme.colorScheme.onTertiaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Switch(
                        checked = item.unlocked,
                        onCheckedChange = { checked ->
                            onToggleBool(item.fileRelativePath, item.jsonPath, checked)
                        }
                    )
                }
            }

            is DetectedUnlockField.TierLevel -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.label,
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            text = item.subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilledTonalIconButton(
                            onClick = { onUpdateTier(item.fileRelativePath, item.jsonPath, item.level - 1) },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(Icons.Rounded.Remove, contentDescription = "Decrease level")
                        }
                        Text(
                            text = "Lv ${item.level}",
                            style = MaterialTheme.typography.titleMedium.copy(fontFamily = JetBrainsMonoFamily),
                            color = MaterialTheme.colorScheme.primary
                        )
                        FilledTonalIconButton(
                            onClick = { onUpdateTier(item.fileRelativePath, item.jsonPath, item.level + 1) },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = "Increase level")
                        }
                        FilledTonalButton(
                            onClick = {
                                val target = if (item.level < item.maxSuggested) item.maxSuggested else item.level + 5L
                                onUpdateTier(item.fileRelativePath, item.jsonPath, target)
                            },
                            modifier = Modifier.heightIn(min = 48.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp)
                        ) {
                            Text(if (item.level < item.maxSuggested) "Max (${item.maxSuggested})" else "+5")
                        }
                    }
                }
            }

            is DetectedUnlockField.StringList -> {
                var expanded by remember(item.id) { mutableStateOf(false) }
                val visibleEntries = remember(item.entries, queryLower) {
                    if (queryLower.isEmpty()) item.entries
                    else item.entries.filter { it.lowercase(Locale.US).contains(queryLower) }
                }
                val maxInitialChips = 36
                val displayedEntries = remember(visibleEntries, expanded) {
                    if (expanded || visibleEntries.size <= maxInitialChips) visibleEntries
                    else visibleEntries.take(maxInitialChips)
                }
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${item.label} (${item.entries.size})",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                text = item.subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        FilledTonalButton(
                            onClick = { onRequestAddEntry(item) },
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Add ID")
                        }
                    }

                    if (visibleEntries.isEmpty()) {
                        Text(
                            text = if (item.entries.isEmpty()) "List is currently empty." else "No entries match your search.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            displayedEntries.forEach { entry ->
                                InputChip(
                                    selected = true,
                                    onClick = { onRemoveEntry(item.fileRelativePath, item.jsonPath, entry) },
                                    label = {
                                        Text(
                                            text = entry,
                                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFamily)
                                        )
                                    },
                                    trailingIcon = {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = "Remove $entry",
                                            modifier = Modifier.size(16.dp)
                                        )
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                )
                            }
                        }
                        if (visibleEntries.size > maxInitialChips) {
                            TextButton(
                                onClick = { expanded = !expanded },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text(
                                    if (expanded) "Show fewer entries"
                                    else "Show all ${visibleEntries.size} entries (+${visibleEntries.size - maxInitialChips} more)"
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
