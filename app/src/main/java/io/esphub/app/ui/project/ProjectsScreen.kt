package io.esphub.app.ui.project

import android.content.Context
import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import io.esphub.app.R
import io.esphub.app.core.linux.LinuxRuntime
import io.esphub.app.core.linux.LinuxPaths
import io.esphub.app.core.project.ProjectInfo
import io.esphub.app.core.project.ProjectRepository
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProjectsScreen(onManage: (ProjectInfo) -> Unit) {
    val context = LocalContext.current
    val repository = remember(context) { ProjectRepository(LinuxPaths(context).workspace) }
    val scope = rememberCoroutineScope()
    var projects by remember { mutableStateOf<List<ProjectInfo>>(emptyList()) }
    var selected by remember { mutableStateOf<ProjectInfo?>(null) }
    var exportProject by remember { mutableStateOf<ProjectInfo?>(null) }
    var deleteProject by remember { mutableStateOf<ProjectInfo?>(null) }
    var properties by remember { mutableStateOf<ProjectInfo?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var showImportOptions by remember { mutableStateOf(false) }
    var gitDialog by remember { mutableStateOf(false) }
    var gitUrl by remember { mutableStateOf("") }
    var needsLinux by remember { mutableStateOf(false) }
    val linux = remember(context) { LinuxRuntime(context) }
    val refresh = { scope.launch { projects = repository.list() } }

    LaunchedEffect(Unit) { refresh() }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            runCatching { repository.importZip(context.contentResolver, uri) }
                .onFailure { error = it.message ?: context.getString(R.string.project_import_failed) }
            busy = false
            refresh()
        }
    }
    val directoryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            runCatching { repository.importDirectory(context.contentResolver, uri) }
                .onFailure { error = it.message ?: context.getString(R.string.project_import_failed) }
            busy = false
            refresh()
        }
    }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val project = exportProject
        exportProject = null
        if (uri != null && project != null) scope.launch {
            busy = true
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { repository.exportZip(project, it) }
                    ?: throw IllegalStateException("无法创建导出文件")
            }.onFailure { error = it.message ?: context.getString(R.string.project_export_failed) }
            busy = false
        }
    }

    Box(Modifier.fillMaxSize()) {
        if (projects.isEmpty()) {
            Column(
                Modifier.fillMaxSize().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(Icons.Filled.FolderOpen, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(stringResource(R.string.project_empty), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.project_empty_subtitle), color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stringResource(R.string.project_empty_action_hint), color = MaterialTheme.colorScheme.primary)
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(projects, key = { it.directory.absolutePath }) { project ->
                    ProjectRow(project) { selected = project }
                }
            }
        }
        SmallFloatingActionButton(
            onClick = { showImportOptions = true },
            modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp),
        ) { Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.project_import)) }
        if (busy) CircularProgressIndicator(Modifier.align(Alignment.Center))
    }

    selected?.let { project ->
        ModalBottomSheet(
            onDismissRequest = { selected = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            ProjectActions(
                project = project,
                onManage = { selected = null; onManage(project) },
                onExport = { selected = null; exportProject = project; exportLauncher.launch("${project.name}.zip") },
                onDelete = { selected = null; deleteProject = project },
                onProperties = { selected = null; properties = project },
            )
        }
    }

    deleteProject?.let { project ->
        AlertDialog(
            onDismissRequest = { deleteProject = null },
            title = { Text(stringResource(R.string.project_delete_title)) },
            text = { Text(stringResource(R.string.project_delete_message, project.name)) },
            confirmButton = {
                TextButton(onClick = {
                    deleteProject = null
                    scope.launch {
                        runCatching { repository.delete(project) }
                            .onFailure { error = it.message ?: context.getString(R.string.project_delete_failed) }
                        refresh()
                    }
                }) { Text(stringResource(R.string.label_delete)) }
            },
            dismissButton = { TextButton(onClick = { deleteProject = null }) { Text(stringResource(R.string.label_cancel)) } },
        )
    }

    error?.let { message ->
        AlertDialog(
            onDismissRequest = { error = null },
            title = { Text(stringResource(R.string.label_action_failure)) },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { error = null }) { Text(stringResource(R.string.label_confirm)) } },
        )
    }

    properties?.let { project -> ProjectPropertiesDialog(project) { properties = null } }

    if (showImportOptions) {
        ModalBottomSheet(onDismissRequest = { showImportOptions = false }) {
            ImportOptions(
                onZip = {
                    showImportOptions = false
                    importLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed"))
                },
                onDirectory = {
                    showImportOptions = false
                    directoryLauncher.launch(null)
                },
                onGit = {
                    showImportOptions = false
                    if (linux.isUbuntuInstalled()) gitDialog = true else needsLinux = true
                },
            )
        }
    }

    if (needsLinux) {
        io.esphub.app.ui.linux.LinuxInstallDialog(
            onInstalled = { needsLinux = false; gitDialog = true },
            onDismiss = { needsLinux = false },
        )
    }

    if (gitDialog) {
        AlertDialog(
            onDismissRequest = { if (!busy) gitDialog = false },
            title = { Text(stringResource(R.string.project_import_git)) },
            text = {
                OutlinedTextField(
                    value = gitUrl,
                    onValueChange = { gitUrl = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(stringResource(R.string.project_git_url_hint)) },
                    placeholder = { Text("https://github.com/user/project.git") },
                )
            },
            confirmButton = {
                TextButton(
                    enabled = gitUrl.isNotBlank() && !busy,
                    onClick = {
                        val url = gitUrl.trim()
                        gitDialog = false
                        busy = true
                        scope.launch {
                            runCatching {
                                val name = repository.nextGitDirectoryName(url)
                                linux.cloneGit(url, name)
                            }.onFailure { error = it.message ?: context.getString(R.string.project_import_failed) }
                            busy = false
                            refresh()
                        }
                    },
                ) { Text(stringResource(R.string.project_git_clone)) }
            },
            dismissButton = {
                TextButton(onClick = { gitDialog = false }, enabled = !busy) {
                    Text(stringResource(R.string.label_cancel))
                }
            },
        )
    }
}

@Composable
private fun ImportOptions(
    onZip: () -> Unit,
    onDirectory: () -> Unit,
    onGit: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.project_import_options_title), style = MaterialTheme.typography.titleLarge)
        Button(onClick = onDirectory, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Filled.FolderOpen, contentDescription = null)
            Text(stringResource(R.string.project_import_external_directory), Modifier.padding(start = 10.dp))
        }
        OutlinedButton(onClick = onZip, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Filled.Archive, contentDescription = null)
            Text(stringResource(R.string.project_import_zip), Modifier.padding(start = 10.dp))
        }
        OutlinedButton(onClick = onGit, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Filled.Code, contentDescription = null)
            Text(stringResource(R.string.project_import_git), Modifier.padding(start = 10.dp))
            Text(
                stringResource(R.string.project_import_git_subtitle),
                modifier = Modifier.padding(start = 8.dp),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ProjectRow(project: ProjectInfo, onClick: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onClick),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.FolderOpen, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(project.name, style = MaterialTheme.typography.titleMedium)
                Text(
                    "${project.fileCount} 个文件 · ${humanSize(project.sizeBytes)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ProjectActions(
    project: ProjectInfo,
    onManage: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
    onProperties: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(project.name, style = MaterialTheme.typography.titleLarge)
        Button(onClick = onManage, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.project_manage_files)) }
        OutlinedButton(onClick = onExport, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.project_export_zip)) }
        OutlinedButton(onClick = onProperties, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.project_properties)) }
        TextButton(onClick = onDelete, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.project_delete), color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
private fun ProjectPropertiesDialog(project: ProjectInfo, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val path = project.directory.absolutePath
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 8.dp,
        ) {
            Column(
                Modifier.padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.primaryContainer,
                    ) {
                        Icon(
                            Icons.Filled.Info,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                    Column(Modifier.weight(1f).padding(start = 14.dp)) {
                        Text(stringResource(R.string.project_properties), style = MaterialTheme.typography.titleLarge)
                        Text(project.name, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PropertyCard(Icons.Filled.Description, stringResource(R.string.project_file_count), stringResource(R.string.project_file_count_value, project.fileCount), Modifier.weight(1f))
                    PropertyCard(Icons.Filled.Storage, stringResource(R.string.project_size), humanSize(project.sizeBytes), Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PropertyCard(
                        Icons.Filled.AccessTime,
                        stringResource(R.string.project_modified),
                        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(project.lastModified)),
                        Modifier.fillMaxWidth(),
                    )
                }
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                ) {
                    Row(Modifier.padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.project_path), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(path, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                        }
                        TextButton(onClick = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.setPrimaryClip(ClipData.newPlainText("project path", path))
                        }) {
                            Icon(Icons.Filled.ContentCopy, contentDescription = stringResource(R.string.project_copy_path))
                        }
                    }
                }
                TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) {
                    Text(stringResource(R.string.label_confirm))
                }
            }
        }
    }
}

@Composable
private fun PropertyCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            Text(value, style = MaterialTheme.typography.titleSmall, maxLines = 2)
        }
    }
}

private fun humanSize(size: Long): String = when {
    size < 1024 -> "$size B"
    size < 1024 * 1024 -> "%.1f KB".format(size / 1024f)
    else -> "%.1f MB".format(size / (1024f * 1024f))
}
