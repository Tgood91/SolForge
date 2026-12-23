package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.compiler.DiagnosticSeverity
import com.example.compiler.SolidityCompiler
import com.example.ui.components.SoliditySyntaxTransformation
import com.example.ui.theme.*
import com.example.viewmodel.StudioUiState

private data class SolidityKeySnippet(
    val label: String,
    val insertText: String,
    val cursorBackOffset: Int = 0
)

private val mobileSoliditySnippets = listOf(
    SolidityKeySnippet("Tab", "    "),
    SolidityKeySnippet("{ }", "{\n    \n}", cursorBackOffset = 2),
    SolidityKeySnippet("( )", "()", cursorBackOffset = 1),
    SolidityKeySnippet(";", ";"),
    SolidityKeySnippet("=>", " => "),
    SolidityKeySnippet("uint256", "uint256 "),
    SolidityKeySnippet("address", "address "),
    SolidityKeySnippet("mapping", "mapping(address => uint256) "),
    SolidityKeySnippet("msg.sender", "msg.sender"),
    SolidityKeySnippet("require()", "require(, \"\");", cursorBackOffset = 6),
    SolidityKeySnippet("emit", "emit "),
    SolidityKeySnippet("external", "external ")
)

@Composable
fun EditorScreen(
    state: StudioUiState,
    darkTheme: Boolean,
    onSelectFile: (Long) -> Unit,
    onEditCode: (String) -> Unit,
    onSave: () -> Unit,
    onCompile: () -> Unit,
    onOpenNewFile: () -> Unit,
    onOpenLibraries: () -> Unit,
    onOpenCompilerSettings: () -> Unit,
    onDeleteFile: () -> Unit,
    onGoToArtifacts: () -> Unit,
    onGoToGasProfiler: () -> Unit,
    onGoToDeploy: () -> Unit
) {
    var diagnosticsExpanded by remember { mutableStateOf(false) }
    var showSymbolBar by remember { mutableStateOf(true) }
    var editorFontSizeSp by remember { mutableFloatStateOf(13f) }
    val syntaxTransform = remember(darkTheme) { SoliditySyntaxTransformation(darkTheme) }
    val codeVerticalScroll = rememberScrollState()
    val codeHorizontalScroll = rememberScrollState()

    // Keep cursor position synced cleanly when editing or switching files
    var textFieldValue by remember(state.activeFileId) {
        mutableStateOf(TextFieldValue(text = state.editorContent, selection = TextRange(state.editorContent.length)))
    }
    LaunchedEffect(state.editorContent) {
        if (textFieldValue.text != state.editorContent) {
            val clamped = textFieldValue.selection.end.coerceIn(0, state.editorContent.length)
            textFieldValue = TextFieldValue(text = state.editorContent, selection = TextRange(clamped))
        }
    }

    // Auto-expand diagnostics when compilation produces errors
    LaunchedEffect(state.compilationResult?.errorCount) {
        if ((state.compilationResult?.errorCount ?: 0) > 0) {
            diagnosticsExpanded = true
        }
    }

    fun insertSnippet(snippet: SolidityKeySnippet) {
        val current = textFieldValue
        val start = current.selection.min.coerceIn(0, current.text.length)
        val end = current.selection.max.coerceIn(0, current.text.length)
        val updatedText = current.text.substring(0, start) + snippet.insertText + current.text.substring(end)
        val nextCursor = (start + snippet.insertText.length - snippet.cursorBackOffset).coerceIn(0, updatedText.length)
        textFieldValue = TextFieldValue(text = updatedText, selection = TextRange(nextCursor))
        onEditCode(updatedText)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .imePadding()
    ) {
        // Compact Mobile-First Studio Hero Header
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 76.dp)
        ) {
            Image(
                painter = painterResource(id = R.drawable.img_forge_header_1797989370905),
                contentDescription = stringResource(R.string.cd_hero_banner),
                modifier = Modifier.matchParentSize(),
                contentScale = ContentScale.Crop
            )
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(
                                ObsidianCanvas.copy(alpha = 0.95f),
                                ObsidianCanvas.copy(alpha = 0.78f),
                                ObsidianCanvas.copy(alpha = 0.45f)
                            )
                        )
                    )
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 6.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "SolForge",
                            style = MaterialTheme.typography.titleLarge,
                            color = TextPrimaryDark,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Surface(
                            color = BaseCobalt.copy(alpha = 0.24f),
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, BaseCobalt.copy(alpha = 0.5f))
                        ) {
                            Text(
                                text = state.compilerSettings.solcVersion,
                                style = MaterialTheme.typography.labelSmall,
                                color = BaseCobaltBright,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    val libsLabel = buildList {
                        if (state.compilerSettings.soladyEnabled) add("Solady")
                        if (state.compilerSettings.openZeppelinEnabled) add("OZ v5")
                    }.joinToString(" + ").ifEmpty { "Core" }
                    Text(
                        text = "${state.compilerSettings.evmVersion.uppercase()} • $libsLabel",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondaryDark,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onOpenLibraries,
                        modifier = Modifier.testTag("open_libraries_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Extension,
                            contentDescription = "Open Factories, Resources, Solady and OpenZeppelin library",
                            tint = MoltenAmber,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                    IconButton(
                        onClick = onOpenCompilerSettings,
                        modifier = Modifier.testTag("compiler_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Tune,
                            contentDescription = stringResource(R.string.cd_compiler_settings),
                            tint = TextPrimaryDark,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                    Button(
                        onClick = onCompile,
                        enabled = !state.isCompiling,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = BaseCobalt,
                            contentColor = Color.White
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("compile_button")
                    ) {
                        if (state.isCompiling) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = Color.White
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Filled.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.action_compile),
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        // Workspace File Tabs Strip
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 1.dp
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LazyRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    items(state.files, key = { it.id }) { file ->
                        val selected = file.id == state.activeFileId
                        FilterChip(
                            selected = selected,
                            onClick = { onSelectFile(file.id) },
                            label = {
                                Text(
                                    text = file.fileName + if (selected && state.hasUnsavedChanges) " •" else "",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontFamily = MonoFontFamily,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = if (file.isTestFile) Icons.Outlined.Science else Icons.Outlined.Description,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp)
                                )
                            },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("file_tab_${file.fileName}")
                        )
                    }
                }
                IconButton(
                    onClick = onOpenNewFile,
                    modifier = Modifier.testTag("new_file_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Add,
                        contentDescription = stringResource(R.string.cd_create_contract),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
                if (state.hasUnsavedChanges) {
                    IconButton(
                        onClick = onSave,
                        modifier = Modifier.testTag("save_file_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Save,
                            contentDescription = stringResource(R.string.action_save),
                            tint = MaterialTheme.colorScheme.tertiary
                        )
                    }
                }
                IconButton(
                    onClick = onDeleteFile,
                    modifier = Modifier.testTag("delete_file_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Delete,
                        contentDescription = stringResource(R.string.cd_delete_contract),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        // Solidity Source Code Editor with Line Gutter & Syntax Highlighting
        val lineCount = remember(textFieldValue.text) {
            textFieldValue.text.count { it == '\n' } + 1
        }
        val lineHeightSp = (editorFontSizeSp * 1.54f).sp

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.background)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(codeVerticalScroll)
            ) {
                // Line number gutter
                Column(
                    modifier = Modifier
                        .width(42.dp)
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(vertical = 12.dp, horizontal = 6.dp),
                    horizontalAlignment = Alignment.End
                ) {
                    for (lineNum in 1..lineCount) {
                        Text(
                            text = lineNum.toString(),
                            style = TextStyle(
                                fontFamily = MonoFontFamily,
                                fontSize = (editorFontSizeSp - 1f).coerceAtLeast(10f).sp,
                                lineHeight = lineHeightSp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                            )
                        )
                    }
                }

                VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                // Editable Solidity Canvas
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(codeHorizontalScroll)
                        .padding(horizontal = 10.dp, vertical = 12.dp)
                ) {
                    BasicTextField(
                        value = textFieldValue,
                        onValueChange = { next ->
                            textFieldValue = next
                            if (next.text != state.editorContent) {
                                onEditCode(next.text)
                            }
                        },
                        textStyle = TextStyle(
                            fontFamily = MonoFontFamily,
                            fontSize = editorFontSizeSp.sp,
                            lineHeight = lineHeightSp,
                            color = MaterialTheme.colorScheme.onBackground
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        visualTransformation = syntaxTransform,
                        modifier = Modifier
                            .widthIn(min = 320.dp)
                            .defaultMinSize(minHeight = 280.dp)
                            .testTag("solidity_code_editor")
                    )
                }
            }
        }

        // Mobile Solidity Quick-Symbol & Font Zoom Accessory Bar
        AnimatedVisibility(visible = showSymbolBar) {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    LazyRow(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        items(mobileSoliditySnippets, key = { it.label }) { snippet ->
                            SuggestionChip(
                                onClick = { insertSnippet(snippet) },
                                label = {
                                    Text(
                                        text = snippet.label,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = MonoFontFamily,
                                        maxLines = 1
                                    )
                                },
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("snippet_${snippet.label}")
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            editorFontSizeSp = when {
                                editorFontSizeSp < 13f -> 13f
                                editorFontSizeSp < 15f -> 15f
                                else -> 11.5f
                            }
                        },
                        modifier = Modifier.testTag("editor_font_zoom_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.FormatSize,
                            contentDescription = "Cycle editor font size",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        // Collapsible Compiler Diagnostics & Quick Actions Bar (Two-tier mobile layout)
        val result = state.compilationResult
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = 4.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { diagnosticsExpanded = !diagnosticsExpanded }
                        .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        val isOk = result?.success == true
                        Icon(
                            imageVector = when {
                                result == null -> Icons.Filled.HourglassEmpty
                                isOk -> Icons.Filled.CheckCircle
                                else -> Icons.Filled.Error
                            },
                            contentDescription = null,
                            tint = when {
                                result == null -> MaterialTheme.colorScheme.onSurfaceVariant
                                isOk -> MaterialTheme.colorScheme.tertiary
                                else -> MaterialTheme.colorScheme.error
                            },
                            modifier = Modifier.size(18.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = when {
                                    result == null -> "Ready to compile"
                                    isOk -> "Compiled in ${result.durationMs}ms • ${result.artifacts.firstOrNull()?.runtimeSizeBytes ?: 0} B"
                                    else -> "${result.errorCount} error(s), ${result.warningCount} warning(s)"
                                },
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            result?.artifacts?.firstOrNull()?.let { art ->
                                val pct = ((art.runtimeSizeBytes.toFloat() / SolidityCompiler.EIP_170_LIMIT_BYTES) * 100f)
                                Text(
                                    text = "${art.contractName} • ${art.functionSelectors.size} fns • EIP-170 ${"%.1f".format(pct)}%",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { showSymbolBar = !showSymbolBar },
                            modifier = Modifier.testTag("toggle_symbol_bar_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Keyboard,
                                contentDescription = "Toggle Solidity quick symbol bar",
                                tint = if (showSymbolBar) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        IconButton(
                            onClick = { diagnosticsExpanded = !diagnosticsExpanded },
                            modifier = Modifier.testTag("toggle_diagnostics_button")
                        ) {
                            Icon(
                                imageVector = if (diagnosticsExpanded) Icons.Filled.ExpandMore else Icons.Filled.ExpandLess,
                                contentDescription = "Toggle compiler diagnostics"
                            )
                        }
                    }
                }

                // Dedicated Quick-Jump Strip (never crowds status text on compact phones)
                if (result?.success == true) {
                    LazyRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 12.dp, bottom = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        item {
                            AssistChip(
                                onClick = onGoToGasProfiler,
                                label = { Text("Gas Profiler", style = MaterialTheme.typography.labelMedium, color = MoltenAmber) },
                                leadingIcon = {
                                    Icon(Icons.Filled.LocalGasStation, contentDescription = null, tint = MoltenAmber, modifier = Modifier.size(16.dp))
                                },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("quick_gas_btn")
                            )
                        }
                        item {
                            AssistChip(
                                onClick = onGoToArtifacts,
                                label = { Text("ABI & Bytecode", style = MaterialTheme.typography.labelMedium) },
                                leadingIcon = {
                                    Icon(Icons.Filled.DataObject, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                                },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("quick_artifacts_btn")
                            )
                        }
                        item {
                            AssistChip(
                                onClick = onOpenLibraries,
                                label = { Text("Factories & Libs", style = MaterialTheme.typography.labelMedium) },
                                leadingIcon = {
                                    Icon(Icons.Filled.Factory, contentDescription = null, tint = MoltenAmber, modifier = Modifier.size(16.dp))
                                },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("quick_libraries_btn")
                            )
                        }
                        item {
                            AssistChip(
                                onClick = onGoToDeploy,
                                label = { Text("Deploy", style = MaterialTheme.typography.labelMedium) },
                                leadingIcon = {
                                    Icon(Icons.Filled.RocketLaunch, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(16.dp))
                                },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("quick_deploy_btn")
                            )
                        }
                    }
                }

                AnimatedVisibility(visible = diagnosticsExpanded && (result?.diagnostics?.isNotEmpty() == true)) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 152.dp)
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(result?.diagnostics.orEmpty()) { diag ->
                            val tint = when (diag.severity) {
                                DiagnosticSeverity.ERROR -> MaterialTheme.colorScheme.error
                                DiagnosticSeverity.WARNING -> MaterialTheme.colorScheme.secondary
                                DiagnosticSeverity.INFO -> MaterialTheme.colorScheme.primary
                            }
                            Surface(
                                color = tint.copy(alpha = 0.10f),
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, tint.copy(alpha = 0.30f))
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 8.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = "${diag.code}  L${diag.line}:${diag.column}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = tint,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = diag.severity.name,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = tint
                                        )
                                    }
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = diag.message,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    diag.hint?.let { hint ->
                                        Text(
                                            text = "Hint: $hint",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(top = 2.dp)
                                        )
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
