package app.netlify.ringiva.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URI

/**
 * Download + system-installer half of the in-app updater (1.1.18).
 * The APK is downloaded to app-private cache storage, then handed to
 * the standard Android package installer — Ringiva never installs
 * anything itself. All functions are plain blocking I/O / intent
 * builders; callers run them off the main thread.
 */
object UpdateInstaller {

    /**
     * Downloads the APK to [destFile] (parent dirs created). Returns
     * true only on a complete HTTP 200 download; deletes any partial
     * file on failure. [onProgress] reports (downloadedBytes, totalBytes)
     * with totalBytes = -1 when the server sends no Content-Length.
     */
    fun downloadApk(
        url: String,
        destFile: File,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): Boolean {
        var connection: HttpURLConnection? = null
        try {
            destFile.parentFile?.mkdirs()
            connection = (URI(url).toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                setRequestProperty("User-Agent", "Ringiva")
                connectTimeout = 10_000
                readTimeout = 15_000
            }
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return false
            val total = connection.contentLengthLong
            var downloaded = 0L
            connection.inputStream.use { input ->
                FileOutputStream(destFile).use { output ->
                    val buffer = ByteArray(8192)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        onProgress(downloaded, total)
                    }
                }
            }
            // A truncated download must never be offered to the installer.
            if (total > 0 && downloaded != total) {
                destFile.delete()
                return false
            }
            return destFile.exists() && destFile.length() > 0
        } catch (_: Throwable) {
            try { destFile.delete() } catch (_: Throwable) {}
            return false
        } finally {
            connection?.disconnect()
        }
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
