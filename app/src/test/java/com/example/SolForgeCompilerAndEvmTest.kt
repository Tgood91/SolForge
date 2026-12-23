package com.example

import com.example.compiler.CompilerSettings
import com.example.compiler.DiagnosticSeverity
import com.example.compiler.Keccak256
import com.example.compiler.SolidityCompiler
import com.example.data.DefaultContracts
import com.example.evm.EvmChainRegistry
import com.example.evm.LocalEvm
import com.example.evm.LocalTestRunner
import org.junit.Assert.*
import org.junit.Test

class SolForgeCompilerAndEvmTest {

    @Test
    fun keccak256MatchesEthereumSelectors() {
        // Canonical ERC-20 transfer(address,uint256) selector = 0xa9059cbb
        assertEquals("0xa9059cbb", Keccak256.functionSelector("transfer(address,uint256)"))
        // Canonical ERC-20 balanceOf(address) selector = 0x70a08231
        assertEquals("0x70a08231", Keccak256.functionSelector("balanceOf(address)"))
        // Canonical increment() selector = 0xd09de08a
        assertEquals("0xd09de08a", Keccak256.functionSelector("increment()"))
    }

    @Test
    fun compilesAllStarterContractsAndPacksStorage() {
        val compiler = SolidityCompiler()
        val settings = CompilerSettings(optimizerEnabled = true)

        for (file in DefaultContracts.starterFiles) {
            val result = compiler.compile(file.fileName, file.sourceCode, settings)
            assertTrue("Expected ${file.fileName} to compile, errors: ${result.diagnostics}", result.success)
            assertTrue(result.artifacts.isNotEmpty())
            val art = result.artifacts.first()
            assertTrue(art.runtimeSizeBytes > 0)
            assertTrue(art.creationBytecodeHex.startsWith("0x"))
            assertTrue(art.abiJson.startsWith("["))
        }

        // Counter.sol has uint256 count (slot 0), address owner (slot 1, offset 0, 20B), bool paused (slot 1, offset 20, 1B)
        val counterRes = compiler.compile("Counter.sol", DefaultContracts.starterFiles[0].sourceCode, settings)
        val layout = counterRes.artifacts.first().storageLayout
        assertEquals(0, layout.first { it.name == "count" }.slot)
        assertEquals(1, layout.first { it.name == "owner" }.slot)
        assertEquals(1, layout.first { it.name == "paused" }.slot)
        assertEquals(20, layout.first { it.name == "paused" }.byteOffset)
    }

    @Test
    fun semanticAnalyzerFlagsMutabilityAndTxOriginIssues() {
        val compiler = SolidityCompiler()
        val badCode = """
            // SPDX-License-Identifier: MIT
            pragma solidity ^0.8.28;
            contract Bad {
                uint256 public x;
                function mutateInView() external view {
                    require(tx.origin == msg.sender);
                    x = 5;
                }
            }
        """.trimIndent()

        val result = compiler.compile("Bad.sol", badCode)
        assertFalse(result.success)
        assertTrue(result.diagnostics.any { it.code == "SOL208" && it.severity == DiagnosticSeverity.ERROR })
        assertTrue(result.diagnostics.any { it.code == "SWC-115" && it.severity == DiagnosticSeverity.WARNING })
    }

    @Test
    fun localEvmDeploysAndExecutesCounterAndTestSuitePasses() {
        val compiler = SolidityCompiler()
        val evm = LocalEvm()
        val counterArtifact = compiler.compile("Counter.sol", DefaultContracts.starterFiles[0].sourceCode).artifacts.first()

        val (deployed, deployRes) = evm.deploy(counterArtifact, constructorArgs = listOf("5"))
        assertTrue(deployRes.success)
        assertNotNull(deployed)

        val incRes = evm.callFunction(deployed!!.address, "increment")
        assertTrue(incRes.success)
        assertEquals(listOf("6"), incRes.returnValues)
        assertEquals(1, incRes.events.size)

        // Run full Foundry-style test suite
        val runner = LocalTestRunner(compiler)
        val files = DefaultContracts.starterFiles.map { it.fileName to it.sourceCode }
        val report = runner.runWorkspaceTests(files, CompilerSettings())
        assertEquals("Expected all 5 CounterTest cases to pass", 5, report.passedCount)
        assertEquals(0, report.failedCount)
    }

    @Test
    fun evmChainRegistryContainsComprehensiveChainData() {
        assertTrue(EvmChainRegistry.allChains.size >= 30)
        assertEquals(84532L, EvmChainRegistry.baseSepolia.chainId)
        assertEquals(8453L, EvmChainRegistry.baseMainnet.chainId)
        assertEquals(1L, EvmChainRegistry.findByChainId(1L).chainId)
        assertEquals(42161L, EvmChainRegistry.findByChainId(42161L).chainId)
    }

    @Test
    fun soladyAndOpenZeppelinImportsResolveInheritAndExecuteInLocalEvm() {
        val compiler = SolidityCompiler()
        val soladyVault = DefaultContracts.starterFiles.first { it.fileName == "SoladyVault.sol" }
        val res = compiler.compile(soladyVault.fileName, soladyVault.sourceCode, CompilerSettings())
        assertTrue("SoladyVault should compile: ${res.diagnostics}", res.success)
        assertEquals(3, res.resolvedImports.size)

        val art = res.artifacts.first()
        val evm = LocalEvm()
        val (deployed, deployRes) = evm.deploy(art, constructorArgs = listOf("100"))
        assertTrue(deployRes.success)
        assertNotNull(deployed)

        // Deposit works while unpaused
        val depRes = evm.callFunction(deployed!!.address, "deposit", rawArgs = listOf("50"))
        assertTrue(depRes.success)
        assertEquals(listOf("50"), depRes.returnValues)

        // Pause via inherited OpenZeppelin Pausable + Solady onlyOwner
        assertTrue(evm.callFunction(deployed.address, "pause").success)
        val blockedDep = evm.callFunction(deployed.address, "deposit", rawArgs = listOf("10"))
        assertFalse(blockedDep.success)
        assertTrue(blockedDep.revertReason?.contains("EnforcedPause") == true)

        // Disabling Solady in CompilerSettings triggers SOL302 error
        val disabledRes = compiler.compile(
            soladyVault.fileName,
            soladyVault.sourceCode,
            CompilerSettings(soladyEnabled = false)
        )
        assertFalse(disabledRes.success)
        assertTrue(disabledRes.diagnostics.any { it.code == "SOL302" })

        // Contract Composer Wizard generates valid compiling Solidity for all 3 stacks
        for (stack in com.example.compiler.WizardStack.entries) {
            val (name, code) = com.example.compiler.StandardLibraries.generateFromWizard(
                com.example.compiler.ContractWizardConfig(
                    contractName = "Wizard_${stack.name}",
                    stack = stack,
                    includeOwnable = true,
                    includePausable = true,
                    includeReentrancyGuard = true,
                    useTransientGuard = true,
                    includeFixedPointMath = true,
                    includeMerkleProof = true
                )
            )
            val wizRes = compiler.compile(name, code, CompilerSettings())
            assertTrue("Wizard stack $stack failed: ${wizRes.diagnostics}", wizRes.success)
        }
    }

    @Test
    fun evmGasProfilerComputesFunctionCostsBenchmarksAndTips() {
        val compiler = SolidityCompiler()
        val settings = CompilerSettings(evmVersion = "cancun", optimizerEnabled = true)

        val counterFile = DefaultContracts.starterFiles.first { it.fileName == "Counter.sol" }
        val counterArt = compiler.compile(counterFile.fileName, counterFile.sourceCode, settings).artifacts.first()
        val counterReport = com.example.evm.EvmGasProfiler.profile(
            artifact = counterArt,
            settings = settings,
            runLiveBenchmark = true
        )

        assertEquals("Counter", counterReport.contractName)
        assertTrue("Deploy gas must exceed base+CREATE (53k)", counterReport.totalDeployGas > 53_000L)
        assertTrue(counterReport.functionProfiles.isNotEmpty())

        val incProfile = counterReport.functionProfiles.first { it.name == "increment" }
        assertTrue("increment() writes storage", incProfile.storageWrites >= 1)
        assertTrue("min <= avg <= max", incProfile.minGas <= incProfile.avgGas && incProfile.avgGas <= incProfile.maxGas)
        assertNotNull("Live benchmark should measure increment() gas", incProfile.actualBenchmarkGas)
        assertTrue((incProfile.actualBenchmarkGas ?: 0L) >= 21_000L)

        // Native fee calculation: 100,000 gas @ 10 Gwei = 0.001 ETH
        assertEquals(0.001, com.example.evm.EvmGasProfiler.estimateFeeNative(100_000L, 10.0), 1e-9)

        // SoladyVault uses string require() and Transient guard; ensure profiler runs cleanly
        val vaultFile = DefaultContracts.starterFiles.first { it.fileName == "SoladyVault.sol" }
        val vaultArt = compiler.compile(vaultFile.fileName, vaultFile.sourceCode, settings).artifacts.first()
        val vaultReport = com.example.evm.EvmGasProfiler.profile(vaultArt, settings, runLiveBenchmark = true)
        assertTrue(vaultReport.functionProfiles.any { it.name == "deposit" })
        assertTrue(vaultReport.tips.isNotEmpty())
    }

    @Test
    fun factoryContractsCompileAndResourceAddressesAreValid() {
        val compiler = SolidityCompiler()
        val settings = CompilerSettings(soladyEnabled = true, openZeppelinEnabled = true)

        assertTrue(com.example.compiler.FactoryAndResourceCatalog.factories.size >= 10)
        for (factory in com.example.compiler.FactoryAndResourceCatalog.factories) {
            val res = compiler.compile(factory.fileName, factory.soliditySource, settings)
            assertTrue("Factory ${factory.name} failed to compile: ${res.diagnostics}", res.success)
            assertTrue("Factory ${factory.name} produced no artifacts", res.artifacts.isNotEmpty())
        }

        // Validate all canonical on-chain resource addresses (20-byte 0x-prefixed hex)
        val evmAddressRegex = Regex("^0x[0-9a-fA-F]{40}$")
        val onChainResources = com.example.compiler.FactoryAndResourceCatalog.resources.filter { it.contractAddress != null }
        assertTrue(onChainResources.size >= 12)
        for (res in onChainResources) {
            assertTrue(
                "Invalid address for ${res.name}: ${res.contractAddress}",
                evmAddressRegex.matches(res.contractAddress!!)
            )
        }
    }
}
