package com.example.data.codec

import java.util.Locale

enum class NumericCategory {
    CURRENCY,
    RESOURCE,
    PROGRESSION
}

enum class UnlockCategory {
    FREEPLAY_LEVEL,
    UPGRADE,
    PURCHASE,
    GAME_PROGRESS,
    MERCHANT,
    LOADOUT,
    SPAWNR_RECIPE,
    OTHER_FLAG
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
    val freeplayLevels: List<DetectedUnlockField>,
    val upgrades: List<DetectedUnlockField>,
    val purchases: List<DetectedUnlockField>,
    val gameProgress: List<DetectedUnlockField>,
    val merchants: List<DetectedUnlockField>,
    val loadouts: List<DetectedUnlockField>,
    val spawnrRecipes: List<DetectedUnlockField>,
    val otherFlags: List<DetectedUnlockField>
) {
    val totalProgressFields: Int
        get() = freeplayLevels.size + upgrades.size + purchases.size + gameProgress.size + otherFlags.size

    val totalHubFields: Int
        get() = merchants.size + loadouts.size + spawnrRecipes.size

    val totalDetectedFields: Int
        get() = currencies.size + resources.size + progression.size + totalProgressFields + totalHubFields

    companion object {
        val EMPTY = InspectedProfileData(
            currencies = emptyList(),
            resources = emptyList(),
            progression = emptyList(),
            freeplayLevels = emptyList(),
            upgrades = emptyList(),
            purchases = emptyList(),
            gameProgress = emptyList(),
            merchants = emptyList(),
            loadouts = emptyList(),
            spawnrRecipes = emptyList(),
            otherFlags = emptyList()
        )
    }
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
 * Inspects loaded H3VR2 .json.gz / .json save files and maps discovered JSON paths into:
 * - Economy (ATM cash, Squoins, VendOS resources: Meat, Metal, Mustard) & XP/Stats
 * - Freeplay Levels & Scenes/Ranges/Challenges
 * - Upgrades (Recycler, Storage, Facility, Rigs, Tiers)
 * - Purchases & Owned Gear/Catalog items
 * - Game Progress (Campaign/Story flags, Certifications, Quests, Milestones, Cleared Runs)
 * - HUB Merchants, Unlocked Loadouts, SpawnR Recipes, plus catch-all Other Flags
 * without relying on a rigid schema that could miss fields across game updates.
 */
object H3vrSaveInspector {

    private val currencyKeywords = listOf(
        "squoin", "squoins", "money", "cash", "atm", "currency", "credit", "credits",
        "coin", "coins", "balance", "funds", "dollar", "dollars", "token", "tokens", "bank"
    )

    private val resourceKeywords = listOf(
        "meat", "metal", "mustard", "plastic", "electronic", "electronics",
        "scrap", "polymer", "biopolymer", "nanite", "component", "material",
        "resource", "vendos", "ammo", "brass", "gunpowder", "fabric", "glass", "fuel"
    )

    private val progressionKeywords = listOf(
        "xp", "exp", "experience", "playerlevel", "rank", "reputation", "rep",
        "prestige", "mastery", "score", "skillpoint", "skillpoints", "perk",
        "kills", "extractions", "extracted", "runscompleted", "totalruns", "highscore", "daycount"
    )

    private val freeplayStrictKeywords = listOf(
        "freeplay", "sandbox", "playground", "gamemode", "levelunlock", "unlockedlevel"
    )

    private val freeplaySceneKeywords = listOf(
        "scene", "scenes", "map", "maps", "range", "ranges", "arena", "arenas",
        "sector", "sectors", "wing", "floor", "zone", "zones",
        "mode", "modes", "levels", "location", "locations"
    )

    private val upgradeKeywords = listOf(
        "upgrade", "upgrades", "recycler", "storage", "capacity", "efficiency",
        "stash", "vault", "bench", "workshop", "enhancement", "module", "modules",
        "rig", "expander", "slotcount", "maxslots", "facilityupgrade", "hubupgrade"
    )

    private val purchaseKeywords = listOf(
        "purchase", "purchases", "purchased", "bought", "owned", "store", "shopitem",
        "catalog", "weapon", "weapons", "firearm", "attachment", "attachments", "magazine",
        "magazines", "cosmetic", "cosmetics", "wardrobe", "skin", "skins", "keycard",
        "keycards", "gear", "inventoryunlock", "unlockeditem", "unlockeditems"
    )

    private val strongProgressKeywords = listOf(
        "campaign", "story", "quest", "quests", "contract", "contracts",
        "mission", "missions", "objective", "objectives", "certification",
        "certifications", "cert", "challenge", "challenges", "milestone", "milestones",
        "tutorial", "intro", "onboarding", "boss", "achievement", "achievements",
        "medal", "medals", "badge", "badges", "chapter", "act"
    )

    private val generalProgressKeywords = listOf(
        "progress", "progression", "completed", "complete", "finished", "cleared",
        "discovered", "visited", "flag", "flags"
    )

    private val merchantKeywords = listOf(
        "merchant", "merchants", "vendor", "vendors", "trader", "traders",
        "booth", "kiosk", "npc", "dealer", "clerk", "hubmerchant"
    )

    private val loadoutKeywords = listOf(
        "loadout", "loadouts", "kit", "kits", "preset", "presets",
        "starter", "gearset", "sentry", "noisemaker"
    )

    private val spawnrKeywords = listOf(
        "spawnr", "spawner", "recipe", "recipes", "blueprint", "blueprints",
        "craft", "crafting", "pattern", "schematic", "schematics"
    )

    private val ignoredNumericKeys = setOf(
        "x", "y", "z", "w", "rx", "ry", "rz", "rw", "version", "schema",
        "formatversion", "seed", "timestamp", "unixtime", "width", "height",
        "r", "g", "b", "a", "id", "index", "slot", "saveversion"
    )

    private val ignoredFlagKeys = setOf(
        "valid", "isvalid", "dirty", "isdirty", "compressed", "encrypted",
        "muted", "invert", "inverted", "smooth", "snap", "leftHanded", "lefthanded",
        "vignette", "haptics", "subtitles", "debug"
    )

    fun inspect(files: List<LoadedSaveFile>): InspectedProfileData {
        val currencies = mutableListOf<DetectedNumericField>()
        val resources = mutableListOf<DetectedNumericField>()
        val progression = mutableListOf<DetectedNumericField>()

        val freeplayLevels = mutableListOf<DetectedUnlockField>()
        val upgrades = mutableListOf<DetectedUnlockField>()
        val purchases = mutableListOf<DetectedUnlockField>()
        val gameProgress = mutableListOf<DetectedUnlockField>()
        val merchants = mutableListOf<DetectedUnlockField>()
        val loadouts = mutableListOf<DetectedUnlockField>()
        val recipes = mutableListOf<DetectedUnlockField>()
        val otherFlags = mutableListOf<DetectedUnlockField>()

        val buckets = UnlockBuckets(
            freeplayLevels = freeplayLevels,
            upgrades = upgrades,
            purchases = purchases,
            gameProgress = gameProgress,
            merchants = merchants,
            loadouts = loadouts,
            recipes = recipes,
            otherFlags = otherFlags
        )

        for (file in files) {
            val fileLower = file.relativePath.lowercase(Locale.US)
            val fileHints = FileHints(
                isEconomy = fileLower.contains("economy") || fileLower.contains("vendos") || fileLower.contains("bank"),
                isFreeplay = matchesKeywords(file.relativePath, freeplayStrictKeywords) || matchesKeywords(file.relativePath, freeplaySceneKeywords),
                isUpgrade = matchesKeywords(file.relativePath, upgradeKeywords),
                isPurchase = matchesKeywords(file.relativePath, purchaseKeywords),
                isGameProgress = matchesKeywords(file.relativePath, strongProgressKeywords) || matchesKeywords(file.relativePath, generalProgressKeywords) || fileLower.contains("player") || fileLower.contains("profile"),
                isMerchant = matchesKeywords(file.relativePath, merchantKeywords) || fileLower.contains("hub"),
                isLoadout = matchesKeywords(file.relativePath, loadoutKeywords),
                isSpawnr = matchesKeywords(file.relativePath, spawnrKeywords)
            )

            walkNode(
                file = file,
                node = file.root,
                path = JsonPath.ROOT,
                contextKeys = listOf(file.displayName.substringBefore('.')),
                hints = fileHints,
                currencies = currencies,
                resources = resources,
                progression = progression,
                buckets = buckets
            )
        }

        return InspectedProfileData(
            currencies = currencies.distinctBy { it.id },
            resources = resources.distinctBy { it.id },
            progression = progression.distinctBy { it.id },
            freeplayLevels = freeplayLevels.distinctBy { it.id },
            upgrades = upgrades.distinctBy { it.id },
            purchases = purchases.distinctBy { it.id },
            gameProgress = gameProgress.distinctBy { it.id },
            merchants = merchants.distinctBy { it.id },
            loadouts = loadouts.distinctBy { it.id },
            spawnrRecipes = recipes.distinctBy { it.id },
            otherFlags = otherFlags.distinctBy { it.id }
        )
    }

    private data class FileHints(
        val isEconomy: Boolean,
        val isFreeplay: Boolean,
        val isUpgrade: Boolean,
        val isPurchase: Boolean,
        val isGameProgress: Boolean,
        val isMerchant: Boolean,
        val isLoadout: Boolean,
        val isSpawnr: Boolean
    )

    private data class UnlockBuckets(
        val freeplayLevels: MutableList<DetectedUnlockField>,
        val upgrades: MutableList<DetectedUnlockField>,
        val purchases: MutableList<DetectedUnlockField>,
        val gameProgress: MutableList<DetectedUnlockField>,
        val merchants: MutableList<DetectedUnlockField>,
        val loadouts: MutableList<DetectedUnlockField>,
        val recipes: MutableList<DetectedUnlockField>,
        val otherFlags: MutableList<DetectedUnlockField>
    ) {
        fun add(field: DetectedUnlockField) {
            when (field.category) {
                UnlockCategory.FREEPLAY_LEVEL -> freeplayLevels.add(field)
                UnlockCategory.UPGRADE -> upgrades.add(field)
                UnlockCategory.PURCHASE -> purchases.add(field)
                UnlockCategory.GAME_PROGRESS -> gameProgress.add(field)
                UnlockCategory.MERCHANT -> merchants.add(field)
                UnlockCategory.LOADOUT -> loadouts.add(field)
                UnlockCategory.SPAWNR_RECIPE -> recipes.add(field)
                UnlockCategory.OTHER_FLAG -> otherFlags.add(field)
            }
        }
    }

    private fun walkNode(
        file: LoadedSaveFile,
        node: JsonNode,
        path: JsonPath,
        contextKeys: List<String>,
        hints: FileHints,
        currencies: MutableList<DetectedNumericField>,
        resources: MutableList<DetectedNumericField>,
        progression: MutableList<DetectedNumericField>,
        buckets: UnlockBuckets
    ) {
        when (node) {
            is JsonNode.Obj -> {
                val entryName = findDescriptorValue(node)
                val valueKey = findNumericValueKey(node)
                val boolKey = findUnlockBoolKey(node)
                val tierKey = findTierIntKey(node)

                if (entryName != null && valueKey != null && node.entries[valueKey] is JsonNode.Num) {
                    val numNode = node.entries[valueKey] as JsonNode.Num
                    val numVal = numNode.asDoubleOrNull()
                    if (numVal != null) {
                        val combinedRaw = (contextKeys + entryName).joinToString(" ")
                        val category = classifyNumeric(entryName, combinedRaw, hints)
                        if (category != null) {
                            val targetPath = path.child(valueKey)
                            addNumeric(
                                DetectedNumericField(
                                    id = "${file.relativePath}::${targetPath.toDisplayString()}",
                                    fileRelativePath = file.relativePath,
                                    jsonPath = targetPath,
                                    label = prettifyKey(entryName),
                                    subtitle = "${file.displayName} • ${targetPath.toDisplayString()}",
                                    value = numVal,
                                    isIntegral = numNode.isIntegral,
                                    category = category,
                                    accentHint = entryName.lowercase(Locale.US)
                                ),
                                currencies, resources, progression
                            )
                        }
                    }
                }

                if (entryName != null && boolKey != null && node.entries[boolKey] is JsonNode.Bool) {
                    val boolVal = (node.entries[boolKey] as JsonNode.Bool).value
                    val combinedRaw = (contextKeys + entryName).joinToString(" ")
                    val unlockCat = classifyUnlock(
                        rawKey = entryName,
                        combinedRawContext = combinedRaw,
                        hints = hints,
                        allowCatchAll = true
                    )
                    if (unlockCat != null) {
                        val targetPath = path.child(boolKey)
                        buckets.add(
                            DetectedUnlockField.BoolToggle(
                                id = "${file.relativePath}::${targetPath.toDisplayString()}",
                                fileRelativePath = file.relativePath,
                                jsonPath = targetPath,
                                label = prettifyKey(entryName),
                                subtitle = "${file.displayName} • ${path.toDisplayString()}",
                                category = unlockCat,
                                unlocked = boolVal
                            )
                        )
                    }
                }

                if (entryName != null && tierKey != null && node.entries[tierKey] is JsonNode.Num) {
                    val numVal = (node.entries[tierKey] as JsonNode.Num).asLongOrNull()
                    val combinedRaw = (contextKeys + entryName).joinToString(" ")
                    val unlockCat = classifyUnlock(
                        rawKey = entryName,
                        combinedRawContext = combinedRaw,
                        hints = hints,
                        allowCatchAll = false
                    ) ?: UnlockCategory.UPGRADE
                    if (numVal != null) {
                        val targetPath = path.child(tierKey)
                        buckets.add(
                            DetectedUnlockField.TierLevel(
                                id = "${file.relativePath}::${targetPath.toDisplayString()}",
                                fileRelativePath = file.relativePath,
                                jsonPath = targetPath,
                                label = "${prettifyKey(entryName)} (${prettifyKey(tierKey)})",
                                subtitle = "${file.displayName} • ${targetPath.toDisplayString()}",
                                category = unlockCat,
                                level = numVal,
                                maxSuggested = maxOf(5L, numVal)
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
                    val combinedRawContext = nextContext.joinToString(" ")
                    val parentRawPathOnly = contextKeys.drop(1).joinToString(" ")

                    when (child) {
                        is JsonNode.Num -> {
                            val numVal = child.asDoubleOrNull() ?: continue
                            if (keyLower in ignoredNumericKeys) continue

                            val unlockCat = classifyUnlock(key, combinedRawContext, hints, allowCatchAll = false)
                                ?: if (keyLower.contains("tier")) UnlockCategory.UPGRADE else null
                            val looksLikeTierOrUpgrade =
                                keyLower.contains("tier") || keyLower.contains("level") ||
                                    keyLower.contains("stage") || keyLower.contains("grade") ||
                                    matchesKeywords(parentRawPathOnly, upgradeKeywords) ||
                                    matchesKeywords(key, upgradeKeywords) ||
                                    (unlockCat == UnlockCategory.MERCHANT && (keyLower.contains("rank") || keyLower.contains("level"))) ||
                                    (unlockCat == UnlockCategory.FREEPLAY_LEVEL && child.isIntegral && numVal in 0.0..20.0) ||
                                    (unlockCat == UnlockCategory.GAME_PROGRESS && child.isIntegral && (keyLower.contains("step") || keyLower.contains("stage") || keyLower.contains("chapter") || keyLower.contains("act") || keyLower.contains("tier")))

                            if (looksLikeTierOrUpgrade && unlockCat != null && !matchesKeywords(key, currencyKeywords) && !matchesKeywords(key, resourceKeywords) && !keyLower.contains("xp") && !keyLower.contains("exp")) {
                                val longVal = numVal.toLong()
                                buckets.add(
                                    DetectedUnlockField.TierLevel(
                                        id = "${file.relativePath}::${childPath.toDisplayString()}",
                                        fileRelativePath = file.relativePath,
                                        jsonPath = childPath,
                                        label = prettifyContextLabel(contextKeys, key),
                                        subtitle = "${file.displayName} • ${childPath.toDisplayString()}",
                                        category = unlockCat,
                                        level = longVal,
                                        maxSuggested = maxOf(5L, longVal)
                                    )
                                )
                            } else {
                                val numCat = classifyNumeric(key, combinedRawContext, hints)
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
                                        currencies, resources, progression
                                    )
                                }
                            }
                        }

                        is JsonNode.Bool -> {
                            if (keyLower in ignoredFlagKeys) continue
                            val unlockCat = classifyUnlock(key, combinedRawContext, hints, allowCatchAll = true)
                            if (unlockCat != null) {
                                buckets.add(
                                    DetectedUnlockField.BoolToggle(
                                        id = "${file.relativePath}::${childPath.toDisplayString()}",
                                        fileRelativePath = file.relativePath,
                                        jsonPath = childPath,
                                        label = prettifyContextLabel(contextKeys, key),
                                        subtitle = "${file.displayName} • ${childPath.toDisplayString()}",
                                        category = unlockCat,
                                        unlocked = child.value
                                    )
                                )
                            }
                        }

                        is JsonNode.Arr -> {
                            val allStrings = child.items.all { it is JsonNode.Str }
                            val unlockCat = classifyUnlock(
                                rawKey = key,
                                combinedRawContext = combinedRawContext,
                                hints = hints,
                                allowCatchAll = child.items.isNotEmpty() || keyLower.contains("unlock") || keyLower.contains("list") || keyLower.contains("ids")
                            )
                            if (allStrings && unlockCat != null) {
                                buckets.add(
                                    DetectedUnlockField.StringList(
                                        id = "${file.relativePath}::${childPath.toDisplayString()}",
                                        fileRelativePath = file.relativePath,
                                        jsonPath = childPath,
                                        label = prettifyKey(key),
                                        subtitle = "${file.displayName} • ${childPath.toDisplayString()}",
                                        category = unlockCat,
                                        entries = child.items.map { (it as JsonNode.Str).value }
                                    )
                                )
                            } else {
                                walkNode(
                                    file, child, childPath, nextContext, hints,
                                    currencies, resources, progression, buckets
                                )
                            }
                        }

                        is JsonNode.Obj -> {
                            walkNode(
                                file, child, childPath, nextContext, hints,
                                currencies, resources, progression, buckets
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
                            file, item, path.child(idx), contextKeys, hints,
                            currencies, resources, progression, buckets
                        )
                    }
                }
            }

            else -> Unit
        }
    }

    private fun findDescriptorValue(obj: JsonNode.Obj): String? {
        val candidates = listOf(
            "name", "id", "type", "key", "resource", "resourcetype", "itemid",
            "merchantid", "recipeid", "loadoutid", "levelid", "sceneid", "mapid",
            "upgradeid", "purchaseid", "questid", "missionid", "challengeid", "certid"
        )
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
        val candidates = listOf(
            "unlocked", "isunlocked", "enabled", "isenabled", "active", "available",
            "owned", "isowned", "discovered", "purchased", "ispurchased", "bought",
            "completed", "iscompleted", "cleared", "finished", "claimed"
        )
        for (k in obj.entries.keys) {
            if (k.lowercase(Locale.US) in candidates && obj.entries[k] is JsonNode.Bool) {
                return k
            }
        }
        return null
    }

    private fun findTierIntKey(obj: JsonNode.Obj): String? {
        val candidates = listOf("tier", "level", "rank", "upgradelevel", "stage", "grade", "stars")
        for (k in obj.entries.keys) {
            if (k.lowercase(Locale.US) in candidates && obj.entries[k] is JsonNode.Num) {
                return k
            }
        }
        return null
    }

    private fun classifyNumeric(
        rawKey: String,
        combinedRawContext: String,
        hints: FileHints
    ): NumericCategory? {
        val keyLower = rawKey.lowercase(Locale.US)
        if (matchesKeywords(rawKey, currencyKeywords)) return NumericCategory.CURRENCY
        if (matchesKeywords(rawKey, resourceKeywords)) return NumericCategory.RESOURCE
        if (matchesKeywords(rawKey, progressionKeywords)) return NumericCategory.PROGRESSION

        val pathOnly = combinedRawContext.substringAfter(' ', missingDelimiterValue = "").lowercase(Locale.US)
        if (pathOnly.contains("resource") || pathOnly.contains("vendos") || pathOnly.contains("material")) {
            return NumericCategory.RESOURCE
        }
        if (pathOnly.contains("currenc") || pathOnly.contains("atm") || pathOnly.contains("bank") || pathOnly.contains("squoin")) {
            return NumericCategory.CURRENCY
        }
        if (hints.isEconomy && !keyLower.contains("max") && !keyLower.contains("cap") && !keyLower.contains("version")) {
            return NumericCategory.RESOURCE
        }
        if (hints.isGameProgress && (keyLower.contains("point") || keyLower.contains("total") || keyLower.contains("count") || keyLower.contains("level") || keyLower.contains("score"))) {
            return NumericCategory.PROGRESSION
        }
        return null
    }

    private fun classifyUnlock(
        rawKey: String,
        combinedRawContext: String,
        hints: FileHints,
        allowCatchAll: Boolean
    ): UnlockCategory? {
        // 1. Direct key name matches (most specific first)
        matchUnlockKeywords(rawKey)?.let { return it }

        // 2. Parent JSON key context matches (excluding file name prefix)
        val pathOnlyContext = combinedRawContext.substringAfter(' ', missingDelimiterValue = "")
        if (pathOnlyContext.isNotBlank()) {
            matchUnlockKeywords(pathOnlyContext)?.let { return it }
        }

        // 3. File-level hints
        return when {
            hints.isFreeplay -> UnlockCategory.FREEPLAY_LEVEL
            hints.isUpgrade -> UnlockCategory.UPGRADE
            hints.isPurchase -> UnlockCategory.PURCHASE
            hints.isLoadout -> UnlockCategory.LOADOUT
            hints.isSpawnr -> UnlockCategory.SPAWNR_RECIPE
            hints.isMerchant -> UnlockCategory.MERCHANT
            hints.isGameProgress -> UnlockCategory.GAME_PROGRESS
            allowCatchAll -> UnlockCategory.OTHER_FLAG
            else -> null
        }
    }

    private fun matchUnlockKeywords(rawText: String): UnlockCategory? {
        return when {
            matchesKeywords(rawText, loadoutKeywords) -> UnlockCategory.LOADOUT
            matchesKeywords(rawText, spawnrKeywords) -> UnlockCategory.SPAWNR_RECIPE
            matchesKeywords(rawText, freeplayStrictKeywords) -> UnlockCategory.FREEPLAY_LEVEL
            matchesKeywords(rawText, strongProgressKeywords) -> UnlockCategory.GAME_PROGRESS
            matchesKeywords(rawText, freeplaySceneKeywords) -> UnlockCategory.FREEPLAY_LEVEL
            matchesKeywords(rawText, upgradeKeywords) -> UnlockCategory.UPGRADE
            matchesKeywords(rawText, purchaseKeywords) -> UnlockCategory.PURCHASE
            matchesKeywords(rawText, merchantKeywords) -> UnlockCategory.MERCHANT
            matchesKeywords(rawText, generalProgressKeywords) -> UnlockCategory.GAME_PROGRESS
            else -> null
        }
    }

    private fun matchesKeywords(rawText: String, keywords: List<String>): Boolean {
        if (rawText.isBlank()) return false
        val tokens = tokenize(rawText)
        val lower = rawText.lowercase(Locale.US)
        return keywords.any { kw ->
            if (kw.length <= 5) {
                kw in tokens
            } else {
                kw in tokens || lower.contains(kw)
            }
        }
    }

    private fun tokenize(raw: String): Set<String> {
        val spaced = raw
            .replace(Regex("[_\\-./\\[\\]]+"), " ")
            .replace(Regex("([a-z0-9])([A-Z])"), "$1 $2")
            .replace(Regex("([A-Z]+)([A-Z][a-z])"), "$1 $2")
        return spaced.lowercase(Locale.US)
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }
            .toSet()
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

    private fun prettifyContextLabel(contextKeys: List<String>, key: String): String {
        val cleanKey = prettifyKey(key)
        val ignoredParents = setOf(
            "economy", "progression", "resources", "unlocked", "merchants", "loadouts",
            "recipes", "data", "freeplay", "upgrades", "purchases", "progress", "flags"
        )
        val parent = contextKeys.lastOrNull()?.takeIf { it.lowercase(Locale.US) !in ignoredParents }
        val genericNames = setOf(
            "amount", "count", "value", "unlocked", "is unlocked", "enabled",
            "level", "tier", "xp", "current", "owned", "purchased", "completed", "cleared"
        )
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
