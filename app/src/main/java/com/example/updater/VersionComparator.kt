package com.example.updater

/**
 * Utility class providing version comparison and parsing operations for Power OS OTA updates.
 */
object VersionComparator {

    /**
     * Compares the installed version code with the latest remote version code.
     * Returns true when latestVersionCode is greater than currentVersionCode.
     */
    fun compareVersions(currentVersionCode: Int, latestVersionCode: Int): Boolean {
        return latestVersionCode > currentVersionCode
    }

    /**
     * Extracts the numeric version code from strings like:
     * - "4.4.0" -> 440
     * - "4.5.0-BETA" -> 450
     * - "v4.4.0" -> 440
     */
    fun parseVersionCode(versionString: String): Int {
        if (versionString.isBlank()) return 0
        val clean = versionString.trim().removePrefix("v").removePrefix("V")
        val semVerRegex = Regex("""^(\d+)\.(\d+)(?:\.(\d+))?""")
        val match = semVerRegex.find(clean)
        if (match != null) {
            val major = match.groupValues[1].toIntOrNull() ?: 0
            val minor = match.groupValues[2].toIntOrNull() ?: 0
            val patch = match.groupValues.getOrNull(3)?.toIntOrNull() ?: 0
            return (major * 100) + (minor * 10) + patch
        }
        val digits = clean.filter { it.isDigit() }
        return digits.toIntOrNull() ?: 0
    }

    /**
     * Returns the release with the highest versionCode from the provided list.
     */
    fun getNewestRelease(releasesList: List<Release>): Release {
        return releasesList.maxByOrNull { it.versionCode }
            ?: throw NoSuchElementException("Release list is empty")
    }

    /**
     * Returns only releases matching the requested channel ("stable" or "beta").
     */
    fun filterReleasesByChannel(releases: List<Release>, channel: String): List<Release> {
        return releases.filter { it.channel.equals(channel.trim(), ignoreCase = true) }
    }
}
