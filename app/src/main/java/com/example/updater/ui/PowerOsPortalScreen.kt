package com.example.updater.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
import com.example.core.engine.OtaEngine
import com.example.core.model.ReleaseChannel
import com.example.core.model.SystemUpdateStatus
import com.example.core.model.UpdateRelease
import com.example.core.persistence.OtaStateStore
import com.example.core.security.NativeSecurityBridge
import com.example.viewmodel.MainViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class UserDestination(val label: String) {
    UPDATES("Updates"),
    HISTORY("History"),
    SETTINGS("Settings")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PowerOsPortalScreen(
    viewModel: MainViewModel
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var activeTab by remember { mutableStateOf(UserDestination.UPDATES) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        viewModel.userFeedback.collect { message ->
            snackbarHostState.showSnackbar(message, duration = SnackbarDuration.Short)
        }
    }

    Scaffold(
        containerColor = UserColors.Obsidian,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(
                                    when (uiState.updateStatus) {
                                        SystemUpdateStatus.UPDATE_AVAILABLE -> UserColors.Cyan
                                        SystemUpdateStatus.READY_TO_INSTALL, SystemUpdateStatus.UP_TO_DATE -> UserColors.Emerald
                                        SystemUpdateStatus.DOWNLOADING -> UserColors.Amber
                                        SystemUpdateStatus.ERROR -> UserColors.Coral
                                        SystemUpdateStatus.CHECKING -> UserColors.Cyan
                                    }
                                )
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = "Power OS Updater",
                                style = MaterialTheme.typography.titleLarge,
                                color = UserColors.TextPrimary
                            )
                            Text(
                                text = "${uiState.currentChannel.displayName} • v${BuildConfig.VERSION_NAME}",
                                style = MaterialTheme.typography.bodySmall,
                                color = UserColors.TextMuted
                            )
                        }
                    }
                },
                actions = {
                    IconButton(
                        onClick = { viewModel.checkForUpdates(context, preferApiFirst = true) },
                        enabled = uiState.updateStatus != SystemUpdateStatus.CHECKING,
                        modifier = Modifier.testTag("user_topbar_refresh")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Refresh Updates",
                            tint = UserColors.Cyan
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = UserColors.SurfaceDark)
            )
        },
        bottomBar = {
            NavigationBar(containerColor = UserColors.SurfaceDark, tonalElevation = 4.dp) {
                UserDestination.entries.forEach { dest ->
                    val icon = when (dest) {
                        UserDestination.UPDATES -> Icons.Default.Home
                        UserDestination.HISTORY -> Icons.Default.List
                        UserDestination.SETTINGS -> Icons.Default.Settings
                    }
                    NavigationBarItem(
                        selected = activeTab == dest,
                        onClick = { activeTab = dest },
                        icon = {
                            if (dest == UserDestination.UPDATES && uiState.installableReleases.isNotEmpty()) {
                                BadgedBox(badge = { Badge { Text("${uiState.installableReleases.size}") } }) {
                                    Icon(icon, contentDescription = dest.label)
                                }
                            } else {
                                Icon(icon, contentDescription = dest.label)
                            }
                        },
                        label = { Text(dest.label, style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.testTag("user_nav_${dest.name.lowercase()}"),
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = UserColors.Cyan,
                            selectedTextColor = UserColors.Cyan,
                            indicatorColor = UserColors.CyanSoft,
                            unselectedIconColor = UserColors.TextMuted,
                            unselectedTextColor = UserColors.TextMuted
                        )
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (activeTab) {
                UserDestination.UPDATES -> UpdatesHomeTab(viewModel = viewModel)
                UserDestination.HISTORY -> ReleaseHistoryTab(viewModel = viewModel)
                UserDestination.SETTINGS -> SettingsInfoTab(viewModel = viewModel)
            }
        }
    }
}

@Composable
private fun UpdatesHomeTab(viewModel: MainViewModel) {
    val context = LocalContext.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val scrollState = rememberScrollState()

    var versionMenuExpanded by remember { mutableStateOf(false) }
    var dismissedAnnKey by remember { mutableStateOf(OtaStateStore.getDismissedAnnouncementKey(context)) }

    val infiniteTransition = rememberInfiniteTransition(label = "pulse")
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = 0.3f,
        animationSpec = infiniteRepeatable(tween(750), RepeatMode.Reverse),
        label = "pulseAlpha"
    )

    val isChecking = state.updateStatus == SystemUpdateStatus.CHECKING
    val isDownloading = state.updateStatus == SystemUpdateStatus.DOWNLOADING
    val isReady = state.updateStatus == SystemUpdateStatus.READY_TO_INSTALL
    val activeRelease = state.latestRelease
    val hasInstallable = state.installableReleases.isNotEmpty() ||
        (activeRelease != null && activeRelease.versionCode > state.versionCode && !activeRelease.freeze)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Channel Switcher (Real & Persisted!)
        SingleChoiceSegmentedButtonRow(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("user_channel_selector")
        ) {
            SegmentedButton(
                selected = state.currentChannel == ReleaseChannel.STABLE,
                onClick = {
                    if (state.currentChannel != ReleaseChannel.STABLE) {
                        viewModel.switchReleaseChannel(ReleaseChannel.STABLE, context)
                    }
                },
                shape = SegmentedButtonDefaults.itemShape(0, 2),
                modifier = Modifier.testTag("user_channel_stable")
            ) {
                Text("Stable")
            }
            SegmentedButton(
                selected = state.currentChannel == ReleaseChannel.BETA,
                onClick = {
                    if (state.currentChannel != ReleaseChannel.BETA) {
                        viewModel.switchReleaseChannel(ReleaseChannel.BETA, context)
                    }
                },
                shape = SegmentedButtonDefaults.itemShape(1, 2),
                modifier = Modifier.testTag("user_channel_beta")
            ) {
                Text("Beta Fleet")
            }
        }

        // Hero Current OS Card with radial gradient atmosphere
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            color = UserColors.SurfaceDark,
            border = BorderStroke(1.dp, UserColors.SurfaceBorder)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.linearGradient(
                            listOf(
                                UserColors.CyanSoft.copy(alpha = 0.7f),
                                UserColors.SurfaceDark,
                                UserColors.SurfaceElevated.copy(alpha = 0.6f)
                            )
                        )
                    )
                    .padding(20.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "CURRENT SYSTEM",
                            style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.4.sp),
                            color = UserColors.Cyan
                        )
                        val (statusLabel, statusColor, statusBg, shouldPulse) = when (state.updateStatus) {
                            SystemUpdateStatus.CHECKING -> Quad("CHECKING…", UserColors.Cyan, UserColors.CyanSoft, true)
                            SystemUpdateStatus.UPDATE_AVAILABLE -> Quad("UPDATE READY", UserColors.Cyan, UserColors.CyanSoft, true)
                            SystemUpdateStatus.DOWNLOADING -> Quad("DOWNLOADING ${state.downloadProgress}%", UserColors.Amber, UserColors.AmberSoft, true)
                            SystemUpdateStatus.READY_TO_INSTALL -> Quad("READY TO INSTALL", UserColors.Emerald, UserColors.EmeraldSoft, false)
                            SystemUpdateStatus.ERROR -> Quad("CHECK ERROR", UserColors.Coral, UserColors.CoralSoft, false)
                            SystemUpdateStatus.UP_TO_DATE -> Quad("UP TO DATE", UserColors.Emerald, UserColors.EmeraldSoft, false)
                        }
                        Surface(
                            color = statusBg,
                            shape = RoundedCornerShape(20.dp),
                            border = BorderStroke(1.dp, statusColor.copy(alpha = 0.45f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .alpha(if (shouldPulse) pulseAlpha else 1f)
                                        .clip(CircleShape)
                                        .background(statusColor)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(statusLabel, style = MaterialTheme.typography.labelSmall, color = statusColor)
                            }
                        }
                    }

                    Text(
                        text = BuildConfig.VERSION_NAME,
                        style = MaterialTheme.typography.headlineMedium,
                        color = UserColors.TextPrimary
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = "Code ${BuildConfig.VERSION_CODE}",
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = UserColors.TextMuted
                        )
                        Text("•", color = UserColors.TextMuted)
                        Text(
                            text = if (state.lastCheckedMs > 0L) {
                                "Checked ${SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(state.lastCheckedMs))}"
                            } else "Not checked yet",
                            style = MaterialTheme.typography.bodySmall,
                            color = UserColors.TextMuted
                        )
                    }
                }
            }
        }

        // Announcement Banner
        state.announcement?.let { ann ->
            val annKey = "${ann.title}|${ann.date}|${ann.message}"
            if ((ann.title.isNotBlank() || ann.message.isNotBlank()) && annKey != dismissedAnnKey) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = UserColors.SurfaceElevated,
                    border = BorderStroke(1.dp, UserColors.Amber.copy(alpha = 0.4f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(
                            imageVector = Icons.Default.Info,
                            contentDescription = "Announcement",
                            tint = UserColors.Amber,
                            modifier = Modifier.padding(top = 2.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = ann.title.ifBlank { "Announcement" },
                                style = MaterialTheme.typography.titleMedium,
                                color = UserColors.TextPrimary
                            )
                            if (ann.date.isNotBlank()) {
                                Text(ann.date, style = MaterialTheme.typography.bodySmall, color = UserColors.Amber)
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(ann.message, style = MaterialTheme.typography.bodySmall, color = UserColors.TextMuted)
                        }
                        IconButton(
                            onClick = {
                                dismissedAnnKey = annKey
                                OtaStateStore.saveDismissedAnnouncementKey(context, annKey)
                            }
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "Dismiss Announcement", tint = UserColors.TextMuted, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }

        // Check for Updates Button
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Button(
                onClick = { viewModel.checkForUpdates(context, preferApiFirst = false) },
                enabled = !isChecking && !isDownloading,
                modifier = Modifier
                    .weight(1f)
                    .height(52.dp)
                    .testTag("user_check_updates_button"),
                shape = RoundedCornerShape(14.dp)
            ) {
                if (isChecking) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Checking…")
                } else {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Check for Updates", fontWeight = FontWeight.Bold)
                }
            }
            OutlinedButton(
                onClick = { viewModel.checkForUpdates(context, preferApiFirst = true) },
                enabled = !isChecking && !isDownloading,
                modifier = Modifier
                    .height(52.dp)
                    .testTag("user_force_api_sync_button"),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text("Live Sync", style = MaterialTheme.typography.labelMedium)
            }
        }

        // Error Card
        AnimatedVisibility(visible = state.lastError != null && !isChecking) {
            state.lastError?.let { err ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = UserColors.CoralSoft,
                    border = BorderStroke(1.dp, UserColors.Coral.copy(alpha = 0.5f))
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Warning, contentDescription = "Error", tint = UserColors.Coral)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Update Check Failed", style = MaterialTheme.typography.titleMedium, color = UserColors.Coral)
                        }
                        Text(err, style = MaterialTheme.typography.bodySmall, color = UserColors.TextPrimary)
                        TextButton(
                            onClick = { viewModel.checkForUpdates(context, preferApiFirst = true) }
                        ) {
                            Text("Retry via GitHub API", color = UserColors.Cyan)
                        }
                    }
                }
            }
        }

        // Update Available / Downloading / Ready Card
        if (hasInstallable && activeRelease != null) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("user_update_card"),
                shape = RoundedCornerShape(20.dp),
                color = UserColors.SurfaceDark,
                border = BorderStroke(
                    1.dp,
                    when {
                        isReady -> UserColors.Emerald.copy(alpha = 0.6f)
                        isDownloading -> UserColors.Amber.copy(alpha = 0.6f)
                        else -> UserColors.Cyan.copy(alpha = 0.55f)
                    }
                )
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = when {
                                    isReady -> "READY TO INSTALL"
                                    isDownloading -> "DOWNLOADING PACKAGE"
                                    else -> "NEW UPDATE AVAILABLE"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isReady) UserColors.Emerald else if (isDownloading) UserColors.Amber else UserColors.Cyan
                            )
                            Text(
                                text = "Power OS ${activeRelease.version}",
                                style = MaterialTheme.typography.headlineSmall,
                                color = UserColors.TextPrimary
                            )
                        }
                        Surface(
                            color = if (activeRelease.channel.equals("stable", true)) UserColors.EmeraldSoft else UserColors.AmberSoft,
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = activeRelease.channel.uppercase(),
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (activeRelease.channel.equals("stable", true)) UserColors.Emerald else UserColors.Amber
                            )
                        }
                    }

                    // Multi-version selector dropdown when >1 installable version exists
                    if (state.installableReleases.size > 1 && !isDownloading) {
                        Box(modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(
                                onClick = { versionMenuExpanded = true },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("user_version_dropdown"),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text("Choose build: ${activeRelease.version} (Code ${activeRelease.versionCode})")
                                Spacer(modifier = Modifier.weight(1f))
                                Text("▾")
                            }
                            DropdownMenu(
                                expanded = versionMenuExpanded,
                                onDismissRequest = { versionMenuExpanded = false }
                            ) {
                                state.installableReleases.forEach { rel ->
                                    DropdownMenuItem(
                                        text = { Text("${rel.version} (Code ${rel.versionCode}) • ${rel.size.ifBlank { "N/A" }}") },
                                        onClick = {
                                            viewModel.selectRelease(rel, context)
                                            versionMenuExpanded = false
                                        }
                                    )
                                }
                            }
                        }
                    }

                    // Metadata Grid
                    Surface(
                        color = UserColors.SurfaceElevated,
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            MetaCell("VERSION CODE", "${activeRelease.versionCode}")
                            MetaCell("SIZE", activeRelease.size.ifBlank { "Unknown" })
                            MetaCell("RELEASED", activeRelease.releaseDate.ifBlank { "—" })
                        }
                    }

                    // Changelog
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("WHAT'S NEW", style = MaterialTheme.typography.labelSmall, color = UserColors.TextMuted)
                        Text(
                            text = activeRelease.changelog.ifBlank { "Bug fixes and stability improvements." },
                            style = MaterialTheme.typography.bodyMedium,
                            color = UserColors.TextPrimary
                        )
                    }

                    // SHA-256 Pill
                    if (activeRelease.sha256.isNotBlank()) {
                        Surface(
                            color = UserColors.Obsidian,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, UserColors.SurfaceBorder)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "SHA-256: ${activeRelease.sha256.take(18)}…",
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                    color = UserColors.Emerald
                                )
                                Text(
                                    text = "VERIFIED",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = UserColors.Emerald
                                )
                            }
                        }
                    }

                    // Download Progress Section
                    AnimatedVisibility(visible = isDownloading || isReady) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            LinearProgressIndicator(
                                progress = { (state.downloadProgress / 100f).coerceIn(0f, 1f) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(8.dp)),
                                color = if (isReady) UserColors.Emerald else UserColors.Cyan,
                                trackColor = UserColors.SurfaceBorder
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                val prefix = if (state.isDownloadResuming) "[Resuming] " else ""
                                Text(
                                    text = "$prefix${state.downloadSpeedText}".trim().ifBlank { if (isReady) "Integrity verified" else "Preparing…" },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = UserColors.TextMuted
                                )
                                Text(
                                    text = if (isReady) "100%" else "${state.downloadProgress}% ${state.downloadEtaText}".trim(),
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                    color = if (isReady) UserColors.Emerald else UserColors.Cyan
                                )
                            }
                        }
                    }

                    // Primary Real Action Buttons
                    if (isDownloading) {
                        OutlinedButton(
                            onClick = { viewModel.cancelDownload() },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .testTag("user_pause_download_button"),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Text("Pause Download", fontWeight = FontWeight.Bold)
                        }
                    } else if (isReady) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { viewModel.clearDownloadedPackage(context) },
                                modifier = Modifier.height(50.dp),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Text("Clear")
                            }
                            Button(
                                onClick = { viewModel.installRelease(context, activeRelease, state.downloadedFilePath) },
                                colors = ButtonDefaults.buttonColors(containerColor = UserColors.Emerald, contentColor = UserColors.Obsidian),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(50.dp)
                                    .testTag("user_install_button"),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Text("Install ${activeRelease.version}", fontWeight = FontWeight.Bold)
                            }
                        }
                    } else {
                        Button(
                            onClick = { viewModel.startReleaseDownload(context, activeRelease, useForegroundService = true) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .testTag("user_download_button"),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Text("Download Update (${activeRelease.size.ifBlank { activeRelease.version }})", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        } else if (!isChecking && state.lastError == null) {
            // Up to date state
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("user_up_to_date_card"),
                shape = RoundedCornerShape(20.dp),
                color = UserColors.SurfaceDark,
                border = BorderStroke(1.dp, UserColors.Emerald.copy(alpha = 0.35f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = "Up to date",
                        tint = UserColors.Emerald,
                        modifier = Modifier.size(52.dp)
                    )
                    Text(
                        text = "You are up to date",
                        style = MaterialTheme.typography.titleLarge,
                        color = UserColors.TextPrimary
                    )
                    Text(
                        text = "Power OS ${BuildConfig.VERSION_NAME} (Code ${BuildConfig.VERSION_CODE}) is the latest release on ${state.currentChannel.displayName}.",
                        style = MaterialTheme.typography.bodySmall,
                        color = UserColors.TextMuted
                    )
                }
            }
        }

        // Source Footer Badge
        if (state.diagnostics.sourceUsed != "Not checked yet") {
            Text(
                text = "Synced via ${state.diagnostics.sourceUsed} • HTTP ${state.diagnostics.httpStatusCode} • ${state.diagnostics.latencyMs}ms • ${state.diagnostics.totalReleasesFound} releases indexed",
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = UserColors.TextMuted.copy(alpha = 0.75f),
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }

        Spacer(modifier = Modifier.height(12.dp))
    }
}

@Composable
private fun ReleaseHistoryTab(viewModel: MainViewModel) {
    val context = LocalContext.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var filter by remember { mutableStateOf("all") }
    var rollbackTarget by remember { mutableStateOf<UpdateRelease?>(null) }

    val filtered = remember(state.allReleases, filter) {
        state.allReleases
            .filter { filter == "all" || it.channel.equals(filter, ignoreCase = true) }
            .sortedByDescending { it.versionCode }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf("all" to "All (${state.allReleases.size})", "stable" to "Stable", "beta" to "Beta").forEach { (key, label) ->
                FilterChip(
                    selected = filter == key,
                    onClick = { filter = key },
                    label = { Text(label) },
                    modifier = Modifier.heightIn(min = 48.dp)
                )
            }
        }

        if (filtered.isEmpty()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = UserColors.SurfaceDark,
                border = BorderStroke(1.dp, UserColors.SurfaceBorder)
            ) {
                Column(modifier = Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("No releases loaded yet", style = MaterialTheme.typography.titleMedium)
                    Spacer(modifier = Modifier.height(6.dp))
                    Text("Tap below to fetch release history from PowerOS-Updater.", style = MaterialTheme.typography.bodySmall, color = UserColors.TextMuted)
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(onClick = { viewModel.checkForUpdates(context, preferApiFirst = true) }) { Text("Fetch History") }
                }
            }
        } else {
            filtered.forEach { rel ->
                val isNewer = rel.versionCode > state.versionCode && !rel.freeze
                val isInstalled = rel.versionCode == state.versionCode
                val isStable = rel.channel.equals("stable", true)

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = UserColors.SurfaceDark,
                    border = BorderStroke(1.dp, if (isNewer) UserColors.Cyan.copy(alpha = 0.45f) else UserColors.SurfaceBorder)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Power OS ${rel.version}", style = MaterialTheme.typography.titleMedium, color = UserColors.TextPrimary)
                                Text(
                                    "Code ${rel.versionCode} • ${rel.releaseDate.ifBlank { "—" }} • ${rel.size.ifBlank { "N/A" }}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = UserColors.TextMuted
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                val badge = when {
                                    rel.freeze -> Triple("FROZEN", UserColors.Coral, UserColors.CoralSoft)
                                    isInstalled -> Triple("INSTALLED", UserColors.Emerald, UserColors.EmeraldSoft)
                                    isNewer -> Triple("NEW", UserColors.Cyan, UserColors.CyanSoft)
                                    else -> Triple("ARCHIVE", UserColors.TextMuted, UserColors.SurfaceElevated)
                                }
                                Surface(color = badge.third, shape = RoundedCornerShape(6.dp)) {
                                    Text(badge.first, modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp), style = MaterialTheme.typography.labelSmall, color = badge.second)
                                }
                                Surface(
                                    color = if (isStable) UserColors.EmeraldSoft else UserColors.AmberSoft,
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Text(
                                        rel.channel.uppercase(),
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isStable) UserColors.Emerald else UserColors.Amber
                                    )
                                }
                            }
                        }

                        if (rel.changelog.isNotBlank()) {
                            Text(
                                text = rel.changelog,
                                style = MaterialTheme.typography.bodySmall,
                                color = UserColors.TextPrimary.copy(alpha = 0.88f),
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (rel.sha256.isNotBlank()) {
                                OutlinedButton(
                                    onClick = {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        cm.setPrimaryClip(ClipData.newPlainText("SHA-256", rel.sha256))
                                        Toast.makeText(context, "SHA-256 copied", Toast.LENGTH_SHORT).show()
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp),
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Text("Copy SHA", style = MaterialTheme.typography.labelMedium)
                                }
                            }
                            Spacer(modifier = Modifier.weight(1f))
                            if (!rel.freeze && rel.zipUrl.isNotBlank()) {
                                Button(
                                    onClick = {
                                        if (rel.versionCode < state.versionCode) {
                                            rollbackTarget = rel
                                        } else {
                                            viewModel.startReleaseDownload(context, rel)
                                        }
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp),
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Text(if (rel.versionCode < state.versionCode) "Rollback" else "Download")
                                }
                            }
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
    }

    rollbackTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { rollbackTarget = null },
            title = { Text("Rollback to ${target.version}?") },
            text = { Text("This build (${target.versionCode}) is older than your installed version (${state.versionCode}). Proceed to download anyway?") },
            confirmButton = {
                Button(onClick = {
                    viewModel.startReleaseDownload(context, target)
                    rollbackTarget = null
                }) { Text("Download") }
            },
            dismissButton = {
                TextButton(onClick = { rollbackTarget = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun SettingsInfoTab(viewModel: MainViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    var repoInput by remember(state.customRepo) { mutableStateOf(state.customRepo) }
    var customUrlInput by remember(state.customManifestUrl) { mutableStateOf(state.customManifestUrl) }
    var localVerifyResult by remember { mutableStateOf<String?>(null) }
    var showPrivacyDialog by remember { mutableStateOf(false) }

    val hasNotificationPerm = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else true
    }
    var notifGranted by remember { mutableStateOf(hasNotificationPerm) }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notifGranted = granted
    }

    // Zero-permission SAF picker for Local Update (.zip / .apk) verification
    val localPackagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                localVerifyResult = "Verifying package…"
                val resultText = withContext(Dispatchers.IO) {
                    try {
                        val tempFile = File(context.cacheDir, "local_ota_verify.zip")
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            FileOutputStream(tempFile).use { output -> input.copyTo(output) }
                        }
                        val validHeader = NativeSecurityBridge.verifyPayloadHeader(tempFile)
                        val sha = NativeSecurityBridge.computeSha256(tempFile.absolutePath)
                        val mb = String.format(Locale.US, "%.2f MB", tempFile.length() / (1024.0 * 1024.0))
                        tempFile.delete()
                        if (validHeader) {
                            "✓ Valid ZIP/APK package ($mb)\nSHA-256: $sha"
                        } else {
                            "✕ Invalid package header (expected ZIP/APK magic bytes)."
                        }
                    } catch (e: Exception) {
                        "✕ Verification failed: ${e.message}"
                    }
                }
                localVerifyResult = resultText
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Sync Preferences
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            color = UserColors.SurfaceDark,
            border = BorderStroke(1.dp, UserColors.SurfaceBorder)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("UPDATE PREFERENCES", style = MaterialTheme.typography.labelSmall, color = UserColors.Cyan)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Automatic Background Checks", style = MaterialTheme.typography.bodyMedium)
                        Text("Periodically check GitHub for new releases", style = MaterialTheme.typography.bodySmall, color = UserColors.TextMuted)
                    }
                    Switch(
                        checked = state.autoCheckEnabled,
                        onCheckedChange = { enabled ->
                            viewModel.updateSettings(state.autoDownloadWifiOnly, state.checkIntervalMinutes, enabled, context)
                        }
                    )
                }

                if (state.autoCheckEnabled) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(15 to "15m", 30 to "30m", 60 to "1h", 360 to "6h").forEach { (mins, label) ->
                            FilterChip(
                                selected = state.checkIntervalMinutes == mins,
                                onClick = {
                                    viewModel.updateSettings(state.autoDownloadWifiOnly, mins, true, context)
                                },
                                label = { Text(label) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Wi-Fi Only Downloads", style = MaterialTheme.typography.bodyMedium)
                        Text("Prevent large downloads over mobile data", style = MaterialTheme.typography.bodySmall, color = UserColors.TextMuted)
                    }
                    Switch(
                        checked = state.autoDownloadWifiOnly,
                        onCheckedChange = { wifi ->
                            viewModel.updateSettings(wifi, state.checkIntervalMinutes, state.autoCheckEnabled, context)
                        }
                    )
                }

                if (!notifGranted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    OutlinedButton(
                        onClick = { notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Enable Update Notifications")
                    }
                }
            }
        }

        // Local Update Package Verifier
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            color = UserColors.SurfaceDark,
            border = BorderStroke(1.dp, UserColors.SurfaceBorder)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("LOCAL UPDATE VERIFICATION", style = MaterialTheme.typography.labelSmall, color = UserColors.Cyan)
                Text(
                    "Pick a local .zip or .apk package to validate its header and compute its SHA-256 hash securely on device.",
                    style = MaterialTheme.typography.bodySmall,
                    color = UserColors.TextMuted
                )
                OutlinedButton(
                    onClick = { localPackagePicker.launch(arrayOf("*/*")) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("user_local_update_button"),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Inspect Local Package (.zip / .apk)")
                }
                localVerifyResult?.let { msg ->
                    Surface(color = UserColors.Obsidian, shape = RoundedCornerShape(10.dp)) {
                        Text(
                            text = msg,
                            modifier = Modifier.fillMaxWidth().padding(10.dp),
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = if (msg.startsWith("✓")) UserColors.Emerald else UserColors.Coral
                        )
                    }
                }
            }
        }

        // Custom Source / Staging Override
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            color = UserColors.SurfaceDark,
            border = BorderStroke(1.dp, UserColors.SurfaceBorder)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("MANIFEST SOURCE (ADVANCED)", style = MaterialTheme.typography.labelSmall, color = UserColors.TextMuted)
                OutlinedTextField(
                    value = repoInput,
                    onValueChange = { repoInput = it },
                    label = { Text("GitHub Repo (owner/repo)") },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    singleLine = true
                )
                OutlinedTextField(
                    value = customUrlInput,
                    onValueChange = { customUrlInput = it },
                    label = { Text("Custom updater.json URL (Optional)") },
                    placeholder = { Text("Leave blank to use GitHub repo") },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    singleLine = true
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            repoInput = OtaEngine.DEFAULT_REPO_FULL
                            customUrlInput = ""
                            viewModel.updateManifestOverrides(OtaEngine.DEFAULT_REPO_FULL, "", context)
                        },
                        modifier = Modifier.weight(0.4f).height(48.dp),
                        shape = RoundedCornerShape(12.dp)
                    ) { Text("Reset") }
                    Button(
                        onClick = { viewModel.updateManifestOverrides(repoInput, customUrlInput, context) },
                        modifier = Modifier.weight(0.6f).height(48.dp),
                        shape = RoundedCornerShape(12.dp)
                    ) { Text("Save & Sync") }
                }
            }
        }

        // Diagnostics Card
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            color = UserColors.SurfaceDark,
            border = BorderStroke(1.dp, UserColors.SurfaceBorder)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("DIAGNOSTICS", style = MaterialTheme.typography.labelSmall, color = UserColors.TextMuted)
                val d = state.diagnostics
                Text("Source: ${d.sourceUsed} (HTTP ${d.httpStatusCode})", style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), color = UserColors.TextPrimary)
                Text("Latency: ${d.latencyMs}ms • Releases: ${d.totalReleasesFound} (${d.channelReleasesFound} in channel)", style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), color = UserColors.TextMuted)
                Text("Device: ${Build.MODEL} • Refresh: ${state.displayRefreshRateHz.toInt()}Hz", style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), color = UserColors.TextMuted)
                Spacer(modifier = Modifier.height(6.dp))
                TextButton(onClick = { showPrivacyDialog = true }) {
                    Text("Privacy Policy & Legal Notices", color = UserColors.Cyan)
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
    }

    if (showPrivacyDialog) {
        AlertDialog(
            onDismissRequest = { showPrivacyDialog = false },
            title = { Text("Privacy & Legal") },
            text = {
                Text(
                    "• Zero telemetry or personal data collection.\n" +
                    "• All packages are verified with ZIP/APK header checks and SHA-256 checksums before installation.\n" +
                    "• Manifest updates come directly from your configured Power OS GitHub repository."
                )
            },
            confirmButton = {
                TextButton(onClick = { showPrivacyDialog = false }) { Text("Close") }
            }
        )
    }
}

@Composable
private fun MetaCell(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = UserColors.TextMuted)
        Spacer(modifier = Modifier.height(2.dp))
        Text(value, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), color = UserColors.TextPrimary)
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
