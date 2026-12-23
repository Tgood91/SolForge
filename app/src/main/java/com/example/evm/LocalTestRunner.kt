package com.example.evm

import com.example.compiler.CompiledContractArtifact
import com.example.compiler.CompilerSettings
import com.example.compiler.SolidityCompiler
import java.math.BigInteger

data class TestCaseResult(
    val contractName: String,
    val testName: String,
    val passed: Boolean,
    val expectedRevert: Boolean,
    val gasUsed: Long,
    val durationMs: Long,
    val message: String,
    val events: List<EmittedEventLog> = emptyList(),
    val trace: List<EvmTraceStep> = emptyList()
)

data class TestSuiteReport(
    val results: List<TestCaseResult>,
    val totalDurationMs: Long
) {
    val passedCount: Int get() = results.count { it.passed }
    val failedCount: Int get() = results.count { !it.passed }
    val totalGas: Long get() = results.sumOf { it.gasUsed }
}

/**
 * Foundry-style local smart contract test runner.
 * Compiles all workspace files, registers artifacts on a fresh isolated LocalEvm,
 * detects all `test*` / `testFail*` / `testRevert*` functions, runs `setUp()` before
 * each test case with clean snapshot isolation, and reports gas + trace diagnostics.
 */
class LocalTestRunner(private val compiler: SolidityCompiler = SolidityCompiler()) {

    fun runWorkspaceTests(
        files: List<Pair<String, String>>,
        settings: CompilerSettings
    ): TestSuiteReport {
        val suiteStart = System.nanoTime()
        val evm = LocalEvm()
        val artifacts = mutableListOf<CompiledContractArtifact>()

        for ((fileName, source) in files) {
            val compiled = compiler.compile(fileName, source, settings)
            if (compiled.success) {
                compiled.artifacts.forEach { art ->
                    evm.registerArtifact(art)
                    artifacts.add(art)
                }
            }
        }

        val testResults = mutableListOf<TestCaseResult>()

        for (artifact in artifacts) {
            val testFns = artifact.ast.functions.filter { fn ->
                fn.name.startsWith("test") && fn.params.isEmpty()
            }
            if (testFns.isEmpty()) continue

            val hasSetup = artifact.ast.functions.any { it.name == "setUp" }
            val (deployed, deployRes) = evm.deploy(artifact)
            if (!deployRes.success || deployed == null) {
                testResults.add(
                    TestCaseResult(
                        contractName = artifact.contractName,
                        testName = "deploy(${artifact.contractName})",
                        passed = false,
                        expectedRevert = false,
                        gasUsed = deployRes.gasUsed,
                        durationMs = 1L,
                        message = "Failed to deploy test contract: ${deployRes.revertReason}",
                        trace = deployRes.trace
                    )
                )
                continue
            }

            val baseSnapshot = evm.snapshot()

            for (fn in testFns) {
                evm.revertToSnapshot(baseSnapshot)
                val tStart = System.nanoTime()
                val expectRevert = fn.name.startsWith("testFail") || fn.name.startsWith("testRevert")

                var setupFailed: String? = null
                if (hasSetup) {
                    val setupRes = evm.callFunction(deployed.address, "setUp")
                    if (!setupRes.success) {
                        setupFailed = setupRes.revertReason ?: "setUp() reverted"
                    }
                }

                if (setupFailed != null) {
                    val elapsed = ((System.nanoTime() - tStart) / 1_000_000L).coerceAtLeast(1L)
                    testResults.add(
                        TestCaseResult(
                            contractName = artifact.contractName,
                            testName = fn.name,
                            passed = false,
                            expectedRevert = expectRevert,
                            gasUsed = 21_000L,
                            durationMs = elapsed,
                            message = "setUp() failed: $setupFailed"
                        )
                    )
                    continue
                }

                val callRes = evm.callFunction(
                    contractAddress = deployed.address,
                    functionName = fn.name,
                    valueWei = BigInteger.ZERO
                )
                val elapsed = ((System.nanoTime() - tStart) / 1_000_000L).coerceAtLeast(1L)

                val passed = if (expectRevert) !callRes.success else callRes.success
                val message = when {
                    expectRevert && !callRes.success -> "Reverted as expected: ${callRes.revertReason}"
                    expectRevert && callRes.success -> "Expected revert, but call succeeded"
                    !expectRevert && callRes.success -> "PASS (${callRes.gasUsed} gas)"
                    else -> callRes.revertReason ?: "Execution reverted"
                }

                testResults.add(
                    TestCaseResult(
                        contractName = artifact.contractName,
                        testName = fn.name,
                        passed = passed,
                        expectedRevert = expectRevert,
                        gasUsed = callRes.gasUsed,
                        durationMs = elapsed,
                        message = message,
                        events = callRes.events,
                        trace = callRes.trace
                    )
                )
            }
        }

        val totalMs = ((System.nanoTime() - suiteStart) / 1_000_000L).coerceAtLeast(1L)
        return TestSuiteReport(testResults, totalMs)
    }
}
