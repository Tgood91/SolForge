package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.evm.*
import com.example.ui.theme.*
import com.example.viewmodel.StudioUiState

private enum class GasFnFilter(val label: String) {
    ALL("All"),
    WRITE("State-Mutating"),
    READ("View / Pure")
}

@Composable
fun GasProfilerSection(
    state: StudioUiState,
    onRunBenchmark: () -> Unit,
    onSelectEstimatorChain: (EvmChainSpec) -> Unit,
    onFetchTelemetry: (EvmChainSpec) -> Unit
) {
    val report = state.gasReport
    if (report == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                "Compile a contract to run per-function EVM gas profiling.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        return
    }

    val feeChains = remember {
        listOf(
            EvmChainRegistry.baseMainnet,
            EvmChainRegistry.baseSepolia,
            EvmChainRegistry.findByChainId(1L),
            EvmChainRegistry.findByChainId(10L),
            EvmChainRegistry.findByChainId(42161L),
            EvmChainRegistry.findByChainId(137L)
        )
    }

    val estimatorChain = state.gasEstimatorChain
    val liveTelemetry = state.telemetryByChainId[estimatorChain.chainId]
    val isLoadingRpc = estimatorChain.chainId in state.loadingTelemetryChainIds

    val defaultGwei = remember(estimatorChain.chainId, liveTelemetry?.gasPriceGwei) {
        liveTelemetry?.gasPriceGwei ?: when (estimatorChain.chainId) {
            8453L, 84532L -> 0.015
            10L -> 0.02
            42161L -> 0.05
            137L -> 30.0
            else -> 12.0
        }
    }
    var useCustomGwei by remember(estimatorChain.chainId) { mutableStateOf(false) }
    var customGwei by remember(estimatorChain.chainId) { mutableFloatStateOf(defaultGwei.toFloat().coerceIn(0.005f, 100f)) }
    val activeGwei = if (useCustomGwei) customGwei.toDouble() else defaultGwei

    var fnFilter by remember { mutableStateOf(GasFnFilter.ALL) }
    val filteredProfiles = remember(report.functionProfiles, fnFilter) {
        when (fnFilter) {
            GasFnFilter.ALL -> report.functionProfiles
            GasFnFilter.WRITE -> report.functionProfiles.filter { it.mutability != "view" && it.mutability != "pure" }
            GasFnFilter.READ -> report.functionProfiles.filter { it.mutability == "view" || it.mutability == "pure" }
        }
    }
    val peakFnGas = (report.functionProfiles.maxOfOrNull { it.maxGas } ?: 1L).coerceAtLeast(1L)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 28.dp)
    ) {
        // Multi-Chain Fee & Gas Price Simulator Card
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
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Chain Fee Estimator", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "${estimatorChain.name} • ${"%.4f".format(activeGwei)} Gwei" +
                                    if (liveTelemetry != null && !useCustomGwei) " (LIVE RPC)" else if (useCustomGwei) " (Simulated)" else " (Baseline)",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (liveTelemetry != null && !useCustomGwei) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary
                            )
                        }
                        FilledTonalButton(
                            onClick = {
                                useCustomGwei = false
                                onFetchTelemetry(estimatorChain)
                            },
                            enabled = !isLoadingRpc,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("gas_ping_rpc_button")
                        ) {
                            if (isLoadingRpc) {
                                CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Filled.Sensors, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                            Spacer(Modifier.width(6.dp))
                            Text("Live Gwei")
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(feeChains, key = { it.chainId }) { chain ->
                            FilterChip(
                                selected = estimatorChain.chainId == chain.chainId,
                                onClick = {
                                    useCustomGwei = false
                                    onSelectEstimatorChain(chain)
                                },
                                label = { Text(chain.name, style = MaterialTheme.typography.labelMedium) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            )
                        }
                    }

                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Simulate Gas Price (Gwei)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            "%.3f Gwei".format(activeGwei),
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = MonoFontFamily,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                    Slider(
                        value = activeGwei.toFloat().coerceIn(0.005f, 80f),
                        onValueChange = {
                            useCustomGwei = true
                            customGwei = it
                        },
                        valueRange = 0.005f..80f,
                        modifier = Modifier.testTag("gas_gwei_slider")
                    )
                }
            }
        }

        // Deployment Gas Breakdown Card
        item {
            val deployFeeNative = EvmGasProfiler.estimateFeeNative(report.totalDeployGas, activeGwei)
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
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("Deployment Cost Breakdown", style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${report.contractName} • ${report.runtimeSizeBytes} B • ${report.evmVersion.uppercase()}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                "%,d gas".format(report.totalDeployGas),
                                style = MaterialTheme.typography.titleMedium,
                                fontFamily = MonoFontFamily,
                                color = MaterialTheme.colorScheme.secondary,
                                maxLines = 1
                            )
                            Text(
                                "%.7f %s".format(deployFeeNative, estimatorChain.nativeSymbol),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.tertiary,
                                maxLines = 1
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    StackedGasBar(
                        segments = listOf(
                            report.deployBaseAndCreateGas to BaseCobalt,
                            report.deployCodeDepositGas to MoltenAmber,
                            report.deployStorageInitGas to SyntaxKeyword,
                            report.deployCalldataGas to EmeraldPass
                        )
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        LegendItem("Base + CREATE", "%,d".format(report.deployBaseAndCreateGas), BaseCobalt, Modifier.weight(1f))
                        LegendItem("Code Deposit", "%,d".format(report.deployCodeDepositGas), MoltenAmber, Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        LegendItem("Storage Init", "%,d".format(report.deployStorageInitGas), SyntaxKeyword, Modifier.weight(1f))
                        LegendItem("Calldata", "%,d".format(report.deployCalldataGas), EmeraldPass, Modifier.weight(1f))
                    }
                }
            }
        }

        // Live Benchmark CTA + Function Filter Row
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Per-Function Gas Analysis (${filteredProfiles.size})",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        "EIP-2929 cold/warm SLOAD, SSTORE, LOG & dispatch",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Button(
                    onClick = onRunBenchmark,
                    enabled = !state.isBenchmarkingGas,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("run_gas_benchmark_button")
                ) {
                    if (state.isBenchmarkingGas) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                    } else {
                        Icon(Icons.Filled.Speed, contentDescription = null, modifier = Modifier.size(17.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    Text("Benchmark")
                }
            }

            Spacer(Modifier.height(8.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(GasFnFilter.entries) { filter ->
                    FilterChip(
                        selected = fnFilter == filter,
                        onClick = { fnFilter = filter },
                        label = { Text(filter.label) },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }
            }
        }

        // Function Gas Profile Cards
        items(filteredProfiles, key = { "${it.signature}_${it.isStateGetter}" }) { profile ->
            FunctionGasCard(
                profile = profile,
                peakGas = peakFnGas,
                activeGwei = activeGwei,
                nativeSymbol = estimatorChain.nativeSymbol
            )
        }

        // Optimization Recommendations Section
        item {
            Text(
                "Optimization Diagnostics (${report.tips.size})",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = 4.dp)
            )
        }

        items(report.tips) { tip ->
            val tint = when (tip.severity) {
                GasSeverity.HIGH -> MaterialTheme.colorScheme.error
                GasSeverity.MEDIUM -> MaterialTheme.colorScheme.secondary
                GasSeverity.LOW -> MaterialTheme.colorScheme.tertiary
            }
            Surface(
                color = tint.copy(alpha = 0.09f),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, tint.copy(alpha = 0.35f))
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            tip.title,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        Surface(
                            color = tint.copy(alpha = 0.18f),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                tip.estimatedGasSaved,
                                style = MaterialTheme.typography.labelSmall,
                                color = tint,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        tip.detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun FunctionGasCard(
    profile: FunctionGasProfile,
    peakGas: Long,
    activeGwei: Double,
    nativeSymbol: String
) {
    var expanded by remember(profile.signature) { mutableStateOf(false) }
    val ratingColor = when (profile.efficiencyRating) {
        "Optimal" -> EmeraldPass
        "Lean" -> BaseCobaltBright
        "Moderate" -> MoltenAmber
        else -> CrimsonError
    }
    val estFee = EvmGasProfiler.estimateFeeNative(profile.avgGas, activeGwei)

    Surface(
        onClick = { expanded = !expanded },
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
                Column(modifier = Modifier.weight(1f).padding(end = 6.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = profile.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontFamily = MonoFontFamily,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Surface(
                            color = ratingColor.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = profile.efficiencyRating.uppercase(),
                                style = MaterialTheme.typography.labelSmall,
                                color = ratingColor,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Text(
                        text = "${profile.selector} • ${profile.mutability}" +
                            if (profile.isStateGetter) " getter" else "",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = "Expand gas profile details",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(Modifier.height(10.dp))

            // Balanced 3-column Min / Avg / Max Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                GasStatCell("MIN GAS", "%,d".format(profile.minGas), MaterialTheme.colorScheme.onSurfaceVariant, Modifier.weight(1f))
                GasStatCell("AVG EST", "%,d".format(profile.avgGas), ratingColor, Modifier.weight(1f))
                GasStatCell("MAX GAS", "%,d".format(profile.maxGas), MaterialTheme.colorScheme.onSurfaceVariant, Modifier.weight(1f))
            }

            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Est. Native Fee",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "%.7f %s".format(estFee, nativeSymbol),
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = MonoFontFamily,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            // Live Benchmark Comparison Badge if run
            profile.actualBenchmarkGas?.let { actual ->
                Spacer(Modifier.height(8.dp))
                Surface(
                    color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.7f),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Local EVM Benchmarked Gas",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                        Text(
                            "%,d gas".format(actual),
                            style = MaterialTheme.typography.labelMedium,
                            fontFamily = MonoFontFamily,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.tertiary
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // Relative Stacked Bar scaled against contract peak gas
            val scaleFraction = (profile.avgGas.toFloat() / peakGas.toFloat()).coerceIn(0.12f, 1f)
            Box(modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(scaleFraction)
                ) {
                    StackedGasBar(
                        segments = listOf(
                            profile.breakdown.baseAndCalldataGas to BaseCobalt,
                            profile.breakdown.storageGas to MoltenAmber,
                            profile.breakdown.computeAndDispatchGas to SyntaxKeyword,
                            profile.breakdown.eventsAndCallsGas to EmeraldPass
                        )
                    )
                }
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        LegendItem("Base / Calldata", "%,d".format(profile.breakdown.baseAndCalldataGas), BaseCobalt, Modifier.weight(1f))
                        LegendItem("Storage", "%,d".format(profile.breakdown.storageGas), MoltenAmber, Modifier.weight(1f))
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        LegendItem("Compute", "%,d".format(profile.breakdown.computeAndDispatchGas), SyntaxKeyword, Modifier.weight(1f))
                        LegendItem("Logs & Calls", "%,d".format(profile.breakdown.eventsAndCallsGas), EmeraldPass, Modifier.weight(1f))
                    }

                    Text(
                        text = "EIP-2929: ${profile.coldStorageReads} cold SLOAD • ${profile.warmStorageReads} warm SLOAD • ${profile.storageWrites} SSTORE • ${profile.eventEmissions} LOG" +
                            if (profile.breakdown.refundGas > 0) " • -${profile.breakdown.refundGas}g refund" else "",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    if (profile.opcodeHighlights.isNotEmpty()) {
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text("Top Opcode Cost Drivers", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                                profile.opcodeHighlights.forEach { (opLabel, gas) ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(opLabel, style = MaterialTheme.typography.labelSmall, fontFamily = MonoFontFamily)
                                        Text("%,d g".format(gas), style = MaterialTheme.typography.labelSmall, fontFamily = MonoFontFamily, color = MaterialTheme.colorScheme.primary)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StackedGasBar(segments: List<Pair<Long, Color>>) {
    val total = segments.sumOf { it.first }.coerceAtLeast(1L).toFloat()
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(9.dp)
            .clip(RoundedCornerShape(5.dp))
    ) {
        drawRoundRect(
            color = ObsidianOutlineSubtle,
            size = size,
            cornerRadius = CornerRadius(8f, 8f)
        )
        var x = 0f
        segments.forEach { (value, color) ->
            if (value > 0L) {
                val w = (value.toFloat() / total) * size.width
                drawRect(
                    color = color,
                    topLeft = Offset(x, 0f),
                    size = Size(w.coerceAtLeast(2f), size.height)
                )
                x += w
            }
        }
    }
}

@Composable
private fun LegendItem(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .background(color, CircleShape)
            )
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            value,
            style = MaterialTheme.typography.labelSmall,
            fontFamily = MonoFontFamily,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
    }
}

@Composable
private fun GasStatCell(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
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
            style = MaterialTheme.typography.labelMedium,
            fontFamily = MonoFontFamily,
            fontWeight = FontWeight.SemiBold,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
