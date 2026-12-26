package com.example.core.repository

import android.content.Context
import android.util.Log
import com.example.core.dispatcher.DispatcherProvider
import com.example.core.model.AppEngineState
import com.example.core.model.ManifestResponse
import com.example.core.model.OtaGson
import com.example.core.model.ReleaseChannel
import com.example.core.model.SystemAnnouncement
import com.example.core.model.SystemUpdateStatus
import com.example.core.model.UpdateRelease
import com.example.core.persistence.OtaStateStore
import kotlinx.coroutines.withContext
import org.json.JSONObject

class SystemCoreRepository(
    private val dispatchers: DispatcherProvider
) {
    private val gson by lazy { OtaGson.instance }

    companion object {
        const val CURRENT_VERSION_CODE = 210
        const val CURRENT_VERSION_NAME = "2.1.0-RELEASE"
        const val DEFAULT_APP_NAME = "Power OS Updater"
        const val TAG_LOG = "[OTA_CRITICAL_LOG]"
    }

    /**
     * Initializes core environment parameters strictly on Dispatchers.IO
     * to eliminate UI thread blocking. Restores persisted update state if active.
     */
    suspend fun loadInitialCoreState(context: Context? = null): AppEngineState = withContext(dispatchers.io) {
        val appVersionName = CURRENT_VERSION_NAME
        val appVersionCode = CURRENT_VERSION_CODE

        val baseState = AppEngineState(
            appName = DEFAULT_APP_NAME,
            versionName = appVersionName,
            versionCode = appVersionCode,
            isInitialized = true,
            renderPipelineActive = true,
            hardwareAccelerated = true,
            displayRefreshRateHz = 60.0f,
            targetFrameTimeBudgetMs = 16.67f,
            lifecycleStateDescription = "Initialized on Dispatchers.IO"
        )

        if (context != null) {
            val cached = OtaStateStore.loadState(context)
            if (cached.latestRelease != null && isUpdateAvailable(cached.latestRelease, appVersionCode)) {
                Log.i(TAG_LOG, "Restoring active cached update: ${cached.latestRelease.version} (${cached.latestRelease.versionCode}) vs local ($appVersionCode)")
                return@withContext baseState.copy(
                    updateStatus = if (cached.updateStatus == SystemUpdateStatus.READY_TO_INSTALL) {
                        SystemUpdateStatus.READY_TO_INSTALL
                    } else if (cached.updateStatus == SystemUpdateStatus.DOWNLOADING) {
                        SystemUpdateStatus.DOWNLOADING
                    } else {
                        SystemUpdateStatus.UPDATE_AVAILABLE
                    },
                    currentChannel = cached.currentChannel,
                    latestRelease = cached.latestRelease,
                    downloadProgress = cached.downloadProgress,
                    downloadedFilePath = cached.downloadedFilePath,
                    announcement = cached.announcement
                )
            }
        }
        baseState
    }

    /**
     * Computes target frame budget on Dispatchers.Default:
     * e.g., 60Hz -> ~16.6ms, 90Hz -> ~11.1ms, 120Hz -> ~8.33ms
     */
    suspend fun calculateFrameBudget(refreshRateHz: Float): Float = withContext(dispatchers.default) {
        val safeRate = if (refreshRateHz > 0f) refreshRateHz else 60.0f
        1000.0f / safeRate
    }

    /**
     * Parses updater.json dynamically using resilient Gson deserializer.
     * Supports both snake_case, camelCase, and custom payload envelopes without any hardcoded defaults.
     */
    suspend fun parseUpdateRelease(
        jsonString: String,
        channel: ReleaseChannel = ReleaseChannel.STABLE
    ): UpdateRelease? = withContext(dispatchers.default) {
        if (jsonString.isBlank()) {
            Log.w(TAG_LOG, "parseUpdateRelease received blank JSON string")
            return@withContext null
        }
        try {
            val manifest = gson.fromJson(jsonString, ManifestResponse::class.java)

            // 0. Releases array
            if (!manifest.releases.isNullOrEmpty()) {
                val matching = manifest.releases
                    .filter { it.channel.equals(channel.tag, ignoreCase = true) }
                    .maxByOrNull { it.versionCode }
                if (matching != null && matching.isValid) {
                    Log.i(TAG_LOG, "Parsed channel '${channel.tag}' from releases array: version=${matching.version}, code=${matching.versionCode}")
                    return@withContext matching.copy(channel = channel.tag)
                }
            }

            // 1. Channel in channels map
            val channelRelease = manifest.channels?.get(channel.tag)
                ?: manifest.channels?.get(if (channel == ReleaseChannel.STABLE) "stable" else "beta")
            if (channelRelease != null && channelRelease.isValid) {
                Log.i(TAG_LOG, "Parsed channel '${channel.tag}' from channels map: version=${channelRelease.version}, code=${channelRelease.versionCode}")
                return@withContext channelRelease.copy(channel = channel.tag)
            }

            // 2. Direct channel objects (stable / beta)
            val direct = if (channel == ReleaseChannel.BETA) manifest.beta else manifest.stable
            if (direct != null && direct.isValid) {
                Log.i(TAG_LOG, "Parsed direct channel object '${channel.tag}': version=${direct.version}, code=${direct.versionCode}")
                return@withContext direct.copy(channel = channel.tag)
            }

            // 3. Fallback to alternative channel if target not explicitly defined
            if (channel == ReleaseChannel.STABLE && manifest.stable != null && manifest.stable.isValid) {
                Log.i(TAG_LOG, "Parsed fallback stable object: version=${manifest.stable.version}, code=${manifest.stable.versionCode}")
                return@withContext manifest.stable.copy(channel = channel.tag)
            } else if (channel == ReleaseChannel.BETA && manifest.beta != null && manifest.beta.isValid) {
                Log.i(TAG_LOG, "Parsed fallback beta object: version=${manifest.beta.version}, code=${manifest.beta.versionCode}")
                return@withContext manifest.beta.copy(channel = channel.tag)
            }

            // 4. Root level properties
            if (manifest.versionCode != null && manifest.versionCode > 0) {
                val rel = UpdateRelease(
                    version = manifest.version.orEmpty().ifBlank { "${manifest.versionCode}.0.0-RELEASE" },
                    versionCode = manifest.versionCode,
                    releaseDate = manifest.releaseDate.orEmpty(),
                    size = manifest.size.orEmpty(),
                    zipUrl = manifest.zipUrl.orEmpty(),
                    changelog = manifest.changelog.orEmpty(),
                    channel = channel.tag,
                    sha256 = manifest.sha256.orEmpty(),
                    freeze = manifest.freeze ?: false
                )
                Log.i(TAG_LOG, "Parsed root release properties: version=${rel.version}, code=${rel.versionCode}")
                return@withContext rel
            }
        } catch (e: Exception) {
            Log.e(TAG_LOG, "Gson deserialization exception: ${e.message}", e)
        }

        // Fallback manual JSON parser for non-standard JSON envelopes
        parseReleaseManual(jsonString, channel)
    }

    fun parseAnnouncement(jsonString: String): SystemAnnouncement? {
        if (jsonString.isBlank()) return null
        return try {
            val manifest = gson.fromJson(jsonString, ManifestResponse::class.java)
            manifest.announcement
        } catch (_: Exception) {
            try {
                val root = JSONObject(jsonString)
                if (root.has("announcement")) {
                    val ann = root.getJSONObject("announcement")
                    val title = ann.optString("title", ann.optString("announcement_title", ""))
                    val message = ann.optString("message", ann.optString("body", ""))
                    val date = ann.optString("date", ann.optString("release_date", ""))
                    if (title.isNotBlank() || message.isNotBlank()) {
                        SystemAnnouncement(
                            title = title,
                            date = date,
                            message = message
                        )
                    } else null
                } else null
            } catch (_: Exception) {
                null
            }
        }
    }

    fun isUpdateAvailable(release: UpdateRelease, currentVersionCode: Int = CURRENT_VERSION_CODE): Boolean {
        val isNewer = release.versionCode > currentVersionCode && !release.freeze
        Log.i(TAG_LOG, "Comparing remote versionCode (${release.versionCode}) vs local ($currentVersionCode): isUpdateAvailable=$isNewer, freeze=${release.freeze}")
        return isNewer
    }

    private fun parseReleaseManual(jsonString: String, channel: ReleaseChannel): UpdateRelease? {
        return try {
            val root = JSONObject(jsonString)
            val releaseObj = if (root.has("releases")) {
                val array = root.getJSONArray("releases")
                var bestObj: JSONObject? = null
                var bestCode = -1
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    val ch = obj.optString("channel", "stable")
                    if (ch.equals(channel.tag, ignoreCase = true)) {
                        val code = obj.optInt("versionCode", obj.optInt("version_code", 0))
                        if (code > bestCode) {
                            bestCode = code
                            bestObj = obj
                        }
                    }
                }
                bestObj ?: root
            } else if (root.has("channels")) {
                val channels = root.getJSONObject("channels")
                if (channel == ReleaseChannel.BETA && channels.has("beta")) {
                    channels.getJSONObject("beta")
                } else if (channels.has("stable")) {
                    channels.getJSONObject("stable")
                } else if (channels.has("beta")) {
                    channels.getJSONObject("beta")
                } else {
                    root
                }
            } else if (channel == ReleaseChannel.BETA && root.has("beta")) {
                root.getJSONObject("beta")
            } else if (root.has("stable")) {
                root.getJSONObject("stable")
            } else {
                root
            }

            val version = when {
                releaseObj.has("version_name") -> releaseObj.optString("version_name")
                releaseObj.has("version") -> releaseObj.optString("version")
                releaseObj.has("versionName") -> releaseObj.optString("versionName")
                releaseObj.has("release_version") -> releaseObj.optString("release_version")
                else -> ""
            }

            val versionCode = when {
                releaseObj.has("version_code") -> releaseObj.optInt("version_code", 0)
                releaseObj.has("versionCode") -> releaseObj.optInt("versionCode", 0)
                releaseObj.has("v_code") -> releaseObj.optInt("v_code", 0)
                releaseObj.has("build_number") -> releaseObj.optInt("build_number", 0)
                else -> {
                    // Try parsing string to int if formatted as string
                    val strCode = releaseObj.optString("version_code", releaseObj.optString("versionCode", ""))
                    strCode.filter { it.isDigit() }.toIntOrNull() ?: 0
                }
            }

            if (versionCode <= 0 && version.isBlank()) {
                Log.w(TAG_LOG, "Manual JSON parser found no valid version/code in payload")
                return null
            }

            val releaseDate = when {
                releaseObj.has("release_date") -> releaseObj.optString("release_date")
                releaseObj.has("releaseDate") -> releaseObj.optString("releaseDate")
                releaseObj.has("date") -> releaseObj.optString("date")
                else -> ""
            }

            val zipUrl = when {
                releaseObj.has("zip_url") -> releaseObj.optString("zip_url")
                releaseObj.has("zipUrl") -> releaseObj.optString("zipUrl")
                releaseObj.has("url") -> releaseObj.optString("url")
                releaseObj.has("download_url") -> releaseObj.optString("download_url")
                releaseObj.has("downloadUrl") -> releaseObj.optString("downloadUrl")
                else -> ""
            }

            val size = releaseObj.optString("size", releaseObj.optString("package_size", ""))
            val changelog = releaseObj.optString("changelog", releaseObj.optString("change_log", releaseObj.optString("description", "")))
            val sha256 = releaseObj.optString("sha256", releaseObj.optString("checksum", ""))
            val freeze = releaseObj.optBoolean("freeze", releaseObj.optBoolean("is_frozen", false))

            val parsed = UpdateRelease(
                version = version.ifBlank { "$versionCode.0.0-RELEASE" },
                versionCode = versionCode,
                releaseDate = releaseDate,
                size = size,
                zipUrl = zipUrl,
                changelog = changelog,
                channel = channel.tag,
                sha256 = sha256,
                freeze = freeze
            )
            Log.i(TAG_LOG, "Manual parser successfully extracted: version=${parsed.version}, code=${parsed.versionCode}")
            parsed
        } catch (e: Exception) {
            Log.e(TAG_LOG, "Manual parsing failed: ${e.message}", e)
            null
        }
    }
}
