package com.poweros.admin.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.poweros.admin.ApiOpResult
import com.poweros.admin.Release
import com.poweros.admin.ReleasePublisher
import com.poweros.admin.UpdaterManifest
import kotlinx.coroutines.launch

@Composable
fun AdminReleasesTab(
    publisher: ReleasePublisher,
    repo: String,
    branch: String,
    manifestPath: String,
    token: String,
    manifest: UpdaterManifest,
    isLoading: Boolean,
    errorMessage: String?,
    onRefresh: () -> Unit,
    onManifestUpdated: (UpdaterManifest) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()

    var channelFilter by remember { mutableStateOf("all") }
    var editingRelease by remember { mutableStateOf<Release?>(null) }
    var deletingRelease by remember { mutableStateOf<Release?>(null) }
    var busyKey by remember { mutableStateOf<String?>(null) }
    var actionBanner by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    val sortedReleases = remember(manifest.releases, channelFilter) {
        manifest.releases
            .filter { channelFilter == "all" || it.channel.equals(channelFilter, ignoreCase = true) }
            .sortedByDescending { it.versionCode }
    }
    val latestStable = manifest.releases.filter { it.channel.equals("stable", true) }.maxOfOrNull { it.versionCode } ?: 0
    val latestBeta = manifest.releases.filter { it.channel.equals("beta", true) }.maxOfOrNull { it.versionCode } ?: 0
    val frozenCount = manifest.releases.count { it.freeze }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // KPI Strip
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            KpiTile("TOTAL", manifest.releases.size.toString(), AdminColors.Indigo, Modifier.weight(1f))
            KpiTile("STABLE", if (latestStable > 0) latestStable.toString() else "—", AdminColors.Emerald, Modifier.weight(1f))
            KpiTile("BETA", if (latestBeta > 0) latestBeta.toString() else "—", AdminColors.Amber, Modifier.weight(1f))
            KpiTile("FROZEN", frozenCount.toString(), if (frozenCount > 0) AdminColors.Rose else AdminColors.TextMuted, Modifier.weight(1f))
        }

        // Filter Chips + Refresh
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("all" to "All", "stable" to "Stable", "beta" to "Beta").forEach { (key, label) ->
                    FilterChip(
                        selected = channelFilter == key,
                        onClick = { channelFilter = key },
                        label = { Text(label) },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("admin_filter_$key")
                    )
                }
            }
            IconButton(
                onClick = onRefresh,
                enabled = !isLoading,
                modifier = Modifier.testTag("admin_refresh_releases")
            ) {
                Icon(Icons.Default.Refresh, contentDescription = "Refresh Releases", tint = AdminColors.Indigo)
            }
        }

        actionBanner?.let { (ok, msg) ->
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (ok) AdminColors.EmeraldSoft else AdminColors.RoseSoft,
                border = BorderStroke(1.dp, if (ok) AdminColors.Emerald.copy(alpha = 0.5f) else AdminColors.Rose.copy(alpha = 0.5f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        if (ok) Icons.Default.CheckCircle else Icons.Default.Warning,
                        contentDescription = null,
                        tint = if (ok) AdminColors.Emerald else AdminColors.Rose,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(msg, style = MaterialTheme.typography.bodySmall, color = if (ok) AdminColors.Emerald else AdminColors.Rose)
                }
            }
        }

        if (isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(40.dp),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = AdminColors.Indigo)
            }
        } else if (errorMessage != null && sortedReleases.isEmpty()) {
            AdminSectionCard(borderColor = AdminColors.Rose.copy(alpha = 0.5f)) {
                Text("Failed to load updater.json", style = MaterialTheme.typography.titleMedium, color = AdminColors.Rose)
                Text(errorMessage, style = MaterialTheme.typography.bodySmall, color = AdminColors.TextMuted)
                Button(onClick = onRefresh) { Text("Retry") }
            }
        } else if (sortedReleases.isEmpty()) {
            AdminSectionCard {
                Text("No releases found", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Publish your first release from the Deploy tab or adjust the channel filter.",
                    style = MaterialTheme.typography.bodySmall,
                    color = AdminColors.TextMuted
                )
            }
        } else {
            sortedReleases.forEach { release ->
                val relKey = "${release.channel}:${release.versionCode}"
                val isBusy = busyKey == relKey
                AdminSectionCard(
                    borderColor = if (release.freeze) AdminColors.Rose.copy(alpha = 0.5f) else AdminColors.SurfaceBorder
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Power OS ${release.version}",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                            )
                            Text(
                                text = "Code ${release.versionCode} • ${release.releaseDate} • ${release.size.ifBlank { "N/A" }}",
                                style = MaterialTheme.typography.bodySmall,
                                color = AdminColors.TextMuted
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (release.freeze) {
                                StatusPill("FROZEN", AdminColors.Rose, AdminColors.RoseSoft)
                            }
                            ChannelPill(release.channel)
                        }
                    }

                    if (release.changelog.isNotBlank()) {
                        Text(
                            text = release.changelog,
                            style = MaterialTheme.typography.bodySmall,
                            color = AdminColors.TextPrimary.copy(alpha = 0.9f),
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    if (release.downloadUrl.isNotBlank()) {
                        Text(
                            text = release.downloadUrl,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = AdminColors.Teal.copy(alpha = 0.85f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    busyKey = relKey
                                    val toggled = release.copy(freeze = !release.freeze)
                                    val res = publisher.updateExistingRelease(
                                        targetChannel = release.channel,
                                        targetVersionCode = release.versionCode,
                                        updatedRelease = toggled,
                                        token = token,
                                        repo = repo,
                                        branch = branch,
                                        manifestPath = manifestPath
                                    )
                                    when (res) {
                                        is ApiOpResult.Success -> {
                                            onManifestUpdated(res.data)
                                            ReleasePublisher.sendSyncBroadcastForRelease(context, toggled)
                                            actionBanner = true to "${release.version} ${if (toggled.freeze) "frozen" else "unfrozen"}."
                                        }
                                        is ApiOpResult.Error -> actionBanner = false to res.message
                                    }
                                    busyKey = null
                                }
                            },
                            enabled = !isBusy && token.isNotBlank(),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text(if (release.freeze) "Unfreeze" else "Freeze", style = MaterialTheme.typography.labelMedium)
                        }

                        OutlinedButton(
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("Release URL", release.downloadUrl))
                                Toast.makeText(context, "Download URL copied", Toast.LENGTH_SHORT).show()
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text("Copy URL", style = MaterialTheme.typography.labelMedium)
                        }

                        Spacer(modifier = Modifier.weight(1f))

                        IconButton(
                            onClick = { editingRelease = release },
                            enabled = !isBusy && token.isNotBlank()
                        ) {
                            Icon(Icons.Default.Edit, contentDescription = "Edit Release", tint = AdminColors.Indigo)
                        }

                        IconButton(
                            onClick = { deletingRelease = release },
                            enabled = !isBusy && token.isNotBlank()
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = "Delete Release", tint = AdminColors.Rose)
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
    }

    editingRelease?.let { rel ->
        var editSize by remember(rel) { mutableStateOf(rel.size) }
        var editUrl by remember(rel) { mutableStateOf(rel.downloadUrl) }
        var editSha by remember(rel) { mutableStateOf(rel.sha256) }
        var editLog by remember(rel) { mutableStateOf(rel.changelog) }
        var saving by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { if (!saving) editingRelease = null },
            title = { Text("Edit ${rel.version} (${rel.channel})") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(value = editSize, onValueChange = { editSize = it }, label = { Text("Size") }, singleLine = true)
                    OutlinedTextField(value = editUrl, onValueChange = { editUrl = it }, label = { Text("Download URL") })
                    OutlinedTextField(value = editSha, onValueChange = { editSha = it }, label = { Text("SHA-256") }, singleLine = true)
                    OutlinedTextField(
                        value = editLog,
                        onValueChange = { editLog = it },
                        label = { Text("Changelog") },
                        modifier = Modifier.heightIn(min = 90.dp)
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = !saving,
                    onClick = {
                        scope.launch {
                            saving = true
                            val updated = rel.copy(
                                size = editSize.trim(),
                                downloadUrl = editUrl.trim().replace("\\/", "/"),
                                sha256 = editSha.trim().lowercase(),
                                changelog = editLog.trim()
                            )
                            val res = publisher.updateExistingRelease(rel.channel, rel.versionCode, updated, token, repo, branch, manifestPath)
                            when (res) {
                                is ApiOpResult.Success -> {
                                    onManifestUpdated(res.data)
                                    actionBanner = true to "Updated ${rel.version}."
                                    editingRelease = null
                                }
                                is ApiOpResult.Error -> actionBanner = false to res.message
                            }
                            saving = false
                        }
                    }
                ) { Text(if (saving) "Saving…" else "Commit") }
            },
            dismissButton = {
                TextButton(enabled = !saving, onClick = { editingRelease = null }) { Text("Cancel") }
            }
        )
    }

    deletingRelease?.let { rel ->
        var deleting by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { if (!deleting) deletingRelease = null },
            title = { Text("Remove ${rel.version}?") },
            text = {
                Text("This removes ${rel.channel} build ${rel.versionCode} from $manifestPath on GitHub. Users will no longer see it as an available update.")
            },
            confirmButton = {
                Button(
                    enabled = !deleting,
                    colors = ButtonDefaults.buttonColors(containerColor = AdminColors.Rose),
                    onClick = {
                        scope.launch {
                            deleting = true
                            val res = publisher.deleteRelease(rel.channel, rel.versionCode, token, repo, branch, manifestPath)
                            when (res) {
                                is ApiOpResult.Success -> {
                                    onManifestUpdated(res.data)
                                    actionBanner = true to "Removed ${rel.version} from manifest."
                                    deletingRelease = null
                                }
                                is ApiOpResult.Error -> actionBanner = false to res.message
                            }
                            deleting = false
                        }
                    }
                ) { Text(if (deleting) "Removing…" else "Remove") }
            },
            dismissButton = {
                TextButton(enabled = !deleting, onClick = { deletingRelease = null }) { Text("Cancel") }
            }
        )
    }
}
