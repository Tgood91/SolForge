package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.evm.ChainCategory
import com.example.evm.EvmChainRegistry
import com.example.evm.EvmChainSpec
import com.example.evm.LiveChainTelemetry
import com.example.ui.theme.MonoFontFamily
import com.example.viewmodel.StudioUiState

@Composable
fun ChainsScreen(
    state: StudioUiState,
    onSearchChange: (String) -> Unit,
    onSelectCategory: (ChainCategory?) -> Unit,
    onFetchTelemetry: (EvmChainSpec) -> Unit,
    onUseAsDeployTarget: (EvmChainSpec) -> Unit
) {
    val filteredChains = remember(state.chainSearchQuery, state.selectedChainCategory) {
        val q = state.chainSearchQuery.trim().lowercase()
        EvmChainRegistry.allChains.filter { chain ->
            val catMatch = state.selectedChainCategory == null || chain.category == state.selectedChainCategory
            val queryMatch = q.isEmpty() ||
                chain.name.lowercase().contains(q) ||
                chain.chainId.toString().contains(q) ||
                chain.nativeSymbol.lowercase().contains(q) ||
                chain.stackType.lowercase().contains(q) ||
                chain.evmTarget.lowercase().contains(q)
            catMatch && queryMatch
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text("EVM Chain Directory", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "${EvmChainRegistry.allChains.size} EVM chains • Specs, opcodes & live public JSON-RPC telemetry",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        OutlinedTextField(
            value = state.chainSearchQuery,
            onValueChange = onSearchChange,
            placeholder = { Text("Search chain name, ID (e.g. 8453), stack, or opcode...") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            trailingIcon = {
                if (state.chainSearchQuery.isNotEmpty()) {
                    IconButton(onClick = { onSearchChange("") }) {
                        Icon(Icons.Filled.Close, contentDescription = "Clear search")
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("chain_search_input")
        )

        Spacer(Modifier.height(8.dp))

        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                FilterChip(
                    selected = state.selectedChainCategory == null,
                    onClick = { onSelectCategory(null) },
                    label = { Text("All (${EvmChainRegistry.allChains.size})") },
                    modifier = Modifier.heightIn(min = 48.dp)
                )
            }
            items(ChainCategory.entries) { cat ->
                val count = EvmChainRegistry.allChains.count { it.category == cat }
                FilterChip(
                    selected = state.selectedChainCategory == cat,
                    onClick = { onSelectCategory(cat) },
                    label = { Text("${cat.label} ($count)") },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("chain_cat_${cat.name.lowercase()}")
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        if (filteredChains.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                    Icon(
                        imageVector = Icons.Filled.SearchOff,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(44.dp)
                    )
                    Spacer(Modifier.height(8.dp))
                    Text("No matching EVM chains", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Try another chain name, ID, or reset filters.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(12.dp))
                    FilledTonalButton(
                        onClick = {
                            onSearchChange("")
                            onSelectCategory(null)
                        },
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text("Reset Filters")
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 28.dp)
            ) {
                items(filteredChains, key = { it.chainId }) { chain ->
                    val telemetry = state.telemetryByChainId[chain.chainId]
                    val isLoading = chain.chainId in state.loadingTelemetryChainIds
                    val error = state.telemetryErrors[chain.chainId]
                    val isSelectedTarget = state.selectedDeployChain.chainId == chain.chainId

                    EvmChainDataCard(
                        chain = chain,
                        telemetry = telemetry,
                        isLoading = isLoading,
                        error = error,
                        isSelectedTarget = isSelectedTarget,
                        onFetchTelemetry = { onFetchTelemetry(chain) },
                        onUseAsDeployTarget = { onUseAsDeployTarget(chain) }
                    )
                }
            }
        }
    }
}

@Composable
private fun EvmChainDataCard(
    chain: EvmChainSpec,
    telemetry: LiveChainTelemetry?,
    isLoading: Boolean,
    error: String?,
    isSelectedTarget: Boolean,
    onFetchTelemetry: () -> Unit,
    onUseAsDeployTarget: () -> Unit
) {
    val badgeColor = when (chain.category) {
        ChainCategory.BASE -> MaterialTheme.colorScheme.primary
        ChainCategory.LOCAL -> MaterialTheme.colorScheme.tertiary
        ChainCategory.TESTNET -> MaterialTheme.colorScheme.secondary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(
            width = if (isSelectedTarget) 1.5.dp else 1.dp,
            color = if (isSelectedTarget) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = chain.name,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Surface(
                            color = badgeColor.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = if (chain.isTestnet) "TESTNET" else chain.category.label.uppercase(),
                                style = MaterialTheme.typography.labelSmall,
                                color = badgeColor,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "ID ${chain.chainId} • ${chain.stackType} • ${chain.nativeSymbol}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(6.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Text(
                        text = chain.evmTarget.uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            // Core EVM Specs Grid
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                SpecPair("Block Time", if (chain.blockTimeSec == 0.0) "Instant" else "${chain.blockTimeSec}s", Modifier.weight(1f))
                SpecPair("Gas Limit", "${chain.blockGasLimit / 1_000_000L}M", Modifier.weight(1f))
                SpecPair("EIP-1559", if (chain.eip1559Supported) "Yes" else "Legacy", Modifier.weight(1f))
                SpecPair("4844 Blobs", if (chain.eip4844Blobs) "Yes" else "No", Modifier.weight(1f))
            }

            Spacer(Modifier.height(8.dp))

            // Supported Opcodes strip
            Text(
                text = "Opcodes: ${chain.supportedOpcodes.joinToString(" · ")}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "RPC: ${chain.rpcUrl}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            // Live RPC Telemetry panel if fetched
            if (telemetry != null) {
                Spacer(Modifier.height(10.dp))
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.35f))
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                "LIVE RPC  •  ${telemetry.latencyMs}ms",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.tertiary,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                "${telemetry.txCount} txs in latest block",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            SpecPair("Head Block", "#%,d".format(telemetry.blockNumber))
                            SpecPair("Gas Price", "%.4f Gwei".format(telemetry.gasPriceGwei))
                            telemetry.baseFeeGwei?.let {
                                SpecPair("Base Fee", "%.4f Gwei".format(it))
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Block Gas Utilization", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${(telemetry.utilizationPercent * 100f).toInt()}%", style = MaterialTheme.typography.labelSmall)
                        }
                        Spacer(Modifier.height(4.dp))
                        LinearProgressIndicator(
                            progress = { telemetry.utilizationPercent.coerceAtLeast(0.02f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(5.dp)
                                .clip(RoundedCornerShape(4.dp)),
                            color = MaterialTheme.colorScheme.tertiary,
                            trackColor = MaterialTheme.colorScheme.outlineVariant
                        )
                    }
                }
            } else if (error != null) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "RPC check failed: $error",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (chain.category != ChainCategory.LOCAL) {
                    OutlinedButton(
                        onClick = onFetchTelemetry,
                        enabled = !isLoading,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("fetch_rpc_${chain.chainId}")
                    ) {
                        if (isLoading) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Filled.Sensors, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(if (telemetry != null) "Refresh RPC" else "Live RPC", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Button(
                    onClick = onUseAsDeployTarget,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("select_target_${chain.chainId}"),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(
                        if (isSelectedTarget) Icons.Filled.Check else Icons.Filled.RocketLaunch,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(if (isSelectedTarget) "Active Target" else "Deploy Target", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun SpecPair(label: String, value: String, modifier: Modifier = Modifier) {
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
            style = MaterialTheme.typography.labelLarge,
            fontFamily = MonoFontFamily,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
