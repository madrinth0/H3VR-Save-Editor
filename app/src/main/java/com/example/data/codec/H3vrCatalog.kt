package com.example.data.codec

import java.util.Locale

data class CatalogEntry(
    val displayName: String,
    val words: List<String>,
    val matchTokens: Set<String>,
    val defaultMaxTier: Long = 1L
)

data class CatalogMutationResult(
    val updatedFiles: List<LoadedSaveFile>,
    val injectedCount: Int,
    val upgradedCount: Int,
    val cleanedCount: Int = 0
)

/**
 * Exact H3VR2 progression catalog, injector, VR settings repairer, and corrupted-save sanitizer.
 *
 * Built directly around H3VR2's real `footlong.base/` save structure:
 * - `Flags.json.gz` (`Data.Flags`):
 *     * HUB Allies / Stores: `extref://footlong.base/FacilityFlag/BaseUpgrade/StoreA`..`StoreE`
 *     * UPGRADR Economy: `extref://footlong.base/FacilityFlag/BaseUpgrade/ExtractCapacity` (10),
 *       `InventoryCapacity` (5), `MeatCapacity` (10), `MustardCapacity` (10), `MetalCapacity` (10),
 *       `RecyclerEfficiency` (10)
 *     * Freeplay Levels: `extref://footlong.base/FacilityFlag/LevelUnlock_Bunker_<N>_<Level>`
 * - `WorkOrders.json.gz` (`Data.UnlockedWorkOrderGroups`):
 *     * `extref://footlong.base/ID_Foremeat`, `ID_StarterMeat`, `ID_FashionMeat`,
 *       `ID_PocketMeat`, `ID_CannedMeat`, `ID_HoardingMeat`
 * - `Settings.json.gz` (`Data.Settings`):
 *     * Never mutated by Unlock All; repaired only via explicit `repairVrTurning(...)`
 */
object H3vrCatalog {

    private const val FACILITY_FLAG_PREFIX = "extref://footlong.base/FacilityFlag/"
    private const val FOOTLONG_PREFIX = "extref://footlong.base/"
    const val MAX_SAFE_INT32 = 2_000_000_000L

    /**
     * Verified-format HUB Store / Ally flags in `Flags.json.gz -> Data.Flags`.
     * Strictly uses H3VR2's real `FacilityFlag/BaseUpgrade/Store<A-E>` schema plus
     * `DefaultCosmeticsGranted` (no unverified guessed extref paths that can crash profile loading).
     */
    val REAL_STORE_FLAGS: List<Pair<String, Long>> = listOf(
        "${FACILITY_FLAG_PREFIX}BaseUpgrade/StoreA" to 1L,
        "${FACILITY_FLAG_PREFIX}BaseUpgrade/StoreB" to 1L,
        "${FACILITY_FLAG_PREFIX}BaseUpgrade/StoreC" to 1L,
        "${FACILITY_FLAG_PREFIX}BaseUpgrade/StoreD" to 1L,
        "${FACILITY_FLAG_PREFIX}BaseUpgrade/StoreE" to 1L,
        "${FACILITY_FLAG_PREFIX}DefaultCosmeticsGranted" to 1L
    )

    private val HUB_ALLY_CANONICAL_NAMES = listOf(
        "StarterMeat",
        "FashionMeat",
        "PocketMeat",
        "CannedMeat",
        "HoardingMeat"
    )

    /** Exact HUB Ally work-order group keys in `WorkOrders.json.gz -> Data.UnlockedWorkOrderGroups`. */
    val REAL_WORK_ORDER_GROUPS: List<String> = listOf(
        "${FOOTLONG_PREFIX}ID_Foremeat",
        "${FOOTLONG_PREFIX}ID_StarterMeat",
        "${FOOTLONG_PREFIX}ID_FashionMeat",
        "${FOOTLONG_PREFIX}ID_PocketMeat",
        "${FOOTLONG_PREFIX}ID_CannedMeat",
        "${FOOTLONG_PREFIX}ID_HoardingMeat"
    )

    /** Clean numbered Facility / Bunker Freeplay level unlock keys in `Flags.json.gz -> Data.Flags`. */
    val REAL_FREEPLAY_LEVEL_FLAGS: List<String> = listOf(
        "${FACILITY_FLAG_PREFIX}LevelUnlock_Bunker_1_UpperReach",
        "${FACILITY_FLAG_PREFIX}LevelUnlock_Bunker_2_Offices",
        "${FACILITY_FLAG_PREFIX}LevelUnlock_Bunker_3_Warehouses",
        "${FACILITY_FLAG_PREFIX}LevelUnlock_Bunker_4_Habs",
        "${FACILITY_FLAG_PREFIX}LevelUnlock_Bunker_5_Stilts",
        "${FACILITY_FLAG_PREFIX}LevelUnlock_Bunker_6_Bridge"
    )

    /**
     * Invalid / unverified legacy keys injected by earlier builds (old `_2_` typos, duplicate `1A`
     * variants, and speculative nested extref paths) that are automatically stripped during sanitize
     * or unlock actions so `Flags.json.gz` stays clean and never breaks H3VR2's profile loader.
     */
    val LEGACY_BOGUS_FLAG_KEYS: Set<String> = buildSet {
        // Old `_2_` level typos & redundant variants
        add("${FACILITY_FLAG_PREFIX}LevelUnlock_Bunker_2_UpperReach")
        add("${FACILITY_FLAG_PREFIX}LevelUnlock_Bunker_2_Warehouses")
        add("${FACILITY_FLAG_PREFIX}LevelUnlock_Bunker_2_Hubs")
        add("${FACILITY_FLAG_PREFIX}LevelUnlock_Bunker_2_Stilts")
        add("${FACILITY_FLAG_PREFIX}LevelUnlock_Bunker_2_Bridge")
        add("${FACILITY_FLAG_PREFIX}LevelUnlock_Bunker_3_Warehouse")
        add("${FACILITY_FLAG_PREFIX}BaseUpgrade/StoreF")
        add("${FACILITY_FLAG_PREFIX}BaseUpgrade/RecycleEfficiency")
        // Speculative 1A / B1-A level duplicates from earlier build
        for (suffix in listOf(
            "LevelUnlock_Bunker_1A_InfectedReach",
            "LevelUnlock_Bunker_1A_InfectedUpperReach",
            "LevelUnlock_Bunker_1A_UpperReach",
            "LevelUnlock_Bunker_1A_Infected",
            "LevelUnlock_Bunker_1_A_InfectedReach",
            "LevelUnlock_Bunker_1_A_InfectedUpperReach",
            "LevelUnlock_Bunker_1_A_UpperReach",
            "LevelUnlock_Bunker_1_InfectedReach",
            "LevelUnlock_Bunker_1_InfectedUpperReach",
            "LevelUnlock_Bunker_1_UpperReachInfected",
            "LevelUnlock_Bunker_1_UpperReach_Infected",
            "LevelUnlock_Bunker_1_Infected",
            "LevelUnlock_Bunker_1a_InfectedReach",
            "LevelUnlock_Bunker_1a_InfectedUpperReach",
            "LevelUnlock_Bunker_1Alt_UpperReach",
            "LevelUnlock_Bunker_1_Alt_UpperReach",
            "LevelUnlock_Bunker_1B_InfectedReach",
            "LevelUnlock_Bunker_1B_InfectedUpperReach",
            "LevelUnlock_Bunker_B1A_InfectedReach",
            "LevelUnlock_Bunker_B1A_InfectedUpperReach"
        )) {
            add("${FACILITY_FLAG_PREFIX}$suffix")
        }
        // Speculative ally/NPC extref spam keys from earlier build
        for (ally in HUB_ALLY_CANONICAL_NAMES) {
            add("${FACILITY_FLAG_PREFIX}AllyUnlock_$ally")
            add("${FACILITY_FLAG_PREFIX}StoreUnlock_$ally")
            add("${FACILITY_FLAG_PREFIX}NPCUnlock_$ally")
            add("${FACILITY_FLAG_PREFIX}MerchantUnlock_$ally")
            add("${FACILITY_FLAG_PREFIX}VendorUnlock_$ally")
            add("${FACILITY_FLAG_PREFIX}HubUnlock_$ally")
            add("${FACILITY_FLAG_PREFIX}Unlock_$ally")
            add("${FACILITY_FLAG_PREFIX}Rescued_$ally")
            add("${FACILITY_FLAG_PREFIX}Rescue_$ally")
            add("${FACILITY_FLAG_PREFIX}HubAlly/$ally")
            add("${FACILITY_FLAG_PREFIX}Ally/$ally")
            add("${FACILITY_FLAG_PREFIX}NPC/$ally")
            add("${FACILITY_FLAG_PREFIX}Store/$ally")
            add("${FACILITY_FLAG_PREFIX}BaseUpgrade/$ally")
            add("${FACILITY_FLAG_PREFIX}BaseUpgrade/Store_$ally")
            add("${FACILITY_FLAG_PREFIX}$ally")
            add("${FACILITY_FLAG_PREFIX}${ally}Unlocked")
            add("${FACILITY_FLAG_PREFIX}${ally}Rescued")
        }
        for (slot in listOf(
            "StoreHub_0_StarterMeat",
            "StoreHub_1_StarterMeat",
            "StoreHub_1_FashionMeat",
            "StoreHub_2_FashionMeat",
            "StoreHub_2_PocketMeat",
            "StoreHub_3_PocketMeat",
            "StoreHub_3_HoardingMeat",
            "StoreHub_4_FestiveMeat"
        )) {
            add("${FACILITY_FLAG_PREFIX}StoreUnlock_$slot")
            add("${FACILITY_FLAG_PREFIX}BaseUpgrade/$slot")
        }
    }

    /** Exact UPGRADR Economy upgrade flags in `Flags.json.gz -> Data.Flags`. */
    val REAL_UPGRADR_FLAGS: List<Pair<String, Long>> = listOf(
        "${FACILITY_FLAG_PREFIX}BaseUpgrade/ExtractCapacity" to 10L,
        "${FACILITY_FLAG_PREFIX}BaseUpgrade/InventoryCapacity" to 5L,
        "${FACILITY_FLAG_PREFIX}BaseUpgrade/MeatCapacity" to 10L,
        "${FACILITY_FLAG_PREFIX}BaseUpgrade/MustardCapacity" to 10L,
        "${FACILITY_FLAG_PREFIX}BaseUpgrade/MetalCapacity" to 10L,
        "${FACILITY_FLAG_PREFIX}BaseUpgrade/RecyclerEfficiency" to 10L
    )

    val HUB_ALLIES: List<CatalogEntry> = listOf(
        CatalogEntry("Starter Meat", listOf("Starter", "Meat"), setOf("startermeat", "starter")),
        CatalogEntry("Fashion Meat", listOf("Fashion", "Meat"), setOf("fashionmeat", "fashion")),
        CatalogEntry("Pocket Meat", listOf("Pocket", "Meat"), setOf("pocketmeat", "pocket")),
        CatalogEntry("Canned Meat", listOf("Canned", "Meat"), setOf("cannedmeat", "canned")),
        CatalogEntry("Hoarding Meat", listOf("Hoarding", "Meat"), setOf("hoardingmeat", "hoarding"))
    )

    val FACILITY_FREEPLAY_LEVELS: List<CatalogEntry> = listOf(
        CatalogEntry("Upper Reach", listOf("Upper", "Reach"), setOf("upperreach", "upper_reach")),
        CatalogEntry("Infected Reach", listOf("Infected", "Reach"), setOf("infectedreach", "infectedupperreach", "infected_reach", "infected_upper_reach", "b1a")),
        CatalogEntry("Offices", listOf("Offices"), setOf("offices", "office")),
        CatalogEntry("Warehouses", listOf("Warehouses"), setOf("warehouses", "warehouse")),
        CatalogEntry("Habs", listOf("Habs"), setOf("habs", "habitation")),
        CatalogEntry("Stilts", listOf("Stilts"), setOf("stilts", "stilt")),
        CatalogEntry("Bridge", listOf("Bridge"), setOf("bridge"))
    )

    val UPGRADR_ECONOMY_UPGRADES: List<CatalogEntry> = listOf(
        CatalogEntry("Extract Capacity", listOf("Extract", "Capacity"), setOf("extractcapacity", "extractioncapacity"), defaultMaxTier = 10L),
        CatalogEntry("Inventory Capacity", listOf("Inventory", "Capacity"), setOf("inventorycapacity"), defaultMaxTier = 5L),
        CatalogEntry("Meat Capacity", listOf("Meat", "Capacity"), setOf("meatcapacity"), defaultMaxTier = 10L),
        CatalogEntry("Mustard Capacity", listOf("Mustard", "Capacity"), setOf("mustardcapacity"), defaultMaxTier = 10L),
        CatalogEntry("Metal Capacity", listOf("Metal", "Capacity"), setOf("metalcapacity"), defaultMaxTier = 10L),
        CatalogEntry("Recycler Efficiency", listOf("Recycler", "Efficiency"), setOf("recyclerefficiency", "recyclrefficiency", "recycleefficiency"), defaultMaxTier = 10L)
    )

    fun prettyStoreFlagLabel(storeCode: String): String = when (storeCode.lowercase(Locale.US)) {
        "storea" -> "Store A (HUB Ally — Starter Meat)"
        "storeb" -> "Store B (HUB Ally — Fashion Meat)"
        "storec" -> "Store C (HUB Ally — Pocket Meat)"
        "stored" -> "Store D (HUB Ally — Canned Meat)"
        "storee" -> "Store E (HUB Ally — Hoarding Meat)"
        "storef" -> "Store F (HUB Ally — Festive / Extra)"
        else -> H3vrSaveInspector.prettifyKey(storeCode)
    }

    private enum class WordCasing {
        PASCAL,
        CAMEL,
        SNAKE_LOWER,
        SNAKE_UPPER,
        KEBAB_LOWER,
        TITLE_SPACE,
        LOWER_COMPACT
    }

    private data class DetectedStyle(
        val prefix: String,
        val suffix: String,
        val casing: WordCasing,
        val dropTrailingMeatWord: Boolean = false
    )

    fun injectAllHubAllies(files: List<LoadedSaveFile>): CatalogMutationResult {
        var injectedTotal = 0
        var upgradedTotal = 0
        var cleanedTotal = 0

        val afterExact = files.map { file ->
            when {
                H3vrSaveInspector.isFlagsFile(file) -> {
                    val res = mutateFlagsMap(file) { entries ->
                        var injected = 0
                        var upgraded = 0
                        var cleaned = 0
                        // Strip any speculative/legacy bogus extref keys first so Flags.json.gz stays clean
                        for (bogus in LEGACY_BOGUS_FLAG_KEYS) {
                            if (entries.remove(bogus) != null) cleaned++
                        }
                        for ((flagKey, desired) in REAL_STORE_FLAGS) {
                            val existing = entries[flagKey] as? JsonNode.Num
                            val existingLong = existing?.asLongOrNull()
                            when {
                                existing == null -> {
                                    entries[flagKey] = JsonNode.Num.ofLong(desired)
                                    injected++
                                }
                                existingLong == null || existingLong <= 0L -> {
                                    entries[flagKey] = JsonNode.Num.ofLong(desired)
                                    upgraded++
                                }
                                existingLong > 10L -> {
                                    entries[flagKey] = JsonNode.Num.ofLong(desired)
                                    cleaned++
                                }
                            }
                        }
                        Triple(injected, upgraded, cleaned)
                    }
                    injectedTotal += res.injected
                    upgradedTotal += res.upgraded
                    cleanedTotal += res.cleaned
                    res.file
                }

                H3vrSaveInspector.isWorkOrdersFile(file) -> {
                    val res = mutateWorkOrderGroupsMap(file) { entries ->
                        var injected = 0
                        var upgraded = 0
                        var cleaned = 0
                        for (groupKey in REAL_WORK_ORDER_GROUPS) {
                            val existing = entries[groupKey] as? JsonNode.Num
                            val existingLong = existing?.asLongOrNull()
                            when {
                                existing == null -> {
                                    entries[groupKey] = JsonNode.Num.ofLong(1L)
                                    injected++
                                }
                                existingLong == null || existingLong <= 0L -> {
                                    entries[groupKey] = JsonNode.Num.ofLong(1L)
                                    upgraded++
                                }
                                existingLong > 1L -> {
                                    entries[groupKey] = JsonNode.Num.ofLong(1L)
                                    cleaned++
                                }
                            }
                        }
                        Triple(injected, upgraded, cleaned)
                    }
                    injectedTotal += res.injected
                    upgradedTotal += res.upgraded
                    cleanedTotal += res.cleaned
                    res.file
                }

                else -> file
            }
        }

        // Also run schema-adaptive fallback on any non-protected custom/generic files
        val fallback = applyGenericCatalogAcrossFiles(
            files = afterExact,
            catalog = HUB_ALLIES,
            emptyArrayKeyHints = listOf("allies", "ally", "merchants", "merchant", "traders", "trader", "hubmerchants", "huballies", "unlockedallies", "unlockedmerchants"),
            isUpgradeCatalog = false
        )

        return CatalogMutationResult(
            updatedFiles = fallback.updatedFiles,
            injectedCount = injectedTotal + fallback.injectedCount,
            upgradedCount = upgradedTotal + fallback.upgradedCount,
            cleanedCount = cleanedTotal + fallback.cleanedCount
        )
    }

    fun injectAllFreeplayLevels(files: List<LoadedSaveFile>): CatalogMutationResult {
        var injectedTotal = 0
        var upgradedTotal = 0
        var cleanedTotal = 0

        val afterExact = files.map { file ->
            if (!H3vrSaveInspector.isFlagsFile(file)) return@map file
            val res = mutateFlagsMap(file) { entries ->
                var injected = 0
                var upgraded = 0
                var cleaned = 0

                // 1. Remove bogus legacy `_2_` level keys from earlier builds
                for (bogus in LEGACY_BOGUS_FLAG_KEYS) {
                    if (entries.remove(bogus) != null) {
                        cleaned++
                    }
                }

                // 2. Inject & normalize real numbered Bunker Freeplay level flags to 1
                for (flagKey in REAL_FREEPLAY_LEVEL_FLAGS) {
                    val existing = entries[flagKey] as? JsonNode.Num
                    val existingLong = existing?.asLongOrNull()
                    when {
                        existing == null -> {
                            entries[flagKey] = JsonNode.Num.ofLong(1L)
                            injected++
                        }
                        existingLong == null || existingLong <= 0L -> {
                            entries[flagKey] = JsonNode.Num.ofLong(1L)
                            upgraded++
                        }
                        existingLong > 1L -> {
                            entries[flagKey] = JsonNode.Num.ofLong(1L)
                            cleaned++
                        }
                    }
                }
                Triple(injected, upgraded, cleaned)
            }
            injectedTotal += res.injected
            upgradedTotal += res.upgraded
            cleanedTotal += res.cleaned
            res.file
        }

        val fallback = applyGenericCatalogAcrossFiles(
            files = afterExact,
            catalog = FACILITY_FREEPLAY_LEVELS,
            emptyArrayKeyHints = listOf("freeplay", "freeplaylevels", "freeplaymaps", "freeplayscenes", "unlockedlevels", "unlockedscenes", "unlockedmaps", "facilitylevels"),
            isUpgradeCatalog = false
        )

        return CatalogMutationResult(
            updatedFiles = fallback.updatedFiles,
            injectedCount = injectedTotal + fallback.injectedCount,
            upgradedCount = upgradedTotal + fallback.upgradedCount,
            cleanedCount = cleanedTotal + fallback.cleanedCount
        )
    }

    fun injectAndMaxUpgradrUpgrades(files: List<LoadedSaveFile>): CatalogMutationResult {
        var injectedTotal = 0
        var upgradedTotal = 0
        var cleanedTotal = 0

        val afterExact = files.map { file ->
            if (!H3vrSaveInspector.isFlagsFile(file)) return@map file
            val res = mutateFlagsMap(file) { entries ->
                var injected = 0
                var upgraded = 0
                var cleaned = 0
                for ((flagKey, cap) in REAL_UPGRADR_FLAGS) {
                    val existing = entries[flagKey] as? JsonNode.Num
                    val existingLong = existing?.asLongOrNull()
                    when {
                        existing == null -> {
                            entries[flagKey] = JsonNode.Num.ofLong(cap)
                            injected++
                        }
                        existingLong == null || existingLong < cap -> {
                            entries[flagKey] = JsonNode.Num.ofLong(cap)
                            upgraded++
                        }
                        existingLong > 50L -> {
                            entries[flagKey] = JsonNode.Num.ofLong(cap)
                            cleaned++
                        }
                    }
                }
                Triple(injected, upgraded, cleaned)
            }
            injectedTotal += res.injected
            upgradedTotal += res.upgraded
            cleanedTotal += res.cleaned
            res.file
        }

        val fallback = applyGenericCatalogAcrossFiles(
            files = afterExact,
            catalog = UPGRADR_ECONOMY_UPGRADES,
            emptyArrayKeyHints = listOf("upgrades", "upgradr", "economyupgrades", "facilityupgrades", "hubupgrades"),
            isUpgradeCatalog = true
        )

        return CatalogMutationResult(
            updatedFiles = fallback.updatedFiles,
            injectedCount = injectedTotal + fallback.injectedCount,
            upgradedCount = upgradedTotal + fallback.upgradedCount,
            cleanedCount = cleanedTotal + fallback.cleanedCount
        )
    }

    /**
     * Repairs broken VR locomotion & turning values in `Settings.json.gz`:
     * - Sets `turnMode` to `targetTurnMode` (1 = Snap Turn, 2 = Smooth Turn)
     * - Resets any out-of-range `teleportMode` / `smoothMoveMode` (e.g. `5`) back to `1`
     * - Resets `seatedMode`, `crouchToggle`, `sprintToggle` back to `false` if requested
     */
    fun repairVrTurning(
        files: List<LoadedSaveFile>,
        diagnostic: TurningIssueDiagnostic,
        targetTurnMode: Long,
        resetComfortToggles: Boolean
    ): List<LoadedSaveFile> {
        return files.map { file ->
            if (file.relativePath != diagnostic.fileRelativePath) return@map file
            var nextRoot = file.root
            if (diagnostic.turnModePath != null) {
                nextRoot = JsonAstCodec.setAtPath(
                    nextRoot,
                    diagnostic.turnModePath,
                    JsonNode.Num.ofLong(targetTurnMode)
                )
            }
            for (loco in diagnostic.invalidLocomotionFields) {
                nextRoot = JsonAstCodec.setAtPath(
                    nextRoot,
                    loco.path,
                    JsonNode.Num.ofLong(1L)
                )
            }
            if (resetComfortToggles) {
                for ((_, flagPath) in diagnostic.suspiciousComfortFlags) {
                    nextRoot = JsonAstCodec.setAtPath(nextRoot, flagPath, JsonNode.Bool(false))
                }
            }
            file.copy(root = nextRoot, isDirty = true)
        }
    }

    /**
     * Counts corrupted or risky values across H3VR2 save files (including values that can trigger
     * H3VR2's "STATS TEXT" Profile Select loader crash):
     * - `Economy.json.gz` / `Experience.json.gz`: negative or > Int32-safe (`2,000,000,000`) values
     * - `Flags.json.gz`: legacy bogus/speculative extref keys, `LevelUnlock_*` > 1,
     *   `DefaultCosmeticsGranted` > 1, `BaseUpgrade/Store*` > 10, negative or >= 99,999 values
     * - `WorkOrders.json.gz`: `UnlockedWorkOrderGroups` < 0 or > 1,
     *   `ObjectiveProgress` / `ObjectiveProgressTarget` < 0 or >= 99,999
     * - `Inventory.json.gz`: firearm `MaxReachedHammerPos` > 1.0 (e.g. 10.0)
     * - `FacilityRunHistory.json.gz`: `depthLevel` or `score` < 0 or >= 99,999
     */
    fun countCorruptedValues(files: List<LoadedSaveFile>): Int {
        var count = 0
        for (file in files) {
            val base = H3vrSaveInspector.fileBaseNameLower(file.relativePath)
            val data = (file.root as? JsonNode.Obj)?.entries?.get("Data") as? JsonNode.Obj ?: continue
            when (base) {
                "economy" -> {
                    for (k in listOf("Money", "Meat", "Metal", "Mustard")) {
                        val num = data.entries[k] as? JsonNode.Num ?: continue
                        val lv = num.asLongOrNull()
                        if (lv == null || lv < 0L || lv > MAX_SAFE_INT32) count++
                    }
                }
                "experience" -> {
                    val num = data.entries["Experience"] as? JsonNode.Num
                    if (num != null) {
                        val lv = num.asLongOrNull()
                        if (lv == null || lv < 0L || lv > MAX_SAFE_INT32) count++
                    }
                }
                "flags" -> {
                    val flags = data.entries["Flags"] as? JsonNode.Obj ?: continue
                    for ((k, v) in flags.entries) {
                        if (k in LEGACY_BOGUS_FLAG_KEYS) {
                            count++
                            continue
                        }
                        val num = v as? JsonNode.Num ?: continue
                        val lv = num.asLongOrNull()
                        if (lv == null || lv < 0L || lv > MAX_SAFE_INT32) {
                            count++
                            continue
                        }
                        val kl = k.lowercase(Locale.US)
                        if (kl.contains("levelunlock_") && lv > 1L) count++
                        else if (kl.contains("defaultcosmeticsgranted") && lv > 1L) count++
                        else if (kl.contains("baseupgrade/store") && lv > 10L) count++
                        else if (lv >= 99_999L) count++
                    }
                }
                "workorders" -> {
                    val groups = data.entries["UnlockedWorkOrderGroups"] as? JsonNode.Obj
                    if (groups != null) {
                        for ((_, v) in groups.entries) {
                            val num = v as? JsonNode.Num ?: continue
                            val lv = num.asLongOrNull()
                            if (lv == null || lv < 0L || lv > 1L) count++
                        }
                    }
                    for (mapKey in listOf("ObjectiveProgress", "ObjectiveProgressTarget")) {
                        val obj = data.entries[mapKey] as? JsonNode.Obj ?: continue
                        for ((_, v) in obj.entries) {
                            val num = v as? JsonNode.Num ?: continue
                            val lv = num.asLongOrNull()
                            if (lv == null || lv < 0L || lv >= 99_999L) count++
                        }
                    }
                }
                "inventory" -> {
                    count += countInvalidHammerPositions(file.root)
                }
                "facilityrunhistory" -> {
                    val runs = data.entries["Runs"] as? JsonNode.Arr ?: continue
                    for (item in runs.items) {
                        val runObj = item as? JsonNode.Obj ?: continue
                        val dl = (runObj.entries["depthLevel"] as? JsonNode.Num)?.asLongOrNull()
                        val sc = (runObj.entries["score"] as? JsonNode.Num)?.asLongOrNull()
                        if (dl != null && (dl < 0L || dl >= 99_999L)) count++
                        if (sc != null && (sc < 0L || sc >= 99_999L)) count++
                    }
                }
            }
        }
        return count
    }

    /**
     * Cleans corrupted values across `Economy.json.gz`, `Experience.json.gz`, `Flags.json.gz`,
     * `WorkOrders.json.gz`, `Inventory.json.gz`, and `FacilityRunHistory.json.gz` without touching
     * player progress or VR settings.
     */
    fun sanitizeCorruptedSaveValues(files: List<LoadedSaveFile>): CatalogMutationResult {
        var cleanedTotal = 0
        val updated = files.map { file ->
            val base = H3vrSaveInspector.fileBaseNameLower(file.relativePath)
            val rootObj = file.root as? JsonNode.Obj ?: return@map file
            val dataObj = rootObj.entries["Data"] as? JsonNode.Obj ?: return@map file

            when (base) {
                "economy" -> {
                    var fileCleaned = 0
                    val nextData = LinkedHashMap(dataObj.entries)
                    for (k in listOf("Money", "Meat", "Metal", "Mustard")) {
                        val num = nextData[k] as? JsonNode.Num ?: continue
                        val lv = num.asLongOrNull()
                        when {
                            lv == null || lv > MAX_SAFE_INT32 -> {
                                nextData[k] = JsonNode.Num.ofLong(999_999L)
                                fileCleaned++
                            }
                            lv < 0L -> {
                                nextData[k] = JsonNode.Num.ofLong(0L)
                                fileCleaned++
                            }
                        }
                    }
                    if (fileCleaned > 0) {
                        cleanedTotal += fileCleaned
                        val nextRoot = LinkedHashMap(rootObj.entries)
                        nextRoot["Data"] = JsonNode.Obj(nextData)
                        file.copy(root = JsonNode.Obj(nextRoot), isDirty = true)
                    } else {
                        file
                    }
                }

                "experience" -> {
                    val num = dataObj.entries["Experience"] as? JsonNode.Num ?: return@map file
                    val lv = num.asLongOrNull()
                    val replacement = when {
                        lv == null || lv > MAX_SAFE_INT32 -> 999_999L
                        lv < 0L -> 0L
                        else -> null
                    }
                    if (replacement != null) {
                        cleanedTotal++
                        val nextData = LinkedHashMap(dataObj.entries)
                        nextData["Experience"] = JsonNode.Num.ofLong(replacement)
                        val nextRoot = LinkedHashMap(rootObj.entries)
                        nextRoot["Data"] = JsonNode.Obj(nextData)
                        file.copy(root = JsonNode.Obj(nextRoot), isDirty = true)
                    } else {
                        file
                    }
                }

                "flags" -> {
                    val res = mutateFlagsMap(file) { entries ->
                        var cleaned = 0
                        for (bogus in LEGACY_BOGUS_FLAG_KEYS) {
                            if (entries.remove(bogus) != null) cleaned++
                        }
                        for (k in entries.keys.toList()) {
                            val num = entries[k] as? JsonNode.Num ?: continue
                            val lv = num.asLongOrNull()
                            val kl = k.lowercase(Locale.US)
                            when {
                                lv == null || lv < 0L || lv > MAX_SAFE_INT32 -> {
                                    entries[k] = JsonNode.Num.ofLong(1L)
                                    cleaned++
                                }
                                kl.contains("levelunlock_") && lv > 1L -> {
                                    entries[k] = JsonNode.Num.ofLong(1L)
                                    cleaned++
                                }
                                kl.contains("defaultcosmeticsgranted") && lv > 1L -> {
                                    entries[k] = JsonNode.Num.ofLong(1L)
                                    cleaned++
                                }
                                kl.contains("baseupgrade/store") && lv > 10L -> {
                                    entries[k] = JsonNode.Num.ofLong(1L)
                                    cleaned++
                                }
                                lv >= 99_999L -> {
                                    entries[k] = JsonNode.Num.ofLong(1L)
                                    cleaned++
                                }
                            }
                        }
                        Triple(0, 0, cleaned)
                    }
                    cleanedTotal += res.cleaned
                    res.file
                }

                "workorders" -> {
                    var fileCleaned = 0
                    val nextData = LinkedHashMap(dataObj.entries)

                    (nextData["UnlockedWorkOrderGroups"] as? JsonNode.Obj)?.let { groups ->
                        val nextGroups = LinkedHashMap(groups.entries)
                        var changed = false
                        for ((k, v) in groups.entries) {
                            val num = v as? JsonNode.Num ?: continue
                            val lv = num.asLongOrNull()
                            if (lv == null || lv < 0L || lv > 1L) {
                                nextGroups[k] = JsonNode.Num.ofLong(1L)
                                fileCleaned++
                                changed = true
                            }
                        }
                        if (changed) nextData["UnlockedWorkOrderGroups"] = JsonNode.Obj(nextGroups)
                    }

                    for (mapKey in listOf("ObjectiveProgress", "ObjectiveProgressTarget")) {
                        (nextData[mapKey] as? JsonNode.Obj)?.let { mapObj ->
                            val nextMap = LinkedHashMap(mapObj.entries)
                            var changed = false
                            for ((k, v) in mapObj.entries) {
                                val num = v as? JsonNode.Num ?: continue
                                val lv = num.asLongOrNull()
                                if (lv == null || lv < 0L || lv >= 99_999L) {
                                    nextMap[k] = JsonNode.Num.ofLong(1L)
                                    fileCleaned++
                                    changed = true
                                }
                            }
                            if (changed) nextData[mapKey] = JsonNode.Obj(nextMap)
                        }
                    }

                    if (fileCleaned > 0) {
                        cleanedTotal += fileCleaned
                        val nextRoot = LinkedHashMap(rootObj.entries)
                        nextRoot["Data"] = JsonNode.Obj(nextData)
                        file.copy(root = JsonNode.Obj(nextRoot), isDirty = true)
                    } else {
                        file
                    }
                }

                "inventory" -> {
                    val counter = MutationCounter()
                    val nextRoot = clampInvalidHammerPositions(file.root, counter)
                    if (counter.cleaned > 0) {
                        cleanedTotal += counter.cleaned
                        file.copy(root = nextRoot, isDirty = true)
                    } else {
                        file
                    }
                }

                "facilityrunhistory" -> {
                    val runs = dataObj.entries["Runs"] as? JsonNode.Arr ?: return@map file
                    var fileCleaned = 0
                    val nextRuns = runs.items.map { item ->
                        val runObj = item as? JsonNode.Obj ?: return@map item
                        val nextRun = LinkedHashMap(runObj.entries)
                        var changed = false
                        val dl = (runObj.entries["depthLevel"] as? JsonNode.Num)?.asLongOrNull()
                        if (dl != null && (dl < 0L || dl >= 99_999L)) {
                            nextRun["depthLevel"] = JsonNode.Num.ofLong(1L)
                            fileCleaned++
                            changed = true
                        }
                        val sc = (runObj.entries["score"] as? JsonNode.Num)?.asLongOrNull()
                        if (sc != null && (sc < 0L || sc >= 99_999L)) {
                            nextRun["score"] = JsonNode.Num.ofLong(1000L)
                            fileCleaned++
                            changed = true
                        }
                        if (changed) JsonNode.Obj(nextRun) else item
                    }
                    if (fileCleaned > 0) {
                        cleanedTotal += fileCleaned
                        val nextData = LinkedHashMap(dataObj.entries)
                        nextData["Runs"] = JsonNode.Arr(nextRuns)
                        val nextRoot = LinkedHashMap(rootObj.entries)
                        nextRoot["Data"] = JsonNode.Obj(nextData)
                        file.copy(root = JsonNode.Obj(nextRoot), isDirty = true)
                    } else {
                        file
                    }
                }

                else -> file
            }
        }

        return CatalogMutationResult(
            updatedFiles = updated,
            injectedCount = 0,
            upgradedCount = 0,
            cleanedCount = cleanedTotal
        )
    }

    private fun countInvalidHammerPositions(node: JsonNode): Int {
        var count = 0
        when (node) {
            is JsonNode.Obj -> {
                for ((k, v) in node.entries) {
                    if (k == "MaxReachedHammerPos" && v is JsonNode.Num) {
                        val d = v.asDoubleOrNull()
                        if (d != null && d > 1.0) count++
                    } else if (v is JsonNode.Obj || v is JsonNode.Arr) {
                        count += countInvalidHammerPositions(v)
                    }
                }
            }
            is JsonNode.Arr -> {
                for (item in node.items) {
                    if (item is JsonNode.Obj || item is JsonNode.Arr) {
                        count += countInvalidHammerPositions(item)
                    }
                }
            }
            else -> Unit
        }
        return count
    }

    private fun clampInvalidHammerPositions(node: JsonNode, counter: MutationCounter): JsonNode {
        return when (node) {
            is JsonNode.Obj -> {
                var changed = false
                val next = LinkedHashMap<String, JsonNode>(node.entries.size)
                for ((k, v) in node.entries) {
                    if (k == "MaxReachedHammerPos" && v is JsonNode.Num) {
                        val d = v.asDoubleOrNull()
                        if (d != null && d > 1.0) {
                            next[k] = JsonNode.Num.ofDouble(1.0)
                            counter.cleaned++
                            changed = true
                            continue
                        }
                    }
                    val nv = if (v is JsonNode.Obj || v is JsonNode.Arr) clampInvalidHammerPositions(v, counter) else v
                    if (nv !== v) changed = true
                    next[k] = nv
                }
                if (changed) JsonNode.Obj(next) else node
            }
            is JsonNode.Arr -> {
                var changed = false
                val next = node.items.map { item ->
                    val nv = if (item is JsonNode.Obj || item is JsonNode.Arr) clampInvalidHammerPositions(item, counter) else item
                    if (nv !== item) changed = true
                    nv
                }
                if (changed) JsonNode.Arr(next) else node
            }
            else -> node
        }
    }

    private data class MapMutationResult(
        val file: LoadedSaveFile,
        val injected: Int,
        val upgraded: Int,
        val cleaned: Int
    )

    private fun mutateFlagsMap(
        file: LoadedSaveFile,
        mutator: (LinkedHashMap<String, JsonNode>) -> Triple<Int, Int, Int>
    ): MapMutationResult {
        val rootObj = file.root as? JsonNode.Obj ?: return MapMutationResult(file, 0, 0, 0)
        val dataObj = rootObj.entries["Data"] as? JsonNode.Obj ?: return MapMutationResult(file, 0, 0, 0)
        val flagsObj = dataObj.entries["Flags"] as? JsonNode.Obj ?: return MapMutationResult(file, 0, 0, 0)

        val mutableFlags = LinkedHashMap(flagsObj.entries)
        val (injected, upgraded, cleaned) = mutator(mutableFlags)
        if (injected == 0 && upgraded == 0 && cleaned == 0) {
            return MapMutationResult(file, 0, 0, 0)
        }
        val nextData = LinkedHashMap(dataObj.entries)
        nextData["Flags"] = JsonNode.Obj(mutableFlags)
        val nextRoot = LinkedHashMap(rootObj.entries)
        nextRoot["Data"] = JsonNode.Obj(nextData)
        return MapMutationResult(
            file = file.copy(root = JsonNode.Obj(nextRoot), isDirty = true),
            injected = injected,
            upgraded = upgraded,
            cleaned = cleaned
        )
    }

    private fun mutateWorkOrderGroupsMap(
        file: LoadedSaveFile,
        mutator: (LinkedHashMap<String, JsonNode>) -> Triple<Int, Int, Int>
    ): MapMutationResult {
        val rootObj = file.root as? JsonNode.Obj ?: return MapMutationResult(file, 0, 0, 0)
        val dataObj = rootObj.entries["Data"] as? JsonNode.Obj ?: return MapMutationResult(file, 0, 0, 0)
        val groupsObj = dataObj.entries["UnlockedWorkOrderGroups"] as? JsonNode.Obj
            ?: return MapMutationResult(file, 0, 0, 0)

        val mutableGroups = LinkedHashMap(groupsObj.entries)
        val (injected, upgraded, cleaned) = mutator(mutableGroups)
        if (injected == 0 && upgraded == 0 && cleaned == 0) {
            return MapMutationResult(file, 0, 0, 0)
        }
        val nextData = LinkedHashMap(dataObj.entries)
        nextData["UnlockedWorkOrderGroups"] = JsonNode.Obj(mutableGroups)
        val nextRoot = LinkedHashMap(rootObj.entries)
        nextRoot["Data"] = JsonNode.Obj(nextData)
        return MapMutationResult(
            file = file.copy(root = JsonNode.Obj(nextRoot), isDirty = true),
            injected = injected,
            upgraded = upgraded,
            cleaned = cleaned
        )
    }

    private fun applyGenericCatalogAcrossFiles(
        files: List<LoadedSaveFile>,
        catalog: List<CatalogEntry>,
        emptyArrayKeyHints: List<String>,
        isUpgradeCatalog: Boolean
    ): CatalogMutationResult {
        var injectedTotal = 0
        var upgradedTotal = 0

        val updatedFiles = files.map { file ->
            if (H3vrSaveInspector.isProtectedFromAutoEdit(file.relativePath) ||
                H3vrSaveInspector.isFlagsFile(file) ||
                H3vrSaveInspector.isWorkOrdersFile(file)
            ) {
                return@map file
            }
            val counter = MutationCounter()
            val nextRoot = transformNode(
                node = file.root,
                parentKey = file.displayName.substringBefore('.'),
                catalog = catalog,
                emptyArrayKeyHints = emptyArrayKeyHints,
                isUpgradeCatalog = isUpgradeCatalog,
                counter = counter,
                depth = 0
            )
            if (counter.injected > 0 || counter.upgraded > 0) {
                injectedTotal += counter.injected
                upgradedTotal += counter.upgraded
                file.copy(root = nextRoot, isDirty = true)
            } else {
                file
            }
        }

        return CatalogMutationResult(
            updatedFiles = updatedFiles,
            injectedCount = injectedTotal,
            upgradedCount = upgradedTotal
        )
    }

    private class MutationCounter(var injected: Int = 0, var upgraded: Int = 0, var cleaned: Int = 0)

    private fun transformNode(
        node: JsonNode,
        parentKey: String,
        catalog: List<CatalogEntry>,
        emptyArrayKeyHints: List<String>,
        isUpgradeCatalog: Boolean,
        counter: MutationCounter,
        depth: Int
    ): JsonNode {
        if (depth > 12) return node
        if (H3vrSaveInspector.isSettingsOrComfortKey(parentKey)) return node

        return when (node) {
            is JsonNode.Arr -> {
                transformArray(node, parentKey, catalog, emptyArrayKeyHints, isUpgradeCatalog, counter, depth)
            }
            is JsonNode.Obj -> {
                transformObject(node, parentKey, catalog, emptyArrayKeyHints, isUpgradeCatalog, counter, depth)
            }
            else -> node
        }
    }

    private fun transformArray(
        arr: JsonNode.Arr,
        parentKey: String,
        catalog: List<CatalogEntry>,
        emptyArrayKeyHints: List<String>,
        isUpgradeCatalog: Boolean,
        counter: MutationCounter,
        depth: Int
    ): JsonNode {
        if (arr.items.all { it is JsonNode.Str }) {
            val existingStrings = arr.items.map { (it as JsonNode.Str).value }
            val matchedPairs = existingStrings.mapNotNull { str ->
                findMatchingCatalogEntry(str, catalog)?.let { str to it }
            }

            val parentLower = parentKey.lowercase(Locale.US)
            val parentTokens = H3vrSaveInspector.tokenize(parentKey)
            val keyMatchesEmptyHint = emptyArrayKeyHints.any { hint ->
                hint in parentTokens || (hint.length > 5 && parentLower.contains(hint))
            }

            if (matchedPairs.isNotEmpty() || (existingStrings.isEmpty() && keyMatchesEmptyHint && !isUpgradeCatalog)) {
                val style = matchedPairs.firstOrNull()?.let { (sample, entry) ->
                    inferStyle(sample, entry)
                } ?: DetectedStyle(prefix = "", suffix = "", casing = WordCasing.PASCAL)

                val existingMatchedCanonicals = matchedPairs.map { it.second.displayName }.toMutableSet()
                val existingLowerSet = existingStrings.map { it.lowercase(Locale.US) }.toMutableSet()
                val updatedItems = arr.items.toMutableList()

                for (entry in catalog) {
                    if (entry.displayName in existingMatchedCanonicals) continue
                    val formatted = formatWithStyle(entry, style)
                    if (existingLowerSet.add(formatted.lowercase(Locale.US))) {
                        updatedItems.add(JsonNode.Str(formatted))
                        counter.injected++
                    }
                }
                return JsonNode.Arr(updatedItems)
            }
            return arr
        }

        if (arr.items.isNotEmpty() && arr.items.all { it is JsonNode.Obj }) {
            val objs = arr.items.map { it as JsonNode.Obj }
            val descriptorKey = findCommonDescriptorKey(objs)
            if (descriptorKey != null) {
                val matchedObjs = objs.mapNotNull { obj ->
                    val rawId = (obj.entries[descriptorKey] as? JsonNode.Str)?.value ?: return@mapNotNull null
                    findMatchingCatalogEntry(rawId, catalog)?.let { Triple(obj, rawId, it) }
                }
                if (matchedObjs.isNotEmpty()) {
                    val templateTriple = matchedObjs.first()
                    val style = inferStyle(templateTriple.second, templateTriple.third)
                    val matchedNames = matchedObjs.map { it.third.displayName }.toMutableSet()
                    val updatedList = objs.map { obj ->
                        val rawId = (obj.entries[descriptorKey] as? JsonNode.Str)?.value
                        val entry = rawId?.let { findMatchingCatalogEntry(it, catalog) }
                        if (entry != null) {
                            upgradeExistingObjectEntry(obj, entry, isUpgradeCatalog, counter)
                        } else {
                            obj
                        }
                    }.toMutableList()

                    for (entry in catalog) {
                        if (entry.displayName in matchedNames) continue
                        val cloned = buildClonedObjectEntry(
                            template = templateTriple.first,
                            descriptorKey = descriptorKey,
                            formattedId = formatWithStyle(entry, style),
                            entry = entry,
                            isUpgradeCatalog = isUpgradeCatalog
                        )
                        updatedList.add(cloned)
                        counter.injected++
                    }
                    return JsonNode.Arr(updatedList)
                }
            }
        }

        var changed = false
        val newItems = arr.items.map { item ->
            val next = transformNode(item, parentKey, catalog, emptyArrayKeyHints, isUpgradeCatalog, counter, depth + 1)
            if (next !== item) changed = true
            next
        }
        return if (changed) JsonNode.Arr(newItems) else arr
    }

    private fun transformObject(
        obj: JsonNode.Obj,
        parentKey: String,
        catalog: List<CatalogEntry>,
        emptyArrayKeyHints: List<String>,
        isUpgradeCatalog: Boolean,
        counter: MutationCounter,
        depth: Int
    ): JsonNode {
        val nextEntries = LinkedHashMap<String, JsonNode>(obj.entries.size)
        var anyChildChanged = false
        for ((k, v) in obj.entries) {
            if (H3vrSaveInspector.isSettingsOrComfortKey(k)) {
                nextEntries[k] = v
                continue
            }
            val nextVal = transformNode(v, k, catalog, emptyArrayKeyHints, isUpgradeCatalog, counter, depth + 1)
            if (nextVal !== v) anyChildChanged = true
            nextEntries[k] = nextVal
        }

        val matchedKeys = nextEntries.entries.mapNotNull { (k, v) ->
            if (v !is JsonNode.Bool && v !is JsonNode.Num) return@mapNotNull null
            findMatchingCatalogEntry(k, catalog)?.let { Triple(k, v, it) }
        }

        if (matchedKeys.isNotEmpty()) {
            val sample = matchedKeys.first()
            val style = inferStyle(sample.first, sample.third)
            val matchedCanonicals = matchedKeys.map { it.third.displayName }.toMutableSet()

            for ((existingKey, existingVal, entry) in matchedKeys) {
                when (existingVal) {
                    is JsonNode.Bool -> {
                        val inverted = H3vrSaveInspector.isNegativeSenseBoolKey(existingKey)
                        val desired = !inverted
                        if (existingVal.value != desired) {
                            nextEntries[existingKey] = JsonNode.Bool(desired)
                            counter.upgraded++
                            anyChildChanged = true
                        }
                    }
                    is JsonNode.Num -> {
                        val currentLong = existingVal.asLongOrNull() ?: 0L
                        val target = if (isUpgradeCatalog) maxOf(entry.defaultMaxTier, currentLong) else maxOf(1L, currentLong)
                        if (currentLong < target) {
                            nextEntries[existingKey] = JsonNode.Num.ofLong(target)
                            counter.upgraded++
                            anyChildChanged = true
                        }
                    }
                    else -> Unit
                }
            }

            val sampleIsBool = sample.second is JsonNode.Bool
            for (entry in catalog) {
                if (entry.displayName in matchedCanonicals) continue
                val formattedKey = formatWithStyle(entry, style)
                if (nextEntries.keys.none { it.equals(formattedKey, ignoreCase = true) }) {
                    val valueNode: JsonNode = if (sampleIsBool) {
                        JsonNode.Bool(true)
                    } else {
                        JsonNode.Num.ofLong(if (isUpgradeCatalog) entry.defaultMaxTier else 1L)
                    }
                    nextEntries[formattedKey] = valueNode
                    counter.injected++
                    anyChildChanged = true
                }
            }
        }

        return if (anyChildChanged) JsonNode.Obj(nextEntries) else obj
    }

    private fun upgradeExistingObjectEntry(
        obj: JsonNode.Obj,
        entry: CatalogEntry,
        isUpgradeCatalog: Boolean,
        counter: MutationCounter
    ): JsonNode.Obj {
        val next = LinkedHashMap(obj.entries)
        var modified = false
        for ((k, v) in obj.entries) {
            val kl = k.lowercase(Locale.US)
            when (v) {
                is JsonNode.Bool -> {
                    if (kl in listOf("unlocked", "isunlocked", "enabled", "available", "owned", "purchased", "rescued", "active", "islocked", "locked", "underconstruction")) {
                        val desired = !H3vrSaveInspector.isNegativeSenseBoolKey(k)
                        if (v.value != desired) {
                            next[k] = JsonNode.Bool(desired)
                            modified = true
                        }
                    }
                }
                is JsonNode.Num -> {
                    if (isUpgradeCatalog && kl in listOf("level", "tier", "rank", "upgradelevel", "stage", "value", "current", "count")) {
                        val current = v.asLongOrNull() ?: 0L
                        val target = maxOf(entry.defaultMaxTier, current)
                        if (current < target) {
                            next[k] = JsonNode.Num.ofLong(target)
                            modified = true
                        }
                    }
                }
                else -> Unit
            }
        }
        if (modified) counter.upgraded++
        return if (modified) JsonNode.Obj(next) else obj
    }

    private fun buildClonedObjectEntry(
        template: JsonNode.Obj,
        descriptorKey: String,
        formattedId: String,
        entry: CatalogEntry,
        isUpgradeCatalog: Boolean
    ): JsonNode.Obj {
        val next = LinkedHashMap<String, JsonNode>(template.entries.size)
        for ((k, v) in template.entries) {
            val kl = k.lowercase(Locale.US)
            next[k] = when {
                k == descriptorKey -> JsonNode.Str(formattedId)
                v is JsonNode.Bool && kl in listOf("unlocked", "isunlocked", "enabled", "available", "owned", "purchased", "rescued", "active", "islocked", "locked", "underconstruction") -> {
                    JsonNode.Bool(!H3vrSaveInspector.isNegativeSenseBoolKey(k))
                }
                v is JsonNode.Num && isUpgradeCatalog && kl in listOf("level", "tier", "rank", "upgradelevel", "stage", "value", "current", "count") -> {
                    JsonNode.Num.ofLong(entry.defaultMaxTier)
                }
                else -> v
            }
        }
        return JsonNode.Obj(next)
    }

    private fun findCommonDescriptorKey(objs: List<JsonNode.Obj>): String? {
        val candidates = listOf(
            "id", "name", "key", "type", "merchantid", "allyid", "traderid",
            "levelid", "sceneid", "mapid", "upgradeid"
        )
        val first = objs.firstOrNull() ?: return null
        return first.entries.keys.firstOrNull { k ->
            k.lowercase(Locale.US) in candidates && first.entries[k] is JsonNode.Str
        }
    }

    private fun findMatchingCatalogEntry(rawIdentifier: String, catalog: List<CatalogEntry>): CatalogEntry? {
        val stripped = rawIdentifier.lowercase(Locale.US).replace(Regex("[^a-z0-9]"), "")
        val tokens = H3vrSaveInspector.tokenize(rawIdentifier)
        for (entry in catalog) {
            val compactCanonical = entry.words.joinToString("").lowercase(Locale.US)
            if (stripped == compactCanonical || stripped.endsWith(compactCanonical)) {
                return entry
            }
            val canonicalLowerWords = entry.words.map { it.lowercase(Locale.US) }
            if (canonicalLowerWords.size >= 2 && canonicalLowerWords.all { it in tokens }) {
                return entry
            }
            if (entry.matchTokens.any { token ->
                    val clean = token.replace("_", "")
                    if (clean == "habs") {
                        stripped == "habs" || stripped.endsWith("habs") || "habs" in tokens
                    } else {
                        stripped == clean || stripped.endsWith(clean) || (clean.length >= 6 && stripped.contains(clean)) || clean in tokens
                    }
                }
            ) {
                return entry
            }
        }
        return null
    }

    private fun inferStyle(sample: String, matchedEntry: CatalogEntry): DetectedStyle {
        val sampleLower = sample.lowercase(Locale.US)
        val dropMeat = matchedEntry.words.size >= 2 &&
            matchedEntry.words.last().equals("Meat", ignoreCase = true) &&
            !sampleLower.contains("meat")

        val effectiveWords = if (dropMeat) matchedEntry.words.dropLast(1) else matchedEntry.words
        val firstWordLower = effectiveWords.first().lowercase(Locale.US)
        val lastWordLower = effectiveWords.last().lowercase(Locale.US)

        val startIdx = sampleLower.indexOf(firstWordLower)
        val endIdx = sampleLower.lastIndexOf(lastWordLower)

        val prefix = if (startIdx > 0) sample.substring(0, startIdx) else ""
        val suffix = if (endIdx >= 0 && endIdx + lastWordLower.length < sample.length) {
            sample.substring(endIdx + lastWordLower.length)
        } else {
            ""
        }

        val core = if (startIdx >= 0 && endIdx >= startIdx && endIdx + lastWordLower.length <= sample.length) {
            sample.substring(startIdx, endIdx + lastWordLower.length)
        } else {
            sample
        }

        val casing = when {
            core.contains('_') && core == core.uppercase(Locale.US) -> WordCasing.SNAKE_UPPER
            core.contains('_') -> WordCasing.SNAKE_LOWER
            core.contains('-') -> WordCasing.KEBAB_LOWER
            core.contains(' ') -> WordCasing.TITLE_SPACE
            core.isNotEmpty() && core[0].isUpperCase() -> WordCasing.PASCAL
            core.any { it.isUpperCase() } -> WordCasing.CAMEL
            else -> WordCasing.LOWER_COMPACT
        }

        return DetectedStyle(
            prefix = prefix,
            suffix = suffix,
            casing = casing,
            dropTrailingMeatWord = dropMeat
        )
    }

    private fun formatWithStyle(entry: CatalogEntry, style: DetectedStyle): String {
        val words = if (style.dropTrailingMeatWord && entry.words.size >= 2 && entry.words.last().equals("Meat", ignoreCase = true)) {
            entry.words.dropLast(1)
        } else {
            entry.words
        }
        val body = when (style.casing) {
            WordCasing.PASCAL -> words.joinToString("") { w ->
                w.replaceFirstChar { it.titlecase(Locale.US) }
            }
            WordCasing.CAMEL -> words.mapIndexed { idx, w ->
                if (idx == 0) w.lowercase(Locale.US)
                else w.replaceFirstChar { it.titlecase(Locale.US) }
            }.joinToString("")
            WordCasing.SNAKE_LOWER -> words.joinToString("_") { it.lowercase(Locale.US) }
            WordCasing.SNAKE_UPPER -> words.joinToString("_") { it.uppercase(Locale.US) }
            WordCasing.KEBAB_LOWER -> words.joinToString("-") { it.lowercase(Locale.US) }
            WordCasing.TITLE_SPACE -> words.joinToString(" ") { w ->
                w.replaceFirstChar { it.titlecase(Locale.US) }
            }
            WordCasing.LOWER_COMPACT -> words.joinToString("") { it.lowercase(Locale.US) }
        }
        return "${style.prefix}$body${style.suffix}"
    }
}
