package app.netlify.ringiva

import app.netlify.ringiva.update.UpdateAsset
import app.netlify.ringiva.update.UpdateCancellation
import app.netlify.ringiva.update.UpdateInFlightGuard
import app.netlify.ringiva.update.UpdatePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Audit R-11 (v1.1.25): exact asset selection, size/digest/identity
 * verification and cancel/in-flight state — pure JVM, no Android.
 */
class UpdatePolicyTest {

    private fun asset(name: String) =
        UpdateAsset(name = name, url = "https://example.invalid/$name")

    private val releaseAssets = listOf(
        asset("Ringiva-1.1.25-arm64-v8a.apk"),
        asset("Ringiva-1.1.25-armeabi-v7a.apk"),
        asset("Ringiva-1.1.25-x86.apk"),
        asset("Ringiva-1.1.25-x86_64.apk"),
        asset("Ringiva-1.1.25-universal.apk")
    )

    @Test
    fun universalPreferredAsBefore() {
        val chosen = UpdatePolicy.selectAsset(releaseAssets, listOf("arm64-v8a"))
        assertEquals("Ringiva-1.1.25-universal.apk", chosen?.name)
    }

    @Test
    fun exactAbiChosenWhenNoUniversal() {
        val splits = releaseAssets.dropLast(1)
        assertEquals(
            "Ringiva-1.1.25-arm64-v8a.apk",
            UpdatePolicy.selectAsset(splits, listOf("arm64-v8a", "armeabi-v7a"))?.name
        )
        assertEquals(
            "Ringiva-1.1.25-armeabi-v7a.apk",
            UpdatePolicy.selectAsset(splits, listOf("armeabi-v7a"))?.name
        )
    }

    @Test
    fun x86NeverMatchesX8664Build() {
        val only64 = listOf(asset("Ringiva-1.1.25-x86_64.apk"))
        assertNull(UpdatePolicy.selectAsset(only64, listOf("x86")))
        assertEquals(
            "Ringiva-1.1.25-x86_64.apk",
            UpdatePolicy.selectAsset(only64, listOf("x86_64"))?.name
        )
    }

    @Test
    fun noFirstApkFallbackForWrongAbi() {
        val wrongOnly = listOf(asset("Ringiva-1.1.25-arm64-v8a.apk"))
        assertNull(UpdatePolicy.selectAsset(wrongOnly, listOf("x86_64")))
        assertNull(UpdatePolicy.selectAsset(emptyList(), listOf("arm64-v8a")))
        assertNull(
            UpdatePolicy.selectAsset(
                listOf(asset("notes.txt"), asset("Ringiva-1.1.25-universal.zip")),
                listOf("arm64-v8a")
            )
        )
    }

    @Test
    fun sizeCaps() {
        assertTrue(UpdatePolicy.declaredSizeAcceptable(-1L))
        assertTrue(UpdatePolicy.declaredSizeAcceptable(15_000_000L))
        assertFalse(UpdatePolicy.declaredSizeAcceptable(0L))
        assertFalse(UpdatePolicy.declaredSizeAcceptable(UpdatePolicy.MAX_APK_BYTES + 1))
        assertTrue(UpdatePolicy.downloadedSizeAcceptable(UpdatePolicy.MAX_APK_BYTES))
        assertFalse(UpdatePolicy.downloadedSizeAcceptable(UpdatePolicy.MAX_APK_BYTES + 1))
    }

    @Test
    fun digestParsingAndMatching() {
        val hex = "a".repeat(64)
        assertEquals(hex, UpdatePolicy.parseDigestSha256("sha256:$hex"))
        assertEquals(hex, UpdatePolicy.parseDigestSha256(hex.uppercase()))
        assertNull(UpdatePolicy.parseDigestSha256(null))
        assertNull(UpdatePolicy.parseDigestSha256("sha256:not-hex"))
        assertNull(UpdatePolicy.parseDigestSha256("abc"))

        assertTrue(UpdatePolicy.digestMatches("sha256:$hex", hex))
        assertFalse(UpdatePolicy.digestMatches(hex, "b".repeat(64)))
        assertFalse(UpdatePolicy.digestMatches(hex, null))
        // Absent expected digest (older release) cannot be verified
        // here and passes; identity checks still apply.
        assertTrue(UpdatePolicy.digestMatches(null, hex))
    }

    @Test
    fun identityGate() {
        assertTrue(
            UpdatePolicy.identityAcceptable(
                downloadedPackage = "app.netlify.ringiva",
                expectedPackage = "app.netlify.ringiva",
                downloadedVersionName = "1.1.25",
                expectedVersionName = "v1.1.25",
                installedVersionName = "1.1.24"
            )
        )
        // Wrong package never installs.
        assertFalse(
            UpdatePolicy.identityAcceptable(
                "com.example.other", "app.netlify.ringiva",
                "1.1.25", "1.1.25", "1.1.24"
            )
        )
        // Not the promised version.
        assertFalse(
            UpdatePolicy.identityAcceptable(
                "app.netlify.ringiva", "app.netlify.ringiva",
                "1.1.26", "1.1.25", "1.1.24"
            )
        )
        // Not newer than installed.
        assertFalse(
            UpdatePolicy.identityAcceptable(
                "app.netlify.ringiva", "app.netlify.ringiva",
                "1.1.24", "1.1.24", "1.1.24"
            )
        )
        // Unknown archive identity refuses.
        assertFalse(
            UpdatePolicy.identityAcceptable(
                null, "app.netlify.ringiva", "1.1.25", "1.1.25", "1.1.24"
            )
        )
        assertFalse(
            UpdatePolicy.identityAcceptable(
                "app.netlify.ringiva", "app.netlify.ringiva",
                null, "1.1.25", "1.1.24"
            )
        )
    }

    @Test
    fun cancellationToken() {
        val token = UpdateCancellation()
        assertFalse(token.isCancelled)
        token.cancel()
        assertTrue(token.isCancelled)
        token.cancel() // idempotent
        assertTrue(token.isCancelled)
    }

    @Test
    fun inFlightGuardIsSingleFlight() {
        val guard = UpdateInFlightGuard()
        assertTrue(guard.tryAcquire())
        assertTrue(guard.isBusy)
        assertFalse(guard.tryAcquire())
        guard.release()
        assertFalse(guard.isBusy)
        assertTrue(guard.tryAcquire())
        guard.release()
    }
}
