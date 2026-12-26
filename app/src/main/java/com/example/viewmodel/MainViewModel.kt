package com.example.viewmodel

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.dispatcher.DefaultDispatcherProvider
import com.example.core.dispatcher.DispatcherProvider
import com.example.core.engine.OtaEngine
import com.example.core.model.AppEngineState
import com.example.core.model.DialogType
import com.example.core.model.ReleaseChannel
import com.example.core.model.SystemUpdateStatus
import com.example.core.model.UpdateRelease
import com.example.core.persistence.OtaStateStore
import com.example.core.repository.SystemCoreRepository
import com.example.core.service.OtaDownloadService
import com.example.core.worker.OtaCheckWorker
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

class MainViewModel(
    private val repository: SystemCoreRepository = SystemCoreRepository(DefaultDispatcherProvider()),
    private val dispatchers: DispatcherProvider = DefaultDispatcherProvider()
) : ViewModel() {

    companion object {
        private const val TAG = "[OTA_CRITICAL_LOG]"
    }

    private val _uiState = MutableStateFlow(AppEngineState())
    val uiState: StateFlow<AppEngineState> = _uiState.asStateFlow()

    private val _userFeedback = MutableSharedFlow<String>(extraBufferCapacity = 10)
    val userFeedback: SharedFlow<String> = _userFeedback.asSharedFlow()

    private var realtimePollingJob: Job? = null
    private var isCheckingInProgress = false

    init {
        initializeCoreEngine()
        observeOtaEngineFlows()
    }

    private fun initializeCoreEngine() {
        viewModelScope.launch(dispatchers.main) {
            val initialState = repository.loadInitialCoreState()
            _uiState.value = initialState
        }
    }

    private fun observeOtaEngineFlows() {
        viewModelScope.launch(dispatchers.main) {
            OtaEngine.statusFlow.collect { status ->
                val current = _uiState.value
                _uiState.value = current.copy(updateStatus = status)
            }
        }

        viewModelScope.launch(dispatchers.main) {
            OtaEngine.downloadProgressFlow.collect { progress ->
                _uiState.value = _uiState.value.copy(downloadProgress = progress)
            }
        }

        viewModelScope.launch(dispatchers.main) {
            OtaEngine.downloadMetricsFlow.collect { (speed, eta) ->
                _uiState.value = _uiState.value.copy(
                    downloadSpeedText = speed,
                    downloadEtaText = eta
                )
            }
        }

        viewModelScope.launch(dispatchers.main) {
            OtaEngine.isDownloadResumingFlow.collect { isResuming ->
                _uiState.value = _uiState.value.copy(isDownloadResuming = isResuming)
            }
        }

        viewModelScope.launch(dispatchers.main) {
            OtaEngine.latestReleaseFlow.collect { release ->
                if (release != null && release.isValid) {
                    val current = _uiState.value
                    _uiState.value = current.copy(latestRelease = release)
                }
            }
        }

        viewModelScope.launch(dispatchers.main) {
            OtaEngine.allReleasesFlow.collect { list ->
                val current = _uiState.value
                val installable = list
                    .filter { it.channel.equals(current.currentChannel.tag, ignoreCase = true) }
                    .filter { it.versionCode > current.versionCode && !it.freeze }
                    .sortedByDescending { it.versionCode }
                _uiState.value = current.copy(
                    allReleases = list,
                    installableReleases = installable
                )
            }
        }

        viewModelScope.launch(dispatchers.main) {
            OtaEngine.announcementFlow.collect { announcement ->
                if (announcement != null) {
                    _uiState.value = _uiState.value.copy(announcement = announcement)
                }
            }
        }

        viewModelScope.launch(dispatchers.main) {
            OtaEngine.diagnosticsFlow.collect { diag ->
                _uiState.value = _uiState.value.copy(
                    diagnostics = diag,
                    lastCheckedMs = if (diag.checkedAtMs > 0L) diag.checkedAtMs else _uiState.value.lastCheckedMs,
                    lastError = diag.lastError
                )
            }
        }

        viewModelScope.launch(dispatchers.main) {
            OtaEngine.downloadedFileFlow.collect { path ->
                if (path != null) {
                    _uiState.value = _uiState.value.copy(downloadedFilePath = path)
                }
            }
        }

        viewModelScope.launch(dispatchers.main) {
            OtaEngine.userFeedbackFlow.collect { message ->
                _userFeedback.tryEmit(message)
            }
        }
    }

    fun startRealtimePolling(context: Context) {
        realtimePollingJob?.cancel()
        realtimePollingJob = viewModelScope.launch(dispatchers.io) {
            while (isActive) {
                delay(30_000)
                val current = _uiState.value
                if (current.autoCheckEnabled && current.updateStatus != SystemUpdateStatus.DOWNLOADING) {
                    performUpdateCheck(context.applicationContext, isBackground = true)
                }
            }
        }
    }

    fun checkForUpdates(context: Context, preferApiFirst: Boolean = false) {
        viewModelScope.launch(dispatchers.main) {
            performUpdateCheck(context.applicationContext, isBackground = false, preferApiFirst = preferApiFirst)
        }
    }

    private suspend fun performUpdateCheck(
        context: Context,
        isBackground: Boolean,
        preferApiFirst: Boolean = false
    ) {
        if (isCheckingInProgress) return
        isCheckingInProgress = true

        if (!isBackground && _uiState.value.updateStatus != SystemUpdateStatus.DOWNLOADING) {
            _uiState.value = _uiState.value.copy(
                updateStatus = SystemUpdateStatus.CHECKING,
                lastError = null
            )
        }

        val currentState = _uiState.value
        val channel = currentState.currentChannel

        when (
            val result = OtaEngine.checkForUpdates(
                context = context,
                channel = channel,
                customManifestUrl = currentState.customManifestUrl,
                customRepo = currentState.customRepo,
                preferApiFirst = preferApiFirst
            )
        ) {
            is OtaEngine.CheckResult.UpdateFound -> {
                val activeRelease = result.release
                val existingDownloaded = _uiState.value.downloadedFilePath
                val isAlreadyDownloaded = !existingDownloaded.isNullOrBlank() &&
                    File(existingDownloaded).exists() &&
                    existingDownloaded.contains("_${activeRelease.versionCode}.")
                _uiState.value = _uiState.value.copy(
                    updateStatus = if (isAlreadyDownloaded) SystemUpdateStatus.READY_TO_INSTALL else SystemUpdateStatus.UPDATE_AVAILABLE,
                    latestRelease = activeRelease,
                    installableReleases = result.installableReleases,
                    allReleases = result.allReleases,
                    lastError = null
                )
                if (!isBackground) {
                    _userFeedback.tryEmit("New update available: ${activeRelease.version}")
                }
            }
            is OtaEngine.CheckResult.UpToDate -> {
                _uiState.value = _uiState.value.copy(
                    updateStatus = SystemUpdateStatus.UP_TO_DATE,
                    allReleases = result.allReleases,
                    installableReleases = emptyList(),
                    lastError = null
                )
                if (!isBackground) {
                    _userFeedback.tryEmit("You are up to date on ${channel.displayName}")
                }
            }
            is OtaEngine.CheckResult.Error -> {
                _uiState.value = _uiState.value.copy(
                    updateStatus = SystemUpdateStatus.ERROR,
                    lastError = result.message
                )
                if (!isBackground) {
                    _userFeedback.tryEmit(result.message)
                }
            }
        }
        isCheckingInProgress = false
    }

    fun selectRelease(release: UpdateRelease, context: Context) {
        val current = _uiState.value
        val ext = if (release.zipUrl.lowercase().endsWith(".apk")) "apk" else "zip"
        val targetDir = context.getExternalFilesDir(null) ?: context.filesDir
        val candidate = File(targetDir, "poweros_update_${release.versionCode}.$ext")
        val ready = candidate.exists() && candidate.length() > 0L

        _uiState.value = current.copy(
            latestRelease = release,
            downloadedFilePath = if (ready) candidate.absolutePath else current.downloadedFilePath,
            updateStatus = if (ready) SystemUpdateStatus.READY_TO_INSTALL else SystemUpdateStatus.UPDATE_AVAILABLE,
            downloadProgress = if (ready) 100 else 0
        )
    }

    fun startReleaseDownload(context: Context, release: UpdateRelease, useForegroundService: Boolean = false) {
        val state = _uiState.value
        if (state.autoDownloadWifiOnly && !OtaEngine.isWifiConnected(context)) {
            _userFeedback.tryEmit("Wi-Fi only mode is enabled. Disable it in Settings to use mobile data.")
            return
        }
        if (release.zipUrl.isBlank()) {
            _userFeedback.tryEmit("This release does not have a valid download URL.")
            return
        }
        _uiState.value = state.copy(
            latestRelease = release,
            updateStatus = SystemUpdateStatus.DOWNLOADING,
            downloadProgress = 0,
            lastError = null
        )
        if (useForegroundService) {
            try {
                OtaDownloadService.startDownload(context.applicationContext, release)
                return
            } catch (e: Exception) {
                Log.w(TAG, "Foreground service fallback to direct coroutine: ${e.message}")
            }
        }
        viewModelScope.launch(dispatchers.io) {
            OtaEngine.startDownload(context.applicationContext, release)
        }
    }

    fun cancelDownload() {
        OtaEngine.cancelDownload()
    }

    fun triggerDownloadOrInstall(context: Context) {
        val state = _uiState.value
        val release = state.latestRelease ?: return

        when (state.updateStatus) {
            SystemUpdateStatus.UPDATE_AVAILABLE, SystemUpdateStatus.ERROR -> {
                startReleaseDownload(context, release)
            }
            SystemUpdateStatus.READY_TO_INSTALL -> {
                viewModelScope.launch(dispatchers.io) {
                    OtaEngine.executeInstall(context.applicationContext, release, state.downloadedFilePath)
                }
            }
            else -> {}
        }
    }

    fun installRelease(context: Context, release: UpdateRelease, filePath: String? = null) {
        viewModelScope.launch(dispatchers.io) {
            OtaEngine.executeInstall(context.applicationContext, release, filePath)
        }
    }

    fun restorePersistedState(context: Context) {
        viewModelScope.launch(dispatchers.io) {
            val saved = OtaStateStore.loadState(context)
            val base = repository.loadInitialCoreState(context)
            _uiState.value = base.copy(
                currentChannel = saved.currentChannel,
                autoDownloadWifiOnly = saved.autoDownloadWifiOnly,
                autoCheckEnabled = saved.autoCheckEnabled,
                checkIntervalMinutes = saved.checkIntervalMinutes,
                customManifestUrl = saved.customManifestUrl,
                customRepo = saved.customRepo,
                lastCheckedMs = saved.lastCheckedMs,
                downloadedFilePath = saved.downloadedFilePath,
                announcement = saved.announcement,
                latestRelease = saved.latestRelease ?: base.latestRelease
            )
            OtaCheckWorker.schedulePeriodicCheck(
                context.applicationContext,
                intervalMinutes = saved.checkIntervalMinutes,
                enabled = saved.autoCheckEnabled
            )
        }
    }

    fun saveCurrentState(context: Context) {
        viewModelScope.launch(dispatchers.io) {
            OtaStateStore.saveState(context, _uiState.value)
        }
    }

    fun updateDisplayMetrics(refreshRateHz: Float) {
        viewModelScope.launch(dispatchers.default) {
            val budget = repository.calculateFrameBudget(refreshRateHz)
            _uiState.value = _uiState.value.copy(
                displayRefreshRateHz = refreshRateHz,
                targetFrameTimeBudgetMs = budget
            )
        }
    }

    fun updateLifecycleState(stateName: String) {
        _uiState.value = _uiState.value.copy(lifecycleStateDescription = stateName)
    }

    fun switchReleaseChannel(channel: ReleaseChannel, context: Context) {
        OtaStateStore.saveChannel(context, channel)
        val all = _uiState.value.allReleases
        val installable = all
            .filter { it.channel.equals(channel.tag, ignoreCase = true) }
            .filter { it.versionCode > _uiState.value.versionCode && !it.freeze }
            .sortedByDescending { it.versionCode }
        _uiState.value = _uiState.value.copy(
            currentChannel = channel,
            installableReleases = installable,
            latestRelease = installable.firstOrNull()
        )
        checkForUpdates(context)
    }

    fun updateSettings(wifiOnly: Boolean, intervalMinutes: Int, autoCheckEnabled: Boolean = true, context: Context? = null) {
        _uiState.value = _uiState.value.copy(
            autoDownloadWifiOnly = wifiOnly,
            checkIntervalMinutes = intervalMinutes,
            autoCheckEnabled = autoCheckEnabled
        )
        if (context != null) {
            OtaStateStore.saveState(context, _uiState.value)
            OtaCheckWorker.schedulePeriodicCheck(context.applicationContext, intervalMinutes, autoCheckEnabled)
        }
    }

    fun updateManifestOverrides(repo: String, manifestUrl: String, context: Context) {
        val cleanRepo = repo.trim().ifBlank { OtaEngine.DEFAULT_REPO_FULL }
        val cleanUrl = manifestUrl.trim()
        OtaStateStore.saveManifestOverrides(context, cleanRepo, cleanUrl)
        _uiState.value = _uiState.value.copy(
            customRepo = cleanRepo,
            customManifestUrl = cleanUrl
        )
        checkForUpdates(context)
    }

    fun clearDownloadedPackage(context: Context) {
        val path = _uiState.value.downloadedFilePath
        if (!path.isNullOrBlank()) {
            try { File(path).delete() } catch (_: Exception) {}
        }
        _uiState.value = _uiState.value.copy(
            downloadedFilePath = null,
            downloadProgress = 0,
            updateStatus = if (_uiState.value.installableReleases.isNotEmpty()) {
                SystemUpdateStatus.UPDATE_AVAILABLE
            } else {
                SystemUpdateStatus.UP_TO_DATE
            }
        )
        OtaEngine.setDownloadedFile(null)
        _userFeedback.tryEmit("Cleared cached update package")
    }

    fun onBetaSectionClicked() {
        _uiState.value = _uiState.value.copy(activeDialog = DialogType.BETA_SECTION)
    }

    fun onNotificationsClicked() {
        _uiState.value = _uiState.value.copy(activeDialog = DialogType.NOTIFICATIONS)
    }

    fun onPrivacyLegalClicked() {
        _uiState.value = _uiState.value.copy(activeDialog = DialogType.PRIVACY_LEGAL)
    }

    fun onSettingsClicked() {
        _uiState.value = _uiState.value.copy(activeDialog = DialogType.SETTINGS)
    }

    fun dismissDialog() {
        _uiState.value = _uiState.value.copy(activeDialog = null)
    }

    override fun onCleared() {
        super.onCleared()
        realtimePollingJob?.cancel()
    }
}
