package app.netlify.ringiva.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI

/** What the update popup needs: the new version, its short changelog,
 *  and the universal APK download URL. */
data class ReleaseInfo(
    val tag: String,
    val versionName: String,
    val changelog: String,
    val apkUrl: String
)

/** The pending-update prompt shown on launch (Update / Cancel). */
data class UpdatePrompt(
    val versionName: String,
    val changelog: String,
    val apkUrl: String
)

/**
 * In-app updater (1.1.18): checks the public GitHub releases of
 * TheSMandal/Ringiva on every app launch. No auth, no account, no
 * tracking — one unauthenticated GET of the latest release. Any
 * failure (offline, GitHub unreachable, unexpected JSON) returns null
 * and the app carries on silently with no popup.
 *
 * Version compare and changelog excerpt are pure functions, unit-
 * tested on the JVM; only fetchLatestRelease touches the network.
 */
object UpdateChecker {

    const val LATEST_RELEASE_URL =
        "https://api.github.com/repos/TheSMandal/Ringiva/releases/latest"

    /** "v1.1.19" -> [1, 1, 19]; anything unparseable -> null. */
    fun parseVersion(text: String): List<Int>? {
        val clean = text.trim().trimStart('v', 'V')
        if (clean.isEmpty()) return null
        val parts = clean.split(".")
        if (parts.isEmpty() || parts.size > 4) return null
        val numbers = ArrayList<Int>(parts.size)
        for (part in parts) {
            if (part.isEmpty() || !part.all { it.isDigit() }) return null
            numbers.add(part.toInt())
        }
        return numbers
    }

    /** True only when the latest release tag is a strictly newer
     *  version than the installed version name. Unparseable input
     *  never triggers an update. */
    fun isNewerVersion(latestTag: String, currentVersionName: String): Boolean {
        val latest = parseVersion(latestTag) ?: return false
        val current = parseVersion(currentVersionName) ?: return false
        val size = maxOf(latest.size, current.size)
        for (i in 0 until size) {
            val l = latest.getOrElse(i) { 0 }
            val c = current.getOrElse(i) { 0 }
            if (l != c) return l > c
        }
        return false
    }

    /**
     * Short readable excerpt of a GitHub release body for the small
     * update popup: first few non-empty lines, markdown headers/bold/
     * bullets stripped to plain text, capped so the popup stays small.
     * Never returns the raw markdown dump; empty body -> "" (the popup
     * then shows no changelog section).
     */
    fun excerptChangelog(body: String, maxLines: Int = 5, maxChars: Int = 400): String {
        val lines = body.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { line ->
                var text = line
                // "## Ringiva 1.1.18 — ..." -> "Ringiva 1.1.18 — ..."
                while (text.startsWith("#")) text = text.trimStart('#').trim()
                // "- item" / "* item" / "> quote" -> "item"
                text = text.removePrefix("- ").removePrefix("* ").removePrefix("> ").trim()
                // "**bold**" -> "bold"
                text = text.replace("**", "")
                text
            }
            .filter { it.isNotEmpty() }
            .take(maxLines)
            .toList()
        if (lines.isEmpty()) return ""
        val joined = lines.joinToString("\n")
        return if (joined.length <= maxChars) joined
        else joined.take(maxChars).trimEnd() + "…"
    }

    /** One GET of the latest public release; null on any failure. */
    suspend fun fetchLatestRelease(): ReleaseInfo? = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        try {
            connection = (URI(LATEST_RELEASE_URL).toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "Ringiva")
                connectTimeout = 5_000
                readTimeout = 5_000
            }
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return@withContext null
            val text = connection.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(text)
            val tag = json.optString("tag_name", "")
            if (tag.isBlank()) return@withContext null
            val body = json.optString("body", "")
            val assets = json.optJSONArray("assets") ?: return@withContext null
            var universalUrl: String? = null
            var firstApkUrl: String? = null
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name", "")
                val url = asset.optString("browser_download_url", "")
                if (!name.endsWith(".apk", ignoreCase = true) || url.isBlank()) continue
                if (firstApkUrl == null) firstApkUrl = url
                // The universal APK is correct on every ABI, so it is
                // always the one the updater downloads.
                if (name.contains("universal", ignoreCase = true)) {
                    universalUrl = url
                    break
                }
            }
            val apkUrl = universalUrl ?: firstApkUrl ?: return@withContext null
            ReleaseInfo(
                tag = tag,
                versionName = tag.trimStart('v', 'V'),
                changelog = excerptChangelog(body),
                apkUrl = apkUrl
            )
        } catch (_: Throwable) {
            null
        } finally {
            connection?.disconnect()
        }
    }
}
