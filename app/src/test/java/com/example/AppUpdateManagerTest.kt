package com.example

import com.example.data.update.AppUpdateManager
import com.example.data.update.ReleaseInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateManagerTest {

    @Test
    fun allowlistAcceptsGitHubAndReleaseCdnRedirectsAndRejectsUntrustedHosts() {
        assertTrue(AppUpdateManager.isAllowedUpdateUrl("https://github.com/owner/repo/releases/latest/download/version.json"))
        assertTrue(AppUpdateManager.isAllowedUpdateUrl("https://api.github.com/repos/owner/repo/releases/latest"))
        assertTrue(AppUpdateManager.isAllowedUpdateUrl("https://objects.githubusercontent.com/github-production-release-asset-2e65be/12345/VendOS-Editor.apk"))
        assertTrue(AppUpdateManager.isAllowedUpdateUrl("https://release-assets.githubusercontent.com/github-production-release-asset/VendOS-Editor.apk"))
        assertTrue(AppUpdateManager.isAllowedUpdateUrl("https://github-production-release-asset-2e65be.s3.amazonaws.com/12345/VendOS-Editor.apk?X-Amz-Signature=abc"))
        assertTrue(AppUpdateManager.isAllowedUpdateUrl("https://github-releases.s3.amazonaws.com/asset/VendOS-Editor.apk"))
        assertTrue(AppUpdateManager.isAllowedUpdateUrl("https://ghreleaseassets.blob.core.windows.net/assets/VendOS-Editor.apk"))

        assertFalse(AppUpdateManager.isAllowedUpdateUrl("http://github.com/owner/repo/releases/download/latest/VendOS-Editor.apk"))
        assertFalse(AppUpdateManager.isAllowedUpdateUrl("https://evil.example.com/VendOS-Editor.apk"))
        assertFalse(AppUpdateManager.isAllowedUpdateUrl("https://github.com.evil.com/VendOS-Editor.apk"))
        assertFalse(AppUpdateManager.isAllowedUpdateUrl("https://user:pass@github.com/owner/repo/VendOS-Editor.apk"))
        assertFalse(AppUpdateManager.isAllowedUpdateUrl("https://github.com:8443/owner/repo/VendOS-Editor.apk"))
    }

    @Test
    fun normalizeRepoSlugHandlesFullUrlsAndRejectsInvalidPaths() {
        assertEquals("owner/vendos-editor", AppUpdateManager.normalizeRepoSlug("https://github.com/owner/vendos-editor.git"))
        assertEquals("owner/vendos-editor", AppUpdateManager.normalizeRepoSlug("github.com/owner/vendos-editor/releases"))
        assertEquals("owner/vendos-editor", AppUpdateManager.normalizeRepoSlug("  owner/vendos-editor/  "))
        assertNull(AppUpdateManager.normalizeRepoSlug("owner/../secret"))
        assertNull(AppUpdateManager.normalizeRepoSlug("not-a-slug"))
        assertNull(AppUpdateManager.normalizeRepoSlug(""))
    }

    @Test
    fun parseGitHubReleaseApiPayloadFindsManifestAndFallbackApkAndSkipsDrafts() {
        val apiJson = """
            [
              {
                "draft": true,
                "tag_name": "v9.9.9",
                "assets": [
                  { "name": "VendOS-Editor.apk", "browser_download_url": "https://github.com/me/repo/releases/download/v9.9.9/VendOS-Editor.apk", "size": 1234 }
                ]
              },
              {
                "draft": false,
                "tag_name": "latest",
                "name": "VendOS Editor v1.0.42",
                "body": "Auto-update fix",
                "published_at": "2026-12-05T06:00:00Z",
                "assets": [
                  {
                    "id": 9911,
                    "name": "version.json",
                    "browser_download_url": "https://github.com/me/repo/releases/download/latest/version.json",
                    "size": 310
                  },
                  {
                    "id": 9912,
                    "name": "VendOS-Editor.apk",
                    "browser_download_url": "https://github.com/me/repo/releases/download/latest/VendOS-Editor.apk",
                    "size": 14500000,
                    "updated_at": "2026-12-05T06:01:00Z"
                  }
                ]
              }
            ]
        """.trimIndent()

        val parsed = AppUpdateManager.parseGitHubReleaseApiPayload(apiJson, "me/repo")
        assertNotNull(parsed)
        assertEquals(
            "https://github.com/me/repo/releases/download/latest/version.json",
            parsed!!.manifestUrl
        )
        val fallback = parsed.fallbackRelease
        assertNotNull(fallback)
        assertEquals(142, fallback!!.versionCode)
        assertEquals("1.0.42", fallback.versionName)
        assertEquals(14500000L, fallback.sizeBytes)
        assertEquals("https://github.com/me/repo/releases/download/latest/VendOS-Editor.apk", fallback.apkUrl)
    }

    @Test
    fun parseVersionManifestAndCompareVersions() {
        val manifestJson = """
            {
              "versionCode": 115,
              "versionName": "1.0.15",
              "sha": "abcdef1",
              "apkUrl": "https://github.com/me/repo/releases/download/latest/VendOS-Editor.apk",
              "sha256": "0123456789abcdef",
              "sizeBytes": 12345678,
              "publishedAt": "2026-12-05T06:00:00Z",
              "notes": "Fix Quest updates"
            }
        """.trimIndent()

        val release = AppUpdateManager.parseVersionManifest(manifestJson, "me/repo")
        assertNotNull(release)
        assertEquals(115, release!!.versionCode)
        assertEquals("1.0.15", release.versionName)
        assertEquals("abcdef1", release.sha)

        assertTrue(AppUpdateManager.isNewerRelease(release, localVersionCode = 114, localSha = "abcdef1"))
        assertTrue(AppUpdateManager.isNewerRelease(release, localVersionCode = 115, localSha = "1111111"))
        assertFalse(AppUpdateManager.isNewerRelease(release, localVersionCode = 115, localSha = "abcdef1"))
        assertFalse(AppUpdateManager.isNewerRelease(release, localVersionCode = 116, localSha = "1111111"))

        val sameBuildNoSha = ReleaseInfo(115, "1.0.15", "", release.apkUrl, "", 0L, "", "")
        assertFalse(AppUpdateManager.isNewerRelease(sameBuildNoSha, localVersionCode = 115, localSha = "abcdef1"))
    }
}
