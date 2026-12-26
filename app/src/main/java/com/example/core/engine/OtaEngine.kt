package com.example.core.engine

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.example.BuildConfig
import com.example.MainActivity
import com.example.R
import com.example.core.model.ManifestResponse
import com.example.core.model.OtaGson
import com.example.core.model.ReleaseChannel
import com.example.core.model.SystemAnnouncement
import com.example.core.model.SystemUpdateStatus
import com.example.core.model.UpdateRelease
import com.example.core.persistence.OtaStateStore
import com.example.core.security.NativeSecurityBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.ByteString.Companion.decodeBase64
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

data class OtaDiagnostics(
    val sourceUsed: String = "Not checked yet",
    val manifestUrl: String = OtaEngine.DEFAULT_GITHUB_RAW_URL,
    val httpStatusCode: Int = 0,
    val latencyMs: Long = 0L,
    val totalReleasesFound: Int = 0,
    val channelReleasesFound: Int = 0,
    val checkedAtMs: Long = 0L,
    val lastError: String? = null
)

object OtaEngine {

    const val CURRENT_VERSION_CODE = BuildConfig.VERSION_CODE
    const val CURRENT_VERSION_NAME = BuildConfig.VERSION_NAME
    private const val TAG = "[OTA_CRITICAL_LOG]"

    const val DEFAULT_GITHUB_OWNER = "aara3936"
    const val DEFAULT_GITHUB_REPO = "PowerOS-Updater"
    const val DEFAULT_REPO_FULL = "$DEFAULT_GITHUB_OWNER/$DEFAULT_GITHUB_REPO"
    const val DEFAULT_GITHUB_RAW_URL = "https://raw.githubusercontent.com/$DEFAULT_REPO_FULL/main/updater.json"
    const val DEFAULT_GITHUB_API_URL = "https://api.github.com/repos/$DEFAULT_REPO_FULL/contents/updater.json?ref=main"

    private const val NOTIFICATION_CHANNEL_ID = "power_os_ota_channel"
    private const val NOTIFICATION_ID = 2026

    private val httpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .followRedirects(true)
            .followSslRedirects(true)
            .cache(null)
            .build()
    }

    private val gson by lazy { OtaGson.instance }
    private val downloadMutex = Mutex()
    private val cancelRequested = AtomicBoolean(false)

    private val _statusFlow = MutableStateFlow(SystemUpdateStatus.UP_TO_DATE)
    val statusFlow: StateFlow<SystemUpdateStatus> = _statusFlow.asStateFlow()

    private val _downloadProgressFlow = MutableStateFlow(0)
    val downloadProgressFlow: StateFlow<Int> = _downloadProgressFlow.asStateFlow()

    private val _downloadMetricsFlow = MutableStateFlow(Pair("", ""))
    val downloadMetricsFlow: StateFlow<Pair<String, String>> = _downloadMetricsFlow.asStateFlow()

    private val _isDownloadResumingFlow = MutableStateFlow(false)
    val isDownloadResumingFlow: StateFlow<Boolean> = _isDownloadResumingFlow.asStateFlow()

    private val _latestReleaseFlow = MutableStateFlow<UpdateRelease?>(null)
    val latestReleaseFlow: StateFlow<UpdateRelease?> = _latestReleaseFlow.asStateFlow()

    private val _allReleasesFlow = MutableStateFlow<List<UpdateRelease>>(emptyList())
    val allReleasesFlow: StateFlow<List<UpdateRelease>> = _allReleasesFlow.asStateFlow()

    private val _announcementFlow = MutableStateFlow<SystemAnnouncement?>(null)
    val announcementFlow: StateFlow<SystemAnnouncement?> = _announcementFlow.asStateFlow()

    private val _diagnosticsFlow = MutableStateFlow(OtaDiagnostics())
    val diagnosticsFlow: StateFlow<OtaDiagnostics> = _diagnosticsFlow.asStateFlow()

    private val _userFeedbackFlow = MutableSharedFlow<String>(extraBufferCapacity = 10)
    val userFeedbackFlow: SharedFlow<String> = _userFeedbackFlow.asSharedFlow()

    private val _downloadedFileFlow = MutableStateFlow<String?>(null)
    val downloadedFileFlow: StateFlow<String?> = _downloadedFileFlow.asStateFlow()

    sealed interface CheckResult {
        data class UpdateFound(
            val release: UpdateRelease,
            val installableReleases: List<UpdateRelease> = listOf(release),
            val allReleases: List<UpdateRelease> = listOf(release)
        ) : CheckResult
        data class UpToDate(val allReleases: List<UpdateRelease> = emptyList()) : CheckResult
        data class Error(val message: String) : CheckResult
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

    fun isWifiConnected(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    fun resolveManifestUrls(customManifestUrl: String? = null, customRepo: String? = null): Pair<String, String?> {
        val cleanCustomUrl = customManifestUrl?.trim().orEmpty()
        if (cleanCustomUrl.isNotBlank()) {
            return cleanCustomUrl to null
        }
        val repo = customRepo?.trim().orEmpty().ifBlank { DEFAULT_REPO_FULL }
        val rawUrl = "https://raw.githubusercontent.com/$repo/main/updater.json"
        val apiUrl = "https://api.github.com/repos/$repo/contents/updater.json?ref=main"
        return rawUrl to apiUrl
    }

    /**
     * Checks for updates against PowerOS-Updater repository (or custom override URL/repo).
     * Tries GitHub Contents API when Raw fails or lags behind commits, parses the full
     * "releases" array (plus legacy schemas), skips frozen rollouts, and exposes history.
     */
    suspend fun checkForUpdates(
        context: Context,
        channel: ReleaseChannel = ReleaseChannel.STABLE,
        customManifestUrl: String? = null,
        customRepo: String? = null,
        preferApiFirst: Boolean = false
    ): CheckResult = withContext(Dispatchers.IO) {
        val startTime = System.currentTimeMillis()
        val effectiveCustomUrl = customManifestUrl ?: OtaStateStore.getCustomManifestUrl(context)
        val effectiveRepo = customRepo ?: OtaStateStore.getCustomRepo(context)
        val (rawUrl, apiUrl) = resolveManifestUrls(effectiveCustomUrl, effectiveRepo)

        if (_statusFlow.value != SystemUpdateStatus.DOWNLOADING) {
            _statusFlow.value = SystemUpdateStatus.CHECKING
        }
        logInfo("Checking updates for channel='${channel.tag}' installed=$CURRENT_VERSION_NAME ($CURRENT_VERSION_CODE) url=$rawUrl")

        val fetchOutcome = if (preferApiFirst && !apiUrl.isNullOrBlank()) {
            fetchGithubApiManifest(apiUrl) ?: fetchRemoteManifest(rawUrl)
        } else {
            fetchRemoteManifest(rawUrl) ?: apiUrl?.let { fetchGithubApiManifest(it) }
        }

        if (fetchOutcome == null || fetchOutcome.json.isBlank()) {
            val errMsg = "Unable to reach update server ($rawUrl)"
            logError(errMsg)
            _diagnosticsFlow.value = OtaDiagnostics(
                sourceUsed = "Unreachable",
                manifestUrl = rawUrl,
                httpStatusCode = 0,
                latencyMs = System.currentTimeMillis() - startTime,
                checkedAtMs = System.currentTimeMillis(),
                lastError = errMsg
            )
            if (_statusFlow.value != SystemUpdateStatus.DOWNLOADING) {
                _statusFlow.value = SystemUpdateStatus.ERROR
            }
            _userFeedbackFlow.tryEmit("Network error checking for updates")
            return@withContext CheckResult.Error(errMsg)
        }

        val finalJson = fetchOutcome.json

        val announcement = parseAnnouncementJson(finalJson)
        if (announcement != null) {
            _announcementFlow.value = announcement
            OtaStateStore.saveAnnouncement(context, announcement)
        }

        val allReleases = parseAllReleasesJson(finalJson)
        _allReleasesFlow.value = allReleases

        val channelReleases = allReleases
            .filter { it.channel.equals(channel.tag, ignoreCase = true) }
            .sortedByDescending { it.versionCode }

        val installableReleases = channelReleases
            .filter { it.versionCode > CURRENT_VERSION_CODE && !it.freeze }

        val release = installableReleases.firstOrNull() ?: parseReleaseJson(finalJson, channel)
        val latency = System.currentTimeMillis() - startTime

        _diagnosticsFlow.value = OtaDiagnostics(
            sourceUsed = fetchOutcome.source,
            manifestUrl = fetchOutcome.url,
            httpStatusCode = fetchOutcome.httpCode,
            latencyMs = latency,
            totalReleasesFound = allReleases.size,
            channelReleasesFound = channelReleases.size,
            checkedAtMs = System.currentTimeMillis(),
            lastError = if (allReleases.isEmpty() && release == null) "Manifest contained no valid releases" else null
        )

        if (allReleases.isEmpty() && (release == null || !release.isValid)) {
            val errMsg = "Invalid update manifest format: no releases found"
            logError(errMsg)
            if (_statusFlow.value != SystemUpdateStatus.DOWNLOADING) {
                _statusFlow.value = SystemUpdateStatus.ERROR
            }
            _userFeedbackFlow.tryEmit(errMsg)
            return@withContext CheckResult.Error(errMsg)
        }

        // Check if a newer non-frozen release exists on the requested channel
        val newestInstallable = installableReleases.firstOrNull()
        val displayRelease = newestInstallable ?: channelReleases.firstOrNull() ?: release
        _latestReleaseFlow.value = displayRelease

        val isNewer = newestInstallable != null
        logInfo("Check complete via ${fetchOutcome.source} (${latency}ms): total=${allReleases.size}, channel=${channelReleases.size}, installable=${installableReleases.size}, isNewer=$isNewer")

        if (isNewer && newestInstallable != null) {
            OtaStateStore.saveLatestRelease(context, newestInstallable)
            OtaStateStore.saveLastChecked(context, System.currentTimeMillis())
            if (_statusFlow.value != SystemUpdateStatus.DOWNLOADING && _statusFlow.value != SystemUpdateStatus.READY_TO_INSTALL) {
                _statusFlow.value = SystemUpdateStatus.UPDATE_AVAILABLE
            }
            CheckResult.UpdateFound(
                release = newestInstallable,
                installableReleases = installableReleases,
                allReleases = allReleases
            )
        } else {
            OtaStateStore.saveLastChecked(context, System.currentTimeMillis())
            if (_statusFlow.value != SystemUpdateStatus.DOWNLOADING) {
                _statusFlow.value = SystemUpdateStatus.UP_TO_DATE
            }
            CheckResult.UpToDate(allReleases = allReleases)
        }
    }

    private data class FetchOutcome(val source: String, val url: String, val httpCode: Int, val json: String)

    private fun fetchRemoteManifest(baseUrl: String): FetchOutcome? {
        return try {
            val timestamp = System.currentTimeMillis()
            val rand = (1000..9999).random()
            val sep = if (baseUrl.contains("?")) "&" else "?"
            val noCacheUrl = "$baseUrl${sep}nocache=$timestamp&rand=$rand"

            val request = Request.Builder()
                .url(noCacheUrl)
                .cacheControl(CacheControl.FORCE_NETWORK)
                .header("Cache-Control", "no-cache, no-store, must-revalidate, max-age=0")
                .header("Pragma", "no-cache")
                .header("Expires", "0")
                .header("Accept", "application/json, text/plain, */*")
                .header("User-Agent", "PowerOS-OTA-Client/$CURRENT_VERSION_NAME")
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    val body = response.body?.string()?.trim().orEmpty()
                    if (body.isNotBlank()) FetchOutcome("GitHub Raw", baseUrl, response.code, body) else null
                } else {
                    logWarn("Raw manifest HTTP ${response.code}: $baseUrl")
                    null
                }
            }
        } catch (e: Exception) {
            logError("Exception fetching raw manifest: ${e.message}", e)
            null
        }
    }

    private fun fetchGithubApiManifest(apiUrl: String): FetchOutcome? {
        return try {
            val timestamp = System.currentTimeMillis()
            val sep = if (apiUrl.contains("?")) "&" else "?"
            val url = "$apiUrl${sep}nocache=$timestamp"

            val request = Request.Builder()
                .url(url)
                .cacheControl(CacheControl.FORCE_NETWORK)
                .header("Cache-Control", "no-cache, no-store, must-revalidate")
                .header("Pragma", "no-cache")
                .header("Accept", "application/vnd.github.v3+json")
                .header("User-Agent", "PowerOS-OTA-Client/$CURRENT_VERSION_NAME")
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    val body = response.body?.string().orEmpty()
                    val json = JSONObject(body)
                    val base64Content = json.optString("content", "")
                        .replace("\n", "")
                        .replace("\r", "")
                        .trim()
                    val decoded = if (base64Content.isNotEmpty()) {
                        base64Content.decodeBase64()?.utf8()
                    } else if (json.has("releases") || json.has("channels") || json.has("stable") || json.has("beta")) {
                        body
                    } else null

                    if (!decoded.isNullOrBlank()) {
                        FetchOutcome("GitHub API", apiUrl, response.code, decoded)
                    } else null
                } else {
                    logWarn("GitHub API HTTP ${response.code}: $apiUrl")
                    null
                }
            }
        } catch (e: Exception) {
            logError("Exception in GitHub API fetch: ${e.message}", e)
            null
        }
    }

    /**
     * Parses ALL releases from updater.json (prioritizing the canonical "releases" array,
     * with resilient fallback to legacy "channels", top-level "stable"/"beta", and root fields).
     */
    fun parseAllReleasesJson(jsonString: String): List<UpdateRelease> {
        if (jsonString.isBlank()) return emptyList()
        val results = mutableListOf<UpdateRelease>()

        try {
            val manifest = gson.fromJson(jsonString, ManifestResponse::class.java)
            if (!manifest?.releases.isNullOrEmpty()) {
                results.addAll(
                    manifest.releases.map { rel ->
                        rel.copy(
                            channel = rel.channel.trim().lowercase().ifBlank { "stable" },
                            version = rel.version.trim(),
                            zipUrl = rel.zipUrl.trim().replace("\\/", "/"),
                            sha256 = rel.sha256.trim().lowercase()
                        )
                    }.filter { it.isValid }
                )
            } else {
                manifest?.channels?.forEach { (ch, rel) ->
                    if (rel.isValid) {
                        results.add(rel.copy(channel = ch.lowercase(), zipUrl = rel.zipUrl.replace("\\/", "/")))
                    }
                }
                manifest?.stable?.takeIf { it.isValid }?.let {
                    results.add(it.copy(channel = "stable", zipUrl = it.zipUrl.replace("\\/", "/")))
                }
                manifest?.beta?.takeIf { it.isValid }?.let {
                    results.add(it.copy(channel = "beta", zipUrl = it.zipUrl.replace("\\/", "/")))
                }
                if (results.isEmpty() && manifest?.versionCode != null && manifest.versionCode > 0) {
                    results.add(
                        UpdateRelease(
                            version = manifest.version.orEmpty().ifBlank { "${manifest.versionCode}.0.0-RELEASE" },
                            versionCode = manifest.versionCode,
                            releaseDate = manifest.releaseDate.orEmpty(),
                            size = manifest.size.orEmpty(),
                            zipUrl = manifest.zipUrl.orEmpty().replace("\\/", "/"),
                            changelog = manifest.changelog.orEmpty(),
                            channel = "stable",
                            sha256 = manifest.sha256.orEmpty(),
                            freeze = manifest.freeze ?: false
                        )
                    )
                }
            }
        } catch (e: Exception) {
            logWarn("Gson parseAllReleasesJson fallback: ${e.message}")
            parseReleaseJsonManualList(jsonString).let { results.addAll(it) }
        }

        return results
            .associateBy { "${it.channel.lowercase()}:${it.versionCode}" }
            .values
            .sortedByDescending { it.versionCode }
    }

    fun parseReleaseJson(jsonString: String, channel: ReleaseChannel = ReleaseChannel.STABLE): UpdateRelease? {
        if (jsonString.isBlank()) return null
        val all = parseAllReleasesJson(jsonString)
        val matching = all.filter { it.channel.equals(channel.tag, ignoreCase = true) }
        if (matching.isNotEmpty()) {
            return matching.filter { !it.freeze }.maxByOrNull { it.versionCode }
                ?: matching.maxByOrNull { it.versionCode }
        }
        return all.firstOrNull { !it.freeze } ?: all.firstOrNull()
            ?: parseReleaseJsonManualList(jsonString).firstOrNull()
    }

    private fun parseReleaseJsonManualList(jsonString: String): List<UpdateRelease> {
        val list = mutableListOf<UpdateRelease>()
        try {
            val root = JSONObject(jsonString)
            if (root.has("releases")) {
                val arr = root.getJSONArray("releases")
                for (i in 0 until arr.length()) {
                    parseSingleJsonObject(arr.getJSONObject(i), null)?.let { list.add(it) }
                }
            } else if (root.has("channels")) {
                val channels = root.getJSONObject("channels")
                channels.keys().forEach { ch ->
                    channels.optJSONObject(ch)?.let { obj ->
                        parseSingleJsonObject(obj, ch)?.let { list.add(it) }
                    }
                }
            } else {
                for (ch in listOf("stable", "beta")) {
                    root.optJSONObject(ch)?.let { obj ->
                        parseSingleJsonObject(obj, ch)?.let { list.add(it) }
                    }
                }
                if (list.isEmpty()) {
                    parseSingleJsonObject(root, "stable")?.let { list.add(it) }
                }
            }
        } catch (_: Exception) {}
        return list
    }

    private fun parseSingleJsonObject(releaseObj: JSONObject, defaultChannel: String?): UpdateRelease? {
        val channel = releaseObj.optString("channel", defaultChannel ?: "stable").trim().lowercase().ifBlank { "stable" }
        val version = when {
            releaseObj.has("version_name") -> releaseObj.optString("version_name")
            releaseObj.has("version") -> releaseObj.optString("version")
            releaseObj.has("versionName") -> releaseObj.optString("versionName")
            releaseObj.has("release_version") -> releaseObj.optString("release_version")
            else -> ""
        }.trim()

        val versionCode = when {
            releaseObj.has("version_code") -> releaseObj.optInt("version_code", 0)
            releaseObj.has("versionCode") -> releaseObj.optInt("versionCode", 0)
            releaseObj.has("v_code") -> releaseObj.optInt("v_code", 0)
            releaseObj.has("build_number") -> releaseObj.optInt("build_number", 0)
            else -> 0
        }

        if (versionCode <= 0 && version.isBlank()) return null

        val releaseDate = when {
            releaseObj.has("release_date") -> releaseObj.optString("release_date")
            releaseObj.has("releaseDate") -> releaseObj.optString("releaseDate")
            releaseObj.has("date") -> releaseObj.optString("date")
            else -> ""
        }.trim()

        val zipUrl = when {
            releaseObj.has("zip_url") -> releaseObj.optString("zip_url")
            releaseObj.has("zipUrl") -> releaseObj.optString("zipUrl")
            releaseObj.has("url") -> releaseObj.optString("url")
            releaseObj.has("download_url") -> releaseObj.optString("download_url")
            releaseObj.has("downloadUrl") -> releaseObj.optString("downloadUrl")
            else -> ""
        }.replace("\\/", "/").trim()

        return UpdateRelease(
            version = version.ifBlank { "$versionCode.0.0-RELEASE" },
            versionCode = versionCode,
            releaseDate = releaseDate,
            size = releaseObj.optString("size", releaseObj.optString("package_size", "")).trim(),
            zipUrl = zipUrl,
            changelog = releaseObj.optString("changelog", releaseObj.optString("change_log", releaseObj.optString("description", ""))).trim(),
            channel = channel,
            sha256 = releaseObj.optString("sha256", releaseObj.optString("checksum", "")).trim().lowercase(),
            freeze = releaseObj.optBoolean("freeze", releaseObj.optBoolean("is_frozen", false))
        )
    }

    fun parseAnnouncementJson(jsonString: String): SystemAnnouncement? {
        if (jsonString.isBlank()) return null
        return try {
            val manifest = gson.fromJson(jsonString, ManifestResponse::class.java)
            manifest.announcement?.takeIf { it.title.isNotBlank() || it.message.isNotBlank() }
        } catch (_: Exception) {
            try {
                val root = JSONObject(jsonString)
                if (root.has("announcement")) {
                    val ann = root.getJSONObject("announcement")
                    val title = ann.optString("title", ann.optString("announcement_title", "")).trim()
                    val message = ann.optString("message", ann.optString("body", "")).trim()
                    val date = ann.optString("date", ann.optString("release_date", "")).trim()
                    if (title.isNotBlank() || message.isNotBlank()) {
                        SystemAnnouncement(title = title, date = date, message = message)
                    } else null
                } else null
            } catch (_: Exception) {
                null
            }
        }
    }

    fun cancelDownload() {
        cancelRequested.set(true)
    }

    suspend fun startDownload(context: Context, release: UpdateRelease) = withContext(Dispatchers.IO) {
        downloadMutex.withLock {
            if (release.zipUrl.isBlank()) {
                _statusFlow.value = SystemUpdateStatus.ERROR
                _userFeedbackFlow.tryEmit("Release has no valid download URL")
                return@withContext
            }

            cancelRequested.set(false)
            _statusFlow.value = SystemUpdateStatus.DOWNLOADING
            _latestReleaseFlow.value = release
            _downloadProgressFlow.value = 0
            _downloadMetricsFlow.value = Pair("Connecting...", "")
            _isDownloadResumingFlow.value = false

            val extension = if (release.zipUrl.lowercase().endsWith(".apk")) "apk" else "zip"
            val targetDir = context.getExternalFilesDir(null) ?: context.filesDir
            val targetFile = File(targetDir, "poweros_update_${release.versionCode}.$extension")
            val result = downloadReleaseToFile(
                release = release,
                targetFile = targetFile,
                onProgress = { progress, speed, eta, resuming ->
                    _downloadProgressFlow.value = progress
                    _downloadMetricsFlow.value = Pair(speed, eta)
                    _isDownloadResumingFlow.value = resuming
                    updateNotificationProgress(context, progress, release.version)
                }
            )

            when (result) {
                is DownloadResult.Success -> {
                    _downloadedFileFlow.value = result.file.absolutePath
                    _downloadProgressFlow.value = 100
                    _downloadMetricsFlow.value = Pair("Verified • ${result.computedSha256.take(10)}…", "")
                    _statusFlow.value = SystemUpdateStatus.READY_TO_INSTALL
                    OtaStateStore.saveDownloadedFile(context, release, result.file.absolutePath)
                    _userFeedbackFlow.tryEmit("Update ${release.version} verified and ready to install!")
                }
                is DownloadResult.Cancelled -> {
                    _downloadMetricsFlow.value = Pair("Paused", "")
                    _statusFlow.value = SystemUpdateStatus.UPDATE_AVAILABLE
                    _userFeedbackFlow.tryEmit("Download paused — tap Resume to continue")
                }
                is DownloadResult.Error -> {
                    _downloadMetricsFlow.value = Pair("Failed", "")
                    _statusFlow.value = SystemUpdateStatus.ERROR
                    _userFeedbackFlow.tryEmit(result.message)
                }
            }
        }
    }

    sealed interface DownloadResult {
        data class Success(val file: File, val bytesTotal: Long, val computedSha256: String) : DownloadResult
        data object Cancelled : DownloadResult
        data class Error(val message: String) : DownloadResult
    }

    /**
     * Pure download + ZIP/APK header + SHA-256 verification routine (directly testable on JVM).
     */
    suspend fun downloadReleaseToFile(
        release: UpdateRelease,
        targetFile: File,
        client: OkHttpClient = httpClient,
        onProgress: ((progress: Int, speedText: String, etaText: String, isResuming: Boolean) -> Unit)? = null
    ): DownloadResult = withContext(Dispatchers.IO) {
        var existingLength = if (targetFile.exists()) targetFile.length() else 0L
        val resumingAttempt = existingLength > 0

        try {
            var response = executeDownloadRequest(client, release.zipUrl, existingLength)

            // If server returns 416 Range Not Satisfiable, reset partial file and retry from 0
            if (response.code == 416 && existingLength > 0) {
                response.close()
                targetFile.delete()
                existingLength = 0L
                response = executeDownloadRequest(client, release.zipUrl, 0L)
            }

            response.use { resp ->
                val isResume = resp.code == 206 && existingLength > 0
                val isFresh = resp.code == 200

                if (!isResume && !isFresh) {
                    return@withContext DownloadResult.Error("Download server error: HTTP ${resp.code} ${resp.message}")
                }

                val body = resp.body
                    ?: return@withContext DownloadResult.Error("Empty response body from update server")

                val contentLen = body.contentLength()
                val totalBytes = if (isResume && contentLen > 0) existingLength + contentLen else contentLen

                targetFile.parentFile?.mkdirs()
                val raf = if (isResume) RandomAccessFile(targetFile, "rw").apply { seek(existingLength) } else null
                val fos = if (!isResume) {
                    existingLength = 0L
                    FileOutputStream(targetFile)
                } else null

                val buffer = ByteArray(32 * 1024)
                var bytesDownloaded = existingLength
                var lastProgress = -1
                var lastMetricTime = System.currentTimeMillis()
                var bytesSinceLastMetric = 0L
                var currentSpeed = if (isResume) "Resuming..." else "Downloading..."
                var currentEta = ""

                try {
                    body.byteStream().use { input ->
                        var read: Int
                        while (input.read(buffer).also { read = it } != -1) {
                            if (cancelRequested.get()) {
                                return@withContext DownloadResult.Cancelled
                            }
                            if (raf != null) {
                                raf.write(buffer, 0, read)
                            } else {
                                fos?.write(buffer, 0, read)
                            }
                            bytesDownloaded += read
                            bytesSinceLastMetric += read

                            val now = System.currentTimeMillis()
                            val timeDiff = now - lastMetricTime
                            if (timeDiff >= 500) {
                                val speedBps = (bytesSinceLastMetric * 1000) / timeDiff
                                val speedMb = speedBps / (1024.0 * 1024.0)
                                currentSpeed = String.format(Locale.US, "%.2f MB/s", speedMb)
                                if (totalBytes > 0 && speedBps > 0) {
                                    val remainingBytes = (totalBytes - bytesDownloaded).coerceAtLeast(0L)
                                    val etaSec = remainingBytes / speedBps
                                    currentEta = if (etaSec > 60) "${etaSec / 60}m ${etaSec % 60}s left" else "${etaSec}s left"
                                }
                                lastMetricTime = now
                                bytesSinceLastMetric = 0L
                            }

                            if (totalBytes > 0) {
                                val progress = ((bytesDownloaded * 100) / totalBytes).toInt().coerceIn(0, 100)
                                if (progress != lastProgress) {
                                    lastProgress = progress
                                    onProgress?.invoke(progress, currentSpeed, currentEta, resumingAttempt && isResume)
                                }
                            }
                        }
                    }
                } finally {
                    raf?.close()
                    fos?.close()
                }

                // Verify ZIP/APK header (both start with PK\x03\x04)
                val isValidHeader = NativeSecurityBridge.verifyPayloadHeader(targetFile)
                if (!isValidHeader) {
                    targetFile.delete()
                    return@withContext DownloadResult.Error("Verification failed: corrupted package header")
                }

                val computedHash = NativeSecurityBridge.computeSha256(targetFile.absolutePath)
                if (release.sha256.isNotBlank()) {
                    val matches = NativeSecurityBridge.verifyIntegrity(targetFile.absolutePath, release.sha256)
                    if (!matches) {
                        targetFile.delete()
                        return@withContext DownloadResult.Error(
                            "Verification failed: SHA-256 mismatch (expected ${release.sha256.take(10)}…, got ${computedHash.take(10)}…)"
                        )
                    }
                }

                DownloadResult.Success(targetFile, bytesDownloaded, computedHash)
            }
        } catch (e: Exception) {
            DownloadResult.Error("Download interrupted: ${e.message ?: "Unknown network failure"}")
        }
    }

    private fun executeDownloadRequest(client: OkHttpClient, url: String, existingLength: Long): okhttp3.Response {
        val reqBuilder = Request.Builder()
            .url(url)
            .cacheControl(CacheControl.FORCE_NETWORK)
            .header("User-Agent", "PowerOS-OTA-Client/$CURRENT_VERSION_NAME")
        if (existingLength > 0) {
            reqBuilder.header("Range", "bytes=$existingLength-")
        }
        return client.newCall(reqBuilder.build()).execute()
    }

    suspend fun executeInstall(context: Context, release: UpdateRelease, customPath: String? = null): Boolean = withContext(Dispatchers.IO) {
        val extension = if (release.zipUrl.lowercase().endsWith(".apk")) "apk" else "zip"
        val targetFile = if (!customPath.isNullOrBlank()) {
            File(customPath)
        } else {
            val targetDir = context.getExternalFilesDir(null) ?: context.filesDir
            File(targetDir, "poweros_update_${release.versionCode}.$extension")
        }

        if (!targetFile.exists()) {
            _userFeedbackFlow.tryEmit("Update package file not found on device storage")
            return@withContext false
        }

        try {
            logInfo("Initiating package installation for ${targetFile.absolutePath}")
            val packageInstaller = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            val sessionId = packageInstaller.createSession(params)
            val session = packageInstaller.openSession(sessionId)

            session.openWrite("package", 0, targetFile.length()).use { out ->
                targetFile.inputStream().use { input ->
                    input.copyTo(out)
                }
                session.fsync(out)
            }

            val intent = Intent(context, MainActivity::class.java)
            val pendingIntent = PendingIntent.getActivity(
                context,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            session.commit(pendingIntent.intentSender)
            session.close()

            _userFeedbackFlow.tryEmit("Package installation submitted to Android PackageInstaller")
            true
        } catch (e: Exception) {
            logError("Installation failed: ${e.message}", e)
            _userFeedbackFlow.tryEmit("Package verified at ${targetFile.name}. System install notice: ${e.message}")
            false
        }
    }

    fun setLiveAnnouncement(announcement: SystemAnnouncement) {
        _announcementFlow.value = announcement
    }

    fun setLiveRelease(channel: ReleaseChannel, release: UpdateRelease) {
        _latestReleaseFlow.value = release
        val currentList = _allReleasesFlow.value.toMutableList()
        currentList.removeAll { it.channel.equals(channel.tag, ignoreCase = true) && it.versionCode == release.versionCode }
        currentList.add(release)
        _allReleasesFlow.value = currentList.sortedByDescending { it.versionCode }

        val isNewer = release.versionCode > CURRENT_VERSION_CODE && !release.freeze
        if (isNewer) {
            _statusFlow.value = SystemUpdateStatus.UPDATE_AVAILABLE
        }
    }

    fun setStatus(status: SystemUpdateStatus) {
        _statusFlow.value = status
    }

    fun setDownloadedFile(path: String?) {
        _downloadedFileFlow.value = path
    }

    private fun updateNotificationProgress(context: Context, progress: Int, version: String) {
        createNotificationChannel(context)
        val builder = NotificationCompat.Builder(context, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Downloading Power OS $version")
            .setContentText("$progress% completed")
            .setProgress(100, progress, false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)

        try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, builder.build())
        } catch (_: SecurityException) {}
    }

    fun showUpdateAvailableNotification(context: Context, release: UpdateRelease) {
        createNotificationChannel(context)
        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            context,
            101,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(context, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Power OS ${release.version} Available")
            .setContentText("New ${release.channel} update (${release.size.ifBlank { "ready" }}) is available to download.")
            .setAutoCancel(true)
            .setContentIntent(pi)
        try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID + 1, builder.build())
        } catch (_: SecurityException) {}
    }

    private fun createNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                NOTIFICATION_CHANNEL_ID,
                "Power OS System Updates",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows real-time download and verification status for OTA updates."
            }
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            manager?.createNotificationChannel(channel)
        }
    }
}
