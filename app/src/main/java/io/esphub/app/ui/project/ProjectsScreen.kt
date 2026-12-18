package io.esphub.app.ui.project

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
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
import io.esphub.app.R
import io.esphub.app.core.linux.LinuxPaths
import io.esphub.app.core.project.ProjectInfo
import io.esphub.app.core.project.ProjectRepository
import kotlinx.coroutines.launch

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
    var properties by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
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
                Button(onClick = { importLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed")) }) {
                    Icon(Icons.Filled.Add, contentDescription = null)
                    Text(stringResource(R.string.project_import))
                }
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
        ExtendedFloatingActionButton(
            onClick = { importLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed")) },
            modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp),
            icon = { Icon(Icons.Filled.Add, contentDescription = null) },
            text = { Text(stringResource(R.string.project_import)) },
        )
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
                onProperties = { selected = null; properties = projectProperties(project, context) },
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

    properties?.let { message ->
        AlertDialog(
            onDismissRequest = { properties = null },
            title = { Text(stringResource(R.string.project_properties)) },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { properties = null }) { Text(stringResource(R.string.label_confirm)) } },
        )
    }
}

@Composable
private fun ProjectRow(project: ProjectInfo, onClick: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.FolderOpen, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(project.name, style = MaterialTheme.typography.titleMedium)
                Text(
                    "${project.type} · ${project.fileCount} 个文件 · ${humanSize(project.sizeBytes)}",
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

private fun projectProperties(project: ProjectInfo, context: Context): String =
    context.getString(
        R.string.project_properties_message,
        project.name,
        project.type,
        project.fileCount,
        humanSize(project.sizeBytes),
        project.directory.absolutePath,
    )

private fun humanSize(size: Long): String = when {
    size < 1024 -> "$size B"
    size < 1024 * 1024 -> "%.1f KB".format(size / 1024f)
    else -> "%.1f MB".format(size / (1024f * 1024f))
}
