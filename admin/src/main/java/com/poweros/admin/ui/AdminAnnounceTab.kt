package com.poweros.admin.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.poweros.admin.Announcement
import com.poweros.admin.ApiOpResult
import com.poweros.admin.ReleasePublisher
import com.poweros.admin.UpdaterManifest
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AdminAnnounceTab(
    publisher: ReleasePublisher,
    repo: String,
    branch: String,
    manifestPath: String,
    token: String,
    currentAnnouncement: Announcement?,
    onManifestUpdated: (UpdaterManifest) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val today = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) }

    var title by remember(currentAnnouncement?.title) { mutableStateOf(currentAnnouncement?.title.orEmpty()) }
    var date by remember(currentAnnouncement?.date) { mutableStateOf(currentAnnouncement?.date?.ifBlank { today } ?: today) }
    var message by remember(currentAnnouncement?.message) { mutableStateOf(currentAnnouncement?.message.orEmpty()) }
    var broadcastLocal by remember { mutableStateOf(true) }

    var isBusy by remember { mutableStateOf(false) }
    var banner by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Live Preview
        AdminSectionCard(
            containerColor = AdminColors.TealSoft.copy(alpha = 0.4f),
            borderColor = AdminColors.Teal.copy(alpha = 0.35f)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Notifications, contentDescription = null, tint = AdminColors.Teal, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("LIVE USER BANNER PREVIEW", style = MaterialTheme.typography.labelSmall, color = AdminColors.Teal)
            }
            Text(
                text = title.ifBlank { "No active announcement" },
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = AdminColors.TextPrimary
            )
            if (date.isNotBlank()) {
                Text(text = date, style = MaterialTheme.typography.bodySmall, color = AdminColors.TextMuted)
            }
            Text(
                text = message.ifBlank { "Compose a fleet-wide alert below to notify all Power OS Updater users." },
                style = MaterialTheme.typography.bodyMedium,
                color = AdminColors.TextPrimary.copy(alpha = 0.88f)
            )
        }

        // Composer
        AdminSectionCard {
            Text("ANNOUNCEMENT COMPOSER", style = MaterialTheme.typography.labelSmall, color = AdminColors.TextMuted)

            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text("Title *") },
                placeholder = { Text("Power OS Fleet Update") },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("admin_announce_title_input"),
                shape = RoundedCornerShape(12.dp),
                singleLine = true
            )

            OutlinedTextField(
                value = date,
                onValueChange = { date = it },
                label = { Text("Date (YYYY-MM-DD)") },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                singleLine = true
            )

            OutlinedTextField(
                value = message,
                onValueChange = { message = it },
                label = { Text("Message Body *") },
                placeholder = { Text("Important security rollout scheduled for tonight.") },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 120.dp)
                    .testTag("admin_announce_message_input"),
                shape = RoundedCornerShape(12.dp)
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Instant Local Sync Broadcast", style = MaterialTheme.typography.bodyMedium)
                    Text("Also push directly to User app on this device", style = MaterialTheme.typography.bodySmall, color = AdminColors.TextMuted)
                }
                Switch(checked = broadcastLocal, onCheckedChange = { broadcastLocal = it })
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            isBusy = true
                            banner = null
                            when (val res = publisher.publishAnnouncement(null, token, repo, branch, manifestPath)) {
                                is ApiOpResult.Success -> {
                                    onManifestUpdated(res.data)
                                    title = ""
                                    message = ""
                                    banner = true to "Announcement cleared from GitHub."
                                }
                                is ApiOpResult.Error -> banner = false to res.message
                            }
                            isBusy = false
                        }
                    },
                    enabled = !isBusy && token.isNotBlank(),
                    modifier = Modifier
                        .weight(0.38f)
                        .height(50.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Clear")
                }

                Button(
                    onClick = {
                        if (title.isBlank() || message.isBlank()) {
                            banner = false to "Both title and message are required."
                            return@Button
                        }
                        val ann = Announcement(title.trim(), date.trim().ifBlank { today }, message.trim())
                        scope.launch {
                            isBusy = true
                            banner = null
                            when (val res = publisher.publishAnnouncement(ann, token, repo, branch, manifestPath)) {
                                is ApiOpResult.Success -> {
                                    onManifestUpdated(res.data)
                                    if (broadcastLocal) {
                                        ReleasePublisher.sendSyncBroadcastForAnnouncement(context, ann)
                                    }
                                    banner = true to "Announcement committed & broadcast!"
                                }
                                is ApiOpResult.Error -> banner = false to res.message
                            }
                            isBusy = false
                        }
                    },
                    enabled = !isBusy && token.isNotBlank(),
                    modifier = Modifier
                        .weight(0.62f)
                        .height(50.dp)
                        .testTag("admin_publish_announce_button"),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                    } else {
                        Icon(Icons.Default.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Publish Alert", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        banner?.let { (ok, msg) ->
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (ok) AdminColors.EmeraldSoft else AdminColors.RoseSoft,
                border = BorderStroke(1.dp, if (ok) AdminColors.Emerald.copy(alpha = 0.5f) else AdminColors.Rose.copy(alpha = 0.5f))
            ) {
                Row(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (ok) Icons.Default.CheckCircle else Icons.Default.Warning, contentDescription = null, tint = if (ok) AdminColors.Emerald else AdminColors.Rose, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(msg, style = MaterialTheme.typography.bodySmall, color = if (ok) AdminColors.Emerald else AdminColors.Rose)
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
    }
}
