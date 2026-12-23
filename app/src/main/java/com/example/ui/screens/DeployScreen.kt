package com.example.ui.screens

import android.content.ClipData
import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.compiler.AbiItem
import com.example.compiler.CompiledContractArtifact
import com.example.compiler.SolidityCompiler
import com.example.evm.*
import com.example.ui.theme.MonoFontFamily
import com.example.viewmodel.StudioUiState
import kotlinx.coroutines.launch

@Composable
fun DeployScreen(
    state: StudioUiState,
    onSelectChain: (EvmChainSpec) -> Unit,
    onSelectArtifact: (String) -> Unit,
    onSelectAccount: (Int) -> Unit,
    onDeployLocal: (CompiledContractArtifact, List<String>, String) -> Unit,
    onCallFunction: (String, String, List<String>, String) -> Unit,
    onMineBlock: () -> Unit,
    onWarpTime: (Long) -> Unit,
    onResetEvm: () -> Unit,
    onFetchTelemetry: (EvmChainSpec) -> Unit,
    onGoToChains: () -> Unit,
    onCopyFeedback: (String) -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val coroutineScope = rememberCoroutineScope()
    val copyToClipboard: (String, String) -> Unit = { label, text ->
        coroutineScope.launch {
            clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(label, text)))
        }
    }
    val deployableArtifacts = remember(state.compiledArtifactsByName) {
        state.compiledArtifactsByName.values.filter { !it.contractName.endsWith("Test") }
            .ifEmpty { state.compiledArtifactsByName.values.toList() }
    }
    val selectedArtifact = state.activeArtifact?.takeIf { it in deployableArtifacts }
        ?: deployableArtifacts.firstOrNull()

    val featuredChains = remember(state.selectedDeployChain) {
        buildList {
            add(EvmChainRegistry.localSandbox)
            add(EvmChainRegistry.baseSepolia)
            add(EvmChainRegistry.baseMainnet)
            if (state.selectedDeployChain.chainId !in listOf(31337L, 84532L, 8453L)) {
                add(state.selectedDeployChain)
            }
        }
    }

    var constructorInputs by remember(selectedArtifact?.contractName) {
        val defaults = selectedArtifact?.ast?.constructor?.params?.mapIndexed { idx, p ->
            when {
                p.typeName.startsWith("address") -> state.localAccounts.getOrNull(idx + 1)?.address ?: LocalEvm.DEFAULT_DEV_ACCOUNTS[1].second
                p.typeName == "bool" -> "false"
                p.typeName.startsWith("uint") -> if (p.name.contains("lock", true)) "60" else "10"
                else -> ""
            }
        }.orEmpty()
        mutableStateOf(defaults)
    }
    var valueEth by remember { mutableStateOf("0") }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .imePadding()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp)
    ) {
        // Header
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text("Deploy & Interact", style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        text = "${state.selectedDeployChain.name} • ID ${state.selectedDeployChain.chainId}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                TextButton(
                    onClick = onGoToChains,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("All 34 Chains")
                }
            }
        }

        // Target Network Chips (Local EVM, Base Sepolia, Base Mainnet, + custom from Chains tab)
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(featuredChains, key = { it.chainId }) { chain ->
                    FilterChip(
                        selected = state.selectedDeployChain.chainId == chain.chainId,
                        onClick = { onSelectChain(chain) },
                        label = {
                            Text(
                                text = when (chain.chainId) {
                                    31337L -> "Local EVM (31337)"
                                    84532L -> "Base Sepolia (84532)"
                                    8453L -> "Base Mainnet (8453)"
                                    else -> "${chain.name} (${chain.chainId})"
                                },
                                style = MaterialTheme.typography.labelLarge
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = if (chain.category == ChainCategory.LOCAL) Icons.Filled.Memory else Icons.Filled.Public,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("deploy_chain_${chain.chainId}")
                    )
                }
            }
        }

        // Contract selector chips
        if (deployableArtifacts.isNotEmpty()) {
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(deployableArtifacts, key = { it.contractName }) { art ->
                        FilterChip(
                            selected = selectedArtifact?.contractName == art.contractName,
                            onClick = { onSelectArtifact(art.contractName) },
                            label = { Text(art.contractName, fontFamily = MonoFontFamily) },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                    }
                }
            }
        }

        if (state.selectedDeployChain.category == ChainCategory.LOCAL) {
            // LOCAL EVM DEVNET CONTROLS
            item {
                LocalDevnetControlCard(
                    state = state,
                    valueEth = valueEth,
                    onValueEthChange = { valueEth = it },
                    onSelectAccount = onSelectAccount,
                    onMineBlock = onMineBlock,
                    onWarpTime = onWarpTime,
                    onResetEvm = onResetEvm
                )
            }

            // LOCAL DEPLOYMENT FORM
            if (selectedArtifact != null) {
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "Deploy ${selectedArtifact.contractName}",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontFamily = MonoFontFamily
                                )
                                Text(
                                    "est. %,d gas".format(selectedArtifact.estimatedDeployGas),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                            }

                            val ctorParams = selectedArtifact.ast.constructor?.params.orEmpty()
                            if (ctorParams.isNotEmpty()) {
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    "Constructor Arguments",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.height(6.dp))
                                ctorParams.forEachIndexed { idx, param ->
                                    OutlinedTextField(
                                        value = constructorInputs.getOrNull(idx).orEmpty(),
                                        onValueChange = { newVal ->
                                            val mutable = constructorInputs.toMutableList()
                                            while (mutable.size <= idx) mutable.add("")
                                            mutable[idx] = newVal
                                            constructorInputs = mutable
                                        },
                                        label = { Text("${param.name.ifEmpty { "arg$idx" }} (${param.typeName})") },
                                        singleLine = true,
                                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFontFamily),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(bottom = 8.dp)
                                            .testTag("ctor_arg_$idx")
                                    )
                                }
                            }

                            Spacer(Modifier.height(8.dp))
                            Button(
                                onClick = { onDeployLocal(selectedArtifact, constructorInputs, valueEth) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("deploy_local_button"),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Icon(Icons.Filled.RocketLaunch, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.action_deploy_local))
                            }
                        }
                    }
                }
            }

            // LAST CALL OUTPUT & TRACE
            state.lastCallResult?.let { last ->
                item {
                    LastExecutionBanner(last)
                }
            }

            // DEPLOYED CONTRACTS INTERACTION LIST
            item {
                Text(
                    "Deployed Contracts (${state.deployedContracts.size})",
                    style = MaterialTheme.typography.titleMedium
                )
            }

            if (state.deployedContracts.isEmpty()) {
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                Icons.Filled.Inventory2,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(36.dp)
                            )
                            Spacer(Modifier.height(8.dp))
                            Text("No contracts deployed on Local EVM yet", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Tap Deploy to Local EVM above to instantiate a live contract and invoke ABI functions.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(state.deployedContracts, key = { it.address }) { instance ->
                    val gasByFn = remember(state.gasReport, instance.contractName) {
                        if (state.gasReport?.contractName == instance.contractName) {
                            state.gasReport.functionProfiles.associate { it.name to it.avgGas }
                        } else {
                            emptyMap()
                        }
                    }
                    DeployedContractCard(
                        instance = instance,
                        valueEth = valueEth,
                        estimatedGasByFn = gasByFn,
                        onCallFunction = onCallFunction,
                        onCopyAddress = {
                            copyToClipboard("Contract Address", instance.address)
                            onCopyFeedback("Copied address ${instance.address.take(12)}...")
                        }
                    )
                }
            }

            // RECENT EVENT LOGS
            if (state.allEventLogs.isNotEmpty()) {
                item {
                    Text(
                        "Emitted Event Logs (${state.allEventLogs.size})",
                        style = MaterialTheme.typography.titleMedium
                    )
                }
                items(state.allEventLogs.take(12)) { log ->
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.3f))
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    "${log.contractName}.${log.eventName}",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontFamily = MonoFontFamily,
                                    color = MaterialTheme.colorScheme.tertiary
                                )
                                Text(
                                    "Block #${log.blockNumber}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                "topic0: ${log.topic0.take(26)}...",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (log.args.isNotEmpty()) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    log.args.joinToString("  •  ") { "${it.first}: ${it.second}" },
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = MonoFontFamily
                                )
                            }
                        }
                    }
                }
            }
        } else {
            // REMOTE EVM CHAIN DEPLOYMENT BLUEPRINT (BASE SEPOLIA / BASE MAINNET / ALL 34 CHAINS)
            item {
                RemoteChainBlueprintSection(
                    chain = state.selectedDeployChain,
                    artifact = selectedArtifact,
                    constructorInputs = constructorInputs,
                    onConstructorInputsChange = { constructorInputs = it },
                    telemetry = state.telemetryByChainId[state.selectedDeployChain.chainId],
                    isLoadingTelemetry = state.selectedDeployChain.chainId in state.loadingTelemetryChainIds,
                    compilerSettings = state.compilerSettings,
                    onRefreshTelemetry = { onFetchTelemetry(state.selectedDeployChain) },
                    onCopyScript = { script ->
                        copyToClipboard("Foundry Deploy Script", script)
                        onCopyFeedback("Copied ${state.selectedDeployChain.name} Foundry deploy script")
                    },
                    onCopyCalldata = { calldata ->
                        copyToClipboard("Deployment Calldata", calldata)
                        onCopyFeedback("Copied ABI-encoded deployment calldata")
                    },
                    onShareScript = { script ->
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, "SolForge Deploy Script — ${selectedArtifact?.contractName} (${state.selectedDeployChain.name})")
                            putExtra(Intent.EXTRA_TEXT, script)
                        }
                        context.startActivity(Intent.createChooser(intent, "Export Deployment Script"))
                    }
                )
            }
        }
    }
}

@Composable
private fun LocalDevnetControlCard(
    state: StudioUiState,
    valueEth: String,
    onValueEthChange: (String) -> Unit,
    onSelectAccount: (Int) -> Unit,
    onMineBlock: () -> Unit,
    onWarpTime: (Long) -> Unit,
    onResetEvm: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Filled.Terminal, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(18.dp))
                    Column {
                        Text("Local EVM Sandbox", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Block #${state.localBlockNumber} • ts ${state.localBlockTimestamp}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Row {
                    IconButton(onClick = onMineBlock, modifier = Modifier.testTag("mine_block_button")) {
                        Icon(Icons.Filled.AddBox, contentDescription = stringResource(R.string.cd_mine_block), tint = MaterialTheme.colorScheme.primary)
                    }
                    IconButton(onClick = { onWarpTime(3600L) }, modifier = Modifier.testTag("warp_time_button")) {
                        Icon(Icons.Filled.FastForward, contentDescription = "Warp local block timestamp +1 hour", tint = MaterialTheme.colorScheme.secondary)
                    }
                    IconButton(onClick = onResetEvm, modifier = Modifier.testTag("reset_evm_button")) {
                        Icon(Icons.Filled.RestartAlt, contentDescription = stringResource(R.string.cd_reset_evm), tint = MaterialTheme.colorScheme.error)
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            Text("Active Signer (msg.sender)", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(6.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.localAccounts, key = { it.index }) { acc ->
                    FilterChip(
                        selected = acc.index == state.selectedAccountIndex,
                        onClick = { onSelectAccount(acc.index) },
                        label = {
                            Text(
                                "${acc.label.substringBefore(" (")} • ${acc.address.take(8)}…",
                                style = MaterialTheme.typography.labelSmall
                            )
                        },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }
            }
            state.activeAccount?.let { acc ->
                Spacer(Modifier.height(4.dp))
                Text(
                    "${acc.address}  •  ${acc.balanceEthFormatted}  •  nonce ${acc.nonce}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = valueEth,
                onValueChange = onValueEthChange,
                label = { Text("msg.value (ETH for payable calls)") },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFontFamily),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun LastExecutionBanner(call: EvmCallResult) {
    val accent = if (call.success) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error
    var showTrace by remember(call.txHash) { mutableStateOf(false) }

    Surface(
        color = accent.copy(alpha = 0.10f),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.4f))
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                    Icon(
                        imageVector = if (call.success) Icons.Filled.CheckCircle else Icons.Filled.Cancel,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(18.dp)
                    )
                    Column {
                        Text(
                            text = "${call.functionName}() • ${if (call.success) "SUCCESS" else "REVERTED"}",
                            style = MaterialTheme.typography.labelLarge,
                            fontFamily = MonoFontFamily,
                            color = accent
                        )
                        Text(
                            text = if (call.success) {
                                "out: ${call.returnValues.joinToString(", ").ifEmpty { "void" }}  •  %,d gas".format(call.gasUsed)
                            } else {
                                "reason: ${call.revertReason}"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = MonoFontFamily
                        )
                    }
                }
                TextButton(onClick = { showTrace = !showTrace }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(if (showTrace) "Hide Trace" else "Trace (${call.trace.size})")
                }
            }
            AnimatedVisibility(visible = showTrace && call.trace.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    call.trace.take(15).forEach { step ->
                        Text(
                            text = "#${step.step} [${step.op}] ${step.detail} (${step.gasCost}g)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DeployedContractCard(
    instance: DeployedContractInstance,
    valueEth: String,
    estimatedGasByFn: Map<String, Long>,
    onCallFunction: (String, String, List<String>, String) -> Unit,
    onCopyAddress: () -> Unit
) {
    var expanded by remember(instance.address) { mutableStateOf(true) }
    var showStorage by remember(instance.address) { mutableStateOf(false) }
    val callableAbi = remember(instance.artifact) {
        instance.artifact.abiItems.filter { it.type == "function" }
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        instance.contractName,
                        style = MaterialTheme.typography.titleMedium,
                        fontFamily = MonoFontFamily
                    )
                    Text(
                        "${instance.address.take(14)}...${instance.address.takeLast(6)} • Block #${instance.deployedBlock}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Row {
                    IconButton(onClick = onCopyAddress) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy contract address", modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = { showStorage = !showStorage }) {
                        Icon(
                            Icons.Filled.Storage,
                            contentDescription = "Toggle contract storage view",
                            tint = if (showStorage) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(onClick = { expanded = !expanded }) {
                        Icon(
                            if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                            contentDescription = "Toggle contract interaction panel"
                        )
                    }
                }
            }

            AnimatedVisibility(visible = showStorage) {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Live State Variables & Storage Slots", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
                        instance.stateVars.forEach { (name, value) ->
                            Text(
                                "$name = ${value.display()}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        if (instance.rawSlots.isNotEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            Text("Raw 32-Byte Slots:", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            instance.rawSlots.entries.take(6).forEach { (slot, word) ->
                                Text(
                                    "${slot.take(12)}… -> ${word.take(18)}…",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    callableAbi.forEach { fn ->
                        AbiFunctionInvokerRow(
                            fn = fn,
                            estimatedGas = estimatedGasByFn[fn.name],
                            onInvoke = { args -> onCallFunction(instance.address, fn.name, args, valueEth) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AbiFunctionInvokerRow(
    fn: AbiItem,
    estimatedGas: Long?,
    onInvoke: (List<String>) -> Unit
) {
    val isReadOnly = fn.stateMutability == "view" || fn.stateMutability == "pure"
    val isPayable = fn.stateMutability == "payable"
    val buttonColor = when {
        isReadOnly -> MaterialTheme.colorScheme.primary
        isPayable -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.secondary
    }
    var argValues by remember(fn.name) {
        mutableStateOf(List(fn.inputs.size) { "" })
    }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = fn.name,
                        style = MaterialTheme.typography.labelLarge,
                        fontFamily = MonoFontFamily,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = buildString {
                            append(fn.stateMutability)
                            if (!fn.selector.isNullOrEmpty()) append(" • ${fn.selector}")
                            if (estimatedGas != null) append(" • ~%,d g".format(estimatedGas))
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Button(
                    onClick = { onInvoke(argValues) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = buttonColor,
                        contentColor = if (isReadOnly) Color.White else MaterialTheme.colorScheme.background
                    ),
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("invoke_${fn.name}")
                ) {
                    Text(if (isReadOnly) "Call" else "Transact", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                }
            }

            if (fn.inputs.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                fn.inputs.forEachIndexed { idx, p ->
                    OutlinedTextField(
                        value = argValues.getOrNull(idx).orEmpty(),
                        onValueChange = { v ->
                            val next = argValues.toMutableList()
                            next[idx] = v
                            argValues = next
                        },
                        label = { Text("${p.name.ifEmpty { "param$idx" }} (${p.typeName})") },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFontFamily),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 4.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun RemoteChainBlueprintSection(
    chain: EvmChainSpec,
    artifact: CompiledContractArtifact?,
    constructorInputs: List<String>,
    onConstructorInputsChange: (List<String>) -> Unit,
    telemetry: LiveChainTelemetry?,
    isLoadingTelemetry: Boolean,
    compilerSettings: com.example.compiler.CompilerSettings,
    onRefreshTelemetry: () -> Unit,
    onCopyScript: (String) -> Unit,
    onCopyCalldata: (String) -> Unit,
    onShareScript: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Creator Program Compliant Blueprint Notice
        Surface(
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
        ) {
            Row(
                modifier = Modifier.padding(14.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.Top
            ) {
                Icon(Icons.Filled.VerifiedUser, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Column {
                    Text(
                        "${chain.name} Deployment Blueprint",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Generates verified ABI-encoded creation calldata, live RPC gas estimates, and ready-to-run Foundry deploy scripts for ${chain.name} (Chain ID ${chain.chainId}) without embedding a live wallet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // Live RPC Telemetry Card for Target Chain
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("${chain.name} Live Telemetry", style = MaterialTheme.typography.titleSmall)
                        Text(chain.rpcUrl, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    FilledTonalButton(
                        onClick = onRefreshTelemetry,
                        enabled = !isLoadingTelemetry,
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        if (isLoadingTelemetry) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                        Spacer(Modifier.width(6.dp))
                        Text("Ping RPC")
                    }
                }
                Spacer(Modifier.height(10.dp))
                if (telemetry != null) {
                    val estCostEth = if (artifact != null) {
                        (artifact.estimatedDeployGas * telemetry.gasPriceGwei) / 1_000_000_000.0
                    } else 0.0
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Block", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("#%,d".format(telemetry.blockNumber), style = MaterialTheme.typography.titleSmall, fontFamily = MonoFontFamily, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Gas Price", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("%.4f Gwei".format(telemetry.gasPriceGwei), style = MaterialTheme.typography.titleSmall, fontFamily = MonoFontFamily, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Deploy Fee", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                "%.6f %s".format(estCostEth, chain.nativeSymbol),
                                style = MaterialTheme.typography.titleSmall,
                                fontFamily = MonoFontFamily,
                                color = MaterialTheme.colorScheme.tertiary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                } else {
                    Text(
                        "Tap Ping RPC to fetch real-time block height & EIP-1559 gas fees from ${chain.name}.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        if (artifact != null) {
            // Pre-flight Verification Checklist
            val sizeOk = artifact.runtimeSizeBytes <= SolidityCompiler.EIP_170_LIMIT_BYTES
            val evmCompatible = chain.evmTarget == compilerSettings.evmVersion || compilerSettings.evmVersion == "paris"

            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Pre-Flight Checks (${artifact.contractName})", style = MaterialTheme.typography.titleSmall)
                    CheckRow("EIP-170 Bytecode Size (${artifact.runtimeSizeBytes} / 24,576 B)", sizeOk)
                    CheckRow("EVM Target Compatibility (${compilerSettings.evmVersion} -> ${chain.evmTarget})", evmCompatible)
                    CheckRow("Bytecode Optimizer (${if (compilerSettings.optimizerEnabled) "${compilerSettings.optimizerRuns} runs" else "Disabled"})", compilerSettings.optimizerEnabled)

                    val ctorParams = artifact.ast.constructor?.params.orEmpty()
                    if (ctorParams.isNotEmpty()) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Text("Constructor ABI Encoder", style = MaterialTheme.typography.labelMedium)
                        ctorParams.forEachIndexed { idx, p ->
                            OutlinedTextField(
                                value = constructorInputs.getOrNull(idx).orEmpty(),
                                onValueChange = { v ->
                                    val next = constructorInputs.toMutableList()
                                    while (next.size <= idx) next.add("")
                                    next[idx] = v
                                    onConstructorInputsChange(next)
                                },
                                label = { Text("${p.name.ifEmpty { "arg$idx" }} (${p.typeName})") },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFontFamily),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }

                    val encodedCalldata = remember(artifact, constructorInputs) {
                        EvmChainRegistry.encodeConstructorCalldata(artifact, constructorInputs)
                    }
                    val deployScript = remember(artifact, chain, constructorInputs) {
                        EvmChainRegistry.generateFoundryDeployScript(artifact, chain, constructorInputs)
                    }

                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Text(
                            text = deployScript,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(12.dp)
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { onCopyCalldata(encodedCalldata) },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                        ) {
                            Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Calldata", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = { onCopyScript(deployScript) },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                        ) {
                            Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Copy Script", maxLines = 1)
                        }
                    }
                    Button(
                        onClick = { onShareScript(deployScript) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("export_blueprint_button"),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.action_export_blueprint), maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun CheckRow(label: String, ok: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(
            imageVector = if (ok) Icons.Filled.CheckCircle else Icons.Filled.Warning,
            contentDescription = null,
            tint = if (ok) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.secondary,
            modifier = Modifier.size(16.dp)
        )
        Text(label, style = MaterialTheme.typography.bodySmall)
    }
}
