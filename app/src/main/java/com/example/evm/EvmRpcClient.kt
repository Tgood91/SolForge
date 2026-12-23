package com.example.evm

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigInteger
import java.util.concurrent.TimeUnit

/**
 * Read-only EVM JSON-RPC client for querying live public chain telemetry
 * (block height, EIP-1559 base fee, gas price, priority fee, block gas utilization, tx count).
 */
class EvmRpcClient {
    private val client = OkHttpClient.Builder()
        .connectTimeout(7, TimeUnit.SECONDS)
        .readTimeout(9, TimeUnit.SECONDS)
        .build()

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    suspend fun fetchLiveTelemetry(chain: EvmChainSpec): Result<LiveChainTelemetry> = withContext(Dispatchers.IO) {
        if (chain.category == ChainCategory.LOCAL) {
            return@withContext Result.failure(IllegalArgumentException("Use LocalEvm directly for local sandbox chain."))
        }
        val startMs = System.currentTimeMillis()
        try {
            val batch = JSONArray().apply {
                put(rpcCall(1, "eth_chainId", JSONArray()))
                put(rpcCall(2, "eth_gasPrice", JSONArray()))
                put(rpcCall(3, "eth_maxPriorityFeePerGas", JSONArray()))
                put(rpcCall(4, "eth_getBlockByNumber", JSONArray().put("latest").put(false)))
            }

            val req = Request.Builder()
                .url(chain.rpcUrl)
                .post(batch.toString().toRequestBody(jsonMedia))
                .build()

            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(IllegalStateException("RPC HTTP ${resp.code}"))
                }
                val body = resp.body?.string().orEmpty()
                val latency = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)

                val responses = parseBatchOrFallback(body, chain.rpcUrl)
                val chainIdHex = responses[1]?.optString("result").orEmpty()
                val gasPriceHex = responses[2]?.optString("result").orEmpty()
                val priorityHex = responses[3]?.optString("result").orEmpty()
                val blockObj = responses[4]?.optJSONObject("result")

                val resolvedChainId = parseHexLong(chainIdHex).takeIf { it > 0 } ?: chain.chainId
                val gasPriceWei = parseHexBigInt(gasPriceHex)
                val priorityWei = parseHexBigInt(priorityHex)

                val blockNum = parseHexLong(blockObj?.optString("number").orEmpty())
                val gasUsed = parseHexLong(blockObj?.optString("gasUsed").orEmpty())
                val gasLimit = parseHexLong(blockObj?.optString("gasLimit").orEmpty()).takeIf { it > 0 } ?: chain.blockGasLimit
                val baseFeeWei = blockObj?.optString("baseFeePerGas")?.takeIf { it.startsWith("0x") }?.let { parseHexBigInt(it) }
                val txCount = blockObj?.optJSONArray("transactions")?.length() ?: 0
                val timestampSec = parseHexLong(blockObj?.optString("timestamp").orEmpty())

                Result.success(
                    LiveChainTelemetry(
                        chainId = resolvedChainId,
                        rpcUrl = chain.rpcUrl,
                        blockNumber = blockNum,
                        gasPriceGwei = weiToGwei(gasPriceWei),
                        baseFeeGwei = baseFeeWei?.let { weiToGwei(it) },
                        priorityFeeGwei = if (priorityWei > BigInteger.ZERO) weiToGwei(priorityWei) else null,
                        blockGasUsed = gasUsed,
                        blockGasLimit = gasLimit,
                        txCount = txCount,
                        blockTimestampSec = timestampSec,
                        latencyMs = latency
                    )
                )
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun parseBatchOrFallback(body: String, rpcUrl: String): Map<Int, JSONObject> {
        val map = mutableMapOf<Int, JSONObject>()
        val trimmed = body.trim()
        if (trimmed.startsWith("[")) {
            val arr = JSONArray(trimmed)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                map[obj.optInt("id")] = obj
            }
            return map
        }
        // Some RPCs reject JSON-RPC batching — fall back to single sequential calls
        listOf(
            1 to ("eth_chainId" to JSONArray()),
            2 to ("eth_gasPrice" to JSONArray()),
            4 to ("eth_getBlockByNumber" to JSONArray().put("latest").put(false))
        ).forEach { (id, pair) ->
            val singleReq = Request.Builder()
                .url(rpcUrl)
                .post(rpcCall(id, pair.first, pair.second).toString().toRequestBody(jsonMedia))
                .build()
            runCatching {
                client.newCall(singleReq).execute().use { r ->
                    val str = r.body?.string().orEmpty()
                    if (str.trim().startsWith("{")) {
                        map[id] = JSONObject(str)
                    }
                }
            }
        }
        return map
    }

    private fun rpcCall(id: Int, method: String, params: JSONArray): JSONObject =
        JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", id)
            .put("method", method)
            .put("params", params)

    private fun parseHexLong(hex: String): Long {
        val clean = hex.removePrefix("0x").removePrefix("0X").trim()
        if (clean.isEmpty()) return 0L
        return runCatching { clean.toLong(16) }.getOrDefault(0L)
    }

    private fun parseHexBigInt(hex: String): BigInteger {
        val clean = hex.removePrefix("0x").removePrefix("0X").trim()
        if (clean.isEmpty()) return BigInteger.ZERO
        return runCatching { BigInteger(clean, 16) }.getOrDefault(BigInteger.ZERO)
    }

    private fun weiToGwei(wei: BigInteger): Double {
        return wei.toDouble() / 1_000_000_000.0
    }
}
