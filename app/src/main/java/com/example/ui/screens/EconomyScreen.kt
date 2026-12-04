package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.MilitaryTech
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.codec.DetectedNumericField
import com.example.data.codec.InspectedProfileData
import com.example.data.codec.JsonPath
import com.example.data.codec.NumericCategory
import com.example.ui.components.NumericFieldCard
import com.example.ui.components.VendosSectionHeader
import com.example.ui.components.resourceAccentColor
import com.example.ui.theme.SteelCyan
import com.example.ui.theme.VaultEmerald
import com.example.ui.theme.VendosAmber

@Composable
fun EconomyScreen(
    inspected: InspectedProfileData,
    fileCount: Int,
    onUpdateNumeric: (fileRelativePath: String, jsonPath: JsonPath, newValue: Double, isIntegral: Boolean) -> Unit,
    onMaxCategory: (NumericCategory) -> Unit,
    onOpenInspector: () -> Unit,
    modifier: Modifier = Modifier
) {
    val hasAny = inspected.currencies.isNotEmpty() ||
        inspected.resources.isNotEmpty() ||
        inspected.progression.isNotEmpty()

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val columns = if (maxWidth >= 760.dp) 2 else 1

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .testTag("economy_screen_list"),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            if (!hasAny) {
                item {
                    EmptyDetectionCard(
                        fileCount = fileCount,
                        message = if (fileCount == 0) {
                            "No .json.gz or .json save files were found inside this profile folder."
                        } else {
                            "No standard ATM cash, VendOS resource, or XP keys were auto-detected across your $fileCount loaded file(s). Open the Inspector tab to edit any key directly."
                        },
                        onOpenInspector = onOpenInspector
                    )
                }
            } else {
                if (inspected.currencies.isNotEmpty()) {
                    item {
                        VendosSectionHeader(
                            title = "ATM Cash & Currencies",
                            subtitle = "${inspected.currencies.size} currency field(s) detected",
                            accentColor = VendosAmber,
                            actionLabel = "Max Cash",
                            onActionClick = { onMaxCategory(NumericCategory.CURRENCY) }
                        )
                    }
                    item {
                        NumericGrid(
                            fields = inspected.currencies,
                            columns = columns,
                            icon = Icons.Rounded.AccountBalanceWallet,
                            onUpdateNumeric = onUpdateNumeric
                        )
                    }
                }

                if (inspected.resources.isNotEmpty()) {
                    item {
                        VendosSectionHeader(
                            title = "VendOS Resources",
                            subtitle = "Meat, Metal, Mustard & facility materials (${inspected.resources.size})",
                            accentColor = SteelCyan,
                            actionLabel = "Max All",
                            onActionClick = { onMaxCategory(NumericCategory.RESOURCE) }
                        )
                    }
                    item {
                        NumericGrid(
                            fields = inspected.resources,
                            columns = columns,
                            icon = Icons.Rounded.Inventory2,
                            onUpdateNumeric = onUpdateNumeric
                        )
                    }
                }

                if (inspected.progression.isNotEmpty()) {
                    item {
                        VendosSectionHeader(
                            title = "Progression & XP",
                            subtitle = "${inspected.progression.size} progression metric(s) detected",
                            accentColor = VaultEmerald,
                            actionLabel = "Boost XP",
                            onActionClick = { onMaxCategory(NumericCategory.PROGRESSION) }
                        )
                    }
                    item {
                        NumericGrid(
                            fields = inspected.progression,
                            columns = columns,
                            icon = Icons.Rounded.MilitaryTech,
                            onUpdateNumeric = onUpdateNumeric
                        )
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(64.dp)) }
        }
    }
}

@Composable
private fun NumericGrid(
    fields: List<DetectedNumericField>,
    columns: Int,
    icon: ImageVector,
    onUpdateNumeric: (String, JsonPath, Double, Boolean) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        fields.chunked(columns).forEach { rowFields ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                rowFields.forEach { field ->
                    NumericFieldCard(
                        field = field,
                        icon = icon,
                        accentColor = resourceAccentColor(field.accentHint.ifBlank { field.label }),
                        onValueChange = { nextVal ->
                            onUpdateNumeric(field.fileRelativePath, field.jsonPath, nextVal, field.isIntegral)
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
                if (rowFields.size < columns) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
internal fun EmptyDetectionCard(
    fileCount: Int,
    message: String,
    onOpenInspector: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.SearchOff,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(40.dp)
            )
            Text(
                text = if (fileCount == 0) "No Save Files Found" else "Custom Schema Detected",
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (fileCount > 0) {
                Button(
                    onClick = onOpenInspector,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Icon(Icons.Rounded.Code, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Open Full JSON Inspector")
                }
            }
        }
    }
}
