package com.example

import com.example.security.KeccakSha3
import com.example.security.MlKem768
import com.example.security.QuantumCryptoEngine
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets

/**
 * Pure-JVM cryptographic verification suite for Royal Pharmacy's Post-Quantum Security Layer:
 * - Official NIST FIPS 202 test vectors (SHA3-256, SHA3-512, SHAKE128, SHAKE256)
 * - Official NIST FIPS 203 ML-KEM-768 sizes, round-trip, and Fujisaki-Okamoto implicit rejection
 * - Interoperable PBKDF2-HMAC-SHA512 + AES-256-GCM + SHA3-512 backup envelope encryption & tamper rejection
 * - Hybrid ML-KEM-768 + AES-256-GCM device backup vault round-trip & key isolation
 * - PBKDF2-HMAC-SHA512 PIN hashing & constant-time verification
 */
class QuantumCryptoUnitTest {

    @Test
    fun nistFips202_sha3AndShake_officialTestVectors() {
        val empty = ByteArray(0)
        val abc = "abc".toByteArray(StandardCharsets.UTF_8)

        // Official NIST FIPS 202 SHA3-256 vectors
        assertEquals(
            "a7ffc6f8bf1ed76651c14756a061d662f580ff4de43b49fa82d80a4b80f8434a",
            KeccakSha3.toHex(KeccakSha3.sha3_256(empty))
        )
        assertEquals(
            "3a985da74fe225b2045c172d6bd390bd855f086e3e9d525b46bfe24511431532",
            KeccakSha3.toHex(KeccakSha3.sha3_256(abc))
        )

        // Official NIST FIPS 202 SHA3-512 vectors
        assertEquals(
            "a69f73cca23a9ac5c8b567dc185a756e97c982164fe25859e0d1dcc1475c80a615b2123af1f5f94c11e3e9402c3ac558f500199d95b6d3e301758586281dcd26",
            KeccakSha3.toHex(KeccakSha3.sha3_512(empty))
        )
        assertEquals(
            "b751850b1a57168a5693cd924b6b096e08f621827444f70d884f5d0240d2712e10e116e9192af3c91a7ec57647e3934057340b4cf408d5a56592f8274eec53f0",
            KeccakSha3.toHex(KeccakSha3.sha3_512(abc))
        )

        // Official NIST FIPS 202 SHAKE128("", 32) and SHAKE256("", 32)
        assertEquals(
            "7f9c2ba4e88f827d616045507605853ed73b8093f6efbc88eb1a6eacfa66ef26",
            KeccakSha3.toHex(KeccakSha3.shake128(empty, 32))
        )
        assertEquals(
            "46b9dd2b0ba88d13233b3feb743eeb243fcd52ea62b81b82b50c27646ed5762f",
            KeccakSha3.toHex(KeccakSha3.shake256(empty, 32))
        )
    }

    @Test
    fun nistFips203_mlKem768_keygenEncapsDecapsAndImplicitRejection() {
        // Verify 5 randomized ML-KEM-768 keypairs & encapsulations
        repeat(5) {
            val kp = MlKem768.keyGen()
            assertEquals(MlKem768.EK_SIZE, kp.encapsulationKey.size)
            assertEquals(MlKem768.DK_SIZE, kp.decapsulationKey.size)
            assertTrue(MlKem768.validateEncapsulationKey(kp.encapsulationKey))

            val encap = MlKem768.encapsulate(kp.encapsulationKey)
            assertEquals(MlKem768.CT_SIZE, encap.ciphertext.size)
            assertEquals(MlKem768.SHARED_SECRET_SIZE, encap.sharedSecret.size)

            val decap = MlKem768.decapsulate(kp.decapsulationKey, encap.ciphertext)
            assertArrayEquals("Decapsulated shared secret must match encapsulated secret", encap.sharedSecret, decap)

            // Fujisaki-Okamoto implicit rejection on 1-bit ciphertext tamper
            val tampered = encap.ciphertext.copyOf()
            tampered[17] = (tampered[17].toInt() xor 0x04).toByte()
            val rejected = MlKem768.decapsulate(kp.decapsulationKey, tampered)
            assertFalse("Tampered ciphertext must trigger FO implicit rejection", MlKem768.constantTimeEquals(encap.sharedSecret, rejected))
        }

        // Built-in self-test must pass
        assertTrue(MlKem768.runSelfTest())

        // Invalid encapsulation key with coefficient >= q (0xFFFF => 4095 >= 3329) must be rejected
        val invalidEk = ByteArray(MlKem768.EK_SIZE) { 0xFF.toByte() }
        assertFalse(MlKem768.validateEncapsulationKey(invalidEk))
    }

    @Test
    fun quantumBackupEnvelope_passphraseRoundTripAndTamperDetection() {
        val samplePayload = """{"app":"ROYAL PHARMACY ERP","medicines":[{"name":"Dolo 650","stockPacks":42}]}"""
        val passphrase = "RoyalPharmacy#2026!PQC"

        val sealed = QuantumCryptoEngine.encryptWithPassphrase(samplePayload, passphrase, "2026-12-03T12:00:00Z")
        assertTrue(QuantumCryptoEngine.isEncryptedEnvelope(sealed))
        assertFalse("Ciphertext must not leak plaintext medicine names", sealed.contains("Dolo 650"))

        val info = QuantumCryptoEngine.inspectEnvelope(sealed)
        assertEquals(QuantumCryptoEngine.MODE_PASSPHRASE, info?.mode)

        // Correct passphrase decrypts identically
        val restored = QuantumCryptoEngine.decryptWithPassphrase(sealed, passphrase)
        assertEquals(samplePayload, restored)

        // Wrong passphrase must fail cleanly
        val wrongPassFailed = runCatching {
            QuantumCryptoEngine.decryptWithPassphrase(sealed, "WrongPassphrase999")
        }.isFailure
        assertTrue("Wrong passphrase must fail decryption", wrongPassFailed)

        // Tampered envelope must fail SHA3-512 integrity seal check
        val tampered = sealed.replace("\"AES-256-GCM\"", "\"AES-256-GCM\"").let {
            val idx = it.indexOf("\"ciphertext\": \"") + 15
            val flipped = if (it[idx] == 'A') 'B' else 'A'
            it.substring(0, idx) + flipped + it.substring(idx + 1)
        }
        val tamperFailed = runCatching {
            QuantumCryptoEngine.decryptWithPassphrase(tampered, passphrase)
        }.isFailure
        assertTrue("Tampered ciphertext must be rejected by SHA3-512 seal / GCM tag", tamperFailed)
    }

    @Test
    fun quantumBackupEnvelope_mlKem768HybridRoundTripAndKeyIsolation() {
        val kp1 = MlKem768.keyGen()
        val kp2 = MlKem768.keyGen()
        val samplePayload = """{"app":"ROYAL PHARMACY ERP","patients":[{"name":"Aarav Sharma"}]}"""

        val sealed = QuantumCryptoEngine.encryptWithMlKem768(
            plaintext = samplePayload,
            encapsulationKey = kp1.encapsulationKey,
            keyFingerprint = kp1.keyFingerprint(),
            createdAtIso = "2026-12-03T12:00:00Z"
        )
        assertTrue(QuantumCryptoEngine.isEncryptedEnvelope(sealed))
        assertFalse(sealed.contains("Aarav Sharma"))

        // Correct device decapsulation key decrypts identically
        val restored = QuantumCryptoEngine.decryptWithMlKem768(sealed, kp1.decapsulationKey)
        assertEquals(samplePayload, restored)

        // Different device decapsulation key must fail (FO implicit rejection -> wrong AES-256-GCM key)
        val wrongKeyFailed = runCatching {
            QuantumCryptoEngine.decryptWithMlKem768(sealed, kp2.decapsulationKey)
        }.isFailure
        assertTrue("Wrong ML-KEM-768 decapsulation key must fail decryption", wrongKeyFailed)
    }

    @Test
    fun quantumPinKdf_pbkdf2Sha512SaltedHashAndVerification() {
        val hash1 = QuantumCryptoEngine.hashPin("4829")
        val hash2 = QuantumCryptoEngine.hashPin("4829")

        assertTrue(hash1.startsWith("pbkdf2_sha512$210000$"))
        assertNotEquals("Each PIN hash must use a unique random salt", hash1, hash2)
        assertFalse("Hash must never contain raw PIN", hash1.contains("4829"))

        assertTrue(QuantumCryptoEngine.verifyPin("4829", hash1))
        assertTrue(QuantumCryptoEngine.verifyPin("4829", hash2))
        assertFalse(QuantumCryptoEngine.verifyPin("1234", hash1))
        assertFalse(QuantumCryptoEngine.verifyPin("", hash1))
    }
}
