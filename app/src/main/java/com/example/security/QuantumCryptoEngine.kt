package com.example.security

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Post-Quantum Cryptographic Engine for Royal Pharmacy.
 *
 * Implements:
 * 1. Quantum-resistant Backup Envelope (`ROYAL_PHARMACY_PQC_V1`):
 *    - Mode `PASSPHRASE`: PBKDF2-HMAC-SHA-512 (210,000 iterations) + AES-256-GCM (128-bit PQ security vs Grover)
 *      + SHA3-512 integrity seal. Byte-for-byte interoperable with Royal Pharmacy Web ERP.
 *    - Mode `MLKEM768_DEVICE`: NIST FIPS 203 ML-KEM-768 encapsulation -> SHA3-512 key derivation
 *      + AES-256-GCM + SHA3-512 integrity seal for zero-passphrase device-bound backups.
 * 2. Quantum-resistant PIN KDF (`PBKDF2WithHmacSHA512`, 210,000 iterations, 16-byte random salt)
 *    with constant-time verification (`MessageDigest.isEqual`).
 * 3. SHA3-512 tamper-evident audit digest for clinical & dispensing logs.
 */
object QuantumCryptoEngine {

    const val ENVELOPE_FORMAT = "ROYAL_PHARMACY_PQC_V1"
    const val MODE_PASSPHRASE = "PASSPHRASE"
    const val MODE_MLKEM768_DEVICE = "MLKEM768_DEVICE"

    const val PBKDF2_ITERATIONS = 210_000
    private const val AES_KEY_BITS = 256
    private const val GCM_TAG_BITS = 128
    private const val GCM_IV_BYTES = 12
    private const val SALT_BYTES = 32
    private const val PIN_SALT_BYTES = 16
    private const val PIN_HASH_BITS = 256
    private const val DOMAIN_PREFIX = "ROYAL_PHARMACY_PQC_V1|"

    private val secureRandom = SecureRandom()

    data class EnvelopeInfo(
        val format: String,
        val mode: String,
        val cipher: String,
        val kdfOrKem: String,
        val keyFingerprint: String,
        val createdAt: String
    )

    // =========================================================================
    // Envelope Detection & Metadata
    // =========================================================================

    fun isEncryptedEnvelope(rawContent: String): Boolean {
        val trimmed = rawContent.trim()
        if (!trimmed.startsWith("{") || !trimmed.contains(ENVELOPE_FORMAT)) return false
        val fields = parseFlatJsonObject(trimmed) ?: return false
        return fields["format"] == ENVELOPE_FORMAT && !fields["ciphertext"].isNullOrBlank()
    }

    fun inspectEnvelope(rawContent: String): EnvelopeInfo? {
        val fields = parseFlatJsonObject(rawContent.trim()) ?: return null
        if (fields["format"] != ENVELOPE_FORMAT) return null
        return EnvelopeInfo(
            format = fields["format"].orEmpty(),
            mode = fields["mode"].orEmpty().ifBlank { MODE_PASSPHRASE },
            cipher = fields["cipher"].orEmpty().ifBlank { "AES-256-GCM" },
            kdfOrKem = fields["kdf"] ?: fields["kem"] ?: "PBKDF2-HMAC-SHA512",
            keyFingerprint = fields["keyFingerprint"].orEmpty(),
            createdAt = fields["createdAt"].orEmpty()
        )
    }

    // =========================================================================
    // Portable Passphrase Mode (Interoperable with Web ERP)
    // =========================================================================

    fun encryptWithPassphrase(plaintext: String, passphrase: String, createdAtIso: String = ""): String {
        require(passphrase.length >= 6) {
            "Backup passphrase must be at least 6 characters"
        }
        val salt = ByteArray(SALT_BYTES).also { secureRandom.nextBytes(it) }
        val iv = ByteArray(GCM_IV_BYTES).also { secureRandom.nextBytes(it) }
        val aesKey = derivePassphraseAes256Key(passphrase, salt, PBKDF2_ITERATIONS)

        val aad = "$ENVELOPE_FORMAT|$MODE_PASSPHRASE".toByteArray(StandardCharsets.UTF_8)
        val ciphertext = aes256GcmEncrypt(
            plaintext.toByteArray(StandardCharsets.UTF_8),
            aesKey,
            iv,
            aad
        )

        val saltB64 = b64Encode(salt)
        val ivB64 = b64Encode(iv)
        val ctB64 = b64Encode(ciphertext)
        val seal = computeEnvelopeSeal(MODE_PASSPHRASE, saltB64, ivB64, ctB64)

        val entries = linkedMapOf<String, Any>(
            "format" to ENVELOPE_FORMAT,
            "mode" to MODE_PASSPHRASE,
            "cipher" to "AES-256-GCM",
            "kdf" to "PBKDF2-HMAC-SHA512",
            "iterations" to PBKDF2_ITERATIONS,
            "salt" to saltB64,
            "iv" to ivB64,
            "ciphertext" to ctB64,
            "sha3_512_seal" to seal
        )
        if (createdAtIso.isNotBlank()) entries["createdAt"] = createdAtIso
        return encodeFlatJsonObject(entries)
    }

    fun decryptWithPassphrase(envelopeJson: String, passphrase: String): String {
        val fields = parseFlatJsonObject(envelopeJson.trim())
            ?: throw IllegalArgumentException("Malformed backup envelope JSON")
        require(fields["format"] == ENVELOPE_FORMAT) { "Unsupported backup envelope format" }
        require(fields["mode"] == MODE_PASSPHRASE) { "Backup is not passphrase-encrypted" }

        val saltB64 = requireNotNull(fields["salt"]) { "Missing salt" }
        val ivB64 = requireNotNull(fields["iv"]) { "Missing iv" }
        val ctB64 = requireNotNull(fields["ciphertext"]) { "Missing ciphertext" }
        val expectedSeal = fields["sha3_512_seal"].orEmpty()
        val iterations = (fields["iterations"]?.toIntOrNull() ?: PBKDF2_ITERATIONS).coerceAtLeast(100_000)

        if (expectedSeal.isNotBlank()) {
            val computedSeal = computeEnvelopeSeal(MODE_PASSPHRASE, saltB64, ivB64, ctB64)
            require(
                MessageDigest.isEqual(
                    expectedSeal.toByteArray(StandardCharsets.UTF_8),
                    computedSeal.toByteArray(StandardCharsets.UTF_8)
                )
            ) {
                "SHA3-512 integrity seal mismatch — backup file may be corrupted or tampered."
            }
        }

        val salt = b64Decode(saltB64)
        val iv = b64Decode(ivB64)
        val ciphertext = b64Decode(ctB64)
        val aesKey = derivePassphraseAes256Key(passphrase, salt, iterations)
        val aad = "$ENVELOPE_FORMAT|$MODE_PASSPHRASE".toByteArray(StandardCharsets.UTF_8)

        val plainBytes = aes256GcmDecrypt(ciphertext, aesKey, iv, aad)
        return String(plainBytes, StandardCharsets.UTF_8)
    }

    // =========================================================================
    // Hybrid ML-KEM-768 + AES-256-GCM Device Vault Mode (FIPS 203 + FIPS 202)
    // =========================================================================

    fun encryptWithMlKem768(
        plaintext: String,
        encapsulationKey: ByteArray,
        keyFingerprint: String,
        createdAtIso: String = ""
    ): String {
        val encap = MlKem768.encapsulate(encapsulationKey)
        val salt = ByteArray(SALT_BYTES).also { secureRandom.nextBytes(it) }
        val iv = ByteArray(GCM_IV_BYTES).also { secureRandom.nextBytes(it) }

        val aesKey = deriveKemAes256Key(encap.sharedSecret, salt)
        val aad = "$ENVELOPE_FORMAT|$MODE_MLKEM768_DEVICE|$keyFingerprint".toByteArray(StandardCharsets.UTF_8)
        val ciphertext = aes256GcmEncrypt(
            plaintext.toByteArray(StandardCharsets.UTF_8),
            aesKey,
            iv,
            aad
        )

        val kemCtB64 = b64Encode(encap.ciphertext)
        val saltB64 = b64Encode(salt)
        val ivB64 = b64Encode(iv)
        val ctB64 = b64Encode(ciphertext)
        val seal = computeEnvelopeSeal("$MODE_MLKEM768_DEVICE|$kemCtB64", saltB64, ivB64, ctB64)

        val entries = linkedMapOf<String, Any>(
            "format" to ENVELOPE_FORMAT,
            "mode" to MODE_MLKEM768_DEVICE,
            "kem" to "ML-KEM-768-FIPS203",
            "cipher" to "AES-256-GCM",
            "keyFingerprint" to keyFingerprint,
            "kemCiphertext" to kemCtB64,
            "salt" to saltB64,
            "iv" to ivB64,
            "ciphertext" to ctB64,
            "sha3_512_seal" to seal
        )
        if (createdAtIso.isNotBlank()) entries["createdAt"] = createdAtIso
        return encodeFlatJsonObject(entries)
    }

    fun decryptWithMlKem768(envelopeJson: String, decapsulationKey: ByteArray): String {
        val fields = parseFlatJsonObject(envelopeJson.trim())
            ?: throw IllegalArgumentException("Malformed backup envelope JSON")
        require(fields["format"] == ENVELOPE_FORMAT) { "Unsupported backup envelope format" }
        require(fields["mode"] == MODE_MLKEM768_DEVICE) { "Backup is not ML-KEM-768 device-encrypted" }

        val kemCtB64 = requireNotNull(fields["kemCiphertext"]) { "Missing ML-KEM-768 ciphertext" }
        val saltB64 = requireNotNull(fields["salt"]) { "Missing salt" }
        val ivB64 = requireNotNull(fields["iv"]) { "Missing iv" }
        val ctB64 = requireNotNull(fields["ciphertext"]) { "Missing ciphertext" }
        val keyFingerprint = fields["keyFingerprint"].orEmpty()
        val expectedSeal = fields["sha3_512_seal"].orEmpty()

        if (expectedSeal.isNotBlank()) {
            val computedSeal = computeEnvelopeSeal("$MODE_MLKEM768_DEVICE|$kemCtB64", saltB64, ivB64, ctB64)
            require(
                MessageDigest.isEqual(
                    expectedSeal.toByteArray(StandardCharsets.UTF_8),
                    computedSeal.toByteArray(StandardCharsets.UTF_8)
                )
            ) {
                "SHA3-512 integrity seal mismatch — backup file may be corrupted or tampered."
            }
        }

        val kemCt = b64Decode(kemCtB64)
        val sharedSecret = MlKem768.decapsulate(decapsulationKey, kemCt)
        val salt = b64Decode(saltB64)
        val iv = b64Decode(ivB64)
        val ciphertext = b64Decode(ctB64)

        val aesKey = deriveKemAes256Key(sharedSecret, salt)
        val aad = "$ENVELOPE_FORMAT|$MODE_MLKEM768_DEVICE|$keyFingerprint".toByteArray(StandardCharsets.UTF_8)
        val plainBytes = aes256GcmDecrypt(ciphertext, aesKey, iv, aad)
        return String(plainBytes, StandardCharsets.UTF_8)
    }

    // =========================================================================
    // Quantum-Resistant PIN Hashing & Constant-Time Verification
    // =========================================================================

    fun hashPin(pin: String): String {
        val salt = ByteArray(PIN_SALT_BYTES).also { secureRandom.nextBytes(it) }
        val derived = pbkdf2HmacSha512(pin.toCharArray(), salt, PBKDF2_ITERATIONS, PIN_HASH_BITS)
        return "pbkdf2_sha512\$$PBKDF2_ITERATIONS\$${b64Encode(salt)}\$${b64Encode(derived)}"
    }

    fun verifyPin(pin: String, encodedHash: String): Boolean {
        return try {
            val parts = encodedHash.split('$')
            if (parts.size != 4 || parts[0] != "pbkdf2_sha512") return false
            val iterations = parts[1].toIntOrNull() ?: return false
            if (iterations < 10_000) return false
            val salt = b64Decode(parts[2])
            val expected = b64Decode(parts[3])
            val candidate = pbkdf2HmacSha512(pin.toCharArray(), salt, iterations, expected.size * 8)
            MessageDigest.isEqual(expected, candidate)
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Produces a 512-bit SHA3-512 digest for tamper-evident audit records (256-bit quantum preimage resistance).
     */
    fun computeAuditSeal(payload: String): String =
        KeccakSha3.toHex(KeccakSha3.sha3_512(payload.toByteArray(StandardCharsets.UTF_8)))

    // =========================================================================
    // Key Derivation & AES-256-GCM Helpers
    // =========================================================================

    private fun derivePassphraseAes256Key(passphrase: String, salt: ByteArray, iterations: Int): ByteArray =
        pbkdf2HmacSha512(passphrase.toCharArray(), salt, iterations, AES_KEY_BITS)

    private fun deriveKemAes256Key(sharedSecret: ByteArray, salt: ByteArray): ByteArray {
        val prefix = DOMAIN_PREFIX.toByteArray(StandardCharsets.UTF_8)
        val input = ByteArray(prefix.size + sharedSecret.size + salt.size)
        System.arraycopy(prefix, 0, input, 0, prefix.size)
        System.arraycopy(sharedSecret, 0, input, prefix.size, sharedSecret.size)
        System.arraycopy(salt, 0, input, prefix.size + sharedSecret.size, salt.size)
        // First 32 bytes of SHA3-512 provide a 256-bit AES key (128-bit post-quantum security)
        return KeccakSha3.sha3_512(input).copyOfRange(0, 32)
    }

    private fun pbkdf2HmacSha512(
        password: CharArray,
        salt: ByteArray,
        iterations: Int,
        keyBits: Int
    ): ByteArray {
        val spec = PBEKeySpec(password, salt, iterations, keyBits)
        return try {
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA512")
            factory.generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun aes256GcmEncrypt(
        plaintext: ByteArray,
        key: ByteArray,
        iv: ByteArray,
        aad: ByteArray
    ): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(aad)
        return cipher.doFinal(plaintext)
    }

    private fun aes256GcmDecrypt(
        ciphertext: ByteArray,
        key: ByteArray,
        iv: ByteArray,
        aad: ByteArray
    ): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(aad)
        return cipher.doFinal(ciphertext)
    }

    private fun computeEnvelopeSeal(modeTag: String, saltB64: String, ivB64: String, ctB64: String): String {
        val canonical = "$ENVELOPE_FORMAT|$modeTag|$saltB64|$ivB64|$ctB64"
        return KeccakSha3.toHex(KeccakSha3.sha3_512(canonical.toByteArray(StandardCharsets.UTF_8)))
    }

    // =========================================================================
    // Zero-Dependency RFC 8259 Flat JSON Codec (Android + Pure-JVM Compatible)
    // =========================================================================

    private fun encodeFlatJsonObject(entries: Map<String, Any>): String {
        val sb = StringBuilder("{\n")
        val iter = entries.entries.iterator()
        while (iter.hasNext()) {
            val (k, v) = iter.next()
            sb.append("  \"").append(escapeJson(k)).append("\": ")
            when (v) {
                is Number, is Boolean -> sb.append(v.toString())
                else -> sb.append("\"").append(escapeJson(v.toString())).append("\"")
            }
            if (iter.hasNext()) sb.append(",")
            sb.append("\n")
        }
        sb.append("}")
        return sb.toString()
    }

    private fun escapeJson(s: String): String =
        s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r")

    private fun parseFlatJsonObject(raw: String): Map<String, String>? {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) return null
        val map = LinkedHashMap<String, String>()
        val pairRegex = Regex("\"([^\"]+)\"\\s*:\\s*(?:\"((?:\\\\.|[^\"\\\\])*)\"|(-?\\d+(?:\\.\\d+)?|true|false|null))")
        for (match in pairRegex.findAll(trimmed)) {
            val key = match.groupValues[1]
            val strVal = match.groups[2]?.value
            val primVal = match.groups[3]?.value
            val value = if (strVal != null) {
                strVal.replace("\\\"", "\"").replace("\\\\", "\\").replace("\\n", "\n").replace("\\r", "\r")
            } else {
                primVal.orEmpty()
            }
            map[key] = value
        }
        return if (map.isEmpty()) null else map
    }

    fun b64Encode(bytes: ByteArray): String =
        Base64.getEncoder().encodeToString(bytes)

    fun b64Decode(text: String): ByteArray =
        Base64.getDecoder().decode(text.trim())
}
