package com.example.data.codec

import java.util.Locale

enum class NumericCategory {
    CURRENCY,
    RESOURCE,
    PROGRESSION
}

enum class UnlockCategory {
    MERCHANT,
    LOADOUT,
    SPAWNR_RECIPE
}

data class DetectedNumericField(
    val id: String,
    val fileRelativePath: String,
    val jsonPath: JsonPath,
    val label: String,
    val subtitle: String,
    val value: Double,
    val isIntegral: Boolean,
    val category: NumericCategory,
    val accentHint: String = ""
)

sealed interface DetectedUnlockField {
    val id: String
    val fileRelativePath: String
    val jsonPath: JsonPath
    val label: String
    val subtitle: String
    val category: UnlockCategory

    data class BoolToggle(
        override val id: String,
        override val fileRelativePath: String,
        override val jsonPath: JsonPath,
        override val label: String,
        override val subtitle: String,
        override val category: UnlockCategory,
        val unlocked: Boolean
    ) : DetectedUnlockField

    data class TierLevel(
        override val id: String,
        override val fileRelativePath: String,
        override val jsonPath: JsonPath,
        override val label: String,
        override val subtitle: String,
        override val category: UnlockCategory,
        val level: Long,
        val maxSuggested: Long = 5L
    ) : DetectedUnlockField

    data class StringList(
        override val id: String,
        override val fileRelativePath: String,
        override val jsonPath: JsonPath,
        override val label: String,
        override val subtitle: String,
        override val category: UnlockCategory,
        val entries: List<String>
    ) : DetectedUnlockField
}

data class InspectedProfileData(
    val currencies: List<DetectedNumericField>,
    val resources: List<DetectedNumericField>,
    val progression: List<DetectedNumericField>,
    val merchants: List<DetectedUnlockField>,
    val loadouts: List<DetectedUnlockField>,
    val spawnrRecipes: List<DetectedUnlockField>
) {
    val totalDetectedFields: Int
        get() = currencies.size + resources.size + progression.size +
            merchants.size + loadouts.size + spawnrRecipes.size
}

data class LoadedSaveFile(
    val relativePath: String,
    val displayName: String,
    val documentUriString: String,
    val root: JsonNode,
    val originalRoot: JsonNode,
    val isGzipped: Boolean,
    val rawByteSize: Int,
    val decodedTextSize: Int,
    val originalPrettyPrinted: Boolean
) {
    val isDirty: Boolean get() = root != originalRoot
}

/**
 * Inspects loaded H3VR2 .json.gz / .json save files and maps discovered JSON paths
 * into Economy (ATM cash & VendOS resources), Progression/XP, HUB Merchants,
 * Unlocked Loadouts, and SpawnR Recipes without relying on a brittle hardcoded schema.
 */
object H3vrSaveInspector {

    private val currencyKeywords = listOf(
        "money", "cash", "atm", "currency", "credit", "credits", "coin", "coins",
        "balance", "funds", "dollar", "dollars", "token", "tokens", "bank"
    )

    private val resourceKeywords = listOf(
        "meat", "metal", "mustard", "plastic", "electronic", "electronics",
        "scrap", "polymer", "biopolymer", "nanite", "component", "material",
        "resource", "vendos", "ammo", "brass", "gunpowder", "fabric", "glass", "fuel"
    )

    private val progressionKeywords = listOf(
        "xp", "exp", "experience", "level", "rank", "reputation", "rep",
        "prestige", "mastery", "score", "skillpoint", "skillpoints", "perk"
    )

    private val merchantKeywords = listOf(
        "merchant", "vendor", "trader", "hub", "shop", "booth", "kiosk",
        "station", "terminal", "npc", "dealer", "clerk"
    )

    private val loadoutKeywords = listOf(
        "loadout", "kit", "preset", "starter", "gearset", "sentry", "noisemaker"
    )

    private val spawnrKeywords = listOf(
        "spawnr", "spawner", "recipe", "blueprint", "craft", "pattern",
        "schematic", "unlock", "unlockeditem", "catalog", "discovered"
    )

    private val ignoredNumericKeys = setOf(
        "x", "y", "z", "w", "rx", "ry", "rz", "rw", "version", "schema",
        "formatversion", "seed", "timestamp", "unixtime", "width", "height",
        "r", "g", "b", "a", "id", "index", "slot"
    )

    fun inspect(files: List<LoadedSaveFile>): InspectedProfileData {
        val currencies = mutableListOf<DetectedNumericField>()
        val resources = mutableListOf<DetectedNumericField>()
        val progression = mutableListOf<DetectedNumericField>()
        val merchants = mutableListOf<DetectedUnlockField>()
        val loadouts = mutableListOf<DetectedUnlockField>()
        val recipes = mutableListOf<DetectedUnlockField>()

        for (file in files) {
            val fileLower = file.relativePath.lowercase(Locale.US)
            val isEconomyFile = fileLower.contains("economy") || fileLower.contains("vendos") || fileLower.contains("bank")
            val isMerchantFile = fileLower.contains("merchant") || fileLower.contains("hub") || fileLower.contains("vendor")
            val isLoadoutFile = fileLower.contains("loadout") || fileLower.contains("kit")
            val isSpawnrFile = fileLower.contains("spawnr") || fileLower.contains("recipe") || fileLower.contains("blueprint")
            val isProgressFile = fileLower.contains("progress") || fileLower.contains("player") || fileLower.contains("profile") || fileLower.contains("xp")

            walkNode(
                file = file,
                node = file.root,
                path = JsonPath.ROOT,
                contextKeys = listOf(file.displayName.substringBefore('.')),
                isEconomyFile = isEconomyFile,
                isMerchantFile = isMerchantFile,
                isLoadoutFile = isLoadoutFile,
                isSpawnrFile = isSpawnrFile,
                isProgressFile = isProgressFile,
                currencies = currencies,
                resources = resources,
                progression = progression,
                merchants = merchants,
                loadouts = loadouts,
                recipes = recipes
            )
        }

        return InspectedProfileData(
            currencies = currencies.distinctBy { it.id },
            resources = resources.distinctBy { it.id },
            progression = progression.distinctBy { it.id },
            merchants = merchants.distinctBy { it.id },
            loadouts = loadouts.distinctBy { it.id },
            spawnrRecipes = recipes.distinctBy { it.id }
        )
    }

    private fun walkNode(
        file: LoadedSaveFile,
        node: JsonNode,
        path: JsonPath,
        contextKeys: List<String>,
        isEconomyFile: Boolean,
        isMerchantFile: Boolean,
        isLoadoutFile: Boolean,
        isSpawnrFile: Boolean,
        isProgressFile: Boolean,
        currencies: MutableList<DetectedNumericField>,
        resources: MutableList<DetectedNumericField>,
        progression: MutableList<DetectedNumericField>,
        merchants: MutableList<DetectedUnlockField>,
        loadouts: MutableList<DetectedUnlockField>,
        recipes: MutableList<DetectedUnlockField>
    ) {
        when (node) {
            is JsonNode.Obj -> {
                // Pattern A: Named resource/currency object such as {"Type": "Meat", "Amount": 42}
                val entryName = findDescriptorValue(node)
                val valueKey = findNumericValueKey(node)
                val boolKey = findUnlockBoolKey(node)
                val tierKey = findTierIntKey(node)

                if (entryName != null && valueKey != null && node.entries[valueKey] is JsonNode.Num) {
                    val numNode = node.entries[valueKey] as JsonNode.Num
                    val numVal = numNode.asDoubleOrNull()
                    if (numVal != null) {
                        val combined = (contextKeys + entryName).joinToString(" ").lowercase(Locale.US)
                        val category = classifyNumeric(entryName.lowercase(Locale.US), combined, isEconomyFile, isProgressFile)
                        if (category != null) {
                            val targetPath = path.child(valueKey)
                            val field = DetectedNumericField(
                                id = "${file.relativePath}::${targetPath.toDisplayString()}",
                                fileRelativePath = file.relativePath,
                                jsonPath = targetPath,
                                label = prettifyKey(entryName),
                                subtitle = "${file.displayName} • ${targetPath.toDisplayString()}",
                                value = numVal,
                                isIntegral = numNode.isIntegral,
                                category = category,
                                accentHint = entryName.lowercase(Locale.US)
                            )
                            addNumeric(field, currencies, resources, progression)
                        }
                    }
                }

                if (entryName != null && boolKey != null && node.entries[boolKey] is JsonNode.Bool) {
                    val boolVal = (node.entries[boolKey] as JsonNode.Bool).value
                    val combined = (contextKeys + entryName).joinToString(" ").lowercase(Locale.US)
                    val unlockCat = classifyUnlock(entryName.lowercase(Locale.US), combined, isMerchantFile, isLoadoutFile, isSpawnrFile)
                    if (unlockCat != null) {
                        val targetPath = path.child(boolKey)
                        val item = DetectedUnlockField.BoolToggle(
                            id = "${file.relativePath}::${targetPath.toDisplayString()}",
                            fileRelativePath = file.relativePath,
                            jsonPath = targetPath,
                            label = prettifyKey(entryName),
                            subtitle = "${file.displayName} • ${path.toDisplayString()}",
                            category = unlockCat,
                            unlocked = boolVal
                        )
                        addUnlock(item, merchants, loadouts, recipes)
                    }
                }

                if (entryName != null && tierKey != null && node.entries[tierKey] is JsonNode.Num) {
                    val numVal = (node.entries[tierKey] as JsonNode.Num).asLongOrNull()
                    val combined = (contextKeys + entryName).joinToString(" ").lowercase(Locale.US)
                    val unlockCat = classifyUnlock(entryName.lowercase(Locale.US), combined, isMerchantFile, isLoadoutFile, isSpawnrFile)
                    if (numVal != null && unlockCat == UnlockCategory.MERCHANT) {
                        val targetPath = path.child(tierKey)
                        merchants.add(
                            DetectedUnlockField.TierLevel(
                                id = "${file.relativePath}::${targetPath.toDisplayString()}",
                                fileRelativePath = file.relativePath,
                                jsonPath = targetPath,
                                label = "${prettifyKey(entryName)} (${prettifyKey(tierKey)})",
                                subtitle = "${file.displayName} • ${targetPath.toDisplayString()}",
                                category = UnlockCategory.MERCHANT,
                                level = numVal
                            )
                        )
                    }
                }

                // Recurse over every key-value pair
                for ((key, child) in node.entries) {
                    if (entryName != null && (key == valueKey || key == boolKey || key == tierKey)) {
                        continue
                    }
                    val childPath = path.child(key)
                    val nextContext = contextKeys + key
                    val keyLower = key.lowercase(Locale.US)
                    val combinedContext = nextContext.joinToString(" ").lowercase(Locale.US)

                    when (child) {
                        is JsonNode.Num -> {
                            val numVal = child.asDoubleOrNull() ?: continue
                            if (keyLower in ignoredNumericKeys) continue

                            // Check if this is a merchant tier integer first
                            val unlockCat = classifyUnlock(keyLower, combinedContext, isMerchantFile, isLoadoutFile, isSpawnrFile)
                            if (unlockCat == UnlockCategory.MERCHANT && (keyLower.contains("tier") || keyLower.contains("level") || keyLower.contains("rank") || keyLower.contains("stage"))) {
                                merchants.add(
                                    DetectedUnlockField.TierLevel(
                                        id = "${file.relativePath}::${childPath.toDisplayString()}",
                                        fileRelativePath = file.relativePath,
                                        jsonPath = childPath,
                                        label = prettifyContextLabel(contextKeys, key),
                                        subtitle = "${file.displayName} • ${childPath.toDisplayString()}",
                                        category = UnlockCategory.MERCHANT,
                                        level = numVal.toLong()
                                    )
                                )
                            } else {
                                val numCat = classifyNumeric(keyLower, combinedContext, isEconomyFile, isProgressFile)
                                if (numCat != null) {
                                    addNumeric(
                                        DetectedNumericField(
                                            id = "${file.relativePath}::${childPath.toDisplayString()}",
                                            fileRelativePath = file.relativePath,
                                            jsonPath = childPath,
                                            label = prettifyContextLabel(contextKeys, key),
                                            subtitle = "${file.displayName} • ${childPath.toDisplayString()}",
                                            value = numVal,
                                            isIntegral = child.isIntegral,
                                            category = numCat,
                                            accentHint = keyLower
                                        ),
                                        currencies,
                                        resources,
                                        progression
                                    )
                                }
                            }
                        }

                        is JsonNode.Bool -> {
                            val unlockCat = classifyUnlock(keyLower, combinedContext, isMerchantFile, isLoadoutFile, isSpawnrFile)
                            if (unlockCat != null) {
                                addUnlock(
                                    DetectedUnlockField.BoolToggle(
                                        id = "${file.relativePath}::${childPath.toDisplayString()}",
                                        fileRelativePath = file.relativePath,
                                        jsonPath = childPath,
                                        label = prettifyContextLabel(contextKeys, key),
                                        subtitle = "${file.displayName} • ${childPath.toDisplayString()}",
                                        category = unlockCat,
                                        unlocked = child.value
                                    ),
                                    merchants,
                                    loadouts,
                                    recipes
                                )
                            }
                        }

                        is JsonNode.Arr -> {
                            val allStrings = child.items.all { it is JsonNode.Str }
                            val unlockCat = classifyUnlock(keyLower, combinedContext, isMerchantFile, isLoadoutFile, isSpawnrFile)
                            if (allStrings && unlockCat != null) {
                                addUnlock(
                                    DetectedUnlockField.StringList(
                                        id = "${file.relativePath}::${childPath.toDisplayString()}",
                                        fileRelativePath = file.relativePath,
                                        jsonPath = childPath,
                                        label = prettifyKey(key),
                                        subtitle = "${file.displayName} • ${childPath.toDisplayString()}",
                                        category = unlockCat,
                                        entries = child.items.map { (it as JsonNode.Str).value }
                                    ),
                                    merchants,
                                    loadouts,
                                    recipes
                                )
                            } else {
                                walkNode(
                                    file, child, childPath, nextContext,
                                    isEconomyFile, isMerchantFile, isLoadoutFile, isSpawnrFile, isProgressFile,
                                    currencies, resources, progression, merchants, loadouts, recipes
                                )
                            }
                        }

                        is JsonNode.Obj -> {
                            walkNode(
                                file, child, childPath, nextContext,
                                isEconomyFile, isMerchantFile, isLoadoutFile, isSpawnrFile, isProgressFile,
                                currencies, resources, progression, merchants, loadouts, recipes
                            )
                        }

                        else -> Unit
                    }
                }
            }

            is JsonNode.Arr -> {
                node.items.forEachIndexed { idx, item ->
                    if (item is JsonNode.Obj || item is JsonNode.Arr) {
                        walkNode(
                            file, item, path.child(idx), contextKeys,
                            isEconomyFile, isMerchantFile, isLoadoutFile, isSpawnrFile, isProgressFile,
                            currencies, resources, progression, merchants, loadouts, recipes
                        )
                    }
                }
            }

            else -> Unit
        }
    }

    private fun findDescriptorValue(obj: JsonNode.Obj): String? {
        val candidates = listOf("name", "id", "type", "key", "resource", "resourcetype", "itemid", "merchantid", "recipeid", "loadoutid")
        for ((k, v) in obj.entries) {
            if (k.lowercase(Locale.US) in candidates && v is JsonNode.Str && v.value.isNotBlank()) {
                return v.value
            }
        }
        return null
    }

    private fun findNumericValueKey(obj: JsonNode.Obj): String? {
        val candidates = listOf("amount", "count", "value", "quantity", "balance", "current", "stored")
        for (k in obj.entries.keys) {
            if (k.lowercase(Locale.US) in candidates && obj.entries[k] is JsonNode.Num) {
                return k
            }
        }
        return null
    }

    private fun findUnlockBoolKey(obj: JsonNode.Obj): String? {
        val candidates = listOf("unlocked", "isunlocked", "enabled", "isenabled", "active", "available", "owned", "discovered", "purchased")
        for (k in obj.entries.keys) {
            if (k.lowercase(Locale.US) in candidates && obj.entries[k] is JsonNode.Bool) {
                return k
            }
        }
        return null
    }

    private fun findTierIntKey(obj: JsonNode.Obj): String? {
        val candidates = listOf("tier", "level", "rank", "upgradelevel", "stage")
        for (k in obj.entries.keys) {
            if (k.lowercase(Locale.US) in candidates && obj.entries[k] is JsonNode.Num) {
                return k
            }
        }
        return null
    }

    private fun classifyNumeric(
        keyLower: String,
        combinedContext: String,
        isEconomyFile: Boolean,
        isProgressFile: Boolean
    ): NumericCategory? {
        if (currencyKeywords.any { keyLower.contains(it) }) return NumericCategory.CURRENCY
        if (resourceKeywords.any { keyLower.contains(it) }) return NumericCategory.RESOURCE
        if (progressionKeywords.any { keyLower.contains(it) }) return NumericCategory.PROGRESSION

        // Contextual parent match (e.g., Economy.json -> Resources -> {"SomeMaterial": 50})
        if (combinedContext.contains("resource") || combinedContext.contains("vendos") || combinedContext.contains("material")) {
            return NumericCategory.RESOURCE
        }
        if (combinedContext.contains("currenc") || combinedContext.contains("atm") || combinedContext.contains("bank")) {
            return NumericCategory.CURRENCY
        }
        if (isEconomyFile && !keyLower.contains("max") && !keyLower.contains("cap") && !keyLower.contains("version")) {
            return NumericCategory.RESOURCE
        }
        if (isProgressFile && (keyLower.contains("point") || keyLower.contains("total") || keyLower.contains("count"))) {
            return NumericCategory.PROGRESSION
        }
        return null
    }

    private fun classifyUnlock(
        keyLower: String,
        combinedContext: String,
        isMerchantFile: Boolean,
        isLoadoutFile: Boolean,
        isSpawnrFile: Boolean
    ): UnlockCategory? {
        // 1. Direct key name matches take highest precedence
        if (loadoutKeywords.any { keyLower.contains(it) }) return UnlockCategory.LOADOUT
        if (spawnrKeywords.any { keyLower.contains(it) } && !merchantKeywords.any { keyLower.contains(it) }) {
            return UnlockCategory.SPAWNR_RECIPE
        }
        if (merchantKeywords.any { keyLower.contains(it) }) return UnlockCategory.MERCHANT

        // 2. Parent JSON key context matches (excluding file name prefix)
        val pathOnlyContext = combinedContext.substringAfter(' ', missingDelimiterValue = "")
        if (loadoutKeywords.any { pathOnlyContext.contains(it) }) return UnlockCategory.LOADOUT
        if (spawnrKeywords.any { pathOnlyContext.contains(it) } && !merchantKeywords.any { pathOnlyContext.contains(it) }) {
            return UnlockCategory.SPAWNR_RECIPE
        }
        if (merchantKeywords.any { pathOnlyContext.contains(it) }) return UnlockCategory.MERCHANT

        // 3. File-level fallback
        if (isLoadoutFile) return UnlockCategory.LOADOUT
        if (isSpawnrFile) return UnlockCategory.SPAWNR_RECIPE
        if (isMerchantFile) return UnlockCategory.MERCHANT
        return null
    }

    private fun addNumeric(
        field: DetectedNumericField,
        currencies: MutableList<DetectedNumericField>,
        resources: MutableList<DetectedNumericField>,
        progression: MutableList<DetectedNumericField>
    ) {
        when (field.category) {
            NumericCategory.CURRENCY -> currencies.add(field)
            NumericCategory.RESOURCE -> resources.add(field)
            NumericCategory.PROGRESSION -> progression.add(field)
        }
    }

    private fun addUnlock(
        field: DetectedUnlockField,
        merchants: MutableList<DetectedUnlockField>,
        loadouts: MutableList<DetectedUnlockField>,
        recipes: MutableList<DetectedUnlockField>
    ) {
        when (field.category) {
            UnlockCategory.MERCHANT -> merchants.add(field)
            UnlockCategory.LOADOUT -> loadouts.add(field)
            UnlockCategory.SPAWNR_RECIPE -> recipes.add(field)
        }
    }

    private fun prettifyContextLabel(contextKeys: List<String>, key: String): String {
        val cleanKey = prettifyKey(key)
        val parent = contextKeys.lastOrNull()?.takeIf {
            val l = it.lowercase(Locale.US)
            l != "economy" && l != "progression" && l != "resources" && l != "unlocked" && l != "merchants" && l != "loadouts" && l != "recipes" && l != "data"
        }
        val genericNames = setOf("amount", "count", "value", "unlocked", "is unlocked", "enabled", "level", "tier", "xp", "current")
        return if (parent != null && cleanKey.lowercase(Locale.US) in genericNames) {
            "${prettifyKey(parent)} $cleanKey"
        } else {
            cleanKey
        }
    }

    fun prettifyKey(raw: String): String {
        val spaced = raw
            .replace(Regex("[_\\-.]+"), " ")
            .replace(Regex("([a-z0-9])([A-Z])"), "$1 $2")
            .trim()
        return spaced.split(Regex("\\s+")).joinToString(" ") { word ->
            when (word.lowercase(Locale.US)) {
                "xp" -> "XP"
                "atm" -> "ATM"
                "hub" -> "HUB"
                "id" -> "ID"
                "npc" -> "NPC"
                "vendos" -> "VendOS"
                "spawnr" -> "SpawnR"
                else -> word.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString() }
            }
        }
    }
}
