package com.example.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.compiler.CompilationResult
import com.example.compiler.CompiledContractArtifact
import com.example.compiler.CompilerSettings
import com.example.compiler.SolidityCompiler
import com.example.data.ContractFileEntity
import com.example.data.SolForgeDatabase
import com.example.data.WorkspaceRepository
import com.example.evm.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.math.BigInteger

enum class StudioTab(val label: String) {
    EDITOR("Editor"),
    ARTIFACTS("Build"),
    DEPLOY("Deploy"),
    CHAINS("Chains"),
    TESTS("Tests")
}

data class StudioUiState(
    val activeTab: StudioTab = StudioTab.EDITOR,
    val files: List<ContractFileEntity> = emptyList(),
    val activeFileId: Long? = null,
    val editorContent: String = "",
    val hasUnsavedChanges: Boolean = false,
    val compilerSettings: CompilerSettings = CompilerSettings(),
    val isCompiling: Boolean = false,
    val compilationResult: CompilationResult? = null,
    val compiledArtifactsByName: Map<String, CompiledContractArtifact> = emptyMap(),
    val selectedArtifactName: String? = null,

    // Local EVM & Deploy state
    val selectedDeployChain: EvmChainSpec = EvmChainRegistry.localSandbox,
    val localAccounts: List<LocalAccount> = emptyList(),
    val selectedAccountIndex: Int = 0,
    val localBlockNumber: Long = 1L,
    val localBlockTimestamp: Long = 0L,
    val deployedContracts: List<DeployedContractInstance> = emptyList(),
    val recentCalls: List<EvmCallResult> = emptyList(),
    val allEventLogs: List<EmittedEventLog> = emptyList(),
    val lastCallResult: EvmCallResult? = null,

    // All EVM Chain Data & Live Telemetry state
    val chainSearchQuery: String = "",
    val selectedChainCategory: ChainCategory? = null,
    val telemetryByChainId: Map<Long, LiveChainTelemetry> = emptyMap(),
    val loadingTelemetryChainIds: Set<Long> = emptySet(),
    val telemetryErrors: Map<Long, String> = emptyMap(),

    // Local Test Runner state
    val isRunningTests: Boolean = false,
    val testReport: TestSuiteReport? = null,

    // EVM Gas Profiler & Estimator state
    val gasReport: ContractGasReport? = null,
    val isBenchmarkingGas: Boolean = false,
    val gasEstimatorChain: EvmChainSpec = EvmChainRegistry.baseMainnet,
    val requestedArtifactMode: String? = null,

    // Transient feedback
    val snackbarMessage: String? = null
) {
    val activeFile: ContractFileEntity?
        get() = files.firstOrNull { it.id == activeFileId }

    val activeArtifact: CompiledContractArtifact?
        get() = selectedArtifactName?.let { compiledArtifactsByName[it] }
            ?: compilationResult?.artifacts?.firstOrNull()
            ?: compiledArtifactsByName.values.firstOrNull()

    val activeAccount: LocalAccount?
        get() = localAccounts.getOrNull(selectedAccountIndex) ?: localAccounts.firstOrNull()
}

class StudioViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = WorkspaceRepository(SolForgeDatabase.getInstance(application).contractFileDao())
    private val compiler = SolidityCompiler()
    private val localEvm = LocalEvm()
    private val testRunner = LocalTestRunner(compiler)
    private val rpcClient = EvmRpcClient()

    private val _uiState = MutableStateFlow(
        StudioUiState(
            localAccounts = localEvm.getAccounts(),
            localBlockNumber = localEvm.blockNumber,
            localBlockTimestamp = localEvm.blockTimestamp
        )
    )
    val uiState: StateFlow<StudioUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            repository.ensureSeeded()
            repository.files.collect { files ->
                _uiState.update { state ->
                    val currentActive = state.activeFileId?.takeIf { id -> files.any { it.id == id } }
                        ?: files.firstOrNull()?.id
                    val activeEntity = files.firstOrNull { it.id == currentActive }
                    val shouldLoadContent = state.activeFileId != currentActive ||
                        (state.editorContent.isEmpty() && activeEntity != null)
                    state.copy(
                        files = files,
                        activeFileId = currentActive,
                        editorContent = if (shouldLoadContent && activeEntity != null) activeEntity.sourceCode else state.editorContent,
                        hasUnsavedChanges = if (shouldLoadContent) false else state.hasUnsavedChanges
                    )
                }
                // Auto-compile workspace on initial seed so Build/Deploy/Tests are immediately ready
                if (_uiState.value.compilationResult == null && files.isNotEmpty()) {
                    compileActiveFile()
                    compileAllWorkspaceArtifacts(files)
                }
            }
        }
    }

    fun selectTab(tab: StudioTab, requestedArtifactMode: String? = null) {
        _uiState.update {
            it.copy(
                activeTab = tab,
                requestedArtifactMode = requestedArtifactMode
            )
        }
        if (tab == StudioTab.CHAINS) {
            val loaded = _uiState.value.telemetryByChainId.keys
            if (84532L !in loaded) fetchChainTelemetry(EvmChainRegistry.baseSepolia)
            if (8453L !in loaded) fetchChainTelemetry(EvmChainRegistry.baseMainnet)
        }
        if (tab == StudioTab.ARTIFACTS) {
            if (_uiState.value.gasReport == null || requestedArtifactMode == "GAS") {
                refreshGasReport(runBenchmark = false)
            }
            if (requestedArtifactMode == "GAS") {
                val estChain = _uiState.value.gasEstimatorChain
                if (estChain.chainId !in _uiState.value.telemetryByChainId) {
                    fetchChainTelemetry(estChain)
                }
            }
        }
    }

    fun consumeRequestedArtifactMode() {
        _uiState.update { it.copy(requestedArtifactMode = null) }
    }

    fun selectGasEstimatorChain(chain: EvmChainSpec) {
        _uiState.update { it.copy(gasEstimatorChain = chain) }
        if (chain.category != ChainCategory.LOCAL && chain.chainId !in _uiState.value.telemetryByChainId) {
            fetchChainTelemetry(chain)
        }
    }

    fun refreshGasReport(runBenchmark: Boolean = false) {
        val state = _uiState.value
        val artifact = state.activeArtifact ?: return
        val settings = state.compilerSettings
        viewModelScope.launch {
            if (runBenchmark) _uiState.update { it.copy(isBenchmarkingGas = true) }
            val report = withContext(Dispatchers.Default) {
                EvmGasProfiler.profile(artifact, settings, runLiveBenchmark = runBenchmark)
            }
            _uiState.update {
                it.copy(
                    gasReport = report,
                    isBenchmarkingGas = false,
                    snackbarMessage = if (runBenchmark) {
                        "Benchmarked ${report.functionProfiles.size} function(s) of ${artifact.contractName} on Local EVM"
                    } else it.snackbarMessage
                )
            }
        }
    }

    fun selectFile(fileId: Long) {
        val state = _uiState.value
        val current = state.activeFile
        if (current != null && state.hasUnsavedChanges) {
            viewModelScope.launch {
                repository.saveFile(current.copy(sourceCode = state.editorContent))
            }
        }
        val next = state.files.firstOrNull { it.id == fileId } ?: return
        _uiState.update {
            it.copy(
                activeFileId = next.id,
                editorContent = next.sourceCode,
                hasUnsavedChanges = false
            )
        }
        compileActiveFile()
    }

    fun updateEditorContent(newText: String) {
        _uiState.update { it.copy(editorContent = newText, hasUnsavedChanges = true) }
    }

    fun saveActiveFile() {
        val state = _uiState.value
        val active = state.activeFile ?: return
        viewModelScope.launch {
            repository.saveFile(active.copy(sourceCode = state.editorContent))
            _uiState.update { it.copy(hasUnsavedChanges = false, snackbarMessage = "Saved ${active.fileName}") }
        }
    }

    fun createNewContract(name: String, isTest: Boolean) {
        val cleanBase = name.trim().removeSuffix(".sol").replace(Regex("[^A-Za-z0-9_]"), "").ifEmpty { "MyContract" }
        val fileName = "$cleanBase.sol"
        val template = if (isTest) {
            """
// SPDX-License-Identifier: MIT
pragma solidity ^0.8.28;

contract $cleanBase {
    uint256 public value;

    function setUp() public {
        value = 42;
    }

    function testDefaultValue() public {
        assertEq(value, 42);
    }
}
            """.trimIndent()
        } else {
            """
// SPDX-License-Identifier: MIT
pragma solidity ^0.8.28;

contract $cleanBase {
    address public owner;
    uint256 public storedValue;

    event ValueUpdated(address indexed updater, uint256 newValue);

    constructor(uint256 initialValue) {
        owner = msg.sender;
        storedValue = initialValue;
    }

    function setValue(uint256 nextValue) external {
        require(msg.sender == owner, "Only owner");
        storedValue = nextValue;
        emit ValueUpdated(msg.sender, nextValue);
    }

    function getValue() external view returns (uint256) {
        return storedValue;
    }
}
            """.trimIndent()
        }

        viewModelScope.launch {
            val newId = repository.createFile(fileName, template, isTest)
            _uiState.update {
                it.copy(
                    activeFileId = newId,
                    editorContent = template,
                    hasUnsavedChanges = false,
                    snackbarMessage = "Created $fileName"
                )
            }
            compileActiveFile()
        }
    }

    fun deleteActiveFile() {
        val state = _uiState.value
        val active = state.activeFile ?: return
        if (state.files.size <= 1) {
            _uiState.update { it.copy(snackbarMessage = "Workspace must keep at least one contract file.") }
            return
        }
        viewModelScope.launch {
            repository.deleteFile(active.id)
            _uiState.update { it.copy(snackbarMessage = "Deleted ${active.fileName}") }
        }
    }

    fun updateCompilerSettings(settings: CompilerSettings) {
        _uiState.update { it.copy(compilerSettings = settings) }
        compileActiveFile()
    }

    fun insertLibraryImport(module: com.example.compiler.StandardLibraryModule) {
        val state = _uiState.value
        val importLine = "import \"${module.importPath}\";"
        var updatedSettings = state.compilerSettings
        if (module.vendor == com.example.compiler.LibraryVendor.SOLADY && !updatedSettings.soladyEnabled) {
            updatedSettings = updatedSettings.copy(soladyEnabled = true)
        }
        if (module.vendor == com.example.compiler.LibraryVendor.OPENZEPPELIN && !updatedSettings.openZeppelinEnabled) {
            updatedSettings = updatedSettings.copy(openZeppelinEnabled = true)
        }

        val currentCode = state.editorContent
        if (currentCode.contains(module.importPath)) {
            _uiState.update {
                it.copy(
                    compilerSettings = updatedSettings,
                    snackbarMessage = "${module.name} is already imported in this file"
                )
            }
            return
        }

        val lines = currentCode.lines().toMutableList()
        val pragmaIdx = lines.indexOfFirst { it.trimStart().startsWith("pragma ") }
        val insertIdx = if (pragmaIdx >= 0) pragmaIdx + 1 else 0
        lines.add(insertIdx, importLine)
        val newCode = lines.joinToString("\n")

        _uiState.update {
            it.copy(
                compilerSettings = updatedSettings,
                editorContent = newCode,
                hasUnsavedChanges = true,
                snackbarMessage = "Inserted ${module.vendor.displayName} ${module.name} import"
            )
        }
        compileActiveFile()
    }

    fun createContractFromWizard(config: com.example.compiler.ContractWizardConfig) {
        val (fileName, sourceCode) = com.example.compiler.StandardLibraries.generateFromWizard(config)
        val updatedSettings = _uiState.value.compilerSettings.copy(
            soladyEnabled = true,
            openZeppelinEnabled = true
        )
        viewModelScope.launch {
            val newId = repository.createFile(fileName, sourceCode, isTestFile = false)
            _uiState.update {
                it.copy(
                    compilerSettings = updatedSettings,
                    activeTab = StudioTab.EDITOR,
                    activeFileId = newId,
                    editorContent = sourceCode,
                    hasUnsavedChanges = false,
                    snackbarMessage = "Generated $fileName (${config.stack.label})"
                )
            }
            compileActiveFile()
        }
    }

    fun createContractFromModule(module: com.example.compiler.StandardLibraryModule) {
        val contractName = "${module.vendor.displayName}${module.contractOrLibName}Demo"
        val inheritance = if (module.isInheritable) " is ${module.contractOrLibName}" else ""
        val ctorInit = when {
            module.vendor == com.example.compiler.LibraryVendor.SOLADY && (module.contractOrLibName == "Ownable" || module.contractOrLibName == "OwnableRoles") ->
                "        _initializeOwner(msg.sender);"
            module.vendor == com.example.compiler.LibraryVendor.OPENZEPPELIN && module.contractOrLibName == "Ownable" ->
                "        _transferOwnership(msg.sender);"
            module.vendor == com.example.compiler.LibraryVendor.OPENZEPPELIN && module.contractOrLibName == "AccessControl" ->
                "        _grantRole(0, msg.sender);"
            else -> "        initializedAt = block.timestamp;"
        }
        val source = """
// SPDX-License-Identifier: MIT
pragma solidity ^0.8.28;

import "${module.importPath}";

contract $contractName$inheritance {
    uint256 public initializedAt;
    uint256 public counter;

    event ActionExecuted(address indexed actor, uint256 value);

    constructor() {
$ctorInit
        initializedAt = block.timestamp;
    }

    function execute(uint256 value) external returns (uint256) {
        counter += value;
        emit ActionExecuted(msg.sender, counter);
        return counter;
    }
}
        """.trimIndent()

        val updatedSettings = _uiState.value.compilerSettings.copy(
            soladyEnabled = _uiState.value.compilerSettings.soladyEnabled || module.vendor == com.example.compiler.LibraryVendor.SOLADY,
            openZeppelinEnabled = _uiState.value.compilerSettings.openZeppelinEnabled || module.vendor == com.example.compiler.LibraryVendor.OPENZEPPELIN
        )

        viewModelScope.launch {
            val newId = repository.createFile("$contractName.sol", source, isTestFile = false)
            _uiState.update {
                it.copy(
                    compilerSettings = updatedSettings,
                    activeTab = StudioTab.EDITOR,
                    activeFileId = newId,
                    editorContent = source,
                    hasUnsavedChanges = false,
                    snackbarMessage = "Created $contractName.sol with ${module.vendor.displayName} ${module.name}"
                )
            }
            compileActiveFile()
        }
    }

    fun createContractFromFactory(factory: com.example.compiler.FactoryContractTemplate) {
        val updatedSettings = _uiState.value.compilerSettings.copy(
            soladyEnabled = true,
            openZeppelinEnabled = true
        )
        viewModelScope.launch {
            val existing = _uiState.value.files.firstOrNull { it.fileName == factory.fileName }
            if (existing != null) {
                _uiState.update {
                    it.copy(
                        compilerSettings = updatedSettings,
                        activeTab = StudioTab.EDITOR,
                        activeFileId = existing.id,
                        editorContent = existing.sourceCode,
                        hasUnsavedChanges = false,
                        snackbarMessage = "Opened ${factory.fileName}"
                    )
                }
            } else {
                val newId = repository.createFile(factory.fileName, factory.soliditySource, isTestFile = false)
                _uiState.update {
                    it.copy(
                        compilerSettings = updatedSettings,
                        activeTab = StudioTab.EDITOR,
                        activeFileId = newId,
                        editorContent = factory.soliditySource,
                        hasUnsavedChanges = false,
                        snackbarMessage = "Loaded factory ${factory.name} (${factory.stackBadge})"
                    )
                }
            }
            compileActiveFile()
        }
    }

    fun insertResourceConstant(resource: com.example.compiler.DeveloperResource) {
        val address = resource.contractAddress ?: return
        val constName = resource.constantName ?: "RESOURCE_ADDRESS"
        val currentCode = _uiState.value.editorContent
        val constLine = "    address public constant $constName = $address;"

        if (currentCode.contains(address, ignoreCase = true)) {
            _uiState.update { it.copy(snackbarMessage = "${resource.name} address is already in this contract") }
            return
        }

        val lines = currentCode.lines().toMutableList()
        val contractIdx = lines.indexOfFirst { it.trimStart().startsWith("contract ") && it.contains("{") }
        val insertIdx = if (contractIdx >= 0) contractIdx + 1 else lines.size
        lines.add(insertIdx, constLine)
        val newCode = lines.joinToString("\n")

        _uiState.update {
            it.copy(
                activeTab = StudioTab.EDITOR,
                editorContent = newCode,
                hasUnsavedChanges = true,
                snackbarMessage = "Inserted $constName (${address.take(10)}...)"
            )
        }
        compileActiveFile()
    }

    fun compileActiveFile() {
        val state = _uiState.value
        val active = state.activeFile ?: return
        val code = state.editorContent
        val settings = state.compilerSettings

        viewModelScope.launch {
            _uiState.update { it.copy(isCompiling = true) }
            if (state.hasUnsavedChanges) {
                repository.saveFile(active.copy(sourceCode = code))
            }
            val result = withContext(Dispatchers.Default) {
                compiler.compile(active.fileName, code, settings)
            }
            result.artifacts.forEach { localEvm.registerArtifact(it) }
            val activeArt = result.artifacts.firstOrNull()
            val freshGasReport = activeArt?.let { art ->
                withContext(Dispatchers.Default) { EvmGasProfiler.profile(art, settings, runLiveBenchmark = false) }
            }
            _uiState.update { curr ->
                val updatedMap = curr.compiledArtifactsByName.toMutableMap()
                result.artifacts.forEach { updatedMap[it.contractName] = it }
                curr.copy(
                    isCompiling = false,
                    hasUnsavedChanges = false,
                    compilationResult = result,
                    compiledArtifactsByName = updatedMap,
                    selectedArtifactName = activeArt?.contractName ?: curr.selectedArtifactName,
                    gasReport = freshGasReport ?: curr.gasReport,
                    snackbarMessage = if (result.success) {
                        "Compiled ${active.fileName} (${result.artifacts.size} artifact${if (result.artifacts.size == 1) "" else "s"}) in ${result.durationMs}ms"
                    } else {
                        "Compilation failed with ${result.errorCount} error(s)"
                    }
                )
            }
        }
    }

    private fun compileAllWorkspaceArtifacts(files: List<ContractFileEntity>) {
        val settings = _uiState.value.compilerSettings
        viewModelScope.launch(Dispatchers.Default) {
            val map = linkedMapOf<String, CompiledContractArtifact>()
            files.forEach { f ->
                val res = compiler.compile(f.fileName, f.sourceCode, settings)
                if (res.success) {
                    res.artifacts.forEach { art ->
                        localEvm.registerArtifact(art)
                        map[art.contractName] = art
                    }
                }
            }
            _uiState.update { curr ->
                val merged = curr.compiledArtifactsByName.toMutableMap()
                merged.putAll(map)
                curr.copy(compiledArtifactsByName = merged)
            }
        }
    }

    fun selectArtifact(name: String) {
        _uiState.update { it.copy(selectedArtifactName = name) }
        refreshGasReport(runBenchmark = false)
    }

    fun selectDeployChain(chain: EvmChainSpec) {
        _uiState.update { it.copy(selectedDeployChain = chain) }
        if (chain.category != ChainCategory.LOCAL && chain.chainId !in _uiState.value.telemetryByChainId) {
            fetchChainTelemetry(chain)
        }
    }

    fun selectLocalAccount(index: Int) {
        _uiState.update { it.copy(selectedAccountIndex = index) }
    }

    fun deployToLocalEvm(
        artifact: CompiledContractArtifact,
        constructorArgs: List<String>,
        valueEthString: String
    ) {
        val sender = _uiState.value.activeAccount?.address ?: localEvm.getAccounts().first().address
        val valueWei = ethStringToWei(valueEthString)

        val (deployed, result) = localEvm.deploy(
            artifact = artifact,
            senderAddress = sender,
            valueWei = valueWei,
            constructorArgs = constructorArgs
        )
        syncLocalEvmState(
            lastCall = result,
            message = if (result.success && deployed != null) {
                "Deployed ${artifact.contractName} at ${deployed.address.take(10)}... (${result.gasUsed} gas)"
            } else {
                "Deploy reverted: ${result.revertReason}"
            }
        )
    }

    fun callLocalContract(
        contractAddress: String,
        functionName: String,
        args: List<String>,
        valueEthString: String
    ) {
        val sender = _uiState.value.activeAccount?.address ?: localEvm.getAccounts().first().address
        val valueWei = ethStringToWei(valueEthString)

        val result = localEvm.callFunction(
            contractAddress = contractAddress,
            functionName = functionName,
            senderAddress = sender,
            valueWei = valueWei,
            rawArgs = args
        )
        syncLocalEvmState(
            lastCall = result,
            message = if (result.success) {
                val out = result.returnValues.joinToString(", ").ifEmpty { "ok" }
                "$functionName() -> $out (${result.gasUsed} gas)"
            } else {
                "$functionName() reverted: ${result.revertReason}"
            }
        )
    }

    fun mineLocalBlock() {
        localEvm.mineBlock(1)
        syncLocalEvmState(null, "Mined local block #${localEvm.blockNumber}")
    }

    fun warpLocalTime(seconds: Long) {
        localEvm.warpTime(seconds)
        syncLocalEvmState(null, "Warped +${seconds}s -> block #${localEvm.blockNumber}")
    }

    fun resetLocalEvm() {
        localEvm.reset()
        _uiState.value.compiledArtifactsByName.values.forEach { localEvm.registerArtifact(it) }
        syncLocalEvmState(null, "Local EVM sandbox reset to genesis")
    }

    private fun syncLocalEvmState(lastCall: EvmCallResult?, message: String?) {
        _uiState.update { curr ->
            curr.copy(
                localAccounts = localEvm.getAccounts(),
                localBlockNumber = localEvm.blockNumber,
                localBlockTimestamp = localEvm.blockTimestamp,
                deployedContracts = localEvm.getDeployedContracts().reversed(),
                allEventLogs = localEvm.getAllEventLogs().reversed(),
                lastCallResult = lastCall ?: curr.lastCallResult,
                recentCalls = if (lastCall != null) (listOf(lastCall) + curr.recentCalls).take(25) else curr.recentCalls,
                snackbarMessage = message
            )
        }
    }

    fun runAllTests() {
        val state = _uiState.value
        val filePairs = state.files.map { f ->
            val src = if (f.id == state.activeFileId) state.editorContent else f.sourceCode
            f.fileName to src
        }
        val settings = state.compilerSettings
        viewModelScope.launch {
            _uiState.update { it.copy(isRunningTests = true) }
            val report = withContext(Dispatchers.Default) {
                testRunner.runWorkspaceTests(filePairs, settings)
            }
            _uiState.update {
                it.copy(
                    isRunningTests = false,
                    testReport = report,
                    snackbarMessage = "Tests: ${report.passedCount} passed, ${report.failedCount} failed (${report.totalDurationMs}ms)"
                )
            }
        }
    }

    fun updateChainSearch(query: String) {
        _uiState.update { it.copy(chainSearchQuery = query) }
    }

    fun selectChainCategory(category: ChainCategory?) {
        _uiState.update { it.copy(selectedChainCategory = category) }
    }

    fun fetchChainTelemetry(chain: EvmChainSpec) {
        if (chain.category == ChainCategory.LOCAL) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    loadingTelemetryChainIds = it.loadingTelemetryChainIds + chain.chainId,
                    telemetryErrors = it.telemetryErrors - chain.chainId
                )
            }
            val result = rpcClient.fetchLiveTelemetry(chain)
            _uiState.update { curr ->
                val remaining = curr.loadingTelemetryChainIds - chain.chainId
                result.fold(
                    onSuccess = { telemetry ->
                        curr.copy(
                            loadingTelemetryChainIds = remaining,
                            telemetryByChainId = curr.telemetryByChainId + (chain.chainId to telemetry)
                        )
                    },
                    onFailure = { err ->
                        curr.copy(
                            loadingTelemetryChainIds = remaining,
                            telemetryErrors = curr.telemetryErrors + (chain.chainId to (err.message ?: "RPC unreachable"))
                        )
                    }
                )
            }
        }
    }

    fun showMessage(msg: String) {
        _uiState.update { it.copy(snackbarMessage = msg) }
    }

    fun clearSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    private fun ethStringToWei(ethStr: String): BigInteger {
        val cleaned = ethStr.trim()
        if (cleaned.isEmpty() || cleaned == "0") return BigInteger.ZERO
        return try {
            val bd = cleaned.toBigDecimal()
            bd.multiply(java.math.BigDecimal.TEN.pow(18)).toBigInteger()
        } catch (_: Exception) {
            BigInteger.ZERO
        }
    }
}
