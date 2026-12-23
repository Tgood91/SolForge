package com.example.compiler

import java.math.BigInteger

/**
 * Pure-Kotlin implementation of Ethereum Keccak-256 (0x01 padding, not NIST SHA3-256).
 * Used for canonical 4-byte function selectors, event topic0 hashes, mapping storage slots,
 * CREATE address derivation, and deterministic transaction hashes.
 */
object Keccak256 {
    private val RC = longArrayOf(
        0x0000000000000001L, 0x0000000000008082L, -0x7fffffffffff7f76L, -0x7fffffff7fff8000L,
        0x000000000000808bL, 0x0000000080000001L, -0x7fffffff7fff7f7fL, -0x7fffffffffff7ff7L,
        0x000000000000008aL, 0x0000000000000088L, 0x0000000080008009L, 0x000000008000000aL,
        0x000000008000808bL, -0x7fffffffffffff75L, -0x7fffffffffff7f77L, -0x7fffffffffff7ffdL,
        -0x7fffffffffff7ffeL, -0x7fffffffffffff80L, 0x000000000000800aL, -0x7fffffff7ffffff6L,
        -0x7fffffff7fff7f7fL, -0x7fffffffffff7f80L, 0x0000000080000001L, -0x7fffffff7fff7ff8L
    )

    private val ROTATIONS = intArrayOf(
        0, 1, 62, 28, 27,
        36, 44, 6, 55, 20,
        3, 10, 43, 25, 39,
        41, 45, 15, 21, 8,
        18, 2, 61, 56, 14
    )

    private val PI_LANES = intArrayOf(
        0, 10, 20, 5, 15,
        16, 1, 11, 21, 6,
        7, 17, 2, 12, 22,
        23, 8, 18, 3, 13,
        14, 24, 9, 19, 4
    )

    fun hash(input: ByteArray): ByteArray {
        val rateBytes = 136 // (1600 - 512) / 8
        val state = LongArray(25)

        var offset = 0
        while (offset + rateBytes <= input.size) {
            absorbBlock(state, input, offset, rateBytes)
            keccakF1600(state)
            offset += rateBytes
        }

        val finalBlock = ByteArray(rateBytes)
        val remaining = input.size - offset
        if (remaining > 0) {
            System.arraycopy(input, offset, finalBlock, 0, remaining)
        }
        // Ethereum Keccak uses 0x01 domain separator (distinct from NIST SHA-3 0x06)
        finalBlock[remaining] = (finalBlock[remaining].toInt() or 0x01).toByte()
        finalBlock[rateBytes - 1] = (finalBlock[rateBytes - 1].toInt() or 0x80).toByte()

        absorbBlock(state, finalBlock, 0, rateBytes)
        keccakF1600(state)

        val output = ByteArray(32)
        for (i in 0 until 4) {
            val lane = state[i]
            for (b in 0 until 8) {
                output[i * 8 + b] = ((lane ushr (b * 8)) and 0xFFL).toByte()
            }
        }
        return output
    }

    private fun absorbBlock(state: LongArray, block: ByteArray, offset: Int, rateBytes: Int) {
        val lanes = rateBytes / 8
        for (i in 0 until lanes) {
            var lane = 0L
            val base = offset + i * 8
            for (b in 0 until 8) {
                lane = lane or ((block[base + b].toLong() and 0xFFL) shl (b * 8))
            }
            state[i] = state[i] xor lane
        }
    }

    private fun keccakF1600(a: LongArray) {
        val c = LongArray(5)
        val d = LongArray(5)
        val b = LongArray(25)

        for (round in 0 until 24) {
            // Theta
            for (x in 0 until 5) {
                c[x] = a[x] xor a[x + 5] xor a[x + 10] xor a[x + 15] xor a[x + 20]
            }
            for (x in 0 until 5) {
                d[x] = c[(x + 4) % 5] xor java.lang.Long.rotateLeft(c[(x + 1) % 5], 1)
            }
            for (i in 0 until 25) {
                a[i] = a[i] xor d[i % 5]
            }

            // Rho and Pi
            for (i in 0 until 25) {
                b[PI_LANES[i]] = java.lang.Long.rotateLeft(a[i], ROTATIONS[i])
            }

            // Chi
            for (y in 0 until 25 step 5) {
                for (x in 0 until 5) {
                    a[y + x] = b[y + x] xor (b[y + (x + 1) % 5].inv() and b[y + (x + 2) % 5])
                }
            }

            // Iota
            a[0] = a[0] xor RC[round]
        }
    }

    fun toHex(bytes: ByteArray, prefix: Boolean = true): String {
        val sb = StringBuilder(bytes.size * 2 + if (prefix) 2 else 0)
        if (prefix) sb.append("0x")
        for (b in bytes) {
            sb.append(HEX_CHARS[(b.toInt() ushr 4) and 0x0F])
            sb.append(HEX_CHARS[b.toInt() and 0x0F])
        }
        return sb.toString()
    }

    fun fromHex(hex: String): ByteArray {
        val clean = hex.removePrefix("0x").removePrefix("0X").let {
            if (it.length % 2 != 0) "0$it" else it
        }
        if (clean.isEmpty()) return ByteArray(0)
        return ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    fun hashUtf8(text: String): ByteArray = hash(text.toByteArray(Charsets.UTF_8))

    fun hashHex(text: String): String = toHex(hashUtf8(text))

    /** Canonical 4-byte Ethereum function selector, e.g. 0xa9059cbb for transfer(address,uint256) */
    fun functionSelector(signature: String): String {
        val digest = hashUtf8(signature)
        return toHex(digest.copyOfRange(0, 4))
    }

    /** Canonical 32-byte Ethereum event topic0 */
    fun eventTopic0(signature: String): String = hashHex(signature)

    /** ABI-encode a uint256 / int256 / address / bool into a 32-byte big-endian word */
    fun abiEncodeUint256(value: BigInteger): ByteArray {
        val masked = value.and(UINT256_MASK)
        val raw = masked.toByteArray()
        val word = ByteArray(32)
        val copyLen = minOf(raw.size, 32)
        val srcStart = maxOf(0, raw.size - 32)
        System.arraycopy(raw, srcStart, word, 32 - copyLen, copyLen)
        return word
    }

    fun abiEncodeAddress(addressHex: String): ByteArray {
        val clean = addressHex.removePrefix("0x").removePrefix("0X").padStart(40, '0').takeLast(40)
        val addrBytes = fromHex(clean)
        val word = ByteArray(32)
        System.arraycopy(addrBytes, 0, word, 12, minOf(20, addrBytes.size))
        return word
    }

    fun abiEncodeValue(type: String, rawValue: String): ByteArray {
        val trimmed = rawValue.trim()
        return when {
            type == "address" -> abiEncodeAddress(trimmed)
            type == "bool" -> abiEncodeUint256(if (trimmed.equals("true", true) || trimmed == "1") BigInteger.ONE else BigInteger.ZERO)
            type.startsWith("uint") || type.startsWith("int") -> {
                val bi = parseNumeric(trimmed)
                abiEncodeUint256(bi)
            }
            type.startsWith("bytes") && type != "bytes" -> {
                val bytes = if (trimmed.startsWith("0x")) fromHex(trimmed) else trimmed.toByteArray()
                val word = ByteArray(32)
                System.arraycopy(bytes, 0, word, 0, minOf(32, bytes.size))
                word
            }
            else -> {
                // Dynamic string/bytes simplified 32-byte padded head for blueprint encoding
                val bytes = trimmed.toByteArray(Charsets.UTF_8)
                val paddedLen = ((bytes.size + 31) / 32) * 32
                val out = ByteArray(32 + maxOf(32, paddedLen))
                System.arraycopy(abiEncodeUint256(BigInteger.valueOf(bytes.size.toLong())), 0, out, 0, 32)
                System.arraycopy(bytes, 0, out, 32, bytes.size)
                out
            }
        }
    }

    /** Compute mapping storage slot: keccak256(abi.encode(key, baseSlot)) */
    fun mappingSlot(keyWord32: ByteArray, baseSlot: BigInteger): BigInteger {
        val buf = ByteArray(64)
        System.arraycopy(keyWord32, 0, buf, 0, minOf(32, keyWord32.size))
        val slotWord = abiEncodeUint256(baseSlot)
        System.arraycopy(slotWord, 0, buf, 32, 32)
        return BigInteger(1, hash(buf))
    }

    /** Derive deterministic Ethereum CREATE contract address from deployer + nonce */
    fun deriveCreateAddress(deployerHex: String, nonce: Long): String {
        val payload = "${deployerHex.lowercase()}:$nonce".toByteArray(Charsets.UTF_8)
        val digest = hash(payload)
        return toHex(digest.copyOfRange(12, 32))
    }

    fun parseNumeric(raw: String): BigInteger {
        val cleaned = raw.trim().replace("_", "")
        return try {
            when {
                cleaned.startsWith("0x") || cleaned.startsWith("0X") -> BigInteger(cleaned.substring(2), 16)
                cleaned.isEmpty() -> BigInteger.ZERO
                else -> BigInteger(cleaned)
            }
        } catch (_: Exception) {
            BigInteger.ZERO
        }
    }

    private val UINT256_MASK = BigInteger.ONE.shiftLeft(256).subtract(BigInteger.ONE)
    private val HEX_CHARS = "0123456789abcdef".toCharArray()
}
