package com.example.updater

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.BuildConfig
import com.example.core.engine.OtaEngine
import com.example.core.model.UpdateRelease
import com.example.updater.ui.UserColors
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OtaUpdaterScreen(
    updateChecker: UpdateChecker = remember { UpdateChecker() },
    onBack: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val scrollState = rememberScrollState()

    var selectedChannel by remember { mutableStateOf("stable") }
    var isLoading by remember { mutableStateOf(false) }
    var updateResult by remember { mutableStateOf<UpdateAvailable?>(null) }
    var selectedRelease by remember { mutableStateOf<Release?>(null) }
    var isVersionDropdownOpen by remember { mutableStateOf(false) }
    var isDownloading by remember { mutableStateOf(false) }
    var downloadProgress by remember { mutableIntStateOf(0) }

    fun runUpdateCheck(preferApi: Boolean = false) {
        coroutineScope.launch {
            isLoading = true
            val result = updateChecker.checkForUpdates(
                channel = selectedChannel,
                currentVersionCode = BuildConfig.VERSION_CODE,
                preferApiFirst = preferApi
            )
            updateResult = result
            selectedRelease = result.latestRelease
            isLoading = false
        }
    }

    LaunchedEffect(selectedChannel) {
        runUpdateCheck()
    }

    Scaffold(
        containerColor = UserColors.Obsidian,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "Power OS Updater",
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                        )
                        Text(
                            text = "OTA System Updates",
                            style = MaterialTheme.typography.bodySmall,
                            color = UserColors.TextMuted
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = { runUpdateCheck(preferApi = true) },
                        enabled = !isLoading,
                        modifier = Modifier.testTag("ota_screen_refresh")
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
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(scrollState)
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                SegmentedButton(
                    selected = selectedChannel == "stable",
                    onClick = { if (selectedChannel != "stable") selectedChannel = "stable" },
                    shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2)
                ) { Text("Stable Channel") }
                SegmentedButton(
                    selected = selectedChannel == "beta",
                    onClick = { if (selectedChannel != "beta") selectedChannel = "beta" },
                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2)
                ) { Text("Beta Fleet") }
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = UserColors.SurfaceElevated,
                border = BorderStroke(1.dp, UserColors.SurfaceBorder)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            text = "CURRENT INSTALLED OS",
                            style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.2.sp),
                            color = UserColors.Cyan
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = BuildConfig.VERSION_NAME,
                            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold)
                        )
                        Text(
                            text = "Build Version Code: ${BuildConfig.VERSION_CODE}",
                            style = MaterialTheme.typography.bodySmall,
                            color = UserColors.TextMuted
                        )
                    }
                    Surface(color = UserColors.CyanSoft, shape = RoundedCornerShape(12.dp)) {
                        Text(
                            text = "Active",
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = UserColors.Cyan
                        )
                    }
                }
            }

            updateResult?.announcement?.let { ann ->
                if (ann.title.isNotBlank() || ann.message.isNotBlank()) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = UserColors.SurfaceElevated,
                        border = BorderStroke(1.dp, UserColors.Amber.copy(alpha = 0.4f)),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Icon(Icons.Default.Info, contentDescription = "Announcement", tint = UserColors.Amber)
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                if (ann.title.isNotBlank()) {
                                    Text(ann.title, style = MaterialTheme.typography.titleMedium)
                                }
                                if (ann.date.isNotBlank()) {
                                    Text(ann.date, style = MaterialTheme.typography.labelSmall, color = UserColors.Amber)
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(ann.message, style = MaterialTheme.typography.bodyMedium, color = UserColors.TextMuted)
                            }
                        }
                    }
                }
            }

            Button(
                onClick = { runUpdateCheck() },
                modifier = Modifier.fillMaxWidth().height(52.dp),
                enabled = !isLoading && !isDownloading,
                shape = RoundedCornerShape(14.dp)
            ) {
                if (isLoading) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                    Spacer(modifier = Modifier.width(10.dp))
                    Text("Checking GitHub…")
                } else {
                    Icon(Icons.Default.Refresh, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Check for Updates", fontWeight = FontWeight.Bold)
                }
            }

            updateResult?.errorMessage?.let { error ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = UserColors.CoralSoft,
                    border = BorderStroke(1.dp, UserColors.Coral.copy(alpha = 0.5f)),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Warning, contentDescription = "Error", tint = UserColors.Coral)
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text("Update Check Failed", style = MaterialTheme.typography.titleSmall, color = UserColors.Coral)
                            Text(error, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }

            if (updateResult != null && !updateResult!!.isAvailable && updateResult!!.errorMessage == null && !isLoading) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = UserColors.SurfaceDark,
                    border = BorderStroke(1.dp, UserColors.Emerald.copy(alpha = 0.4f))
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(Icons.Default.CheckCircle, contentDescription = "Up to Date", tint = UserColors.Emerald, modifier = Modifier.size(54.dp))
                        Spacer(modifier = Modifier.height(14.dp))
                        Text("You are up to date", style = MaterialTheme.typography.titleLarge)
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            "Power OS is running the latest build for this channel (Code ${BuildConfig.VERSION_CODE}).",
                            style = MaterialTheme.typography.bodyMedium,
                            color = UserColors.TextMuted
                        )
                    }
                }
            }

            if (updateResult != null && updateResult!!.isAvailable && !isLoading) {
                val availableList = updateResult!!.availableReleases
                val currentSelection = selectedRelease ?: updateResult!!.latestRelease

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = UserColors.SurfaceDark,
                    border = BorderStroke(1.dp, UserColors.Cyan.copy(alpha = 0.5f))
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("New System Update Ready", style = MaterialTheme.typography.titleMedium, color = UserColors.Cyan)
                            Surface(color = UserColors.CyanSoft, shape = RoundedCornerShape(8.dp)) {
                                Text(
                                    text = currentSelection?.channel?.uppercase() ?: "NEW",
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = UserColors.Cyan
                                )
                            }
                        }

                        if (availableList.size > 1) {
                            Box {
                                OutlinedButton(
                                    onClick = { isVersionDropdownOpen = true },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text("Version: ${currentSelection?.version.orEmpty()} (Code ${currentSelection?.versionCode})")
                                    Spacer(modifier = Modifier.weight(1f))
                                    Icon(Icons.Default.ArrowDropDown, contentDescription = null)
                                }
                                DropdownMenu(
                                    expanded = isVersionDropdownOpen,
                                    onDismissRequest = { isVersionDropdownOpen = false }
                                ) {
                                    availableList.forEach { rel ->
                                        DropdownMenuItem(
                                            text = { Text("${rel.version} (Code ${rel.versionCode}) - ${rel.releaseDate}") },
                                            onClick = {
                                                selectedRelease = rel
                                                isVersionDropdownOpen = false
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        currentSelection?.let { release ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(UserColors.SurfaceElevated)
                                    .padding(14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column {
                                    Text("Target Version", style = MaterialTheme.typography.labelSmall, color = UserColors.TextMuted)
                                    Text(release.version, style = MaterialTheme.typography.titleMedium)
                                    Text("Code ${release.versionCode}", style = MaterialTheme.typography.bodySmall, color = UserColors.TextMuted)
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Text("Download Size", style = MaterialTheme.typography.labelSmall, color = UserColors.TextMuted)
                                    Text(release.size.ifBlank { "N/A" }, style = MaterialTheme.typography.titleMedium)
                                    Text(release.releaseDate, style = MaterialTheme.typography.bodySmall, color = UserColors.TextMuted)
                                }
                            }

                            Column {
                                Text("Changelog", style = MaterialTheme.typography.titleSmall)
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(release.changelog.ifBlank { "No changelog details provided." }, style = MaterialTheme.typography.bodyMedium)
                            }

                            if (isDownloading) {
                                LinearProgressIndicator(
                                    progress = { (downloadProgress / 100f).coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(6.dp))
                                )
                            }

                            Button(
                                onClick = {
                                    coroutineScope.launch {
                                        isDownloading = true
                                        downloadProgress = 0
                                        val mapped = UpdateRelease(
                                            version = release.version,
                                            versionCode = release.versionCode,
                                            releaseDate = release.releaseDate,
                                            size = release.size,
                                            zipUrl = release.downloadUrl,
                                            changelog = release.changelog,
                                            channel = release.channel,
                                            sha256 = release.sha256,
                                            freeze = release.freeze
                                        )
                                        OtaEngine.startDownload(context.applicationContext, mapped)
                                        isDownloading = false
                                        downloadProgress = 100
                                        val ready = OtaEngine.downloadedFileFlow.value
                                        if (ready != null) {
                                            OtaEngine.executeInstall(context.applicationContext, mapped, ready)
                                        }
                                    }
                                },
                                enabled = !isDownloading,
                                modifier = Modifier.fillMaxWidth().height(50.dp),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(
                                    text = if (isDownloading) "Downloading…" else "Download & Install (${release.version})",
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            if (release.downloadUrl.isNotBlank()) {
                                OutlinedButton(
                                    onClick = {
                                        try {
                                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(release.downloadUrl)))
                                        } catch (_: Exception) {
                                            Toast.makeText(context, "Cannot open URL", Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth().height(48.dp),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text("Open Asset in Browser")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
