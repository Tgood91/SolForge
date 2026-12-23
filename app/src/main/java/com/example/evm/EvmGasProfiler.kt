package com.example.evm

import com.example.compiler.*
import java.math.BigInteger

enum class GasSeverity { HIGH, MEDIUM, LOW }

data class GasBreakdown(
    val baseAndCalldataGas: Long,
    val storageGas: Long,
    val computeAndDispatchGas: Long,
    val eventsAndCallsGas: Long,
    val refundGas: Long = 0L
) {
    val totalGas: Long
        get() = baseAndCalldataGas + storageGas + computeAndDispatchGas + eventsAndCallsGas
}

data class FunctionGasProfile(
    val name: String,
    val signature: String,
    val selector: String,
    val mutability: String,
    val isStateGetter: Boolean,
    val minGas: Long,
    val avgGas: Long,
    val maxGas: Long,
    val breakdown: GasBreakdown,
    val coldStorageReads: Int,
    val warmStorageReads: Int,
    val storageWrites: Int,
    val eventEmissions: Int,
    val hasLoops: Boolean,
    val actualBenchmarkGas: Long? = null,
    val opcodeHighlights: List<Pair<String, Long>> = emptyList()
) {
    val efficiencyRating: String
        get() = when {
            mutability == "pure" || avgGas < 28_000L -> "Optimal"
            avgGas < 55_000L -> "Lean"
            avgGas < 110_000L -> "Moderate"
            else -> "Heavy"
        }
}

data class GasOptimizationTip(
    val title: String,
    val detail: String,
    val estimatedGasSaved: String,
    val severity: GasSeverity
)

data class ContractGasReport(
    val contractName: String,
    val evmVersion: String,
    val optimizerEnabled: Boolean,
    val deployBaseAndCreateGas: Long,
    val deployCalldataGas: Long,
    val deployCodeDepositGas: Long,
    val deployStorageInitGas: Long,
    val totalDeployGas: Long,
    val runtimeSizeBytes: Int,
    val functionProfiles: List<FunctionGasProfile>,
    val tips: List<GasOptimizationTip>
)

/**
 * EVM Yellow Paper / EIP-2929 / EIP-1153 / EIP-2028 Gas Profiler & Estimator.
 * Performs static AST + storage slot + opcode cost modeling per function call,
 * computes Min/Avg/Max execution envelopes, detects real gas optimization opportunities,
 * and supports live LocalEvm benchmark verification.
 */
object EvmGasProfiler {

    // Canonical EVM Gas Schedule constants (Cancun / Shanghai / EIP-2929 / EIP-2028)
    private const val GAS_TX_BASE = 21_000L
    private const val GAS_CREATE = 32_000L
    private const val GAS_CODE_DEPOSIT_PER_BYTE = 200L
    private const val GAS_CALLDATA_ZERO = 4L
    private const val GAS_CALLDATA_NONZERO = 16L
    private const val GAS_SLOAD_COLD = 2_100L
    private const val GAS_SLOAD_WARM = 100L
    private const val GAS_SSTORE_SET = 20_000L
    private const val GAS_SSTORE_UPDATE_COLD = 5_000L
    private const val GAS_SSTORE_UPDATE_WARM = 2_900L
    private const val GAS_TLOAD_TSTORE = 100L
    private const val GAS_KECCAK_BASE = 30L
    private const val GAS_KECCAK_WORD = 6L
    private const val GAS_LOG_BASE = 375L
    private const val GAS_LOG_TOPIC = 375L
    private const val GAS_LOG_DATA_BYTE = 8L
    private const val GAS_CALL_VALUE = 9_000L
    private const val GAS_DISPATCH_HOP = 22L
    private const val GAS_NONPAYABLE_CHECK = 24L
    private const val GAS_REFUND_CLEAR = 4_800L

    fun profile(
        artifact: CompiledContractArtifact,
        settings: CompilerSettings,
        runLiveBenchmark: Boolean = false
    ): ContractGasReport {
        val contract = artifact.ast
        val creationBytes = Keccak256.fromHex(artifact.creationBytecodeHex)
        val nonZeroBytes = creationBytes.count { it != 0.toByte() }
        val zeroBytes = creationBytes.size - nonZeroBytes

        val deployBaseAndCreate = GAS_TX_BASE + GAS_CREATE
        val deployCalldata = nonZeroBytes * GAS_CALLDATA_NONZERO + zeroBytes * GAS_CALLDATA_ZERO
        val deployCodeDeposit = artifact.runtimeSizeBytes * GAS_CODE_DEPOSIT_PER_BYTE

        val ctorWrites = countConstructorStorageWrites(contract)
        val deployStorageInit = ctorWrites * GAS_SSTORE_SET
        val totalDeployGas = deployBaseAndCreate + deployCalldata + deployCodeDeposit + deployStorageInit

        val stateVarMap = contract.stateVars.associateBy { it.name }
        val slotMap = artifact.storageLayout.associateBy { it.name }
        val modifierMap = contract.modifiers.associateBy { it.name }
        val eventMap = contract.events.associateBy { it.name }
        val usesTransientGuard = artifact.resolvedImports.any { it.contains("Transient", ignoreCase = true) }

        val benchmarkGasByFn = if (runLiveBenchmark) {
            runBenchmarkInSandbox(artifact)
        } else {
            emptyMap()
        }

        val profiles = mutableListOf<FunctionGasProfile>()
        var dispatchIndex = 0

        // 1. Public State Variable Getters
        for (sv in contract.stateVars.filter { it.visibility == "public" }) {
            val isMapping = sv.typeName.startsWith("mapping(")
            val isNestedMapping = sv.typeName.indexOf("mapping(", startIndex = 8) >= 0
            val selector = artifact.functionSelectors.entries.firstOrNull { it.key.startsWith("${sv.name}(") }?.value
                ?: Keccak256.functionSelector("${sv.name}()")
            val sig = artifact.functionSelectors.entries.firstOrNull { it.key.startsWith("${sv.name}(") }?.key
                ?: "${sv.name}()"

            val dispatchGas = 60L + dispatchIndex * GAS_DISPATCH_HOP
            val calldataGas = if (isNestedMapping) 64 * 10L else if (isMapping) 32 * 10L else 68L
            val hashGas = if (isNestedMapping) 2 * (GAS_KECCAK_BASE + 2 * GAS_KECCAK_WORD) else if (isMapping) (GAS_KECCAK_BASE + 2 * GAS_KECCAK_WORD) else 0L
            val storageGas = GAS_SLOAD_COLD
            val computeGas = dispatchGas + hashGas + 48L

            val breakdown = GasBreakdown(
                baseAndCalldataGas = calldataGas,
                storageGas = storageGas,
                computeAndDispatchGas = computeGas,
                eventsAndCallsGas = 0L
            )
            profiles += FunctionGasProfile(
                name = sv.name,
                signature = sig,
                selector = selector,
                mutability = "view",
                isStateGetter = true,
                minGas = breakdown.totalGas,
                avgGas = breakdown.totalGas,
                maxGas = breakdown.totalGas,
                breakdown = breakdown,
                coldStorageReads = 1,
                warmStorageReads = 0,
                storageWrites = 0,
                eventEmissions = 0,
                hasLoops = false,
                actualBenchmarkGas = benchmarkGasByFn[sv.name],
                opcodeHighlights = buildList {
                    add("SLOAD (cold slot ${slotMap[sv.name]?.slot ?: 0})" to GAS_SLOAD_COLD)
                    if (hashGas > 0) add("KECCAK256 (mapping key)" to hashGas)
                    add("CALLDATA + Dispatcher" to (calldataGas + dispatchGas))
                }
            )
            dispatchIndex++
        }

        // 2. Public / External Contract Functions
        val externalFns = contract.functions.filter {
            (it.visibility == "public" || it.visibility == "external") && !it.isReceive && !it.isFallback
        }
        for (fn in externalFns) {
            val sig = fn.canonicalSignature()
            val selector = artifact.functionSelectors[sig] ?: Keccak256.functionSelector(sig)
            val isViewOrPure = fn.mutability == "view" || fn.mutability == "pure"
            val txBase = if (isViewOrPure) 0L else GAS_TX_BASE
            val calldataBytesGas = 4L * GAS_CALLDATA_NONZERO + fn.params.sumOf { estimateParamCalldataGas(it.typeName) }
            val dispatchGas = 65L + dispatchIndex * GAS_DISPATCH_HOP +
                if (fn.mutability != "payable") GAS_NONPAYABLE_CHECK else 0L

            val acc = FunctionGasAccumulator(
                stateVars = stateVarMap,
                slotMap = slotMap,
                eventMap = eventMap,
                usesTransientGuard = usesTransientGuard,
                evmVersion = settings.evmVersion
            )

            // Analyze modifiers first (in execution order)
            for (modCall in fn.modifiers) {
                val modDecl = modifierMap[modCall.name]
                if (modDecl != null) {
                    acc.analyzeStatements(modDecl.body)
                } else if (modCall.name == "nonReentrant") {
                    if (usesTransientGuard && settings.evmVersion == "cancun") {
                        acc.storageGas += GAS_TLOAD_TSTORE * 2
                        acc.addHighlight("TLOAD + TSTORE (EIP-1153)", GAS_TLOAD_TSTORE * 2)
                    } else {
                        acc.storageGas += GAS_SLOAD_COLD + GAS_SSTORE_UPDATE_WARM
                    }
                }
            }

            // Analyze function body
            acc.analyzeStatements(fn.body)

            // Return ABI encoding overhead
            val returnOverhead = fn.returns.size * 42L

            val baseAndCalldata = txBase + calldataBytesGas
            val computeAndDispatch = dispatchGas + acc.computeGas + returnOverhead
            val breakdown = GasBreakdown(
                baseAndCalldataGas = baseAndCalldata,
                storageGas = acc.storageGas,
                computeAndDispatchGas = computeAndDispatch,
                eventsAndCallsGas = acc.eventsAndCallsGas,
                refundGas = acc.refundGas
            )

            val avgTotal = breakdown.totalGas
            // Best-case (warm slots / short-circuit branch) vs Worst-case (cold new SSTORE / loop)
            val minTotal = (avgTotal - acc.branchVarianceDown - (acc.coldReads * 500L)).coerceAtLeast(if (isViewOrPure) 420L else GAS_TX_BASE + 400L)
            val maxTotal = avgTotal + acc.branchVarianceUp + (if (acc.storageWrites > 0) 15_000L else 0L)

            profiles += FunctionGasProfile(
                name = fn.name,
                signature = sig,
                selector = selector,
                mutability = fn.mutability,
                isStateGetter = false,
                minGas = minTotal,
                avgGas = avgTotal,
                maxGas = maxTotal,
                breakdown = breakdown,
                coldStorageReads = acc.coldReads,
                warmStorageReads = acc.warmReads,
                storageWrites = acc.storageWrites,
                eventEmissions = acc.eventCount,
                hasLoops = acc.hasLoops,
                actualBenchmarkGas = benchmarkGasByFn[fn.name],
                opcodeHighlights = acc.highlights.entries
                    .sortedByDescending { it.value }
                    .take(5)
                    .map { it.key to it.value }
            )
            dispatchIndex++
        }

        val tips = analyzeOptimizationTips(artifact, settings, profiles)

        return ContractGasReport(
            contractName = contract.name,
            evmVersion = settings.evmVersion,
            optimizerEnabled = settings.optimizerEnabled,
            deployBaseAndCreateGas = deployBaseAndCreate,
            deployCalldataGas = deployCalldata,
            deployCodeDepositGas = deployCodeDeposit,
            deployStorageInitGas = deployStorageInit,
            totalDeployGas = totalDeployGas,
            runtimeSizeBytes = artifact.runtimeSizeBytes,
            functionProfiles = profiles.sortedByDescending { it.avgGas },
            tips = tips
        )
    }

    fun estimateFeeNative(gasUnits: Long, gasPriceGwei: Double): Double {
        return (gasUnits.toDouble() * gasPriceGwei) / 1_000_000_000.0
    }

    private fun countConstructorStorageWrites(contract: ContractDecl): Int {
        var writes = contract.stateVars.count { it.initializer != null && !it.isConstant && !it.isImmutable }
        contract.constructor?.body?.forEach { stmt ->
            if (stmt is Stmt.AssignStmt || stmt is Stmt.AugAssignStmt || stmt is Stmt.ExprStmt) {
                writes++
            }
        }
        return writes.coerceAtLeast(1)
    }

    private fun estimateParamCalldataGas(typeName: String): Long {
        val t = typeName.trim()
        return when {
            t == "bool" -> 31 * GAS_CALLDATA_ZERO + GAS_CALLDATA_NONZERO
            t.startsWith("address") -> 12 * GAS_CALLDATA_ZERO + 20 * GAS_CALLDATA_NONZERO
            t == "string" || t == "bytes" -> 64 * GAS_CALLDATA_NONZERO
            else -> 24 * GAS_CALLDATA_ZERO + 8 * GAS_CALLDATA_NONZERO
        }
    }

    private fun runBenchmarkInSandbox(artifact: CompiledContractArtifact): Map<String, Long> {
        val results = mutableMapOf<String, Long>()
        val evm = LocalEvm()
        val ctorArgs = artifact.ast.constructor?.params?.mapIndexed { idx, p ->
            when {
                p.typeName.startsWith("address") -> LocalEvm.DEFAULT_DEV_ACCOUNTS.getOrNull(idx + 1)?.second ?: LocalEvm.DEFAULT_DEV_ACCOUNTS[1].second
                p.typeName == "bool" -> "false"
                else -> "10"
            }
        }.orEmpty()

        val (deployed, deployRes) = evm.deploy(artifact, constructorArgs = ctorArgs)
        if (!deployRes.success || deployed == null) return results

        val baseSnap = evm.snapshot()
        for (item in artifact.abiItems.filter { it.type == "function" }) {
            evm.revertToSnapshot(baseSnap)
            val sampleArgs = item.inputs.mapIndexed { idx, p ->
                when {
                    p.typeName.startsWith("address") -> LocalEvm.DEFAULT_DEV_ACCOUNTS.getOrNull(idx + 1)?.second ?: LocalEvm.DEFAULT_DEV_ACCOUNTS[1].second
                    p.typeName == "bool" -> "true"
                    else -> "1"
                }
            }
            val valueWei = if (item.stateMutability == "payable") BigInteger.TEN.pow(17) else BigInteger.ZERO
            val callRes = evm.callFunction(
                contractAddress = deployed.address,
                functionName = item.name,
                valueWei = valueWei,
                rawArgs = sampleArgs
            )
            results[item.name] = callRes.gasUsed
        }
        return results
    }

    private fun analyzeOptimizationTips(
        artifact: CompiledContractArtifact,
        settings: CompilerSettings,
        profiles: List<FunctionGasProfile>
    ): List<GasOptimizationTip> {
        val tips = mutableListOf<GasOptimizationTip>()
        val contract = artifact.ast

        // 1. Storage slot packing opportunity
        val nonMappingSlots = artifact.storageLayout.filter { !it.isMapping }
        val smallVars = nonMappingSlots.filter { it.byteSize < 32 }
        val distinctSmallSlots = smallVars.map { it.slot }.distinct().size
        val minNeededSmallSlots = ((smallVars.sumOf { it.byteSize } + 31) / 32).coerceAtLeast(1)
        if (smallVars.size >= 2 && distinctSmallSlots > minNeededSmallSlots) {
            val extraSlots = distinctSmallSlots - minNeededSmallSlots
            tips += GasOptimizationTip(
                title = "Pack adjacent small state variables",
                detail = "Grouping ${smallVars.joinToString(", ") { "${it.typeName} ${it.name}" }} contiguously saves $extraSlots storage slot(s).",
                estimatedGasSaved = "~%,d deploy gas".format(extraSlots * 20_000L),
                severity = GasSeverity.HIGH
            )
        }

        // 2. String require() vs Custom Errors
        val stringRequires = countStringRequires(contract)
        if (stringRequires > 0) {
            tips += GasOptimizationTip(
                title = "Replace $stringRequires string require() messages with custom errors",
                detail = "Solidity custom errors (like Solady's Unauthorized()) eliminate ABI string encoding and shrink runtime bytecode.",
                estimatedGasSaved = "~${stringRequires * 280} gas/revert & ~${stringRequires * 48} B",
                severity = GasSeverity.MEDIUM
            )
        }

        // 3. Transient storage ReentrancyGuard (EIP-1153)
        val hasStandardGuard = artifact.resolvedImports.any {
            it.endsWith("ReentrancyGuard.sol") && !it.contains("Transient")
        }
        if (hasStandardGuard && settings.evmVersion == "cancun") {
            tips += GasOptimizationTip(
                title = "Upgrade to EIP-1153 ReentrancyGuardTransient",
                detail = "On Cancun chains (Base Mainnet, Base Sepolia, Ethereum), Solady/OZ ReentrancyGuardTransient uses TLOAD/TSTORE instead of SSTORE.",
                estimatedGasSaved = "~4,800 gas/call",
                severity = GasSeverity.HIGH
            )
        }

        // 4. Optimizer check
        if (!settings.optimizerEnabled) {
            tips += GasOptimizationTip(
                title = "Enable Peephole Optimizer + PUSH0",
                detail = "Enabling the compiler optimizer eliminates redundant PUSH/POP sequences and uses EIP-3855 PUSH0 on Shanghai/Cancun targets.",
                estimatedGasSaved = "~5–12% runtime bytecode",
                severity = GasSeverity.MEDIUM
            )
        }

        // 5. Public vs External functions with params
        val publicWithParams = contract.functions.count { it.visibility == "public" && it.params.isNotEmpty() }
        if (publicWithParams > 0) {
            tips += GasOptimizationTip(
                title = "Mark $publicWithParams public function(s) external if never called internally",
                detail = "External functions read parameters directly from calldata instead of copying arguments to memory.",
                estimatedGasSaved = "~150–600 gas/call",
                severity = GasSeverity.LOW
            )
        }

        // 6. Unbounded loop warning
        val loopedFns = profiles.filter { it.hasLoops }
        if (loopedFns.isNotEmpty()) {
            tips += GasOptimizationTip(
                title = "Bound loop iterations in ${loopedFns.joinToString { it.name + "()" }}",
                detail = "Loops that write storage or iterate over unbounded arrays risk hitting block gas limits.",
                estimatedGasSaved = "Prevents OOG revert",
                severity = GasSeverity.HIGH
            )
        }

        if (tips.isEmpty()) {
            tips += GasOptimizationTip(
                title = "Gas profile looks lean",
                detail = "Storage layout is tightly packed, optimizer is active, and no high-cost anti-patterns were detected.",
                estimatedGasSaved = "Verified",
                severity = GasSeverity.LOW
            )
        }
        return tips
    }

    private fun countStringRequires(contract: ContractDecl): Int {
        var count = 0
        fun walk(stmts: List<Stmt>) {
            for (s in stmts) {
                when (s) {
                    is Stmt.RequireStmt -> if (s.reason is Expr.StringLiteral) count++
                    is Stmt.BlockStmt -> walk(s.statements)
                    is Stmt.IfStmt -> { walk(s.thenBranch); walk(s.elseBranch) }
                    is Stmt.ForStmt -> walk(s.body)
                    is Stmt.WhileStmt -> walk(s.body)
                    else -> {}
                }
            }
        }
        contract.functions.forEach { walk(it.body) }
        contract.modifiers.forEach { walk(it.body) }
        contract.constructor?.let { walk(it.body) }
        return count
    }

    private class FunctionGasAccumulator(
        private val stateVars: Map<String, StateVarDecl>,
        private val slotMap: Map<String, StorageSlotInfo>,
        private val eventMap: Map<String, EventDecl>,
        private val usesTransientGuard: Boolean,
        private val evmVersion: String
    ) {
        private val warmedSlots = mutableSetOf<Int>()
        var storageGas = 0L
        var computeGas = 0L
        var eventsAndCallsGas = 0L
        var refundGas = 0L
        var coldReads = 0
        var warmReads = 0
        var storageWrites = 0
        var eventCount = 0
        var hasLoops = false
        var branchVarianceDown = 0L
        var branchVarianceUp = 0L
        val highlights = linkedMapOf<String, Long>()

        fun addHighlight(label: String, gas: Long) {
            highlights[label] = (highlights[label] ?: 0L) + gas
        }

        fun analyzeStatements(stmts: List<Stmt>) {
            for (stmt in stmts) {
                when (stmt) {
                    is Stmt.BlockStmt -> analyzeStatements(stmt.statements)
                    is Stmt.VarDeclStmt -> {
                        computeGas += 18L
                        stmt.initializer?.let { analyzeExpr(it) }
                    }
                    is Stmt.AssignStmt -> {
                        analyzeExpr(stmt.value)
                        recordWrite(stmt.target, isZeroing = stmt.value is Expr.IntLiteral && stmt.value.raw == "0")
                    }
                    is Stmt.AugAssignStmt -> {
                        analyzeExpr(stmt.target)
                        analyzeExpr(stmt.value)
                        computeGas += 12L
                        recordWrite(stmt.target, isZeroing = false)
                    }
                    is Stmt.ExprStmt -> {
                        analyzeExpr(stmt.expr)
                        if (stmt.expr is Expr.UnaryExpr && (stmt.expr.op == "++" || stmt.expr.op == "--")) {
                            recordWrite(stmt.expr.operand, isZeroing = false)
                        }
                    }
                    is Stmt.IfStmt -> {
                        analyzeExpr(stmt.condition)
                        computeGas += 22L
                        val before = storageGas + computeGas + eventsAndCallsGas
                        analyzeStatements(stmt.thenBranch)
                        val thenCost = (storageGas + computeGas + eventsAndCallsGas) - before
                        branchVarianceDown += thenCost / 2
                        branchVarianceUp += thenCost / 3
                        if (stmt.elseBranch.isNotEmpty()) {
                            analyzeStatements(stmt.elseBranch)
                        }
                    }
                    is Stmt.ForStmt -> {
                        hasLoops = true
                        stmt.init?.let { analyzeStatements(listOf(it)) }
                        stmt.condition?.let { analyzeExpr(it) }
                        val before = storageGas + computeGas
                        analyzeStatements(stmt.body)
                        val iterCost = ((storageGas + computeGas) - before).coerceAtLeast(120L)
                        // Model average 4 iterations, worst-case +10 iterations
                        computeGas += iterCost * 3
                        branchVarianceUp += iterCost * 10
                    }
                    is Stmt.WhileStmt -> {
                        hasLoops = true
                        analyzeExpr(stmt.condition)
                        val before = storageGas + computeGas
                        analyzeStatements(stmt.body)
                        val iterCost = ((storageGas + computeGas) - before).coerceAtLeast(150L)
                        computeGas += iterCost * 3
                        branchVarianceUp += iterCost * 12
                    }
                    is Stmt.RequireStmt -> {
                        analyzeExpr(stmt.condition)
                        val cost = if (stmt.reason is Expr.StringLiteral) 65L else 38L
                        computeGas += cost
                        addHighlight("require() guard", cost)
                    }
                    is Stmt.AssertStmt -> {
                        analyzeExpr(stmt.condition)
                        computeGas += 35L
                    }
                    is Stmt.RevertStmt -> computeGas += 40L
                    is Stmt.ReturnStmt -> {
                        stmt.values.forEach { analyzeExpr(it) }
                        computeGas += 24L
                    }
                    is Stmt.EmitStmt -> {
                        eventCount++
                        val ev = eventMap[stmt.eventName]
                        val indexedCount = ev?.params?.count { it.indexed } ?: 0
                        val nonIndexedCount = maxOf(0, stmt.args.size - indexedCount)
                        stmt.args.forEach { analyzeExpr(it) }
                        val logGas = GAS_LOG_BASE +
                            (1 + indexedCount) * GAS_LOG_TOPIC +
                            (nonIndexedCount * 32 * GAS_LOG_DATA_BYTE)
                        eventsAndCallsGas += logGas
                        addHighlight("LOG${1 + indexedCount} (${stmt.eventName})", logGas)
                    }
                    is Stmt.DeleteStmt -> {
                        recordWrite(stmt.target, isZeroing = true)
                    }
                    is Stmt.PlaceholderStmt -> {}
                }
            }
        }

        private fun recordWrite(target: Expr, isZeroing: Boolean) {
            val rootName = rootIdentifier(target) ?: return
            if (rootName !in stateVars) {
                computeGas += 9L
                return
            }
            if (usesTransientGuard && evmVersion == "cancun" && rootName.contains("transient", true)) {
                storageGas += GAS_TLOAD_TSTORE
                addHighlight("TSTORE (EIP-1153)", GAS_TLOAD_TSTORE)
                return
            }
            storageWrites++
            val slot = slotMap[rootName]?.slot ?: rootName.hashCode()
            val isMapping = target is Expr.IndexAccess
            if (isMapping) {
                val hashCost = GAS_KECCAK_BASE + 2 * GAS_KECCAK_WORD
                computeGas += hashCost
                addHighlight("KECCAK256 (mapping slot)", hashCost)
                analyzeIndexArgs(target)
            }
            val wasWarm = !warmedSlots.add(slot)
            val sstoreGas = when {
                isZeroing -> {
                    refundGas += GAS_REFUND_CLEAR
                    if (wasWarm) GAS_SSTORE_UPDATE_WARM else GAS_SSTORE_UPDATE_COLD
                }
                isMapping -> GAS_SSTORE_SET + GAS_SLOAD_COLD // conservative new mapping key write
                wasWarm -> GAS_SSTORE_UPDATE_WARM
                else -> GAS_SSTORE_UPDATE_COLD
            }
            storageGas += sstoreGas
            addHighlight("SSTORE ($rootName)", sstoreGas)
        }

        private fun analyzeIndexArgs(expr: Expr) {
            if (expr is Expr.IndexAccess) {
                analyzeExpr(expr.index)
                analyzeIndexArgs(expr.target)
            }
        }

        private fun analyzeExpr(expr: Expr) {
            when (expr) {
                is Expr.Identifier -> {
                    val sv = stateVars[expr.name]
                    if (sv != null && !sv.isConstant && !sv.isImmutable) {
                        val slot = slotMap[expr.name]?.slot ?: expr.name.hashCode()
                        if (usesTransientGuard && evmVersion == "cancun" && expr.name.contains("transient", true)) {
                            storageGas += GAS_TLOAD_TSTORE
                            addHighlight("TLOAD (EIP-1153)", GAS_TLOAD_TSTORE)
                        } else if (warmedSlots.add(slot)) {
                            coldReads++
                            storageGas += GAS_SLOAD_COLD
                            addHighlight("SLOAD cold (${expr.name})", GAS_SLOAD_COLD)
                        } else {
                            warmReads++
                            storageGas += GAS_SLOAD_WARM
                            addHighlight("SLOAD warm (${expr.name})", GAS_SLOAD_WARM)
                        }
                    } else {
                        computeGas += 3L
                    }
                }
                is Expr.IndexAccess -> {
                    analyzeExpr(expr.index)
                    val hashCost = GAS_KECCAK_BASE + 2 * GAS_KECCAK_WORD
                    computeGas += hashCost
                    addHighlight("KECCAK256 (mapping lookup)", hashCost)
                    if (expr.target is Expr.IndexAccess) {
                        analyzeExpr(expr.target)
                    } else {
                        coldReads++
                        storageGas += GAS_SLOAD_COLD
                        addHighlight("SLOAD mapping (${rootIdentifier(expr) ?: "map"})", GAS_SLOAD_COLD)
                    }
                }
                is Expr.MemberAccess -> {
                    val root = (expr.target as? Expr.Identifier)?.name
                    computeGas += when {
                        root == "msg" || root == "block" || root == "tx" -> 2L
                        else -> 5L
                    }
                    if (root !in setOf("msg", "block", "tx")) analyzeExpr(expr.target)
                }
                is Expr.BinaryExpr -> {
                    analyzeExpr(expr.left)
                    analyzeExpr(expr.right)
                    computeGas += when (expr.op) {
                        "*", "/", "%" -> 8L
                        "**" -> 60L
                        else -> 5L
                    }
                }
                is Expr.UnaryExpr -> {
                    analyzeExpr(expr.operand)
                    computeGas += 4L
                }
                is Expr.TernaryExpr -> {
                    analyzeExpr(expr.condition)
                    analyzeExpr(expr.thenExpr)
                    analyzeExpr(expr.elseExpr)
                    computeGas += 12L
                }
                is Expr.CallExpr -> {
                    expr.args.forEach { analyzeExpr(it) }
                    val callee = expr.callee
                    if (callee is Expr.MemberAccess && callee.member == "transfer") {
                        eventsAndCallsGas += GAS_CALL_VALUE
                        addHighlight("CALL (ETH transfer)", GAS_CALL_VALUE)
                    } else {
                        computeGas += 45L
                    }
                }
                else -> computeGas += 3L
            }
        }

        private fun rootIdentifier(expr: Expr): String? = when (expr) {
            is Expr.Identifier -> expr.name
            is Expr.IndexAccess -> rootIdentifier(expr.target)
            is Expr.MemberAccess -> rootIdentifier(expr.target)
            else -> null
        }
    }
}
