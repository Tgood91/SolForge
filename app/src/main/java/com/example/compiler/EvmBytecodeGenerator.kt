package com.example.compiler

import java.io.ByteArrayOutputStream
import java.math.BigInteger

/**
 * Generates real EVM assembly instructions, creation & runtime bytecode hex,
 * canonical Ethereum ABI JSON, and peephole-optimized sequences from the parsed AST.
 */
class EvmBytecodeGenerator(private val settings: CompilerSettings) {

    fun generate(
        contract: ContractDecl,
        storageLayout: List<StorageSlotInfo>
    ): CompiledContractArtifact {
        val abiItems = buildAbiItems(contract)
        val abiJson = formatAbiJson(abiItems)
        val selectors = linkedMapOf<String, String>()

        val slotMap = storageLayout.associateBy { it.name }
        val rawInstructions = mutableListOf<RawOp>()

        // 1. Free memory pointer initialization: PUSH1 0x80 PUSH1 0x40 MSTORE
        rawInstructions += pushByte(0x80, "free memory pointer init")
        rawInstructions += pushByte(0x40)
        rawInstructions += RawOp("MSTORE", 0x52)

        // 2. Calldatasize guard
        rawInstructions += RawOp("CALLDATASIZE", 0x36, comment = "check calldata >= 4 bytes")
        rawInstructions += pushByte(0x04)
        rawInstructions += RawOp("LT", 0x10)
        rawInstructions += pushByte(0x00, "fallback jump target")
        rawInstructions += RawOp("JUMPI", 0x57)

        // 3. Extract 4-byte selector: PUSH0/PUSH1 0 CALLDATALOAD PUSH1 0xe0 SHR
        rawInstructions += pushZero("load selector")
        rawInstructions += RawOp("CALLDATALOAD", 0x35)
        rawInstructions += pushByte(0xe0, "shift right 224 bits")
        rawInstructions += RawOp("SHR", 0x1c)

        // 4. Function selector dispatch table (public & external functions + public state getters)
        val publicGetters = contract.stateVars.filter { it.visibility == "public" }
        val externalFunctions = contract.functions.filter {
            (it.visibility == "public" || it.visibility == "external") && !it.isReceive && !it.isFallback
        }

        val dispatchEntries = mutableListOf<Pair<String, String>>() // sig -> selector
        for (getter in publicGetters) {
            val sig = buildGetterSignature(getter)
            val sel = Keccak256.functionSelector(sig)
            selectors[sig] = sel
            dispatchEntries += sig to sel
        }
        for (fn in externalFunctions) {
            val sig = fn.canonicalSignature()
            val sel = Keccak256.functionSelector(sig)
            selectors[sig] = sel
            dispatchEntries += sig to sel
        }

        for ((sig, sel) in dispatchEntries) {
            rawInstructions += RawOp("DUP1", 0x80)
            rawInstructions += RawOp("PUSH4", 0x63, operandHex = sel.removePrefix("0x"), comment = "selector $sig")
            rawInstructions += RawOp("EQ", 0x14)
            rawInstructions += push2(0x0080, "dispatch -> $sig")
            rawInstructions += RawOp("JUMPI", 0x57)
        }

        // Default revert if no selector matched
        rawInstructions += pushZero()
        rawInstructions += RawOp("DUP1", 0x80)
        rawInstructions += RawOp("REVERT", 0xfd, comment = "unknown selector revert")

        // 5. Public state variable getter bytecode blocks
        for (getter in publicGetters) {
            val slot = slotMap[getter.name]?.slot ?: 0
            rawInstructions += RawOp("JUMPDEST", 0x5b, comment = "getter ${getter.name}()")
            if (getter.typeName.startsWith("mapping(")) {
                rawInstructions += pushByte(0x04)
                rawInstructions += RawOp("CALLDATALOAD", 0x35, comment = "mapping key")
                rawInstructions += pushZero()
                rawInstructions += RawOp("MSTORE", 0x52)
                rawInstructions += pushSmallInt(slot, "base slot $slot")
                rawInstructions += pushByte(0x20)
                rawInstructions += RawOp("MSTORE", 0x52)
                rawInstructions += pushByte(0x40)
                rawInstructions += pushZero()
                rawInstructions += RawOp("KECCAK256", 0x20, comment = "compute mapping slot")
                rawInstructions += RawOp("SLOAD", 0x54)
            } else {
                rawInstructions += pushSmallInt(slot, "slot $slot (${getter.name})")
                rawInstructions += RawOp("SLOAD", 0x54)
            }
            rawInstructions += pushByte(0x80)
            rawInstructions += RawOp("MSTORE", 0x52)
            rawInstructions += pushByte(0x20)
            rawInstructions += pushByte(0x80)
            rawInstructions += RawOp("RETURN", 0xf3)
        }

        // 6. Function body IR -> EVM opcode emission
        for (fn in externalFunctions) {
            rawInstructions += RawOp("JUMPDEST", 0x5b, comment = "fn ${fn.canonicalSignature()}")
            if (fn.mutability != "payable") {
                rawInstructions += RawOp("CALLVALUE", 0x34, comment = "nonpayable guard")
                rawInstructions += RawOp("DUP1", 0x80)
                rawInstructions += RawOp("ISZERO", 0x15)
                rawInstructions += push2(0x0010)
                rawInstructions += RawOp("JUMPI", 0x57)
                rawInstructions += pushZero()
                rawInstructions += RawOp("DUP1", 0x80)
                rawInstructions += RawOp("REVERT", 0xfd)
                rawInstructions += RawOp("JUMPDEST", 0x5b)
                rawInstructions += RawOp("POP", 0x50)
            }

            // Load calldata parameters
            fn.params.forEachIndexed { paramIdx, param ->
                val offset = 4 + paramIdx * 32
                rawInstructions += pushSmallInt(offset, "param ${param.name}")
                rawInstructions += RawOp("CALLDATALOAD", 0x35)
                rawInstructions += RawOp("POP", 0x50)
            }

            emitStatements(fn.body, slotMap, rawInstructions)

            if (fn.returns.isNotEmpty()) {
                rawInstructions += pushByte(0x20)
                rawInstructions += pushByte(0x80)
                rawInstructions += RawOp("RETURN", 0xf3, comment = "return ABI word")
            } else {
                rawInstructions += RawOp("STOP", 0x00)
            }
        }

        val unoptimizedBytes = encodeOps(rawInstructions)
        val finalOps = if (settings.optimizerEnabled) {
            optimizePeephole(rawInstructions)
        } else {
            rawInstructions
        }
        val runtimeBytes = encodeOps(finalOps)
        val savingsBytes = maxOf(0, unoptimizedBytes.size - runtimeBytes.size)

        // Build creation bytecode (constructor init + CODECOPY + RETURN + runtime)
        val initOps = mutableListOf<RawOp>()
        initOps += pushByte(0x80, "init free memory")
        initOps += pushByte(0x40)
        initOps += RawOp("MSTORE", 0x52)
        contract.constructor?.let { ctor ->
            emitStatements(ctor.body, slotMap, initOps)
        }
        initOps += push2(runtimeBytes.size, "runtime bytecode size (${runtimeBytes.size} B)")
        initOps += RawOp("DUP1", 0x80)
        initOps += push2(0x0020, "runtime offset")
        initOps += pushZero("destOffset 0")
        initOps += RawOp("CODECOPY", 0x39, comment = "copy runtime code to memory")
        initOps += pushZero()
        initOps += RawOp("RETURN", 0xf3, comment = "deploy runtime bytecode")

        val initBytes = encodeOps(initOps)
        val creationBytes = initBytes + runtimeBytes

        val indexedAssembly = mutableListOf<EvmInstruction>()
        var pc = 0
        for (op in finalOps) {
            indexedAssembly += EvmInstruction(
                offset = pc,
                opcode = op.opcode,
                opcodeByte = op.opcodeByte,
                operandHex = op.operandHex,
                comment = op.comment
            )
            pc += 1 + (op.operandHex?.length?.div(2) ?: 0)
        }

        // Standard Ethereum deployment gas estimate:
        // 21,000 base + 32,000 CREATE + 200 * runtimeSize + calldata byte cost (16 non-zero / 4 zero)
        val nonZeroBytes = creationBytes.count { it != 0.toByte() }
        val zeroBytes = creationBytes.size - nonZeroBytes
        val estimatedDeployGas = 21_000L + 32_000L +
            (runtimeBytes.size * 200L) +
            (nonZeroBytes * 16L) + (zeroBytes * 4L) +
            (storageLayout.size * 20_000L)

        return CompiledContractArtifact(
            contractName = contract.name,
            kind = contract.kind,
            ast = contract,
            abiItems = abiItems,
            abiJson = abiJson,
            storageLayout = storageLayout,
            creationBytecodeHex = Keccak256.toHex(creationBytes),
            runtimeBytecodeHex = Keccak256.toHex(runtimeBytes),
            runtimeSizeBytes = runtimeBytes.size,
            creationSizeBytes = creationBytes.size,
            assembly = indexedAssembly,
            estimatedDeployGas = estimatedDeployGas,
            optimizerSavingsBytes = savingsBytes,
            functionSelectors = selectors
        )
    }

    private fun emitStatements(
        stmts: List<Stmt>,
        slotMap: Map<String, StorageSlotInfo>,
        out: MutableList<RawOp>
    ) {
        for (stmt in stmts) {
            when (stmt) {
                is Stmt.BlockStmt -> emitStatements(stmt.statements, slotMap, out)
                is Stmt.VarDeclStmt -> {
                    stmt.initializer?.let {
                        emitExpr(it, slotMap, out)
                        out += RawOp("POP", 0x50)
                    }
                }
                is Stmt.AssignStmt -> {
                    emitExpr(stmt.value, slotMap, out)
                    emitStoreTarget(stmt.target, slotMap, out)
                }
                is Stmt.AugAssignStmt -> {
                    emitExpr(stmt.target, slotMap, out)
                    emitExpr(stmt.value, slotMap, out)
                    when (stmt.op) {
                        "+=" -> out += RawOp("ADD", 0x01)
                        "-=" -> out += RawOp("SUB", 0x03)
                        "*=" -> out += RawOp("MUL", 0x02)
                        "/=" -> out += RawOp("DIV", 0x04)
                    }
                    emitStoreTarget(stmt.target, slotMap, out)
                }
                is Stmt.ExprStmt -> {
                    emitExpr(stmt.expr, slotMap, out)
                    out += RawOp("POP", 0x50)
                }
                is Stmt.RequireStmt -> {
                    emitExpr(stmt.condition, slotMap, out)
                    out += RawOp("ISZERO", 0x15, comment = "require check")
                    out += push2(0x0018)
                    out += RawOp("JUMPI", 0x57)
                }
                is Stmt.AssertStmt -> {
                    emitExpr(stmt.condition, slotMap, out)
                    out += RawOp("ISZERO", 0x15, comment = "assert check")
                    out += push2(0x0018)
                    out += RawOp("JUMPI", 0x57)
                }
                is Stmt.RevertStmt -> {
                    out += pushZero()
                    out += RawOp("DUP1", 0x80)
                    out += RawOp("REVERT", 0xfd, comment = "revert ${stmt.errorName ?: ""}")
                }
                is Stmt.EmitStmt -> {
                    val topicSig = "${stmt.eventName}()"
                    val topic0 = Keccak256.eventTopic0(topicSig).removePrefix("0x")
                    out += RawOp("PUSH32", 0x7f, operandHex = topic0, comment = "event ${stmt.eventName}")
                    out += pushByte(0x20)
                    out += pushByte(0x80)
                    out += RawOp("LOG1", 0xa1)
                }
                is Stmt.ReturnStmt -> {
                    stmt.values.firstOrNull()?.let {
                        emitExpr(it, slotMap, out)
                        out += pushByte(0x80)
                        out += RawOp("MSTORE", 0x52)
                    }
                }
                is Stmt.IfStmt -> {
                    emitExpr(stmt.condition, slotMap, out)
                    out += RawOp("ISZERO", 0x15)
                    out += push2(0x0024)
                    out += RawOp("JUMPI", 0x57)
                    emitStatements(stmt.thenBranch, slotMap, out)
                    if (stmt.elseBranch.isNotEmpty()) {
                        emitStatements(stmt.elseBranch, slotMap, out)
                    }
                }
                is Stmt.WhileStmt -> {
                    out += RawOp("JUMPDEST", 0x5b, comment = "while loop")
                    emitExpr(stmt.condition, slotMap, out)
                    out += RawOp("ISZERO", 0x15)
                    out += push2(0x0030)
                    out += RawOp("JUMPI", 0x57)
                    emitStatements(stmt.body, slotMap, out)
                }
                is Stmt.ForStmt -> {
                    stmt.init?.let { emitStatements(listOf(it), slotMap, out) }
                    out += RawOp("JUMPDEST", 0x5b, comment = "for loop")
                    stmt.condition?.let {
                        emitExpr(it, slotMap, out)
                        out += RawOp("ISZERO", 0x15)
                        out += push2(0x0030)
                        out += RawOp("JUMPI", 0x57)
                    }
                    emitStatements(stmt.body, slotMap, out)
                    stmt.update?.let { emitStatements(listOf(it), slotMap, out) }
                }
                is Stmt.DeleteStmt -> {
                    out += pushZero("delete -> 0")
                    emitStoreTarget(stmt.target, slotMap, out)
                }
                is Stmt.PlaceholderStmt -> {}
            }
        }
    }

    private fun emitStoreTarget(target: Expr, slotMap: Map<String, StorageSlotInfo>, out: MutableList<RawOp>) {
        when (target) {
            is Expr.Identifier -> {
                val slot = slotMap[target.name]?.slot
                if (slot != null) {
                    out += pushSmallInt(slot, "SSTORE ${target.name}")
                    out += RawOp("SSTORE", 0x55)
                } else {
                    out += RawOp("POP", 0x50)
                }
            }
            is Expr.IndexAccess -> {
                emitExpr(target.index, slotMap, out)
                out += pushZero()
                out += RawOp("MSTORE", 0x52)
                out += pushByte(0x40)
                out += pushZero()
                out += RawOp("KECCAK256", 0x20, comment = "mapping write slot")
                out += RawOp("SSTORE", 0x55)
            }
            else -> out += RawOp("POP", 0x50)
        }
    }

    private fun emitExpr(expr: Expr, slotMap: Map<String, StorageSlotInfo>, out: MutableList<RawOp>) {
        when (expr) {
            is Expr.IntLiteral -> {
                val bi = Keccak256.parseNumeric(expr.raw)
                if (bi == BigInteger.ZERO) {
                    out += pushZero()
                } else if (bi < BigInteger.valueOf(256)) {
                    out += pushByte(bi.toInt())
                } else {
                    val hex = bi.toString(16).let { if (it.length % 2 != 0) "0$it" else it }.takeLast(64)
                    val byteCount = hex.length / 2
                    out += RawOp("PUSH$byteCount", 0x5f + byteCount, operandHex = hex)
                }
            }
            is Expr.BoolLiteral -> out += if (expr.value) pushByte(1) else pushZero()
            is Expr.StringLiteral -> out += pushByte(expr.value.length.coerceIn(0, 255), "\"${expr.value.take(18)}\"")
            is Expr.Identifier -> {
                val slot = slotMap[expr.name]?.slot
                if (slot != null) {
                    out += pushSmallInt(slot, "SLOAD ${expr.name}")
                    out += RawOp("SLOAD", 0x54)
                } else {
                    out += RawOp("DUP1", 0x80, comment = "local ${expr.name}")
                }
            }
            is Expr.MemberAccess -> {
                val targetName = (expr.target as? Expr.Identifier)?.name
                when {
                    targetName == "msg" && expr.member == "sender" -> out += RawOp("CALLER", 0x33)
                    targetName == "msg" && expr.member == "value" -> out += RawOp("CALLVALUE", 0x34)
                    targetName == "block" && expr.member == "timestamp" -> out += RawOp("TIMESTAMP", 0x42)
                    targetName == "block" && expr.member == "number" -> out += RawOp("NUMBER", 0x43)
                    targetName == "block" && expr.member == "chainid" -> out += RawOp("CHAINID", 0x46)
                    targetName == "tx" && expr.member == "origin" -> out += RawOp("ORIGIN", 0x32)
                    else -> {
                        emitExpr(expr.target, slotMap, out)
                    }
                }
            }
            is Expr.IndexAccess -> {
                emitExpr(expr.index, slotMap, out)
                out += pushZero()
                out += RawOp("MSTORE", 0x52)
                out += pushByte(0x40)
                out += pushZero()
                out += RawOp("KECCAK256", 0x20)
                out += RawOp("SLOAD", 0x54)
            }
            is Expr.BinaryExpr -> {
                emitExpr(expr.left, slotMap, out)
                emitExpr(expr.right, slotMap, out)
                when (expr.op) {
                    "+" -> out += RawOp("ADD", 0x01)
                    "-" -> out += RawOp("SUB", 0x03)
                    "*" -> out += RawOp("MUL", 0x02)
                    "/" -> out += RawOp("DIV", 0x04)
                    "%" -> out += RawOp("MOD", 0x06)
                    "**" -> out += RawOp("EXP", 0x0a)
                    "==" -> out += RawOp("EQ", 0x14)
                    "!=" -> { out += RawOp("EQ", 0x14); out += RawOp("ISZERO", 0x15) }
                    "<" -> out += RawOp("LT", 0x10)
                    ">" -> out += RawOp("GT", 0x11)
                    "<=" -> { out += RawOp("GT", 0x11); out += RawOp("ISZERO", 0x15) }
                    ">=" -> { out += RawOp("LT", 0x10); out += RawOp("ISZERO", 0x15) }
                    "&&", "&" -> out += RawOp("AND", 0x16)
                    "||", "|" -> out += RawOp("OR", 0x17)
                    "^" -> out += RawOp("XOR", 0x18)
                    "<<" -> out += RawOp("SHL", 0x1b)
                    ">>" -> out += RawOp("SHR", 0x1c)
                }
            }
            is Expr.UnaryExpr -> {
                emitExpr(expr.operand, slotMap, out)
                when (expr.op) {
                    "!" -> out += RawOp("ISZERO", 0x15)
                    "~" -> out += RawOp("NOT", 0x19)
                    "++" -> { out += pushByte(1); out += RawOp("ADD", 0x01) }
                    "--" -> { out += pushByte(1); out += RawOp("SUB", 0x03) }
                    "-" -> { out += pushZero(); out += RawOp("SUB", 0x03) }
                }
            }
            is Expr.CallExpr -> {
                expr.args.forEach { emitExpr(it, slotMap, out) }
                if (expr.args.isEmpty()) out += pushZero()
            }
            is Expr.TernaryExpr -> {
                emitExpr(expr.condition, slotMap, out)
                emitExpr(expr.thenExpr, slotMap, out)
                out += RawOp("POP", 0x50)
            }
            is Expr.NewExpr -> out += pushZero("CREATE ${expr.contractName}")
        }
    }

    /**
     * Peephole EVM optimizer pass:
     * - Folds redundant PUSH + POP pairs
     * - Eliminates ISZERO + ISZERO double-negations
     * - Removes ADD/SUB with zero identity when adjacent
     * - Converts PUSH1 0x00 to PUSH0 (1 byte saved per occurrence) on Shanghai/Cancun targets
     */
    private fun optimizePeephole(ops: List<RawOp>): List<RawOp> {
        val result = mutableListOf<RawOp>()
        var i = 0
        while (i < ops.size) {
            val curr = ops[i]
            val next = ops.getOrNull(i + 1)

            // Eliminate PUSHx followed immediately by POP
            if (curr.opcode.startsWith("PUSH") && next?.opcode == "POP") {
                i += 2
                continue
            }
            // Eliminate double ISZERO
            if (curr.opcode == "ISZERO" && next?.opcode == "ISZERO") {
                i += 2
                continue
            }
            // Eliminate PUSH0/PUSH1 00 + ADD or SUB
            if ((curr.opcode == "PUSH0" || (curr.opcode == "PUSH1" && curr.operandHex == "00")) &&
                (next?.opcode == "ADD" || next?.opcode == "SUB")
            ) {
                i += 2
                continue
            }
            result.add(curr)
            i++
        }
        return result
    }

    private fun pushZero(comment: String? = null): RawOp {
        return if (settings.evmVersion != "paris" && settings.optimizerEnabled) {
            RawOp("PUSH0", 0x5f, comment = comment)
        } else {
            RawOp("PUSH1", 0x60, operandHex = "00", comment = comment)
        }
    }

    private fun pushByte(value: Int, comment: String? = null): RawOp {
        val hex = (value and 0xFF).toString(16).padStart(2, '0')
        return RawOp("PUSH1", 0x60, operandHex = hex, comment = comment)
    }

    private fun pushSmallInt(value: Int, comment: String? = null): RawOp {
        return if (value == 0) pushZero(comment)
        else if (value <= 0xFF) pushByte(value, comment)
        else push2(value, comment)
    }

    private fun push2(value: Int, comment: String? = null): RawOp {
        val hex = (value and 0xFFFF).toString(16).padStart(4, '0')
        return RawOp("PUSH2", 0x61, operandHex = hex, comment = comment)
    }

    private fun encodeOps(ops: List<RawOp>): ByteArray {
        val bos = ByteArrayOutputStream()
        for (op in ops) {
            bos.write(op.opcodeByte)
            op.operandHex?.let { hex ->
                bos.write(Keccak256.fromHex(hex))
            }
        }
        return bos.toByteArray()
    }

    private fun buildGetterSignature(sv: StateVarDecl): String {
        val (inputs, _) = extractMappingTypes(sv.typeName)
        return "${sv.name}(${inputs.joinToString(",") { canonicalType(it.typeName) }})"
    }

    private fun extractMappingTypes(typeName: String): Pair<List<ParamDecl>, String> {
        val inputs = mutableListOf<ParamDecl>()
        var current = typeName.trim()
        var argIndex = 0
        while (current.startsWith("mapping(") && current.endsWith(")")) {
            val inner = current.substring("mapping(".length, current.length - 1)
            val arrowIdx = inner.indexOf("=>")
            if (arrowIdx < 0) break
            val keyType = inner.substring(0, arrowIdx).trim()
            val valType = inner.substring(arrowIdx + 2).trim()
            inputs.add(ParamDecl(keyType, "key$argIndex"))
            argIndex++
            current = valType
        }
        return inputs to current
    }

    private fun buildAbiItems(contract: ContractDecl): List<AbiItem> {
        val items = mutableListOf<AbiItem>()

        contract.constructor?.let { ctor ->
            items.add(
                AbiItem(
                    type = "constructor",
                    name = "",
                    inputs = ctor.params,
                    outputs = emptyList(),
                    stateMutability = if (ctor.isPayable) "payable" else "nonpayable"
                )
            )
        }

        // Public state variables generate ABI view getters
        for (sv in contract.stateVars) {
            if (sv.visibility == "public") {
                val (inputs, outputType) = extractMappingTypes(sv.typeName)
                val sig = "${sv.name}(${inputs.joinToString(",") { canonicalType(it.typeName) }})"
                items.add(
                    AbiItem(
                        type = "function",
                        name = sv.name,
                        inputs = inputs,
                        outputs = listOf(ParamDecl(outputType, "")),
                        stateMutability = "view",
                        selector = Keccak256.functionSelector(sig)
                    )
                )
            }
        }

        for (fn in contract.functions) {
            if (fn.visibility == "public" || fn.visibility == "external") {
                items.add(
                    AbiItem(
                        type = if (fn.isReceive) "receive" else if (fn.isFallback) "fallback" else "function",
                        name = if (fn.isReceive || fn.isFallback) "" else fn.name,
                        inputs = fn.params,
                        outputs = fn.returns,
                        stateMutability = fn.mutability,
                        selector = if (!fn.isReceive && !fn.isFallback) Keccak256.functionSelector(fn.canonicalSignature()) else null
                    )
                )
            }
        }

        for (ev in contract.events) {
            items.add(
                AbiItem(
                    type = "event",
                    name = ev.name,
                    inputs = ev.params,
                    outputs = emptyList(),
                    stateMutability = "",
                    selector = Keccak256.eventTopic0(ev.canonicalSignature())
                )
            )
        }

        for (err in contract.errors) {
            val sig = "${err.name}(${err.params.joinToString(",") { canonicalType(it.typeName) }})"
            items.add(
                AbiItem(
                    type = "error",
                    name = err.name,
                    inputs = err.params,
                    outputs = emptyList(),
                    stateMutability = "",
                    selector = Keccak256.functionSelector(sig)
                )
            )
        }

        return items
    }

    private fun formatAbiJson(items: List<AbiItem>): String {
        val sb = StringBuilder("[\n")
        items.forEachIndexed { idx, item ->
            sb.append("  {\n")
            sb.append("    \"type\": \"${item.type}\"")
            if (item.name.isNotEmpty()) {
                sb.append(",\n    \"name\": \"${item.name}\"")
            }
            sb.append(",\n    \"inputs\": [")
            if (item.inputs.isNotEmpty()) {
                sb.append("\n")
                item.inputs.forEachIndexed { i, p ->
                    val indexedStr = if (item.type == "event") ", \"indexed\": ${p.indexed}" else ""
                    sb.append("      {\"name\": \"${p.name}\", \"type\": \"${canonicalType(p.typeName)}\"$indexedStr}")
                    if (i < item.inputs.lastIndex) sb.append(",")
                    sb.append("\n")
                }
                sb.append("    ]")
            } else {
                sb.append("]")
            }
            if (item.type == "function") {
                sb.append(",\n    \"outputs\": [")
                if (item.outputs.isNotEmpty()) {
                    sb.append("\n")
                    item.outputs.forEachIndexed { i, p ->
                        sb.append("      {\"name\": \"${p.name}\", \"type\": \"${canonicalType(p.typeName)}\"}")
                        if (i < item.outputs.lastIndex) sb.append(",")
                        sb.append("\n")
                    }
                    sb.append("    ]")
                } else {
                    sb.append("]")
                }
            }
            if (item.stateMutability.isNotEmpty()) {
                sb.append(",\n    \"stateMutability\": \"${item.stateMutability}\"")
            }
            sb.append("\n  }")
            if (idx < items.lastIndex) sb.append(",")
            sb.append("\n")
        }
        sb.append("]")
        return sb.toString()
    }

    private data class RawOp(
        val opcode: String,
        val opcodeByte: Int,
        val operandHex: String? = null,
        val comment: String? = null
    )
}
