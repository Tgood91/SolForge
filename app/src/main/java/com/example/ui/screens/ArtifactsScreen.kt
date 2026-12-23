package com.example.ui.screens

import android.content.ClipData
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
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.compiler.CompiledContractArtifact
import com.example.compiler.SolidityCompiler
import com.example.ui.theme.MonoFontFamily
import com.example.viewmodel.StudioUiState
import kotlinx.coroutines.launch

private enum class ArtifactViewMode(val label: String) {
    GAS("Gas Profiler"),
    ABI("ABI"),
    EVM("EVM & Bytecode"),
    AST("AST Tree"),
    STORAGE("Storage Slots")
}

@Composable
fun ArtifactsScreen(
    state: StudioUiState,
    onSelectArtifact: (String) -> Unit,
    onCompile: () -> Unit,
    onRunGasBenchmark: () -> Unit,
    onSelectGasChain: (com.example.evm.EvmChainSpec) -> Unit,
    onFetchTelemetry: (com.example.evm.EvmChainSpec) -> Unit,
    onConsumeRequestedMode: () -> Unit,
    onCopyFeedback: (String) -> Unit
) {
    val clipboard = LocalClipboard.current
    val coroutineScope = rememberCoroutineScope()
    val copyToClipboard: (String, String) -> Unit = { label, text ->
        coroutineScope.launch {
            clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(label, text)))
        }
    }
    var mode by remember { mutableStateOf(ArtifactViewMode.GAS) }
    LaunchedEffect(state.requestedArtifactMode) {
        when (state.requestedArtifactMode) {
            "GAS" -> {
                mode = ArtifactViewMode.GAS
                onConsumeRequestedMode()
            }
            "ABI" -> {
                mode = ArtifactViewMode.ABI
                onConsumeRequestedMode()
            }
        }
    }
    val artifacts = state.compiledArtifactsByName.values.toList()
    val active = state.activeArtifact

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text("Build Artifacts", style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    text = "${artifacts.size} compiled contract${if (artifacts.size == 1) "" else "s"} • EVM ${state.compilerSettings.evmVersion}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            FilledTonalButton(
                onClick = onCompile,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("artifacts_recompile_button")
            ) {
                Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Rebuild", maxLines = 1)
            }
        }

        Spacer(Modifier.height(12.dp))

        // Contract Selector Chips
        if (artifacts.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(artifacts, key = { it.contractName }) { art ->
                    FilterChip(
                        selected = active?.contractName == art.contractName,
                        onClick = { onSelectArtifact(art.contractName) },
                        label = {
                            Text(
                                text = "${art.contractName} (${art.runtimeSizeBytes}B)",
                                fontFamily = MonoFontFamily,
                                style = MaterialTheme.typography.labelMedium
                            )
                        },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        // Mode Tabs
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(ArtifactViewMode.entries) { tab ->
                FilterChip(
                    selected = mode == tab,
                    onClick = { mode = tab },
                    label = { Text(tab.label, style = MaterialTheme.typography.labelLarge) },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("artifact_mode_${tab.name.lowercase()}")
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        if (active == null) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = Icons.Filled.BuildCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(48.dp)
                    )
                    Spacer(Modifier.height(8.dp))
                    Text("No compiled artifacts yet", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Compile a Solidity contract in the Editor tab to inspect ABI, EVM bytecode, AST, and storage layout.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            return
        }

        // Metric Summary Strip
        ArtifactSummaryBanner(active)
        Spacer(Modifier.height(12.dp))

        when (mode) {
            ArtifactViewMode.GAS -> GasProfilerSection(
                state = state,
                onRunBenchmark = onRunGasBenchmark,
                onSelectEstimatorChain = onSelectGasChain,
                onFetchTelemetry = onFetchTelemetry
            )
            ArtifactViewMode.ABI -> AbiInspectorSection(
                artifact = active,
                onCopyAbi = {
                    copyToClipboard("${active.contractName} ABI", active.abiJson)
                    onCopyFeedback("Copied ${active.contractName} ABI JSON")
                }
            )
            ArtifactViewMode.EVM -> EvmBytecodeSection(
                artifact = active,
                onCopyCreation = {
                    copyToClipboard("${active.contractName} Creation Bytecode", active.creationBytecodeHex)
                    onCopyFeedback("Copied creation bytecode (${active.creationSizeBytes} B)")
                },
                onCopyRuntime = {
                    copyToClipboard("${active.contractName} Runtime Bytecode", active.runtimeBytecodeHex)
                    onCopyFeedback("Copied runtime bytecode (${active.runtimeSizeBytes} B)")
                }
            )
            ArtifactViewMode.AST -> AstTreeSection(
                astText = state.compilationResult?.astTreeText ?: "Compile this file to view full SourceUnit AST."
            )
            ArtifactViewMode.STORAGE -> StorageLayoutSection(artifact = active)
        }
    }
}

@Composable
private fun ArtifactSummaryBanner(artifact: CompiledContractArtifact) {
    val sizeRatio = (artifact.runtimeSizeBytes.toFloat() / SolidityCompiler.EIP_170_LIMIT_BYTES).coerceIn(0f, 1f)
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                MetricMini("Runtime Size", "${artifact.runtimeSizeBytes} B", Modifier.weight(1f))
                MetricMini("Est. Deploy Gas", "%,d".format(artifact.estimatedDeployGas), Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                MetricMini("Selectors", "${artifact.functionSelectors.size}", Modifier.weight(1f))
                MetricMini("Opt Saved", "${artifact.optimizerSavingsBytes} B", Modifier.weight(1f))
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    "EIP-170 Limit",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "${artifact.runtimeSizeBytes} / 24,576 B (${"%.1f".format(sizeRatio * 100f)}%)",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (sizeRatio > 0.9f) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary
                )
            }
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { sizeRatio.coerceAtLeast(0.02f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(4.dp)),
                color = if (sizeRatio > 0.9f) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.outlineVariant
            )
        }
    }
}

@Composable
private fun MetricMini(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            value,
            style = MaterialTheme.typography.titleSmall,
            fontFamily = MonoFontFamily,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun AbiInspectorSection(
    artifact: CompiledContractArtifact,
    onCopyAbi: () -> Unit
) {
    var showRawJson by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "${artifact.abiItems.size} ABI Entries",
                style = MaterialTheme.typography.titleSmall
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = showRawJson,
                    onClick = { showRawJson = !showRawJson },
                    label = { Text(if (showRawJson) "Cards" else "Raw JSON") },
                    modifier = Modifier.heightIn(min = 48.dp)
                )
                FilledTonalButton(
                    onClick = onCopyAbi,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("copy_abi_button")
                ) {
                    Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Copy ABI")
                }
            }
        }
        Spacer(Modifier.height(8.dp))

        if (showRawJson) {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Text(
                            text = artifact.abiJson,
                            fontFamily = MonoFontFamily,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                    Spacer(Modifier.height(24.dp))
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                items(artifact.abiItems) { item ->
                    val badgeColor = when {
                        item.type == "event" -> MaterialTheme.colorScheme.tertiary
                        item.type == "error" -> MaterialTheme.colorScheme.error
                        item.stateMutability == "view" || item.stateMutability == "pure" -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.secondary
                    }
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = item.name.ifEmpty { item.type },
                                    style = MaterialTheme.typography.titleMedium,
                                    fontFamily = MonoFontFamily,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                                )
                                Surface(
                                    color = badgeColor.copy(alpha = 0.16f),
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Text(
                                        text = item.stateMutability.ifEmpty { item.type }.uppercase(),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = badgeColor,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                            }
                            item.selector?.let { sel ->
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = if (item.type == "event") "topic0: $sel" else "selector: $sel",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (item.inputs.isNotEmpty()) {
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = "in: (${item.inputs.joinToString(", ") { "${it.typeName} ${it.name}".trim() }})",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = MonoFontFamily
                                )
                            }
                            if (item.outputs.isNotEmpty()) {
                                Text(
                                    text = "out: (${item.outputs.joinToString(", ") { it.typeName }})",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = MonoFontFamily,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EvmBytecodeSection(
    artifact: CompiledContractArtifact,
    onCopyCreation: () -> Unit,
    onCopyRuntime: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        item {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Creation Bytecode (${artifact.creationSizeBytes} B)", style = MaterialTheme.typography.titleSmall)
                        TextButton(onClick = onCopyCreation, modifier = Modifier.heightIn(min = 48.dp)) {
                            Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Copy")
                        }
                    }
                    Text(
                        text = artifact.creationBytecodeHex.take(260) + if (artifact.creationBytecodeHex.length > 260) "..." else "",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Runtime Bytecode (${artifact.runtimeSizeBytes} B)", style = MaterialTheme.typography.titleSmall)
                        TextButton(onClick = onCopyRuntime, modifier = Modifier.heightIn(min = 48.dp)) {
                            Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Copy")
                        }
                    }
                    Text(
                        text = artifact.runtimeBytecodeHex.take(260) + if (artifact.runtimeBytecodeHex.length > 260) "..." else "",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }

        item {
            Text(
                "Disassembled EVM Opcodes (${artifact.assembly.size} instructions)",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(top = 4.dp)
            )
        }

        items(artifact.assembly.take(180)) { instr ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(6.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "0x" + instr.offset.toString(16).padStart(4, '0'),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(54.dp)
                )
                Text(
                    text = instr.opcode,
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = MonoFontFamily,
                    color = if (instr.opcode.startsWith("PUSH")) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.width(92.dp)
                )
                Text(
                    text = instr.operandHex?.let { "0x$it" } ?: "",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                instr.comment?.let { c ->
                    Text(
                        text = "; $c",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun AstTreeSection(astText: String) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        item {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Text(
                    text = astText,
                    fontFamily = MonoFontFamily,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(14.dp)
                )
            }
        }
    }
}

@Composable
private fun StorageLayoutSection(artifact: CompiledContractArtifact) {
    if (artifact.storageLayout.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                "No persistent EVM storage slots allocated (stateless / constants only).",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        items(artifact.storageLayout) { slot ->
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = slot.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontFamily = MonoFontFamily
                        )
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = "SLOT ${slot.slot} (+${slot.byteOffset}B)",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "${slot.typeName}  •  ${slot.byteSize} / 32 bytes" +
                            if (slot.isMapping) "  •  keccak256(key . ${slot.slot})" else "",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { (slot.byteSize / 32f).coerceIn(0.05f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(4.dp)),
                        color = if (slot.isMapping) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.outlineVariant
                    )
                }
            }
        }
    }
}
