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
}
