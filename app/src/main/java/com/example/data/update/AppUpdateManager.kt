package com.example.data.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.example.BuildConfig
import com.example.data.codec.JsonAstCodec
import com.example.data.codec.JsonNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import javax.net.ssl.HttpsURLConnection

data class ReleaseInfo(
    val versionCode: Int,
    val versionName: String,
    val sha: String,
    val apkUrl: String,
    val sha256: String,
    val sizeBytes: Long,
    val publishedAt: String,
    val notes: String
)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data class UpToDate(val checkedVersionName: String) : UpdateState
    data class UpdateAvailable(val release: ReleaseInfo) : UpdateState
    data class Downloading(
        val release: ReleaseInfo,
        val progress: Float,
        val downloadedBytes: Long,
        val totalBytes: Long
    ) : UpdateState
    data class ReadyToInstall(
        val release: ReleaseInfo,
        val apkFilePath: String,
        val needsInstallPermission: Boolean,
        val canUseShizukuInstall: Boolean = false
    ) : UpdateState
    data class Installing(val release: ReleaseInfo) : UpdateState
    data class Error(val message: String, val release: ReleaseInfo? = null) : UpdateState
}

/**
 * Checks GitHub Releases for newer VendOS Editor builds, verifies download integrity via SHA-256,
 * and supports both 1-tap Shizuku `pm install -r -d` (ideal for Meta Quest Horizon OS) and
 * Android's system PackageInstaller via FileProvider.
 */
class AppUpdateManager(private val context: Context) {

    fun defaultRepoSlug(): String = normalizeRepoSlug(BuildConfig.UPDATE_REPO).orEmpty()

    fun currentVersionCode(): Int = BuildConfig.VERSION_CODE

    fun currentVersionName(): String = BuildConfig.VERSION_NAME

    fun currentBuildSha(): String = BuildConfig.BUILD_SHA

    fun canRequestPackageInstalls(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun buildUnknownSourcesSettingsIntent(): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } else {
            Intent(Settings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun buildAppDetailsSettingsIntent(): Intent {
        return Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun buildInstallApkIntent(apkFile: File): Intent {
        val updatesDir = ensureUpdatesDir()
        val canonicalDir = updatesDir.canonicalPath
        val canonicalFile = apkFile.canonicalPath
        require(canonicalFile.startsWith(canonicalDir + File.separator)) {
            "Refusing to install APK outside updates cache directory."
        }
        val contentUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(contentUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    suspend fun checkForUpdate(repoInput: String): UpdateState = withContext(Dispatchers.IO) {
        val slug = normalizeRepoSlug(repoInput)
            ?: return@withContext UpdateState.Error(
                "Enter a valid GitHub repository (owner/repo) to check for updates."
            )

        val cacheBust = System.currentTimeMillis()
        var lastError: String? = null

        // 1. Try direct cache-busted manifest URLs first (zero GitHub API rate-limit usage)
        val directCandidates = listOf(
            "https://github.com/$slug/releases/latest/download/version.json?t=$cacheBust",
            "https://github.com/$slug/releases/download/latest/version.json?t=$cacheBust"
        )
        for (url in directCandidates) {
            try {
                val manifestBytes = fetchSmallHttpsPayload(url, MAX_MANIFEST_BYTES)
                val manifestText = manifestBytes.toString(StandardCharsets.UTF_8)
                val release = parseVersionManifest(manifestText, slug)
                if (release != null) {
                    return@withContext evaluateRelease(release)
                }
            } catch (_: HttpNotFoundException) {
                // Fall through to next candidate / GitHub REST API
            } catch (e: Exception) {
                lastError = e.message
            }
        }

        // 2. Fallback to GitHub Releases REST API (handles any release tag name, prereleases, or APK-only releases)
        val apiCandidates = listOf(
            "https://api.github.com/repos/$slug/releases/latest",
            "https://api.github.com/repos/$slug/releases?per_page=5"
        )
        for (apiUrl in apiCandidates) {
            try {
                val apiBytes = fetchSmallHttpsPayload(
                    url = apiUrl,
                    maxBytes = MAX_API_BYTES,
                    acceptHeader = "application/vnd.github+json"
                )
                val apiText = apiBytes.toString(StandardCharsets.UTF_8)
                val parsed = parseGitHubReleaseApiPayload(apiText, slug)
                if (parsed != null) {
                    // If the release has a version.json asset, fetch it for exact versionCode + SHA-256
                    val manifestRelease = parsed.manifestUrl?.let { mUrl ->
                        runCatching {
                            val sep = if (mUrl.contains('?')) '&' else '?'
                            val mBytes = fetchSmallHttpsPayload("$mUrl${sep}t=$cacheBust", MAX_MANIFEST_BYTES)
                            parseVersionManifest(mBytes.toString(StandardCharsets.UTF_8), slug)
                        }.getOrNull()
                    }
                    val effective = manifestRelease ?: parsed.fallbackRelease
                    if (effective != null) {
                        return@withContext evaluateRelease(effective)
                    }
                }
            } catch (_: HttpNotFoundException) {
                // Try next API endpoint
            } catch (e: Exception) {
                lastError = e.message
            }
        }

        UpdateState.Error(
            lastError ?: "No GitHub Release with an APK found yet on $slug. Run the Build VendOS Editor APK workflow once."
        )
    }

    private fun evaluateRelease(release: ReleaseInfo): UpdateState {
        return if (isNewerRelease(
                remote = release,
                localVersionCode = currentVersionCode(),
                localSha = currentBuildSha()
            )
        ) {
            UpdateState.UpdateAvailable(release)
        } else {
            UpdateState.UpToDate(currentVersionName())
        }
    }

    suspend fun downloadAndVerifyApk(
        release: ReleaseInfo,
        onProgress: (progress: Float, downloaded: Long, total: Long) -> Unit
    ): File = withContext(Dispatchers.IO) {
        require(isAllowedUpdateUrl(release.apkUrl)) {
            "Blocked untrusted APK download URL (${extractHost(release.apkUrl)})."
        }

        val updatesDir = ensureUpdatesDir()
        val tempFile = File(updatesDir, "VendOS-Editor-update.apk.tmp")
        val finalFile = File(updatesDir, "VendOS-Editor-update.apk")
        if (tempFile.exists()) tempFile.delete()

        val conn = openVerifiedHttpsConnection(release.apkUrl)
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IOException("Download failed with HTTP $code.")
            }

            val contentLength = conn.contentLengthLong.takeIf { it > 0L } ?: release.sizeBytes
            if (contentLength > MAX_APK_BYTES) {
                throw IOException("APK exceeds maximum allowed update size.")
            }

            val digest = MessageDigest.getInstance("SHA-256")
            var downloaded = 0L
            var firstTwoBytesRead = 0
            val headerBytes = ByteArray(2)

            conn.inputStream.use { input ->
                FileOutputStream(tempFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    var lastEmit = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        if (firstTwoBytesRead < 2) {
                            val toCopy = minOf(2 - firstTwoBytesRead, read)
                            System.arraycopy(buffer, 0, headerBytes, firstTwoBytesRead, toCopy)
                            firstTwoBytesRead += toCopy
                        }
                        downloaded += read
                        if (downloaded > MAX_APK_BYTES) {
                            throw IOException("APK download exceeded safety size limit.")
                        }
                        digest.update(buffer, 0, read)
                        output.write(buffer, 0, read)

                        val now = System.currentTimeMillis()
                        if (now - lastEmit >= 120L || (contentLength > 0L && downloaded >= contentLength)) {
                            lastEmit = now
                            val fraction = if (contentLength > 0L) {
                                (downloaded.toFloat() / contentLength.toFloat()).coerceIn(0f, 1f)
                            } else {
                                -1f
                            }
                            onProgress(fraction, downloaded, contentLength)
                        }
                    }
                    output.flush()
                }
            }

            if (firstTwoBytesRead < 2 || headerBytes[0] != 0x50.toByte() || headerBytes[1] != 0x4B.toByte()) {
                tempFile.delete()
                throw IOException("Downloaded file is not a valid APK archive.")
            }

            val computedSha256 = digest.digest().joinToString("") { "%02x".format(it) }
            val expectedSha256 = release.sha256.trim().lowercase(Locale.US)
            if (expectedSha256.isNotEmpty() && computedSha256 != expectedSha256) {
                tempFile.delete()
                throw IOException("APK SHA-256 checksum mismatch. Try checking for updates again.")
            }

            if (finalFile.exists()) finalFile.delete()
            if (!tempFile.renameTo(finalFile)) {
                tempFile.copyTo(finalFile, overwrite = true)
                tempFile.delete()
            }
            onProgress(1f, downloaded, maxOf(contentLength, downloaded))
            finalFile
        } catch (e: Exception) {
            if (tempFile.exists()) tempFile.delete()
            throw e
        } finally {
            conn.disconnect()
        }
    }

    fun cleanupCachedUpdateApk() {
        val updatesDir = File(context.cacheDir, "updates")
        if (updatesDir.exists()) {
            updatesDir.listFiles()?.forEach { it.delete() }
        }
    }

    private fun ensureUpdatesDir(): File {
        val dir = File(context.cacheDir, "updates")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun fetchSmallHttpsPayload(
        url: String,
        maxBytes: Int,
        acceptHeader: String = "*/*"
    ): ByteArray {
        val conn = openVerifiedHttpsConnection(url, acceptHeader = acceptHeader)
        try {
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_NOT_FOUND) {
                throw HttpNotFoundException("HTTP 404 for $url")
            }
            if (code !in 200..299) {
                throw IOException("GitHub returned HTTP $code.")
            }
            val baos = ByteArrayOutputStream()
            conn.inputStream.use { input ->
                val buf = ByteArray(4096)
                var total = 0
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > maxBytes) {
                        throw IOException("Update response exceeded maximum allowed size.")
                    }
                    baos.write(buf, 0, read)
                }
            }
            return baos.toByteArray()
        } finally {
            conn.disconnect()
        }
    }

    private fun openVerifiedHttpsConnection(
        initialUrl: String,
        maxRedirects: Int = 8,
        acceptHeader: String = "*/*"
    ): HttpsURLConnection {
        var currentUrl = initialUrl
        for (hop in 0..maxRedirects) {
            require(isAllowedUpdateUrl(currentUrl)) {
                "Blocked redirect to untrusted host: ${extractHost(currentUrl)}"
            }
            val conn = (URL(currentUrl).openConnection() as? HttpsURLConnection)
                ?: throw IOException("HTTPS connection required for updates.")
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            conn.useCaches = false
            conn.setRequestProperty("User-Agent", "VendOS-Editor/${BuildConfig.VERSION_NAME}")
            conn.setRequestProperty("Accept", acceptHeader)
            conn.setRequestProperty("Cache-Control", "no-cache")
            conn.connect()

            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val location = conn.getHeaderField("Location")?.trim()
                conn.disconnect()
                if (location.isNullOrBlank()) {
                    throw IOException("Received redirect without Location header.")
                }
                currentUrl = if (location.startsWith("https://", ignoreCase = true) ||
                    location.startsWith("http://", ignoreCase = true)
                ) {
                    location
                } else {
                    URI(currentUrl).resolve(location).toString()
                }
                continue
            }
            return conn
        }
        throw IOException("Too many redirects while contacting GitHub.")
    }

    private class HttpNotFoundException(message: String) : IOException(message)

    internal data class ParsedGitHubApiRelease(
        val manifestUrl: String?,
        val fallbackRelease: ReleaseInfo?
    )

    companion object {
        private const val MAX_MANIFEST_BYTES = 256 * 1024
        private const val MAX_API_BYTES = 1024 * 1024
        private const val MAX_APK_BYTES = 150L * 1024L * 1024L
        private val REPO_SLUG_REGEX = Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")
        private val ALLOWED_EXACT_HOSTS = setOf(
            "github.com",
            "api.github.com",
            "objects.githubusercontent.com",
            "release-assets.githubusercontent.com",
            "github-releases.githubusercontent.com",
            "raw.githubusercontent.com",
            "codeload.github.com"
        )

        fun normalizeRepoSlug(raw: String?): String? {
            if (raw.isNullOrBlank()) return null
            var cleaned = raw.trim()
                .removePrefix("https://github.com/")
                .removePrefix("http://github.com/")
                .removePrefix("github.com/")
                .removeSuffix(".git")
                .trim('/')
            val parts = cleaned.split('/')
            if (parts.size >= 2) {
                cleaned = "${parts[0]}/${parts[1]}"
            }
            if (!REPO_SLUG_REGEX.matches(cleaned)) return null
            if (cleaned.contains("..")) return null
            return cleaned
        }

        private fun extractHost(urlString: String): String {
            return runCatching { URL(urlString).host.orEmpty() }.getOrDefault("invalid-url")
        }

        fun isAllowedUpdateUrl(urlString: String): Boolean {
            return try {
                val url = URL(urlString)
                if (!url.protocol.equals("https", ignoreCase = true)) return false
                if (!url.userInfo.isNullOrEmpty()) return false
                if (url.port != -1 && url.port != 443) return false
                val host = url.host?.lowercase(Locale.US) ?: return false
                host in ALLOWED_EXACT_HOSTS ||
                    host.endsWith(".github.com") ||
                    host.endsWith(".githubusercontent.com") ||
                    host.endsWith(".githubassets.com") ||
                    (host.startsWith("github-production-release-asset") && host.endsWith(".amazonaws.com")) ||
                    (host.startsWith("github-releases") && host.endsWith(".amazonaws.com")) ||
                    host.endsWith(".blob.core.windows.net")
            } catch (_: Exception) {
                false
            }
        }

        fun parseVersionManifest(jsonText: String, repoSlug: String): ReleaseInfo? {
            return try {
                val root = JsonAstCodec.parse(jsonText) as? JsonNode.Obj ?: return null
                val versionCode = (root.entries["versionCode"] as? JsonNode.Num)?.asLongOrNull()?.toInt()
                    ?: return null
                val versionName = (root.entries["versionName"] as? JsonNode.Str)?.value?.trim()
                    ?.takeIf { it.isNotEmpty() } ?: "1.0.$versionCode"
                val sha = (root.entries["sha"] as? JsonNode.Str)?.value?.trim().orEmpty()
                val rawApkUrl = (root.entries["apkUrl"] as? JsonNode.Str)?.value?.trim().orEmpty()
                val fallbackApkUrl = "https://github.com/$repoSlug/releases/download/latest/VendOS-Editor.apk"
                val apkUrl = if (rawApkUrl.isNotEmpty() && isAllowedUpdateUrl(rawApkUrl)) {
                    rawApkUrl
                } else {
                    fallbackApkUrl
                }
                val sha256 = (root.entries["sha256"] as? JsonNode.Str)?.value?.trim().orEmpty()
                val sizeBytes = (root.entries["sizeBytes"] as? JsonNode.Num)?.asLongOrNull() ?: 0L
                val publishedAt = (root.entries["publishedAt"] as? JsonNode.Str)?.value?.trim().orEmpty()
                val notes = (root.entries["notes"] as? JsonNode.Str)?.value?.trim().orEmpty()

                ReleaseInfo(
                    versionCode = versionCode,
                    versionName = versionName,
                    sha = sha,
                    apkUrl = apkUrl,
                    sha256 = sha256,
                    sizeBytes = sizeBytes,
                    publishedAt = publishedAt,
                    notes = notes
                )
            } catch (_: Exception) {
                null
            }
        }

        internal fun parseGitHubReleaseApiPayload(jsonText: String, repoSlug: String): ParsedGitHubApiRelease? {
            return try {
                val root = JsonAstCodec.parse(jsonText)
                val releaseObjs: List<JsonNode.Obj> = when (root) {
                    is JsonNode.Obj -> listOf(root)
                    is JsonNode.Arr -> root.items.filterIsInstance<JsonNode.Obj>()
                    else -> emptyList()
                }
                for (relObj in releaseObjs) {
                    val isDraft = (relObj.entries["draft"] as? JsonNode.Bool)?.value == true
                    if (isDraft) continue
                    val assets = (relObj.entries["assets"] as? JsonNode.Arr)?.items
                        ?.filterIsInstance<JsonNode.Obj>().orEmpty()

                    val manifestAsset = assets.firstOrNull {
                        ((it.entries["name"] as? JsonNode.Str)?.value).equals("version.json", ignoreCase = true)
                    }
                    val manifestUrl = (manifestAsset?.entries?.get("browser_download_url") as? JsonNode.Str)?.value
                        ?.takeIf { isAllowedUpdateUrl(it) }

                    val apkAsset = assets.firstOrNull {
                        ((it.entries["name"] as? JsonNode.Str)?.value)?.endsWith(".apk", ignoreCase = true) == true
                    }
                    val apkUrl = (apkAsset?.entries?.get("browser_download_url") as? JsonNode.Str)?.value
                        ?.takeIf { isAllowedUpdateUrl(it) }

                    if (manifestUrl == null && apkUrl == null) continue

                    val fallbackRelease = if (apkUrl != null) {
                        val name = (relObj.entries["name"] as? JsonNode.Str)?.value?.trim().orEmpty()
                        val tag = (relObj.entries["tag_name"] as? JsonNode.Str)?.value?.trim().orEmpty()
                        val publishedAt = (apkAsset.entries["updated_at"] as? JsonNode.Str)?.value
                            ?: (relObj.entries["published_at"] as? JsonNode.Str)?.value.orEmpty()
                        val sizeBytes = (apkAsset.entries["size"] as? JsonNode.Num)?.asLongOrNull() ?: 0L
                        val notes = (relObj.entries["body"] as? JsonNode.Str)?.value?.trim().orEmpty()
                        val extractedVersion = Regex("v?(\\d+\\.\\d+\\.(\\d+))").find("$name $tag")
                        val versionName = extractedVersion?.groupValues?.getOrNull(1) ?: tag.ifBlank { "latest" }
                        val buildNum = extractedVersion?.groupValues?.getOrNull(2)?.toIntOrNull()
                        val versionCode = if (buildNum != null) 100 + buildNum else Int.MAX_VALUE
                        val assetIdSha = (apkAsset.entries["id"] as? JsonNode.Num)?.asLongOrNull()?.toString()
                            ?: publishedAt
                        ReleaseInfo(
                            versionCode = versionCode,
                            versionName = versionName,
                            sha = assetIdSha,
                            apkUrl = apkUrl,
                            sha256 = "",
                            sizeBytes = sizeBytes,
                            publishedAt = publishedAt,
                            notes = notes.ifBlank { "GitHub Release ($repoSlug)" }
                        )
                    } else {
                        null
                    }
                    return ParsedGitHubApiRelease(manifestUrl = manifestUrl, fallbackRelease = fallbackRelease)
                }
                null
            } catch (_: Exception) {
                null
            }
        }

        fun isNewerRelease(
            remote: ReleaseInfo,
            localVersionCode: Int,
            localSha: String
        ): Boolean {
            if (remote.versionCode > localVersionCode) return true
            if (remote.versionCode == localVersionCode &&
                localSha.isNotBlank() &&
                remote.sha.isNotBlank() &&
                !remote.sha.equals(localSha, ignoreCase = true)
            ) {
                return true
            }
            return false
        }
    }
}
