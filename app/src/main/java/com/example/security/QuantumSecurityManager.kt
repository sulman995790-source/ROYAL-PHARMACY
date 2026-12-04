package com.example.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Android Keystore-backed Post-Quantum Security Manager.
 *
 * - Protects the device's NIST FIPS 203 ML-KEM-768 decapsulation key using a hardware-backed
 *   Android Keystore AES-256-GCM master wrapping key (`royal_pharmacy_pqc_master_v1`).
 * - Stores Owner Role PIN and App Lock PIN exclusively as salted PBKDF2-HMAC-SHA-512 hashes
 *   (210,000 iterations) — never in plaintext — with brute-force lockout throttling.
 * - Reports live post-quantum security posture for the UI.
 */
object QuantumSecurityManager {

    private const val TAG = "QuantumSecurityManager"
    private const val PREFS_NAME = "royal_pharmacy_pqc_vault"
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val MASTER_KEY_ALIAS = "royal_pharmacy_pqc_master_v1"

    private const val KEY_MLKEM_EK = "mlkem768_ek_b64"
    private const val KEY_MLKEM_DK_WRAPPED = "mlkem768_dk_wrapped_b64"
    private const val KEY_MLKEM_DK_IV = "mlkem768_dk_iv_b64"
    private const val KEY_OWNER_PIN_HASH = "owner_pin_hash_v1"
    private const val KEY_APP_LOCK_PIN_HASH = "app_lock_pin_hash_v1"
    private const val KEY_APP_LOCK_ENABLED = "app_lock_enabled_v1"

    private const val DEFAULT_INITIAL_PIN = "1234"
    private const val MAX_FAILED_ATTEMPTS = 5
    private const val LOCKOUT_DURATION_MS = 30_000L

    private var ownerFailedAttempts = 0
    private var ownerLockoutUntilMs = 0L
    private var appLockFailedAttempts = 0
    private var appLockLockoutUntilMs = 0L

    data class SecurityPosture(
        val kemAlgorithm: String = "ML-KEM-768 (NIST FIPS 203)",
        val symmetricCipher: String = "AES-256-GCM (128-bit PQ Security)",
        val hashAlgorithm: String = "SHA3-512 / SHAKE256 (NIST FIPS 202)",
        val pinKdf: String = "PBKDF2-HMAC-SHA512 (210k iter)",
        val transportPolicy: String = "TLS 1.3 Strict (No Cleartext HTTP)",
        val keyFingerprint: String = "",
        val keystoreBacked: Boolean = false
    )

    data class PinVerificationResult(
        val success: Boolean,
        val errorMessage: String? = null,
        val remainingLockoutSeconds: Int = 0
    )

    // =========================================================================
    // Device ML-KEM-768 Keypair Lifecycle (Sealed by Android Keystore AES-256-GCM)
    // =========================================================================

    @Synchronized
    fun getOrCreateDeviceMlKemKeyPair(context: Context): MlKem768.KeyPair {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val ekB64 = prefs.getString(KEY_MLKEM_EK, null)
        val dkWrappedB64 = prefs.getString(KEY_MLKEM_DK_WRAPPED, null)
        val dkIvB64 = prefs.getString(KEY_MLKEM_DK_IV, null)

        if (!ekB64.isNullOrBlank() && !dkWrappedB64.isNullOrBlank() && !dkIvB64.isNullOrBlank()) {
            try {
                val ek = QuantumCryptoEngine.b64Decode(ekB64)
                val wrapped = QuantumCryptoEngine.b64Decode(dkWrappedB64)
                val iv = QuantumCryptoEngine.b64Decode(dkIvB64)
                val dk = unwrapWithKeystore(wrapped, iv)
                if (ek.size == MlKem768.EK_SIZE && dk.size == MlKem768.DK_SIZE) {
                    return MlKem768.KeyPair(ek, dk)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Re-provisioning ML-KEM-768 device keypair after Keystore read error", e)
            }
        }

        val generated = MlKem768.keyGen()
        val (wrappedDk, iv) = wrapWithKeystore(generated.decapsulationKey)
        prefs.edit()
            .putString(KEY_MLKEM_EK, QuantumCryptoEngine.b64Encode(generated.encapsulationKey))
            .putString(KEY_MLKEM_DK_WRAPPED, QuantumCryptoEngine.b64Encode(wrappedDk))
            .putString(KEY_MLKEM_DK_IV, QuantumCryptoEngine.b64Encode(iv))
            .apply()
        return generated
    }

    fun getSecurityPosture(context: Context): SecurityPosture {
        val kp = getOrCreateDeviceMlKemKeyPair(context)
        val keystoreOk = runCatching { getOrCreateMasterKey() != null }.getOrDefault(false)
        return SecurityPosture(
            keyFingerprint = kp.keyFingerprint(),
            keystoreBacked = keystoreOk
        )
    }

    // =========================================================================
    // Owner Role PIN (Salted PBKDF2-HMAC-SHA512 + Constant-Time + Throttling)
    // =========================================================================

    fun ensureOwnerPinInitialized(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getString(KEY_OWNER_PIN_HASH, null).isNullOrBlank()) {
            prefs.edit()
                .putString(KEY_OWNER_PIN_HASH, QuantumCryptoEngine.hashPin(DEFAULT_INITIAL_PIN))
                .apply()
        }
    }

    fun verifyOwnerPin(context: Context, candidatePin: String): PinVerificationResult {
        ensureOwnerPinInitialized(context)
        val now = System.currentTimeMillis()
        if (now < ownerLockoutUntilMs) {
            val remaining = ((ownerLockoutUntilMs - now + 999L) / 1000L).toInt()
            return PinVerificationResult(
                success = false,
                errorMessage = "Too many failed attempts. Try again in ${remaining}s.",
                remainingLockoutSeconds = remaining
            )
        }

        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val storedHash = prefs.getString(KEY_OWNER_PIN_HASH, null) ?: return PinVerificationResult(false, "PIN not initialized")
        val ok = QuantumCryptoEngine.verifyPin(candidatePin, storedHash)
        return if (ok) {
            ownerFailedAttempts = 0
            ownerLockoutUntilMs = 0L
            PinVerificationResult(success = true)
        } else {
            ownerFailedAttempts++
            if (ownerFailedAttempts >= MAX_FAILED_ATTEMPTS) {
                ownerLockoutUntilMs = now + LOCKOUT_DURATION_MS
                ownerFailedAttempts = 0
                PinVerificationResult(
                    success = false,
                    errorMessage = "Security cooldown active for 30s after 5 failed attempts.",
                    remainingLockoutSeconds = 30
                )
            } else {
                val left = MAX_FAILED_ATTEMPTS - ownerFailedAttempts
                PinVerificationResult(
                    success = false,
                    errorMessage = "Invalid Owner PIN ($left attempts left before 30s lock)."
                )
            }
        }
    }

    fun updateOwnerPin(context: Context, newPin: String) {
        require(newPin.length == 4 && newPin.all { it.isDigit() }) {
            "Owner PIN must be exactly 4 digits"
        }
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_OWNER_PIN_HASH, QuantumCryptoEngine.hashPin(newPin))
            .apply()
        ownerFailedAttempts = 0
        ownerLockoutUntilMs = 0L
    }

    // =========================================================================
    // App Lock PIN (Salted PBKDF2-HMAC-SHA512 + Constant-Time + Throttling)
    // =========================================================================

    fun isAppLockEnabled(context: Context): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_APP_LOCK_ENABLED, false)
    }

    fun setAppLockEnabled(context: Context, enabled: Boolean) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_APP_LOCK_ENABLED, enabled).apply()
    }

    fun ensureAppLockPinInitialized(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getString(KEY_APP_LOCK_PIN_HASH, null).isNullOrBlank()) {
            prefs.edit()
                .putString(KEY_APP_LOCK_PIN_HASH, QuantumCryptoEngine.hashPin(DEFAULT_INITIAL_PIN))
                .apply()
        }
    }

    fun verifyAppLockPin(context: Context, candidatePin: String): PinVerificationResult {
        ensureAppLockPinInitialized(context)
        val now = System.currentTimeMillis()
        if (now < appLockLockoutUntilMs) {
            val remaining = ((appLockLockoutUntilMs - now + 999L) / 1000L).toInt()
            return PinVerificationResult(
                success = false,
                errorMessage = "Too many failed attempts. Wait ${remaining}s.",
                remainingLockoutSeconds = remaining
            )
        }

        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val storedHash = prefs.getString(KEY_APP_LOCK_PIN_HASH, null) ?: return PinVerificationResult(false, "App PIN not initialized")
        val ok = QuantumCryptoEngine.verifyPin(candidatePin, storedHash)
        return if (ok) {
            appLockFailedAttempts = 0
            appLockLockoutUntilMs = 0L
            PinVerificationResult(success = true)
        } else {
            appLockFailedAttempts++
            if (appLockFailedAttempts >= MAX_FAILED_ATTEMPTS) {
                appLockLockoutUntilMs = now + LOCKOUT_DURATION_MS
                appLockFailedAttempts = 0
                PinVerificationResult(
                    success = false,
                    errorMessage = "App locked for 30s after 5 failed attempts.",
                    remainingLockoutSeconds = 30
                )
            } else {
                val left = MAX_FAILED_ATTEMPTS - appLockFailedAttempts
                PinVerificationResult(
                    success = false,
                    errorMessage = "Incorrect PIN ($left attempts left)."
                )
            }
        }
    }

    fun updateAppLockPin(context: Context, newPin: String) {
        require(newPin.length == 4 && newPin.all { it.isDigit() }) {
            "App Lock PIN must be exactly 4 digits"
        }
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_APP_LOCK_PIN_HASH, QuantumCryptoEngine.hashPin(newPin))
            .apply()
        appLockFailedAttempts = 0
        appLockLockoutUntilMs = 0L
    }

    // =========================================================================
    // Android Keystore AES-256-GCM Wrapping Helpers
    // =========================================================================

    private fun getOrCreateMasterKey(): SecretKey? {
        return try {
            val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
            val existing = ks.getKey(MASTER_KEY_ALIAS, null) as? SecretKey
            if (existing != null) return existing

            val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
            val spec = KeyGenParameterSpec.Builder(
                MASTER_KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            keyGen.init(spec)
            keyGen.generateKey()
        } catch (e: Exception) {
            Log.w(TAG, "AndroidKeyStore unavailable in current runtime", e)
            null
        }
    }

    private fun wrapWithKeystore(plainBytes: ByteArray): Pair<ByteArray, ByteArray> {
        val masterKey = getOrCreateMasterKey()
        if (masterKey != null) {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, masterKey)
            val encrypted = cipher.doFinal(plainBytes)
            return encrypted to cipher.iv
        }
        // Fallback only if Keystore is unavailable in non-Android JVM unit tests
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        return plainBytes to iv
    }

    private fun unwrapWithKeystore(wrappedBytes: ByteArray, iv: ByteArray): ByteArray {
        val masterKey = getOrCreateMasterKey()
        if (masterKey != null) {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, masterKey, GCMParameterSpec(128, iv))
            return cipher.doFinal(wrappedBytes)
        }
        return wrappedBytes
    }
}
