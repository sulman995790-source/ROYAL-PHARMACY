package com.example.security

/**
 * Pure-Kotlin implementation of NIST FIPS 202:
 * - SHA3-256 (rate 136, domain 0x06, 32-byte digest)
 * - SHA3-512 (rate 72, domain 0x06, 64-byte digest)
 * - SHAKE128 (rate 168, domain 0x1F, extendable output)
 * - SHAKE256 (rate 136, domain 0x1F, extendable output)
 *
 * Used by NIST FIPS 203 (ML-KEM-768) and post-quantum backup integrity seals.
 */
object KeccakSha3 {

    private const val RATE_SHA3_256 = 136
    private const val RATE_SHA3_512 = 72
    private const val RATE_SHAKE128 = 168
    private const val RATE_SHAKE256 = 136

    private const val DOMAIN_SHA3 = 0x06
    private const val DOMAIN_SHAKE = 0x1F

    // Exact 24 round constants from NIST FIPS 202 Section 3.2.5
    private val ROUND_CONSTANTS = longArrayOf(
        0x0000000000000001UL.toLong(),
        0x0000000000008082UL.toLong(),
        0x800000000000808aUL.toLong(),
        0x8000000080008000UL.toLong(),
        0x000000000000808bUL.toLong(),
        0x0000000080000001UL.toLong(),
        0x8000000080008081UL.toLong(),
        0x8000000000008009UL.toLong(),
        0x000000000000008aUL.toLong(),
        0x0000000000000088UL.toLong(),
        0x0000000080008009UL.toLong(),
        0x000000008000000aUL.toLong(),
        0x000000008000808bUL.toLong(),
        0x800000000000008bUL.toLong(),
        0x8000000000008089UL.toLong(),
        0x8000000000008003UL.toLong(),
        0x8000000000008002UL.toLong(),
        0x8000000000000080UL.toLong(),
        0x000000000000800aUL.toLong(),
        0x800000008000000aUL.toLong(),
        0x8000000080008081UL.toLong(),
        0x8000000000008080UL.toLong(),
        0x0000000080000001UL.toLong(),
        0x8000000080008008UL.toLong()
    )

    fun sha3_256(input: ByteArray): ByteArray =
        sponge(input, RATE_SHA3_256, DOMAIN_SHA3, 32)

    fun sha3_512(input: ByteArray): ByteArray =
        sponge(input, RATE_SHA3_512, DOMAIN_SHA3, 64)

    fun shake128(input: ByteArray, outputLen: Int): ByteArray =
        sponge(input, RATE_SHAKE128, DOMAIN_SHAKE, outputLen)

    fun shake256(input: ByteArray, outputLen: Int): ByteArray =
        sponge(input, RATE_SHAKE256, DOMAIN_SHAKE, outputLen)

    /**
     * Stateful SHAKE128 extendable-output reader used by ML-KEM SampleNTT.
     */
    class Shake128Xof(input: ByteArray) {
        private val state = LongArray(25)
        private val block = ByteArray(RATE_SHAKE128)
        private var offset = RATE_SHAKE128

        init {
            absorbAndPad(state, input, RATE_SHAKE128, DOMAIN_SHAKE)
        }

        fun nextByte(): Int {
            if (offset >= RATE_SHAKE128) {
                extractBlock(state, block, RATE_SHAKE128)
                keccakF1600(state)
                offset = 0
            }
            return block[offset++].toInt() and 0xFF
        }
    }

    private fun sponge(input: ByteArray, rate: Int, domainByte: Int, outputLen: Int): ByteArray {
        require(outputLen >= 0) { "Output length must be non-negative" }
        val state = LongArray(25)
        absorbAndPad(state, input, rate, domainByte)

        val output = ByteArray(outputLen)
        val block = ByteArray(rate)
        var outOffset = 0
        while (outOffset < outputLen) {
            extractBlock(state, block, rate)
            val toCopy = minOf(rate, outputLen - outOffset)
            System.arraycopy(block, 0, output, outOffset, toCopy)
            outOffset += toCopy
            if (outOffset < outputLen) {
                keccakF1600(state)
            }
        }
        return output
    }

    private fun absorbAndPad(state: LongArray, input: ByteArray, rate: Int, domainByte: Int) {
        var pos = 0
        while (pos + rate <= input.size) {
            xorBlock(state, input, pos, rate)
            keccakF1600(state)
            pos += rate
        }

        val padded = ByteArray(rate)
        val rem = input.size - pos
        if (rem > 0) {
            System.arraycopy(input, pos, padded, 0, rem)
        }
        padded[rem] = (padded[rem].toInt() xor domainByte).toByte()
        padded[rate - 1] = (padded[rate - 1].toInt() xor 0x80).toByte()

        xorBlock(state, padded, 0, rate)
        keccakF1600(state)
    }

    private fun xorBlock(state: LongArray, input: ByteArray, offset: Int, rate: Int) {
        val lanes = rate / 8
        for (i in 0 until lanes) {
            val base = offset + i * 8
            val lane = ((input[base].toLong() and 0xFFL)) or
                ((input[base + 1].toLong() and 0xFFL) shl 8) or
                ((input[base + 2].toLong() and 0xFFL) shl 16) or
                ((input[base + 3].toLong() and 0xFFL) shl 24) or
                ((input[base + 4].toLong() and 0xFFL) shl 32) or
                ((input[base + 5].toLong() and 0xFFL) shl 40) or
                ((input[base + 6].toLong() and 0xFFL) shl 48) or
                ((input[base + 7].toLong() and 0xFFL) shl 56)
            state[i] = state[i] xor lane
        }
    }

    private fun extractBlock(state: LongArray, out: ByteArray, rate: Int) {
        val lanes = rate / 8
        for (i in 0 until lanes) {
            val lane = state[i]
            val base = i * 8
            out[base] = (lane and 0xFFL).toByte()
            out[base + 1] = ((lane ushr 8) and 0xFFL).toByte()
            out[base + 2] = ((lane ushr 16) and 0xFFL).toByte()
            out[base + 3] = ((lane ushr 24) and 0xFFL).toByte()
            out[base + 4] = ((lane ushr 32) and 0xFFL).toByte()
            out[base + 5] = ((lane ushr 40) and 0xFFL).toByte()
            out[base + 6] = ((lane ushr 48) and 0xFFL).toByte()
            out[base + 7] = ((lane ushr 56) and 0xFFL).toByte()
        }
    }

    private fun rotl64(value: Long, shift: Int): Long {
        val s = shift and 63
        if (s == 0) return value
        return (value shl s) or (value ushr (64 - s))
    }

    private fun keccakF1600(a: LongArray) {
        val c = LongArray(5)
        val d = LongArray(5)
        val row = LongArray(5)

        for (round in 0 until 24) {
            // Theta
            for (x in 0 until 5) {
                c[x] = a[x] xor a[x + 5] xor a[x + 10] xor a[x + 15] xor a[x + 20]
            }
            for (x in 0 until 5) {
                d[x] = c[(x + 4) % 5] xor rotl64(c[(x + 1) % 5], 1)
            }
            for (y in 0 until 5) {
                val y5 = y * 5
                for (x in 0 until 5) {
                    a[x + y5] = a[x + y5] xor d[x]
                }
            }

            // Rho and Pi
            var x = 1
            var y = 0
            var current = a[1]
            for (t in 0 until 24) {
                val r = ((t + 1) * (t + 2) / 2) % 64
                val nextX = y
                val nextY = (2 * x + 3 * y) % 5
                val idx = nextX + 5 * nextY
                val temp = a[idx]
                a[idx] = rotl64(current, r)
                current = temp
                x = nextX
                y = nextY
            }

            // Chi
            for (rowY in 0 until 5) {
                val y5 = rowY * 5
                for (colX in 0 until 5) {
                    row[colX] = a[colX + y5]
                }
                for (colX in 0 until 5) {
                    a[colX + y5] = row[colX] xor (row[(colX + 1) % 5].inv() and row[(colX + 2) % 5])
                }
            }

            // Iota
            a[0] = a[0] xor ROUND_CONSTANTS[round]
        }
    }

    fun toHex(bytes: ByteArray): String {
        val hexChars = CharArray(bytes.size * 2)
        val digits = "0123456789abcdef"
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            hexChars[i * 2] = digits[v ushr 4]
            hexChars[i * 2 + 1] = digits[v and 0x0F]
        }
        return String(hexChars)
    }
}
