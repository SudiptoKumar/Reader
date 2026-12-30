package io.github.sudiptokumar.reader

import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject

/**
 * The one network call Reader makes, and only when the reader taps
 * Check for updates: GitHub's latest-release record for this repository.
 * No file, name or identifier is sent; the reply is the version, its short
 * notes and the APK asset link, which the browser downloads so Android's
 * own installer asks before anything installs.
 */
internal data class ReleaseInfo(
    val version: String,
    val notes: String,
    val apkUrl: String?,
    val pageUrl: String
)

internal object UpdateCheck {

    private const val LATEST =
        "https://api.github.com/repos/SudiptoKumar/Reader/releases/latest"

    /** Fetches and parses the latest release. Throws on any network or shape error. */
    fun fetchLatest(): ReleaseInfo {
        val connection = URL(LATEST).openConnection() as HttpURLConnection
        connection.connectTimeout = 10_000
        connection.readTimeout = 10_000
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        connection.setRequestProperty("User-Agent", "Reader-Android")
        try {
            check(connection.responseCode == 200) { "HTTP ${connection.responseCode}" }
            return parse(connection.inputStream.bufferedReader().use { it.readText() })
        } finally {
            connection.disconnect()
        }
    }

    fun parse(json: String): ReleaseInfo {
        val root = JSONObject(json)
        val version = root.optString("tag_name").removePrefix("v").trim()
        require(version.isNotEmpty()) { "no tag_name" }
        val assets = root.optJSONArray("assets")
        var apkUrl: String? = null
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                if (asset.optString("name").endsWith(".apk", ignoreCase = true)) {
                    apkUrl = asset.optString("browser_download_url").ifEmpty { null }
                    break
                }
            }
        }
        val notes = root.optString("body")
            .lineSequence()
            .map { it.trim().removePrefix("- ").removePrefix("* ") }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .take(3)
            .joinToString("\n")
            .take(280)
        return ReleaseInfo(version, notes, apkUrl, root.optString("html_url"))
    }

    /** True when [latest] is a higher dotted version than [current]. */
    fun isNewer(latest: String, current: String): Boolean {
        fun parts(version: String) = version.removePrefix("v")
            .split('.')
            .map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val a = parts(latest)
        val b = parts(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }
}
