package com.example.core.model

import androidx.annotation.Keep
import com.example.core.engine.OtaDiagnostics
import com.example.core.engine.OtaEngine

@Keep
enum class DialogType {
    BETA_SECTION,
    NOTIFICATIONS,
    PRIVACY_LEGAL,
    SETTINGS
}

@Keep
data class AppEngineState(
    val appName: String = "Power OS Updater",
    val versionName: String = "2.1.0-RELEASE",
    val versionCode: Int = 210,
    val isInitialized: Boolean = false,
    val renderPipelineActive: Boolean = true,
    val hardwareAccelerated: Boolean = true,
    val displayRefreshRateHz: Float = 60.0f,
    val targetFrameTimeBudgetMs: Float = 16.67f,
    val lifecycleStateDescription: String = "Created",
    val updateStatus: SystemUpdateStatus = SystemUpdateStatus.UP_TO_DATE,
    val currentChannel: ReleaseChannel = ReleaseChannel.STABLE,
    val announcement: SystemAnnouncement? = null,
    val latestRelease: UpdateRelease? = null,
    val allReleases: List<UpdateRelease> = emptyList(),
    val installableReleases: List<UpdateRelease> = emptyList(),
    val downloadProgress: Int = 0,
    val downloadedFilePath: String? = null,
    val autoDownloadWifiOnly: Boolean = false,
    val autoCheckEnabled: Boolean = true,
    val checkIntervalMinutes: Int = 15,
    val customManifestUrl: String = "",
    val customRepo: String = OtaEngine.DEFAULT_REPO_FULL,
    val lastCheckedMs: Long = 0L,
    val activeDialog: DialogType? = null,
    val downloadSpeedText: String = "",
    val downloadEtaText: String = "",
    val isDownloadResuming: Boolean = false,
    val lastError: String? = null,
    val diagnostics: OtaDiagnostics = OtaDiagnostics()
)

sealed interface AppEngineEvent {
    data class CoreInitialized(val timestampMs: Long) : AppEngineEvent
    data class DisplayRefreshRateUpdated(val refreshRateHz: Float, val frameBudgetMs: Float) : AppEngineEvent
    data class LifecycleUpdated(val stateName: String) : AppEngineEvent
    data class UpdateStatusChanged(val status: SystemUpdateStatus) : AppEngineEvent
    data class UpdateDownloadCompleted(val filePath: String) : AppEngineEvent
    data class ChannelChanged(val channel: ReleaseChannel) : AppEngineEvent
    data class DownloadMetricsUpdated(val speedText: String, val etaText: String) : AppEngineEvent
}
