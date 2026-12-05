package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.codec.JsonAstCodec
import com.example.data.codec.JsonNode
import com.example.data.codec.JsonPath
import com.example.data.codec.LoadedSaveFile
import com.example.ui.components.StatusBadgePill
import com.example.ui.components.formatByteSize
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.SteelCyan
import com.example.ui.theme.VaultEmerald
import com.example.ui.theme.VendosAmber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private data class FlattenedLeaf(
    val path: JsonPath,
    val displayPath: String,
    val node: JsonNode
)

private enum class InspectorMode {
    TREE, RAW
}

@Composable
fun InspectorScreen(
    files: List<LoadedSaveFile>,
    parseWarnings: List<String>,
    selectedFilePath: String?,
    onSelectFile: (String?) -> Unit,
    onUpdateNode: (fileRelativePath: String, jsonPath: JsonPath, newNode: JsonNode) -> Unit,
    onApplyRawJson: (fileRelativePath: String, rawText: String, onResult: (String?) -> Unit) -> Unit,
    onRevertFile: (fileRelativePath: String) -> Unit,
    onExportJson: (fileRelativePath: String) -> Unit,
    onCopySaveSchema: () -> Unit,
    onExportSaveSchema: () -> Unit,
    modifier: Modifier = Modifier
) {
    val activeFile = files.firstOrNull { it.relativePath == selectedFilePath }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val isTwoPane = maxWidth >= 720.dp

        if (isTwoPane) {
            Row(modifier = Modifier.fillMaxSize()) {
                FileListPane(
                    files = files,
                    parseWarnings = parseWarnings,
                    selectedFilePath = activeFile?.relativePath ?: files.firstOrNull()?.relativePath,
                    onSelectFile = { onSelectFile(it) },
                    onCopySaveSchema = onCopySaveSchema,
                    onExportSaveSchema = onExportSaveSchema,
                    modifier = Modifier
                        .width(300.dp)
                        .fillMaxHeight()
                )
                VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                val targetFile = activeFile ?: files.firstOrNull()
                if (targetFile != null) {
                    FileEditorPane(
                        file = targetFile,
                        showBackButton = false,
                        onBack = {},
                        onUpdateNode = { path, node -> onUpdateNode(targetFile.relativePath, path, node) },
                        onApplyRawJson = { raw, cb -> onApplyRawJson(targetFile.relativePath, raw, cb) },
                        onRevertFile = { onRevertFile(targetFile.relativePath) },
                        onExportJson = { onExportJson(targetFile.relativePath) },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "No .json.gz or .json files found in this profile.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            if (activeFile != null) {
                BackHandler { onSelectFile(null) }
                FileEditorPane(
                    file = activeFile,
                    showBackButton = true,
                    onBack = { onSelectFile(null) },
                    onUpdateNode = { path, node -> onUpdateNode(activeFile.relativePath, path, node) },
                    onApplyRawJson = { raw, cb -> onApplyRawJson(activeFile.relativePath, raw, cb) },
                    onRevertFile = { onRevertFile(activeFile.relativePath) },
                    onExportJson = { onExportJson(activeFile.relativePath) },
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                FileListPane(
                    files = files,
                    parseWarnings = parseWarnings,
                    selectedFilePath = null,
                    onSelectFile = { onSelectFile(it) },
                    onCopySaveSchema = onCopySaveSchema,
                    onExportSaveSchema = onExportSaveSchema,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}

@Composable
private fun FileListPane(
    files: List<LoadedSaveFile>,
    parseWarnings: List<String>,
    selectedFilePath: String?,
    onSelectFile: (String) -> Unit,
    onCopySaveSchema: () -> Unit,
    onExportSaveSchema: () -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier.testTag("inspector_file_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Save Archives (${files.size})",
                    style = MaterialTheme.typography.titleMedium
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onCopySaveSchema,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("inspector_copy_schema_button"),
                        contentPadding = PaddingValues(horizontal = 10.dp)
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Copy Schema", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    OutlinedButton(
                        onClick = onExportSaveSchema,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("inspector_export_schema_button"),
                        contentPadding = PaddingValues(horizontal = 10.dp)
                    ) {
                        Icon(Icons.Rounded.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Export .txt", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Text(
                    text = "Tap any .json.gz or .json archive to edit values or raw JSON",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (files.isEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                ) {
                    Text(
                        text = "No readable .json.gz or .json files discovered in this directory.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else {
            items(files, key = { it.relativePath }) { file ->
                val isSelected = file.relativePath == selectedFilePath
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelectFile(file.relativePath) }
                        .testTag("file_item_${file.displayName}"),
                    colors = CardDefaults.cardColors(
                        containerColor = if (isSelected) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                        } else {
                            MaterialTheme.colorScheme.surfaceContainer
                        }
                    ),
                    border = BorderStroke(
                        width = if (isSelected) 1.5.dp else 1.dp,
                        color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Description,
                                contentDescription = null,
                                tint = if (file.isDirty) VendosAmber else SteelCyan,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = file.displayName,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (file.relativePath != file.displayName) {
                            Text(
                                text = file.relativePath,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            StatusBadgePill(
                                text = if (file.isGzipped) "GZIP" else "JSON",
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                contentColor = SteelCyan
                            )
                            StatusBadgePill(
                                text = formatByteSize(file.rawByteSize.toLong()),
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (file.isDirty) {
                                StatusBadgePill(
                                    text = "MODIFIED",
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    dotColor = VendosAmber
                                )
                            }
                        }
                    }
                }
            }
        }

        if (parseWarnings.isNotEmpty()) {
            item {
                Spacer(modifier = Modifier.height(6.dp))
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.6f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "Skipped Non-JSON / Corrupted Archives (${parseWarnings.size})",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        parseWarnings.take(5).forEach { w ->
                            Text(
                                text = "• $w",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(64.dp)) }
    }
}

private const val MAX_RAW_EDITOR_BYTES = 180_000

@Composable
private fun FileEditorPane(
    file: LoadedSaveFile,
    showBackButton: Boolean,
    onBack: () -> Unit,
    onUpdateNode: (JsonPath, JsonNode) -> Unit,
    onApplyRawJson: (String, (String?) -> Unit) -> Unit,
    onRevertFile: () -> Unit,
    onExportJson: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    var mode by remember(file.relativePath) { mutableStateOf(InspectorMode.TREE) }
    var searchQuery by remember(file.relativePath) { mutableStateOf("") }
    var editingLeaf by remember { mutableStateOf<FlattenedLeaf?>(null) }

    var allLeaves by remember(file.relativePath) { mutableStateOf<List<FlattenedLeaf>>(emptyList()) }
    var isFlattening by remember(file.relativePath) { mutableStateOf(true) }

    var rawText by remember(file.relativePath) { mutableStateOf("") }
    var isSerializingRaw by remember(file.relativePath) { mutableStateOf(false) }
    var rawTooLarge by remember(file.relativePath) { mutableStateOf(false) }
    var rawError by remember(file.relativePath) { mutableStateOf<String?>(null) }
    var isApplyingRaw by remember(file.relativePath) { mutableStateOf(false) }

    // Flatten JSON tree off the Main Thread so large save files never cause ANRs or frame drops
    LaunchedEffect(file.relativePath, file.root) {
        isFlattening = true
        val leaves = withContext(Dispatchers.Default) {
            val list = ArrayList<FlattenedLeaf>(256)
            flattenLeaves(file.root, JsonPath.ROOT, list, maxLeaves = 600)
            list
        }
        allLeaves = leaves
        isFlattening = false
    }

    // Only serialize Raw JSON lazily when Raw mode is actually active, and do it off the Main Thread
    LaunchedEffect(mode, file.relativePath, file.root) {
        if (mode != InspectorMode.RAW) return@LaunchedEffect
        if (file.decodedTextSize > MAX_RAW_EDITOR_BYTES) {
            rawTooLarge = true
            isSerializingRaw = false
            return@LaunchedEffect
        }
        rawTooLarge = false
        isSerializingRaw = true
        rawError = null
        val serialized = withContext(Dispatchers.Default) {
            JsonAstCodec.serialize(file.root, pretty = true)
        }
        if (serialized.length > MAX_RAW_EDITOR_BYTES) {
            rawTooLarge = true
            rawText = ""
        } else {
            rawText = serialized
        }
        isSerializingRaw = false
    }

    val filteredLeaves = remember(allLeaves, searchQuery) {
        val q = searchQuery.trim().lowercase(Locale.US)
        if (q.isEmpty()) allLeaves
        else allLeaves.filter {
            it.displayPath.lowercase(Locale.US).contains(q) ||
                nodePreview(it.node).lowercase(Locale.US).contains(q)
        }
    }

    Column(modifier = modifier) {
        // Editor Header Bar
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (showBackButton) {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = stringResource(R.string.cd_back_to_files)
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = file.displayName,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${file.relativePath} • ${formatByteSize(file.rawByteSize.toLong())} → ${formatByteSize(file.decodedTextSize.toLong())} decoded",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (file.isDirty) {
                        IconButton(
                            onClick = onRevertFile,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Restore,
                                contentDescription = stringResource(R.string.action_revert_changes),
                                tint = VendosAmber
                            )
                        }
                    }
                    IconButton(
                        onClick = onExportJson,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FileDownload,
                            contentDescription = "Export formatted JSON"
                        )
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(
                        selected = mode == InspectorMode.TREE,
                        onClick = { mode = InspectorMode.TREE },
                        label = { Text("Field Tree (${allLeaves.size})") },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                    FilterChip(
                        selected = mode == InspectorMode.RAW,
                        onClick = { mode = InspectorMode.RAW },
                        label = { Text("Raw JSON") },
                        leadingIcon = { Icon(Icons.Rounded.Code, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        if (mode == InspectorMode.TREE) {
            Column(modifier = Modifier.fillMaxSize()) {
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
                    placeholder = { Text("Filter keys or values...") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                        .testTag("inspector_search_input")
                )

                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(filteredLeaves, key = { it.displayPath }) { leaf ->
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (leaf.node !is JsonNode.Bool) {
                                        editingLeaf = leaf
                                    }
                                },
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = leaf.displayPath.ifBlank { "(root)" },
                                        style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFamily),
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    if (leaf.node !is JsonNode.Bool) {
                                        Text(
                                            text = nodePreview(leaf.node),
                                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFamily),
                                            color = when (leaf.node) {
                                                is JsonNode.Num -> VendosAmber
                                                is JsonNode.Str -> VaultEmerald
                                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                if (leaf.node is JsonNode.Bool) {
                                    Switch(
                                        checked = leaf.node.value,
                                        onCheckedChange = { checked ->
                                            onUpdateNode(leaf.path, JsonNode.Bool(checked))
                                        }
                                    )
                                } else {
                                    IconButton(
                                        onClick = { editingLeaf = leaf },
                                        modifier = Modifier.size(48.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Edit,
                                            contentDescription = "Edit ${leaf.displayPath}",
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                            }
                        }
                    }
                    item { Spacer(modifier = Modifier.height(64.dp)) }
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (rawTooLarge) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "Large Save Archive (${formatByteSize(file.decodedTextSize.toLong())})",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                text = "Raw text editing is disabled for files over 180 KB to keep VendOS Editor smooth and prevent Quest UI freezes. Use the fast Field Tree tab to edit values, or export the full formatted JSON.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(
                                    onClick = { mode = InspectorMode.TREE },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Text("Switch to Field Tree")
                                }
                                FilledTonalButton(
                                    onClick = onExportJson,
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Icon(Icons.Rounded.FileDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Export JSON")
                                }
                            }
                        }
                    }
                } else if (isSerializingRaw) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp))
                            Text("Formatting JSON...", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                } else {
                    if (rawError != null) {
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "JSON Syntax Error: $rawError",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }
                    OutlinedTextField(
                        value = rawText,
                        onValueChange = {
                            rawText = it
                            rawError = null
                        },
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFamily),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .testTag("raw_json_editor_field")
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        FilledTonalButton(
                            enabled = !isApplyingRaw,
                            onClick = {
                                val snapshot = rawText
                                scope.launch {
                                    val result = withContext(Dispatchers.Default) {
                                        runCatching {
                                            val parsed = JsonAstCodec.parse(snapshot)
                                            JsonAstCodec.serialize(parsed, pretty = true)
                                        }
                                    }
                                    result
                                        .onSuccess { formatted ->
                                            rawText = formatted
                                            rawError = null
                                        }
                                        .onFailure { rawError = it.message ?: "Invalid JSON" }
                                }
                            },
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text("Format")
                        }
                        Button(
                            enabled = !isApplyingRaw,
                            onClick = {
                                isApplyingRaw = true
                                onApplyRawJson(rawText) { err ->
                                    rawError = err
                                    isApplyingRaw = false
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("apply_raw_json_button")
                        ) {
                            Icon(Icons.Rounded.Check, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(if (isApplyingRaw) "Applying..." else "Apply JSON Changes")
                        }
                    }
                }
            }
        }
    }

    editingLeaf?.let { leaf ->
        EditLeafValueDialog(
            leaf = leaf,
            onDismiss = { editingLeaf = null },
            onSave = { updatedNode ->
                onUpdateNode(leaf.path, updatedNode)
                editingLeaf = null
            }
        )
    }
}

@Composable
private fun EditLeafValueDialog(
    leaf: FlattenedLeaf,
    onDismiss: () -> Unit,
    onSave: (JsonNode) -> Unit
) {
    var draft by remember(leaf) {
        mutableStateOf(
            when (val n = leaf.node) {
                is JsonNode.Str -> n.value
                is JsonNode.Num -> n.raw
                is JsonNode.Bool -> n.value.toString()
                is JsonNode.Null -> "null"
                else -> JsonAstCodec.serialize(n, pretty = false)
            }
        )
    }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = leaf.displayPath,
                style = MaterialTheme.typography.titleMedium.copy(fontFamily = JetBrainsMonoFamily)
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = {
                        draft = it
                        error = null
                    },
                    label = {
                        Text(
                            when (leaf.node) {
                                is JsonNode.Num -> "Number value"
                                is JsonNode.Str -> "String value"
                                else -> "JSON value"
                            }
                        )
                    },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFamily),
                    modifier = Modifier.fillMaxWidth()
                )
                if (error != null) {
                    Text(
                        text = error!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val resultNode: JsonNode? = when (leaf.node) {
                        is JsonNode.Str -> JsonNode.Str(draft)
                        is JsonNode.Num -> {
                            val trimmed = draft.trim()
                            val parsed = trimmed.toDoubleOrNull()
                            if (parsed == null) {
                                error = "Enter a valid number"
                                null
                            } else {
                                val isInt = !trimmed.contains('.') && !trimmed.contains('e', ignoreCase = true)
                                JsonNode.Num(raw = trimmed, isIntegral = isInt)
                            }
                        }
                        else -> runCatching { JsonAstCodec.parse(draft) }
                            .onFailure { error = it.message ?: "Invalid JSON" }
                            .getOrNull()
                    }
                    if (resultNode != null) onSave(resultNode)
                }
            ) {
                Text(stringResource(R.string.action_apply))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

private fun flattenLeaves(
    node: JsonNode,
    path: JsonPath,
    out: MutableList<FlattenedLeaf>,
    maxLeaves: Int
) {
    if (out.size >= maxLeaves) return
    when (node) {
        is JsonNode.Obj -> {
            if (node.entries.isEmpty()) {
                out.add(FlattenedLeaf(path, path.toDisplayString(), node))
            } else {
                for ((k, v) in node.entries) {
                    flattenLeaves(v, path.child(k), out, maxLeaves)
                    if (out.size >= maxLeaves) return
                }
            }
        }
        is JsonNode.Arr -> {
            if (node.items.isEmpty()) {
                out.add(FlattenedLeaf(path, path.toDisplayString(), node))
            } else {
                node.items.forEachIndexed { idx, item ->
                    flattenLeaves(item, path.child(idx), out, maxLeaves)
                    if (out.size >= maxLeaves) return
                }
            }
        }
        else -> {
            out.add(FlattenedLeaf(path, path.toDisplayString(), node))
        }
    }
}

private fun nodePreview(node: JsonNode): String = when (node) {
    is JsonNode.Str -> "\"${node.value}\""
    is JsonNode.Num -> node.raw
    is JsonNode.Bool -> node.value.toString()
    is JsonNode.Null -> "null"
    is JsonNode.Arr -> "[]"
    is JsonNode.Obj -> "{}"
}
