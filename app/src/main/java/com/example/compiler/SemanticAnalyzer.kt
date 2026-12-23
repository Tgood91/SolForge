package com.example.compiler

data class SemanticReport(
    val diagnostics: List<CompilerDiagnostic>,
    val storageLayouts: Map<String, List<StorageSlotInfo>>
)

class SemanticAnalyzer(private val settings: CompilerSettings) {

    fun analyze(unit: SourceUnit): SemanticReport {
        val diagnostics = mutableListOf<CompilerDiagnostic>()
        val storageLayouts = mutableMapOf<String, List<StorageSlotInfo>>()

        if (unit.spdxLicense.isNullOrBlank()) {
            diagnostics.add(
                CompilerDiagnostic(
                    severity = DiagnosticSeverity.WARNING,
                    code = "SOL201",
                    message = "SPDX license identifier not provided in source file.",
                    line = 1,
                    hint = "Add '// SPDX-License-Identifier: MIT' on line 1."
                )
            )
        }

        val pragma = unit.pragmaVersion
        if (pragma.isNullOrBlank()) {
            diagnostics.add(
                CompilerDiagnostic(
                    severity = DiagnosticSeverity.WARNING,
                    code = "SOL202",
                    message = "Missing 'pragma solidity' directive.",
                    line = 1,
                    hint = "Specify 'pragma solidity ^${settings.solcVersion};'."
                )
            )
        } else if (pragma.startsWith("^") || pragma.contains(">")) {
            diagnostics.add(
                CompilerDiagnostic(
                    severity = DiagnosticSeverity.INFO,
                    code = "SWC-103",
                    message = "Floating pragma '$pragma' detected. Consider locking to ${settings.solcVersion} for mainnet production.",
                    line = 2,
                    hint = "Use 'pragma solidity ${settings.solcVersion};' before production deployment."
                )
            )
        }

        if (unit.contracts.isEmpty()) {
            diagnostics.add(
                CompilerDiagnostic(
                    severity = DiagnosticSeverity.ERROR,
                    code = "SOL203",
                    message = "Source file does not declare any contract, interface, or library.",
                    line = 1
                )
            )
            return SemanticReport(diagnostics, storageLayouts)
        }

        val seenContracts = mutableSetOf<String>()
        for (contract in unit.contracts) {
            if (!seenContracts.add(contract.name)) {
                diagnostics.add(
                    CompilerDiagnostic(
                        severity = DiagnosticSeverity.ERROR,
                        code = "SOL204",
                        message = "Duplicate contract declaration '${contract.name}'.",
                        line = contract.line
                    )
                )
            }
            storageLayouts[contract.name] = allocateStorageLayout(contract)
            analyzeContract(contract, diagnostics)
        }

        return SemanticReport(diagnostics, storageLayouts)
    }

    /**
     * Implements Solidity's EVM 32-byte storage slot packing algorithm:
     * adjacent small value types (bool, address, uint8..uint128) pack into a single slot,
     * while mappings and 32-byte types occupy a fresh slot.
     */
    private fun allocateStorageLayout(contract: ContractDecl): List<StorageSlotInfo> {
        val layout = mutableListOf<StorageSlotInfo>()
        var currentSlot = 0
        var currentOffset = 0

        for (stateVar in contract.stateVars) {
            if (stateVar.isConstant || stateVar.isImmutable) continue
            val isMapping = stateVar.typeName.startsWith("mapping(")
            val byteSize = typeByteSize(stateVar.typeName)

            if (isMapping || byteSize >= 32) {
                if (currentOffset > 0) {
                    currentSlot++
                    currentOffset = 0
                }
                layout.add(
                    StorageSlotInfo(
                        name = stateVar.name,
                        typeName = stateVar.typeName,
                        slot = currentSlot,
                        byteOffset = 0,
                        byteSize = 32,
                        isMapping = isMapping
                    )
                )
                currentSlot++
                currentOffset = 0
            } else {
                if (currentOffset + byteSize > 32) {
                    currentSlot++
                    currentOffset = 0
                }
                layout.add(
                    StorageSlotInfo(
                        name = stateVar.name,
                        typeName = stateVar.typeName,
                        slot = currentSlot,
                        byteOffset = currentOffset,
                        byteSize = byteSize,
                        isMapping = false
                    )
                )
                currentOffset += byteSize
                if (currentOffset >= 32) {
                    currentSlot++
                    currentOffset = 0
                }
            }
        }
        return layout
    }

    private fun typeByteSize(typeName: String): Int {
        val t = typeName.trim()
        return when {
            t == "bool" || t == "uint8" || t == "int8" || t == "bytes1" -> 1
            t == "uint16" || t == "int16" || t == "bytes2" -> 2
            t == "uint32" || t == "int32" || t == "bytes4" -> 4
            t == "uint64" || t == "int64" || t == "bytes8" -> 8
            t == "uint128" || t == "int128" || t == "bytes16" -> 16
            t.startsWith("address") -> 20
            else -> 32
        }
    }

    private fun analyzeContract(contract: ContractDecl, diagnostics: MutableList<CompilerDiagnostic>) {
        val stateVarNames = mutableSetOf<String>()
        for (sv in contract.stateVars) {
            if (!stateVarNames.add(sv.name)) {
                diagnostics.add(
                    CompilerDiagnostic(
                        severity = DiagnosticSeverity.ERROR,
                        code = "SOL205",
                        message = "Duplicate state variable '${sv.name}' in contract '${contract.name}'.",
                        line = sv.line
                    )
                )
            }
        }

        val modifierNames = contract.modifiers.map { it.name }.toSet()
        val eventNames = contract.events.map { it.name }.toSet()
        val funcSigs = mutableSetOf<String>()

        for (fn in contract.functions) {
            val sig = fn.canonicalSignature()
            if (!fn.isReceive && !fn.isFallback && !funcSigs.add(sig)) {
                diagnostics.add(
                    CompilerDiagnostic(
                        severity = DiagnosticSeverity.ERROR,
                        code = "SOL206",
                        message = "Duplicate function signature '$sig' in contract '${contract.name}'.",
                        line = fn.line
                    )
                )
            }

            // Check modifiers exist
            for (modCall in fn.modifiers) {
                if (modCall.name !in modifierNames && contract.baseContracts.isEmpty()) {
                    diagnostics.add(
                        CompilerDiagnostic(
                            severity = DiagnosticSeverity.ERROR,
                            code = "SOL207",
                            message = "Undeclared modifier '${modCall.name}' on function '${fn.name}'.",
                            line = fn.line
                        )
                    )
                }
            }

            // Inspect function body for mutability, payable, tx.origin, emit, loops
            val ctx = BodyCheckContext(
                contractName = contract.name,
                functionName = fn.name,
                mutability = fn.mutability,
                stateVars = stateVarNames,
                events = eventNames,
                diagnostics = diagnostics
            )
            inspectStatements(fn.body, ctx)
        }

        contract.constructor?.let { ctor ->
            val ctx = BodyCheckContext(
                contractName = contract.name,
                functionName = "constructor",
                mutability = if (ctor.isPayable) "payable" else "nonpayable",
                stateVars = stateVarNames,
                events = eventNames,
                diagnostics = diagnostics
            )
            inspectStatements(ctor.body, ctx)
        }

        if (settings.evmVersion == "paris") {
            diagnostics.add(
                CompilerDiagnostic(
                    severity = DiagnosticSeverity.INFO,
                    code = "EVM001",
                    message = "Target EVM 'paris' omits PUSH0 (EIP-3855); emitting PUSH1 0x00 compatibility sequences.",
                    line = contract.line
                )
            )
        }
    }

    private data class BodyCheckContext(
        val contractName: String,
        val functionName: String,
        val mutability: String,
        val stateVars: Set<String>,
        val events: Set<String>,
        val diagnostics: MutableList<CompilerDiagnostic>
    )

    private fun inspectStatements(stmts: List<Stmt>, ctx: BodyCheckContext) {
        for (stmt in stmts) {
            when (stmt) {
                is Stmt.BlockStmt -> inspectStatements(stmt.statements, ctx)
                is Stmt.VarDeclStmt -> stmt.initializer?.let { inspectExpr(it, ctx) }
                is Stmt.AssignStmt -> {
                    checkStateWrite(stmt.target, stmt.line, ctx)
                    inspectExpr(stmt.target, ctx)
                    inspectExpr(stmt.value, ctx)
                }
                is Stmt.AugAssignStmt -> {
                    checkStateWrite(stmt.target, stmt.line, ctx)
                    inspectExpr(stmt.target, ctx)
                    inspectExpr(stmt.value, ctx)
                }
                is Stmt.ExprStmt -> {
                    if (stmt.expr is Expr.UnaryExpr && (stmt.expr.op == "++" || stmt.expr.op == "--")) {
                        checkStateWrite(stmt.expr.operand, stmt.line, ctx)
                    }
                    inspectExpr(stmt.expr, ctx)
                }
                is Stmt.IfStmt -> {
                    inspectExpr(stmt.condition, ctx)
                    inspectStatements(stmt.thenBranch, ctx)
                    inspectStatements(stmt.elseBranch, ctx)
                }
                is Stmt.WhileStmt -> {
                    ctx.diagnostics.add(
                        CompilerDiagnostic(
                            severity = DiagnosticSeverity.WARNING,
                            code = "GAS101",
                            message = "Unbounded while-loop in '${ctx.functionName}' may exceed block gas limit.",
                            line = stmt.line,
                            hint = "Bound loop iterations or use pull-over-push patterns."
                        )
                    )
                    inspectExpr(stmt.condition, ctx)
                    inspectStatements(stmt.body, ctx)
                }
                is Stmt.ForStmt -> {
                    stmt.init?.let { inspectStatements(listOf(it), ctx) }
                    stmt.condition?.let { inspectExpr(it, ctx) }
                    stmt.update?.let { inspectStatements(listOf(it), ctx) }
                    inspectStatements(stmt.body, ctx)
                }
                is Stmt.ReturnStmt -> stmt.values.forEach { inspectExpr(it, ctx) }
                is Stmt.RequireStmt -> {
                    inspectExpr(stmt.condition, ctx)
                    stmt.reason?.let { inspectExpr(it, ctx) }
                }
                is Stmt.AssertStmt -> inspectExpr(stmt.condition, ctx)
                is Stmt.RevertStmt -> stmt.reason?.let { inspectExpr(it, ctx) }
                is Stmt.EmitStmt -> {
                    if (ctx.mutability == "view" || ctx.mutability == "pure") {
                        ctx.diagnostics.add(
                            CompilerDiagnostic(
                                severity = DiagnosticSeverity.ERROR,
                                code = "SOL210",
                                message = "Cannot emit event '${stmt.eventName}' inside a '${ctx.mutability}' function.",
                                line = stmt.line
                            )
                        )
                    }
                    if (stmt.eventName !in ctx.events) {
                        ctx.diagnostics.add(
                            CompilerDiagnostic(
                                severity = DiagnosticSeverity.WARNING,
                                code = "SOL211",
                                message = "Event '${stmt.eventName}' is not declared in '${ctx.contractName}'.",
                                line = stmt.line
                            )
                        )
                    }
                    stmt.args.forEach { inspectExpr(it, ctx) }
                }
                is Stmt.DeleteStmt -> {
                    checkStateWrite(stmt.target, stmt.line, ctx)
                    inspectExpr(stmt.target, ctx)
                }
                is Stmt.PlaceholderStmt -> {}
            }
        }
    }

    private fun checkStateWrite(target: Expr, line: Int, ctx: BodyCheckContext) {
        val rootName = rootIdentifier(target)
        if (rootName != null && rootName in ctx.stateVars && (ctx.mutability == "view" || ctx.mutability == "pure")) {
            ctx.diagnostics.add(
                CompilerDiagnostic(
                    severity = DiagnosticSeverity.ERROR,
                    code = "SOL208",
                    message = "Function '${ctx.functionName}' is declared '${ctx.mutability}' but modifies state variable '$rootName'.",
                    line = line,
                    hint = "Remove '${ctx.mutability}' mutability specifier from '${ctx.functionName}'."
                )
            )
        }
    }

    private fun rootIdentifier(expr: Expr): String? = when (expr) {
        is Expr.Identifier -> expr.name
        is Expr.IndexAccess -> rootIdentifier(expr.target)
        is Expr.MemberAccess -> rootIdentifier(expr.target)
        else -> null
    }

    private fun inspectExpr(expr: Expr, ctx: BodyCheckContext) {
        when (expr) {
            is Expr.MemberAccess -> {
                if (expr.target is Expr.Identifier && expr.target.name == "tx" && expr.member == "origin") {
                    ctx.diagnostics.add(
                        CompilerDiagnostic(
                            severity = DiagnosticSeverity.WARNING,
                            code = "SWC-115",
                            message = "Avoid using 'tx.origin' for authorization; vulnerable to phishing contract attacks.",
                            line = expr.line,
                            hint = "Use 'msg.sender' instead of 'tx.origin'."
                        )
                    )
                }
                if (expr.target is Expr.Identifier && expr.target.name == "msg" && expr.member == "value" && ctx.mutability != "payable") {
                    ctx.diagnostics.add(
                        CompilerDiagnostic(
                            severity = DiagnosticSeverity.ERROR,
                            code = "SOL209",
                            message = "'msg.value' can only be used in 'payable' functions (used in '${ctx.functionName}').",
                            line = expr.line,
                            hint = "Add the 'payable' modifier to '${ctx.functionName}'."
                        )
                    )
                }
                inspectExpr(expr.target, ctx)
            }
            is Expr.Identifier -> {
                if (ctx.mutability == "pure" && expr.name in ctx.stateVars) {
                    ctx.diagnostics.add(
                        CompilerDiagnostic(
                            severity = DiagnosticSeverity.ERROR,
                            code = "SOL212",
                            message = "Function '${ctx.functionName}' is declared 'pure' but reads state variable '${expr.name}'.",
                            line = expr.line,
                            hint = "Change function mutability from 'pure' to 'view'."
                        )
                    )
                }
            }
            is Expr.IndexAccess -> {
                inspectExpr(expr.target, ctx)
                inspectExpr(expr.index, ctx)
            }
            is Expr.UnaryExpr -> inspectExpr(expr.operand, ctx)
            is Expr.BinaryExpr -> {
                inspectExpr(expr.left, ctx)
                inspectExpr(expr.right, ctx)
            }
            is Expr.TernaryExpr -> {
                inspectExpr(expr.condition, ctx)
                inspectExpr(expr.thenExpr, ctx)
                inspectExpr(expr.elseExpr, ctx)
            }
            is Expr.CallExpr -> {
                inspectExpr(expr.callee, ctx)
                expr.args.forEach { inspectExpr(it, ctx) }
            }
            is Expr.NewExpr -> expr.args.forEach { inspectExpr(it, ctx) }
            else -> {}
        }
    }
}
