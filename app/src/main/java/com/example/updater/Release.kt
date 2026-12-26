package com.example.updater

import androidx.annotation.Keep
import com.google.gson.annotations.SerializedName

@Keep
data class Release(
    @SerializedName("channel")
    val channel: String = "",

    @SerializedName("version")
    val version: String = "",

    @SerializedName("versionCode")
    val versionCode: Int = 0,

    @SerializedName("releaseDate")
    val releaseDate: String = "",

    @SerializedName("size")
    val size: String = "",

    @SerializedName("downloadUrl")
    val downloadUrl: String = "",

    @SerializedName("sha256")
    val sha256: String = "",

    @SerializedName("changelog")
    val changelog: String = "",

    @SerializedName("freeze")
    val freeze: Boolean = false
)

@Keep
data class Announcement(
    @SerializedName("title")
    val title: String = "",

    @SerializedName("date")
    val date: String = "",

    @SerializedName("message")
    val message: String = ""
)

@Keep
data class UpdaterManifest(
    @SerializedName("releases")
    val releases: List<Release> = emptyList(),

    @SerializedName("announcement")
    val announcement: Announcement? = null
)

@Keep
data class UpdateAvailable(
    val isAvailable: Boolean,
    val latestRelease: Release?,
    val currentVersionCode: Int,
    val availableReleases: List<Release> = emptyList(),
    val allReleases: List<Release> = emptyList(),
    val announcement: Announcement? = null,
    val errorMessage: String? = null,
    val fetchSource: String = "",
    val httpStatusCode: Int = 0,
    val latencyMs: Long = 0L,
    val checkedAtMs: Long = System.currentTimeMillis()
)
