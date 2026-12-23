package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.compiler.CompilerSettings
import com.example.ui.components.LibrariesStudioSheet
import com.example.ui.screens.*
import com.example.ui.theme.SolForgeTheme
import com.example.viewmodel.StudioTab
import com.example.viewmodel.StudioViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            var darkTheme by remember { mutableStateOf(true) }
            SolForgeTheme(darkTheme = darkTheme) {
                SolForgeApp(
                    darkTheme = darkTheme,
                    onToggleTheme = { darkTheme = !darkTheme }
                )
            }
        }
    }
}

private data class NavDestination(
    val tab: StudioTab,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
)

private val studioDestinations = listOf(
    NavDestination(StudioTab.EDITOR, R.string.nav_editor, Icons.Filled.Code, Icons.Outlined.Code),
    NavDestination(StudioTab.ARTIFACTS, R.string.nav_artifacts, Icons.Filled.Build, Icons.Outlined.Build),
    NavDestination(StudioTab.DEPLOY, R.string.nav_deploy, Icons.Filled.RocketLaunch, Icons.Outlined.RocketLaunch),
    NavDestination(StudioTab.CHAINS, R.string.nav_chains, Icons.Filled.Public, Icons.Outlined.Public),
    NavDestination(StudioTab.TESTS, R.string.nav_tests, Icons.Filled.Science, Icons.Outlined.Science)
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SolForgeApp(
    darkTheme: Boolean,
    onToggleTheme: () -> Unit,
    viewModel: StudioViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showNewFileDialog by remember { mutableStateOf(false) }
    var showLibrariesSheet by remember { mutableStateOf(false) }
    var showCompilerSettingsSheet by remember { mutableStateOf(false) }

    // Return to Editor on Back from secondary tabs
    BackHandler(enabled = state.activeTab != StudioTab.EDITOR) {
        viewModel.selectTab(StudioTab.EDITOR)
    }

    LaunchedEffect(state.snackbarMessage) {
        val msg = state.snackbarMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg, duration = SnackbarDuration.Short)
            viewModel.clearSnackbar()
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 600.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = {
                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier.imePadding()
                )
            },
            bottomBar = {
                if (!useNavRail) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        tonalElevation = 2.dp,
                        windowInsets = WindowInsets.navigationBars
                    ) {
                        studioDestinations.forEach { dest ->
                            val selected = state.activeTab == dest.tab
                            val badgeCount = when (dest.tab) {
                                StudioTab.EDITOR -> state.compilationResult?.errorCount ?: 0
                                StudioTab.DEPLOY -> state.deployedContracts.size
                                StudioTab.TESTS -> state.testReport?.failedCount ?: 0
                                else -> 0
                            }
                            val isErrorBadge = dest.tab == StudioTab.EDITOR || dest.tab == StudioTab.TESTS
                            NavigationBarItem(
                                selected = selected,
                                onClick = { viewModel.selectTab(dest.tab) },
                                icon = {
                                    NavIconWithBadge(
                                        icon = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = stringResource(dest.labelRes),
                                        badgeCount = badgeCount,
                                        isError = isErrorBadge
                                    )
                                },
                                label = {
                                    Text(
                                        text = stringResource(dest.labelRes),
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                modifier = Modifier.testTag("nav_${dest.tab.name.lowercase()}")
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useNavRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface,
                        header = {
                            IconButton(onClick = onToggleTheme) {
                                Icon(
                                    imageVector = if (darkTheme) Icons.Filled.LightMode else Icons.Filled.DarkMode,
                                    contentDescription = "Toggle theme"
                                )
                            }
                        }
                    ) {
                        studioDestinations.forEach { dest ->
                            val selected = state.activeTab == dest.tab
                            val badgeCount = when (dest.tab) {
                                StudioTab.EDITOR -> state.compilationResult?.errorCount ?: 0
                                StudioTab.DEPLOY -> state.deployedContracts.size
                                StudioTab.TESTS -> state.testReport?.failedCount ?: 0
                                else -> 0
                            }
                            val isErrorBadge = dest.tab == StudioTab.EDITOR || dest.tab == StudioTab.TESTS
                            NavigationRailItem(
                                selected = selected,
                                onClick = { viewModel.selectTab(dest.tab) },
                                icon = {
                                    NavIconWithBadge(
                                        icon = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = stringResource(dest.labelRes),
                                        badgeCount = badgeCount,
                                        isError = isErrorBadge
                                    )
                                },
                                label = {
                                    Text(
                                        text = stringResource(dest.labelRes),
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                modifier = Modifier.testTag("nav_rail_${dest.tab.name.lowercase()}")
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    contentAlignment = Alignment.TopCenter
                ) {
                    val contentModifier = if (useNavRail && state.activeTab != StudioTab.EDITOR) {
                        Modifier.fillMaxSize().widthIn(max = 880.dp)
                    } else {
                        Modifier.fillMaxSize()
                    }
                    Box(modifier = contentModifier) {
                        Crossfade(
                            targetState = state.activeTab,
                            animationSpec = tween(durationMillis = 170),
                            label = "studio_tab_crossfade"
                        ) { tab ->
                            when (tab) {
                                StudioTab.EDITOR -> EditorScreen(
                                    state = state,
                                    darkTheme = darkTheme,
                                    onSelectFile = viewModel::selectFile,
                                    onEditCode = viewModel::updateEditorContent,
                                    onSave = viewModel::saveActiveFile,
                                    onCompile = viewModel::compileActiveFile,
                                    onOpenNewFile = { showNewFileDialog = true },
                                    onOpenLibraries = { showLibrariesSheet = true },
                                    onOpenCompilerSettings = { showCompilerSettingsSheet = true },
                                    onDeleteFile = viewModel::deleteActiveFile,
                                    onGoToArtifacts = { viewModel.selectTab(StudioTab.ARTIFACTS, requestedArtifactMode = "ABI") },
                                    onGoToGasProfiler = { viewModel.selectTab(StudioTab.ARTIFACTS, requestedArtifactMode = "GAS") },
                                    onGoToDeploy = { viewModel.selectTab(StudioTab.DEPLOY) }
                                )
                                StudioTab.ARTIFACTS -> ArtifactsScreen(
                                    state = state,
                                    onSelectArtifact = viewModel::selectArtifact,
                                    onCompile = viewModel::compileActiveFile,
                                    onRunGasBenchmark = { viewModel.refreshGasReport(runBenchmark = true) },
                                    onSelectGasChain = viewModel::selectGasEstimatorChain,
                                    onFetchTelemetry = viewModel::fetchChainTelemetry,
                                    onConsumeRequestedMode = viewModel::consumeRequestedArtifactMode,
                                    onCopyFeedback = viewModel::showMessage
                                )
                                StudioTab.DEPLOY -> DeployScreen(
                                    state = state,
                                    onSelectChain = viewModel::selectDeployChain,
                                    onSelectArtifact = viewModel::selectArtifact,
                                    onSelectAccount = viewModel::selectLocalAccount,
                                    onDeployLocal = viewModel::deployToLocalEvm,
                                    onCallFunction = viewModel::callLocalContract,
                                    onMineBlock = viewModel::mineLocalBlock,
                                    onWarpTime = viewModel::warpLocalTime,
                                    onResetEvm = viewModel::resetLocalEvm,
                                    onFetchTelemetry = viewModel::fetchChainTelemetry,
                                    onGoToChains = { viewModel.selectTab(StudioTab.CHAINS) },
                                    onCopyFeedback = viewModel::showMessage
                                )
                                StudioTab.CHAINS -> ChainsScreen(
                                    state = state,
                                    onSearchChange = viewModel::updateChainSearch,
                                    onSelectCategory = viewModel::selectChainCategory,
                                    onFetchTelemetry = viewModel::fetchChainTelemetry,
                                    onUseAsDeployTarget = { chain ->
                                        viewModel.selectDeployChain(chain)
                                        viewModel.selectTab(StudioTab.DEPLOY)
                                    }
                                )
                                StudioTab.TESTS -> TestsScreen(
                                    state = state,
                                    onRunAllTests = viewModel::runAllTests
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showNewFileDialog) {
        NewContractDialog(
            onDismiss = { showNewFileDialog = false },
            onCreate = { name, isTest ->
                viewModel.createNewContract(name, isTest)
                showNewFileDialog = false
            }
        )
    }

    if (showLibrariesSheet) {
        LibrariesStudioSheet(
            settings = state.compilerSettings,
            onUpdateSettings = viewModel::updateCompilerSettings,
            onInsertImport = viewModel::insertLibraryImport,
            onCreateFromModule = viewModel::createContractFromModule,
            onCreateFromFactory = viewModel::createContractFromFactory,
            onInsertResourceConstant = viewModel::insertResourceConstant,
            onCreateFromWizard = viewModel::createContractFromWizard,
            onCopyFeedback = viewModel::showMessage,
            onDismiss = { showLibrariesSheet = false }
        )
    }

    if (showCompilerSettingsSheet) {
        CompilerSettingsBottomSheet(
            settings = state.compilerSettings,
            darkTheme = darkTheme,
            onToggleTheme = onToggleTheme,
            onApply = { updated ->
                viewModel.updateCompilerSettings(updated)
                showCompilerSettingsSheet = false
            },
            onDismiss = { showCompilerSettingsSheet = false }
        )
    }
}

@Composable
private fun NavIconWithBadge(
    icon: ImageVector,
    contentDescription: String,
    badgeCount: Int,
    isError: Boolean
) {
    if (badgeCount > 0) {
        BadgedBox(
            badge = {
                Badge(
                    containerColor = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                ) {
                    Text(if (badgeCount > 9) "9+" else "$badgeCount")
                }
            }
        ) {
            Icon(imageVector = icon, contentDescription = contentDescription)
        }
    } else {
        Icon(imageVector = icon, contentDescription = contentDescription)
    }
}

@Composable
private fun NewContractDialog(
    onDismiss: () -> Unit,
    onCreate: (String, Boolean) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var isTest by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New Solidity File") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Contract Name (e.g. Vault.sol)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("new_contract_name_input")
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        "Generate Local Test Suite Template",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                    )
                    Switch(checked = isTest, onCheckedChange = { isTest = it })
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onCreate(name.ifBlank { "CustomContract" }, isTest) },
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("confirm_new_contract_button")
            ) {
                Text("Create")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Cancel")
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CompilerSettingsBottomSheet(
    settings: CompilerSettings,
    darkTheme: Boolean,
    onToggleTheme: () -> Unit,
    onApply: (CompilerSettings) -> Unit,
    onDismiss: () -> Unit
) {
    var solcVersion by remember(settings) { mutableStateOf(settings.solcVersion) }
    var evmVersion by remember(settings) { mutableStateOf(settings.evmVersion) }
    var optimizerEnabled by remember(settings) { mutableStateOf(settings.optimizerEnabled) }
    var optimizerRuns by remember(settings) { mutableFloatStateOf(settings.optimizerRuns.toFloat()) }
    var soladyEnabled by remember(settings) { mutableStateOf(settings.soladyEnabled) }
    var openZeppelinEnabled by remember(settings) { mutableStateOf(settings.openZeppelinEnabled) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Compiler & Library Settings",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onToggleTheme) {
                    Icon(
                        imageVector = if (darkTheme) Icons.Filled.LightMode else Icons.Filled.DarkMode,
                        contentDescription = "Toggle light or dark studio theme"
                    )
                }
            }

            Text("Solidity Target Version", style = MaterialTheme.typography.labelLarge)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(listOf("0.8.28", "0.8.26", "0.8.24", "0.8.20")) { ver ->
                    FilterChip(
                        selected = solcVersion == ver,
                        onClick = { solcVersion = ver },
                        label = { Text(ver) },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }
            }

            Text("EVM Target Fork", style = MaterialTheme.typography.labelLarge)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(listOf("cancun", "shanghai", "paris")) { fork ->
                    FilterChip(
                        selected = evmVersion == fork,
                        onClick = { evmVersion = fork },
                        label = { Text(fork.uppercase()) },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text("Solady (Vectorized/solady v${settings.soladyVersion})", style = MaterialTheme.typography.labelLarge)
                    Text(
                        "solady/=lib/solady/src/",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Switch(checked = soladyEnabled, onCheckedChange = { soladyEnabled = it })
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text("OpenZeppelin Contracts (v${settings.openZeppelinVersion})", style = MaterialTheme.typography.labelLarge)
                    Text(
                        "@openzeppelin/contracts/=lib/openzeppelin-contracts/contracts/",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Switch(checked = openZeppelinEnabled, onCheckedChange = { openZeppelinEnabled = it })
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text("Peephole Bytecode Optimizer", style = MaterialTheme.typography.labelLarge)
                    Text("Removes redundant PUSH/POP, double ISZERO, enables PUSH0", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = optimizerEnabled, onCheckedChange = { optimizerEnabled = it })
            }

            if (optimizerEnabled) {
                Column {
                    Text("Optimizer Runs: ${optimizerRuns.toInt()}", style = MaterialTheme.typography.labelMedium)
                    Slider(
                        value = optimizerRuns,
                        onValueChange = { optimizerRuns = it },
                        valueRange = 50f..2000f
                    )
                }
            }

            Button(
                onClick = {
                    onApply(
                        settings.copy(
                            solcVersion = solcVersion,
                            evmVersion = evmVersion,
                            optimizerEnabled = optimizerEnabled,
                            optimizerRuns = optimizerRuns.toInt(),
                            soladyEnabled = soladyEnabled,
                            openZeppelinEnabled = openZeppelinEnabled
                        )
                    )
                },
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("apply_compiler_settings_button")
            ) {
                Text("Apply & Recompile")
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}
