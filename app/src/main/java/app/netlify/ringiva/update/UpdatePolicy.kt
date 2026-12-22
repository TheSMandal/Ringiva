package app.netlify.ringiva.update

import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pure updater decisions (v1.1.25, audit R-11). Zero Android imports so
 * asset selection, size/digest/identity verification and the
 * cancel/in-flight state are unit-testable on a plain JVM. The network
 * and PackageManager halves live in UpdateChecker / UpdateInstaller.
 */

/** One downloadable file attached to a GitHub release. [digestSha256]
 *  is the lower-case hex SHA-256 from the asset's `digest` field
 *  ("sha256:<hex>") when GitHub provides one, else null. */
data class UpdateAsset(
    val name: String,
    val url: String,
    val sizeBytes: Long = -1L,
    val digestSha256: String? = null
)

object UpdatePolicy {

    /**
     * Hard cap on a downloaded update APK. The universal APK is
     * ~15 MB today; 64 MiB leaves years of growth room while still
     * refusing a runaway/wrong download that would fill the cache.
     */
    const val MAX_APK_BYTES: Long = 64L * 1024 * 1024

    /** "v1.1.19" -> [1, 1, 19]; anything unparseable -> null. */
    fun parseVersion(text: String): List<Int>? {
        val clean = text.trim().trimStart('v', 'V')
        if (clean.isEmpty()) return null
        val parts = clean.split(".")
        if (parts.isEmpty() || parts.size > 4) return null
        val numbers = ArrayList<Int>(parts.size)
        for (part in parts) {
            if (part.isEmpty() || !part.all { it.isDigit() }) return null
            numbers.add(part.toIntOrNull() ?: return null)
        }
        return numbers
    }

    /** True only when [latestTag] is strictly newer than
     *  [currentVersionName]. Unparseable input never triggers. */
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

    /** True when both version strings parse to the same version
     *  ("v1.1.25" == "1.1.25" == "1.1.25.0"). */
    fun sameVersion(a: String, b: String): Boolean {
        val pa = parseVersion(a) ?: return false
        val pb = parseVersion(b) ?: return false
        val size = maxOf(pa.size, pb.size)
        for (i in 0 until size) {
            if (pa.getOrElse(i) { 0 } != pb.getOrElse(i) { 0 }) return false
        }
        return true
    }

    /**
     * Exact asset selection (R-11): the universal APK is preferred, as
     * before — it is correct on every ABI. Without one, only an asset
     * whose name carries one of the device's own ABIs (in the device's
     * preference order) may be chosen. There is deliberately NO
     * "first APK" fallback: installing a wrong-ABI build is worse
     * than showing no update. Null means no usable asset.
     */
    fun selectAsset(assets: List<UpdateAsset>, supportedAbis: List<String>): UpdateAsset? {
        val apks = assets.filter {
            it.name.endsWith(".apk", ignoreCase = true) && it.url.isNotBlank()
        }
        apks.firstOrNull { it.name.contains("universal", ignoreCase = true) }
            ?.let { return it }
        for (abi in supportedAbis) {
            if (abi.isBlank()) continue
            apks.firstOrNull { nameCarriesAbi(it.name, abi) }?.let { return it }
        }
        return null
    }

    /** "Ringiva-1.1.24-arm64-v8a.apk" carries "arm64-v8a";
     *  "Ringiva-1.1.24-x86_64.apk" does NOT carry "x86" — the ABI must
     *  be a whole token, bounded by separators, so x86 never matches
     *  the x86_64 build. */
    fun nameCarriesAbi(assetName: String, abi: String): Boolean {
        val name = assetName.lowercase()
        val token = abi.lowercase()
        var index = name.indexOf(token)
        while (index >= 0) {
            val beforeOk = index == 0 || name[index - 1] in "-_."
            val after = index + token.length
            val afterOk = after >= name.length || name[after] in "-."
            if (beforeOk && afterOk) return true
            index = name.indexOf(token, index + 1)
        }
        return false
    }

    /** Normalises a GitHub asset digest ("sha256:<hex>") to bare
     *  lower-case hex, or null when absent/malformed. */
    fun parseDigestSha256(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val hex = raw.trim().removePrefix("sha256:").removePrefix("SHA256:")
            .trim().lowercase()
        if (hex.length != 64 || !hex.all { it in '0'..'9' || it in 'a'..'f' }) return null
        return hex
    }

    /**
     * Digest gate: a present expected digest must match exactly. An
     * absent digest (older releases predate the field) cannot be
     * verified here and passes — package/version verification still
     * applies before the installer. A malformed actual never passes
     * against a present expected digest.
     */
    fun digestMatches(expectedSha256: String?, actualSha256Hex: String?): Boolean {
        val expected = parseDigestSha256(expectedSha256) ?: return true
        val actual = parseDigestSha256(actualSha256Hex) ?: return false
        return expected == actual
    }

    /** Declared size gate: unknown (-1) passes (the streamed cap
     *  still applies); zero/negative-known and over-cap refuse. */
    fun declaredSizeAcceptable(sizeBytes: Long): Boolean =
        sizeBytes == -1L || (sizeBytes in 1..MAX_APK_BYTES)

    /** Streamed size gate, checked as bytes arrive. */
    fun downloadedSizeAcceptable(downloadedBytes: Long): Boolean =
        downloadedBytes in 0..MAX_APK_BYTES

    /**
     * Identity gate before the installer is launched (R-11): the
     * downloaded APK must be this app, must be exactly the version
     * the popup promised, and must be newer than what is installed.
     * Any unknown/unparseable value refuses.
     */
    fun identityAcceptable(
        downloadedPackage: String?,
        expectedPackage: String,
        downloadedVersionName: String?,
        expectedVersionName: String,
        installedVersionName: String
    ): Boolean {
        if (downloadedPackage.isNullOrBlank()) return false
        if (downloadedPackage != expectedPackage) return false
        if (downloadedVersionName.isNullOrBlank()) return false
        if (!sameVersion(downloadedVersionName, expectedVersionName)) return false
        return isNewerVersion(downloadedVersionName, installedVersionName)
    }
}

/**
 * Cooperative cancellation token for one update download (R-11).
 * The blocking download loop polls [isCancelled] between chunks and
 * the canceller also disconnects the connection, so Cancel stops the
 * transfer promptly instead of letting it finish and launch the
 * installer anyway.
 */
class UpdateCancellation {
    private val cancelled = AtomicBoolean(false)

    fun cancel() {
        cancelled.set(true)
    }

    val isCancelled: Boolean
        get() = cancelled.get()
}

/**
 * Single-flight guard (R-11): at most one update check / one update
 * download runs at a time, however many launch/manual triggers fire.
 */
class UpdateInFlightGuard {
    private val busy = AtomicBoolean(false)

    /** True when the caller won the slot and may proceed. */
    fun tryAcquire(): Boolean = busy.compareAndSet(false, true)

    fun release() {
        busy.set(false)
    }

    val isBusy: Boolean
        get() = busy.get()
}
