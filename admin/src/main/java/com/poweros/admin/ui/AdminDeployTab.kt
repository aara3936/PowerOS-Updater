package com.poweros.admin.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Send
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
import androidx.compose.ui.unit.dp
import com.google.gson.GsonBuilder
import com.poweros.admin.AssetCheckResult
import com.poweros.admin.PublishResult
import com.poweros.admin.Release
import com.poweros.admin.ReleasePublisher
import com.poweros.admin.UpdaterManifest
import com.poweros.admin.VersionComparator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AdminDeployTab(
    publisher: ReleasePublisher,
    repo: String,
    branch: String,
    manifestPath: String,
    token: String,
    currentManifest: UpdaterManifest,
    onRefreshManifest: () -> Unit,
    onPublished: (PublishResult.Success) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()

    var selectedChannel by remember { mutableStateOf("stable") }
    var channelExpanded by remember { mutableStateOf(false) }

    val highestInChannel = remember(currentManifest.releases, selectedChannel) {
        currentManifest.releases
            .filter { it.channel.equals(selectedChannel, ignoreCase = true) }
            .maxOfOrNull { it.versionCode } ?: 440
    }
    val suggestedNextCode = highestInChannel + 10
    val suggestedNextVersion = remember(suggestedNextCode, selectedChannel) {
        val major = suggestedNextCode / 100
        val minor = (suggestedNextCode % 100) / 10
        val patch = suggestedNextCode % 10
        if (selectedChannel == "beta") "$major.$minor.$patch-BETA" else "$major.$minor.$patch"
    }

    var version by remember { mutableStateOf(suggestedNextVersion) }
    var versionCodeText by remember { mutableStateOf(suggestedNextCode.toString()) }
    var sizeText by remember { mutableStateOf("30 MB") }
    var downloadUrl by remember {
        mutableStateOf("https://github.com/$repo/releases/download/v$suggestedNextVersion/PowerOS_v$suggestedNextVersion.zip")
    }
    var sha256 by remember { mutableStateOf("") }
    var changelog by remember { mutableStateOf("") }
    var freezeRollout by remember { mutableStateOf(false) }
    var autoBroadcastLocal by remember { mutableStateOf(true) }

    var isCheckingAsset by remember { mutableStateOf(false) }
    var assetResult by remember { mutableStateOf<AssetCheckResult?>(null) }
    var isHashingFile by remember { mutableStateOf(false) }

    var isPublishing by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var isSuccess by remember { mutableStateOf(false) }
    var showPreviewDialog by remember { mutableStateOf(false) }

    val fileHashPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                isHashingFile = true
                val (hash, formattedSize) = withContext(Dispatchers.IO) {
                    try {
                        val digest = MessageDigest.getInstance("SHA-256")
                        var total = 0L
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            val buf = ByteArray(65536)
                            var read: Int
                            while (input.read(buf).also { read = it } != -1) {
                                digest.update(buf, 0, read)
                                total += read
                            }
                        }
                        digest.digest().joinToString("") { "%02x".format(it) } to ReleasePublisher.formatBytes(total)
                    } catch (_: Exception) {
                        "" to ""
                    }
                }
                if (hash.isNotBlank()) {
                    sha256 = hash
                    if (formattedSize.isNotBlank() && formattedSize != "Unknown") {
                        sizeText = formattedSize
                    }
                    statusMessage = "SHA-256 computed from selected package ($formattedSize)."
                    isSuccess = true
                } else {
                    statusMessage = "Could not read selected file to compute SHA-256."
                    isSuccess = false
                }
                isHashingFile = false
            }
        }
    }

    val shaValid = sha256.isBlank() || sha256.trim().lowercase().matches(Regex("^[a-f0-9]{64}$"))
    val parsedCode = versionCodeText.trim().toIntOrNull() ?: 0
    val codeWarning = parsedCode in 1..highestInChannel

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Channel Status Strip
        AdminSectionCard(
            containerColor = AdminColors.IndigoSoft.copy(alpha = 0.55f),
            borderColor = AdminColors.Indigo.copy(alpha = 0.35f)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "DEPLOY TO ${repo.substringAfter('/').uppercase()}",
                        style = MaterialTheme.typography.labelSmall,
                        color = AdminColors.Indigo
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = "Latest $selectedChannel code: $highestInChannel • Next: $suggestedNextCode",
                        style = MaterialTheme.typography.bodySmall,
                        color = AdminColors.TextPrimary
                    )
                }
                TextButton(
                    onClick = {
                        version = suggestedNextVersion
                        versionCodeText = suggestedNextCode.toString()
                        downloadUrl = "https://github.com/$repo/releases/download/v$suggestedNextVersion/PowerOS_v$suggestedNextVersion.zip"
                        assetResult = null
                    },
                    modifier = Modifier.testTag("admin_auto_suggest_button")
                ) {
                    Text("Use Next", style = MaterialTheme.typography.labelMedium)
                }
            }
            if (token.isBlank()) {
                Surface(
                    color = AdminColors.AmberSoft,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, AdminColors.Amber.copy(alpha = 0.5f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Warning, contentDescription = null, tint = AdminColors.Amber, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "No GitHub PAT saved. Open the Dev tab to configure your token before publishing.",
                            style = MaterialTheme.typography.bodySmall,
                            color = AdminColors.Amber
                        )
                    }
                }
            }
        }

        // Release Identity Card
        AdminSectionCard {
            Text(
                text = "RELEASE IDENTITY",
                style = MaterialTheme.typography.labelSmall,
                color = AdminColors.TextMuted
            )

            ExposedDropdownMenuBox(
                expanded = channelExpanded,
                onExpandedChange = { channelExpanded = !channelExpanded }
            ) {
                OutlinedTextField(
                    value = if (selectedChannel == "stable") "Stable Channel (Production)" else "Beta Channel (Fleet Preview)",
                    onValueChange = {},
                    readOnly = true,
                    label = { Text("Release Channel *") },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = channelExpanded) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                        .testTag("admin_channel_dropdown"),
                    shape = RoundedCornerShape(12.dp)
                )
                ExposedDropdownMenu(
                    expanded = channelExpanded,
                    onDismissRequest = { channelExpanded = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("Stable Channel (Production)") },
                        onClick = {
                            selectedChannel = "stable"
                            channelExpanded = false
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Beta Channel (Fleet Preview)") },
                        onClick = {
                            selectedChannel = "beta"
                            channelExpanded = false
                        }
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = version,
                    onValueChange = {
                        version = it
                        val parsed = VersionComparator.parseVersionCode(it)
                        if (parsed > 0) versionCodeText = parsed.toString()
                    },
                    label = { Text("Version *") },
                    placeholder = { Text("4.6.0") },
                    modifier = Modifier
                        .weight(1.15f)
                        .testTag("admin_version_input"),
                    shape = RoundedCornerShape(12.dp),
                    singleLine = true
                )
                OutlinedTextField(
                    value = versionCodeText,
                    onValueChange = { versionCodeText = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Code *") },
                    placeholder = { Text("460") },
                    isError = codeWarning,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .weight(0.85f)
                        .testTag("admin_version_code_input"),
                    shape = RoundedCornerShape(12.dp),
                    singleLine = true
                )
            }
            if (codeWarning) {
                Text(
                    text = "Code $parsedCode must be strictly greater than current $selectedChannel code ($highestInChannel).",
                    style = MaterialTheme.typography.bodySmall,
                    color = AdminColors.Rose
                )
            }

            OutlinedTextField(
                value = sizeText,
                onValueChange = { sizeText = it },
                label = { Text("Package Size") },
                placeholder = { Text("28 MB") },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("admin_size_input"),
                shape = RoundedCornerShape(12.dp),
                singleLine = true
            )
        }

        // Asset & Integrity Card
        AdminSectionCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "ASSET & INTEGRITY",
                    style = MaterialTheme.typography.labelSmall,
                    color = AdminColors.TextMuted
                )
                TextButton(
                    onClick = {
                        val cleanVer = version.trim().removePrefix("v")
                        downloadUrl = "https://github.com/$repo/releases/download/v$cleanVer/PowerOS_v$cleanVer.zip"
                    }
                ) {
                    Text("Auto-fill URL", style = MaterialTheme.typography.labelMedium)
                }
            }

            OutlinedTextField(
                value = downloadUrl,
                onValueChange = {
                    downloadUrl = it
                    assetResult = null
                },
                label = { Text("Download URL (GitHub Asset) *") },
                placeholder = { Text("https://github.com/$repo/releases/download/v4.6.0/PowerOS_v4.6.0.zip") },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("admin_download_url_input"),
                shape = RoundedCornerShape(12.dp)
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            isCheckingAsset = true
                            val res = publisher.checkAssetUrl(downloadUrl)
                            assetResult = res
                            if (res.isReachable && res.contentLengthBytes > 0L) {
                                sizeText = res.formattedSize
                            }
                            isCheckingAsset = false
                        }
                    },
                    enabled = !isCheckingAsset && downloadUrl.isNotBlank(),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("admin_verify_asset_button"),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    if (isCheckingAsset) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Verify Asset", style = MaterialTheme.typography.labelMedium)
                }

                OutlinedButton(
                    onClick = { fileHashPicker.launch(arrayOf("*/*")) },
                    enabled = !isHashingFile,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("admin_compute_sha_button"),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    if (isHashingFile) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    }
                    Text(if (isHashingFile) "Hashing..." else "Hash Local File", style = MaterialTheme.typography.labelMedium)
                }
            }

            assetResult?.let { res ->
                Surface(
                    color = if (res.isReachable) AdminColors.EmeraldSoft else AdminColors.RoseSoft,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(
                        1.dp,
                        if (res.isReachable) AdminColors.Emerald.copy(alpha = 0.5f) else AdminColors.Rose.copy(alpha = 0.5f)
                    )
                ) {
                    Text(
                        text = "HTTP ${res.httpCode} • ${res.message} (${res.latencyMs}ms)",
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (res.isReachable) AdminColors.Emerald else AdminColors.Rose
                    )
                }
            }

            OutlinedTextField(
                value = sha256,
                onValueChange = { sha256 = it },
                label = { Text("SHA-256 Checksum (Optional)") },
                placeholder = { Text("64-character hex string") },
                isError = !shaValid,
                supportingText = {
                    if (!shaValid) {
                        Text("Must be exactly 64 hex characters (${sha256.trim().length}/64).")
                    }
                },
                textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("admin_sha256_input"),
                shape = RoundedCornerShape(12.dp),
                singleLine = true
            )
        }

        // Changelog & Options Card
        AdminSectionCard {
            Text(
                text = "CHANGELOG & ROLLOUT",
                style = MaterialTheme.typography.labelSmall,
                color = AdminColors.TextMuted
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf("Bug fixes", "Security", "Performance").forEach { tag ->
                    AssistChip(
                        onClick = {
                            val snippet = when (tag) {
                                "Bug fixes" -> "• Fixed stability and sync edge cases"
                                "Security" -> "• Applied latest fleet security patches"
                                else -> "• Faster downloads and lower memory usage"
                            }
                            changelog = if (changelog.isBlank()) snippet else "$changelog\n$snippet"
                        },
                        label = { Text("+ $tag", style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }
            }

            OutlinedTextField(
                value = changelog,
                onValueChange = { changelog = it },
                label = { Text("Release Notes / Changelog *") },
                placeholder = { Text("• Fixed OTA sync issue\n• Added performance tuning") },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 110.dp)
                    .testTag("admin_changelog_input"),
                shape = RoundedCornerShape(12.dp)
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Stage as Frozen (Paused)", style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium))
                    Text("Commits to manifest without notifying users yet", style = MaterialTheme.typography.bodySmall, color = AdminColors.TextMuted)
                }
                Switch(checked = freezeRollout, onCheckedChange = { freezeRollout = it })
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Instant Device Sync Broadcast", style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium))
                    Text("Notify Power OS Updater immediately on this device", style = MaterialTheme.typography.bodySmall, color = AdminColors.TextMuted)
                }
                Switch(checked = autoBroadcastLocal, onCheckedChange = { autoBroadcastLocal = it })
            }
        }

        // Actions Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = { showPreviewDialog = true },
                modifier = Modifier
                    .weight(0.42f)
                    .height(52.dp)
                    .testTag("admin_preview_json_button"),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text("Preview JSON")
            }

            Button(
                onClick = {
                    val code = versionCodeText.trim().toIntOrNull()
                    if (code == null || code <= 0) {
                        isSuccess = false
                        statusMessage = "Version code must be a valid positive integer."
                        return@Button
                    }
                    scope.launch {
                        isPublishing = true
                        statusMessage = null
                        val res = publisher.publishRelease(
                            version = version,
                            versionCode = code,
                            channel = selectedChannel,
                            changelog = changelog,
                            downloadUrl = downloadUrl,
                            sha256 = sha256,
                            token = token,
                            repo = repo.ifBlank { ReleasePublisher.DEFAULT_REPO },
                            size = sizeText.ifBlank { "30 MB" },
                            branch = branch.ifBlank { ReleasePublisher.DEFAULT_BRANCH },
                            manifestPath = manifestPath.ifBlank { ReleasePublisher.UPDATER_JSON_PATH },
                            freeze = freezeRollout
                        )
                        when (res) {
                            is PublishResult.Success -> {
                                isSuccess = true
                                statusMessage = "${res.message}${if (res.commitSha.isNotBlank()) "\nCommit: ${res.commitSha.take(8)}" else ""}"
                                if (autoBroadcastLocal) {
                                    ReleasePublisher.sendSyncBroadcastForRelease(context, res.release)
                                }
                                onPublished(res)
                                onRefreshManifest()
                            }
                            is PublishResult.Error -> {
                                isSuccess = false
                                statusMessage = res.message
                            }
                        }
                        isPublishing = false
                    }
                },
                enabled = !isPublishing && shaValid,
                modifier = Modifier
                    .weight(0.58f)
                    .height(52.dp)
                    .testTag("admin_publish_button"),
                shape = RoundedCornerShape(14.dp)
            ) {
                if (isPublishing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Publishing…")
                } else {
                    Icon(Icons.Default.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Publish Release", fontWeight = FontWeight.Bold)
                }
            }
        }

        AnimatedVisibility(visible = statusMessage != null) {
            statusMessage?.let { msg ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = if (isSuccess) AdminColors.EmeraldSoft else AdminColors.RoseSoft,
                    border = BorderStroke(
                        1.dp,
                        if (isSuccess) AdminColors.Emerald.copy(alpha = 0.5f) else AdminColors.Rose.copy(alpha = 0.5f)
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(
                            imageVector = if (isSuccess) Icons.Default.CheckCircle else Icons.Default.Warning,
                            contentDescription = null,
                            tint = if (isSuccess) AdminColors.Emerald else AdminColors.Rose
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isSuccess) AdminColors.Emerald else AdminColors.Rose
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
    }

    if (showPreviewDialog) {
        val today = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) }
        val previewJson = remember(selectedChannel, version, versionCodeText, sizeText, downloadUrl, sha256, changelog, freezeRollout) {
            val gson = GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create()
            gson.toJson(
                Release(
                    channel = selectedChannel,
                    version = version.trim(),
                    versionCode = versionCodeText.toIntOrNull() ?: 0,
                    releaseDate = today,
                    size = sizeText.trim().ifBlank { "30 MB" },
                    downloadUrl = downloadUrl.trim(),
                    sha256 = sha256.trim().lowercase(),
                    changelog = changelog.trim(),
                    freeze = freezeRollout
                )
            )
        }
        AlertDialog(
            onDismissRequest = { showPreviewDialog = false },
            title = { Text("Dry Run JSON Payload") },
            text = {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = AdminColors.Obsidian,
                    border = BorderStroke(1.dp, AdminColors.SurfaceBorder)
                ) {
                    Text(
                        text = previewJson,
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(12.dp),
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = AdminColors.Teal
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showPreviewDialog = false }) { Text("Close") }
            }
        )
    }
}
