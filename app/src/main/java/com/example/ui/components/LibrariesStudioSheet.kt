package com.example.ui.components

import android.content.ClipData
import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.example.compiler.*
import com.example.ui.theme.MonoFontFamily
import kotlinx.coroutines.launch

private enum class LibrariesTab(val label: String) {
    FACTORIES("Factories"),
    RESOURCES("Resources"),
    SOLADY("Solady"),
    OPENZEPPELIN("OpenZeppelin"),
    WIZARD("Wizard")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibrariesStudioSheet(
    settings: CompilerSettings,
    onUpdateSettings: (CompilerSettings) -> Unit,
    onInsertImport: (StandardLibraryModule) -> Unit,
    onCreateFromModule: (StandardLibraryModule) -> Unit,
    onCreateFromFactory: (FactoryContractTemplate) -> Unit,
    onInsertResourceConstant: (DeveloperResource) -> Unit,
    onCreateFromWizard: (ContractWizardConfig) -> Unit,
    onCopyFeedback: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var activeTab by remember { mutableStateOf(LibrariesTab.FACTORIES) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.90f)
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text("Contracts, Factories & Resources", style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${FactoryAndResourceCatalog.factories.size} Factories • ${FactoryAndResourceCatalog.resources.size} Resources • Solady & OZ v5",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = "Close libraries studio")
                }
            }

            Spacer(Modifier.height(10.dp))

            // 5 Mobile-Scrollable Tabs: Factories | Resources | Solady | OpenZeppelin | Wizard
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(LibrariesTab.entries) { tab ->
                    FilterChip(
                        selected = activeTab == tab,
                        onClick = { activeTab = tab },
                        label = { Text(tab.label, style = MaterialTheme.typography.labelLarge, maxLines = 1) },
                        leadingIcon = {
                            Icon(
                                imageVector = when (tab) {
                                    LibrariesTab.FACTORIES -> Icons.Filled.Factory
                                    LibrariesTab.RESOURCES -> Icons.AutoMirrored.Filled.MenuBook
                                    LibrariesTab.SOLADY -> Icons.Filled.Bolt
                                    LibrariesTab.OPENZEPPELIN -> Icons.Filled.Shield
                                    LibrariesTab.WIZARD -> Icons.Filled.AutoFixHigh
                                },
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("lib_tab_${tab.name.lowercase()}")
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            when (activeTab) {
                LibrariesTab.FACTORIES -> FactoriesCatalogPane(
                    onLoadFactory = { factory ->
                        onCreateFromFactory(factory)
                        onDismiss()
                    }
                )
                LibrariesTab.RESOURCES -> ResourcesCatalogPane(
                    onInsertConstant = { resource ->
                        onInsertResourceConstant(resource)
                        onDismiss()
                    },
                    onCopyFeedback = onCopyFeedback
                )
                LibrariesTab.SOLADY -> VendorCatalogPane(
                    vendor = LibraryVendor.SOLADY,
                    enabled = settings.soladyEnabled,
                    selectedVersion = settings.soladyVersion,
                    versions = listOf("0.1.12", "0.1.8", "0.0.295"),
                    modules = StandardLibraries.soladyModules,
                    onToggleEnabled = { onUpdateSettings(settings.copy(soladyEnabled = it)) },
                    onSelectVersion = { onUpdateSettings(settings.copy(soladyVersion = it)) },
                    onInsertImport = {
                        onInsertImport(it)
                        onDismiss()
                    },
                    onCreateFromModule = {
                        onCreateFromModule(it)
                        onDismiss()
                    }
                )
                LibrariesTab.OPENZEPPELIN -> VendorCatalogPane(
                    vendor = LibraryVendor.OPENZEPPELIN,
                    enabled = settings.openZeppelinEnabled,
                    selectedVersion = settings.openZeppelinVersion,
                    versions = listOf("5.1.0", "5.0.2", "4.9.6"),
                    modules = StandardLibraries.openZeppelinModules,
                    onToggleEnabled = { onUpdateSettings(settings.copy(openZeppelinEnabled = it)) },
                    onSelectVersion = { onUpdateSettings(settings.copy(openZeppelinVersion = it)) },
                    onInsertImport = {
                        onInsertImport(it)
                        onDismiss()
                    },
                    onCreateFromModule = {
                        onCreateFromModule(it)
                        onDismiss()
                    }
                )
                LibrariesTab.WIZARD -> ContractComposerWizardPane(
                    onGenerate = { cfg ->
                        onCreateFromWizard(cfg)
                        onDismiss()
                    }
                )
            }
        }
    }
}

@Composable
private fun FactoriesCatalogPane(
    onLoadFactory: (FactoryContractTemplate) -> Unit
) {
    var search by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf<FactoryCategory?>(null) }
    val filtered = remember(search, selectedCategory) {
        val q = search.trim().lowercase()
        FactoryAndResourceCatalog.factories.filter { f ->
            val catOk = selectedCategory == null || f.category == selectedCategory
            val qOk = q.isEmpty() ||
                f.name.lowercase().contains(q) ||
                f.summary.lowercase().contains(q) ||
                f.stackBadge.lowercase().contains(q)
            catOk && qOk
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        item {
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                placeholder = { Text("Search ERC-20, Vault, CREATE2, Clone, AMM, Safe...") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    if (search.isNotEmpty()) {
                        IconButton(onClick = { search = "" }) {
                            Icon(Icons.Filled.Close, contentDescription = "Clear factory search")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("factory_search_input")
            )
        }

        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    FilterChip(
                        selected = selectedCategory == null,
                        onClick = { selectedCategory = null },
                        label = { Text("All (${FactoryAndResourceCatalog.factories.size})") },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }
                items(FactoryCategory.entries) { cat ->
                    FilterChip(
                        selected = selectedCategory == cat,
                        onClick = { selectedCategory = cat },
                        label = { Text(cat.label) },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }
            }
        }

        items(filtered, key = { it.id }) { factory ->
            var previewOpen by remember(factory.id) { mutableStateOf(false) }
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
                        Column(modifier = Modifier.weight(1f).padding(end = 6.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = factory.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontFamily = MonoFontFamily,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                Surface(
                                    color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.16f),
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Text(
                                        text = factory.stackBadge,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.secondary,
                                        maxLines = 1,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            Text(
                                text = factory.fileName,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        IconButton(onClick = { previewOpen = !previewOpen }) {
                            Icon(
                                imageVector = if (previewOpen) Icons.Filled.ExpandLess else Icons.Filled.Code,
                                contentDescription = "Preview factory Solidity code"
                            )
                        }
                    }

                    Spacer(Modifier.height(6.dp))
                    Text(factory.summary, style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = factory.gasNote,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary
                    )

                    AnimatedVisibility(visible = previewOpen) {
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp)
                        ) {
                            Text(
                                text = factory.soliditySource,
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = MonoFontFamily,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = { onLoadFactory(factory) },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("load_factory_${factory.id}")
                    ) {
                        Icon(Icons.Filled.Factory, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Load & Compile Factory", maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun ResourcesCatalogPane(
    onInsertConstant: (DeveloperResource) -> Unit,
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
    var search by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf<ResourceCategory?>(null) }

    val filtered = remember(search, selectedCategory) {
        val q = search.trim().lowercase()
        FactoryAndResourceCatalog.resources.filter { r ->
            val catOk = selectedCategory == null || r.category == selectedCategory
            val qOk = q.isEmpty() ||
                r.name.lowercase().contains(q) ||
                r.description.lowercase().contains(q) ||
                r.badge.lowercase().contains(q) ||
                (r.contractAddress?.lowercase()?.contains(q) == true)
            catOk && qOk
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        item {
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                placeholder = { Text("Search CreateX, Multicall3, Base USDC, Faucet, Docs...") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    if (search.isNotEmpty()) {
                        IconButton(onClick = { search = "" }) {
                            Icon(Icons.Filled.Close, contentDescription = "Clear resource search")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("resource_search_input")
            )
        }

        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    FilterChip(
                        selected = selectedCategory == null,
                        onClick = { selectedCategory = null },
                        label = { Text("All (${FactoryAndResourceCatalog.resources.size})") },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }
                items(ResourceCategory.entries) { cat ->
                    FilterChip(
                        selected = selectedCategory == cat,
                        onClick = { selectedCategory = cat },
                        label = { Text(cat.label) },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }
            }
        }

        items(filtered, key = { it.id }) { res ->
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
                            text = res.name,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                        )
                        Surface(
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = res.badge,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }

                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = res.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    res.contractAddress?.let { addr ->
                        Spacer(Modifier.height(6.dp))
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = addr,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = MonoFontFamily,
                                    color = MaterialTheme.colorScheme.tertiary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (res.contractAddress != null) {
                            OutlinedButton(
                                onClick = {
                                    copyToClipboard("${res.name} Address", res.contractAddress)
                                    onCopyFeedback("Copied ${res.name} address")
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                            ) {
                                Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("Copy 0x", maxLines = 1)
                            }
                            Button(
                                onClick = { onInsertConstant(res) },
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .weight(1.25f)
                                    .heightIn(min = 48.dp)
                                    .testTag("insert_const_${res.id}")
                            ) {
                                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Insert Constant", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        } else {
                            OutlinedButton(
                                onClick = {
                                    copyToClipboard("${res.name} URL", res.url)
                                    onCopyFeedback("Copied ${res.name} URL")
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                            ) {
                                Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("Copy Link", maxLines = 1)
                            }
                            FilledTonalButton(
                                onClick = {
                                    val opened = runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, res.url.toUri()))
                                        true
                                    }.getOrDefault(false)
                                    if (!opened) {
                                        copyToClipboard("${res.name} URL", res.url)
                                        onCopyFeedback("Copied URL: ${res.url}")
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .weight(1.1f)
                                    .heightIn(min = 48.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("Open Docs", maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VendorCatalogPane(
    vendor: LibraryVendor,
    enabled: Boolean,
    selectedVersion: String,
    versions: List<String>,
    modules: List<StandardLibraryModule>,
    onToggleEnabled: (Boolean) -> Unit,
    onSelectVersion: (String) -> Unit,
    onInsertImport: (StandardLibraryModule) -> Unit,
    onCreateFromModule: (StandardLibraryModule) -> Unit
) {
    var search by remember(vendor) { mutableStateOf("") }
    var selectedCategory by remember(vendor) { mutableStateOf<LibraryCategory?>(null) }
    val filtered = remember(modules, selectedCategory, search) {
        val q = search.trim().lowercase()
        modules.filter { mod ->
            val catOk = selectedCategory == null || mod.category == selectedCategory
            val qOk = q.isEmpty() ||
                mod.name.lowercase().contains(q) ||
                mod.summary.lowercase().contains(q) ||
                mod.importPath.lowercase().contains(q)
            catOk && qOk
        }
    }
    val categories = remember(modules) { modules.map { it.category }.distinct() }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        // Package Remapping & Version Header Card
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
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(vendor.repo, style = MaterialTheme.typography.titleSmall, fontFamily = MonoFontFamily, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "Remapping: ${vendor.remappingPrefix}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Switch(
                            checked = enabled,
                            onCheckedChange = onToggleEnabled,
                            modifier = Modifier.testTag("toggle_${vendor.name.lowercase()}")
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(versions) { ver ->
                            FilterChip(
                                selected = selectedVersion == ver,
                                onClick = { onSelectVersion(ver) },
                                label = { Text("v$ver", fontFamily = MonoFontFamily) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            )
                        }
                    }
                }
            }
        }

        item {
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                placeholder = { Text("Search ${vendor.displayName} contracts & libraries...") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            )
        }

        // Category Filter Row
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    FilterChip(
                        selected = selectedCategory == null,
                        onClick = { selectedCategory = null },
                        label = { Text("All (${modules.size})") },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }
                items(categories) { cat ->
                    FilterChip(
                        selected = selectedCategory == cat,
                        onClick = { selectedCategory = cat },
                        label = { Text(cat.label) },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }
            }
        }

        items(filtered, key = { it.id }) { mod ->
            LibraryModuleCard(
                module = mod,
                onInsertImport = { onInsertImport(mod) },
                onCreateFromModule = { onCreateFromModule(mod) }
            )
        }
    }
}

@Composable
private fun LibraryModuleCard(
    module: StandardLibraryModule,
    onInsertImport: () -> Unit,
    onCreateFromModule: () -> Unit
) {
    var previewOpen by remember(module.id) { mutableStateOf(false) }
    val vendorAccent = if (module.vendor == LibraryVendor.SOLADY) {
        MaterialTheme.colorScheme.secondary
    } else {
        MaterialTheme.colorScheme.primary
    }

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
                Column(modifier = Modifier.weight(1f).padding(end = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = module.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontFamily = MonoFontFamily,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Surface(
                            color = vendorAccent.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = module.category.label.uppercase(),
                                style = MaterialTheme.typography.labelSmall,
                                color = vendorAccent,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = module.importPath,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = { previewOpen = !previewOpen }) {
                    Icon(
                        imageVector = if (previewOpen) Icons.Filled.ExpandLess else Icons.Filled.Code,
                        contentDescription = "Preview Solidity source"
                    )
                }
            }

            Spacer(Modifier.height(6.dp))
            Text(module.summary, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Gas/Spec: ${module.gasNote}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.tertiary
            )

            AnimatedVisibility(visible = previewOpen) {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                ) {
                    Text(
                        text = module.soliditySource,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = MonoFontFamily,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onInsertImport,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("insert_${module.id}")
                ) {
                    Icon(Icons.Filled.AddLink, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Import", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Button(
                    onClick = onCreateFromModule,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("scaffold_${module.id}")
                ) {
                    Icon(Icons.Filled.AddBox, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Use Template", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun ContractComposerWizardPane(
    onGenerate: (ContractWizardConfig) -> Unit
) {
    var config by remember { mutableStateOf(ContractWizardConfig()) }
    val preview = remember(config) { StandardLibraries.generateFromWizard(config).second }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 28.dp)
    ) {
        item {
            OutlinedTextField(
                value = config.contractName,
                onValueChange = { config = config.copy(contractName = it) },
                label = { Text("Contract Name") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("wizard_contract_name")
            )
        }

        item {
            Text("Library Stack", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(6.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                WizardStack.entries.forEach { stack ->
                    val selected = config.stack == stack
                    Surface(
                        onClick = { config = config.copy(stack = stack) },
                        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                        ),
                        modifier = Modifier.testTag("wizard_stack_${stack.name.lowercase()}")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(stack.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Text(stack.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            RadioButton(selected = selected, onClick = { config = config.copy(stack = stack) })
                        }
                    }
                }
            }
        }

        item {
            Text("Composable Modules", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(6.dp))
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    WizardToggleRow(
                        title = "Ownable",
                        subtitle = if (config.stack == WizardStack.SOLADY) "solady/auth/Ownable.sol (2-step handover)" else "@openzeppelin/contracts/access/Ownable.sol",
                        checked = config.includeOwnable,
                        onCheckedChange = { config = config.copy(includeOwnable = it) }
                    )
                    WizardToggleRow(
                        title = if (config.stack == WizardStack.SOLADY) "OwnableRoles (256-bit bitmap)" else "AccessControl (RBAC)",
                        subtitle = if (config.stack == WizardStack.SOLADY) "solady/auth/OwnableRoles.sol" else "@openzeppelin/contracts/access/AccessControl.sol",
                        checked = config.includeRoles,
                        onCheckedChange = { config = config.copy(includeRoles = it) }
                    )
                    WizardToggleRow(
                        title = "Pausable Circuit Breaker",
                        subtitle = "@openzeppelin/contracts/utils/Pausable.sol",
                        checked = config.includePausable,
                        onCheckedChange = { config = config.copy(includePausable = it) }
                    )
                    WizardToggleRow(
                        title = "ReentrancyGuard",
                        subtitle = if (config.useTransientGuard) "EIP-1153 Cancun Transient Storage lock" else "Standard storage slot mutex",
                        checked = config.includeReentrancyGuard,
                        onCheckedChange = { config = config.copy(includeReentrancyGuard = it) }
                    )
                    if (config.includeReentrancyGuard) {
                        WizardToggleRow(
                            title = "Use EIP-1153 Transient Guard",
                            subtitle = "TLOAD/TSTORE (~100 gas, Cancun / Base compatible)",
                            checked = config.useTransientGuard,
                            onCheckedChange = { config = config.copy(useTransientGuard = it) }
                        )
                    }
                    WizardToggleRow(
                        title = if (config.stack == WizardStack.OPENZEPPELIN) "OpenZeppelin Math" else "Solady FixedPointMathLib",
                        subtitle = "Overflow-safe WAD / mulDiv math helpers",
                        checked = config.includeFixedPointMath,
                        onCheckedChange = { config = config.copy(includeFixedPointMath = it) }
                    )
                    WizardToggleRow(
                        title = "MerkleProof Verification",
                        subtitle = if (config.stack == WizardStack.OPENZEPPELIN) "OZ MerkleProof.sol" else "Solady MerkleProofLib.sol",
                        checked = config.includeMerkleProof,
                        onCheckedChange = { config = config.copy(includeMerkleProof = it) }
                    )
                    WizardToggleRow(
                        title = "EIP-712 Typed Data Domain",
                        subtitle = "Structured signature domain separator",
                        checked = config.includeEip712,
                        onCheckedChange = { config = config.copy(includeEip712 = it) }
                    )
                    WizardToggleRow(
                        title = "UUPSUpgradeable Proxy",
                        subtitle = "EIP-1822 / ERC-1967 upgradeability hook",
                        checked = config.includeUupsProxy,
                        onCheckedChange = { config = config.copy(includeUupsProxy = it) }
                    )
                }
            }
        }

        item {
            Text("Live Generated Solidity Preview", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(6.dp))
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Text(
                    text = preview,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = MonoFontFamily,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }

        item {
            Button(
                onClick = { onGenerate(config) },
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("wizard_generate_button")
            ) {
                Icon(Icons.Filled.AutoFixHigh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Generate & Compile Contract")
            }
        }
    }
}

@Composable
private fun WizardToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, style = MaterialTheme.typography.labelLarge)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
