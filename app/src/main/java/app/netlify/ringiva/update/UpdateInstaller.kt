package app.netlify.ringiva.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest

/**
 * Download + system-installer half of the in-app updater (1.1.18).
 * The APK is downloaded to app-private cache storage, then handed to
 * the standard Android package installer — Ringiva never installs
 * anything itself. All functions are plain blocking I/O / intent
 * builders; callers run them off the main thread.
 *
 * FIX (1.1.25, audit R-11): Cancel really cancels (cooperative token
 * polled between chunks + connection disconnect), downloads are
 * single-flight and size-capped, old update APKs are cleaned up, and
 * [verifyDownloadedApk] gates the installer on package, version,
 * size and (when GitHub provides one) SHA-256 digest.
 */
object UpdateInstaller {

    private val downloadGuard = UpdateInFlightGuard()

    /** The in-flight download's token + connection, so
     *  [cancelActiveDownload] can stop it from any thread. */
    @Volatile
    private var activeCancellation: UpdateCancellation? = null

    @Volatile
    private var activeConnection: HttpURLConnection? = null

    /**
     * Cancels the in-flight update download, if any: sets the
     * cooperative token the download loop polls and disconnects the
     * connection so a blocked read aborts at once. The partial file
     * is deleted by the download itself; no installer can follow.
     */
    fun cancelActiveDownload() {
        activeCancellation?.cancel()
        try {
            activeConnection?.disconnect()
        } catch (_: Throwable) {
        }
    }

    /** True while an update download is running. */
    val isDownloadInFlight: Boolean
        get() = downloadGuard.isBusy

    /**
     * Downloads the APK to [destFile] (parent dirs created). Returns
     * true only on a complete HTTP 200 download within the size cap;
     * deletes any partial file on failure or cancellation.
     * [onProgress] reports (downloadedBytes, totalBytes) with
     * totalBytes = -1 when neither the server nor the release asset
     * declares a size. [cancellation] lets the caller cancel
     * cooperatively; [cancelActiveDownload] works without one.
     * Single-flight: a second concurrent call returns false at once.
     */
    fun downloadApk(
        url: String,
        destFile: File,
        cancellation: UpdateCancellation? = null,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): Boolean {
        if (!downloadGuard.tryAcquire()) return false
        val token = cancellation ?: UpdateCancellation()
        activeCancellation = token
        var connection: HttpURLConnection? = null
        try {
            if (token.isCancelled) { destFile.delete(); return false }
            destFile.parentFile?.mkdirs()
            // Old update APKs never accumulate: anything else in the
            // updates dir is a previous version's leftover.
            destFile.parentFile?.let { cleanupOldApks(it, keep = destFile) }
            connection = (URI(url).toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                setRequestProperty("User-Agent", "Ringiva")
                connectTimeout = 10_000
                readTimeout = 15_000
            }
            activeConnection = connection
            if (token.isCancelled) { destFile.delete(); return false }
            if (connection.responseCode != HttpURLConnection.HTTP_OK) { destFile.delete(); return false }
            val declaredTotal = connection.contentLengthLong
            if (!UpdatePolicy.declaredSizeAcceptable(declaredTotal)) { destFile.delete(); return false }
            // Progress total: server Content-Length, else the release
            // asset's declared size, else unknown (-1). A chunked
            // response no longer leaves progress stuck at 0% when the
            // asset size is known.
            val assetSize = UpdateChecker.lastRelease
                ?.takeIf { it.apkUrl == url }?.apkSizeBytes ?: -1L
            val total = if (declaredTotal > 0) declaredTotal else assetSize
            var downloaded = 0L
            connection.inputStream.use { input ->
                FileOutputStream(destFile).use { output ->
                    val buffer = ByteArray(8192)
                    while (true) {
                        if (token.isCancelled) break
                        val read = input.read(buffer)
                        if (read < 0) break
                        downloaded += read
                        if (!UpdatePolicy.downloadedSizeAcceptable(downloaded)) break
                        output.write(buffer, 0, read)
                        onProgress(downloaded, total)
                    }
                }
            }
            if (token.isCancelled) {
                destFile.delete()
                return false
            }
            if (!UpdatePolicy.downloadedSizeAcceptable(downloaded)) {
                destFile.delete()
                return false
            }
            // A truncated download must never be offered to the
            // installer — checked against the server total when sent,
            // and against the asset's declared size when known (this
            // also catches chunked truncation).
            val expectedTotal = when {
                declaredTotal > 0 -> declaredTotal
                assetSize > 0 -> assetSize
                else -> -1L
            }
            if (expectedTotal > 0 && downloaded != expectedTotal) {
                destFile.delete()
                return false
            }
            return destFile.exists() && destFile.length() > 0
        } catch (_: Throwable) {
            try { destFile.delete() } catch (_: Throwable) {}
            return false
        } finally {
            if (activeConnection === connection) activeConnection = null
            if (activeCancellation === token) activeCancellation = null
            try { connection?.disconnect() } catch (_: Throwable) {}
            downloadGuard.release()
        }
    }

    /** Deletes every .apk in [dir] except [keep] (previous update
     *  downloads). Best-effort; never throws. */
    fun cleanupOldApks(dir: File, keep: File? = null) {
        try {
            val keepPath = keep?.canonicalPath
            dir.listFiles()?.forEach { file ->
                if (file.isFile &&
                    file.name.endsWith(".apk", ignoreCase = true) &&
                    file.canonicalPath != keepPath
                ) {
                    try { file.delete() } catch (_: Throwable) {}
                }
            }
        } catch (_: Throwable) {
        }
    }

    /** SHA-256 of [file] as lower-case hex, or null on any failure. */
    fun sha256Hex(file: File): String? {
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Verification gate before the installer is launched (R-11):
     * the file must exist within the size cap, its SHA-256 must match
     * the release asset digest when one is known, and the archive's
     * package must be this app at exactly [expectedVersionName] and
     * newer than the installed version. Any failure deletes the file
     * and returns false — a corrupt, truncated or wrong APK never
     * reaches the installer. Blocking I/O; call off the main thread
     * when possible (the file is ~15 MB, hashing is fast).
     */
    fun verifyDownloadedApk(
        context: Context,
        apkFile: File,
        expectedVersionName: String,
        expectedDigestSha256: String? = null,
        expectedSizeBytes: Long = -1L
    ): Boolean {
        val ok = try {
            if (!apkFile.isFile) return false
            val length = apkFile.length()
            if (length <= 0 || !UpdatePolicy.downloadedSizeAcceptable(length)) {
                return false
            }
            // Fall back to the fetched release's size/digest when the
            // caller did not carry them through.
            val release = UpdateChecker.lastRelease
                ?.takeIf { UpdatePolicy.sameVersion(it.versionName, expectedVersionName) }
            val expectedSize = if (expectedSizeBytes > 0) expectedSizeBytes
            else release?.apkSizeBytes ?: -1L
            if (expectedSize > 0 && length != expectedSize) return false
            val expectedDigest = expectedDigestSha256 ?: release?.apkDigestSha256
            if (expectedDigest != null &&
                !UpdatePolicy.digestMatches(expectedDigest, sha256Hex(apkFile))
            ) {
                return false
            }
            @Suppress("DEPRECATION")
            val archive = context.packageManager.getPackageArchiveInfo(
                apkFile.absolutePath, 0
            ) ?: return false
            @Suppress("DEPRECATION")
            val installedVersion = try {
                context.packageManager.getPackageInfo(context.packageName, 0).versionName
            } catch (_: PackageManager.NameNotFoundException) {
                null
            } ?: return false
            UpdatePolicy.identityAcceptable(
                downloadedPackage = archive.packageName,
                expectedPackage = context.packageName,
                downloadedVersionName = archive.versionName,
                expectedVersionName = expectedVersionName,
                installedVersionName = installedVersion
            )
        } catch (_: Throwable) {
            false
        }
        if (!ok) {
            try { apkFile.delete() } catch (_: Throwable) {}
        }
        return ok
    }

    /** Standard install intent for a downloaded APK via FileProvider. */
    fun installIntent(context: Context, apkFile: File): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    /** True when the system will let this app install packages
     *  (Android 8+ unknown-sources grant). Always true below API 26. */
    fun canInstallPackages(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true
        return context.packageManager.canRequestPackageInstalls()
    }

    /** Intent for the system "install unknown apps" screen for Ringiva,
     *  opened when the grant is missing so the user can allow it and
     *  then tap Update again. */
    fun unknownSourcesSettingsIntent(context: Context): Intent {
        return Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}
