package com.example.compiler

enum class DiagnosticSeverity { ERROR, WARNING, INFO }

data class CompilerDiagnostic(
    val severity: DiagnosticSeverity,
    val code: String,
    val message: String,
    val line: Int,
    val column: Int = 1,
    val hint: String? = null
)

data class CompilerSettings(
    val solcVersion: String = "0.8.28",
    val evmVersion: String = "cancun",
    val optimizerEnabled: Boolean = true,
    val optimizerRuns: Int = 200,
    val viaIr: Boolean = false,
    val soladyEnabled: Boolean = true,
    val soladyVersion: String = "0.1.12",
    val openZeppelinEnabled: Boolean = true,
    val openZeppelinVersion: String = "5.1.0"
)

enum class ContractKind { CONTRACT, INTERFACE, LIBRARY, ABSTRACT_CONTRACT }

data class SourceUnit(
    val fileName: String,
    val spdxLicense: String?,
    val pragmaVersion: String?,
    val imports: List<String>,
    val contracts: List<ContractDecl>
)

data class ContractDecl(
    val kind: ContractKind,
    val name: String,
    val baseContracts: List<String>,
    val stateVars: List<StateVarDecl>,
    val structs: List<StructDecl>,
    val enums: List<EnumDecl>,
    val events: List<EventDecl>,
    val errors: List<ErrorDecl>,
    val modifiers: List<ModifierDecl>,
    val constructor: ConstructorDecl?,
    val functions: List<FunctionDecl>,
    val line: Int
)

data class ParamDecl(
    val typeName: String,
    val name: String,
    val indexed: Boolean = false,
    val dataLocation: String? = null
)

data class StateVarDecl(
    val typeName: String,
    val name: String,
    val visibility: String,
    val isConstant: Boolean,
    val isImmutable: Boolean,
    val initializer: Expr?,
    val line: Int
)

data class StructDecl(
    val name: String,
    val fields: List<ParamDecl>,
    val line: Int
)

data class EnumDecl(
    val name: String,
    val values: List<String>,
    val line: Int
)

data class EventDecl(
    val name: String,
    val params: List<ParamDecl>,
    val line: Int
) {
    fun canonicalSignature(): String = "$name(${params.joinToString(",") { canonicalType(it.typeName) }})"
}

data class ErrorDecl(
    val name: String,
    val params: List<ParamDecl>,
    val line: Int
)

data class ModifierDecl(
    val name: String,
    val params: List<ParamDecl>,
    val body: List<Stmt>,
    val line: Int
)

data class ConstructorDecl(
    val params: List<ParamDecl>,
    val isPayable: Boolean,
    val body: List<Stmt>,
    val line: Int
)

data class FunctionDecl(
    val name: String,
    val params: List<ParamDecl>,
    val visibility: String,
    val mutability: String, // "pure", "view", "payable", "nonpayable"
    val modifiers: List<ModifierCall>,
    val returns: List<ParamDecl>,
    val body: List<Stmt>,
    val isReceive: Boolean = false,
    val isFallback: Boolean = false,
    val line: Int
) {
    fun canonicalSignature(): String = "$name(${params.joinToString(",") { canonicalType(it.typeName) }})"
}

data class ModifierCall(val name: String, val args: List<Expr>)

sealed class Stmt(open val line: Int) {
    data class BlockStmt(val statements: List<Stmt>, override val line: Int) : Stmt(line)
    data class VarDeclStmt(val typeName: String, val name: String, val initializer: Expr?, override val line: Int) : Stmt(line)
    data class AssignStmt(val target: Expr, val value: Expr, override val line: Int) : Stmt(line)
    data class AugAssignStmt(val target: Expr, val op: String, val value: Expr, override val line: Int) : Stmt(line)
    data class ExprStmt(val expr: Expr, override val line: Int) : Stmt(line)
    data class IfStmt(val condition: Expr, val thenBranch: List<Stmt>, val elseBranch: List<Stmt>, override val line: Int) : Stmt(line)
    data class WhileStmt(val condition: Expr, val body: List<Stmt>, override val line: Int) : Stmt(line)
    data class ForStmt(val init: Stmt?, val condition: Expr?, val update: Stmt?, val body: List<Stmt>, override val line: Int) : Stmt(line)
    data class ReturnStmt(val values: List<Expr>, override val line: Int) : Stmt(line)
    data class RequireStmt(val condition: Expr, val reason: Expr?, override val line: Int) : Stmt(line)
    data class AssertStmt(val condition: Expr, override val line: Int) : Stmt(line)
    data class RevertStmt(val errorName: String?, val reason: Expr?, override val line: Int) : Stmt(line)
    data class EmitStmt(val eventName: String, val args: List<Expr>, override val line: Int) : Stmt(line)
    data class DeleteStmt(val target: Expr, override val line: Int) : Stmt(line)
    data class PlaceholderStmt(override val line: Int) : Stmt(line) // _; in modifier
}

sealed class Expr(open val line: Int) {
    data class IntLiteral(val raw: String, val unitMultiplier: String? = null, override val line: Int) : Expr(line)
    data class BoolLiteral(val value: Boolean, override val line: Int) : Expr(line)
    data class StringLiteral(val value: String, override val line: Int) : Expr(line)
    data class Identifier(val name: String, override val line: Int) : Expr(line)
    data class MemberAccess(val target: Expr, val member: String, override val line: Int) : Expr(line)
    data class IndexAccess(val target: Expr, val index: Expr, override val line: Int) : Expr(line)
    data class UnaryExpr(val op: String, val operand: Expr, val isPostfix: Boolean = false, override val line: Int) : Expr(line)
    data class BinaryExpr(val left: Expr, val op: String, val right: Expr, override val line: Int) : Expr(line)
    data class TernaryExpr(val condition: Expr, val thenExpr: Expr, val elseExpr: Expr, override val line: Int) : Expr(line)
    data class CallExpr(val callee: Expr, val args: List<Expr>, override val line: Int) : Expr(line)
    data class NewExpr(val contractName: String, val args: List<Expr>, override val line: Int) : Expr(line)
}

data class StorageSlotInfo(
    val name: String,
    val typeName: String,
    val slot: Int,
    val byteOffset: Int,
    val byteSize: Int,
    val isMapping: Boolean
)

data class EvmInstruction(
    val offset: Int,
    val opcode: String,
    val opcodeByte: Int,
    val operandHex: String? = null,
    val comment: String? = null
)

data class AbiItem(
    val type: String, // "function", "constructor", "event", "error"
    val name: String,
    val inputs: List<ParamDecl>,
    val outputs: List<ParamDecl>,
    val stateMutability: String,
    val selector: String? = null
)

data class CompiledContractArtifact(
    val contractName: String,
    val kind: ContractKind,
    val ast: ContractDecl,
    val abiItems: List<AbiItem>,
    val abiJson: String,
    val storageLayout: List<StorageSlotInfo>,
    val creationBytecodeHex: String,
    val runtimeBytecodeHex: String,
    val runtimeSizeBytes: Int,
    val creationSizeBytes: Int,
    val assembly: List<EvmInstruction>,
    val estimatedDeployGas: Long,
    val optimizerSavingsBytes: Int,
    val functionSelectors: Map<String, String>,
    val resolvedImports: List<String> = emptyList()
)

data class CompilationResult(
    val fileName: String,
    val success: Boolean,
    val settings: CompilerSettings,
    val sourceUnit: SourceUnit?,
    val artifacts: List<CompiledContractArtifact>,
    val diagnostics: List<CompilerDiagnostic>,
    val durationMs: Long,
    val astTreeText: String,
    val resolvedImports: List<String> = emptyList()
) {
    val errorCount: Int get() = diagnostics.count { it.severity == DiagnosticSeverity.ERROR }
    val warningCount: Int get() = diagnostics.count { it.severity == DiagnosticSeverity.WARNING }
}

fun canonicalType(typeName: String): String {
    val t = typeName.trim()
    return when (t) {
        "uint" -> "uint256"
        "int" -> "int256"
        "address payable" -> "address"
        else -> t
    }
}
