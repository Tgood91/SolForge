package com.example.evm

import com.example.compiler.*
import java.math.BigInteger

data class LocalAccount(
    val index: Int,
    val label: String,
    val address: String,
    val balanceWei: BigInteger,
    val nonce: Long = 0L
) {
    val balanceEthFormatted: String
        get() {
            val whole = balanceWei.divide(WEI_PER_ETH)
            val rem = balanceWei.remainder(WEI_PER_ETH).divide(BigInteger.TEN.pow(14))
            return "$whole.${rem.toString().padStart(4, '0')} ETH"
        }

    companion object {
        val WEI_PER_ETH: BigInteger = BigInteger.TEN.pow(18)
    }
}

data class EmittedEventLog(
    val contractAddress: String,
    val contractName: String,
    val eventName: String,
    val topic0: String,
    val args: List<Pair<String, String>>,
    val blockNumber: Long
)

data class EvmTraceStep(
    val step: Int,
    val op: String,
    val detail: String,
    val gasCost: Long
)

data class DeployedContractInstance(
    val address: String,
    val contractName: String,
    val deployer: String,
    val deployedBlock: Long,
    val artifact: CompiledContractArtifact,
    val balanceWei: BigInteger = BigInteger.ZERO,
    val stateVars: Map<String, EvmValue> = emptyMap(),
    val rawSlots: Map<String, String> = emptyMap(),
    val deployTxHash: String,
    val deployGasUsed: Long
)

data class EvmCallResult(
    val success: Boolean,
    val txHash: String,
    val contractAddress: String,
    val functionName: String,
    val returnValues: List<String>,
    val gasUsed: Long,
    val revertReason: String? = null,
    val events: List<EmittedEventLog> = emptyList(),
    val trace: List<EvmTraceStep> = emptyList(),
    val isStateMutating: Boolean = false
)

sealed class EvmValue {
    data class Uint(val value: BigInteger) : EvmValue() {
        override fun display(): String = value.toString()
    }
    data class Bool(val value: Boolean) : EvmValue() {
        override fun display(): String = value.toString()
    }
    data class Address(val hex: String) : EvmValue() {
        override fun display(): String = hex
    }
    data class Str(val text: String) : EvmValue() {
        override fun display(): String = text
    }
    data class Mapping(val entries: MutableMap<String, EvmValue> = linkedMapOf()) : EvmValue() {
        override fun display(): String = "{${entries.entries.joinToString(", ") { "${it.key}: ${it.value.display()}" }}}"
    }
    abstract fun display(): String
}

private class EvmRevertException(val reason: String) : RuntimeException(reason)
private class EvmReturnSignal(val values: List<EvmValue>) : RuntimeException()

/**
 * Full in-memory Local Development EVM Sandbox (Chain ID 31337).
 * Executes compiled Solidity contracts with real state persistence, mapping slot computation,
 * Solidity 0.8 checked arithmetic, require/assert/revert atomic rollback, event log capture,
 * gas metering, and opcode trace output.
 */
class LocalEvm(val chainId: Long = 31337L) {
    private val accounts = mutableListOf<LocalAccount>()
    private val contracts = linkedMapOf<String, MutableContractState>()
    private val allLogs = mutableListOf<EmittedEventLog>()
    private val artifactRegistry = mutableMapOf<String, CompiledContractArtifact>()

    var blockNumber: Long = 1L
        private set
    var blockTimestamp: Long = System.currentTimeMillis() / 1000L
        private set
    private var txCounter: Long = 0L

    init {
        reset()
    }

    fun reset() {
        accounts.clear()
        contracts.clear()
        allLogs.clear()
        blockNumber = 1L
        blockTimestamp = System.currentTimeMillis() / 1000L
        txCounter = 0L

        val initialBalance = BigInteger.valueOf(10_000L).multiply(LocalAccount.WEI_PER_ETH)
        DEFAULT_DEV_ACCOUNTS.forEachIndexed { idx, (label, addr) ->
            accounts.add(LocalAccount(idx, label, addr, initialBalance, 0L))
        }
    }

    fun registerArtifact(artifact: CompiledContractArtifact) {
        artifactRegistry[artifact.contractName] = artifact
    }

    fun getAccounts(): List<LocalAccount> = accounts.toList()
    fun getDeployedContracts(): List<DeployedContractInstance> = contracts.values.map { it.toSnapshot() }
    fun getAllEventLogs(): List<EmittedEventLog> = allLogs.toList()

    fun mineBlock(count: Int = 1) {
        blockNumber += count.coerceAtLeast(1)
        blockTimestamp += 12L * count.coerceAtLeast(1)
    }

    fun warpTime(deltaSeconds: Long) {
        blockTimestamp += deltaSeconds.coerceAtLeast(0L)
        blockNumber += 1L
    }

    fun snapshot(): EvmSnapshot {
        return EvmSnapshot(
            accounts = accounts.map { it.copy() },
            contracts = contracts.mapValues { (_, c) -> c.deepCopy() },
            logs = allLogs.toList(),
            blockNumber = blockNumber,
            blockTimestamp = blockTimestamp,
            txCounter = txCounter
        )
    }

    fun revertToSnapshot(snap: EvmSnapshot) {
        accounts.clear()
        accounts.addAll(snap.accounts.map { it.copy() })
        contracts.clear()
        snap.contracts.forEach { (k, v) -> contracts[k] = v.deepCopy() }
        allLogs.clear()
        allLogs.addAll(snap.logs)
        blockNumber = snap.blockNumber
        blockTimestamp = snap.blockTimestamp
        txCounter = snap.txCounter
    }

    fun deploy(
        artifact: CompiledContractArtifact,
        senderAddress: String = accounts.first().address,
        valueWei: BigInteger = BigInteger.ZERO,
        constructorArgs: List<String> = emptyList()
    ): Pair<DeployedContractInstance?, EvmCallResult> {
        registerArtifact(artifact)
        val snap = snapshot()
        val trace = mutableListOf<EvmTraceStep>()
        val emitted = mutableListOf<EmittedEventLog>()
        var gasUsed = artifact.estimatedDeployGas.coerceAtLeast(53_000L)

        val senderIdx = accounts.indexOfFirst { it.address.equals(senderAddress, ignoreCase = true) }
        val senderAccount = if (senderIdx >= 0) accounts[senderIdx] else null
        val actualSender = senderAccount?.address ?: senderAddress
        val createNonce = senderAccount?.nonce ?: txCounter
        val contractAddr = Keccak256.deriveCreateAddress(actualSender, createNonce)
        val txHash = nextTxHash(actualSender, contractAddr, "constructor")

        try {
            if (valueWei > BigInteger.ZERO) {
                val ctorPayable = artifact.ast.constructor?.isPayable == true
                if (!ctorPayable) throw EvmRevertException("Constructor is not payable")
                if (senderAccount != null) {
                    if (senderAccount.balanceWei < valueWei) throw EvmRevertException("Insufficient ETH balance")
                    accounts[senderIdx] = senderAccount.copy(
                        balanceWei = senderAccount.balanceWei.subtract(valueWei),
                        nonce = senderAccount.nonce + 1
                    )
                }
            } else if (senderAccount != null) {
                accounts[senderIdx] = senderAccount.copy(nonce = senderAccount.nonce + 1)
            }

            val state = MutableContractState(
                address = contractAddr,
                contractName = artifact.contractName,
                deployer = actualSender,
                deployedBlock = blockNumber,
                artifact = artifact,
                balanceWei = valueWei,
                deployTxHash = txHash,
                deployGasUsed = gasUsed
            )

            // Initialize default values for all state variables
            for (sv in artifact.ast.stateVars) {
                state.vars[sv.name] = defaultValueForType(sv.typeName)
            }
            for (en in artifact.ast.enums) {
                en.values.forEachIndexed { i, v ->
                    state.enumValues["${en.name}.$v"] = BigInteger.valueOf(i.toLong())
                }
            }

            // Evaluate state variable initializers
            val execCtx = ExecContext(
                state = state,
                sender = actualSender,
                valueWei = valueWei,
                trace = trace,
                emitted = emitted
            )
            trace.add(EvmTraceStep(trace.size, "CREATE", "Deploying ${artifact.contractName} at $contractAddr", 32_000L))

            for (sv in artifact.ast.stateVars) {
                if (sv.initializer != null) {
                    val v = evalExpr(sv.initializer, mutableMapOf(), execCtx)
                    state.vars[sv.name] = v
                    execCtx.gas += 20_000L
                    trace.add(EvmTraceStep(trace.size, "SSTORE", "${sv.name} = ${v.display()}", 20_000L))
                }
            }

            // Execute constructor body
            artifact.ast.constructor?.let { ctor ->
                val locals = mutableMapOf<String, EvmValue>()
                ctor.params.forEachIndexed { idx, p ->
                    val raw = constructorArgs.getOrNull(idx).orEmpty()
                    locals[p.name] = parseInputValue(p.typeName, raw)
                }
                try {
                    execStatements(ctor.body, locals, execCtx)
                } catch (_: EvmReturnSignal) {
                    // normal early return
                }
            }

            gasUsed += execCtx.gas
            state.deployGasUsed = gasUsed
            state.rebuildRawSlots()
            contracts[contractAddr.lowercase()] = state
            allLogs.addAll(emitted)
            blockNumber += 1L

            return state.toSnapshot() to EvmCallResult(
                success = true,
                txHash = txHash,
                contractAddress = contractAddr,
                functionName = "constructor",
                returnValues = listOf(contractAddr),
                gasUsed = gasUsed,
                events = emitted,
                trace = trace,
                isStateMutating = true
            )
        } catch (e: EvmRevertException) {
            revertToSnapshot(snap)
            trace.add(EvmTraceStep(trace.size, "REVERT", e.reason, 0L))
            return null to EvmCallResult(
                success = false,
                txHash = txHash,
                contractAddress = contractAddr,
                functionName = "constructor",
                returnValues = emptyList(),
                gasUsed = gasUsed,
                revertReason = e.reason,
                trace = trace,
                isStateMutating = true
            )
        } catch (e: Exception) {
            revertToSnapshot(snap)
            return null to EvmCallResult(
                success = false,
                txHash = txHash,
                contractAddress = contractAddr,
                functionName = "constructor",
                returnValues = emptyList(),
                gasUsed = gasUsed,
                revertReason = e.message ?: "Deployment error",
                trace = trace,
                isStateMutating = true
            )
        }
    }

    fun callFunction(
        contractAddress: String,
        functionName: String,
        senderAddress: String = accounts.first().address,
        valueWei: BigInteger = BigInteger.ZERO,
        rawArgs: List<String> = emptyList()
    ): EvmCallResult {
        val state = contracts[contractAddress.lowercase()]
            ?: return EvmCallResult(
                success = false,
                txHash = nextTxHash(senderAddress, contractAddress, functionName),
                contractAddress = contractAddress,
                functionName = functionName,
                returnValues = emptyList(),
                gasUsed = 21_000L,
                revertReason = "No contract deployed at $contractAddress"
            )

        val txHash = nextTxHash(senderAddress, contractAddress, functionName)
        val trace = mutableListOf<EvmTraceStep>()
        val emitted = mutableListOf<EmittedEventLog>()

        // Check if it is an auto-generated public state variable getter
        val getterVar = state.artifact.ast.stateVars.firstOrNull {
            it.visibility == "public" && it.name == functionName
        }
        val fnDecl = state.artifact.ast.functions.firstOrNull { it.name == functionName }

        if (fnDecl == null && getterVar != null) {
            return executeStateGetter(state, getterVar, rawArgs, txHash, trace)
        }

        if (fnDecl == null) {
            return EvmCallResult(
                success = false,
                txHash = txHash,
                contractAddress = contractAddress,
                functionName = functionName,
                returnValues = emptyList(),
                gasUsed = 21_000L,
                revertReason = "Function '$functionName' not found on ${state.contractName}"
            )
        }

        val isMutating = fnDecl.mutability != "view" && fnDecl.mutability != "pure"
        val snap = snapshot()

        try {
            val selector = Keccak256.functionSelector(fnDecl.canonicalSignature())
            trace.add(EvmTraceStep(trace.size, "CALL", "${state.contractName}.$functionName() [selector $selector]", 21_000L))

            if (valueWei > BigInteger.ZERO) {
                if (fnDecl.mutability != "payable") {
                    throw EvmRevertException("Function '$functionName' is not payable")
                }
                val senderIdx = accounts.indexOfFirst { it.address.equals(senderAddress, ignoreCase = true) }
                if (senderIdx >= 0) {
                    val acc = accounts[senderIdx]
                    if (acc.balanceWei < valueWei) throw EvmRevertException("Insufficient ETH balance")
                    accounts[senderIdx] = acc.copy(balanceWei = acc.balanceWei.subtract(valueWei))
                }
                state.balanceWei = state.balanceWei.add(valueWei)
            }

            val locals = mutableMapOf<String, EvmValue>()
            fnDecl.params.forEachIndexed { idx, p ->
                locals[p.name] = parseInputValue(p.typeName, rawArgs.getOrNull(idx).orEmpty())
            }
            // Pre-initialize named return variables
            fnDecl.returns.forEach { ret ->
                if (ret.name.isNotBlank()) {
                    locals[ret.name] = defaultValueForType(ret.typeName)
                }
            }

            val execCtx = ExecContext(
                state = state,
                sender = senderAddress,
                valueWei = valueWei,
                trace = trace,
                emitted = emitted
            )

            // Execute modifiers wrapping the function body
            val bodyRunner: () -> List<EvmValue> = {
                try {
                    execStatements(fnDecl.body, locals, execCtx)
                    fnDecl.returns.mapNotNull { r -> if (r.name.isNotBlank()) locals[r.name] else null }
                } catch (ret: EvmReturnSignal) {
                    ret.values
                }
            }

            val returnVals = executeWithModifiers(fnDecl.modifiers, 0, locals, execCtx, bodyRunner)
            val totalGas = 21_000L + execCtx.gas

            if (isMutating) {
                state.rebuildRawSlots()
                allLogs.addAll(emitted)
                blockNumber += 1L
                val senderIdx = accounts.indexOfFirst { it.address.equals(senderAddress, ignoreCase = true) }
                if (senderIdx >= 0) {
                    accounts[senderIdx] = accounts[senderIdx].copy(nonce = accounts[senderIdx].nonce + 1)
                }
            } else {
                // Static call: discard any accidental mutations
                revertToSnapshot(snap)
            }

            trace.add(EvmTraceStep(trace.size, "RETURN", returnVals.joinToString(", ") { it.display() }.ifEmpty { "void" }, 0L))

            return EvmCallResult(
                success = true,
                txHash = txHash,
                contractAddress = contractAddress,
                functionName = functionName,
                returnValues = returnVals.map { it.display() },
                gasUsed = totalGas,
                events = emitted,
                trace = trace,
                isStateMutating = isMutating
            )
        } catch (e: EvmRevertException) {
            revertToSnapshot(snap)
            trace.add(EvmTraceStep(trace.size, "REVERT", e.reason, 0L))
            return EvmCallResult(
                success = false,
                txHash = txHash,
                contractAddress = contractAddress,
                functionName = functionName,
                returnValues = emptyList(),
                gasUsed = 21_000L + trace.sumOf { it.gasCost }.coerceAtMost(500_000L),
                revertReason = e.reason,
                trace = trace,
                isStateMutating = isMutating
            )
        } catch (e: Exception) {
            revertToSnapshot(snap)
            return EvmCallResult(
                success = false,
                txHash = txHash,
                contractAddress = contractAddress,
                functionName = functionName,
                returnValues = emptyList(),
                gasUsed = 21_000L,
                revertReason = e.message ?: "EVM execution fault",
                trace = trace,
                isStateMutating = isMutating
            )
        }
    }

    private fun executeStateGetter(
        state: MutableContractState,
        sv: StateVarDecl,
        rawArgs: List<String>,
        txHash: String,
        trace: MutableList<EvmTraceStep>
    ): EvmCallResult {
        var current: EvmValue = state.vars[sv.name] ?: defaultValueForType(sv.typeName)
        trace.add(EvmTraceStep(0, "STATICCALL", "getter ${sv.name}()", 2_100L))
        for (arg in rawArgs) {
            val normalizedKey = normalizeKey(arg)
            current = when (current) {
                is EvmValue.Mapping -> current.entries[normalizedKey] ?: EvmValue.Uint(BigInteger.ZERO)
                else -> current
            }
        }
        trace.add(EvmTraceStep(1, "SLOAD", "${sv.name} -> ${current.display()}", 2_100L))
        return EvmCallResult(
            success = true,
            txHash = txHash,
            contractAddress = state.address,
            functionName = sv.name,
            returnValues = listOf(current.display()),
            gasUsed = 23_200L,
            trace = trace,
            isStateMutating = false
        )
    }

    private fun executeWithModifiers(
        modCalls: List<ModifierCall>,
        index: Int,
        locals: MutableMap<String, EvmValue>,
        ctx: ExecContext,
        inner: () -> List<EvmValue>
    ): List<EvmValue> {
        if (index >= modCalls.size) return inner()
        val call = modCalls[index]
        val modDecl = ctx.state.artifact.ast.modifiers.firstOrNull { it.name == call.name }
            ?: return executeWithModifiers(modCalls, index + 1, locals, ctx, inner)

        val modLocals = locals.toMutableMap()
        modDecl.params.forEachIndexed { i, p ->
            val expr = call.args.getOrNull(i)
            modLocals[p.name] = if (expr != null) evalExpr(expr, locals, ctx) else defaultValueForType(p.typeName)
        }

        var result: List<EvmValue> = emptyList()
        for (stmt in modDecl.body) {
            if (stmt is Stmt.PlaceholderStmt) {
                result = executeWithModifiers(modCalls, index + 1, locals, ctx, inner)
            } else {
                execStatement(stmt, modLocals, ctx)
            }
        }
        return result
    }

    private fun execStatements(stmts: List<Stmt>, locals: MutableMap<String, EvmValue>, ctx: ExecContext) {
        for (stmt in stmts) {
            execStatement(stmt, locals, ctx)
        }
    }

    private fun execStatement(stmt: Stmt, locals: MutableMap<String, EvmValue>, ctx: ExecContext) {
        ctx.stepGuard++
        if (ctx.stepGuard > 2_000) throw EvmRevertException("Out of gas: execution step limit reached")

        when (stmt) {
            is Stmt.BlockStmt -> execStatements(stmt.statements, locals, ctx)
            is Stmt.VarDeclStmt -> {
                val value = stmt.initializer?.let { evalExpr(it, locals, ctx) } ?: defaultValueForType(stmt.typeName)
                locals[stmt.name] = value
                ctx.gas += 12L
            }
            is Stmt.AssignStmt -> {
                val value = evalExpr(stmt.value, locals, ctx)
                assignTarget(stmt.target, value, locals, ctx)
            }
            is Stmt.AugAssignStmt -> {
                val current = evalExpr(stmt.target, locals, ctx)
                val delta = evalExpr(stmt.value, locals, ctx)
                val op = stmt.op.removeSuffix("=")
                val updated = evalBinaryValues(current, op, delta)
                assignTarget(stmt.target, updated, locals, ctx)
            }
            is Stmt.ExprStmt -> {
                if (stmt.expr is Expr.UnaryExpr && (stmt.expr.op == "++" || stmt.expr.op == "--")) {
                    val cur = asBigInt(evalExpr(stmt.expr.operand, locals, ctx))
                    val next = if (stmt.expr.op == "++") cur.add(BigInteger.ONE) else {
                        if (cur <= BigInteger.ZERO) throw EvmRevertException("Panic(0x11): Arithmetic underflow")
                        cur.subtract(BigInteger.ONE)
                    }
                    assignTarget(stmt.expr.operand, EvmValue.Uint(next), locals, ctx)
                } else {
                    evalExpr(stmt.expr, locals, ctx)
                }
            }
            is Stmt.IfStmt -> {
                val cond = asBool(evalExpr(stmt.condition, locals, ctx))
                ctx.gas += 18L
                if (cond) execStatements(stmt.thenBranch, locals, ctx)
                else execStatements(stmt.elseBranch, locals, ctx)
            }
            is Stmt.WhileStmt -> {
                var iter = 0
                while (asBool(evalExpr(stmt.condition, locals, ctx))) {
                    iter++
                    if (iter > 500) throw EvmRevertException("Out of gas: while-loop exceeded iteration budget")
                    execStatements(stmt.body, locals, ctx)
                }
            }
            is Stmt.ForStmt -> {
                stmt.init?.let { execStatement(it, locals, ctx) }
                var iter = 0
                while (stmt.condition == null || asBool(evalExpr(stmt.condition, locals, ctx))) {
                    iter++
                    if (iter > 500) throw EvmRevertException("Out of gas: for-loop exceeded iteration budget")
                    execStatements(stmt.body, locals, ctx)
                    stmt.update?.let { execStatement(it, locals, ctx) }
                }
            }
            is Stmt.ReturnStmt -> {
                val vals = stmt.values.map { evalExpr(it, locals, ctx) }
                throw EvmReturnSignal(vals)
            }
            is Stmt.RequireStmt -> {
                val cond = asBool(evalExpr(stmt.condition, locals, ctx))
                ctx.gas += 45L
                if (!cond) {
                    val msg = stmt.reason?.let { evalExpr(it, locals, ctx).display() } ?: "Requirement failed"
                    throw EvmRevertException(msg)
                }
            }
            is Stmt.AssertStmt -> {
                val cond = asBool(evalExpr(stmt.condition, locals, ctx))
                ctx.gas += 45L
                if (!cond) throw EvmRevertException("Panic(0x01): Assertion violated")
            }
            is Stmt.RevertStmt -> {
                val msg = stmt.reason?.let { evalExpr(it, locals, ctx).display() }
                    ?: stmt.errorName
                    ?: "Execution reverted"
                throw EvmRevertException(msg)
            }
            is Stmt.EmitStmt -> {
                val evDecl = ctx.state.artifact.ast.events.firstOrNull { it.name == stmt.eventName }
                val evaluatedArgs = stmt.args.mapIndexed { idx, argExpr ->
                    val argName = evDecl?.params?.getOrNull(idx)?.name?.ifBlank { "arg$idx" } ?: "arg$idx"
                    argName to evalExpr(argExpr, locals, ctx).display()
                }
                val sig = evDecl?.canonicalSignature() ?: "${stmt.eventName}()"
                val topic0 = Keccak256.eventTopic0(sig)
                val log = EmittedEventLog(
                    contractAddress = ctx.state.address,
                    contractName = ctx.state.contractName,
                    eventName = stmt.eventName,
                    topic0 = topic0,
                    args = evaluatedArgs,
                    blockNumber = blockNumber
                )
                ctx.emitted.add(log)
                ctx.gas += 1_500L
                ctx.trace.add(EvmTraceStep(ctx.trace.size, "LOG", "${stmt.eventName}(${evaluatedArgs.joinToString { "${it.first}=${it.second}" }})", 1_500L))
            }
            is Stmt.DeleteStmt -> {
                assignTarget(stmt.target, EvmValue.Uint(BigInteger.ZERO), locals, ctx)
            }
            is Stmt.PlaceholderStmt -> {}
        }
    }

    private fun assignTarget(target: Expr, value: EvmValue, locals: MutableMap<String, EvmValue>, ctx: ExecContext) {
        when (target) {
            is Expr.Identifier -> {
                if (locals.containsKey(target.name)) {
                    locals[target.name] = value
                    ctx.gas += 10L
                } else {
                    ctx.state.vars[target.name] = value
                    ctx.gas += 5_000L
                    ctx.trace.add(EvmTraceStep(ctx.trace.size, "SSTORE", "${target.name} = ${value.display()}", 5_000L))
                }
            }
            is Expr.IndexAccess -> {
                val key = normalizeKey(evalExpr(target.index, locals, ctx).display())
                when (val parent = target.target) {
                    is Expr.Identifier -> {
                        val map = (ctx.state.vars[parent.name] as? EvmValue.Mapping)
                            ?: EvmValue.Mapping().also { ctx.state.vars[parent.name] = it }
                        map.entries[key] = value
                        ctx.gas += 20_000L
                        ctx.trace.add(EvmTraceStep(ctx.trace.size, "SSTORE", "${parent.name}[$key] = ${value.display()}", 20_000L))
                    }
                    is Expr.IndexAccess -> {
                        // Nested 2D mapping: e.g. allowances[owner][spender] = amount
                        val rootName = (parent.target as? Expr.Identifier)?.name ?: return
                        val outerKey = normalizeKey(evalExpr(parent.index, locals, ctx).display())
                        val outerMap = (ctx.state.vars[rootName] as? EvmValue.Mapping)
                            ?: EvmValue.Mapping().also { ctx.state.vars[rootName] = it }
                        val innerMap = (outerMap.entries[outerKey] as? EvmValue.Mapping)
                            ?: EvmValue.Mapping().also { outerMap.entries[outerKey] = it }
                        innerMap.entries[key] = value
                        ctx.gas += 20_000L
                        ctx.trace.add(EvmTraceStep(ctx.trace.size, "SSTORE", "$rootName[$outerKey][$key] = ${value.display()}", 20_000L))
                    }
                    else -> {}
                }
            }
            else -> {}
        }
    }

    private fun evalExpr(expr: Expr, locals: MutableMap<String, EvmValue>, ctx: ExecContext): EvmValue {
        return when (expr) {
            is Expr.IntLiteral -> {
                val base = Keccak256.parseNumeric(expr.raw)
                val mult = when (expr.unitMultiplier) {
                    "gwei" -> BigInteger.TEN.pow(9)
                    "ether" -> BigInteger.TEN.pow(18)
                    "minutes" -> BigInteger.valueOf(60)
                    "hours" -> BigInteger.valueOf(3600)
                    "days" -> BigInteger.valueOf(86400)
                    "weeks" -> BigInteger.valueOf(604800)
                    else -> BigInteger.ONE
                }
                EvmValue.Uint(base.multiply(mult))
            }
            is Expr.BoolLiteral -> EvmValue.Bool(expr.value)
            is Expr.StringLiteral -> EvmValue.Str(expr.value)
            is Expr.Identifier -> {
                locals[expr.name]?.let { return it }
                ctx.state.vars[expr.name]?.let {
                    ctx.gas += 100L
                    return it
                }
                if (expr.name == "this") return EvmValue.Address(ctx.state.address)
                EvmValue.Uint(BigInteger.ZERO)
            }
            is Expr.MemberAccess -> {
                val root = (expr.target as? Expr.Identifier)?.name
                when {
                    root == "msg" && expr.member == "sender" -> EvmValue.Address(ctx.sender)
                    root == "msg" && expr.member == "value" -> EvmValue.Uint(ctx.valueWei)
                    root == "tx" && expr.member == "origin" -> EvmValue.Address(ctx.sender)
                    root == "block" && expr.member == "timestamp" -> EvmValue.Uint(BigInteger.valueOf(blockTimestamp))
                    root == "block" && expr.member == "number" -> EvmValue.Uint(BigInteger.valueOf(blockNumber))
                    root == "block" && expr.member == "chainid" -> EvmValue.Uint(BigInteger.valueOf(chainId))
                    root != null && ctx.state.enumValues.containsKey("$root.${expr.member}") ->
                        EvmValue.Uint(ctx.state.enumValues["$root.${expr.member}"]!!)
                    expr.member == "balance" -> {
                        val addr = evalExpr(expr.target, locals, ctx).display()
                        val contractBal = contracts[addr.lowercase()]?.balanceWei
                        val accBal = accounts.firstOrNull { it.address.equals(addr, true) }?.balanceWei
                        EvmValue.Uint(contractBal ?: accBal ?: BigInteger.ZERO)
                    }
                    else -> evalExpr(expr.target, locals, ctx)
                }
            }
            is Expr.IndexAccess -> {
                val targetVal = evalExpr(expr.target, locals, ctx)
                val key = normalizeKey(evalExpr(expr.index, locals, ctx).display())
                ctx.gas += 200L
                when (targetVal) {
                    is EvmValue.Mapping -> targetVal.entries[key] ?: EvmValue.Uint(BigInteger.ZERO)
                    else -> EvmValue.Uint(BigInteger.ZERO)
                }
            }
            is Expr.UnaryExpr -> {
                val v = evalExpr(expr.operand, locals, ctx)
                when (expr.op) {
                    "!" -> EvmValue.Bool(!asBool(v))
                    "-" -> EvmValue.Uint(asBigInt(v).negate())
                    "++" -> {
                        val next = asBigInt(v).add(BigInteger.ONE)
                        assignTarget(expr.operand, EvmValue.Uint(next), locals, ctx)
                        if (expr.isPostfix) v else EvmValue.Uint(next)
                    }
                    "--" -> {
                        val cur = asBigInt(v)
                        if (cur <= BigInteger.ZERO) throw EvmRevertException("Panic(0x11): Arithmetic underflow")
                        val next = cur.subtract(BigInteger.ONE)
                        assignTarget(expr.operand, EvmValue.Uint(next), locals, ctx)
                        if (expr.isPostfix) v else EvmValue.Uint(next)
                    }
                    else -> v
                }
            }
            is Expr.BinaryExpr -> {
                val left = evalExpr(expr.left, locals, ctx)
                val right = evalExpr(expr.right, locals, ctx)
                ctx.gas += 5L
                evalBinaryValues(left, expr.op, right)
            }
            is Expr.TernaryExpr -> {
                if (asBool(evalExpr(expr.condition, locals, ctx))) {
                    evalExpr(expr.thenExpr, locals, ctx)
                } else {
                    evalExpr(expr.elseExpr, locals, ctx)
                }
            }
            is Expr.NewExpr -> {
                val targetArt = artifactRegistry[expr.contractName]
                    ?: throw EvmRevertException("Contract '${expr.contractName}' not compiled in workspace")
                val argStrings = expr.args.map { evalExpr(it, locals, ctx).display() }
                val (deployed, res) = deploy(targetArt, ctx.state.address, BigInteger.ZERO, argStrings)
                if (!res.success || deployed == null) {
                    throw EvmRevertException(res.revertReason ?: "Failed to deploy ${expr.contractName}")
                }
                ctx.gas += res.gasUsed
                EvmValue.Address(deployed.address)
            }
            is Expr.CallExpr -> evalCall(expr, locals, ctx)
        }
    }

    private fun evalCall(expr: Expr.CallExpr, locals: MutableMap<String, EvmValue>, ctx: ExecContext): EvmValue {
        val callee = expr.callee
        if (callee is Expr.Identifier) {
            val name = callee.name
            // Built-in test assertions (Foundry-style)
            when (name) {
                "assertEq" -> {
                    val a = evalExpr(expr.args[0], locals, ctx).display()
                    val b = evalExpr(expr.args[1], locals, ctx).display()
                    if (!a.equals(b, ignoreCase = true)) {
                        throw EvmRevertException("Assertion failed: expected $b, got $a")
                    }
                    return EvmValue.Bool(true)
                }
                "assertTrue" -> {
                    val c = asBool(evalExpr(expr.args[0], locals, ctx))
                    if (!c) throw EvmRevertException("Assertion failed: expected true")
                    return EvmValue.Bool(true)
                }
                "assertFalse" -> {
                    val c = asBool(evalExpr(expr.args[0], locals, ctx))
                    if (c) throw EvmRevertException("Assertion failed: expected false")
                    return EvmValue.Bool(true)
                }
                "assertGt" -> {
                    val a = asBigInt(evalExpr(expr.args[0], locals, ctx))
                    val b = asBigInt(evalExpr(expr.args[1], locals, ctx))
                    if (a <= b) throw EvmRevertException("Assertion failed: expected $a > $b")
                    return EvmValue.Bool(true)
                }
                "address" -> {
                    val arg = expr.args.firstOrNull()?.let { evalExpr(it, locals, ctx) }
                    return when (arg) {
                        is EvmValue.Address -> arg
                        is EvmValue.Uint -> {
                            val hex = "0x" + arg.value.toString(16).padStart(40, '0').takeLast(40)
                            EvmValue.Address(hex)
                        }
                        else -> EvmValue.Address(ZERO_ADDRESS)
                    }
                }
                "uint256", "uint", "int256", "payable" -> {
                    val arg = expr.args.firstOrNull()?.let { evalExpr(it, locals, ctx) } ?: EvmValue.Uint(BigInteger.ZERO)
                    return if (name == "payable") arg else EvmValue.Uint(asBigInt(arg))
                }
                "keccak256" -> {
                    val arg = expr.args.firstOrNull()?.let { evalExpr(it, locals, ctx).display() }.orEmpty()
                    return EvmValue.Uint(BigInteger(1, Keccak256.hashUtf8(arg)))
                }
            }

            // Internal contract function call
            val internalFn = ctx.state.artifact.ast.functions.firstOrNull { it.name == name }
            if (internalFn != null) {
                val innerLocals = mutableMapOf<String, EvmValue>()
                internalFn.params.forEachIndexed { idx, p ->
                    innerLocals[p.name] = expr.args.getOrNull(idx)?.let { evalExpr(it, locals, ctx) }
                        ?: defaultValueForType(p.typeName)
                }
                return try {
                    execStatements(internalFn.body, innerLocals, ctx)
                    internalFn.returns.firstOrNull()?.name?.takeIf { it.isNotBlank() }?.let { innerLocals[it] }
                        ?: EvmValue.Uint(BigInteger.ZERO)
                } catch (ret: EvmReturnSignal) {
                    ret.values.firstOrNull() ?: EvmValue.Uint(BigInteger.ZERO)
                }
            }
        }

        // External contract call: e.g., counter.increment() or recipient.transfer(amount)
        if (callee is Expr.MemberAccess) {
            val targetVal = evalExpr(callee.target, locals, ctx)
            val member = callee.member
            if (member == "transfer" && targetVal is EvmValue.Address) {
                val amt = expr.args.firstOrNull()?.let { asBigInt(evalExpr(it, locals, ctx)) } ?: BigInteger.ZERO
                if (ctx.state.balanceWei < amt) throw EvmRevertException("Insufficient contract ETH balance")
                ctx.state.balanceWei = ctx.state.balanceWei.subtract(amt)
                val accIdx = accounts.indexOfFirst { it.address.equals(targetVal.hex, ignoreCase = true) }
                if (accIdx >= 0) {
                    accounts[accIdx] = accounts[accIdx].copy(balanceWei = accounts[accIdx].balanceWei.add(amt))
                }
                ctx.gas += 9_000L
                ctx.trace.add(EvmTraceStep(ctx.trace.size, "CALL_VALUE", "Transfer $amt wei -> ${targetVal.hex}", 9_000L))
                return EvmValue.Bool(true)
            }
            if (targetVal is EvmValue.Address && contracts.containsKey(targetVal.hex.lowercase())) {
                val argStrings = expr.args.map { evalExpr(it, locals, ctx).display() }
                val res = callFunction(targetVal.hex, member, ctx.state.address, BigInteger.ZERO, argStrings)
                ctx.gas += res.gasUsed
                if (!res.success) throw EvmRevertException(res.revertReason ?: "External call reverted")
                val firstRet = res.returnValues.firstOrNull()
                return if (firstRet == null) {
                    EvmValue.Uint(BigInteger.ZERO)
                } else if (firstRet.startsWith("0x") && firstRet.length == 42) {
                    EvmValue.Address(firstRet)
                } else if (firstRet == "true" || firstRet == "false") {
                    EvmValue.Bool(firstRet == "true")
                } else {
                    EvmValue.Uint(Keccak256.parseNumeric(firstRet))
                }
            }
        }
        return EvmValue.Uint(BigInteger.ZERO)
    }

    private fun evalBinaryValues(left: EvmValue, op: String, right: EvmValue): EvmValue {
        return when (op) {
            "==" -> EvmValue.Bool(left.display().equals(right.display(), ignoreCase = true))
            "!=" -> EvmValue.Bool(!left.display().equals(right.display(), ignoreCase = true))
            "&&" -> EvmValue.Bool(asBool(left) && asBool(right))
            "||" -> EvmValue.Bool(asBool(left) || asBool(right))
            else -> {
                val a = asBigInt(left)
                val b = asBigInt(right)
                when (op) {
                    "+" -> EvmValue.Uint(a.add(b))
                    "-" -> {
                        if (a < b) throw EvmRevertException("Panic(0x11): Arithmetic underflow")
                        EvmValue.Uint(a.subtract(b))
                    }
                    "*" -> EvmValue.Uint(a.multiply(b))
                    "/" -> {
                        if (b == BigInteger.ZERO) throw EvmRevertException("Panic(0x12): Division by zero")
                        EvmValue.Uint(a.divide(b))
                    }
                    "%" -> {
                        if (b == BigInteger.ZERO) throw EvmRevertException("Panic(0x12): Modulo by zero")
                        EvmValue.Uint(a.remainder(b))
                    }
                    "**" -> EvmValue.Uint(a.pow(b.toInt().coerceIn(0, 256)))
                    "<" -> EvmValue.Bool(a < b)
                    "<=" -> EvmValue.Bool(a <= b)
                    ">" -> EvmValue.Bool(a > b)
                    ">=" -> EvmValue.Bool(a >= b)
                    "&" -> EvmValue.Uint(a.and(b))
                    "|" -> EvmValue.Uint(a.or(b))
                    "^" -> EvmValue.Uint(a.xor(b))
                    "<<" -> EvmValue.Uint(a.shiftLeft(b.toInt().coerceIn(0, 255)))
                    ">>" -> EvmValue.Uint(a.shiftRight(b.toInt().coerceIn(0, 255)))
                    else -> EvmValue.Uint(BigInteger.ZERO)
                }
            }
        }
    }

    private fun asBigInt(v: EvmValue): BigInteger = when (v) {
        is EvmValue.Uint -> v.value
        is EvmValue.Bool -> if (v.value) BigInteger.ONE else BigInteger.ZERO
        is EvmValue.Address -> Keccak256.parseNumeric(v.hex)
        is EvmValue.Str -> BigInteger.valueOf(v.text.length.toLong())
        is EvmValue.Mapping -> BigInteger.ZERO
    }

    private fun asBool(v: EvmValue): Boolean = when (v) {
        is EvmValue.Bool -> v.value
        is EvmValue.Uint -> v.value != BigInteger.ZERO
        is EvmValue.Address -> !v.hex.equals(ZERO_ADDRESS, ignoreCase = true)
        is EvmValue.Str -> v.text.isNotEmpty()
        is EvmValue.Mapping -> v.entries.isNotEmpty()
    }

    private fun defaultValueForType(typeName: String): EvmValue {
        val t = typeName.trim()
        return when {
            t.startsWith("mapping(") -> EvmValue.Mapping()
            t == "bool" -> EvmValue.Bool(false)
            t.startsWith("address") -> EvmValue.Address(ZERO_ADDRESS)
            t == "string" -> EvmValue.Str("")
            else -> EvmValue.Uint(BigInteger.ZERO)
        }
    }

    private fun parseInputValue(typeName: String, raw: String): EvmValue {
        val t = typeName.trim()
        val s = raw.trim()
        return when {
            t == "bool" -> EvmValue.Bool(s.equals("true", true) || s == "1")
            t.startsWith("address") -> {
                val normalized = if (s.startsWith("0x")) s else if (s.isEmpty()) ZERO_ADDRESS else "0x$s"
                EvmValue.Address(normalized)
            }
            t == "string" -> EvmValue.Str(s)
            else -> EvmValue.Uint(Keccak256.parseNumeric(s))
        }
    }

    private fun normalizeKey(raw: String): String =
        if (raw.startsWith("0x") || raw.startsWith("0X")) raw.lowercase() else raw.trim()

    private fun nextTxHash(from: String, to: String, fn: String): String {
        txCounter++
        return Keccak256.hashHex("$chainId:$blockNumber:$txCounter:$from:$to:$fn")
    }

    private data class ExecContext(
        val state: MutableContractState,
        val sender: String,
        val valueWei: BigInteger,
        val trace: MutableList<EvmTraceStep>,
        val emitted: MutableList<EmittedEventLog>,
        var gas: Long = 0L,
        var stepGuard: Int = 0
    )

    class MutableContractState(
        val address: String,
        val contractName: String,
        val deployer: String,
        val deployedBlock: Long,
        val artifact: CompiledContractArtifact,
        var balanceWei: BigInteger,
        val deployTxHash: String,
        var deployGasUsed: Long,
        val vars: MutableMap<String, EvmValue> = linkedMapOf(),
        val enumValues: MutableMap<String, BigInteger> = linkedMapOf(),
        val rawSlots: MutableMap<String, String> = linkedMapOf()
    ) {
        fun rebuildRawSlots() {
            rawSlots.clear()
            for (slotInfo in artifact.storageLayout) {
                val v = vars[slotInfo.name] ?: continue
                if (!slotInfo.isMapping) {
                    val slotHex = "0x" + slotInfo.slot.toString(16).padStart(64, '0')
                    val encoded = Keccak256.abiEncodeValue(slotInfo.typeName, v.display())
                    rawSlots[slotHex] = Keccak256.toHex(encoded)
                } else if (v is EvmValue.Mapping) {
                    v.entries.forEach { (k, mv) ->
                        if (mv !is EvmValue.Mapping) {
                            val keyWord = if (k.startsWith("0x")) Keccak256.abiEncodeAddress(k) else Keccak256.abiEncodeUint256(Keccak256.parseNumeric(k))
                            val computedSlot = Keccak256.mappingSlot(keyWord, BigInteger.valueOf(slotInfo.slot.toLong()))
                            val slotHex = "0x" + computedSlot.toString(16).padStart(64, '0')
                            val valWord = Keccak256.abiEncodeUint256(Keccak256.parseNumeric(mv.display()))
                            rawSlots[slotHex] = Keccak256.toHex(valWord)
                        }
                    }
                }
            }
        }

        fun toSnapshot(): DeployedContractInstance = DeployedContractInstance(
            address = address,
            contractName = contractName,
            deployer = deployer,
            deployedBlock = deployedBlock,
            artifact = artifact,
            balanceWei = balanceWei,
            stateVars = vars.mapValues { (_, v) -> deepCopyValue(v) },
            rawSlots = rawSlots.toMap(),
            deployTxHash = deployTxHash,
            deployGasUsed = deployGasUsed
        )

        fun deepCopy(): MutableContractState = MutableContractState(
            address = address,
            contractName = contractName,
            deployer = deployer,
            deployedBlock = deployedBlock,
            artifact = artifact,
            balanceWei = balanceWei,
            deployTxHash = deployTxHash,
            deployGasUsed = deployGasUsed,
            vars = vars.mapValuesTo(linkedMapOf()) { (_, v) -> deepCopyValue(v) },
            enumValues = enumValues.toMutableMap(),
            rawSlots = rawSlots.toMutableMap()
        )

        private fun deepCopyValue(v: EvmValue): EvmValue = when (v) {
            is EvmValue.Mapping -> EvmValue.Mapping(v.entries.mapValuesTo(linkedMapOf()) { (_, inner) -> deepCopyValue(inner) })
            else -> v
        }
    }

    data class EvmSnapshot(
        val accounts: List<LocalAccount>,
        val contracts: Map<String, MutableContractState>,
        val logs: List<EmittedEventLog>,
        val blockNumber: Long,
        val blockTimestamp: Long,
        val txCounter: Long
    )

    companion object {
        const val ZERO_ADDRESS = "0x0000000000000000000000000000000000000000"
        val DEFAULT_DEV_ACCOUNTS = listOf(
            "Account #0 (Deployer)" to "0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266",
            "Account #1 (Alice)" to "0x70997970C51812dc3A010C7d01b50e0d17dc79C8",
            "Account #2 (Bob)" to "0x3C44CdDdB6a900fa2b585dd299e03d12FA4293BC",
            "Account #3 (Arbiter)" to "0x90F79bf6EB2c4f870365E785982E1f101E93b906",
            "Account #4 (Treasury)" to "0x15d34AAf54267DB7D7c367839AAf71A00a2C6A65"
        )
    }
}
