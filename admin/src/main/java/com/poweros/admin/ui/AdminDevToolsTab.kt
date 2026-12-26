package com.poweros.admin.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PlayArrow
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.poweros.admin.AdminApiLog
import com.poweros.admin.Announcement
import com.poweros.admin.ApiOpResult
import com.poweros.admin.ManifestValidationIssue
import com.poweros.admin.Release
import com.poweros.admin.ReleasePublisher
import com.poweros.admin.RepoHealthResult
import com.poweros.admin.UpdaterManifest
import com.poweros.admin.VersionComparator
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AdminDevToolsTab(
    publisher: ReleasePublisher,
    repo: String,
    branch: String,
    manifestPath: String,
    token: String,
    rawManifestJson: String,
    manifest: UpdaterManifest,
    onConfigSaved: (repo: String, branch: String, manifestPath: String, token: String) -> Unit,
    onManifestUpdated: (UpdaterManifest, String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var editRepo by remember(repo) { mutableStateOf(repo) }
    var editBranch by remember(branch) { mutableStateOf(branch) }
    var editPath by remember(manifestPath) { mutableStateOf(manifestPath) }
    var editToken by remember(token) { mutableStateOf(token) }
    var showToken by remember { mutableStateOf(false) }

    var testingConn by remember { mutableStateOf(false) }
    var repoHealth by remember { mutableStateOf<RepoHealthResult?>(null) }
    var connError by remember { mutableStateOf<String?>(null) }

    var rawEditor by remember(rawManifestJson) { mutableStateOf(rawManifestJson) }
    var validationIssues by remember { mutableStateOf<List<ManifestValidationIssue>>(emptyList()) }
    var hasValidated by remember { mutableStateOf(false) }
    var rawBusy by remember { mutableStateOf(false) }
    var rawStatus by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    var simCodeText by remember { mutableStateOf("210") }
    var simChannel by remember { mutableStateOf("stable") }
    var simOutput by remember { mutableStateOf<String?>(null) }
    var simRunning by remember { mutableStateOf(false) }

    var logs by remember { mutableStateOf<List<AdminApiLog>>(publisher.getLogsSnapshot()) }

    fun refreshLogs() {
        logs = publisher.getLogsSnapshot()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // GitHub Connection & Credentials
        AdminSectionCard(borderColor = AdminColors.Indigo.copy(alpha = 0.4f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Build, contentDescription = null, tint = AdminColors.Indigo, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("GITHUB REPOSITORY & CREDENTIALS", style = MaterialTheme.typography.labelSmall, color = AdminColors.Indigo)
            }

            OutlinedTextField(
                value = editRepo,
                onValueChange = { editRepo = it },
                label = { Text("Repository (owner/repo)") },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("dev_repo_input"),
                shape = RoundedCornerShape(12.dp),
                singleLine = true
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = editBranch,
                    onValueChange = { editBranch = it },
                    label = { Text("Branch") },
                    modifier = Modifier.weight(0.45f),
                    shape = RoundedCornerShape(12.dp),
                    singleLine = true
                )
                OutlinedTextField(
                    value = editPath,
                    onValueChange = { editPath = it },
                    label = { Text("Manifest Path") },
                    modifier = Modifier.weight(0.55f),
                    shape = RoundedCornerShape(12.dp),
                    singleLine = true
                )
            }

            OutlinedTextField(
                value = editToken,
                onValueChange = { editToken = it },
                label = { Text("GitHub Personal Access Token") },
                placeholder = { Text("ghp_... or github_pat_...") },
                visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    TextButton(onClick = { showToken = !showToken }) {
                        Text(if (showToken) "Hide" else "Show", style = MaterialTheme.typography.labelSmall)
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("dev_token_input"),
                shape = RoundedCornerShape(12.dp),
                singleLine = true
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        onConfigSaved(
                            editRepo.trim().ifBlank { ReleasePublisher.DEFAULT_REPO },
                            editBranch.trim().ifBlank { ReleasePublisher.DEFAULT_BRANCH },
                            editPath.trim().ifBlank { ReleasePublisher.UPDATER_JSON_PATH },
                            editToken.trim()
                        )
                        Toast.makeText(context, "Developer config saved", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("dev_save_config_button"),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Save Config")
                }

                OutlinedButton(
                    onClick = {
                        scope.launch {
                            testingConn = true
                            connError = null
                            repoHealth = null
                            when (val res = publisher.testRepoConnection(editRepo.trim(), editToken.trim(), editBranch.trim(), editPath.trim())) {
                                is ApiOpResult.Success -> repoHealth = res.data
                                is ApiOpResult.Error -> connError = res.message
                            }
                            refreshLogs()
                            testingConn = false
                        }
                    },
                    enabled = !testingConn,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("dev_test_connection_button"),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    if (testingConn) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Test API")
                }
            }

            repoHealth?.let { h ->
                Surface(
                    color = AdminColors.EmeraldSoft,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, AdminColors.Emerald.copy(alpha = 0.45f))
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("✓ Connected: ${h.repoName} (${h.latencyMs}ms)", style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold), color = AdminColors.Emerald)
                        Text(
                            "Access: ${if (h.canPush) "READ/WRITE" else "READ-ONLY"} • Private: ${h.isPrivate} • Branch: ${h.defaultBranch}",
                            style = MaterialTheme.typography.bodySmall,
                            color = AdminColors.TextPrimary
                        )
                        Text(
                            "Rate Limit: ${h.rateLimitRemaining}/${h.rateLimitTotal} • Manifest SHA: ${h.manifestSha.take(8).ifBlank { "none" }}",
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = AdminColors.TextMuted
                        )
                    }
                }
            }
            connError?.let { err ->
                Surface(color = AdminColors.RoseSoft, shape = RoundedCornerShape(10.dp)) {
                    Text(err, modifier = Modifier.fillMaxWidth().padding(10.dp), style = MaterialTheme.typography.bodySmall, color = AdminColors.Rose)
                }
            }
        }

        // End-to-End User Simulation Test
        AdminSectionCard(borderColor = AdminColors.Teal.copy(alpha = 0.4f)) {
            Text("END-TO-END USER VISIBILITY SIMULATOR", style = MaterialTheme.typography.labelSmall, color = AdminColors.Teal)
            Text(
                "Simulates what the Power OS User app sees for any installed versionCode and checks live asset reachability.",
                style = MaterialTheme.typography.bodySmall,
                color = AdminColors.TextMuted
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = simCodeText,
                    onValueChange = { simCodeText = it.filter { ch -> ch.isDigit() } },
                    label = { Text("User App Code") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(0.5f),
                    shape = RoundedCornerShape(12.dp),
                    singleLine = true
                )
                Row(modifier = Modifier.weight(0.5f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("stable", "beta").forEach { ch ->
                        FilterChip(
                            selected = simChannel == ch,
                            onClick = { simChannel = ch },
                            label = { Text(ch.uppercase(), style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                    }
                }
            }

            Button(
                onClick = {
                    scope.launch {
                        simRunning = true
                        val userCode = simCodeText.toIntOrNull() ?: 210
                        val filtered = VersionComparator.filterReleasesByChannel(manifest.releases, simChannel)
                            .sortedByDescending { it.versionCode }
                        val installable = filtered.filter { it.versionCode > userCode && !it.freeze }
                        val target = installable.firstOrNull()
                        val sb = StringBuilder()
                        sb.appendLine("Channel: ${simChannel.uppercase()} | Simulated User Code: $userCode")
                        sb.appendLine("Total in manifest: ${manifest.releases.size} | In channel: ${filtered.size}")
                        sb.appendLine("Installable (> $userCode & not frozen): ${installable.size}")
                        if (target != null) {
                            sb.appendLine("→ User WILL SEE update: ${target.version} (code ${target.versionCode})")
                            val asset = publisher.checkAssetUrl(target.downloadUrl)
                            sb.appendLine("→ Asset HEAD: HTTP ${asset.httpCode} — ${asset.message} (${asset.latencyMs}ms)")
                        } else {
                            val frozenMatch = filtered.firstOrNull { it.versionCode > userCode && it.freeze }
                            if (frozenMatch != null) {
                                sb.appendLine("→ User sees UP TO DATE (newer build ${frozenMatch.version} is FROZEN)")
                            } else {
                                sb.appendLine("→ User sees UP TO DATE (no newer release in $simChannel)")
                            }
                        }
                        simOutput = sb.toString().trim()
                        refreshLogs()
                        simRunning = false
                    }
                },
                enabled = !simRunning,
                colors = ButtonDefaults.buttonColors(containerColor = AdminColors.Teal, contentColor = AdminColors.Obsidian),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("dev_run_sim_button"),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(if (simRunning) "Running Diagnostic…" else "Run User Visibility Check", fontWeight = FontWeight.Bold)
            }

            simOutput?.let { out ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = AdminColors.Obsidian,
                    border = BorderStroke(1.dp, AdminColors.SurfaceBorder)
                ) {
                    Text(
                        text = out,
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = AdminColors.Teal
                    )
                }
            }
        }

        // Local Broadcast Simulator (Instant Inter-App Testing)
        AdminSectionCard {
            Text("DEBUG BROADCAST SIMULATOR", style = MaterialTheme.typography.labelSmall, color = AdminColors.TextMuted)
            Text(
                "Fire a live ACTION_OTA_SYNC broadcast to test instant User app synchronization on this device without waiting for polling.",
                style = MaterialTheme.typography.bodySmall,
                color = AdminColors.TextMuted
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                        val demo = Release(
                            channel = "stable",
                            version = "9.9.9-TEST",
                            versionCode = 999,
                            releaseDate = today,
                            size = "12 MB",
                            downloadUrl = "https://github.com/$editRepo/releases/download/v9.9.9-TEST/PowerOS_test.zip",
                            changelog = "Simulated test broadcast from Power OS Admin Dev Tools."
                        )
                        ReleasePublisher.sendSyncBroadcastForRelease(context, demo)
                        Toast.makeText(context, "Sent test release broadcast (v9.9.9-TEST)", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Test Release", style = MaterialTheme.typography.labelMedium)
                }
                OutlinedButton(
                    onClick = {
                        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                        ReleasePublisher.sendSyncBroadcastForAnnouncement(
                            context,
                            Announcement("Admin Dev Ping", today, "Live inter-app sync verified from Dev Tools.")
                        )
                        Toast.makeText(context, "Sent test announcement broadcast", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Test Alert", style = MaterialTheme.typography.labelMedium)
                }
            }
        }

        // Raw updater.json Inspector, Validator & Editor
        AdminSectionCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("RAW UPDATER.JSON INSPECTOR", style = MaterialTheme.typography.labelSmall, color = AdminColors.TextMuted)
                Row {
                    TextButton(onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("updater.json", rawEditor))
                        Toast.makeText(context, "JSON copied", Toast.LENGTH_SHORT).show()
                    }) { Text("Copy") }
                    TextButton(onClick = {
                        rawEditor = publisher.generateCleanSampleManifest(editRepo.trim().ifBlank { ReleasePublisher.DEFAULT_REPO })
                    }) { Text("Sample") }
                }
            }

            OutlinedTextField(
                value = rawEditor,
                onValueChange = { rawEditor = it },
                textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 180.dp, max = 300.dp)
                    .testTag("dev_raw_json_editor"),
                shape = RoundedCornerShape(12.dp)
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        validationIssues = publisher.validateManifestJson(rawEditor)
                        hasValidated = true
                    },
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("dev_validate_json_button"),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Validate Schema")
                }

                Button(
                    onClick = {
                        scope.launch {
                            rawBusy = true
                            rawStatus = null
                            when (val res = publisher.pushRawManifestJson(rawEditor, editToken, editRepo, editBranch, editPath)) {
                                is ApiOpResult.Success -> {
                                    rawEditor = res.data
                                    rawStatus = true to "Raw manifest pushed! (${res.commitSha.take(7)})"
                                    val reloaded = publisher.fetchManifest(editRepo, editToken, editBranch, editPath)
                                    if (reloaded is ApiOpResult.Success) {
                                        onManifestUpdated(reloaded.data.first, reloaded.data.second)
                                    }
                                }
                                is ApiOpResult.Error -> rawStatus = false to res.message
                            }
                            refreshLogs()
                            rawBusy = false
                        }
                    },
                    enabled = !rawBusy && editToken.isNotBlank(),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("dev_push_raw_button"),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(if (rawBusy) "Pushing…" else "Push Raw JSON")
                }
            }

            if (hasValidated) {
                if (validationIssues.isEmpty()) {
                    Surface(color = AdminColors.EmeraldSoft, shape = RoundedCornerShape(10.dp)) {
                        Row(modifier = Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.CheckCircle, contentDescription = null, tint = AdminColors.Emerald, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Schema valid — zero errors or warnings!", style = MaterialTheme.typography.bodySmall, color = AdminColors.Emerald)
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        validationIssues.forEach { issue ->
                            val isErr = issue.severity == "ERROR"
                            Surface(
                                color = if (isErr) AdminColors.RoseSoft else AdminColors.AmberSoft,
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Row(modifier = Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.Warning, contentDescription = null, tint = if (isErr) AdminColors.Rose else AdminColors.Amber, modifier = Modifier.size(14.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("[${issue.severity}] ${issue.message}", style = MaterialTheme.typography.bodySmall, color = if (isErr) AdminColors.Rose else AdminColors.Amber)
                                }
                            }
                        }
                    }
                }
            }

            rawStatus?.let { (ok, msg) ->
                Text(msg, style = MaterialTheme.typography.bodySmall, color = if (ok) AdminColors.Emerald else AdminColors.Rose)
            }
        }

        // Request/Response Log Console
        AdminSectionCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("API CONSOLE (${logs.size})", style = MaterialTheme.typography.labelSmall, color = AdminColors.TextMuted)
                Row {
                    TextButton(onClick = { refreshLogs() }) { Text("Refresh") }
                    TextButton(onClick = {
                        publisher.clearLogs()
                        refreshLogs()
                    }) { Text("Clear") }
                }
            }
            if (logs.isEmpty()) {
                Text("No API calls logged yet this session.", style = MaterialTheme.typography.bodySmall, color = AdminColors.TextMuted)
            } else {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = AdminColors.Obsidian,
                    border = BorderStroke(1.dp, AdminColors.SurfaceBorder)
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        logs.take(15).forEach { entry ->
                            val color = when {
                                entry.statusCode in 200..299 -> AdminColors.Emerald
                                entry.statusCode in 400..499 -> AdminColors.Amber
                                else -> AdminColors.Rose
                            }
                            Text(
                                text = "${entry.timestamp} [${entry.method}] ${entry.statusCode} (${entry.latencyMs}ms) ${entry.target}\n  ${entry.summary}",
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                color = color
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
    }
}
