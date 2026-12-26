package com.example.core.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.core.engine.OtaEngine
import com.example.core.model.ReleaseChannel
import com.example.core.model.SystemAnnouncement
import com.example.core.model.SystemUpdateStatus
import com.example.core.model.UpdateRelease
import com.example.core.persistence.OtaStateStore
import org.json.JSONObject

/**
 * Real-Time Sync Receiver connecting Power OS Admin publishing with Power OS Updater.
 * Immediately applies broadcast announcements and release updates without waiting for polling.
 */
class OtaSyncReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_OTA_SYNC = "com.poweros.updater.ACTION_OTA_SYNC"
        const val EXTRA_TYPE = "extra_type"
        const val EXTRA_PAYLOAD_JSON = "extra_payload_json"
        const val TYPE_ANNOUNCEMENT = "ANNOUNCEMENT"
        const val TYPE_RELEASE = "RELEASE"
        private const val TAG = "[OTA_CRITICAL_LOG]"
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_OTA_SYNC) return

        val type = intent.getStringExtra(EXTRA_TYPE) ?: ""
        val jsonPayload = intent.getStringExtra(EXTRA_PAYLOAD_JSON) ?: ""

        try {
            when (type.uppercase()) {
                TYPE_ANNOUNCEMENT -> {
                    val jsonObj = if (jsonPayload.isNotBlank()) JSONObject(jsonPayload) else JSONObject()
                    val title = intent.getStringExtra("extra_title")
                        ?: jsonObj.optString("title", "Fleet Update")
                    val message = intent.getStringExtra("extra_message")
                        ?: jsonObj.optString("message", "")
                    val date = intent.getStringExtra("extra_date")
                        ?: jsonObj.optString("date", jsonObj.optString("timestamp", "Just now"))

                    val announcement = SystemAnnouncement(title = title, date = date, message = message)
                    OtaEngine.setLiveAnnouncement(announcement)
                    OtaStateStore.saveAnnouncement(context, announcement)
                    Log.i(TAG, "SyncReceiver processed announcement: ${announcement.title}")
                }

                TYPE_RELEASE -> {
                    val jsonObj = if (jsonPayload.isNotBlank()) JSONObject(jsonPayload) else JSONObject()
                    val channelStr = intent.getStringExtra("extra_channel")
                        ?: jsonObj.optString("channel", "stable")
                    val version = intent.getStringExtra("extra_version")
                        ?: jsonObj.optString("version", "")
                    val versionCode = intent.getIntExtra("extra_code", 0).let {
                        if (it != 0) it else jsonObj.optInt("versionCode", 0)
                    }
                    val zipUrl = (intent.getStringExtra("extra_zip_url")
                        ?: intent.getStringExtra("extra_download_url")
                        ?: jsonObj.optString("downloadUrl", jsonObj.optString("zipUrl", "")))
                        .replace("\\/", "/")
                    val sha256 = intent.getStringExtra("extra_sha256")
                        ?: jsonObj.optString("sha256", "")
                    val changelog = intent.getStringExtra("extra_changelog")
                        ?: jsonObj.optString("changelog", "")
                    val releaseDate = intent.getStringExtra("extra_date")
                        ?: jsonObj.optString("releaseDate", jsonObj.optString("deployedAt", ""))
                    val size = intent.getStringExtra("extra_size")
                        ?: jsonObj.optString("size", "")
                    val freeze = if (intent.hasExtra("extra_freeze")) {
                        intent.getBooleanExtra("extra_freeze", false)
                    } else {
                        jsonObj.optBoolean("freeze", false)
                    }

                    val channel = if (channelStr.equals("beta", ignoreCase = true)) {
                        ReleaseChannel.BETA
                    } else {
                        ReleaseChannel.STABLE
                    }

                    val release = UpdateRelease(
                        version = version,
                        versionCode = versionCode,
                        releaseDate = releaseDate,
                        size = size,
                        zipUrl = zipUrl,
                        changelog = changelog,
                        channel = channel.tag,
                        sha256 = sha256,
                        freeze = freeze
                    )

                    OtaEngine.setLiveRelease(channel, release)
                    if (versionCode > OtaEngine.CURRENT_VERSION_CODE && !freeze) {
                        OtaEngine.setStatus(SystemUpdateStatus.UPDATE_AVAILABLE)
                    } else if (versionCode <= OtaEngine.CURRENT_VERSION_CODE || freeze || changelog.contains("ROLLBACK")) {
                        OtaEngine.setStatus(SystemUpdateStatus.UP_TO_DATE)
                    }
                    OtaStateStore.saveLatestRelease(context, release)
                    Log.i(TAG, "SyncReceiver processed release: ${release.version} ($versionCode, freeze=$freeze)")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "SyncReceiver exception: ${e.message}", e)
        }
    }
}
