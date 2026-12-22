package app.netlify.ringiva.update

import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI

/** What the update popup needs: the new version, its short changelog,
 *  and the chosen APK's download URL plus its declared size and
 *  SHA-256 digest (when GitHub provides them) for verification. */
data class ReleaseInfo(
    val tag: String,
    val versionName: String,
    val changelog: String,
    val apkUrl: String,
    val apkSizeBytes: Long = -1L,
    val apkDigestSha256: String? = null
)

/** The pending-update prompt shown on launch (Update / Cancel). */
data class UpdatePrompt(
    val versionName: String,
    val changelog: String,
    val apkUrl: String,
    val apkSizeBytes: Long = -1L,
    val apkDigestSha256: String? = null
)

/**
 * In-app updater (1.1.18): checks the public GitHub releases of
 * TheSMandal/Ringiva on every app launch. No auth, no account, no
 * tracking — one unauthenticated GET of the latest release. Any
 * failure (offline, GitHub unreachable, unexpected JSON) returns null
 * and the app carries on silently with no popup.
 *
 * Version compare, changelog excerpt and asset selection are pure
 * functions (UpdatePolicy), unit-tested on the JVM; only
 * fetchLatestRelease touches the network.
 *
 * FIX (1.1.25, audit R-11): checks are single-flight (launch + manual
 * triggers cannot run in parallel), and the APK asset is chosen
 * exactly — universal preferred, else this device's ABI, never an
 * arbitrary first APK.
 */
object UpdateChecker {

    const val LATEST_RELEASE_URL =
        "https://api.github.com/repos/TheSMandal/Ringiva/releases/latest"

    private val checkGuard = UpdateInFlightGuard()

    /** Most recent successful fetch, so a trigger that arrives while
     *  a check is already running (or just finished) reuses its
     *  result instead of starting a parallel request or reporting a
     *  false failure. Also lets UpdateInstaller verify the download
     *  against the size/digest of the release it came from. */
    @Volatile
    var lastRelease: ReleaseInfo? = null
        private set

    @Volatile
    private var lastReleaseAtMs: Long = 0L

    private const val LAST_RELEASE_FRESH_MS = 60_000L

    /** "v1.1.19" -> [1, 1, 19]; anything unparseable -> null. */
    fun parseVersion(text: String): List<Int>? = UpdatePolicy.parseVersion(text)

    /** True only when the latest release tag is a strictly newer
     *  version than the installed version name. Unparseable input
     *  never triggers an update. */
    fun isNewerVersion(latestTag: String, currentVersionName: String): Boolean =
        UpdatePolicy.isNewerVersion(latestTag, currentVersionName)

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

    /** One GET of the latest public release; null on any failure.
     *  Single-flight: a call made while a check is already running
     *  returns the fresh cached result (or null) instead of firing a
     *  second parallel request. */
    suspend fun fetchLatestRelease(): ReleaseInfo? = withContext(Dispatchers.IO) {
        if (!checkGuard.tryAcquire()) {
            val cached = lastRelease
            return@withContext if (
                cached != null &&
                System.currentTimeMillis() - lastReleaseAtMs < LAST_RELEASE_FRESH_MS
            ) cached else null
        }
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
            val assetsJson = json.optJSONArray("assets") ?: return@withContext null
            val assets = ArrayList<UpdateAsset>(assetsJson.length())
            for (i in 0 until assetsJson.length()) {
                val asset = assetsJson.optJSONObject(i) ?: continue
                assets.add(
                    UpdateAsset(
                        name = asset.optString("name", ""),
                        url = asset.optString("browser_download_url", ""),
                        sizeBytes = asset.optLong("size", -1L),
                        digestSha256 = UpdatePolicy.parseDigestSha256(
                            asset.optString("digest", "")
                        )
                    )
                )
            }
            // Exact selection (R-11): universal preferred as before,
            // else this device's ABI — never an arbitrary first APK,
            // which could be a wrong-ABI build.
            val chosen = UpdatePolicy.selectAsset(
                assets,
                Build.SUPPORTED_ABIS?.toList() ?: emptyList()
            ) ?: return@withContext null
            if (!UpdatePolicy.declaredSizeAcceptable(chosen.sizeBytes)) {
                return@withContext null
            }
            val release = ReleaseInfo(
                tag = tag,
                versionName = tag.trimStart('v', 'V'),
                changelog = excerptChangelog(body),
                apkUrl = chosen.url,
                apkSizeBytes = chosen.sizeBytes,
                apkDigestSha256 = chosen.digestSha256
            )
            lastRelease = release
            lastReleaseAtMs = System.currentTimeMillis()
            release
        } catch (_: Throwable) {
            null
        } finally {
            connection?.disconnect()
            checkGuard.release()
        }
    }
}
