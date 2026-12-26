package com.example.core.persistence

import android.content.Context
import android.content.SharedPreferences
import com.example.core.engine.OtaEngine
import com.example.core.model.AppEngineState
import com.example.core.model.ReleaseChannel
import com.example.core.model.SystemAnnouncement
import com.example.core.model.SystemUpdateStatus
import com.example.core.model.UpdateRelease

object OtaStateStore {
    private const val PREFS_NAME = "power_os_ota_state_prefs"

    private const val KEY_STATUS = "key_update_status"
    private const val KEY_CHANNEL = "key_channel"
    private const val KEY_PROGRESS = "key_download_progress"
    private const val KEY_FILE_PATH = "key_downloaded_file_path"
    private const val KEY_WIFI_ONLY = "key_auto_download_wifi"
    private const val KEY_AUTO_CHECK = "key_auto_check_enabled"
    private const val KEY_INTERVAL = "key_check_interval"
    private const val KEY_CUSTOM_MANIFEST_URL = "key_custom_manifest_url"
    private const val KEY_CUSTOM_REPO = "key_custom_repo"
    private const val KEY_LAST_CHECKED_MS = "key_last_checked_ms"
    private const val KEY_DISMISSED_ANN_KEY = "key_dismissed_ann_key"

    private const val KEY_VER_NAME = "key_rel_ver_name"
    private const val KEY_VER_CODE = "key_rel_ver_code"
    private const val KEY_VER_DATE = "key_rel_ver_date"
    private const val KEY_VER_SIZE = "key_rel_ver_size"
    private const val KEY_VER_URL = "key_rel_ver_url"
    private const val KEY_VER_CHANGELOG = "key_rel_ver_changelog"
    private const val KEY_VER_SHA256 = "key_rel_ver_sha256"
    private const val KEY_VER_FREEZE = "key_rel_ver_freeze"

    private const val KEY_ANN_TITLE = "key_ann_title"
    private const val KEY_ANN_DATE = "key_ann_date"
    private const val KEY_ANN_MSG = "key_ann_msg"

    private fun getPrefs(context: Context): SharedPreferences {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    fun saveState(context: Context, state: AppEngineState) {
        val prefs = getPrefs(context)
        prefs.edit().apply {
            putString(KEY_STATUS, state.updateStatus.name)
            putString(KEY_CHANNEL, state.currentChannel.name)
            putInt(KEY_PROGRESS, state.downloadProgress)
            putString(KEY_FILE_PATH, state.downloadedFilePath)
            putBoolean(KEY_WIFI_ONLY, state.autoDownloadWifiOnly)
            putBoolean(KEY_AUTO_CHECK, state.autoCheckEnabled)
            putInt(KEY_INTERVAL, state.checkIntervalMinutes)
            putString(KEY_CUSTOM_MANIFEST_URL, state.customManifestUrl)
            putString(KEY_CUSTOM_REPO, state.customRepo)

            val release = state.latestRelease
            if (release != null) {
                putString(KEY_VER_NAME, release.version)
                putInt(KEY_VER_CODE, release.versionCode)
                putString(KEY_VER_DATE, release.releaseDate)
                putString(KEY_VER_SIZE, release.size)
                putString(KEY_VER_URL, release.zipUrl)
                putString(KEY_VER_CHANGELOG, release.changelog)
                putString(KEY_VER_SHA256, release.sha256)
                putBoolean(KEY_VER_FREEZE, release.freeze)
            }

            val ann = state.announcement
            if (ann != null) {
                putString(KEY_ANN_TITLE, ann.title)
                putString(KEY_ANN_DATE, ann.date)
                putString(KEY_ANN_MSG, ann.message)
            }
            apply()
        }
    }

    fun loadState(context: Context): AppEngineState {
        val prefs = getPrefs(context)
        val statusName = prefs.getString(KEY_STATUS, SystemUpdateStatus.UP_TO_DATE.name)
        val status = try {
            SystemUpdateStatus.valueOf(statusName ?: SystemUpdateStatus.UP_TO_DATE.name)
        } catch (_: Exception) {
            SystemUpdateStatus.UP_TO_DATE
        }

        val channel = getSavedChannel(context)
        val progress = prefs.getInt(KEY_PROGRESS, 0)
        val filePath = prefs.getString(KEY_FILE_PATH, null)
        val wifiOnly = prefs.getBoolean(KEY_WIFI_ONLY, false)
        val autoCheck = prefs.getBoolean(KEY_AUTO_CHECK, true)
        val interval = prefs.getInt(KEY_INTERVAL, 15)
        val customUrl = prefs.getString(KEY_CUSTOM_MANIFEST_URL, "").orEmpty()
        val customRepo = prefs.getString(KEY_CUSTOM_REPO, OtaEngine.DEFAULT_REPO_FULL).orEmpty()
        val lastChecked = prefs.getLong(KEY_LAST_CHECKED_MS, 0L)

        val relVersion = prefs.getString(KEY_VER_NAME, null)
        val release = if (relVersion != null) {
            UpdateRelease(
                version = relVersion,
                versionCode = prefs.getInt(KEY_VER_CODE, 0),
                releaseDate = prefs.getString(KEY_VER_DATE, "").orEmpty(),
                size = prefs.getString(KEY_VER_SIZE, "").orEmpty(),
                zipUrl = prefs.getString(KEY_VER_URL, "").orEmpty(),
                changelog = prefs.getString(KEY_VER_CHANGELOG, "").orEmpty(),
                channel = channel.tag,
                sha256 = prefs.getString(KEY_VER_SHA256, "").orEmpty(),
                freeze = prefs.getBoolean(KEY_VER_FREEZE, false)
            )
        } else null

        val annTitle = prefs.getString(KEY_ANN_TITLE, null)
        val announcement = if (annTitle != null) {
            SystemAnnouncement(
                title = annTitle,
                date = prefs.getString(KEY_ANN_DATE, "").orEmpty(),
                message = prefs.getString(KEY_ANN_MSG, "").orEmpty()
            )
        } else null

        return AppEngineState(
            updateStatus = status,
            currentChannel = channel,
            downloadProgress = progress,
            downloadedFilePath = filePath,
            autoDownloadWifiOnly = wifiOnly,
            autoCheckEnabled = autoCheck,
            checkIntervalMinutes = interval,
            customManifestUrl = customUrl,
            customRepo = customRepo.ifBlank { OtaEngine.DEFAULT_REPO_FULL },
            lastCheckedMs = lastChecked,
            latestRelease = release,
            announcement = announcement
        )
    }

    fun getSavedChannel(context: Context): ReleaseChannel {
        val name = getPrefs(context).getString(KEY_CHANNEL, ReleaseChannel.STABLE.name)
        return try {
            ReleaseChannel.valueOf(name ?: ReleaseChannel.STABLE.name)
        } catch (_: Exception) {
            ReleaseChannel.STABLE
        }
    }

    fun saveChannel(context: Context, channel: ReleaseChannel) {
        getPrefs(context).edit().putString(KEY_CHANNEL, channel.name).apply()
    }

    fun getCustomManifestUrl(context: Context): String {
        return getPrefs(context).getString(KEY_CUSTOM_MANIFEST_URL, "").orEmpty()
    }

    fun getCustomRepo(context: Context): String {
        return getPrefs(context).getString(KEY_CUSTOM_REPO, OtaEngine.DEFAULT_REPO_FULL)
            .orEmpty()
            .ifBlank { OtaEngine.DEFAULT_REPO_FULL }
    }

    fun saveManifestOverrides(context: Context, repo: String, manifestUrl: String) {
        getPrefs(context).edit()
            .putString(KEY_CUSTOM_REPO, repo.trim().ifBlank { OtaEngine.DEFAULT_REPO_FULL })
            .putString(KEY_CUSTOM_MANIFEST_URL, manifestUrl.trim())
            .apply()
    }

    fun saveLastChecked(context: Context, timestampMs: Long) {
        getPrefs(context).edit().putLong(KEY_LAST_CHECKED_MS, timestampMs).apply()
    }

    fun getDismissedAnnouncementKey(context: Context): String {
        return getPrefs(context).getString(KEY_DISMISSED_ANN_KEY, "").orEmpty()
    }

    fun saveDismissedAnnouncementKey(context: Context, key: String) {
        getPrefs(context).edit().putString(KEY_DISMISSED_ANN_KEY, key).apply()
    }

    fun saveAnnouncement(context: Context, ann: SystemAnnouncement) {
        getPrefs(context).edit().apply {
            putString(KEY_ANN_TITLE, ann.title)
            putString(KEY_ANN_DATE, ann.date)
            putString(KEY_ANN_MSG, ann.message)
            apply()
        }
    }

    fun saveLatestRelease(context: Context, release: UpdateRelease) {
        getPrefs(context).edit().apply {
            putString(KEY_VER_NAME, release.version)
            putInt(KEY_VER_CODE, release.versionCode)
            putString(KEY_VER_DATE, release.releaseDate)
            putString(KEY_VER_SIZE, release.size)
            putString(KEY_VER_URL, release.zipUrl)
            putString(KEY_VER_CHANGELOG, release.changelog)
            putString(KEY_VER_SHA256, release.sha256)
            putBoolean(KEY_VER_FREEZE, release.freeze)
            if (release.versionCode > OtaEngine.CURRENT_VERSION_CODE && !release.freeze) {
                putString(KEY_STATUS, SystemUpdateStatus.UPDATE_AVAILABLE.name)
            }
            apply()
        }
    }

    fun saveDownloadedFile(context: Context, release: UpdateRelease, filePath: String) {
        getPrefs(context).edit().apply {
            putString(KEY_FILE_PATH, filePath)
            putInt(KEY_PROGRESS, 100)
            putString(KEY_VER_NAME, release.version)
            putInt(KEY_VER_CODE, release.versionCode)
            putString(KEY_STATUS, SystemUpdateStatus.READY_TO_INSTALL.name)
            apply()
        }
    }
}
