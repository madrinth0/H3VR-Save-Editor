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
    val upgradedCount: Int
)

/**
 * Schema-adaptive H3VR2 progression catalog & injector.
 *
 * H3VR2 often omits locked or level-0 items from save arrays/dictionaries (e.g., locked HUB
 * Allies like Fashion Meat, locked Facility Freeplay levels like Warehouses/Hubs/Stilts/Bridge,
 * or unpurchased UPGRADR upgrades like Inventory Capacity / Meat Capacity).
 *
 * This helper learns the exact naming style (prefix, suffix, casing, and value representation)
 * directly from the sibling entries already inside the user's save files, then injects missing
 * catalog entries and raises existing tiers to their real in-game caps — while strictly skipping
 * all CONFIGUR / VR settings files.
 */
object H3vrCatalog {

    val HUB_ALLIES: List<CatalogEntry> = listOf(
        CatalogEntry("Starter Meat", listOf("Starter", "Meat"), setOf("startermeat", "starter")),
        CatalogEntry("Fashion Meat", listOf("Fashion", "Meat"), setOf("fashionmeat", "fashion")),
        CatalogEntry("Pocket Meat", listOf("Pocket", "Meat"), setOf("pocketmeat", "pocket")),
        CatalogEntry("Canned Meat", listOf("Canned", "Meat"), setOf("cannedmeat", "canned")),
        CatalogEntry("Hoarding Meat", listOf("Hoarding", "Meat"), setOf("hoardingmeat", "hoarding"))
    )

    val FACILITY_FREEPLAY_LEVELS: List<CatalogEntry> = listOf(
        CatalogEntry("Upper Reach", listOf("Upper", "Reach"), setOf("upperreach", "upper_reach")),
        CatalogEntry("Offices", listOf("Offices"), setOf("offices", "office")),
        CatalogEntry("Warehouses", listOf("Warehouses"), setOf("warehouses", "warehouse")),
        CatalogEntry("Hubs", listOf("Hubs"), setOf("hubs")),
        CatalogEntry("Stilts", listOf("Stilts"), setOf("stilts", "stilt")),
        CatalogEntry("Bridge", listOf("Bridge"), setOf("bridge"))
    )

    val UPGRADR_ECONOMY_UPGRADES: List<CatalogEntry> = listOf(
        CatalogEntry("Extract Capacity", listOf("Extract", "Capacity"), setOf("extractcapacity", "extractioncapacity"), defaultMaxTier = 10L),
        CatalogEntry("Inventory Capacity", listOf("Inventory", "Capacity"), setOf("inventorycapacity"), defaultMaxTier = 5L),
        CatalogEntry("Meat Capacity", listOf("Meat", "Capacity"), setOf("meatcapacity"), defaultMaxTier = 10L),
        CatalogEntry("Mustard Capacity", listOf("Mustard", "Capacity"), setOf("mustardcapacity"), defaultMaxTier = 10L),
        CatalogEntry("Metal Capacity", listOf("Metal", "Capacity"), setOf("metalcapacity"), defaultMaxTier = 10L),
        CatalogEntry("Recycler Efficiency", listOf("Recycler", "Efficiency"), setOf("recyclerefficiency", "recyclrefficiency"), defaultMaxTier = 10L)
    )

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
        return applyCatalogAcrossFiles(
            files = files,
            catalog = HUB_ALLIES,
            emptyArrayKeyHints = listOf("allies", "ally", "merchants", "merchant", "traders", "trader", "hubmerchants", "huballies", "unlockedallies", "unlockedmerchants"),
            isUpgradeCatalog = false
        )
    }

    fun injectAllFreeplayLevels(files: List<LoadedSaveFile>): CatalogMutationResult {
        return applyCatalogAcrossFiles(
            files = files,
            catalog = FACILITY_FREEPLAY_LEVELS,
            emptyArrayKeyHints = listOf("freeplay", "freeplaylevels", "freeplaymaps", "freeplayscenes", "unlockedlevels", "unlockedscenes", "unlockedmaps", "facilitylevels"),
            isUpgradeCatalog = false
        )
    }

    fun injectAndMaxUpgradrUpgrades(files: List<LoadedSaveFile>): CatalogMutationResult {
        return applyCatalogAcrossFiles(
            files = files,
            catalog = UPGRADR_ECONOMY_UPGRADES,
            emptyArrayKeyHints = listOf("upgrades", "upgradr", "economyupgrades", "facilityupgrades", "hubupgrades"),
            isUpgradeCatalog = true
        )
    }

    fun repairVrTurning(
        files: List<LoadedSaveFile>,
        diagnostic: TurningIssueDiagnostic,
        targetTurnMode: Long,
        resetComfortToggles: Boolean
    ): List<LoadedSaveFile> {
        return files.map { file ->
            if (file.relativePath != diagnostic.fileRelativePath) return@map file
            var nextRoot = JsonAstCodec.setAtPath(
                file.root,
                diagnostic.turnModePath,
                JsonNode.Num.ofLong(targetTurnMode)
            )
            if (resetComfortToggles) {
                for ((_, flagPath) in diagnostic.suspiciousComfortFlags) {
                    nextRoot = JsonAstCodec.setAtPath(nextRoot, flagPath, JsonNode.Bool(false))
                }
            }
            file.copy(root = nextRoot, isDirty = true)
        }
    }

    private fun applyCatalogAcrossFiles(
        files: List<LoadedSaveFile>,
        catalog: List<CatalogEntry>,
        emptyArrayKeyHints: List<String>,
        isUpgradeCatalog: Boolean
    ): CatalogMutationResult {
        var injectedTotal = 0
        var upgradedTotal = 0

        val updatedFiles = files.map { file ->
            if (H3vrSaveInspector.isSettingsOrConfigFile(file.relativePath)) {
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

    private class MutationCounter(var injected: Int = 0, var upgraded: Int = 0)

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
        // Case 1: Array of Strings (e.g. ["UpperReach", "Offices"] or ["StarterMeat", "PocketMeat"])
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

            // Only inject into an array if it already holds at least one sibling from this catalog,
            // OR it is an empty string array whose key explicitly names this catalog.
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

        // Case 2: Array of Objects (e.g. [{"Id": "StarterMeat", "Unlocked": true}] or [{"Id": "ExtractCapacity", "Level": 5}])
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

        // Otherwise recurse into child containers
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
        // First recurse into children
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

        // Next check if this object itself is a sparse map of catalog entries
        // e.g. {"StarterMeat": true, "PocketMeat": true} or {"ExtractCapacity": 5}
        val matchedKeys = nextEntries.entries.mapNotNull { (k, v) ->
            if (v !is JsonNode.Bool && v !is JsonNode.Num) return@mapNotNull null
            findMatchingCatalogEntry(k, catalog)?.let { Triple(k, v, it) }
        }

        if (matchedKeys.isNotEmpty()) {
            val sample = matchedKeys.first()
            val style = inferStyle(sample.first, sample.third)
            val matchedCanonicals = matchedKeys.map { it.third.displayName }.toMutableSet()

            // First ensure all matched existing keys are unlocked / maxed to real cap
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

            // Then inject missing catalog siblings in the exact same style and value type!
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
            // Match multi-word entries when all canonical words appear in tokens
            val canonicalLowerWords = entry.words.map { it.lowercase(Locale.US) }
            if (canonicalLowerWords.size >= 2 && canonicalLowerWords.all { it in tokens }) {
                return entry
            }
            // Match single-word entries or explicit match tokens (avoid overly loose match on "hubs")
            if (entry.matchTokens.any { token ->
                    val clean = token.replace("_", "")
                    if (clean == "hubs") {
                        stripped == "hubs" || stripped.endsWith("hubs") || "hubs" in tokens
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
