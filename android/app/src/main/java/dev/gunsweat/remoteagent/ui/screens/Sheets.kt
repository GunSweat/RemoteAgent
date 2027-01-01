package dev.gunsweat.remoteagent.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gunsweat.remoteagent.data.DiffFileInfo
import dev.gunsweat.remoteagent.data.FsEntry
import dev.gunsweat.remoteagent.data.FsListResponse
import dev.gunsweat.remoteagent.ui.components.highlightedCode
import dev.gunsweat.remoteagent.ui.theme.AppColors as ThemeColors
import dev.gunsweat.remoteagent.ui.theme.AppIcons
import dev.gunsweat.remoteagent.util.CodeHighlighter
import dev.gunsweat.remoteagent.util.DiffLineType
import dev.gunsweat.remoteagent.util.DiffParser
import dev.gunsweat.remoteagent.util.Format
import kotlinx.coroutines.launch

private data class FilePreviewState(
    val path: String,
    val content: String,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FilesBrowserSheet(
    directory: String,
    projectName: String,
    onDismiss: () -> Unit,
    listFiles: suspend (String) -> Result<FsListResponse>,
    readFile: suspend (String) -> Result<String>,
) {
    val scheme = MaterialTheme.colorScheme
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var path by remember { mutableStateOf("") }
    var entries by remember { mutableStateOf<List<FsEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    var preview by remember { mutableStateOf<FilePreviewState?>(null) }
    var previewLoading by remember { mutableStateOf<String?>(null) }
    var previewError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(path, tick) {
        loading = true
        error = null
        listFiles(path.ifEmpty { "." })
            .onSuccess { response ->
                entries = response.data.sortedWith(compareByDescending<FsEntry> { it.type == "directory" }.thenBy { it.path.lowercase() })
                loading = false
            }
            .onFailure {
                error = it.message ?: "Couldn't list this folder"
                loading = false
            }
    }

    fun openFile(entry: FsEntry) {
        previewLoading = entry.path
        previewError = null
        scope.launch {
            readFile(entry.path)
                .onSuccess { content ->
                    preview = FilePreviewState(entry.path, content)
                    previewLoading = null
                }
                .onFailure {
                    previewError = it.message ?: "Couldn't read this file"
                    previewLoading = null
                }
        }
    }

    BackHandler(enabled = preview != null) {
        preview = null
        previewError = null
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = scheme.surface,
        contentColor = scheme.onSurface,
        dragHandle = null,
        modifier = Modifier.fillMaxHeight(0.94f),
    ) {
        Column(modifier = Modifier.fillMaxSize().navigationBarsPadding()) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 10.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (preview != null) {
                    IconButton(onClick = { preview = null; previewError = null }) {
                        Icon(AppIcons.ChevronRight, contentDescription = "Back to files", modifier = Modifier.size(22.dp).rotate(180f), tint = scheme.onSurface)
                    }
                } else {
                    Box(
                        modifier = Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(scheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(AppIcons.Folder, contentDescription = null, tint = scheme.onPrimaryContainer, modifier = Modifier.size(20.dp))
                    }
                }
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = preview?.path?.substringAfterLast('/') ?: "Files",
                        style = MaterialTheme.typography.titleLarge,
                        color = scheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = preview?.path?.let { Format.shortenPath("$projectName/$it", 52) } ?: (projectName + if (path.isNotBlank()) " / $path" else ""),
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (preview == null) {
                    IconButton(onClick = { tick++ }, enabled = !loading) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh files", tint = scheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                    }
                } else {
                    val clipboard = LocalClipboardManager.current
                    var copied by remember(preview?.path) { mutableStateOf(false) }
                    IconButton(onClick = {
                        preview?.let { clipboard.setText(AnnotatedString(it.content)); copied = true }
                    }) {
                        Icon(if (copied) Icons.Default.Check else AppIcons.Copy, contentDescription = "Copy file", tint = if (copied) ThemeColors.extended.success else scheme.onSurfaceVariant, modifier = Modifier.size(19.dp))
                    }
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "Close", tint = scheme.onSurfaceVariant, modifier = Modifier.size(21.dp))
                }
            }
            HorizontalDivider(color = scheme.outlineVariant)

            if (previewError != null) {
                ErrorBanner(previewError.orEmpty())
            }

            val currentPreview = preview
            if (currentPreview != null) {
                FilePreviewContent(currentPreview)
            } else {
                // Breadcrumb
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    BreadcrumbSegment(projectName.ifBlank { "root" }, selected = path.isEmpty()) { path = "" }
                    val parts = path.split('/').filter { it.isNotBlank() }
                    var accumulated = ""
                    parts.forEach { part ->
                        accumulated = if (accumulated.isEmpty()) part else "$accumulated/$part"
                        val target = accumulated
                        Text("/", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                        BreadcrumbSegment(part, selected = target == path) { path = target }
                    }
                }
                when {
                    loading -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(modifier = Modifier.size(26.dp), strokeWidth = 2.4.dp, color = scheme.primary)
                    }
                    error != null -> Column(modifier = Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        ErrorBanner(error.orEmpty())
                        Spacer(Modifier.height(10.dp))
                        TextButton(onClick = { tick++ }) { Text("Try again") }
                    }
                    entries.isEmpty() -> Column(modifier = Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Icon(AppIcons.Folder, contentDescription = null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(36.dp))
                        Spacer(Modifier.height(10.dp))
                        Text("This folder is empty", style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
                        Text("Nothing to show here.", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                    }
                    else -> LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 20.dp),
                    ) {
                        items(entries, key = { it.type + ":" + it.path }) { entry ->
                            val isDir = entry.type == "directory"
                            val name = entry.path.trimEnd('/').substringAfterLast('/')
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (isDir) {
                                            path = entry.path.trimEnd('/')
                                        } else if (previewLoading == null) {
                                            openFile(entry)
                                        }
                                    }
                                    .padding(horizontal = 16.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = if (isDir) AppIcons.Folder else AppIcons.File,
                                    contentDescription = null,
                                    tint = if (isDir) scheme.primary else scheme.onSurfaceVariant,
                                    modifier = Modifier.size(19.dp),
                                )
                                Spacer(Modifier.width(11.dp))
                                Text(
                                    text = name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = scheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (previewLoading == entry.path) {
                                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 1.8.dp, color = scheme.primary)
                                } else if (isDir) {
                                    Icon(AppIcons.ChevronRight, contentDescription = null, tint = scheme.onSurfaceVariant.copy(alpha = 0.7f), modifier = Modifier.size(17.dp))
                                }
                            }
                            HorizontalDivider(color = scheme.outlineVariant.copy(alpha = 0.55f), modifier = Modifier.padding(start = 46.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BreadcrumbSegment(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        text = label,
        modifier = Modifier
            .clip(RoundedCornerShape(7.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
        color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
    )
}

@Composable
private fun ErrorBanner(message: String) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.errorContainer,
    ) {
        Row(modifier = Modifier.padding(11.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(8.dp))
            Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
        }
    }
}

@Composable
private fun FilePreviewContent(preview: FilePreviewState) {
    val scheme = MaterialTheme.colorScheme
    val ext = ThemeColors.extended
    val binary = remember(preview.content) {
        val sample = preview.content.take(4096)
        sample.contains('\u0000') || sample.count { it == '\uFFFD' } > sample.length / 12
    }
    val language = remember(preview.path) { CodeHighlighter.languageForFilename(preview.path) }
    val annotated = remember(preview.content, language, ext) { highlightedCode(preview.content, language, ext) }
    if (binary) {
        Column(modifier = Modifier.fillMaxSize().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Icon(AppIcons.File, contentDescription = null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(40.dp))
            Spacer(Modifier.height(10.dp))
            Text("Binary file", style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
            Text("This file can't be previewed as text.", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        }
    } else {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(ext.codeBackground)
                .verticalScroll(rememberScrollState())
                .horizontalScroll(rememberScrollState())
                .padding(14.dp),
        ) {
            SelectionContainer {
                Text(
                    text = annotated,
                    fontFamily = ThemeColors.mono,
                    fontSize = 12.5.sp,
                    lineHeight = 18.5.sp,
                    color = ext.codeText,
                    softWrap = false,
                )
            }
        }
    }
}

// ------------------------------------------------------------------------------------------------
// Diffs
// ------------------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiffSheet(
    onDismiss: () -> Unit,
    loadDiff: suspend () -> Result<List<DiffFileInfo>>,
) {
    val scheme = MaterialTheme.colorScheme
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var files by remember { mutableStateOf<List<DiffFileInfo>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    var expanded by remember { mutableStateOf(setOf<String>()) }

    LaunchedEffect(tick) {
        loading = true
        error = null
        loadDiff()
            .onSuccess { list ->
                files = list
                if (list.size == 1) expanded = setOf(list.first().file)
                loading = false
            }
            .onFailure {
                error = it.message ?: "Couldn't load changes"
                loading = false
            }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = scheme.surface,
        contentColor = scheme.onSurface,
        dragHandle = null,
        modifier = Modifier.fillMaxHeight(0.94f),
    ) {
        Column(modifier = Modifier.fillMaxSize().navigationBarsPadding()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(scheme.tertiaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(AppIcons.Difference, contentDescription = null, tint = scheme.onTertiaryContainer, modifier = Modifier.size(19.dp))
                }
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("Changes", style = MaterialTheme.typography.titleLarge, color = scheme.onSurface)
                    val totalAdd = files.sumOf { it.additions }
                    val totalDel = files.sumOf { it.deletions }
                    Text(
                        text = if (files.isEmpty()) "Latest turn" else "${files.size} files · +$totalAdd −$totalDel",
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { tick++ }, enabled = !loading) {
                    Icon(Icons.Default.Refresh, contentDescription = "Refresh changes", tint = scheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "Close", tint = scheme.onSurfaceVariant, modifier = Modifier.size(21.dp))
                }
            }
            HorizontalDivider(color = scheme.outlineVariant)
            when {
                loading -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(modifier = Modifier.size(26.dp), strokeWidth = 2.4.dp, color = scheme.primary)
                }
                error != null -> Column(modifier = Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    ErrorBanner(error.orEmpty())
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = { tick++ }) { Text("Try again") }
                }
                files.isEmpty() -> Column(modifier = Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Box(
                        modifier = Modifier.size(56.dp).clip(RoundedCornerShape(18.dp)).background(scheme.surfaceContainerHigh),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(AppIcons.Difference, contentDescription = null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(26.dp))
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("No changes in the latest turn", style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "When the assistant edits files, their patches show up here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                    )
                }
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    item { Spacer(Modifier.height(2.dp)) }
                    items(files, key = { it.file }) { file ->
                        val isOpen = file.file in expanded
                        DiffFileCard(
                            file = file,
                            expanded = isOpen,
                            onToggle = {
                                expanded = if (isOpen) expanded - file.file else expanded + file.file
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DiffFileCard(file: DiffFileInfo, expanded: Boolean, onToggle: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val ext = ThemeColors.extended
    val shape = RoundedCornerShape(14.dp)
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        shape = shape,
        color = scheme.surfaceContainerLow,
        border = BorderStroke(1.dp, scheme.outlineVariant),
    ) {
        Column(modifier = Modifier.clip(shape)) {
            Row(
                modifier = Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(horizontal = 12.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val statusColor = when (file.status) {
                    "added" -> ext.success
                    "deleted" -> scheme.error
                    else -> ext.warning
                }
                Surface(shape = RoundedCornerShape(6.dp), color = statusColor.copy(alpha = 0.14f)) {
                    Text(
                        text = file.status.take(1).uppercase(),
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = statusColor,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Spacer(Modifier.width(9.dp))
                Text(
                    text = file.file,
                    style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace, fontSize = 12.5.sp),
                    color = scheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text("+${file.additions}", style = MaterialTheme.typography.labelMedium, color = ext.success, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(4.dp))
                Text("−${file.deletions}", style = MaterialTheme.typography.labelMedium, color = scheme.error, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(4.dp))
                Icon(
                    imageVector = AppIcons.ChevronDown,
                    contentDescription = if (expanded) "Collapse patch" else "Expand patch",
                    tint = scheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp).rotate(if (expanded) 180f else 0f),
                )
            }
            if (expanded) {
                HorizontalDivider(color = scheme.outlineVariant)
                DiffPatchView(file.patch)
            }
        }
    }
}

@Composable
private fun DiffPatchView(patch: String) {
    val ext = ThemeColors.extended
    val lines = remember(patch) { DiffParser.parse(patch) }
    var showAll by remember(patch) { mutableStateOf(false) }
    val maxLines = 500
    val visible = if (lines.size > maxLines && !showAll) lines.take(maxLines) else lines
    val minWidth = remember(visible) { (visible.maxOfOrNull { it.text.length } ?: 40).coerceIn(40, 240) * 7.1f + 28f }
    Column(modifier = Modifier.fillMaxWidth()) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp)) {
            val contentWidth = maxOf(maxWidth.value, minWidth)
            Box(modifier = Modifier.verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState())) {
                Column(modifier = Modifier.width(contentWidth.dp).padding(vertical = 6.dp)) {
                    visible.forEach { line ->
                        val (background, color) = when (line.type) {
                            DiffLineType.ADDED -> ext.diffAddBackground to ext.diffAddText
                            DiffLineType.REMOVED -> ext.diffDelBackground to ext.diffDelText
                            DiffLineType.HUNK -> ext.diffHunkBackground to ext.diffHunkText
                            DiffLineType.HEADER -> ext.codeHeader to ext.syntaxComment
                            DiffLineType.CONTEXT -> Color.Transparent to ext.codeText
                        }
                        SelectionContainer {
                            Text(
                                text = line.text.ifEmpty { " " },
                                modifier = Modifier.fillMaxWidth().background(background).padding(horizontal = 10.dp, vertical = 1.2.dp),
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = ThemeColors.mono,
                                    fontSize = 11.6.sp,
                                    lineHeight = 17.sp,
                                ),
                                color = color,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }
        if (lines.size > maxLines) {
            TextButton(onClick = { showAll = !showAll }, modifier = Modifier.padding(start = 6.dp)) {
                Text(if (showAll) "Show less" else "Show full patch (${lines.size} lines)")
            }
        }
    }
}

