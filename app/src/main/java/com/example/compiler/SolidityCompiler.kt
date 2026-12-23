package com.example.compiler

class SolidityCompiler {

    fun compile(
        fileName: String,
        sourceCode: String,
        settings: CompilerSettings = CompilerSettings()
    ): CompilationResult {
        val startNanos = System.nanoTime()
        val diagnostics = mutableListOf<CompilerDiagnostic>()

        // Pass 1: Lexing
        val lexResult = SolidityLexer(sourceCode).tokenize()
        diagnostics.addAll(lexResult.errors)

        // Pass 2: Recursive-descent Parsing
        val parser = SolidityParser(fileName, lexResult.tokens, lexResult.spdxLicense)
        val rawUnit = parser.parse()
        diagnostics.addAll(parser.diagnostics)

        // Pass 2.5: Virtual File System Import Resolution (Solady & OpenZeppelin remappings)
        val resolvedImports = mutableListOf<String>()
        val importedContracts = linkedMapOf<String, ContractDecl>()
        for (imp in rawUnit.imports) {
            val cleanImp = imp.replace("\"", "").replace("'", "").trim()
            val module = StandardLibraries.resolveImport(imp, settings)
            if (module != null) {
                resolvedImports.add(module.importPath)
                val libLex = SolidityLexer(module.soliditySource).tokenize()
                val libUnit = SolidityParser(module.importPath, libLex.tokens, libLex.spdxLicense).parse()
                libUnit.contracts.forEach { libContract ->
                    importedContracts[libContract.name] = libContract
                }
                diagnostics.add(
                    CompilerDiagnostic(
                        severity = DiagnosticSeverity.INFO,
                        code = "LIB001",
                        message = "Resolved ${module.vendor.displayName} module '${module.importPath}' (${module.gasNote}).",
                        line = 3
                    )
                )
            } else {
                val disabledSolady = cleanImp.contains("solady/", true) && !settings.soladyEnabled
                val disabledOz = cleanImp.contains("@openzeppelin/", true) && !settings.openZeppelinEnabled
                if (disabledSolady || disabledOz) {
                    val pkg = if (disabledSolady) "Solady (Vectorized/solady)" else "OpenZeppelin Contracts"
                    diagnostics.add(
                        CompilerDiagnostic(
                            severity = DiagnosticSeverity.ERROR,
                            code = "SOL302",
                            message = "Import '$cleanImp' requires $pkg, which is currently disabled in Library Settings.",
                            line = 3,
                            hint = "Enable $pkg in the Libs panel or Compiler Settings."
                        )
                    )
                } else {
                    diagnostics.add(
                        CompilerDiagnostic(
                            severity = DiagnosticSeverity.WARNING,
                            code = "SOL301",
                            message = "Unresolved import '$cleanImp'. Available remappings: solady/ and @openzeppelin/contracts/.",
                            line = 3,
                            hint = "Open Libs to browse supported Solady and OpenZeppelin import paths."
                        )
                    )
                }
            }
        }

        // Flatten inherited base contracts (C3 base-first storage slots, child overrides win)
        val mergedContracts = rawUnit.contracts.map { contract ->
            flattenInheritance(contract, importedContracts)
        }
        val sourceUnit = rawUnit.copy(contracts = mergedContracts)

        // Pass 3: Semantic & Security Analysis + Storage Slot Packing
        val semanticReport = SemanticAnalyzer(settings).analyze(sourceUnit)
        diagnostics.addAll(semanticReport.diagnostics)

        val hasErrors = diagnostics.any { it.severity == DiagnosticSeverity.ERROR }

        // Pass 4: EVM Bytecode, Assembly, Optimizer & ABI Emission
        val artifacts = if (!hasErrors) {
            val generator = EvmBytecodeGenerator(settings)
            sourceUnit.contracts.map { contract ->
                val layout = semanticReport.storageLayouts[contract.name].orEmpty()
                val artifact = generator.generate(contract, layout).copy(
                    resolvedImports = resolvedImports
                )
                if (artifact.runtimeSizeBytes > EIP_170_LIMIT_BYTES) {
                    diagnostics.add(
                        CompilerDiagnostic(
                            severity = DiagnosticSeverity.WARNING,
                            code = "EIP-170",
                            message = "Contract '${contract.name}' runtime bytecode (${artifact.runtimeSizeBytes} bytes) exceeds EIP-170 limit of $EIP_170_LIMIT_BYTES bytes.",
                            line = contract.line,
                            hint = "Enable the optimizer or switch base modules to Solady."
                        )
                    )
                }
                artifact
            }
        } else {
            emptyList()
        }

        val elapsedMs = ((System.nanoTime() - startNanos) / 1_000_000L).coerceAtLeast(1L)

        return CompilationResult(
            fileName = fileName,
            success = !hasErrors && artifacts.isNotEmpty(),
            settings = settings,
            sourceUnit = sourceUnit,
            artifacts = artifacts,
            diagnostics = diagnostics.sortedWith(compareBy({ it.severity.ordinal }, { it.line })),
            durationMs = elapsedMs,
            astTreeText = formatAstTree(sourceUnit, resolvedImports),
            resolvedImports = resolvedImports
        )
    }

    private fun flattenInheritance(
        contract: ContractDecl,
        importedContracts: Map<String, ContractDecl>
    ): ContractDecl {
        if (contract.baseContracts.isEmpty()) return contract

        val mergedVars = linkedMapOf<String, StateVarDecl>()
        val mergedStructs = linkedMapOf<String, StructDecl>()
        val mergedEnums = linkedMapOf<String, EnumDecl>()
        val mergedEvents = linkedMapOf<String, EventDecl>()
        val mergedErrors = linkedMapOf<String, ErrorDecl>()
        val mergedModifiers = linkedMapOf<String, ModifierDecl>()
        val mergedFunctions = linkedMapOf<String, FunctionDecl>()

        for (baseName in contract.baseContracts) {
            val base = importedContracts[baseName] ?: continue
            base.stateVars.forEach { mergedVars.putIfAbsent(it.name, it) }
            base.structs.forEach { mergedStructs.putIfAbsent(it.name, it) }
            base.enums.forEach { mergedEnums.putIfAbsent(it.name, it) }
            base.events.forEach { mergedEvents.putIfAbsent(it.name, it) }
            base.errors.forEach { mergedErrors.putIfAbsent(it.name, it) }
            base.modifiers.forEach { mergedModifiers.putIfAbsent(it.name, it) }
            base.functions.forEach { mergedFunctions.putIfAbsent(it.canonicalSignature(), it) }
        }

        // Derived contract members append/override base members
        contract.stateVars.forEach { mergedVars[it.name] = it }
        contract.structs.forEach { mergedStructs[it.name] = it }
        contract.enums.forEach { mergedEnums[it.name] = it }
        contract.events.forEach { mergedEvents[it.name] = it }
        contract.errors.forEach { mergedErrors[it.name] = it }
        contract.modifiers.forEach { mergedModifiers[it.name] = it }
        contract.functions.forEach { mergedFunctions[it.canonicalSignature()] = it }

        return contract.copy(
            stateVars = mergedVars.values.toList(),
            structs = mergedStructs.values.toList(),
            enums = mergedEnums.values.toList(),
            events = mergedEvents.values.toList(),
            errors = mergedErrors.values.toList(),
            modifiers = mergedModifiers.values.toList(),
            functions = mergedFunctions.values.toList()
        )
    }

    private fun formatAstTree(unit: SourceUnit, resolvedImports: List<String>): String {
        val sb = StringBuilder()
        sb.appendLine("SourceUnit(${unit.fileName})")
        unit.spdxLicense?.let { sb.appendLine("├── SPDX: $it") }
        unit.pragmaVersion?.let { sb.appendLine("├── PragmaDirective: solidity $it") }
        unit.imports.forEach { imp ->
            val clean = imp.replace("\"", "").replace("'", "").trim()
            val status = if (resolvedImports.any { clean.endsWith(it, true) }) " [resolved]" else ""
            sb.appendLine("├── ImportDirective: $clean$status")
        }

        unit.contracts.forEachIndexed { cIdx, c ->
            val prefix = if (cIdx == unit.contracts.lastIndex) "└──" else "├──"
            val childIndent = if (cIdx == unit.contracts.lastIndex) "    " else "│   "
            val bases = if (c.baseContracts.isNotEmpty()) " is ${c.baseContracts.joinToString(", ")}" else ""
            sb.appendLine("$prefix ${c.kind.name} ${c.name}$bases [line ${c.line}]")

            c.structs.forEach { s ->
                sb.appendLine("$childIndent├── StructDefinition ${s.name} (${s.fields.size} fields) [line ${s.line}]")
            }
            c.enums.forEach { e ->
                sb.appendLine("$childIndent├── EnumDefinition ${e.name} { ${e.values.joinToString(", ")} } [line ${e.line}]")
            }
            c.stateVars.forEach { sv ->
                val flags = buildList {
                    add(sv.visibility)
                    if (sv.isConstant) add("constant")
                    if (sv.isImmutable) add("immutable")
                }.joinToString(" ")
                sb.appendLine("$childIndent├── StateVariable ${sv.name}: ${sv.typeName} ($flags) [line ${sv.line}]")
            }
            c.events.forEach { ev ->
                sb.appendLine("$childIndent├── EventDefinition ${ev.canonicalSignature()} [line ${ev.line}]")
            }
            c.errors.forEach { err ->
                sb.appendLine("$childIndent├── ErrorDefinition ${err.name}(${err.params.joinToString(", ") { it.typeName }}) [line ${err.line}]")
            }
            c.modifiers.forEach { m ->
                sb.appendLine("$childIndent├── ModifierDefinition ${m.name} (${m.body.size} stmts) [line ${m.line}]")
            }
            c.constructor?.let { ctor ->
                sb.appendLine("$childIndent├── Constructor(${ctor.params.joinToString(", ") { "${it.typeName} ${it.name}" }}) [line ${ctor.line}]")
            }
            c.functions.forEachIndexed { fIdx, fn ->
                val fPrefix = if (fIdx == c.functions.lastIndex) "└──" else "├──"
                val ret = if (fn.returns.isNotEmpty()) " -> (${fn.returns.joinToString(", ") { it.typeName }})" else ""
                sb.appendLine("$childIndent$fPrefix FunctionDefinition ${fn.canonicalSignature()} [${fn.visibility} ${fn.mutability}]$ret (${fn.body.size} stmts) [line ${fn.line}]")
            }
        }
        return sb.toString().trimEnd()
    }

    companion object {
        const val EIP_170_LIMIT_BYTES = 24_576
    }
}
