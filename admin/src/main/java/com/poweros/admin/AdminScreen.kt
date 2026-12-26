package com.poweros.admin

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.poweros.admin.ui.AdminAnnounceTab
import com.poweros.admin.ui.AdminColors
import com.poweros.admin.ui.AdminDeployTab
import com.poweros.admin.ui.AdminDevToolsTab
import com.poweros.admin.ui.AdminReleasesTab
import kotlinx.coroutines.launch

enum class AdminDestination(val label: String) {
    DEPLOY("Deploy"),
    RELEASES("Releases"),
    ANNOUNCE("Announce"),
    DEV("Dev Tools")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdminScreen(
    publisher: ReleasePublisher = remember { ReleasePublisher() }
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("poweros_admin_prefs", Context.MODE_PRIVATE) }

    var repo by remember { mutableStateOf(prefs.getString("key_github_repo", ReleasePublisher.DEFAULT_REPO).orEmpty().ifBlank { ReleasePublisher.DEFAULT_REPO }) }
    var branch by remember { mutableStateOf(prefs.getString("key_github_branch", ReleasePublisher.DEFAULT_BRANCH).orEmpty().ifBlank { ReleasePublisher.DEFAULT_BRANCH }) }
    var manifestPath by remember { mutableStateOf(prefs.getString("key_manifest_path", ReleasePublisher.UPDATER_JSON_PATH).orEmpty().ifBlank { ReleasePublisher.UPDATER_JSON_PATH }) }
    var githubToken by remember { mutableStateOf(prefs.getString("key_github_token", "").orEmpty()) }

    var activeTab by remember { mutableStateOf(AdminDestination.DEPLOY) }
    var manifest by remember { mutableStateOf(UpdaterManifest()) }
    var rawJson by remember { mutableStateOf(publisher.generateCleanSampleManifest(repo)) }
    var isLoadingManifest by remember { mutableStateOf(false) }
    var manifestError by remember { mutableStateOf<String?>(null) }

    fun loadManifest() {
        scope.launch {
            isLoadingManifest = true
            manifestError = null
            when (val res = publisher.fetchManifest(repo, githubToken.ifBlank { null }, branch, manifestPath)) {
                is ApiOpResult.Success -> {
                    manifest = res.data.first
                    rawJson = res.data.second
                }
                is ApiOpResult.Error -> {
                    manifestError = res.message
                }
            }
            isLoadingManifest = false
        }
    }

    LaunchedEffect(repo, branch, manifestPath) {
        loadManifest()
    }

    Scaffold(
        containerColor = AdminColors.Obsidian,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "Power OS Admin",
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                            color = AdminColors.TextPrimary
                        )
                        Text(
                            text = "$repo • $branch/$manifestPath",
                            style = MaterialTheme.typography.bodySmall,
                            color = AdminColors.Indigo
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = { loadManifest() },
                        enabled = !isLoadingManifest,
                        modifier = Modifier.testTag("admin_topbar_refresh")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Refresh Manifest",
                            tint = AdminColors.Indigo
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = AdminColors.SurfaceDark
                )
            )
        },
        bottomBar = {
            NavigationBar(
                containerColor = AdminColors.SurfaceDark,
                tonalElevation = 4.dp
            ) {
                AdminDestination.entries.forEach { dest ->
                    val icon = when (dest) {
                        AdminDestination.DEPLOY -> Icons.Default.Send
                        AdminDestination.RELEASES -> Icons.Default.List
                        AdminDestination.ANNOUNCE -> Icons.Default.Notifications
                        AdminDestination.DEV -> Icons.Default.Build
                    }
                    NavigationBarItem(
                        selected = activeTab == dest,
                        onClick = { activeTab = dest },
                        icon = { Icon(icon, contentDescription = dest.label) },
                        label = { Text(dest.label, style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.testTag("admin_nav_${dest.name.lowercase()}"),
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = AdminColors.Indigo,
                            selectedTextColor = AdminColors.Indigo,
                            indicatorColor = AdminColors.IndigoSoft,
                            unselectedIconColor = AdminColors.TextMuted,
                            unselectedTextColor = AdminColors.TextMuted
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
                AdminDestination.DEPLOY -> AdminDeployTab(
                    publisher = publisher,
                    repo = repo,
                    branch = branch,
                    manifestPath = manifestPath,
                    token = githubToken,
                    currentManifest = manifest,
                    onRefreshManifest = { loadManifest() },
                    onPublished = { success ->
                        if (success.updatedManifestJson.isNotBlank()) {
                            rawJson = success.updatedManifestJson
                        }
                    }
                )
                AdminDestination.RELEASES -> AdminReleasesTab(
                    publisher = publisher,
                    repo = repo,
                    branch = branch,
                    manifestPath = manifestPath,
                    token = githubToken,
                    manifest = manifest,
                    isLoading = isLoadingManifest,
                    errorMessage = manifestError,
                    onRefresh = { loadManifest() },
                    onManifestUpdated = { updated -> manifest = updated }
                )
                AdminDestination.ANNOUNCE -> AdminAnnounceTab(
                    publisher = publisher,
                    repo = repo,
                    branch = branch,
                    manifestPath = manifestPath,
                    token = githubToken,
                    currentAnnouncement = manifest.announcement,
                    onManifestUpdated = { updated -> manifest = updated }
                )
                AdminDestination.DEV -> AdminDevToolsTab(
                    publisher = publisher,
                    repo = repo,
                    branch = branch,
                    manifestPath = manifestPath,
                    token = githubToken,
                    rawManifestJson = rawJson,
                    manifest = manifest,
                    onConfigSaved = { newRepo, newBranch, newPath, newToken ->
                        repo = newRepo
                        branch = newBranch
                        manifestPath = newPath
                        githubToken = newToken
                        prefs.edit()
                            .putString("key_github_repo", newRepo)
                            .putString("key_github_branch", newBranch)
                            .putString("key_manifest_path", newPath)
                            .putString("key_github_token", newToken)
                            .apply()
                    },
                    onManifestUpdated = { updated, newRaw ->
                        manifest = updated
                        rawJson = newRaw
                    }
                )
            }
        }
    }
}
