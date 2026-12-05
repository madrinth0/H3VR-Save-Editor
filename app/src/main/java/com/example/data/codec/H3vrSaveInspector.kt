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
        val unlocked: Boolean,
        /** True when the underlying JSON key is negative-sense (e.g. isLocked, underConstruction). */
        val inverted: Boolean = false
    ) : DetectedUnlockField

    data class TierLevel(
        override val id: String,
        override val fileRelativePath: String,
        override val jsonPath: JsonPath,
        override val label: String,
        override val subtitle: String,
        override val category: UnlockCategory,
        val level: Long,
        val maxSuggested: Long = 10L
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

data class InvalidLocomotionField(
    val key: String,
    val path: JsonPath,
    val currentValue: Long
)

/**
 * Read-only diagnostic surfaced when a VR settings / CONFIGUR file has a disabled or
 * out-of-range locomotion/turning enum (e.g. TurnMode == 0 or >= 4, TeleportMode == 5,
 * SmoothMoveMode == 5) plus comfort toggles that were flipped on by an earlier edit.
 */
data class TurningIssueDiagnostic(
    val fileRelativePath: String,
    val turnModePath: JsonPath?,
    val currentTurnMode: Long?,
    val invalidLocomotionFields: List<InvalidLocomotionField> = emptyList(),
    val suspiciousComfortFlags: List<Pair<String, JsonPath>> = emptyList()
) {
    val summaryItems: String
        get() {
            val parts = mutableListOf<String>()
            if (currentTurnMode != null && (currentTurnMode <= 0L || currentTurnMode >= 4L)) {
                parts.add("turnMode=$currentTurnMode")
            }
            for (f in invalidLocomotionFields) {
                parts.add("${f.key}=${f.currentValue}")
            }
            if (suspiciousComfortFlags.isNotEmpty()) {
                parts.add(suspiciousComfortFlags.joinToString(", ") { "${it.first}=true" })
            }
            return parts.joinToString(" • ")
        }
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
    val otherFlags: List<DetectedUnlockField>,
    val protectedSettingsFileCount: Int = 0,
    val protectedRuntimeFileCount: Int = 0,
    val turningIssue: TurningIssueDiagnostic? = null,
    val corruptedValueCount: Int = 0
) {
    val totalProgressFields: Int
        get() = freeplayLevels.size + upgrades.size + purchases.size + gameProgress.size + otherFlags.size

    val totalHubFields: Int
        get() = merchants.size + loadouts.size + spawnrRecipes.size

    val totalProtectedFileCount: Int
        get() = protectedSettingsFileCount + protectedRuntimeFileCount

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
            otherFlags = emptyList(),
            protectedSettingsFileCount = 0,
            protectedRuntimeFileCount = 0,
            turningIssue = null,
            corruptedValueCount = 0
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
    val originalPrettyPrinted: Boolean,
    val isDirty: Boolean = false
)

/**
 * Schema-aware inspector for H3VR2 .json.gz / .json save files under `footlong.base/`:
 *
 * Exact real H3VR2 files handled directly:
 * - `Economy.json.gz` -> `Data.Money`, `Data.Meat`, `Data.Metal`, `Data.Mustard`
 * - `Experience.json.gz` -> `Data.Experience`
 * - `Flags.json.gz` -> `Data.Flags["extref://footlong.base/FacilityFlag/..."]`:
 *     * `BaseUpgrade/Store<X>` -> HUB Allies & Merchants (`StoreA`..`StoreE`)
 *     * `BaseUpgrade/<Name>` -> UPGRADR Economy Upgrades (`ExtractCapacity`, `InventoryCapacity`, etc.)
 *     * `LevelUnlock_<Name>` -> Facility Freeplay Levels (`LevelUnlock_Bunker_2_Offices`, etc.)
 *     * Other `FacilityFlag/<Name>` -> Game Progress flags
 * - `WorkOrders.json.gz` -> ONLY `Data.UnlockedWorkOrderGroups` (`ID_FashionMeat`, `ID_StarterMeat`, etc.)
 *
 * Strictly protected from auto-editing / Unlock All (viewable/editable only via raw Inspector):
 * - `Settings.json.gz` (VR turning, locomotion, comfort, audio, graphics — scanned read-only for repair)
 * - `Inventory.json.gz` (physical guns/firearm physics states like `MaxReachedHammerPos`)
 * - `PlayStats.json.gz` (lifetime kills/playtime/deploy stats)
 * - `FacilityRunHistory.json.gz` (past run history)
 * - `PlayerHubState.json.gz` (live player health/pockets/hands)
 * - `HubItemsAutosave.json.gz` (3D hub item transforms)
 * - `Stores.json.gz` (randomized vendor shop shelf boxes)
 * - `Cosmetics.json.gz` (equipped 3D cosmetic item transforms)
 */
object H3vrSaveInspector {

    private val settingsFileTokens = setOf(
        "config", "configur", "configuration", "setting", "settings", "option", "options",
        "preference", "preferences", "userprefs", "playerprefs", "input", "inputs",
        "control", "controls", "locomotion", "audio", "sound", "graphic", "graphics",
        "video", "vrsettings", "calibration", "binding", "bindings", "accessibility",
        "comfort", "keymap", "keybinds"
    )

    private val protectedRuntimeFileBaseNames = setOf(
        "inventory",
        "playstats",
        "facilityrunhistory",
        "playerhubstate",
        "hubitemsautosave",
        "stores",
        "cosmetics"
    )

    private val settingsKeyTokens = setOf(
        "turn", "turning", "turnmode", "turnincrement", "turnspeed", "snapturn", "smoothturn",
        "analogturn", "analogturning", "teleport", "teleportmode", "locomotion", "smoothlocomotion",
        "smoothmove", "smoothmovemode",
        "crouch", "crouching", "crouchtoggle", "sprint", "sprinttoggle", "jump", "jumping",
        "seated", "seatedmode", "standing", "stick", "stickorientation", "joystick", "thumbstick",
        "dominant", "handed", "handedness", "lefthanded", "righthanded",
        "vignette", "comfort", "fov", "haptic", "haptics", "vibration", "rumble", "invert", "inverted",
        "audio", "volume", "music", "sfx", "voice", "mute", "muted", "subtitle", "subtitles", "caption",
        "graphics", "quality", "resolution", "framerate", "fps", "refresh", "shadow", "shadows",
        "antialias", "bloom", "msaa", "lod", "render", "foveat", "foveated",
        "config", "configur", "setting", "settings", "option", "options", "preference", "preferences",
        "calibrate", "calibration", "height", "debug", "telemetry", "analytics",
        "crosshair", "laser", "pointer", "autosave", "language", "locale", "snap", "smooth"
    )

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
        "freeplay", "sandbox", "playground", "gamemode", "levelunlock", "unlockedlevel",
        "unlockedlevels", "freeplaylevels", "freeplaymaps", "freeplayscenes",
        "unlockedscenes", "unlockedmaps", "facility", "bunker",
        "upperreach", "offices", "warehouse", "warehouses", "habs", "stilts", "bridge"
    )

    private val freeplaySceneKeywords = listOf(
        "scene", "scenes", "map", "maps", "range", "ranges", "arena", "arenas",
        "sector", "sectors", "wing", "floor", "floors", "zone", "zones",
        "levels", "location", "locations"
    )

    private val upgradeKeywords = listOf(
        "upgradr", "upgrade", "upgrades", "baseupgrade", "recycler", "recyclr", "storage", "capacity",
        "extractcapacity", "inventorycapacity", "meatcapacity", "mustardcapacity", "metalcapacity",
        "efficiency", "stash", "vault", "bench", "workshop", "enhancement", "module", "modules",
        "rig", "expander", "slotcount", "maxslots", "slots", "facilityupgrade", "hubupgrade",
        "extractor"
    )

    private val purchaseKeywords = listOf(
        "purchase", "purchases", "purchased", "bought", "owned", "shopitem",
        "catalog", "weapon", "weapons", "firearm", "attachment", "attachments", "magazine",
        "magazines", "cosmetic", "cosmetics", "wardrobe", "skin", "skins", "glove", "gloves",
        "moneygloves", "preorder", "keycard", "keycards", "seccard", "seccards",
        "gear", "pouch", "belt", "backpack", "clothing", "outfit", "outfits", "charm", "charms",
        "inventoryunlock", "unlockeditem", "unlockeditems"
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
        "ally", "allies", "hubally", "huballies", "merchant", "merchants", "hubmerchant",
        "vendor", "vendors", "trader", "traders", "booth", "booths", "kiosk", "npc",
        "dealer", "clerk", "shop", "shops",
        "fashionmeat", "startermeat", "pocketmeat", "cannedmeat", "hoardingmeat", "foremeat", "fashion"
    )

    private val loadoutKeywords = listOf(
        "loadout", "loadouts", "kit", "kits", "preset", "presets",
        "starter", "gearset", "sentry", "noisemaker"
    )

    private val spawnrKeywords = listOf(
        "spawnr", "spawner", "recipe", "recipes", "blueprint", "blueprints",
        "craft", "crafting", "pattern", "schematic", "schematics"
    )

    private val capacityOrUpgradeGuardTokens = setOf(
        "capacity", "cap", "limit", "max", "upgrade", "upgradr", "tier", "level",
        "stage", "grade", "efficiency", "recycler", "recyclr", "slot", "slots",
        "expander", "extractor", "ally", "allies"
    )

    private val negativeBoolKeyTokens = setOf(
        "locked", "islocked", "disabled", "isdisabled", "hidden", "ishidden",
        "blocked", "isblocked", "underconstruction", "construction", "broken",
        "failed", "corrupted", "banned", "restricted"
    )

    private val ignoredNumericKeys = setOf(
        "x", "y", "z", "w", "rx", "ry", "rz", "rw", "version", "schema",
        "formatversion", "seed", "timestamp", "unixtime", "width", "height",
        "r", "g", "b", "a", "id", "index", "slot", "saveversion"
    )

    private val ignoredFlagKeys = setOf(
        "valid", "isvalid", "dirty", "isdirty", "compressed", "encrypted",
        "muted", "invert", "inverted", "smooth", "snap", "lefthanded", "righthanded",
        "vignette", "haptics", "subtitles", "debug", "seated", "seatedmode",
        "crouchtoggle", "sprinttoggle", "analogturning", "smoothlocomotion", "jumping", "crouching"
    )

    fun fileBaseNameLower(relativePath: String): String {
        val leaf = relativePath.substringAfterLast('/')
        return leaf.substringBefore('.').lowercase(Locale.US)
    }

    fun isSettingsOrConfigFile(relativePath: String): Boolean {
        val base = fileBaseNameLower(relativePath)
        if (base == "settings") return true
        val tokens = tokenize(relativePath.substringBeforeLast('.').substringBeforeLast('.'))
        if (tokens.any { it in settingsFileTokens }) return true
        val lower = relativePath.lowercase(Locale.US)
        return lower.contains("configur") || lower.contains("settings") ||
            lower.contains("userprefs") || lower.contains("playerprefs") ||
            lower.contains("locomotion") || lower.contains("vrconfig")
    }

    /**
     * H3VR2 runtime, inventory physics, lifetime stats, run history, and store-shelf files that
     * must NEVER be auto-mutated by Economy / Unlock All / Max Resources.
     */
    fun isProtectedRuntimeOrStatsFile(relativePath: String): Boolean {
        if (relativePath.startsWith("../")) return true
        return fileBaseNameLower(relativePath) in protectedRuntimeFileBaseNames
    }

    fun isProtectedFromAutoEdit(relativePath: String): Boolean {
        return isSettingsOrConfigFile(relativePath) || isProtectedRuntimeOrStatsFile(relativePath)
    }

    fun isFlagsFile(file: LoadedSaveFile): Boolean {
        val base = fileBaseNameLower(file.relativePath)
        if (base == "flags") return true
        val data = (file.root as? JsonNode.Obj)?.entries?.get("Data") as? JsonNode.Obj
        val flags = data?.entries?.get("Flags") as? JsonNode.Obj
        return flags != null && flags.entries.keys.any { it.startsWith("extref://") }
    }

    fun isWorkOrdersFile(file: LoadedSaveFile): Boolean {
        val base = fileBaseNameLower(file.relativePath)
        if (base == "workorders") return true
        val data = (file.root as? JsonNode.Obj)?.entries?.get("Data") as? JsonNode.Obj
        return data?.entries?.containsKey("UnlockedWorkOrderGroups") == true
    }

    fun isSettingsOrComfortKey(rawKey: String): Boolean {
        val lower = rawKey.lowercase(Locale.US)
        if (lower in ignoredFlagKeys) return true
        val tokens = tokenize(rawKey)
        return tokens.any { it in settingsKeyTokens }
    }

    fun isNegativeSenseBoolKey(rawKey: String): Boolean {
        val lower = rawKey.lowercase(Locale.US)
        if (lower.contains("unlocked")) return false
        val tokens = tokenize(rawKey)
        return tokens.any { it in negativeBoolKeyTokens } ||
            lower.contains("underconstruction") || lower.contains("islocked")
    }

    fun inferMaxUpgradeLevel(rawKey: String, combinedContext: String, currentLevel: Long): Long {
        val lower = "$combinedContext $rawKey".lowercase(Locale.US)
        val tokens = tokenize(lower)
        val suggested = when {
            lower.contains("baseupgrade/store") -> 1L
            lower.contains("levelunlock_") -> 1L
            "inventory" in tokens && ("capacity" in tokens || "slot" in tokens || "slots" in tokens || "upgrade" in tokens) -> 5L
            "ally" in tokens || "allies" in tokens || "merchant" in tokens || "trader" in tokens -> 5L
            "extract" in tokens || "meat" in tokens || "mustard" in tokens || "metal" in tokens ||
                "recycler" in tokens || "recyclr" in tokens || "recycle" in tokens || "efficiency" in tokens ||
                "capacity" in tokens || "storage" in tokens || "stash" in tokens || "vault" in tokens -> 10L
            else -> 10L
        }
        return if (currentLevel in 0L..50L) maxOf(suggested, currentLevel) else suggested
    }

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

        var protectedSettingsCount = 0
        var protectedRuntimeCount = 0
        var turningIssue: TurningIssueDiagnostic? = null
        val corruptedCount = H3vrCatalog.countCorruptedValues(files)

        for (file in files) {
            if (turningIssue == null) {
                turningIssue = detectTurningIssueInFile(file)
            }

            if (isSettingsOrConfigFile(file.relativePath)) {
                protectedSettingsCount++
                continue
            }

            if (isProtectedRuntimeOrStatsFile(file.relativePath)) {
                protectedRuntimeCount++
                continue
            }

            // 1. Dedicated exact-schema handling for H3VR2 Flags.json.gz
            if (isFlagsFile(file)) {
                inspectRealFlagsFile(file, buckets)
                continue
            }

            // 2. Dedicated exact-schema handling for H3VR2 WorkOrders.json.gz
            if (isWorkOrdersFile(file)) {
                inspectRealWorkOrdersFile(file, buckets)
                continue
            }

            // 3. Dedicated exact-schema handling for H3VR2 Economy.json.gz & Experience.json.gz + generic walker
            val fileLower = file.relativePath.lowercase(Locale.US)
            val fileTokens = tokenize(file.relativePath)
            val fileHints = FileHints(
                isEconomy = fileLower.contains("economy") || fileLower.contains("vendos") || fileLower.contains("bank"),
                isFreeplay = matchesKeywords(fileLower, fileTokens, freeplayStrictKeywords) || matchesKeywords(fileLower, fileTokens, freeplaySceneKeywords),
                isUpgrade = matchesKeywords(fileLower, fileTokens, upgradeKeywords),
                isPurchase = matchesKeywords(fileLower, fileTokens, purchaseKeywords),
                isGameProgress = matchesKeywords(fileLower, fileTokens, strongProgressKeywords) || matchesKeywords(fileLower, fileTokens, generalProgressKeywords) || fileLower.contains("player") || fileLower.contains("profile"),
                isMerchant = matchesKeywords(fileLower, fileTokens, merchantKeywords) || fileLower.contains("hub"),
                isLoadout = matchesKeywords(fileLower, fileTokens, loadoutKeywords),
                isSpawnr = matchesKeywords(fileLower, fileTokens, spawnrKeywords)
            )

            val budget = WalkBudget(remainingNodes = MAX_NODES_PER_FILE)
            walkNode(
                file = file,
                node = file.root,
                path = JsonPath.ROOT,
                contextKeys = listOf(file.displayName.substringBefore('.')),
                hints = fileHints,
                depth = 0,
                budget = budget,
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
            otherFlags = otherFlags.distinctBy { it.id },
            protectedSettingsFileCount = protectedSettingsCount,
            protectedRuntimeFileCount = protectedRuntimeCount,
            turningIssue = turningIssue,
            corruptedValueCount = corruptedCount
        )
    }

    /**
     * Exact parser for H3VR2's real `Flags.json.gz` structure:
     * `{"Version": 0, "Data": {"Flags": { "extref://footlong.base/FacilityFlag/...": <int> }}}`
     */
    private fun inspectRealFlagsFile(file: LoadedSaveFile, buckets: UnlockBuckets) {
        val rootObj = file.root as? JsonNode.Obj ?: return
        val dataObj = rootObj.entries["Data"] as? JsonNode.Obj ?: return
        val flagsObj = dataObj.entries["Flags"] as? JsonNode.Obj ?: return
        val flagsPath = JsonPath.ROOT.child("Data").child("Flags")

        for ((rawKey, valueNode) in flagsObj.entries) {
            val num = valueNode as? JsonNode.Num ?: continue
            val level = num.asLongOrNull() ?: continue
            val childPath = flagsPath.child(rawKey)
            val shortKey = rawKey
                .removePrefix("extref://footlong.base/FacilityFlag/")
                .removePrefix("extref://footlong.base/")
            val shortLower = shortKey.lowercase(Locale.US)

            val (category, label, maxCap) = when {
                shortLower.startsWith("baseupgrade/store") -> {
                    val storeCode = shortKey.substringAfterLast('/')
                    val pretty = H3vrCatalog.prettyStoreFlagLabel(storeCode)
                    Triple(UnlockCategory.MERCHANT, pretty, 1L)
                }
                shortLower.contains("fashionmeat") ||
                    shortLower.contains("startermeat") ||
                    shortLower.contains("pocketmeat") ||
                    shortLower.contains("cannedmeat") ||
                    shortLower.contains("hoardingmeat") ||
                    shortLower.contains("festivemeat") ||
                    shortLower.startsWith("allyunlock_") ||
                    shortLower.startsWith("storeunlock_") ||
                    shortLower.startsWith("npcunlock_") ||
                    shortLower.startsWith("merchantunlock_") ||
                    shortLower.startsWith("vendorunlock_") ||
                    shortLower.startsWith("hubunlock_") ||
                    shortLower.startsWith("hubally/") ||
                    shortLower.startsWith("ally/") ||
                    shortLower.startsWith("npc/") ||
                    shortLower.startsWith("store/") -> {
                    Triple(UnlockCategory.MERCHANT, prettifyKey(shortKey.substringAfterLast('/')), 1L)
                }
                shortLower.startsWith("baseupgrade/") -> {
                    val upgradeName = shortKey.substringAfterLast('/')
                    val cap = if (upgradeName.lowercase(Locale.US).contains("inventory")) 5L else 10L
                    Triple(UnlockCategory.UPGRADE, prettifyKey(upgradeName), cap)
                }
                shortLower.startsWith("levelunlock_") -> {
                    val levelSuffix = shortKey.removePrefix("LevelUnlock_")
                    Triple(UnlockCategory.FREEPLAY_LEVEL, prettifyKey(levelSuffix), 1L)
                }
                else -> {
                    Triple(UnlockCategory.GAME_PROGRESS, prettifyKey(shortKey.substringAfterLast('/')), 1L)
                }
            }

            buckets.add(
                DetectedUnlockField.TierLevel(
                    id = "${file.relativePath}::${childPath.toDisplayString()}",
                    fileRelativePath = file.relativePath,
                    jsonPath = childPath,
                    label = label,
                    subtitle = "${file.displayName} • $shortKey",
                    category = category,
                    level = level,
                    maxSuggested = maxCap
                )
            )
        }
    }

    /**
     * Exact parser for H3VR2's real `WorkOrders.json.gz` structure:
     * Only exposes `Data.UnlockedWorkOrderGroups` (HUB Ally work-order groups like `ID_FashionMeat`),
     * leaving `ObjectiveProgress` and `ObjectiveProgressTarget` untouched.
     */
    private fun inspectRealWorkOrdersFile(file: LoadedSaveFile, buckets: UnlockBuckets) {
        val rootObj = file.root as? JsonNode.Obj ?: return
        val dataObj = rootObj.entries["Data"] as? JsonNode.Obj ?: return
        val groupsObj = dataObj.entries["UnlockedWorkOrderGroups"] as? JsonNode.Obj ?: return
        val groupsPath = JsonPath.ROOT.child("Data").child("UnlockedWorkOrderGroups")

        for ((rawKey, valueNode) in groupsObj.entries) {
            val num = valueNode as? JsonNode.Num ?: continue
            val level = num.asLongOrNull() ?: continue
            val childPath = groupsPath.child(rawKey)
            val shortKey = rawKey
                .removePrefix("extref://footlong.base/")
                .removePrefix("ID_")

            buckets.add(
                DetectedUnlockField.TierLevel(
                    id = "${file.relativePath}::${childPath.toDisplayString()}",
                    fileRelativePath = file.relativePath,
                    jsonPath = childPath,
                    label = "${prettifyKey(shortKey)} (Work Orders)",
                    subtitle = "${file.displayName} • UnlockedWorkOrderGroups",
                    category = UnlockCategory.MERCHANT,
                    level = level,
                    maxSuggested = 1L
                )
            )
        }
    }

    /**
     * Read-only scan for broken VR locomotion/turning enums in Settings.json.gz:
     * - `turnMode` == 0 or < 0 or >= 4
     * - `teleportMode` < 0 or >= 4 (e.g. corrupted to 5)
     * - `smoothMoveMode` < 0 or >= 4 (e.g. corrupted to 5)
     * plus comfort toggles (`seatedMode`, `crouchToggle`, `sprintToggle`) that may have been flipped on.
     */
    private fun detectTurningIssueInFile(file: LoadedSaveFile): TurningIssueDiagnostic? {
        var foundTurnPath: JsonPath? = null
        var foundTurnValue: Long? = null
        var turnBroken = false
        val invalidLoco = mutableListOf<InvalidLocomotionField>()
        val comfortFlags = mutableListOf<Pair<String, JsonPath>>()

        fun scan(node: JsonNode, path: JsonPath, depth: Int) {
            if (depth > 8) return
            when (node) {
                is JsonNode.Obj -> {
                    for ((k, v) in node.entries) {
                        val lower = k.lowercase(Locale.US)
                        val childPath = path.child(k)
                        when (v) {
                            is JsonNode.Num -> {
                                val lv = v.asLongOrNull() ?: continue
                                when (lower) {
                                    "turnmode", "turn_mode", "turningmode" -> {
                                        foundTurnPath = childPath
                                        foundTurnValue = lv
                                        if (lv <= 0L || lv >= 4L) {
                                            turnBroken = true
                                        }
                                    }
                                    "teleportmode", "teleport_mode", "smoothmovemode", "smooth_move_mode" -> {
                                        if (lv < 0L || lv >= 4L) {
                                            invalidLoco.add(InvalidLocomotionField(k, childPath, lv))
                                        }
                                    }
                                }
                            }
                            is JsonNode.Bool -> {
                                if (v.value && (lower == "seatedmode" || lower == "seated_mode" ||
                                        lower == "crouchtoggle" || lower == "crouch_toggle" ||
                                        lower == "sprinttoggle" || lower == "sprint_toggle")
                                ) {
                                    comfortFlags.add(k to childPath)
                                }
                            }
                            is JsonNode.Obj, is JsonNode.Arr -> scan(v, childPath, depth + 1)
                            else -> Unit
                        }
                    }
                }
                is JsonNode.Arr -> {
                    node.items.forEachIndexed { idx, item ->
                        if (item is JsonNode.Obj || item is JsonNode.Arr) {
                            scan(item, path.child(idx), depth + 1)
                        }
                    }
                }
                else -> Unit
            }
        }

        scan(file.root, JsonPath.ROOT, 0)
        if (!turnBroken && invalidLoco.isEmpty()) return null

        return TurningIssueDiagnostic(
            fileRelativePath = file.relativePath,
            turnModePath = foundTurnPath,
            currentTurnMode = foundTurnValue,
            invalidLocomotionFields = invalidLoco,
            suspiciousComfortFlags = comfortFlags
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

    private class WalkBudget(var remainingNodes: Int)

    private const val MAX_NODES_PER_FILE = 12_000
    private const val MAX_WALK_DEPTH = 14

    private fun walkNode(
        file: LoadedSaveFile,
        node: JsonNode,
        path: JsonPath,
        contextKeys: List<String>,
        hints: FileHints,
        depth: Int,
        budget: WalkBudget,
        currencies: MutableList<DetectedNumericField>,
        resources: MutableList<DetectedNumericField>,
        progression: MutableList<DetectedNumericField>,
        buckets: UnlockBuckets
    ) {
        if (depth > MAX_WALK_DEPTH || budget.remainingNodes <= 0) return
        budget.remainingNodes--

        when (node) {
            is JsonNode.Obj -> {
                val entryName = findDescriptorValue(node)
                if (entryName != null && isSettingsOrComfortKey(entryName)) {
                    return
                }
                val valueKey = findNumericValueKey(node)
                val boolKey = findUnlockBoolKey(node)
                val tierKey = findTierIntKey(node)

                if (entryName != null && valueKey != null && node.entries[valueKey] is JsonNode.Num) {
                    val numNode = node.entries[valueKey] as JsonNode.Num
                    val numVal = numNode.asDoubleOrNull()
                    if (numVal != null) {
                        val combinedRaw = (contextKeys + entryName).joinToString(" ")
                        val entryTokens = tokenize(entryName)
                        val isUpgradeEntry = entryTokens.any { it in capacityOrUpgradeGuardTokens }
                        if (isUpgradeEntry && numNode.isIntegral) {
                            val longVal = numVal.toLong()
                            val unlockCat = classifyUnlock(entryName, combinedRaw, hints, allowCatchAll = false)
                                ?: UnlockCategory.UPGRADE
                            val targetPath = path.child(valueKey)
                            buckets.add(
                                DetectedUnlockField.TierLevel(
                                    id = "${file.relativePath}::${targetPath.toDisplayString()}",
                                    fileRelativePath = file.relativePath,
                                    jsonPath = targetPath,
                                    label = prettifyKey(entryName),
                                    subtitle = "${file.displayName} • ${targetPath.toDisplayString()}",
                                    category = unlockCat,
                                    level = longVal,
                                    maxSuggested = inferMaxUpgradeLevel(entryName, combinedRaw, longVal)
                                )
                            )
                        } else {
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
                }

                if (entryName != null && boolKey != null && node.entries[boolKey] is JsonNode.Bool) {
                    val rawBool = (node.entries[boolKey] as JsonNode.Bool).value
                    val inverted = isNegativeSenseBoolKey(boolKey) || isNegativeSenseBoolKey(entryName)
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
                                unlocked = if (inverted) !rawBool else rawBool,
                                inverted = inverted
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
                                maxSuggested = inferMaxUpgradeLevel(entryName, combinedRaw, numVal)
                            )
                        )
                    }
                }

                for ((key, child) in node.entries) {
                    if (entryName != null && (key == valueKey || key == boolKey || key == tierKey)) {
                        continue
                    }
                    if (isSettingsOrComfortKey(key)) {
                        continue
                    }

                    val childPath = path.child(key)
                    val nextContext = contextKeys + key
                    val keyLower = key.lowercase(Locale.US)
                    val keyTokens = tokenize(key)
                    val combinedRawContext = nextContext.joinToString(" ")
                    val parentRawPathOnly = contextKeys.drop(1).joinToString(" ")

                    when (child) {
                        is JsonNode.Num -> {
                            val numVal = child.asDoubleOrNull() ?: continue
                            if (keyLower in ignoredNumericKeys) continue

                            val hasUpgradeGuardToken = keyTokens.any { it in capacityOrUpgradeGuardTokens }
                            val unlockCat = classifyUnlock(key, combinedRawContext, hints, allowCatchAll = false)
                                ?: if (hasUpgradeGuardToken) UnlockCategory.UPGRADE else null
                            val looksLikeTierOrUpgrade =
                                hasUpgradeGuardToken ||
                                    keyLower.contains("tier") || keyLower.contains("level") ||
                                    keyLower.contains("stage") || keyLower.contains("grade") ||
                                    matchesKeywords(parentRawPathOnly, upgradeKeywords) ||
                                    matchesKeywords(key, upgradeKeywords) ||
                                    (unlockCat == UnlockCategory.MERCHANT && (keyLower.contains("rank") || keyLower.contains("level") || keyLower.contains("tier"))) ||
                                    (unlockCat == UnlockCategory.FREEPLAY_LEVEL && child.isIntegral && numVal in 0.0..20.0) ||
                                    (unlockCat == UnlockCategory.GAME_PROGRESS && child.isIntegral && (keyLower.contains("step") || keyLower.contains("stage") || keyLower.contains("chapter") || keyLower.contains("act") || keyLower.contains("tier")))

                            val isPureCurrencyOrResource = !hasUpgradeGuardToken &&
                                (matchesKeywords(keyLower, keyTokens, currencyKeywords) ||
                                    matchesKeywords(keyLower, keyTokens, resourceKeywords))

                            if (looksLikeTierOrUpgrade && unlockCat != null && !isPureCurrencyOrResource && !keyLower.contains("xp") && !keyLower.contains("exp")) {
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
                                        maxSuggested = inferMaxUpgradeLevel(key, combinedRawContext, longVal)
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
                                val inverted = isNegativeSenseBoolKey(key)
                                buckets.add(
                                    DetectedUnlockField.BoolToggle(
                                        id = "${file.relativePath}::${childPath.toDisplayString()}",
                                        fileRelativePath = file.relativePath,
                                        jsonPath = childPath,
                                        label = prettifyContextLabel(contextKeys, key),
                                        subtitle = "${file.displayName} • ${childPath.toDisplayString()}",
                                        category = unlockCat,
                                        unlocked = if (inverted) !child.value else child.value,
                                        inverted = inverted
                                    )
                                )
                            }
                        }

                        is JsonNode.Arr -> {
                            val allStrings = child.items.all { it is JsonNode.Str }
                            val entries = if (allStrings) child.items.map { (it as JsonNode.Str).value } else emptyList()
                            val sampleHint = entries.take(8).joinToString(" ")
                            val unlockCat = classifyUnlock(
                                rawKey = key,
                                combinedRawContext = "$combinedRawContext $sampleHint",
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
                                        entries = entries
                                    )
                                )
                            } else {
                                walkNode(
                                    file, child, childPath, nextContext, hints,
                                    depth + 1, budget,
                                    currencies, resources, progression, buckets
                                )
                            }
                        }

                        is JsonNode.Obj -> {
                            walkNode(
                                file, child, childPath, nextContext, hints,
                                depth + 1, budget,
                                currencies, resources, progression, buckets
                            )
                        }

                        else -> Unit
                    }
                    if (budget.remainingNodes <= 0) return
                }
            }

            is JsonNode.Arr -> {
                for (idx in node.items.indices) {
                    if (budget.remainingNodes <= 0) return
                    val item = node.items[idx]
                    if (item is JsonNode.Obj || item is JsonNode.Arr) {
                        walkNode(
                            file, item, path.child(idx), contextKeys, hints,
                            depth + 1, budget,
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
            "merchantid", "allyid", "traderid", "recipeid", "loadoutid", "levelid", "sceneid", "mapid",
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
            "completed", "iscompleted", "cleared", "finished", "claimed", "rescued",
            "islocked", "locked", "underconstruction"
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
        val keyTokens = tokenize(rawKey)
        if (keyTokens.any { it in capacityOrUpgradeGuardTokens }) {
            return if (matchesKeywords(keyLower, keyTokens, progressionKeywords)) NumericCategory.PROGRESSION else null
        }

        if (matchesKeywords(keyLower, keyTokens, currencyKeywords)) return NumericCategory.CURRENCY
        if (matchesKeywords(keyLower, keyTokens, resourceKeywords)) return NumericCategory.RESOURCE
        if (matchesKeywords(keyLower, keyTokens, progressionKeywords)) return NumericCategory.PROGRESSION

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
        matchUnlockKeywords(rawKey)?.let { return it }

        val pathOnlyContext = combinedRawContext.substringAfter(' ', missingDelimiterValue = "")
        if (pathOnlyContext.isNotBlank()) {
            matchUnlockKeywords(pathOnlyContext)?.let { return it }
        }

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
        if (rawText.isBlank()) return null
        val lower = rawText.lowercase(Locale.US)
        val tokens = tokenize(rawText)
        return when {
            matchesKeywords(lower, tokens, merchantKeywords) -> UnlockCategory.MERCHANT
            matchesKeywords(lower, tokens, loadoutKeywords) -> UnlockCategory.LOADOUT
            matchesKeywords(lower, tokens, spawnrKeywords) -> UnlockCategory.SPAWNR_RECIPE
            matchesKeywords(lower, tokens, upgradeKeywords) -> UnlockCategory.UPGRADE
            matchesKeywords(lower, tokens, freeplayStrictKeywords) -> UnlockCategory.FREEPLAY_LEVEL
            matchesKeywords(lower, tokens, strongProgressKeywords) -> UnlockCategory.GAME_PROGRESS
            matchesKeywords(lower, tokens, freeplaySceneKeywords) -> UnlockCategory.FREEPLAY_LEVEL
            matchesKeywords(lower, tokens, purchaseKeywords) -> UnlockCategory.PURCHASE
            matchesKeywords(lower, tokens, generalProgressKeywords) -> UnlockCategory.GAME_PROGRESS
            else -> null
        }
    }

    private fun matchesKeywords(rawText: String, keywords: List<String>): Boolean {
        if (rawText.isBlank()) return false
        return matchesKeywords(rawText.lowercase(Locale.US), tokenize(rawText), keywords)
    }

    private fun matchesKeywords(lower: String, tokens: Set<String>, keywords: List<String>): Boolean {
        for (i in keywords.indices) {
            val kw = keywords[i]
            if (kw.length <= 5) {
                if (kw in tokens) return true
            } else {
                if (kw in tokens || lower.contains(kw)) return true
            }
        }
        return false
    }

    /**
     * Zero-regex single-pass camelCase and delimiter tokenizer.
     * Avoids thousands of Regex allocations when inspecting large H3VR2 save archives.
     */
    internal fun tokenize(raw: String): Set<String> {
        val len = raw.length
        if (len == 0) return emptySet()
        val result = HashSet<String>(6)
        val token = StringBuilder(16)
        for (i in 0 until len) {
            val ch = raw[i]
            val isSep = ch == '_' || ch == '-' || ch == '.' || ch == '/' || ch == '[' || ch == ']' || ch.isWhitespace()
            if (isSep) {
                if (token.isNotEmpty()) {
                    result.add(token.toString())
                    token.setLength(0)
                }
                continue
            }
            if (ch.isUpperCase() && token.isNotEmpty()) {
                val prev = raw[i - 1]
                val nextIsLower = i + 1 < len && raw[i + 1].isLowerCase()
                if (prev.isLowerCase() || prev.isDigit() || (prev.isUpperCase() && nextIsLower)) {
                    result.add(token.toString())
                    token.setLength(0)
                }
            }
            token.append(ch.lowercaseChar())
        }
        if (token.isNotEmpty()) {
            result.add(token.toString())
        }
        return result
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
            "economy", "progression", "resources", "unlocked", "merchants", "allies", "loadouts",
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

    private val SEP_REGEX = Regex("[_\\-.]+")
    private val CAMEL_REGEX = Regex("([a-z0-9])([A-Z])")
    private val WS_REGEX = Regex("\\s+")

    fun prettifyKey(raw: String): String {
        val spaced = raw
            .replace(SEP_REGEX, " ")
            .replace(CAMEL_REGEX, "$1 $2")
            .trim()
        if (spaced.isEmpty()) return raw
        return spaced.split(WS_REGEX).joinToString(" ") { word ->
            when (word.lowercase(Locale.US)) {
                "xp" -> "XP"
                "atm" -> "ATM"
                "hub" -> "HUB"
                "id" -> "ID"
                "npc" -> "NPC"
                "vendos" -> "VendOS"
                "spawnr" -> "SpawnR"
                "upgradr" -> "UPGRADR"
                else -> word.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString() }
            }
        }
    }
}
