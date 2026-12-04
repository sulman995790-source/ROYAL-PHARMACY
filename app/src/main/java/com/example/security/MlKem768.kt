package com.example.security

import java.security.SecureRandom

/**
 * Pure-Kotlin implementation of NIST FIPS 203 ML-KEM-768 (Module-Lattice-Based Key Encapsulation Mechanism).
 *
 * Security Level: NIST Post-Quantum Category 3 (equivalent to AES-192 against classical/quantum attacks).
 * Parameter set: n = 256, q = 3329, k = 3, eta1 = 2, eta2 = 2, du = 10, dv = 4.
 * Artifact sizes:
 *  - Encapsulation key (ek): 1,184 bytes
 *  - Decapsulation key (dk): 2,400 bytes
 *  - Ciphertext (ct):        1,088 bytes
 *  - Shared secret (K):         32 bytes
 */
object MlKem768 {

    const val N = 256
    const val Q = 3329
    const val K = 3
    const val ETA1 = 2
    const val ETA2 = 2
    const val DU = 10
    const val DV = 4

    const val EK_SIZE = 384 * K + 32         // 1184 bytes
    const val DK_PKE_SIZE = 384 * K          // 1152 bytes
    const val DK_SIZE = 768 * K + 96         // 2400 bytes
    const val CT_SIZE = 32 * (DU * K + DV)   // 1088 bytes
    const val SHARED_SECRET_SIZE = 32

    private const val ZETA = 17
    private const val INV_N_HALF = 3303 // 128^-1 mod 3329

    private val secureRandom = SecureRandom()

    // Precomputed zetas: 17^{BitRev7(i)} mod 3329 for NTT / InvNTT
    private val ZETAS = IntArray(128) { i ->
        modPow(ZETA, bitRev7(i), Q)
    }

    // Precomputed gammas: 17^{2 * BitRev7(i) + 1} mod 3329 for BaseCaseMultiply
    private val GAMMAS = IntArray(128) { i ->
        modPow(ZETA, 2 * bitRev7(i) + 1, Q)
    }

    data class KeyPair(
        val encapsulationKey: ByteArray,
        val decapsulationKey: ByteArray
    ) {
        fun keyFingerprint(): String {
            val digest = KeccakSha3.sha3_256(encapsulationKey)
            return KeccakSha3.toHex(digest).take(24).uppercase().chunked(4).joinToString("-")
        }
    }

    data class EncapsulationResult(
        val ciphertext: ByteArray,
        val sharedSecret: ByteArray
    )

    /**
     * NIST FIPS 203 Algorithm 19 (ML-KEM.KeyGen).
     */
    fun keyGen(): KeyPair {
        val d = ByteArray(32).also { secureRandom.nextBytes(it) }
        val z = ByteArray(32).also { secureRandom.nextBytes(it) }
        return keyGenInternal(d, z)
    }

    /**
     * NIST FIPS 203 Algorithm 16 (ML-KEM.KeyGen_internal) — deterministic for KAT / unit testing.
     */
    fun keyGenInternal(d: ByteArray, z: ByteArray): KeyPair {
        require(d.size == 32 && z.size == 32) { "ML-KEM seeds d and z must each be 32 bytes" }
        val (ekPke, dkPke) = kPkeKeyGen(d)
        val hEk = KeccakSha3.sha3_256(ekPke)
        val dk = ByteArray(DK_SIZE)
        System.arraycopy(dkPke, 0, dk, 0, DK_PKE_SIZE)
        System.arraycopy(ekPke, 0, dk, DK_PKE_SIZE, EK_SIZE)
        System.arraycopy(hEk, 0, dk, DK_PKE_SIZE + EK_SIZE, 32)
        System.arraycopy(z, 0, dk, DK_PKE_SIZE + EK_SIZE + 32, 32)
        return KeyPair(encapsulationKey = ekPke, decapsulationKey = dk)
    }

    /**
     * NIST FIPS 203 Algorithm 20 (ML-KEM.Encaps).
     */
    fun encapsulate(encapsulationKey: ByteArray): EncapsulationResult {
        val m = ByteArray(32).also { secureRandom.nextBytes(it) }
        return encapsulateInternal(encapsulationKey, m)
    }

    /**
     * NIST FIPS 203 Algorithm 17 (ML-KEM.Encaps_internal).
     */
    fun encapsulateInternal(encapsulationKey: ByteArray, m: ByteArray): EncapsulationResult {
        require(validateEncapsulationKey(encapsulationKey)) {
            "Invalid ML-KEM-768 encapsulation key"
        }
        require(m.size == 32) { "Randomness m must be 32 bytes" }

        val hEk = KeccakSha3.sha3_256(encapsulationKey)
        val kr = KeccakSha3.sha3_512(concat(m, hEk))
        val sharedSecret = kr.copyOfRange(0, 32)
        val r = kr.copyOfRange(32, 64)
        val ciphertext = kPkeEncrypt(encapsulationKey, m, r)
        return EncapsulationResult(ciphertext = ciphertext, sharedSecret = sharedSecret)
    }

    /**
     * NIST FIPS 203 Algorithm 21 & 18 (ML-KEM.Decaps with Fujisaki-Okamoto implicit rejection).
     */
    fun decapsulate(decapsulationKey: ByteArray, ciphertext: ByteArray): ByteArray {
        require(decapsulationKey.size == DK_SIZE) { "Invalid ML-KEM-768 decapsulation key size" }
        require(ciphertext.size == CT_SIZE) { "Invalid ML-KEM-768 ciphertext size" }

        val dkPke = decapsulationKey.copyOfRange(0, DK_PKE_SIZE)
        val ekPke = decapsulationKey.copyOfRange(DK_PKE_SIZE, DK_PKE_SIZE + EK_SIZE)
        val h = decapsulationKey.copyOfRange(DK_PKE_SIZE + EK_SIZE, DK_PKE_SIZE + EK_SIZE + 32)
        val z = decapsulationKey.copyOfRange(DK_PKE_SIZE + EK_SIZE + 32, DK_SIZE)

        val mPrime = kPkeDecrypt(dkPke, ciphertext)
        val krPrime = KeccakSha3.sha3_512(concat(mPrime, h))
        val kPrime = krPrime.copyOfRange(0, 32)
        val rPrime = krPrime.copyOfRange(32, 64)

        val kBar = KeccakSha3.shake256(concat(z, ciphertext), 32)
        val cPrime = kPkeEncrypt(ekPke, mPrime, rPrime)

        // Constant-time equality check & selection (prevents CCA timing leakage)
        val equalMask = constantTimeEqualsMask(ciphertext, cPrime)
        val result = ByteArray(32)
        for (i in 0 until 32) {
            result[i] = ((kPrime[i].toInt() and equalMask) or (kBar[i].toInt() and equalMask.inv())).toByte()
        }
        return result
    }

    /**
     * FIPS 203 Section 7.2 encapsulation key modulus check:
     * Length must be 1184 bytes and every 12-bit coefficient must be strictly less than q (3329).
     */
    fun validateEncapsulationKey(ek: ByteArray): Boolean {
        if (ek.size != EK_SIZE) return false
        val tBytes = ek.copyOfRange(0, DK_PKE_SIZE)
        for (polyIdx in 0 until K) {
            val offset = polyIdx * 384
            val decoded = byteDecode(tBytes, offset, 12, reduceModQ = false)
            for (coeff in decoded) {
                if (coeff >= Q) return false
            }
        }
        return true
    }

    /**
     * Runs a live end-to-end ML-KEM-768 self-test:
     * 1. KeyGen produces exact NIST FIPS 203 sizes (1184B ek, 2400B dk).
     * 2. Encapsulate -> Decapsulate recovers identical 256-bit shared secret.
     * 3. 1-bit ciphertext tampering triggers implicit rejection (different secret).
     */
    fun runSelfTest(): Boolean {
        return try {
            val kp = keyGen()
            if (kp.encapsulationKey.size != EK_SIZE || kp.decapsulationKey.size != DK_SIZE) {
                return false
            }
            val encap = encapsulate(kp.encapsulationKey)
            if (encap.ciphertext.size != CT_SIZE || encap.sharedSecret.size != SHARED_SECRET_SIZE) {
                return false
            }
            val decap = decapsulate(kp.decapsulationKey, encap.ciphertext)
            if (!constantTimeEquals(encap.sharedSecret, decap)) return false

            // Tamper 1 bit in ciphertext and verify FO implicit rejection
            val tamperedCt = encap.ciphertext.copyOf()
            tamperedCt[0] = (tamperedCt[0].toInt() xor 0x01).toByte()
            val rejected = decapsulate(kp.decapsulationKey, tamperedCt)
            !constantTimeEquals(encap.sharedSecret, rejected)
        } catch (_: Exception) {
            false
        }
    }

    // =========================================================================
    // K-PKE Internal Primitives (FIPS 203 Algorithms 13, 14, 15)
    // =========================================================================

    private fun kPkeKeyGen(d: ByteArray): Pair<ByteArray, ByteArray> {
        val gOut = KeccakSha3.sha3_512(concat(d, byteArrayOf(K.toByte())))
        val rho = gOut.copyOfRange(0, 32)
        val sigma = gOut.copyOfRange(32, 64)

        val aHat = Array(K) { i ->
            Array(K) { j ->
                sampleNtt(rho, j.toByte(), i.toByte())
            }
        }

        var nonce = 0
        val sHat = Array(K) {
            val poly = samplePolyCbd2(prfEta2(sigma, (nonce++).toByte()))
            ntt(poly)
            poly
        }
        val eHat = Array(K) {
            val poly = samplePolyCbd2(prfEta2(sigma, (nonce++).toByte()))
            ntt(poly)
            poly
        }

        val tHat = Array(K) { i ->
            var acc = IntArray(N)
            for (j in 0 until K) {
                acc = polyAdd(acc, multiplyNtts(aHat[i][j], sHat[j]))
            }
            polyAdd(acc, eHat[i])
        }

        val ekPke = ByteArray(EK_SIZE)
        for (i in 0 until K) {
            val encoded = byteEncode(tHat[i], 12)
            System.arraycopy(encoded, 0, ekPke, i * 384, 384)
        }
        System.arraycopy(rho, 0, ekPke, DK_PKE_SIZE, 32)

        val dkPke = ByteArray(DK_PKE_SIZE)
        for (i in 0 until K) {
            val encoded = byteEncode(sHat[i], 12)
            System.arraycopy(encoded, 0, dkPke, i * 384, 384)
        }

        return ekPke to dkPke
    }

    private fun kPkeEncrypt(ekPke: ByteArray, m: ByteArray, r: ByteArray): ByteArray {
        val tHat = Array(K) { i ->
            byteDecode(ekPke, i * 384, 12, reduceModQ = true)
        }
        val rho = ekPke.copyOfRange(DK_PKE_SIZE, EK_SIZE)

        // Transposed A^T: entry (i, j) uses SampleNTT(rho || i || j)
        val aTHat = Array(K) { i ->
            Array(K) { j ->
                sampleNtt(rho, i.toByte(), j.toByte())
            }
        }

        var nonce = 0
        val yHat = Array(K) {
            val poly = samplePolyCbd2(prfEta2(r, (nonce++).toByte()))
            ntt(poly)
            poly
        }
        val e1 = Array(K) {
            samplePolyCbd2(prfEta2(r, (nonce++).toByte()))
        }
        val e2 = samplePolyCbd2(prfEta2(r, (nonce++).toByte()))

        val u = Array(K) { i ->
            var acc = IntArray(N)
            for (j in 0 until K) {
                acc = polyAdd(acc, multiplyNtts(aTHat[i][j], yHat[j]))
            }
            invNtt(acc)
            polyAdd(acc, e1[i])
        }

        val muBits = byteDecode(m, 0, 1, reduceModQ = false)
        val mu = IntArray(N) { idx -> decompress(muBits[idx], 1) }

        var vAcc = IntArray(N)
        for (i in 0 until K) {
            vAcc = polyAdd(vAcc, multiplyNtts(tHat[i], yHat[i]))
        }
        invNtt(vAcc)
        val v = polyAdd(polyAdd(vAcc, e2), mu)

        val ct = ByteArray(CT_SIZE)
        val c1PolyBytes = 32 * DU // 320 bytes
        for (i in 0 until K) {
            val compressedU = IntArray(N) { idx -> compress(u[i][idx], DU) }
            val encodedU = byteEncode(compressedU, DU)
            System.arraycopy(encodedU, 0, ct, i * c1PolyBytes, c1PolyBytes)
        }
        val compressedV = IntArray(N) { idx -> compress(v[idx], DV) }
        val encodedV = byteEncode(compressedV, DV)
        System.arraycopy(encodedV, 0, ct, K * c1PolyBytes, encodedV.size)
        return ct
    }

    private fun kPkeDecrypt(dkPke: ByteArray, ct: ByteArray): ByteArray {
        val c1PolyBytes = 32 * DU // 320 bytes
        val uHat = Array(K) { i ->
            val decoded = byteDecode(ct, i * c1PolyBytes, DU, reduceModQ = false)
            val poly = IntArray(N) { idx -> decompress(decoded[idx], DU) }
            ntt(poly)
            poly
        }
        val vDecoded = byteDecode(ct, K * c1PolyBytes, DV, reduceModQ = false)
        val v = IntArray(N) { idx -> decompress(vDecoded[idx], DV) }

        val sHat = Array(K) { i ->
            byteDecode(dkPke, i * 384, 12, reduceModQ = true)
        }

        var dot = IntArray(N)
        for (i in 0 until K) {
            dot = polyAdd(dot, multiplyNtts(sHat[i], uHat[i]))
        }
        invNtt(dot)

        val w = polySub(v, dot)
        val mBits = IntArray(N) { idx -> compress(w[idx], 1) }
        return byteEncode(mBits, 1)
    }

    // =========================================================================
    // NTT, Sampling, Compression & Serialization (FIPS 203 Algorithms 5-12)
    // =========================================================================

    private fun ntt(f: IntArray) {
        var i = 1
        var len = 128
        while (len >= 2) {
            var start = 0
            while (start < N) {
                val zeta = ZETAS[i++]
                for (j in start until start + len) {
                    val t = (zeta * f[j + len]) % Q
                    f[j + len] = modQ(f[j] - t)
                    f[j] = modQ(f[j] + t)
                }
                start += 2 * len
            }
            len = len ushr 1
        }
    }

    private fun invNtt(f: IntArray) {
        var i = 127
        var len = 2
        while (len <= 128) {
            var start = 0
            while (start < N) {
                val zeta = ZETAS[i--]
                for (j in start until start + len) {
                    val t = f[j]
                    f[j] = modQ(t + f[j + len])
                    f[j + len] = modQ(zeta * (f[j + len] - t))
                }
                start += 2 * len
            }
            len = len shl 1
        }
        for (j in 0 until N) {
            f[j] = (f[j] * INV_N_HALF) % Q
        }
    }

    private fun multiplyNtts(f: IntArray, g: IntArray): IntArray {
        val h = IntArray(N)
        for (i in 0 until 128) {
            val a0 = f[2 * i]
            val a1 = f[2 * i + 1]
            val b0 = g[2 * i]
            val b1 = g[2 * i + 1]
            val gamma = GAMMAS[i]
            val c0 = (a0 * b0 + ((a1 * b1) % Q) * gamma) % Q
            val c1 = (a0 * b1 + a1 * b0) % Q
            h[2 * i] = modQ(c0)
            h[2 * i + 1] = modQ(c1)
        }
        return h
    }

    private fun polyAdd(a: IntArray, b: IntArray): IntArray =
        IntArray(N) { i -> modQ(a[i] + b[i]) }

    private fun polySub(a: IntArray, b: IntArray): IntArray =
        IntArray(N) { i -> modQ(a[i] - b[i]) }

    private fun sampleNtt(rho: ByteArray, b1: Byte, b2: Byte): IntArray {
        val xof = KeccakSha3.Shake128Xof(concat(rho, byteArrayOf(b1, b2)))
        val poly = IntArray(N)
        var j = 0
        while (j < N) {
            val c0 = xof.nextByte()
            val c1 = xof.nextByte()
            val c2 = xof.nextByte()
            val d1 = c0 or ((c1 and 0x0F) shl 8)
            val d2 = (c1 ushr 4) or (c2 shl 4)
            if (d1 < Q) {
                poly[j++] = d1
            }
            if (d2 < Q && j < N) {
                poly[j++] = d2
            }
        }
        return poly
    }

    private fun prfEta2(seed: ByteArray, nonce: Byte): ByteArray =
        KeccakSha3.shake256(concat(seed, byteArrayOf(nonce)), 64 * ETA1)

    private fun samplePolyCbd2(bytes: ByteArray): IntArray {
        val f = IntArray(N)
        for (i in 0 until N) {
            val bitPos = i * 4
            val byteIdx = bitPos ushr 3
            val shift = bitPos and 7
            val nibble = (bytes[byteIdx].toInt() ushr shift) and 0x0F
            val x = (nibble and 1) + ((nibble ushr 1) and 1)
            val y = ((nibble ushr 2) and 1) + ((nibble ushr 3) and 1)
            f[i] = modQ(x - y)
        }
        return f
    }

    private fun compress(x: Int, d: Int): Int {
        val numerator = (x.toLong() shl (d + 1)) + Q.toLong()
        return ((numerator / (2L * Q.toLong())).toInt()) and ((1 shl d) - 1)
    }

    private fun decompress(y: Int, d: Int): Int {
        val numerator = y.toLong() * Q.toLong() + (1L shl (d - 1))
        return (numerator ushr d).toInt()
    }

    private fun byteEncode(f: IntArray, d: Int): ByteArray {
        val out = ByteArray(32 * d)
        var bitPos = 0
        for (i in 0 until N) {
            var a = f[i]
            for (j in 0 until d) {
                if ((a and 1) != 0) {
                    val byteIdx = bitPos ushr 3
                    val bitIdx = bitPos and 7
                    out[byteIdx] = (out[byteIdx].toInt() or (1 shl bitIdx)).toByte()
                }
                a = a ushr 1
                bitPos++
            }
        }
        return out
    }

    private fun byteDecode(bytes: ByteArray, offset: Int, d: Int, reduceModQ: Boolean): IntArray {
        val f = IntArray(N)
        var bitPos = 0
        for (i in 0 until N) {
            var value = 0
            for (j in 0 until d) {
                val byteIdx = offset + (bitPos ushr 3)
                val bitIdx = bitPos and 7
                val bit = (bytes[byteIdx].toInt() ushr bitIdx) and 1
                value = value or (bit shl j)
                bitPos++
            }
            f[i] = if (reduceModQ && d == 12) value % Q else value
        }
        return f
    }

    // =========================================================================
    // Math & Constant-Time Utilities
    // =========================================================================

    private fun modQ(x: Int): Int {
        val r = x % Q
        return if (r < 0) r + Q else r
    }

    private fun bitRev7(x: Int): Int {
        var res = 0
        var v = x
        for (i in 0 until 7) {
            res = (res shl 1) or (v and 1)
            v = v ushr 1
        }
        return res
    }

    private fun modPow(base: Int, exp: Int, mod: Int): Int {
        var result = 1
        var b = base % mod
        var e = exp
        while (e > 0) {
            if ((e and 1) != 0) result = (result * b) % mod
            b = (b * b) % mod
            e = e ushr 1
        }
        return result
    }

    private fun concat(a: ByteArray, b: ByteArray): ByteArray {
        val out = ByteArray(a.size + b.size)
        System.arraycopy(a, 0, out, 0, a.size)
        System.arraycopy(b, 0, out, a.size, b.size)
        return out
    }

    private fun constantTimeEqualsMask(a: ByteArray, b: ByteArray): Int {
        if (a.size != b.size) return 0
        var diff = 0
        for (i in a.indices) {
            diff = diff or ((a[i].toInt() xor b[i].toInt()) and 0xFF)
        }
        // Returns -1 (0xFFFFFFFF) if diff == 0, else 0
        return ((diff - 1) shr 31)
    }

    fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean =
        constantTimeEqualsMask(a, b) != 0
}
