package com.example.updater

import android.util.Log
import com.example.BuildConfig
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonSyntaxException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.ByteString.Companion.decodeBase64
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Checks for OTA updates from PowerOS-Updater repository on GitHub.
 * Uses aggressive cache-busting, automatic fallback from GitHub Raw -> GitHub Contents API
 * (eliminating CDN staleness so newly published Admin updates appear immediately),
 * freeze filtering, deduplication, and rich diagnostic metadata.
 */
class UpdateChecker(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .cache(null)
        .build(),
    private val gson: Gson = Gson()
) {

    companion object {
        private const val TAG = "UpdateChecker"
        const val DEFAULT_REPO = "aara3936/PowerOS-Updater"
        const val UPDATER_JSON_URL = "https://raw.githubusercontent.com/$DEFAULT_REPO/main/updater.json"
        const val GITHUB_API_URL = "https://api.github.com/repos/$DEFAULT_REPO/contents/updater.json?ref=main"
    }

    private fun logInfo(msg: String) {
        try { Log.i(TAG, msg) } catch (_: Throwable) {}
    }

    private fun logWarn(msg: String) {
        try { Log.w(TAG, msg) } catch (_: Throwable) {}
    }

    private fun logError(msg: String, tr: Throwable? = null) {
        try {
            if (tr != null) Log.e(TAG, msg, tr) else Log.e(TAG, msg)
        } catch (_: Throwable) {}
    }

    /**
     * Fetches updater.json (with GitHub API fallback for zero CDN delay), parses all releases,
     * filters by channel, skips frozen rollouts when computing available updates, and returns
     * all installable versions newer than [currentVersionCode].
     */
    suspend fun checkForUpdates(
        channel: String = "stable",
        currentVersionCode: Int = BuildConfig.VERSION_CODE,
        url: String = UPDATER_JSON_URL,
        apiUrl: String? = if (url == UPDATER_JSON_URL) GITHUB_API_URL else null,
        preferApiFirst: Boolean = false
    ): UpdateAvailable = withContext(Dispatchers.IO) {
        val startTime = System.currentTimeMillis()
        val sources = buildList {
            if (preferApiFirst && !apiUrl.isNullOrBlank()) {
                add(SourceSpec("GitHub API", apiUrl, isGithubApi = true))
                add(SourceSpec("GitHub Raw", url, isGithubApi = false))
            } else {
                add(SourceSpec("GitHub Raw", url, isGithubApi = false))
                if (!apiUrl.isNullOrBlank()) {
                    add(SourceSpec("GitHub API", apiUrl, isGithubApi = true))
                }
            }
        }

        var lastError = "Unable to retrieve updater.json"
        var lastHttpCode = 0

        for (source in sources) {
            val cacheBustingUrl = appendCacheBuster(source.url)
            val requestBuilder = Request.Builder()
                .url(cacheBustingUrl)
                .cacheControl(CacheControl.FORCE_NETWORK)
                .header("Cache-Control", "no-cache, no-store, must-revalidate, max-age=0")
                .header("Pragma", "no-cache")
                .header("Expires", "0")
                .header("User-Agent", "PowerOS-Updater/${BuildConfig.VERSION_NAME}")

            if (source.isGithubApi) {
                requestBuilder.header("Accept", "application/vnd.github.v3+json")
            } else {
                requestBuilder.header("Accept", "application/json, text/plain, */*")
            }

            try {
                client.newCall(requestBuilder.build()).execute().use { response ->
                    lastHttpCode = response.code
                    if (!response.isSuccessful) {
                        lastError = "${source.label} returned HTTP ${response.code}: ${response.message}"
                        logWarn(lastError)
                        return@use
                    }

                    val rawBody = response.body?.string().orEmpty()
                    if (rawBody.isBlank()) {
                        lastError = "${source.label} returned an empty response body"
                        logWarn(lastError)
                        return@use
                    }

                    val bodyString = if (source.isGithubApi) {
                        decodeGithubContentEnvelope(rawBody) ?: run {
                            lastError = "Failed to decode GitHub API base64 payload"
                            logWarn(lastError)
                            return@use
                        }
                    } else {
                        rawBody
                    }

                    val parsed = parseManifest(bodyString, channel, currentVersionCode)
                    val latency = System.currentTimeMillis() - startTime
                    if (parsed.errorMessage != null) {
                        lastError = parsed.errorMessage
                        logWarn("${source.label} parse warning: $lastError")
                        return@use
                    }

                    return@withContext parsed.copy(
                        fetchSource = source.label,
                        httpStatusCode = response.code,
                        latencyMs = latency,
                        checkedAtMs = System.currentTimeMillis()
                    )
                }
            } catch (e: IOException) {
                lastError = "Network error (${source.label}): ${e.localizedMessage ?: "Connection failed"}"
                logError(lastError, e)
            } catch (e: Exception) {
                lastError = "Unexpected error (${source.label}): ${e.localizedMessage ?: "Unknown failure"}"
                logError(lastError, e)
            }
        }

        UpdateAvailable(
            isAvailable = false,
            latestRelease = null,
            currentVersionCode = currentVersionCode,
            availableReleases = emptyList(),
            allReleases = emptyList(),
            announcement = null,
            errorMessage = lastError,
            fetchSource = sources.lastOrNull()?.label.orEmpty(),
            httpStatusCode = lastHttpCode,
            latencyMs = System.currentTimeMillis() - startTime,
            checkedAtMs = System.currentTimeMillis()
        )
    }

    /**
     * Parses a raw updater.json string directly (also usable from tests and offline inspectors).
     */
    fun parseManifest(
        bodyString: String,
        channel: String,
        currentVersionCode: Int
    ): UpdateAvailable {
        val trimmed = bodyString.trim()
        if (trimmed.isBlank()) {
            return UpdateAvailable(
                isAvailable = false,
                latestRelease = null,
                currentVersionCode = currentVersionCode,
                errorMessage = "Empty updater.json payload"
            )
        }

        val parsedManifest = try {
            gson.fromJson(trimmed, UpdaterManifest::class.java)
        } catch (e: JsonSyntaxException) {
            return UpdateAvailable(
                isAvailable = false,
                latestRelease = null,
                currentVersionCode = currentVersionCode,
                errorMessage = "Invalid updater.json syntax: ${e.localizedMessage ?: "Malformed JSON"}"
            )
        }

        val rawReleases: List<Release> = if (!parsedManifest?.releases.isNullOrEmpty()) {
            parsedManifest.releases.map { normalizeRelease(it) }
        } else {
            parseLegacyReleases(trimmed)
        }

        // Deduplicate by (channel, versionCode), preferring the latest entry in the array
        val allReleases = rawReleases
            .filter { it.versionCode > 0 && it.version.isNotBlank() }
            .associateBy { "${it.channel.lowercase()}:${it.versionCode}" }
            .values
            .sortedByDescending { it.versionCode }

        val announcement: Announcement? = parsedManifest?.announcement
            ?: parseLegacyAnnouncement(trimmed)

        val channelReleases = VersionComparator.filterReleasesByChannel(allReleases, channel)
            .sortedByDescending { it.versionCode }

        val installableReleases = channelReleases
            .filter { it.versionCode > currentVersionCode && !it.freeze }

        val newestRelease = installableReleases.firstOrNull()
        val isAvailable = newestRelease != null &&
            VersionComparator.compareVersions(currentVersionCode, newestRelease.versionCode)

        logInfo(
            "Parsed ${allReleases.size} total releases (${channelReleases.size} in $channel, " +
                "${installableReleases.size} installable above $currentVersionCode). available=$isAvailable"
        )

        return UpdateAvailable(
            isAvailable = isAvailable,
            latestRelease = newestRelease,
            currentVersionCode = currentVersionCode,
            availableReleases = installableReleases,
            allReleases = allReleases,
            announcement = announcement,
            errorMessage = null
        )
    }

    private fun normalizeRelease(release: Release): Release {
        return release.copy(
            channel = release.channel.trim().lowercase().ifBlank { "stable" },
            version = release.version.trim(),
            downloadUrl = release.downloadUrl.trim().replace("\\/", "/"),
            sha256 = release.sha256.trim().lowercase(),
            size = release.size.trim(),
            releaseDate = release.releaseDate.trim(),
            changelog = release.changelog.trim()
        )
    }

    private fun appendCacheBuster(url: String): String {
        val separator = if (url.contains("?")) "&" else "?"
        return "$url${separator}t=${System.currentTimeMillis()}&rand=${(1000..9999).random()}"
    }

    private fun decodeGithubContentEnvelope(envelopeJson: String): String? {
        return try {
            val obj = JsonParser.parseString(envelopeJson).asJsonObject
            val contentElem = obj.get("content")
            val content = if (contentElem != null && !contentElem.isJsonNull) {
                contentElem.asString
                    .replace("\n", "")
                    .replace("\r", "")
                    .trim()
            } else {
                ""
            }
            if (content.isNotEmpty()) {
                content.decodeBase64()?.utf8()
            } else {
                // If endpoint already returned raw JSON (e.g., mock server or raw accept header)
                if (obj.has("releases") || obj.has("channels") || obj.has("stable") || obj.has("beta")) {
                    envelopeJson
                } else {
                    null
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun parseLegacyReleases(jsonString: String): List<Release> {
        val releases = mutableListOf<Release>()
        try {
            val root = JsonParser.parseString(jsonString).asJsonObject
            if (root.has("channels") && root.get("channels").isJsonObject) {
                val channels = root.getAsJsonObject("channels")
                channels.keySet().forEach { ch ->
                    val elem = channels.get(ch)
                    if (elem != null && elem.isJsonObject) {
                        releases.add(parseReleaseObject(elem.asJsonObject, ch))
                    }
                }
            }
            for (ch in listOf("stable", "beta")) {
                val elem = root.get(ch)
                if (elem != null && elem.isJsonObject) {
                    releases.add(parseReleaseObject(elem.asJsonObject, ch))
                }
            }
        } catch (e: Exception) {
            logWarn("Legacy release parsing warning: ${e.message}")
        }
        return releases
    }

    private fun parseReleaseObject(obj: JsonObject, defaultChannel: String): Release {
        fun str(key: String, fallback: String = ""): String {
            val elem = obj.get(key)
            return if (elem != null && !elem.isJsonNull && elem.isJsonPrimitive) elem.asString else fallback
        }
        fun intVal(key: String, fallback: Int = 0): Int {
            val elem = obj.get(key)
            return if (elem != null && !elem.isJsonNull && elem.isJsonPrimitive) {
                try { elem.asInt } catch (_: Exception) { fallback }
            } else fallback
        }
        fun boolVal(key: String, fallback: Boolean = false): Boolean {
            val elem = obj.get(key)
            return if (elem != null && !elem.isJsonNull && elem.isJsonPrimitive) {
                try { elem.asBoolean } catch (_: Exception) { fallback }
            } else fallback
        }

        val channel = str("channel", defaultChannel).trim().lowercase().ifBlank { defaultChannel }
        val version = str("version", "").trim()
        val rawCode = when {
            obj.has("versionCode") -> intVal("versionCode", 0)
            obj.has("version_code") -> intVal("version_code", 0)
            else -> VersionComparator.parseVersionCode(version)
        }
        val downloadUrl = when {
            obj.has("downloadUrl") -> str("downloadUrl", "")
            obj.has("download_url") -> str("download_url", "")
            obj.has("zipUrl") -> str("zipUrl", "")
            else -> ""
        }.replace("\\/", "/").trim()

        return Release(
            channel = channel,
            version = version,
            versionCode = rawCode,
            releaseDate = str("releaseDate", str("date", "")).trim(),
            size = str("size", "").trim(),
            downloadUrl = downloadUrl,
            sha256 = str("sha256", "").trim().lowercase(),
            changelog = str("changelog", "").trim(),
            freeze = boolVal("freeze", boolVal("is_frozen", false))
        )
    }

    private fun parseLegacyAnnouncement(jsonString: String): Announcement? {
        return try {
            val root = JsonParser.parseString(jsonString).asJsonObject
            val annElem = root.get("announcement")
            if (annElem != null && annElem.isJsonObject) {
                val annObj = annElem.asJsonObject
                val title = annObj.get("title")?.takeIf { !it.isJsonNull }?.asString.orEmpty().trim()
                val date = annObj.get("date")?.takeIf { !it.isJsonNull }?.asString.orEmpty().trim()
                val message = annObj.get("message")?.takeIf { !it.isJsonNull }?.asString.orEmpty().trim()
                val ann = Announcement(title = title, date = date, message = message)
                if (ann.title.isNotBlank() || ann.message.isNotBlank()) ann else null
            } else null
        } catch (_: Exception) {
            null
        }
    }

    private data class SourceSpec(
        val label: String,
        val url: String,
        val isGithubApi: Boolean
    )
}
