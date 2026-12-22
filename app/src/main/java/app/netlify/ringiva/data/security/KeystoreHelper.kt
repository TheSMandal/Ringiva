package app.netlify.ringiva.data.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Android Keystore helper providing AES-256 GCM encryption and decryption.
 * Keeps SIP passwords encrypted at rest so they are never stored in plaintext.
 */
object KeystoreHelper {
    private const val TAG = "KeystoreHelper"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "RingivaSipKeyAlias"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_IV_LENGTH = 12
    private const val GCM_TAG_LENGTH = 128

    init {
        try {
            ensureKeyExists()
        } catch (_: Exception) {
        }
    }

    /**
     * Thrown (as a [Result] failure — see [decryptResult]) when a stored
     * ciphertext is present but cannot be decrypted: the AndroidKeyStore
     * key is missing (e.g. after a device restore — keys are never backed
     * up), the data is corrupt, or it was stored by an incompatible
     * format. Callers must distinguish this from "no password stored"
     * and surface it to the user, e.g. "stored password unreadable —
     * please re-enter it", instead of silently registering with an empty
     * password and showing only a generic 401.
     */
    class DecryptionFailedException(message: String, cause: Throwable? = null) :
        Exception(message, cause)

    private fun ensureKeyExists() {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        if (!keyStore.containsAlias(KEY_ALIAS)) {
            val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            val parameterSpec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            keyGenerator.init(parameterSpec)
            keyGenerator.generateKey()
        }
    }

    private fun getSecretKey(): SecretKey {
        ensureKeyExists()
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val entry = keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
            ?: throw IllegalStateException("Keystore entry not found")
        return entry.secretKey
    }

    /** Thrown when a password cannot be encrypted with the
     *  AndroidKeyStore key. Saving must fail loudly with this —
     *  never silently store a reversible encoding instead. */
    class EncryptionFailedException(message: String, cause: Throwable? = null) :
        Exception(message, cause)

    /**
     * Encrypts [plainText] with AES-256-GCM. Throws
     * [EncryptionFailedException] on any keystore failure
     * (v1.1.25, audit M-26): the old fallback stored "obf:" +
     * Base64 plaintext, logged only, silently downgrading
     * credential storage on a real device. Callers (account
     * Save/Test) must catch this and tell the user the password
     * could not be saved securely; [encryptResult] is the
     * Result-shaped twin for callers that prefer it. Legacy "obf:"
     * values written by old builds still decrypt (see
     * [decryptResult]) and are re-encrypted properly on next save.
     */
    fun encrypt(plainText: String): String {
        if (plainText.isEmpty()) return ""
        return try {
            val secretKey = getSecretKey()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            val iv = cipher.iv
            val cipherText = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
            val combined = ByteArray(iv.size + cipherText.size)
            System.arraycopy(iv, 0, combined, 0, iv.size)
            System.arraycopy(cipherText, 0, combined, iv.size, cipherText.size)
            Base64.encodeToString(combined, Base64.NO_WRAP)
        } catch (e: Exception) {
            Log.w(TAG, "AndroidKeyStore encryption failed: ${e.message}")
            throw EncryptionFailedException(
                "Password could not be encrypted securely — " +
                    "the AndroidKeyStore key is unavailable. " +
                    "Please try again; the account was not saved.",
                e
            )
        }
    }

    /** Result-shaped [encrypt]: failure instead of a throw. */
    fun encryptResult(plainText: String): Result<String> =
        try {
            Result.success(encrypt(plainText))
        } catch (e: EncryptionFailedException) {
            Result.failure(e)
        }

    /**
     * Decrypts [encryptedText], distinguishing failure from "no password".
     *
     * - `Result.success(plaintext)` — including `success("")` when
     *   [encryptedText] is empty, which means "no password stored" and
     *   is NOT a failure.
     * - `Result.failure(DecryptionFailedException)` — the ciphertext is
     *   present but unreadable (missing/corrupt keystore key, corrupt or
     *   truncated data). Callers that need to report this must use this
     *   function and handle the failure; see [DecryptionFailedException].
     */
    fun decryptResult(encryptedText: String): Result<String> {
        if (encryptedText.isEmpty()) return Result.success("")
        if (encryptedText.startsWith("obf:")) {
            return try {
                val raw = Base64.decode(encryptedText.substring(4), Base64.NO_WRAP)
                Result.success(String(raw, Charsets.UTF_8))
            } catch (e: Exception) {
                Result.failure(
                    DecryptionFailedException("Stored password is obfuscated but unreadable", e)
                )
            }
        }
        return try {
            val combined = Base64.decode(encryptedText, Base64.NO_WRAP)
            if (combined.size < GCM_IV_LENGTH) {
                return Result.failure(
                    DecryptionFailedException(
                        "Stored password ciphertext is too short (${combined.size} bytes); " +
                            "the stored password is unreadable — please re-enter it."
                    )
                )
            }
            val iv = ByteArray(GCM_IV_LENGTH)
            System.arraycopy(combined, 0, iv, 0, GCM_IV_LENGTH)
            val cipherTextSize = combined.size - GCM_IV_LENGTH
            val cipherText = ByteArray(cipherTextSize)
            System.arraycopy(combined, GCM_IV_LENGTH, cipherText, 0, cipherTextSize)

            val secretKey = getSecretKey()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val spec = GCMParameterSpec(GCM_TAG_LENGTH, iv)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, spec)
            val decryptedBytes = cipher.doFinal(cipherText)
            Result.success(String(decryptedBytes, Charsets.UTF_8))
        } catch (e: Exception) {
            Result.failure(
                DecryptionFailedException(
                    "Stored password could not be decrypted — the AndroidKeyStore key " +
                        "is missing or the data is corrupt (e.g. restored from a backup " +
                        "on another device). Please re-enter the password.",
                    e
                )
            )
        }
    }

    /**
     * Legacy decrypt: returns the plaintext, or "" on any failure.
     *
     * Kept only for legacy callers. The account edit screen must
     * use [decryptResult] (via RingivaViewModel.storedPasswordResult)
     * so an unreadable stored password is shown as an error instead
     * of a blank field that Save then overwrites (audit M-26). It now logs a warning on failure instead of failing
     * silently. New callers must use [decryptResult] so a stored
     * password that cannot be decrypted is distinguishable from "no
     * password stored" and can be reported to the user.
     */
    fun decrypt(encryptedText: String): String {
        return decryptResult(encryptedText)
            .onFailure { e ->
                Log.w(TAG, "decrypt failed, returning empty password: ${e.message}")
            }
            .getOrDefault("")
    }
}
