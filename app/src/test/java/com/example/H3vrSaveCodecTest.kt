package com.example

import com.example.data.codec.DetectedUnlockField
import com.example.data.codec.GzipJsonCodec
import com.example.data.codec.H3vrSaveInspector
import com.example.data.codec.JsonAstCodec
import com.example.data.codec.JsonNode
import com.example.data.codec.JsonPath
import com.example.data.codec.LoadedSaveFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class H3vrSaveCodecTest {

    @Test
    fun gzipRoundTripPreservesKeyOrderAndUnknownFields() {
        val originalJson = """
            {
              "FormatVersion": 3,
              "ATMBalance": 2450,
              "VendOSResources": {
                "Meat": 120,
                "Metal": 85,
                "Mustard": 42
              },
              "UntouchedPhysicsVector": { "x": 1.25, "y": -0.5, "z": 10.0 },
              "UnknownFutureBlob": [true, null, "keep_me"]
            }
        """.trimIndent()

        val initialNode = JsonAstCodec.parse(originalJson)
        val gzBytes = GzipJsonCodec.encode(initialNode, compressAsGzip = true, pretty = false)
        assertTrue(GzipJsonCodec.isGzipped(gzBytes))

        val decoded = GzipJsonCodec.decode(gzBytes)
        assertTrue(decoded.wasGzipped)

        val mutated = JsonAstCodec.setAtPath(
            decoded.root,
            JsonPath.ROOT.child("ATMBalance"),
            JsonNode.Num.ofLong(99999L)
        )
        val reEncoded = GzipJsonCodec.encode(mutated, compressAsGzip = true, pretty = false)
        val reDecoded = GzipJsonCodec.decode(reEncoded)

        val obj = reDecoded.root as JsonNode.Obj
        assertEquals(
            listOf("FormatVersion", "ATMBalance", "VendOSResources", "UntouchedPhysicsVector", "UnknownFutureBlob"),
            obj.entries.keys.toList()
        )
        assertEquals("99999", (obj.entries["ATMBalance"] as JsonNode.Num).raw)
        val vec = obj.entries["UntouchedPhysicsVector"] as JsonNode.Obj
        assertEquals("1.25", (vec.entries["x"] as JsonNode.Num).raw)
        assertFalse((vec.entries["x"] as JsonNode.Num).isIntegral)
        assertEquals(3, (obj.entries["UnknownFutureBlob"] as JsonNode.Arr).items.size)
    }

    @Test
    fun inspectorDetectsEconomyProgressionMerchantsLoadoutsAndSpawnr() {
        val economyJson = """
            {
              "Money": 500,
              "Resources": {
                "Meat": 15,
                "Metal": 30,
                "Mustard": 10
              }
            }
        """.trimIndent()

        val hubJson = """
            {
              "PlayerXP": 1400,
              "HubMerchants": {
                "AmmoVendorUnlocked": true,
                "GunsmithTier": 2
              },
              "UnlockedLoadouts": ["StarterKit", "Sentry"],
              "SpawnRRecipes": ["Mag_9mm", "Med_Hotdog"]
            }
        """.trimIndent()

        val econRoot = JsonAstCodec.parse(economyJson)
        val hubRoot = JsonAstCodec.parse(hubJson)

        val files = listOf(
            LoadedSaveFile(
                relativePath = "footlong.base/Economy.json.gz",
                displayName = "Economy.json.gz",
                documentUriString = "content://test/economy",
                root = econRoot,
                originalRoot = econRoot,
                isGzipped = true,
                rawByteSize = 90,
                decodedTextSize = economyJson.length,
                originalPrettyPrinted = true
            ),
            LoadedSaveFile(
                relativePath = "footlong.base/HubProgression.json.gz",
                displayName = "HubProgression.json.gz",
                documentUriString = "content://test/hub",
                root = hubRoot,
                originalRoot = hubRoot,
                isGzipped = true,
                rawByteSize = 140,
                decodedTextSize = hubJson.length,
                originalPrettyPrinted = true
            )
        )

        val inspected = H3vrSaveInspector.inspect(files)
        assertEquals(1, inspected.currencies.size)
        assertEquals(500.0, inspected.currencies.first().value, 0.01)
        assertEquals(3, inspected.resources.size)
        assertEquals(1, inspected.progression.size)
        assertEquals(1400.0, inspected.progression.first().value, 0.01)
        assertEquals(2, inspected.merchants.size)
        assertTrue(inspected.merchants.any { it is DetectedUnlockField.BoolToggle && it.unlocked })
        assertTrue(inspected.merchants.any { it is DetectedUnlockField.TierLevel && it.level == 2L })
        assertEquals(1, inspected.loadouts.size)
        assertEquals(listOf("StarterKit", "Sentry"), (inspected.loadouts.first() as DetectedUnlockField.StringList).entries)
        assertEquals(1, inspected.spawnrRecipes.size)
        assertEquals(listOf("Mag_9mm", "Med_Hotdog"), (inspected.spawnrRecipes.first() as DetectedUnlockField.StringList).entries)
    }

    @Test
    fun inspectorDetectsFreeplayUpgradesPurchasesAndGameProgress() {
        val progressJson = """
            {
              "Squoins": 4200,
              "FreeplayScenes": {
                "IndoorRange": true,
                "GrillhouseXL": false,
                "ProvingGrounds": false
              },
              "UnlockedFreeplayMaps": ["Friendly45", "ArizonaRange"],
              "FacilityUpgrades": {
                "RecyclerEfficiency": 2,
                "VaultStorageSlots": 3,
                "BenchAutoLoader": false
              },
              "PurchasedItems": ["M1911_Modern", "Optic_Holo"],
              "OwnedGear": {
                "TacticalVestPurchased": false
              },
              "StoryProgress": {
                "IntroTutorialCompleted": false,
                "RangeCertificationCleared": false,
                "CampaignChapter": 1
              },
              "MiscSecretSwitch": false
            }
        """.trimIndent()

        val root = JsonAstCodec.parse(progressJson)
        val file = LoadedSaveFile(
            relativePath = "footlong.base/PlayerSave.json.gz",
            displayName = "PlayerSave.json.gz",
            documentUriString = "shizuku:///test/PlayerSave.json.gz",
            root = root,
            originalRoot = root,
            isGzipped = true,
            rawByteSize = 250,
            decodedTextSize = progressJson.length,
            originalPrettyPrinted = true
        )

        val inspected = H3vrSaveInspector.inspect(listOf(file))

        // Squoins detected as currency
        assertEquals(1, inspected.currencies.size)
        assertEquals(4200.0, inspected.currencies.first().value, 0.01)

        // Freeplay levels: 3 scene toggles + 1 string list
        assertEquals(4, inspected.freeplayLevels.size)
        assertEquals(3, inspected.freeplayLevels.count { it is DetectedUnlockField.BoolToggle })
        assertEquals(1, inspected.freeplayLevels.count { it is DetectedUnlockField.StringList })

        // Upgrades: 2 numeric tiers + 1 bool toggle
        assertEquals(3, inspected.upgrades.size)
        assertEquals(2, inspected.upgrades.count { it is DetectedUnlockField.TierLevel })
        assertEquals(1, inspected.upgrades.count { it is DetectedUnlockField.BoolToggle })

        // Purchases: 1 string list + 1 bool toggle
        assertEquals(2, inspected.purchases.size)
        assertTrue(inspected.purchases.any { it is DetectedUnlockField.StringList && it.entries == listOf("M1911_Modern", "Optic_Holo") })
        assertTrue(inspected.purchases.any { it is DetectedUnlockField.BoolToggle && !it.unlocked })

        // Game Progress: 2 bool toggles + 1 chapter tier + MiscSecretSwitch (file hint isGameProgress because "PlayerSave")
        assertTrue(inspected.gameProgress.any { it is DetectedUnlockField.BoolToggle && it.label.contains("Tutorial") })
        assertTrue(inspected.gameProgress.any { it is DetectedUnlockField.BoolToggle && it.label.contains("Certification") })
        assertTrue(inspected.gameProgress.any { it is DetectedUnlockField.TierLevel && it.level == 1L })
        assertTrue(inspected.totalProgressFields >= 12)
    }

    @Test
    fun inspectorProtectsVrTurningAndConfigurSettingsAndDetectsBrokenTurnMode() {
        val configurJson = """
            {
              "TurnMode": 5,
              "TeleportMode": 1,
              "SmoothLocomotion": true,
              "TurnIncrement": 45,
              "CrouchToggle": true,
              "SprintToggle": true,
              "SeatedMode": true,
              "Vignette": false
            }
        """.trimIndent()

        val inlineProfileJson = """
            {
              "TurnMode": 1,
              "SeatedMode": false,
              "FreeplayUnlocked": false
            }
        """.trimIndent()

        val configRoot = JsonAstCodec.parse(configurJson)
        val profileRoot = JsonAstCodec.parse(inlineProfileJson)

        val files = listOf(
            LoadedSaveFile(
                relativePath = "footlong.base/ConfigurSettings.json.gz",
                displayName = "ConfigurSettings.json.gz",
                documentUriString = "shizuku:///test/ConfigurSettings.json.gz",
                root = configRoot,
                originalRoot = configRoot,
                isGzipped = true,
                rawByteSize = 120,
                decodedTextSize = configurJson.length,
                originalPrettyPrinted = true
            ),
            LoadedSaveFile(
                relativePath = "footlong.base/Profile.json.gz",
                displayName = "Profile.json.gz",
                documentUriString = "shizuku:///test/Profile.json.gz",
                root = profileRoot,
                originalRoot = profileRoot,
                isGzipped = true,
                rawByteSize = 90,
                decodedTextSize = inlineProfileJson.length,
                originalPrettyPrinted = true
            )
        )

        val inspected = H3vrSaveInspector.inspect(files)

        // Settings file must be counted as protected and yield zero unlock/resource fields
        assertEquals(1, inspected.protectedSettingsFileCount)
        assertEquals(1, inspected.freeplayLevels.size)
        assertEquals("Freeplay Unlocked", inspected.freeplayLevels.first().label)
        assertEquals(0, inspected.otherFlags.size)

        // Broken TurnMode == 5 must be surfaced as a read-only diagnostic and repairable
        val issue = inspected.turningIssue
        assertTrue(issue != null)
        assertEquals(5L, issue!!.currentTurnMode)
        assertEquals(3, issue.suspiciousComfortFlags.size)

        val repaired = com.example.data.codec.H3vrCatalog.repairVrTurning(
            files = files,
            diagnostic = issue,
            targetTurnMode = 1L,
            resetComfortToggles = true
        )
        val repairedConfig = repaired.first().root as JsonNode.Obj
        assertEquals("1", (repairedConfig.entries["TurnMode"] as JsonNode.Num).raw)
        assertEquals(false, (repairedConfig.entries["SeatedMode"] as JsonNode.Bool).value)
        assertEquals(false, (repairedConfig.entries["CrouchToggle"] as JsonNode.Bool).value)
        assertEquals(false, (repairedConfig.entries["SprintToggle"] as JsonNode.Bool).value)

        // After repair, turningIssue must be cleared
        assertEquals(null, H3vrSaveInspector.inspect(repaired).turningIssue)
    }

    @Test
    fun catalogInjectsFashionMeatFacilityLevelsAndMaxesUpgradrToRealCaps() {
        val saveJson = """
            {
              "Meat": 996499,
              "Mustard": 996499,
              "Metal": 996499,
              "UpgradrEconomy": {
                "ExtractCapacity": 5,
                "MeatCapacity": 0
              },
              "UnlockedAllies": ["StarterMeat", "PocketMeat", "CannedMeat"],
              "FreeplayLevels": ["facility_upper_reach", "facility_offices"]
            }
        """.trimIndent()

        val root = JsonAstCodec.parse(saveJson)
        val file = LoadedSaveFile(
            relativePath = "footlong.base/Progression.json.gz",
            displayName = "Progression.json.gz",
            documentUriString = "shizuku:///test/Progression.json.gz",
            root = root,
            originalRoot = root,
            isGzipped = true,
            rawByteSize = 200,
            decodedTextSize = saveJson.length,
            originalPrettyPrinted = true
        )

        // Verify MeatCapacity is classified as UPGRADE (max 10), NOT as a raw resource!
        val before = H3vrSaveInspector.inspect(listOf(file))
        assertEquals(3, before.resources.size)
        assertTrue(before.upgrades.any { it is DetectedUnlockField.TierLevel && it.label.contains("Meat Capacity") && it.maxSuggested == 10L })
        assertTrue(before.upgrades.any { it is DetectedUnlockField.TierLevel && it.label.contains("Extract Capacity") && it.maxSuggested == 10L })

        // Inject HUB Allies (including Fashion Meat & Hoarding Meat)
        val alliesRes = com.example.data.codec.H3vrCatalog.injectAllHubAllies(listOf(file))
        assertEquals(2, alliesRes.injectedCount)
        val afterAlliesObj = alliesRes.updatedFiles.first().root as JsonNode.Obj
        val alliesList = (afterAlliesObj.entries["UnlockedAllies"] as JsonNode.Arr).items.map { (it as JsonNode.Str).value }
        assertTrue("FashionMeat" in alliesList)
        assertTrue("HoardingMeat" in alliesList)
        assertEquals(5, alliesList.size)

        // Inject missing Facility Freeplay levels preserving snake_case + "facility_" prefix!
        val freeplayRes = com.example.data.codec.H3vrCatalog.injectAllFreeplayLevels(alliesRes.updatedFiles)
        assertEquals(5, freeplayRes.injectedCount)
        val afterFreeplayObj = freeplayRes.updatedFiles.first().root as JsonNode.Obj
        val freeplayList = (afterFreeplayObj.entries["FreeplayLevels"] as JsonNode.Arr).items.map { (it as JsonNode.Str).value }
        assertTrue("facility_infected_reach" in freeplayList)
        assertTrue("facility_warehouses" in freeplayList)
        assertTrue("facility_habs" in freeplayList)
        assertTrue("facility_stilts" in freeplayList)
        assertTrue("facility_bridge" in freeplayList)
        assertEquals(7, freeplayList.size)

        // Inject & max UPGRADR upgrades to 10/10 and 5/5!
        val upgradesRes = com.example.data.codec.H3vrCatalog.injectAndMaxUpgradrUpgrades(freeplayRes.updatedFiles)
        val afterUpgradesObj = (upgradesRes.updatedFiles.first().root as JsonNode.Obj).entries["UpgradrEconomy"] as JsonNode.Obj
        assertEquals("10", (afterUpgradesObj.entries["ExtractCapacity"] as JsonNode.Num).raw)
        assertEquals("5", (afterUpgradesObj.entries["InventoryCapacity"] as JsonNode.Num).raw)
        assertEquals("10", (afterUpgradesObj.entries["MeatCapacity"] as JsonNode.Num).raw)
        assertEquals("10", (afterUpgradesObj.entries["MustardCapacity"] as JsonNode.Num).raw)
        assertEquals("10", (afterUpgradesObj.entries["MetalCapacity"] as JsonNode.Num).raw)
        assertEquals("10", (afterUpgradesObj.entries["RecyclerEfficiency"] as JsonNode.Num).raw)
    }

    @Test
    fun realH3vr2SaveSchemaUnlocksStoresLevelsUpgradrRepairsSettingsAndProtectsRuntimeFiles() {
        val economyJson = """{"Version":0,"Data":{"Money":999999,"Meat":500,"Metal":500,"Mustard":500}}"""
        val experienceJson = """{"Version":0,"Data":{"Experience":999999}}"""
        val flagsJson = """
            {
              "Version": 0,
              "Data": {
                "Flags": {
                  "extref://footlong.base/FacilityFlag/DefaultCosmeticsGranted": 10,
                  "extref://footlong.base/FacilityFlag/LevelUnlock_Bunker_2_Offices": 999999,
                  "extref://footlong.base/FacilityFlag/BaseUpgrade/ExtractCapacity": 5,
                  "extref://footlong.base/FacilityFlag/BaseUpgrade/StoreA": 10,
                  "extref://footlong.base/FacilityFlag/LevelUnlock_Bunker_2_Hubs": 1
                }
              }
            }
        """.trimIndent()
        val workOrdersJson = """
            {
              "Version": 0,
              "Data": {
                "ObjectiveProgress": {
                  "extref://footlong.base/WorkOrderDefinition/wo_gatherSomeResources1_0": 999999
                },
                "ObjectiveProgressTarget": {
                  "extref://footlong.base/WorkOrderDefinition/wo_gatherSomeResources1_0": 999999,
                  "extref://footlong.base/WorkOrderProcTemplate/WOT_DataFashion_0": 1
                },
                "UnlockedWorkOrderGroups": {
                  "extref://footlong.base/ID_Foremeat": 0,
                  "extref://footlong.base/ID_CannedMeat": 0,
                  "extref://footlong.base/ID_StarterMeat": 999999,
                  "extref://footlong.base/ID_FashionMeat": 1
                }
              }
            }
        """.trimIndent()
        val settingsJson = """
            {
              "Version": 0,
              "Data": {
                "Settings": {
                  "smoothLocomotion": true,
                  "teleportMode": 5,
                  "turnMode": 2,
                  "crouchToggle": true,
                  "smoothMoveMode": 5,
                  "sprintToggle": true,
                  "seatedMode": true
                }
              }
            }
        """.trimIndent()
        val inventoryJson = """
            {
              "Version": 0,
              "Data": {
                "InventoryPages": [
                  {
                    "gridSize": [12, 8],
                    "items": [
                      {
                        "contents": {
                          "Objects": [
                            {
                              "ItemDef": "extref://footlong.base/Modern1911",
                              "Components": [
                                {
                                  "Id": "SelfLoadingFirearm",
                                  "State": { "FCG": { "MaxReachedHammerPos": 10.0 } }
                                }
                              ]
                            }
                          ]
                        }
                      }
                    ]
                  }
                ]
              }
            }
        """.trimIndent()
        val playStatsJson = """
            {
              "Version": 0,
              "Data": {
                "Kills": { "extref://footlong.base/WeenieBot_Meathack": 999999 },
                "FacilityCampaignStats": { "DeployCount": 10 }
              }
            }
        """.trimIndent()
        val runHistoryJson = """
            {
              "Version": 0,
              "Data": {
                "Runs": [
                  { "depthBiome": 10, "depthLevel": 999999, "died": true, "score": 999999 }
                ]
              }
            }
        """.trimIndent()

        fun makeFile(name: String, json: String): LoadedSaveFile {
            val root = JsonAstCodec.parse(json)
            return LoadedSaveFile(
                relativePath = "footlong.base/$name",
                displayName = name,
                documentUriString = "shizuku:///test/$name",
                root = root,
                originalRoot = root,
                isGzipped = true,
                rawByteSize = json.length,
                decodedTextSize = json.length,
                originalPrettyPrinted = false
            )
        }

        val files = listOf(
            makeFile("Economy.json.gz", economyJson),
            makeFile("Experience.json.gz", experienceJson),
            makeFile("Flags.json.gz", flagsJson),
            makeFile("WorkOrders.json.gz", workOrdersJson),
            makeFile("Settings.json.gz", settingsJson),
            makeFile("Inventory.json.gz", inventoryJson),
            makeFile("PlayStats.json.gz", playStatsJson),
            makeFile("FacilityRunHistory.json.gz", runHistoryJson)
        )

        val inspected = H3vrSaveInspector.inspect(files)

        // 1. Verify exact Economy/Experience parsing & strict protection of Settings + Inventory/PlayStats/RunHistory
        assertEquals(1, inspected.currencies.size)
        assertEquals(3, inspected.resources.size)
        assertEquals(1, inspected.progression.size)
        assertEquals(1, inspected.protectedSettingsFileCount)
        assertEquals(3, inspected.protectedRuntimeFileCount)
        assertTrue(inspected.corruptedValueCount > 0)

        // 2. Verify Settings.json.gz diagnostic catches teleportMode=5 and smoothMoveMode=5 even when turnMode=2!
        val vrIssue = inspected.turningIssue
        assertTrue(vrIssue != null)
        assertEquals(2, vrIssue!!.invalidLocomotionFields.size)
        assertEquals(3, vrIssue.suspiciousComfortFlags.size)

        val afterRepair = com.example.data.codec.H3vrCatalog.repairVrTurning(
            files = files,
            diagnostic = vrIssue,
            targetTurnMode = 1L,
            resetComfortToggles = true
        )
        val repairedSettings = ((afterRepair.first { it.displayName == "Settings.json.gz" }.root as JsonNode.Obj)
            .entries["Data"] as JsonNode.Obj).entries["Settings"] as JsonNode.Obj
        assertEquals("1", (repairedSettings.entries["turnMode"] as JsonNode.Num).raw)
        assertEquals("1", (repairedSettings.entries["teleportMode"] as JsonNode.Num).raw)
        assertEquals("1", (repairedSettings.entries["smoothMoveMode"] as JsonNode.Num).raw)
        assertEquals(false, (repairedSettings.entries["seatedMode"] as JsonNode.Bool).value)
        assertEquals(false, (repairedSettings.entries["crouchToggle"] as JsonNode.Bool).value)
        assertEquals(false, (repairedSettings.entries["sprintToggle"] as JsonNode.Bool).value)
        assertEquals(null, H3vrSaveInspector.inspect(afterRepair).turningIssue)

        // 3. Verify HUB Allies injector writes clean StoreA..StoreE + DefaultCosmeticsGranted in Flags.json.gz (without speculative spam keys) AND unlocks WorkOrderGroups!
        val afterAllies = com.example.data.codec.H3vrCatalog.injectAllHubAllies(afterRepair)
        val flagsAfterAllies = ((afterAllies.updatedFiles.first { it.displayName == "Flags.json.gz" }.root as JsonNode.Obj)
            .entries["Data"] as JsonNode.Obj).entries["Flags"] as JsonNode.Obj
        assertTrue(flagsAfterAllies.entries.containsKey("extref://footlong.base/FacilityFlag/BaseUpgrade/StoreB"))
        assertTrue(flagsAfterAllies.entries.containsKey("extref://footlong.base/FacilityFlag/BaseUpgrade/StoreE"))
        assertTrue(flagsAfterAllies.entries.containsKey("extref://footlong.base/FacilityFlag/DefaultCosmeticsGranted"))
        assertFalse(flagsAfterAllies.entries.containsKey("extref://footlong.base/FacilityFlag/BaseUpgrade/StoreF"))
        assertFalse(flagsAfterAllies.entries.containsKey("extref://footlong.base/FacilityFlag/AllyUnlock_FashionMeat"))
        assertFalse(flagsAfterAllies.entries.containsKey("extref://footlong.base/FacilityFlag/StoreUnlock_FashionMeat"))
        val woGroups = ((afterAllies.updatedFiles.first { it.displayName == "WorkOrders.json.gz" }.root as JsonNode.Obj)
            .entries["Data"] as JsonNode.Obj).entries["UnlockedWorkOrderGroups"] as JsonNode.Obj
        assertEquals("1", (woGroups.entries["extref://footlong.base/ID_Foremeat"] as JsonNode.Num).raw)
        assertEquals("1", (woGroups.entries["extref://footlong.base/ID_CannedMeat"] as JsonNode.Num).raw)
        assertEquals("1", (woGroups.entries["extref://footlong.base/ID_StarterMeat"] as JsonNode.Num).raw)
        assertEquals("1", (woGroups.entries["extref://footlong.base/ID_FashionMeat"] as JsonNode.Num).raw)

        // 4. Verify Freeplay injector removes bogus LevelUnlock_Bunker_2_Hubs, normalizes Offices 999999->1, and injects clean Bunker 1/3/4/5/6!
        val afterLevels = com.example.data.codec.H3vrCatalog.injectAllFreeplayLevels(afterAllies.updatedFiles)
        val flagsAfterLevels = ((afterLevels.updatedFiles.first { it.displayName == "Flags.json.gz" }.root as JsonNode.Obj)
            .entries["Data"] as JsonNode.Obj).entries["Flags"] as JsonNode.Obj
        assertFalse(flagsAfterLevels.entries.containsKey("extref://footlong.base/FacilityFlag/LevelUnlock_Bunker_2_Hubs"))
        assertFalse(flagsAfterLevels.entries.containsKey("extref://footlong.base/FacilityFlag/LevelUnlock_Bunker_1A_InfectedReach"))
        assertEquals("1", (flagsAfterLevels.entries["extref://footlong.base/FacilityFlag/LevelUnlock_Bunker_1_UpperReach"] as JsonNode.Num).raw)
        assertEquals("1", (flagsAfterLevels.entries["extref://footlong.base/FacilityFlag/LevelUnlock_Bunker_2_Offices"] as JsonNode.Num).raw)
        assertEquals("1", (flagsAfterLevels.entries["extref://footlong.base/FacilityFlag/LevelUnlock_Bunker_3_Warehouses"] as JsonNode.Num).raw)
        assertEquals("1", (flagsAfterLevels.entries["extref://footlong.base/FacilityFlag/LevelUnlock_Bunker_4_Habs"] as JsonNode.Num).raw)
        assertEquals("1", (flagsAfterLevels.entries["extref://footlong.base/FacilityFlag/LevelUnlock_Bunker_5_Stilts"] as JsonNode.Num).raw)
        assertEquals("1", (flagsAfterLevels.entries["extref://footlong.base/FacilityFlag/LevelUnlock_Bunker_6_Bridge"] as JsonNode.Num).raw)

        // 5. Verify UPGRADR injector maxes ExtractCapacity=10, InventoryCapacity=5, etc.
        val afterUpgrades = com.example.data.codec.H3vrCatalog.injectAndMaxUpgradrUpgrades(afterLevels.updatedFiles)
        val flagsAfterUpgrades = ((afterUpgrades.updatedFiles.first { it.displayName == "Flags.json.gz" }.root as JsonNode.Obj)
            .entries["Data"] as JsonNode.Obj).entries["Flags"] as JsonNode.Obj
        assertEquals("10", (flagsAfterUpgrades.entries["extref://footlong.base/FacilityFlag/BaseUpgrade/ExtractCapacity"] as JsonNode.Num).raw)
        assertEquals("5", (flagsAfterUpgrades.entries["extref://footlong.base/FacilityFlag/BaseUpgrade/InventoryCapacity"] as JsonNode.Num).raw)

        // 6. Verify Sanitizer cleans remaining 999999 WorkOrder targets, MaxReachedHammerPos=10.0, and RunHistory!
        val afterSanitize = com.example.data.codec.H3vrCatalog.sanitizeCorruptedSaveValues(afterUpgrades.updatedFiles)
        assertTrue(afterSanitize.cleanedCount > 0)
        assertEquals(0, H3vrSaveInspector.inspect(afterSanitize.updatedFiles).corruptedValueCount)

        // 7. Verify PlayStats.json.gz was NEVER mutated by any unlock or sanitizer!
        val playStatsOriginal = files.first { it.displayName == "PlayStats.json.gz" }.root
        val playStatsFinal = afterSanitize.updatedFiles.first { it.displayName == "PlayStats.json.gz" }.root
        assertTrue(playStatsOriginal === playStatsFinal)
    }

    @Test
    fun sanitizerRepairsInt32OverflowsAndStripsLegacySpamFlagsAndProtectsParentFiles() {
        val overflowEconomy = """{"Version":0,"Data":{"Money":9999999999,"Meat":-50,"Metal":500,"Mustard":3000000000}}"""
        val overflowXp = """{"Version":0,"Data":{"Experience":99999999999}}"""
        val spamFlags = """
            {
              "Version": 0,
              "Data": {
                "Flags": {
                  "extref://footlong.base/FacilityFlag/BaseUpgrade/StoreA": 1,
                  "extref://footlong.base/FacilityFlag/BaseUpgrade/StoreB": 1,
                  "extref://footlong.base/FacilityFlag/BaseUpgrade/StoreF": 1,
                  "extref://footlong.base/FacilityFlag/AllyUnlock_FashionMeat": 1,
                  "extref://footlong.base/FacilityFlag/HubAlly/FashionMeat": 1,
                  "extref://footlong.base/FacilityFlag/LevelUnlock_Bunker_1A_InfectedReach": 1,
                  "extref://footlong.base/FacilityFlag/LevelUnlock_Bunker_2_Offices": 1
                }
              }
            }
        """.trimIndent()
        val parentGlobal = """{"Version":0,"Data":{"ProfilesUnlocked":false}}"""

        fun makeFile(relPath: String, name: String, json: String): LoadedSaveFile {
            val root = JsonAstCodec.parse(json)
            return LoadedSaveFile(
                relativePath = relPath,
                displayName = name,
                documentUriString = "shizuku:///test/$name",
                root = root,
                originalRoot = root,
                isGzipped = true,
                rawByteSize = json.length,
                decodedTextSize = json.length,
                originalPrettyPrinted = false
            )
        }

        val files = listOf(
            makeFile("footlong.base/Economy.json.gz", "Economy.json.gz", overflowEconomy),
            makeFile("footlong.base/Experience.json.gz", "Experience.json.gz", overflowXp),
            makeFile("footlong.base/Flags.json.gz", "Flags.json.gz", spamFlags),
            makeFile("../GlobalProfiles.json.gz", "GlobalProfiles.json.gz", parentGlobal)
        )

        // Parent SaveData/ sibling files must be strictly protected from auto-edit
        assertTrue(H3vrSaveInspector.isProtectedFromAutoEdit("../GlobalProfiles.json.gz"))
        val inspectedBefore = H3vrSaveInspector.inspect(files)
        assertEquals(1, inspectedBefore.protectedRuntimeFileCount)
        assertEquals(8, inspectedBefore.corruptedValueCount)

        // Sanitizer fixes Int32 overflows (>2B), negative resources, and strips all 4 legacy spam flags
        val sanitized = com.example.data.codec.H3vrCatalog.sanitizeCorruptedSaveValues(files)
        assertEquals(8, sanitized.cleanedCount)
        assertEquals(0, H3vrSaveInspector.inspect(sanitized.updatedFiles).corruptedValueCount)

        val econData = ((sanitized.updatedFiles[0].root as JsonNode.Obj).entries["Data"] as JsonNode.Obj).entries
        assertEquals("999999", (econData["Money"] as JsonNode.Num).raw)
        assertEquals("0", (econData["Meat"] as JsonNode.Num).raw)
        assertEquals("500", (econData["Metal"] as JsonNode.Num).raw)
        assertEquals("999999", (econData["Mustard"] as JsonNode.Num).raw)

        val xpData = ((sanitized.updatedFiles[1].root as JsonNode.Obj).entries["Data"] as JsonNode.Obj).entries
        assertEquals("999999", (xpData["Experience"] as JsonNode.Num).raw)

        val cleanedFlags = ((sanitized.updatedFiles[2].root as JsonNode.Obj).entries["Data"] as JsonNode.Obj)
            .entries["Flags"] as JsonNode.Obj
        assertTrue(cleanedFlags.entries.containsKey("extref://footlong.base/FacilityFlag/BaseUpgrade/StoreA"))
        assertTrue(cleanedFlags.entries.containsKey("extref://footlong.base/FacilityFlag/BaseUpgrade/StoreB"))
        assertTrue(cleanedFlags.entries.containsKey("extref://footlong.base/FacilityFlag/LevelUnlock_Bunker_2_Offices"))
        assertFalse(cleanedFlags.entries.containsKey("extref://footlong.base/FacilityFlag/BaseUpgrade/StoreF"))
        assertFalse(cleanedFlags.entries.containsKey("extref://footlong.base/FacilityFlag/AllyUnlock_FashionMeat"))
        assertFalse(cleanedFlags.entries.containsKey("extref://footlong.base/FacilityFlag/HubAlly/FashionMeat"))
        assertFalse(cleanedFlags.entries.containsKey("extref://footlong.base/FacilityFlag/LevelUnlock_Bunker_1A_InfectedReach"))
    }
}


