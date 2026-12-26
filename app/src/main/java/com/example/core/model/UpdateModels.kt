package com.example.core.model

import androidx.annotation.Keep
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonDeserializationContext
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.annotations.SerializedName
import java.lang.reflect.Type

@Keep
data class UpdateRelease(
    @SerializedName(value = "version", alternate = ["version_name", "versionName", "release_version", "version_str", "ver"])
    val version: String = "",

    @SerializedName(value = "versionCode", alternate = ["version_code", "version_Code", "v_code", "ver_code", "build_number"])
    val versionCode: Int = 0,

    @SerializedName(value = "releaseDate", alternate = ["release_date", "date", "published_at", "timestamp"])
    val releaseDate: String = "",

    @SerializedName(value = "size", alternate = ["package_size", "file_size", "filesize"])
    val size: String = "",

    @SerializedName(value = "zipUrl", alternate = ["zip_url", "url", "download_url", "downloadUrl", "package_url", "file_url"])
    val zipUrl: String = "",

    @SerializedName(value = "changelog", alternate = ["change_log", "description", "notes", "release_notes"])
    val changelog: String = "",

    @SerializedName(value = "channel", alternate = ["release_channel", "track"])
    val channel: String = "stable",

    @SerializedName(value = "sha256", alternate = ["checksum", "hash", "sha_256"])
    val sha256: String = "",

    @SerializedName(value = "freeze", alternate = ["is_frozen", "frozen"])
    val freeze: Boolean = false
) {
    val downloadUrl: String get() = zipUrl
    val isValid: Boolean get() = versionCode > 0 && (version.isNotBlank() || zipUrl.isNotBlank())
}

class UpdateReleaseDeserializer : JsonDeserializer<UpdateRelease> {
    override fun deserialize(
        json: JsonElement?,
        typeOfT: Type?,
        context: JsonDeserializationContext?
    ): UpdateRelease {
        if (json == null || !json.isJsonObject) {
            return UpdateRelease()
        }
        val obj = json.asJsonObject

        fun getFirstString(vararg keys: String): String {
            for (k in keys) {
                if (obj.has(k) && !obj.get(k).isJsonNull) {
                    val element = obj.get(k)
                    return if (element.isJsonPrimitive) element.asString.trim() else element.toString()
                }
            }
            return ""
        }

        fun getVersionCode(): Int {
            val keys = arrayOf("versionCode", "version_code", "version_Code", "v_code", "ver_code", "build_number", "code")
            for (k in keys) {
                if (obj.has(k) && !obj.get(k).isJsonNull) {
                    val elem = obj.get(k)
                    try {
                        if (elem.isJsonPrimitive) {
                            val prim = elem.asJsonPrimitive
                            if (prim.isNumber) return prim.asInt
                            val str = prim.asString.trim()
                            val digitsOnly = str.filter { it.isDigit() }
                            if (digitsOnly.isNotEmpty()) {
                                return digitsOnly.toInt()
                            }
                        }
                    } catch (_: Exception) {}
                }
            }
            return 0
        }

        fun getBoolean(vararg keys: String): Boolean {
            for (k in keys) {
                if (obj.has(k) && !obj.get(k).isJsonNull) {
                    val elem = obj.get(k)
                    if (elem.isJsonPrimitive) {
                        val prim = elem.asJsonPrimitive
                        if (prim.isBoolean) return prim.asBoolean
                        val s = prim.asString.trim().lowercase()
                        return s == "true" || s == "1" || s == "yes"
                    }
                }
            }
            return false
        }

        val version = getFirstString("version", "version_name", "versionName", "release_version", "version_str", "ver")
        val versionCode = getVersionCode()
        val releaseDate = getFirstString("releaseDate", "release_date", "date", "published_at", "timestamp")
        val size = getFirstString("size", "package_size", "file_size", "filesize")
        val zipUrl = getFirstString("zipUrl", "zip_url", "url", "download_url", "downloadUrl", "package_url", "file_url")
        val changelog = getFirstString("changelog", "change_log", "description", "notes", "release_notes")
        val channel = getFirstString("channel", "release_channel", "track").ifBlank { "stable" }
        val sha256 = getFirstString("sha256", "checksum", "hash", "sha_256")
        val freeze = getBoolean("freeze", "is_frozen", "frozen")

        return UpdateRelease(
            version = version,
            versionCode = versionCode,
            releaseDate = releaseDate,
            size = size,
            zipUrl = zipUrl,
            changelog = changelog,
            channel = channel,
            sha256 = sha256,
            freeze = freeze
        )
    }
}

@Keep
data class SystemAnnouncement(
    @SerializedName(value = "title", alternate = ["announcement_title", "header"])
    val title: String = "",

    @SerializedName(value = "date", alternate = ["release_date", "published_at", "timestamp"])
    val date: String = "",

    @SerializedName(value = "message", alternate = ["body", "content", "announcement_message", "text"])
    val message: String = ""
)

@Keep
data class ManifestResponse(
    @SerializedName(value = "announcement", alternate = ["notice", "alert"])
    val announcement: SystemAnnouncement? = null,

    @SerializedName(value = "channels", alternate = ["tracks"])
    val channels: Map<String, UpdateRelease>? = null,

    @SerializedName(value = "releases", alternate = ["all_releases", "release_list"])
    val releases: List<UpdateRelease>? = null,

    @SerializedName("stable")
    val stable: UpdateRelease? = null,

    @SerializedName("beta")
    val beta: UpdateRelease? = null,

    @SerializedName(value = "version", alternate = ["version_name", "versionName", "release_version", "version_str", "ver"])
    val version: String? = null,

    @SerializedName(value = "versionCode", alternate = ["version_code", "version_Code", "v_code", "ver_code", "build_number"])
    val versionCode: Int? = null,

    @SerializedName(value = "releaseDate", alternate = ["release_date", "date", "published_at", "timestamp"])
    val releaseDate: String? = null,

    @SerializedName(value = "size", alternate = ["package_size", "file_size"])
    val size: String? = null,

    @SerializedName(value = "zipUrl", alternate = ["zip_url", "url", "download_url", "downloadUrl", "package_url", "file_url"])
    val zipUrl: String? = null,

    @SerializedName(value = "changelog", alternate = ["change_log", "description", "notes", "release_notes"])
    val changelog: String? = null,

    @SerializedName(value = "sha256", alternate = ["checksum", "hash", "sha_256"])
    val sha256: String? = null,

    @SerializedName(value = "freeze", alternate = ["is_frozen", "frozen"])
    val freeze: Boolean? = null
)

object OtaGson {
    val instance: Gson by lazy {
        GsonBuilder()
            .registerTypeAdapter(UpdateRelease::class.java, UpdateReleaseDeserializer())
            .create()
    }
}

@Keep
enum class SystemUpdateStatus {
    CHECKING,
    UP_TO_DATE,
    UPDATE_AVAILABLE,
    DOWNLOADING,
    READY_TO_INSTALL,
    ERROR
}

@Keep
enum class ReleaseChannel(val displayName: String, val tag: String) {
    STABLE("Stable Channel", "stable"),
    BETA("Beta Channel", "beta")
}
