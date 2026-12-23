package com.example.evm

import com.example.compiler.CompiledContractArtifact
import com.example.compiler.Keccak256

enum class ChainCategory(val label: String) {
    LOCAL("Local"),
    BASE("Base"),
    L1("Layer 1"),
    L2("Layer 2"),
    TESTNET("Testnet")
}

data class EvmChainSpec(
    val chainId: Long,
    val name: String,
    val shortName: String,
    val category: ChainCategory,
    val nativeSymbol: String,
    val decimals: Int = 18,
    val rpcUrl: String,
    val explorerUrl: String,
    val evmTarget: String,
    val blockTimeSec: Double,
    val blockGasLimit: Long,
    val eip1559Supported: Boolean,
    val eip4844Blobs: Boolean,
    val isTestnet: Boolean,
    val stackType: String,
    val supportedOpcodes: List<String>
)

data class LiveChainTelemetry(
    val chainId: Long,
    val rpcUrl: String,
    val blockNumber: Long,
    val gasPriceGwei: Double,
    val baseFeeGwei: Double?,
    val priorityFeeGwei: Double?,
    val blockGasUsed: Long,
    val blockGasLimit: Long,
    val txCount: Int,
    val blockTimestampSec: Long,
    val latencyMs: Long,
    val fetchedAtMs: Long = System.currentTimeMillis()
) {
    val utilizationPercent: Float
        get() = if (blockGasLimit > 0) (blockGasUsed.toFloat() / blockGasLimit.toFloat()).coerceIn(0f, 1f) else 0f
}

object EvmChainRegistry {
    private val cancunOpcodes = listOf("PUSH0", "TLOAD", "TSTORE", "MCOPY", "BLOBHASH", "BLOBBASEFEE")
    private val shanghaiOpcodes = listOf("PUSH0", "PREVRANDAO", "WARM_COINBASE")
    private val parisOpcodes = listOf("PREVRANDAO", "BASEFEE", "CHAINID")

    val allChains: List<EvmChainSpec> = listOf(
        // Local Devnets
        EvmChainSpec(
            chainId = 31337,
            name = "SolForge Local EVM",
            shortName = "local-evm",
            category = ChainCategory.LOCAL,
            nativeSymbol = "ETH",
            rpcUrl = "http://127.0.0.1:8545",
            explorerUrl = "local://sandbox",
            evmTarget = "cancun",
            blockTimeSec = 0.0,
            blockGasLimit = 30_000_000L,
            eip1559Supported = true,
            eip4844Blobs = true,
            isTestnet = true,
            stackType = "In-Memory Devnet",
            supportedOpcodes = cancunOpcodes
        ),
        // Base Networks (Featured)
        EvmChainSpec(
            chainId = 84532,
            name = "Base Sepolia",
            shortName = "base-sepolia",
            category = ChainCategory.BASE,
            nativeSymbol = "ETH",
            rpcUrl = "https://sepolia.base.org",
            explorerUrl = "https://sepolia.basescan.org",
            evmTarget = "cancun",
            blockTimeSec = 2.0,
            blockGasLimit = 60_000_000L,
            eip1559Supported = true,
            eip4844Blobs = true,
            isTestnet = true,
            stackType = "OP Stack Rollup",
            supportedOpcodes = cancunOpcodes
        ),
        EvmChainSpec(
            chainId = 8453,
            name = "Base Mainnet",
            shortName = "base",
            category = ChainCategory.BASE,
            nativeSymbol = "ETH",
            rpcUrl = "https://mainnet.base.org",
            explorerUrl = "https://basescan.org",
            evmTarget = "cancun",
            blockTimeSec = 2.0,
            blockGasLimit = 120_000_000L,
            eip1559Supported = true,
            eip4844Blobs = true,
            isTestnet = false,
            stackType = "OP Stack Rollup",
            supportedOpcodes = cancunOpcodes
        ),
        // Ethereum L1 & Testnets
        EvmChainSpec(
            chainId = 1,
            name = "Ethereum Mainnet",
            shortName = "eth",
            category = ChainCategory.L1,
            nativeSymbol = "ETH",
            rpcUrl = "https://ethereum-rpc.publicnode.com",
            explorerUrl = "https://etherscan.io",
            evmTarget = "cancun",
            blockTimeSec = 12.0,
            blockGasLimit = 36_000_000L,
            eip1559Supported = true,
            eip4844Blobs = true,
            isTestnet = false,
            stackType = "Ethereum L1",
            supportedOpcodes = cancunOpcodes
        ),
        EvmChainSpec(
            chainId = 11155111,
            name = "Ethereum Sepolia",
            shortName = "sepolia",
            category = ChainCategory.TESTNET,
            nativeSymbol = "ETH",
            rpcUrl = "https://ethereum-sepolia-rpc.publicnode.com",
            explorerUrl = "https://sepolia.etherscan.io",
            evmTarget = "cancun",
            blockTimeSec = 12.0,
            blockGasLimit = 30_000_000L,
            eip1559Supported = true,
            eip4844Blobs = true,
            isTestnet = true,
            stackType = "Ethereum L1 Testnet",
            supportedOpcodes = cancunOpcodes
        ),
        EvmChainSpec(
            chainId = 17000,
            name = "Ethereum Holesky",
            shortName = "holesky",
            category = ChainCategory.TESTNET,
            nativeSymbol = "ETH",
            rpcUrl = "https://ethereum-holesky-rpc.publicnode.com",
            explorerUrl = "https://holesky.etherscan.io",
            evmTarget = "cancun",
            blockTimeSec = 12.0,
            blockGasLimit = 30_000_000L,
            eip1559Supported = true,
            eip4844Blobs = true,
            isTestnet = true,
            stackType = "Ethereum L1 Testnet",
            supportedOpcodes = cancunOpcodes
        ),
        // Major L2 Rollups
        EvmChainSpec(
            chainId = 10,
            name = "OP Mainnet",
            shortName = "oeth",
            category = ChainCategory.L2,
            nativeSymbol = "ETH",
            rpcUrl = "https://mainnet.optimism.io",
            explorerUrl = "https://optimistic.etherscan.io",
            evmTarget = "cancun",
            blockTimeSec = 2.0,
            blockGasLimit = 60_000_000L,
            eip1559Supported = true,
            eip4844Blobs = true,
            isTestnet = false,
            stackType = "OP Stack Rollup",
            supportedOpcodes = cancunOpcodes
        ),
        EvmChainSpec(
            chainId = 11155420,
            name = "OP Sepolia",
            shortName = "opsep",
            category = ChainCategory.TESTNET,
            nativeSymbol = "ETH",
            rpcUrl = "https://sepolia.optimism.io",
            explorerUrl = "https://sepolia-optimism.etherscan.io",
            evmTarget = "cancun",
            blockTimeSec = 2.0,
            blockGasLimit = 30_000_000L,
            eip1559Supported = true,
            eip4844Blobs = true,
            isTestnet = true,
            stackType = "OP Stack Testnet",
            supportedOpcodes = cancunOpcodes
        ),
        EvmChainSpec(
            chainId = 42161,
            name = "Arbitrum One",
            shortName = "arb1",
            category = ChainCategory.L2,
            nativeSymbol = "ETH",
            rpcUrl = "https://arb1.arbitrum.io/rpc",
            explorerUrl = "https://arbiscan.io",
            evmTarget = "cancun",
            blockTimeSec = 0.25,
            blockGasLimit = 32_000_000L,
            eip1559Supported = true,
            eip4844Blobs = true,
            isTestnet = false,
            stackType = "Arbitrum Nitro",
            supportedOpcodes = cancunOpcodes
        ),
        EvmChainSpec(
            chainId = 421614,
            name = "Arbitrum Sepolia",
            shortName = "arb-sep",
            category = ChainCategory.TESTNET,
            nativeSymbol = "ETH",
            rpcUrl = "https://sepolia-rollup.arbitrum.io/rpc",
            explorerUrl = "https://sepolia.arbiscan.io",
            evmTarget = "cancun",
            blockTimeSec = 0.25,
            blockGasLimit = 32_000_000L,
            eip1559Supported = true,
            eip4844Blobs = true,
            isTestnet = true,
            stackType = "Arbitrum Nitro Testnet",
            supportedOpcodes = cancunOpcodes
        ),
        EvmChainSpec(
            chainId = 42170,
            name = "Arbitrum Nova",
            shortName = "arb-nova",
            category = ChainCategory.L2,
            nativeSymbol = "ETH",
            rpcUrl = "https://nova.arbitrum.io/rpc",
            explorerUrl = "https://nova.arbiscan.io",
            evmTarget = "shanghai",
            blockTimeSec = 0.25,
            blockGasLimit = 32_000_000L,
            eip1559Supported = true,
            eip4844Blobs = false,
            isTestnet = false,
            stackType = "AnyTrust Rollup",
            supportedOpcodes = shanghaiOpcodes
        ),
        EvmChainSpec(
            chainId = 324,
            name = "ZKsync Era",
            shortName = "zksync",
            category = ChainCategory.L2,
            nativeSymbol = "ETH",
            rpcUrl = "https://mainnet.era.zksync.io",
            explorerUrl = "https://explorer.zksync.io",
            evmTarget = "shanghai",
            blockTimeSec = 1.0,
            blockGasLimit = 80_000_000L,
            eip1559Supported = true,
            eip4844Blobs = true,
            isTestnet = false,
            stackType = "ZK Rollup (EraVM)",
            supportedOpcodes = shanghaiOpcodes
        ),
        EvmChainSpec(
            chainId = 300,
            name = "ZKsync Sepolia",
            shortName = "zksync-sep",
            category = ChainCategory.TESTNET,
            nativeSymbol = "ETH",
            rpcUrl = "https://sepolia.era.zksync.dev",
            explorerUrl = "https://sepolia.explorer.zksync.io",
            evmTarget = "shanghai",
            blockTimeSec = 1.0,
            blockGasLimit = 80_000_000L,
            eip1559Supported = true,
            eip4844Blobs = true,
            isTestnet = true,
            stackType = "ZK Rollup Testnet",
            supportedOpcodes = shanghaiOpcodes
        ),
        EvmChainSpec(
            chainId = 534352,
            name = "Scroll",
            shortName = "scr",
            category = ChainCategory.L2,
            nativeSymbol = "ETH",
            rpcUrl = "https://rpc.scroll.io",
            explorerUrl = "https://scrollscan.com",
            evmTarget = "cancun",
            blockTimeSec = 3.0,
            blockGasLimit = 10_000_000L,
            eip1559Supported = true,
            eip4844Blobs = true,
            isTestnet = false,
            stackType = "zkEVM Rollup",
            supportedOpcodes = cancunOpcodes
        ),
        EvmChainSpec(
            chainId = 534351,
            name = "Scroll Sepolia",
            shortName = "scr-sep",
            category = ChainCategory.TESTNET,
            nativeSymbol = "ETH",
            rpcUrl = "https://sepolia-rpc.scroll.io",
            explorerUrl = "https://sepolia.scrollscan.com",
            evmTarget = "cancun",
            blockTimeSec = 3.0,
            blockGasLimit = 10_000_000L,
            eip1559Supported = true,
            eip4844Blobs = true,
            isTestnet = true,
            stackType = "zkEVM Testnet",
            supportedOpcodes = cancunOpcodes
        ),
        EvmChainSpec(
            chainId = 59144,
            name = "Linea",
            shortName = "linea",
            category = ChainCategory.L2,
            nativeSymbol = "ETH",
            rpcUrl = "https://rpc.linea.build",
            explorerUrl = "https://lineascan.build",
            evmTarget = "paris",
            blockTimeSec = 2.0,
            blockGasLimit = 30_000_000L,
            eip1559Supported = true,
            eip4844Blobs = true,
            isTestnet = false,
            stackType = "zkEVM Rollup",
            supportedOpcodes = parisOpcodes
        ),
        EvmChainSpec(
            chainId = 59141,
            name = "Linea Sepolia",
            shortName = "linea-sep",
            category = ChainCategory.TESTNET,
            nativeSymbol = "ETH",
            rpcUrl = "https://rpc.sepolia.linea.build",
            explorerUrl = "https://sepolia.lineascan.build",
            evmTarget = "paris",
            blockTimeSec = 2.0,
            blockGasLimit = 30_000_000L,
            eip1559Supported = true,
            eip4844Blobs = true,
            isTestnet = true,
            stackType = "zkEVM Testnet",
            supportedOpcodes = parisOpcodes
        ),
        EvmChainSpec(
            chainId = 81457,
            name = "Blast",
            shortName = "blast",
            category = ChainCategory.L2,
            nativeSymbol = "ETH",
            rpcUrl = "https://rpc.blast.io",
            explorerUrl = "https://blastscan.io",
            evmTarget = "shanghai",
            blockTimeSec = 2.0,
            blockGasLimit = 30_000_000L,
            eip1559Supported = true,
            eip4844Blobs = true,
            isTestnet = false,
            stackType = "OP Stack Rollup",
            supportedOpcodes = shanghaiOpcodes
        ),
        EvmChainSpec(
            chainId = 34443,
            name = "Mode",
            shortName = "mode",
            category = ChainCategory.L2,
            nativeSymbol = "ETH",
            rpcUrl = "https://mainnet.mode.network",
            explorerUrl = "https://modescan.io",
            evmTarget = "cancun",
            blockTimeSec = 2.0,
            blockGasLimit = 30_000_000L,
            eip1559Supported = true,
            eip4844Blobs = true,
            isTestnet = false,
            stackType = "OP Stack Rollup",
            supportedOpcodes = cancunOpcodes
        ),
        EvmChainSpec(
            chainId = 7777777,
            name = "Zora",
            shortName = "zora",
            category = ChainCategory.L2,
            nativeSymbol = "ETH",
            rpcUrl = "https://rpc.zora.energy",
            explorerUrl = "https://explorer.zora.energy",
            evmTarget = "cancun",
            blockTimeSec = 2.0,
            blockGasLimit = 30_000_000L,
            eip1559Supported = true,
            eip4844Blobs = true,
            isTestnet = false,
            stackType = "OP Stack Rollup",
            supportedOpcodes = cancunOpcodes
        ),
        EvmChainSpec(
            chainId = 5000,
            name = "Mantle",
            shortName = "mnt",
            category = ChainCategory.L2,
            nativeSymbol = "MNT",
            rpcUrl = "https://rpc.mantle.xyz",
            explorerUrl = "https://mantlescan.xyz",
            evmTarget = "shanghai",
            blockTimeSec = 2.0,
            blockGasLimit = 250_000_000L,
            eip1559Supported = true,
            eip4844Blobs = false,
            isTestnet = false,
            stackType = "Modular L2",
            supportedOpcodes = shanghaiOpcodes
        ),
        EvmChainSpec(
            chainId = 167000,
            name = "Taiko Alethia",
            shortName = "taiko",
            category = ChainCategory.L2,
            nativeSymbol = "ETH",
            rpcUrl = "https://rpc.mainnet.taiko.xyz",
            explorerUrl = "https://taikoscan.io",
            evmTarget = "cancun",
            blockTimeSec = 12.0,
            blockGasLimit = 240_000_000L,
            eip1559Supported = true,
            eip4844Blobs = true,
            isTestnet = false,
            stackType = "Based Rollup",
            supportedOpcodes = cancunOpcodes
        ),
        EvmChainSpec(
            chainId = 130,
            name = "Unichain",
            shortName = "unichain",
            category = ChainCategory.L2,
            nativeSymbol = "ETH",
            rpcUrl = "https://mainnet.unichain.org",
            explorerUrl = "https://uniscan.xyz",
            evmTarget = "cancun",
            blockTimeSec = 1.0,
            blockGasLimit = 30_000_000L,
            eip1559Supported = true,
            eip4844Blobs = true,
            isTestnet = false,
            stackType = "OP Stack Rollup",
            supportedOpcodes = cancunOpcodes
        ),
        EvmChainSpec(
            chainId = 480,
            name = "World Chain",
            shortName = "wc",
            category = ChainCategory.L2,
            nativeSymbol = "ETH",
            rpcUrl = "https://worldchain-mainnet.g.alchemy.com/public",
            explorerUrl = "https://worldscan.org",
            evmTarget = "cancun",
            blockTimeSec = 2.0,
            blockGasLimit = 30_000_000L,
            eip1559Supported = true,
            eip4844Blobs = true,
            isTestnet = false,
            stackType = "OP Stack Rollup",
            supportedOpcodes = cancunOpcodes
        ),
        EvmChainSpec(
            chainId = 57073,
            name = "Ink",
            shortName = "ink",
            category = ChainCategory.L2,
            nativeSymbol = "ETH",
            rpcUrl = "https://rpc-gel.inkonchain.com",
            explorerUrl = "https://explorer.inkonchain.com",
            evmTarget = "cancun",
            blockTimeSec = 1.0,
            blockGasLimit = 30_000_000L,
            eip1559Supported = true,
            eip4844Blobs = true,
            isTestnet = false,
            stackType = "OP Stack Rollup",
            supportedOpcodes = cancunOpcodes
        ),
        EvmChainSpec(
            chainId = 1868,
            name = "Soneium",
            shortName = "soneium",
            category = ChainCategory.L2,
            nativeSymbol = "ETH",
            rpcUrl = "https://rpc.soneium.org",
            explorerUrl = "https://soneium.blockscout.com",
            evmTarget = "cancun",
            blockTimeSec = 2.0,
            blockGasLimit = 30_000_000L,
            eip1559Supported = true,
            eip4844Blobs = true,
            isTestnet = false,
            stackType = "OP Stack Rollup",
            supportedOpcodes = cancunOpcodes
        ),
        // Major EVM L1s & Sidechains
        EvmChainSpec(
            chainId = 137,
            name = "Polygon PoS",
            shortName = "matic",
            category = ChainCategory.L1,
            nativeSymbol = "POL",
            rpcUrl = "https://polygon-bor-rpc.publicnode.com",
            explorerUrl = "https://polygonscan.com",
            evmTarget = "cancun",
            blockTimeSec = 2.0,
            blockGasLimit = 30_000_000L,
            eip1559Supported = true,
            eip4844Blobs = false,
            isTestnet = false,
            stackType = "Bor EVM Sidechain",
            supportedOpcodes = cancunOpcodes
        ),
        EvmChainSpec(
            chainId = 80002,
            name = "Polygon Amoy",
            shortName = "amoy",
            category = ChainCategory.TESTNET,
            nativeSymbol = "POL",
            rpcUrl = "https://rpc-amoy.polygon.technology",
            explorerUrl = "https://amoy.polygonscan.com",
            evmTarget = "cancun",
            blockTimeSec = 2.0,
            blockGasLimit = 30_000_000L,
            eip1559Supported = true,
            eip4844Blobs = false,
            isTestnet = true,
            stackType = "Polygon Testnet",
            supportedOpcodes = cancunOpcodes
        ),
        EvmChainSpec(
            chainId = 56,
            name = "BNB Smart Chain",
            shortName = "bnb",
            category = ChainCategory.L1,
            nativeSymbol = "BNB",
            rpcUrl = "https://bsc-rpc.publicnode.com",
            explorerUrl = "https://bscscan.com",
            evmTarget = "cancun",
            blockTimeSec = 3.0,
            blockGasLimit = 140_000_000L,
            eip1559Supported = false,
            eip4844Blobs = false,
            isTestnet = false,
            stackType = "PoSA EVM L1",
            supportedOpcodes = cancunOpcodes
        ),
        EvmChainSpec(
            chainId = 43114,
            name = "Avalanche C-Chain",
            shortName = "avax",
            category = ChainCategory.L1,
            nativeSymbol = "AVAX",
            rpcUrl = "https://api.avax.network/ext/bc/C/rpc",
            explorerUrl = "https://snowtrace.io",
            evmTarget = "cancun",
            blockTimeSec = 2.0,
            blockGasLimit = 15_000_000L,
            eip1559Supported = true,
            eip4844Blobs = false,
            isTestnet = false,
            stackType = "Avalanche Snowman EVM",
            supportedOpcodes = cancunOpcodes
        ),
        EvmChainSpec(
            chainId = 100,
            name = "Gnosis Chain",
            shortName = "gno",
            category = ChainCategory.L1,
            nativeSymbol = "xDAI",
            rpcUrl = "https://rpc.gnosischain.com",
            explorerUrl = "https://gnosisscan.io",
            evmTarget = "cancun",
            blockTimeSec = 5.0,
            blockGasLimit = 17_000_000L,
            eip1559Supported = true,
            eip4844Blobs = true,
            isTestnet = false,
            stackType = "Ethereum Compatible L1",
            supportedOpcodes = cancunOpcodes
        ),
        EvmChainSpec(
            chainId = 146,
            name = "Sonic",
            shortName = "sonic",
            category = ChainCategory.L1,
            nativeSymbol = "S",
            rpcUrl = "https://rpc.soniclabs.com",
            explorerUrl = "https://sonicscan.org",
            evmTarget = "cancun",
            blockTimeSec = 0.7,
            blockGasLimit = 50_000_000L,
            eip1559Supported = true,
            eip4844Blobs = false,
            isTestnet = false,
            stackType = "Sonic EVM L1",
            supportedOpcodes = cancunOpcodes
        ),
        EvmChainSpec(
            chainId = 42220,
            name = "Celo",
            shortName = "celo",
            category = ChainCategory.L2,
            nativeSymbol = "CELO",
            rpcUrl = "https://forno.celo.org",
            explorerUrl = "https://celoscan.io",
            evmTarget = "cancun",
            blockTimeSec = 1.0,
            blockGasLimit = 30_000_000L,
            eip1559Supported = true,
            eip4844Blobs = true,
            isTestnet = false,
            stackType = "OP Stack L2",
            supportedOpcodes = cancunOpcodes
        ),
        EvmChainSpec(
            chainId = 1284,
            name = "Moonbeam",
            shortName = "glmr",
            category = ChainCategory.L1,
            nativeSymbol = "GLMR",
            rpcUrl = "https://rpc.api.moonbeam.network",
            explorerUrl = "https://moonscan.io",
            evmTarget = "shanghai",
            blockTimeSec = 6.0,
            blockGasLimit = 15_000_000L,
            eip1559Supported = true,
            eip4844Blobs = false,
            isTestnet = false,
            stackType = "Frontier EVM Parachain",
            supportedOpcodes = shanghaiOpcodes
        ),
        EvmChainSpec(
            chainId = 80094,
            name = "Berachain",
            shortName = "bera",
            category = ChainCategory.L1,
            nativeSymbol = "BERA",
            rpcUrl = "https://rpc.berachain.com",
            explorerUrl = "https://berascan.com",
            evmTarget = "cancun",
            blockTimeSec = 2.0,
            blockGasLimit = 30_000_000L,
            eip1559Supported = true,
            eip4844Blobs = false,
            isTestnet = false,
            stackType = "BeaconKit EVM L1",
            supportedOpcodes = cancunOpcodes
        )
    )

    val localSandbox: EvmChainSpec = allChains.first { it.chainId == 31337L }
    val baseSepolia: EvmChainSpec = allChains.first { it.chainId == 84532L }
    val baseMainnet: EvmChainSpec = allChains.first { it.chainId == 8453L }

    fun findByChainId(chainId: Long): EvmChainSpec =
        allChains.firstOrNull { it.chainId == chainId } ?: localSandbox

    fun encodeConstructorCalldata(
        artifact: CompiledContractArtifact,
        constructorArgs: List<String>
    ): String {
        val ctorParams = artifact.ast.constructor?.params.orEmpty()
        if (ctorParams.isEmpty()) return artifact.creationBytecodeHex
        val sb = StringBuilder(artifact.creationBytecodeHex)
        ctorParams.forEachIndexed { idx, param ->
            val rawVal = constructorArgs.getOrNull(idx).orEmpty()
            val encoded = Keccak256.abiEncodeValue(param.typeName, rawVal)
            sb.append(Keccak256.toHex(encoded, prefix = false))
        }
        return sb.toString()
    }

    fun generateFoundryDeployScript(
        artifact: CompiledContractArtifact,
        chain: EvmChainSpec,
        constructorArgs: List<String>
    ): String {
        val argsFlag = if (constructorArgs.any { it.isNotBlank() }) {
            " \\\n  --constructor-args ${constructorArgs.joinToString(" ") { "\"$it\"" }}"
        } else ""
        val usesSolady = artifact.resolvedImports.any { it.startsWith("solady/") }
        val usesOz = artifact.resolvedImports.any { it.startsWith("@openzeppelin/") }
        val depSetup = buildString {
            if (usesSolady) appendLine("forge install vectorized/solady --no-commit")
            if (usesOz) appendLine("forge install OpenZeppelin/openzeppelin-contracts --no-commit")
            if (usesSolady || usesOz) appendLine()
        }
        return """
            |# SolForge Deployment Script — ${artifact.contractName} -> ${chain.name} (Chain ID ${chain.chainId})
            |# Generated from local compilation (${artifact.runtimeSizeBytes} B runtime, est. ${artifact.estimatedDeployGas} gas)
            |$depSetup
            |forge create src/${artifact.contractName}.sol:${artifact.contractName} \
            |  --rpc-url ${chain.rpcUrl} \
            |  --chain-id ${chain.chainId} \
            |  --evm-version ${chain.evmTarget} \
            |  --interactive$argsFlag \
            |  --verify
            |
            |# Explorer: ${chain.explorerUrl}
            |# Encoded Creation Payload: ${encodeConstructorCalldata(artifact, constructorArgs).take(66)}...
        """.trimMargin()
    }
}
