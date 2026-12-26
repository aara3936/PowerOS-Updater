package com.poweros.admin

import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.encodeUtf8
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

sealed class PublishResult {
    data class Success(
        val message: String,
        val release: Release,
        val commitSha: String = "",
        val updatedManifestJson: String = ""
    ) : PublishResult()
    data class Error(val message: String) : PublishResult()
}

sealed class ApiOpResult<out T> {
    data class Success<T>(val data: T, val message: String = "", val commitSha: String = "") : ApiOpResult<T>()
    data class Error(val message: String, val httpCode: Int = 0) : ApiOpResult<Nothing>()
}

data class AssetCheckResult(
    val isReachable: Boolean,
    val httpCode: Int,
    val contentLengthBytes: Long,
    val formattedSize: String,
    val message: String,
    val latencyMs: Long
)

data class RepoHealthResult(
    val repoName: String,
    val isPrivate: Boolean,
    val defaultBranch: String,
    val canPush: Boolean,
    val rateLimitRemaining: Int,
    val rateLimitTotal: Int,
    val latencyMs: Long,
    val manifestSha: String
)

data class ManifestValidationIssue(
    val severity: String, // "ERROR" or "WARN"
    val message: String
)

data class AdminApiLog(
    val timestamp: String,
    val method: String,
    val target: String,
    val statusCode: Int,
    val latencyMs: Long,
    val summary: String
)

class ReleasePublisher(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .cache(null)
        .build(),
    private val gson: Gson = GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create(),
    private val apiBaseUrl: String = GITHUB_API_BASE,
    private val rawBaseUrl: String = GITHUB_RAW_BASE
) {

    companion object {
        private const val TAG = "ReleasePublisher"
        const val DEFAULT_REPO = "aara3936/PowerOS-Updater"
        const val DEFAULT_BRANCH = "main"
        const val UPDATER_JSON_PATH = "updater.json"
        const val GITHUB_API_BASE = "https://api.github.com"
        const val GITHUB_RAW_BASE = "https://raw.githubusercontent.com"
        const val ACTION_OTA_SYNC = "com.poweros.updater.ACTION_OTA_SYNC"

        fun formatBytes(bytes: Long): String {
            if (bytes <= 0L) return "Unknown"
            val kb = bytes / 1024.0
            val mb = kb / 1024.0
            val gb = mb / 1024.0
            return when {
                gb >= 1.0 -> String.format(Locale.US, "%.2f GB", gb)
                mb >= 1.0 -> String.format(Locale.US, "%.1f MB", mb)
                kb >= 1.0 -> String.format(Locale.US, "%.0f KB", kb)
                else -> "$bytes B"
            }
        }

        fun sendSyncBroadcastForRelease(context: Context, release: Release) {
            try {
                val intent = Intent(ACTION_OTA_SYNC).apply {
                    putExtra("extra_type", "RELEASE")
                    putExtra("extra_channel", release.channel)
                    putExtra("extra_version", release.version)
                    putExtra("extra_code", release.versionCode)
                    putExtra("extra_zip_url", release.downloadUrl)
                    putExtra("extra_download_url", release.downloadUrl)
                    putExtra("extra_sha256", release.sha256)
                    putExtra("extra_changelog", release.changelog)
                    putExtra("extra_date", release.releaseDate)
                    putExtra("extra_size", release.size)
                    putExtra("extra_freeze", release.freeze)
                }
                context.sendBroadcast(intent)
            } catch (e: Exception) {
                Log.w(TAG, "Local sync broadcast failed: ${e.message}")
            }
        }

        fun sendSyncBroadcastForAnnouncement(context: Context, announcement: Announcement) {
            try {
                val intent = Intent(ACTION_OTA_SYNC).apply {
                    putExtra("extra_type", "ANNOUNCEMENT")
                    putExtra("extra_title", announcement.title)
                    putExtra("extra_message", announcement.message)
                    putExtra("extra_date", announcement.date)
                }
                context.sendBroadcast(intent)
            } catch (e: Exception) {
                Log.w(TAG, "Local announcement broadcast failed: ${e.message}")
            }
        }
    }

    val requestLogs = mutableListOf<AdminApiLog>()

    private fun logApi(method: String, target: String, status: Int, latencyMs: Long, summary: String) {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        synchronized(requestLogs) {
            requestLogs.add(0, AdminApiLog(ts, method, target, status, latencyMs, summary))
            if (requestLogs.size > 60) requestLogs.removeAt(requestLogs.lastIndex)
        }
        try {
            Log.i(TAG, "[$method] $target -> $status (${latencyMs}ms) $summary")
        } catch (_: Throwable) {}
    }

    fun getLogsSnapshot(): List<AdminApiLog> = synchronized(requestLogs) { requestLogs.toList() }
    fun clearLogs() = synchronized(requestLogs) { requestLogs.clear() }

    private fun authHeaderValue(token: String): String {
        val t = token.trim()
        return if (t.startsWith("github_pat_")) "Bearer $t" else "token $t"
    }

    /**
     * Validates a download URL (accepts GitHub release assets, or http/https URLs in dev/test mode).
     */
    fun isValidDownloadUrl(url: String, repo: String, allowAnyHttps: Boolean = false): Boolean {
        val clean = url.trim()
        if (clean.isBlank()) return false
        val expectedPrefix = "https://github.com/$repo/releases/download/"
        val genericGithubAsset = clean.startsWith("https://github.com/") && clean.contains("/releases/download/")
        if (clean.startsWith(expectedPrefix) || genericGithubAsset) return true
        if (allowAnyHttps && (clean.startsWith("https://") || clean.startsWith("http://"))) return true
        return false
    }

    /**
     * Publishes a new release to updater.json using Okio Base64 (works on API 24+ & pure JVM tests).
     */
    suspend fun publishRelease(
        version: String,
        versionCode: Int,
        channel: String,
        changelog: String,
        downloadUrl: String,
        sha256: String,
        token: String,
        repo: String = DEFAULT_REPO,
        size: String = "30 MB",
        branch: String = DEFAULT_BRANCH,
        manifestPath: String = UPDATER_JSON_PATH,
        freeze: Boolean = false,
        allowCustomDownloadUrl: Boolean = false
    ): PublishResult = withContext(Dispatchers.IO) {
        val cleanToken = token.trim()
        if (cleanToken.isBlank()) {
            return@withContext PublishResult.Error("A GitHub Personal Access Token is required to commit updates.")
        }

        val cleanVersion = version.trim()
        if (cleanVersion.isBlank()) {
            return@withContext PublishResult.Error("Version string cannot be empty (e.g. '4.6.0').")
        }
        if (versionCode <= 0) {
            return@withContext PublishResult.Error("Version code must be a positive integer (e.g. 460).")
        }
        val cleanChannel = channel.trim().lowercase()
        if (cleanChannel != "stable" && cleanChannel != "beta") {
            return@withContext PublishResult.Error("Channel must be either 'stable' or 'beta'.")
        }

        val cleanSha = sha256.trim().lowercase()
        if (cleanSha.isNotBlank() && !cleanSha.matches(Regex("^[a-f0-9]{64}$"))) {
            return@withContext PublishResult.Error("SHA-256 checksum must be exactly 64 hexadecimal characters (or leave blank).")
        }

        val cleanUrl = downloadUrl.trim().replace("\\/", "/")
        if (!isValidDownloadUrl(cleanUrl, repo, allowAnyHttps = allowCustomDownloadUrl)) {
            return@withContext PublishResult.Error(
                "Invalid Download URL. Must point to a GitHub release asset:\nhttps://github.com/$repo/releases/download/v$cleanVersion/PowerOS_v$cleanVersion.zip"
            )
        }

        val (currentManifest, fileSha, fetchErr) = fetchManifestWithSha(repo, cleanToken, branch, manifestPath)
        if (fetchErr != null) {
            return@withContext PublishResult.Error(fetchErr)
        }

        val existingChannelReleases = currentManifest.releases.filter {
            it.channel.equals(cleanChannel, ignoreCase = true)
        }
        val highestCode = existingChannelReleases.maxOfOrNull { it.versionCode } ?: 0
        if (versionCode <= highestCode) {
            return@withContext PublishResult.Error(
                "Version code ($versionCode) must be strictly higher than existing $cleanChannel release ($highestCode)."
            )
        }

        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val newRelease = Release(
            channel = cleanChannel,
            version = cleanVersion,
            versionCode = versionCode,
            releaseDate = today,
            size = size.trim().ifBlank { "30 MB" },
            downloadUrl = cleanUrl,
            sha256 = cleanSha,
            changelog = changelog.trim().ifBlank { "Power OS $cleanVersion ($cleanChannel) update." },
            freeze = freeze
        )

        val updatedReleases = (currentManifest.releases + newRelease)
            .sortedBy { it.versionCode }
        val updatedManifest = currentManifest.copy(releases = updatedReleases)
        val updatedJsonString = gson.toJson(updatedManifest)

        val commitMsg = "feat(release): publish $cleanVersion ($cleanChannel) [code: $versionCode]"
        when (val commit = commitManifestJson(repo, cleanToken, updatedJsonString, fileSha, commitMsg, branch, manifestPath)) {
            is ApiOpResult.Success -> PublishResult.Success(
                message = "Published $cleanVersion (Code $versionCode, $cleanChannel) to $repo/$manifestPath",
                release = newRelease,
                commitSha = commit.commitSha,
                updatedManifestJson = updatedJsonString
            )
            is ApiOpResult.Error -> PublishResult.Error(commit.message)
        }
    }

    /**
     * Updates an existing release in updater.json (e.g., edit changelog/URL/size or toggle freeze).
     */
    suspend fun updateExistingRelease(
        targetChannel: String,
        targetVersionCode: Int,
        updatedRelease: Release,
        token: String,
        repo: String = DEFAULT_REPO,
        branch: String = DEFAULT_BRANCH,
        manifestPath: String = UPDATER_JSON_PATH
    ): ApiOpResult<UpdaterManifest> = withContext(Dispatchers.IO) {
        val cleanToken = token.trim()
        if (cleanToken.isBlank()) return@withContext ApiOpResult.Error("GitHub PAT required.")

        val (currentManifest, fileSha, fetchErr) = fetchManifestWithSha(repo, cleanToken, branch, manifestPath)
        if (fetchErr != null) return@withContext ApiOpResult.Error(fetchErr)

        var found = false
        val updatedList = currentManifest.releases.map { rel ->
            if (rel.channel.equals(targetChannel, ignoreCase = true) && rel.versionCode == targetVersionCode) {
                found = true
                updatedRelease.copy(downloadUrl = updatedRelease.downloadUrl.replace("\\/", "/"))
            } else rel
        }
        if (!found) {
            return@withContext ApiOpResult.Error("Release $targetChannel/$targetVersionCode not found in manifest.")
        }

        val updatedManifest = currentManifest.copy(releases = updatedList)
        val updatedJson = gson.toJson(updatedManifest)
        val commitMsg = "chore(release): update ${updatedRelease.version} (${updatedRelease.channel}, freeze=${updatedRelease.freeze})"
        commitManifestJson(repo, cleanToken, updatedJson, fileSha, commitMsg, branch, manifestPath).let { res ->
            when (res) {
                is ApiOpResult.Success -> ApiOpResult.Success(updatedManifest, "Updated ${updatedRelease.version}", res.commitSha)
                is ApiOpResult.Error -> res
            }
        }
    }

    /**
     * Deletes a release from updater.json (rollback / cleanup).
     */
    suspend fun deleteRelease(
        channel: String,
        versionCode: Int,
        token: String,
        repo: String = DEFAULT_REPO,
        branch: String = DEFAULT_BRANCH,
        manifestPath: String = UPDATER_JSON_PATH
    ): ApiOpResult<UpdaterManifest> = withContext(Dispatchers.IO) {
        val cleanToken = token.trim()
        if (cleanToken.isBlank()) return@withContext ApiOpResult.Error("GitHub PAT required.")

        val (currentManifest, fileSha, fetchErr) = fetchManifestWithSha(repo, cleanToken, branch, manifestPath)
        if (fetchErr != null) return@withContext ApiOpResult.Error(fetchErr)

        val remaining = currentManifest.releases.filterNot {
            it.channel.equals(channel, ignoreCase = true) && it.versionCode == versionCode
        }
        if (remaining.size == currentManifest.releases.size) {
            return@withContext ApiOpResult.Error("Release not found.")
        }

        val updatedManifest = currentManifest.copy(releases = remaining)
        val updatedJson = gson.toJson(updatedManifest)
        val commitMsg = "chore(rollback): remove $channel release code $versionCode"
        commitManifestJson(repo, cleanToken, updatedJson, fileSha, commitMsg, branch, manifestPath).let { res ->
            when (res) {
                is ApiOpResult.Success -> ApiOpResult.Success(updatedManifest, "Removed $channel build $versionCode", res.commitSha)
                is ApiOpResult.Error -> res
            }
        }
    }

    /**
     * Publishes or clears the announcement section while preserving all releases.
     */
    suspend fun publishAnnouncement(
        announcement: Announcement?,
        token: String,
        repo: String = DEFAULT_REPO,
        branch: String = DEFAULT_BRANCH,
        manifestPath: String = UPDATER_JSON_PATH
    ): ApiOpResult<UpdaterManifest> = withContext(Dispatchers.IO) {
        val cleanToken = token.trim()
        if (cleanToken.isBlank()) return@withContext ApiOpResult.Error("GitHub PAT required.")

        val (currentManifest, fileSha, fetchErr) = fetchManifestWithSha(repo, cleanToken, branch, manifestPath)
        if (fetchErr != null) return@withContext ApiOpResult.Error(fetchErr)

        val updatedManifest = currentManifest.copy(announcement = announcement)
        val updatedJson = gson.toJson(updatedManifest)
        val commitMsg = if (announcement == null) {
            "chore(announcement): clear fleet announcement"
        } else {
            "chore(announcement): ${announcement.title}"
        }
        commitManifestJson(repo, cleanToken, updatedJson, fileSha, commitMsg, branch, manifestPath).let { res ->
            when (res) {
                is ApiOpResult.Success -> ApiOpResult.Success(
                    updatedManifest,
                    if (announcement == null) "Announcement cleared." else "Announcement published!",
                    res.commitSha
                )
                is ApiOpResult.Error -> res
            }
        }
    }

    /**
     * Commits raw edited JSON directly to updater.json (Dev Tools).
     */
    suspend fun pushRawManifestJson(
        rawJson: String,
        token: String,
        repo: String = DEFAULT_REPO,
        branch: String = DEFAULT_BRANCH,
        manifestPath: String = UPDATER_JSON_PATH,
        commitMessage: String = "chore(manifest): update raw updater.json via Dev Tools"
    ): ApiOpResult<String> = withContext(Dispatchers.IO) {
        val cleanToken = token.trim()
        if (cleanToken.isBlank()) return@withContext ApiOpResult.Error("GitHub PAT required.")
        try {
            val parsed = gson.fromJson(rawJson, UpdaterManifest::class.java)
            if (parsed == null) return@withContext ApiOpResult.Error("JSON parsed as null.")
            val normalizedJson = gson.toJson(parsed)
            val (_, fileSha, fetchErr) = fetchManifestWithSha(repo, cleanToken, branch, manifestPath)
            if (fetchErr != null) return@withContext ApiOpResult.Error(fetchErr)
            when (val res = commitManifestJson(repo, cleanToken, normalizedJson, fileSha, commitMessage, branch, manifestPath)) {
                is ApiOpResult.Success -> ApiOpResult.Success(normalizedJson, "Raw manifest committed!", res.commitSha)
                is ApiOpResult.Error -> res
            }
        } catch (e: Exception) {
            ApiOpResult.Error("Invalid JSON: ${e.message}")
        }
    }

    /**
     * Fetches the full manifest (releases + announcement) from Raw URL with API fallback.
     */
    suspend fun fetchManifest(
        repo: String = DEFAULT_REPO,
        token: String? = null,
        branch: String = DEFAULT_BRANCH,
        manifestPath: String = UPDATER_JSON_PATH
    ): ApiOpResult<Pair<UpdaterManifest, String>> = withContext(Dispatchers.IO) {
        // Try GitHub Contents API first when token is provided (zero CDN staleness)
        if (!token.isNullOrBlank()) {
            val (manifest, _, err) = fetchManifestWithSha(repo, token.trim(), branch, manifestPath)
            if (err == null) {
                return@withContext ApiOpResult.Success(manifest to gson.toJson(manifest), "Loaded via GitHub API")
            }
        }

        val rawUrl = "$rawBaseUrl/$repo/$branch/$manifestPath?t=${System.currentTimeMillis()}&rand=${(1000..9999).random()}"
        val start = System.currentTimeMillis()
        val requestBuilder = Request.Builder()
            .url(rawUrl)
            .cacheControl(CacheControl.FORCE_NETWORK)
            .header("Cache-Control", "no-cache, no-store, must-revalidate")
            .header("User-Agent", "PowerOS-Admin")
        if (!token.isNullOrBlank()) {
            requestBuilder.header("Authorization", authHeaderValue(token))
        }
        try {
            client.newCall(requestBuilder.build()).execute().use { response ->
                val latency = System.currentTimeMillis() - start
                if (!response.isSuccessful) {
                    logApi("GET", rawUrl, response.code, latency, "Raw fetch failed")
                    return@withContext ApiOpResult.Error("HTTP ${response.code}: ${response.message}", response.code)
                }
                val body = response.body?.string().orEmpty()
                val manifest = gson.fromJson(body, UpdaterManifest::class.java) ?: UpdaterManifest()
                logApi("GET", "$repo/$manifestPath", response.code, latency, "${manifest.releases.size} releases")
                ApiOpResult.Success(manifest to body, "Loaded via GitHub Raw")
            }
        } catch (e: Exception) {
            logApi("GET", rawUrl, 0, System.currentTimeMillis() - start, e.message ?: "Error")
            ApiOpResult.Error(e.message ?: "Network error")
        }
    }

    suspend fun fetchCurrentReleases(
        repo: String = DEFAULT_REPO,
        token: String? = null
    ): List<Release> {
        return when (val res = fetchManifest(repo = repo, token = token)) {
            is ApiOpResult.Success -> res.data.first.releases.sortedByDescending { it.versionCode }
            is ApiOpResult.Error -> emptyList()
        }
    }

    /**
     * Checks if a release asset URL is reachable via HTTP HEAD (falls back to Range GET) and reads size.
     */
    suspend fun checkAssetUrl(url: String): AssetCheckResult = withContext(Dispatchers.IO) {
        val clean = url.trim().replace("\\/", "/")
        if (!clean.startsWith("http://") && !clean.startsWith("https://")) {
            return@withContext AssetCheckResult(false, 0, 0L, "Invalid", "URL must start with http:// or https://", 0L)
        }
        val start = System.currentTimeMillis()
        try {
            val headReq = Request.Builder()
                .url(clean)
                .head()
                .header("User-Agent", "PowerOS-Admin-Validator")
                .build()
            client.newCall(headReq).execute().use { resp ->
                val latency = System.currentTimeMillis() - start
                val len = resp.header("Content-Length")?.toLongOrNull() ?: 0L
                logApi("HEAD", clean.takeLast(48), resp.code, latency, formatBytes(len))
                if (resp.isSuccessful) {
                    return@withContext AssetCheckResult(
                        isReachable = true,
                        httpCode = resp.code,
                        contentLengthBytes = len,
                        formattedSize = formatBytes(len),
                        message = "Asset reachable (${formatBytes(len)})",
                        latencyMs = latency
                    )
                }
                return@withContext AssetCheckResult(
                    isReachable = false,
                    httpCode = resp.code,
                    contentLengthBytes = 0L,
                    formattedSize = "N/A",
                    message = "Asset returned HTTP ${resp.code} ${resp.message}",
                    latencyMs = latency
                )
            }
        } catch (e: Exception) {
            val latency = System.currentTimeMillis() - start
            logApi("HEAD", clean.takeLast(48), 0, latency, e.message ?: "Failed")
            AssetCheckResult(false, 0, 0L, "N/A", "Network error: ${e.localizedMessage ?: "Failed"}", latency)
        }
    }

    /**
     * Developer diagnostic: tests repository access, PAT push permission, rate limit, and manifest SHA.
     */
    suspend fun testRepoConnection(
        repo: String = DEFAULT_REPO,
        token: String,
        branch: String = DEFAULT_BRANCH,
        manifestPath: String = UPDATER_JSON_PATH
    ): ApiOpResult<RepoHealthResult> = withContext(Dispatchers.IO) {
        val cleanToken = token.trim()
        val start = System.currentTimeMillis()
        try {
            val repoReq = Request.Builder()
                .url("$apiBaseUrl/repos/$repo")
                .header("Accept", "application/vnd.github.v3+json")
                .header("User-Agent", "PowerOS-Admin")
                .apply {
                    if (cleanToken.isNotBlank()) header("Authorization", authHeaderValue(cleanToken))
                }
                .build()

            var isPrivate = false
            var defaultBranch = branch
            var canPush = false
            var remaining = -1
            var limit = -1

            client.newCall(repoReq).execute().use { resp ->
                val latency = System.currentTimeMillis() - start
                remaining = resp.header("X-RateLimit-Remaining")?.toIntOrNull() ?: -1
                limit = resp.header("X-RateLimit-Limit")?.toIntOrNull() ?: -1
                logApi("GET", "/repos/$repo", resp.code, latency, "Rate $remaining/$limit")
                if (!resp.isSuccessful) {
                    return@withContext ApiOpResult.Error("Repo check failed: HTTP ${resp.code} ${resp.message}", resp.code)
                }
                val obj = gson.fromJson(resp.body?.string().orEmpty(), JsonObject::class.java)
                isPrivate = obj?.get("private")?.asBoolean ?: false
                defaultBranch = obj?.get("default_branch")?.asString ?: branch
                canPush = obj?.getAsJsonObject("permissions")?.get("push")?.asBoolean ?: false
            }

            val (_, sha, _) = fetchManifestWithSha(repo, cleanToken, branch, manifestPath)
            ApiOpResult.Success(
                RepoHealthResult(
                    repoName = repo,
                    isPrivate = isPrivate,
                    defaultBranch = defaultBranch,
                    canPush = canPush,
                    rateLimitRemaining = remaining,
                    rateLimitTotal = limit,
                    latencyMs = System.currentTimeMillis() - start,
                    manifestSha = sha
                ),
                message = "Connected to $repo (${if (canPush) "write access" else "read-only"})"
            )
        } catch (e: Exception) {
            ApiOpResult.Error("Connection failed: ${e.message}")
        }
    }

    /**
     * Validates updater.json schema and highlights potential issues before shipping.
     */
    fun validateManifestJson(rawJson: String): List<ManifestValidationIssue> {
        val issues = mutableListOf<ManifestValidationIssue>()
        if (rawJson.isBlank()) {
            issues.add(ManifestValidationIssue("ERROR", "Manifest JSON is empty."))
            return issues
        }
        if (rawJson.contains("\\/")) {
            issues.add(ManifestValidationIssue("WARN", "Contains escaped slashes (\\/). Use normal / slashes."))
        }
        val manifest = try {
            gson.fromJson(rawJson, UpdaterManifest::class.java)
        } catch (e: Exception) {
            issues.add(ManifestValidationIssue("ERROR", "Invalid JSON syntax: ${e.localizedMessage}"))
            return issues
        }
        if (manifest == null || manifest.releases.isEmpty()) {
            issues.add(ManifestValidationIssue("ERROR", "The \"releases\" array is empty or missing."))
            return issues
        }
        val seenKeys = mutableSetOf<String>()
        manifest.releases.forEachIndexed { idx, rel ->
            val label = "Release #${idx + 1} (${rel.version.ifBlank { "unnamed" }})"
            if (rel.channel.lowercase() !in listOf("stable", "beta")) {
                issues.add(ManifestValidationIssue("ERROR", "$label has invalid channel '${rel.channel}' (expected stable/beta)."))
            }
            if (rel.version.isBlank()) {
                issues.add(ManifestValidationIssue("ERROR", "$label is missing version string."))
            }
            if (rel.versionCode <= 0) {
                issues.add(ManifestValidationIssue("ERROR", "$label has non-positive versionCode (${rel.versionCode})."))
            }
            val key = "${rel.channel.lowercase()}:${rel.versionCode}"
            if (!seenKeys.add(key)) {
                issues.add(ManifestValidationIssue("ERROR", "Duplicate release entry for $key."))
            }
            if (!rel.downloadUrl.startsWith("https://")) {
                issues.add(ManifestValidationIssue("WARN", "$label downloadUrl should use https://."))
            }
            if (rel.sha256.isBlank()) {
                issues.add(ManifestValidationIssue("WARN", "$label has no SHA-256 checksum."))
            } else if (!rel.sha256.trim().lowercase().matches(Regex("^[a-f0-9]{64}$"))) {
                issues.add(ManifestValidationIssue("ERROR", "$label has malformed SHA-256 (expected 64 hex chars)."))
            }
            if (rel.changelog.isBlank()) {
                issues.add(ManifestValidationIssue("WARN", "$label has empty changelog."))
            }
            if (rel.freeze) {
                issues.add(ManifestValidationIssue("WARN", "$label is FROZEN (hidden from user updates)."))
            }
        }
        if (manifest.announcement == null) {
            issues.add(ManifestValidationIssue("WARN", "No announcement section present."))
        }
        return issues
    }

    fun generateCleanSampleManifest(repo: String = DEFAULT_REPO): String {
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val sample = UpdaterManifest(
            releases = listOf(
                Release(
                    channel = "stable",
                    version = "4.4.0",
                    versionCode = 440,
                    releaseDate = today,
                    size = "28 MB",
                    downloadUrl = "https://github.com/$repo/releases/download/v4.4.0/PowerOS_v4.4.0.zip",
                    sha256 = "4b5d84c6c9a3bfd3f66904c102a99d08e1ec26a8d6e32d66023cf878bb28a011",
                    changelog = "Power OS 4.4.0 Stable:\n• Initial stable release\n• Automatic download resume and SHA-256 verification"
                ),
                Release(
                    channel = "beta",
                    version = "4.5.0-BETA",
                    versionCode = 450,
                    releaseDate = today,
                    size = "29 MB",
                    downloadUrl = "https://github.com/$repo/releases/download/v4.5.0-BETA/PowerOS_v4.5.0-BETA.zip",
                    sha256 = "a69f78326a1112b4e2f893f41ff72d0012bc0b9856f74a0c8411d3311f92e859",
                    changelog = "Power OS 4.5.0-BETA:\n• Fleet security enhancements\n• Performance improvements"
                )
            ),
            announcement = Announcement(
                title = "Power OS Fleet Update",
                date = today,
                message = "Power OS 4.4.0 Stable is now rolling out. Beta testers can preview 4.5.0-BETA."
            )
        )
        return gson.toJson(sample)
    }

    private fun fetchManifestWithSha(
        repo: String,
        token: String,
        branch: String,
        manifestPath: String
    ): Triple<UpdaterManifest, String, String?> {
        val getUrl = "$apiBaseUrl/repos/$repo/contents/$manifestPath?ref=$branch&nocache=${System.currentTimeMillis()}"
        val start = System.currentTimeMillis()
        val getRequest = Request.Builder()
            .url(getUrl)
            .cacheControl(CacheControl.FORCE_NETWORK)
            .header("Accept", "application/vnd.github.v3+json")
            .header("User-Agent", "PowerOS-Admin")
            .apply {
                if (token.isNotBlank()) header("Authorization", authHeaderValue(token))
            }
            .build()

        return try {
            client.newCall(getRequest).execute().use { response ->
                val latency = System.currentTimeMillis() - start
                if (response.code == 404) {
                    logApi("GET", "/contents/$manifestPath", 404, latency, "Initializing new manifest")
                    return Triple(UpdaterManifest(), "", null)
                }
                if (!response.isSuccessful) {
                    val err = "Failed to fetch $manifestPath: HTTP ${response.code} ${response.message}"
                    logApi("GET", "/contents/$manifestPath", response.code, latency, err)
                    return Triple(UpdaterManifest(), "", err)
                }
                val respBody = response.body?.string().orEmpty()
                val jsonResponse = gson.fromJson(respBody, JsonObject::class.java)
                val fileSha = jsonResponse?.get("sha")?.asString.orEmpty()
                val rawBase64 = jsonResponse?.get("content")?.asString.orEmpty()
                    .replace("\n", "")
                    .replace("\r", "")
                    .trim()
                val manifest = if (rawBase64.isNotBlank()) {
                    val decoded = rawBase64.decodeBase64()?.utf8().orEmpty()
                    if (decoded.isNotBlank()) gson.fromJson(decoded, UpdaterManifest::class.java) ?: UpdaterManifest() else UpdaterManifest()
                } else if (jsonResponse != null && jsonResponse.has("releases")) {
                    gson.fromJson(respBody, UpdaterManifest::class.java) ?: UpdaterManifest()
                } else {
                    UpdaterManifest()
                }
                logApi("GET", "/contents/$manifestPath", response.code, latency, "SHA ${fileSha.take(7)} • ${manifest.releases.size} releases")
                Triple(manifest, fileSha, null)
            }
        } catch (e: IOException) {
            val err = "Network error fetching $manifestPath: ${e.localizedMessage ?: "Connection failed"}"
            logApi("GET", "/contents/$manifestPath", 0, System.currentTimeMillis() - start, err)
            Triple(UpdaterManifest(), "", err)
        } catch (e: Exception) {
            val err = "Parse error for $manifestPath: ${e.localizedMessage ?: "Unknown error"}"
            logApi("GET", "/contents/$manifestPath", 0, System.currentTimeMillis() - start, err)
            Triple(UpdaterManifest(), "", err)
        }
    }

    private fun commitManifestJson(
        repo: String,
        token: String,
        updatedJsonString: String,
        fileSha: String,
        commitMessage: String,
        branch: String,
        manifestPath: String
    ): ApiOpResult<String> {
        val putUrl = "$apiBaseUrl/repos/$repo/contents/$manifestPath"
        val updatedBase64 = updatedJsonString.encodeUtf8().base64()
        val commitPayload = JsonObject().apply {
            addProperty("message", commitMessage)
            addProperty("content", updatedBase64)
            addProperty("branch", branch)
            if (fileSha.isNotBlank()) {
                addProperty("sha", fileSha)
            }
        }
        val putRequestBody = gson.toJson(commitPayload)
            .toRequestBody("application/json; charset=utf-8".toMediaType())

        val putRequest = Request.Builder()
            .url(putUrl)
            .header("Authorization", authHeaderValue(token))
            .header("Accept", "application/vnd.github.v3+json")
            .header("User-Agent", "PowerOS-Admin")
            .put(putRequestBody)
            .build()

        val start = System.currentTimeMillis()
        return try {
            client.newCall(putRequest).execute().use { putResponse ->
                val latency = System.currentTimeMillis() - start
                val body = putResponse.body?.string().orEmpty()
                if (putResponse.isSuccessful) {
                    val commitSha = try {
                        gson.fromJson(body, JsonObject::class.java)
                            ?.getAsJsonObject("commit")
                            ?.get("sha")?.asString.orEmpty()
                    } catch (_: Exception) { "" }
                    logApi("PUT", "/contents/$manifestPath", putResponse.code, latency, "Commit ${commitSha.take(7)}")
                    ApiOpResult.Success(commitSha, "Committed to $branch", commitSha)
                } else {
                    val errDetail = try {
                        gson.fromJson(body, JsonObject::class.java)?.get("message")?.asString ?: body
                    } catch (_: Exception) { body }
                    val msg = "GitHub commit failed (HTTP ${putResponse.code}): $errDetail"
                    logApi("PUT", "/contents/$manifestPath", putResponse.code, latency, errDetail.take(60))
                    ApiOpResult.Error(msg, putResponse.code)
                }
            }
        } catch (e: IOException) {
            val err = "Network error committing $manifestPath: ${e.localizedMessage ?: "Connection failed"}"
            logApi("PUT", "/contents/$manifestPath", 0, System.currentTimeMillis() - start, err)
            ApiOpResult.Error(err)
        }
    }
}
