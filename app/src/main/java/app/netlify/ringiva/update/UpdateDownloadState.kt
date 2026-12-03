package app.netlify.ringiva.update

import java.io.File

/** State of the in-app update download (1.1.18). */
sealed class UpdateDownloadState {
    /** Nothing downloading. */
    data object Idle : UpdateDownloadState()

    /** Download in progress; progress is 0..1. */
    data class Downloading(val progress: Float) : UpdateDownloadState()

    /** APK fully downloaded — the UI fires the system installer. */
    data class Ready(val file: File) : UpdateDownloadState()

    /** Download failed (offline, server error, truncated file). */
    data object Failed : UpdateDownloadState()
}
