package io.esphub.app.ui.project

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.esphub.app.R
import java.io.File

private data class TreeEntry(val file: File, val depth: Int)
private enum class FileOperation { CREATE_FILE, CREATE_FOLDER, RENAME, DELETE }

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun ProjectFilesScreen(
    projectPath: String,
    selectedFilePath: String? = null,
    onOpenFile: (String) -> Unit,
    canDeletePath: (String) -> Boolean = { true },
    onFileDeleted: (String) -> Unit = {},
    onFileRenamed: (String, String) -> Unit = { _, _ -> },
) {
    val project = remember(projectPath) { File(projectPath).canonicalFile }
    val expanded = remember(projectPath) { mutableStateMapOf(project.absolutePath to true) }
    var refreshKey by remember { mutableStateOf(0) }
    var actionTarget by remember { mutableStateOf<File?>(null) }
    var operationTarget by remember { mutableStateOf<File?>(null) }
    var operation by remember { mutableStateOf<FileOperation?>(null) }
    var deleteTarget by remember { mutableStateOf<File?>(null) }
    val entries = remember(project.absolutePath, refreshKey, expanded.toMap()) { buildTree(project, expanded) }

    fun beginOperation(target: File, next: FileOperation) {
        operationTarget = target
        operation = next
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Folder, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Text(project.name, Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.titleMedium)
            IconButton(onClick = { beginOperation(project, FileOperation.CREATE_FILE) }) {
                Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.file_create))
            }
            IconButton(onClick = { beginOperation(project, FileOperation.CREATE_FOLDER) }) {
                Icon(Icons.Filled.CreateNewFolder, contentDescription = stringResource(R.string.file_create_folder))
            }
            IconButton(onClick = { refreshKey++ }) { Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.label_refresh)) }
        }
        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            items(entries, key = { it.file.absolutePath }) { entry ->
                val file = entry.file
                Row(
                    Modifier.fillMaxWidth()
                        .combinedClickable(
                            onClick = {
                                if (file.isDirectory) expanded[file.absolutePath] = expanded[file.absolutePath] != true
                                else onOpenFile(file.absolutePath)
                            },
                            onLongClick = { actionTarget = file },
                        )
                        .padding(start = (16 + entry.depth * 20).dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        if (file.isDirectory) Icons.Filled.Folder else fileIcon(file),
                        contentDescription = null,
                        tint = if (file.isDirectory) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        file.name,
                        Modifier.padding(start = 10.dp),
                        maxLines = 1,
                        color = if (file.absolutePath == selectedFilePath) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }

    actionTarget?.let { target ->
        ModalBottomSheet(
            onDismissRequest = { actionTarget = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            FileActions(
                target = target,
                isRoot = target == project,
                onOpen = { actionTarget = null; if (target.isFile) onOpenFile(target.absolutePath) },
                onCreateFile = { operationTarget = target; actionTarget = null; operation = FileOperation.CREATE_FILE },
                onCreateFolder = { operationTarget = target; actionTarget = null; operation = FileOperation.CREATE_FOLDER },
                onRename = { operationTarget = target; actionTarget = null; operation = FileOperation.RENAME },
                canDelete = canDeletePath(target.absolutePath),
                onDelete = { actionTarget = null; deleteTarget = target },
            )
        }
    }

    operation?.let { op ->
        NameDialog(
            title = when (op) {
                FileOperation.CREATE_FILE -> R.string.file_create
                FileOperation.CREATE_FOLDER -> R.string.file_create_folder
                FileOperation.RENAME -> R.string.file_rename
                FileOperation.DELETE -> R.string.file_delete
            },
            initial = if (op == FileOperation.RENAME) operationTarget?.name.orEmpty() else "",
            onDismiss = { operation = null; operationTarget = null },
            onConfirm = { name ->
                val target = operationTarget
                val cleanName = name.trim()
                if (target != null && cleanName.isNotEmpty() && cleanName != "." && cleanName != ".." && File(cleanName).name == cleanName) {
                    runCatching {
                        val parent = if (target.isDirectory) target else requireNotNull(target.parentFile)
                        val destination = File(parent, cleanName).canonicalFile
                        require(destination.toPath().startsWith(project.toPath()))
                        when (op) {
                            FileOperation.CREATE_FILE -> require(destination.createNewFile())
                            FileOperation.CREATE_FOLDER -> require(destination.mkdir())
                            FileOperation.RENAME -> {
                                require(target.renameTo(destination))
                                onFileRenamed(target.absolutePath, destination.absolutePath)
                            }
                            FileOperation.DELETE -> Unit
                        }
                    }.onFailure { /* The next refresh reflects the current filesystem state. */ }
                }
                operation = null
                operationTarget = null
                refreshKey++
            },
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(R.string.file_delete)) },
            text = { Text(stringResource(R.string.file_delete_message, target.name)) },
            confirmButton = {
                TextButton(onClick = {
                    if (canDeletePath(target.absolutePath) && target.deleteRecursively()) {
                        onFileDeleted(target.absolutePath)
                        refreshKey++
                    }
                    deleteTarget = null
                }) {
                    Text(stringResource(R.string.label_delete))
                }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text(stringResource(R.string.label_cancel)) } },
        )
    }
}

@Composable
private fun FileActions(
    target: File,
    isRoot: Boolean,
    onOpen: () -> Unit,
    onCreateFile: () -> Unit,
    onCreateFolder: () -> Unit,
    onRename: () -> Unit,
    canDelete: Boolean,
    onDelete: () -> Unit,
) {
    val targetIsDirectory = target.isDirectory
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(target.name, style = MaterialTheme.typography.titleLarge)
        if (!targetIsDirectory) ActionButton(R.string.file_open, Icons.Filled.Description, onOpen)
        if (targetIsDirectory) {
            ActionButton(R.string.file_create, Icons.Filled.Edit, onCreateFile)
            ActionButton(R.string.file_create_folder, Icons.Filled.CreateNewFolder, onCreateFolder)
        }
        if (!isRoot) {
            ActionButton(R.string.file_rename, Icons.Filled.Edit, onRename)
            if (canDelete) ActionButton(R.string.file_delete, Icons.Filled.Delete, onDelete)
        }
    }
}

@Composable
private fun ActionButton(label: Int, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Icon(icon, contentDescription = null)
        Text(stringResource(label), Modifier.padding(start = 10.dp))
    }
}

@Composable
private fun NameDialog(title: Int, initial: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var value by remember(initial) { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = { OutlinedTextField(value = value, onValueChange = { value = it }, singleLine = true) },
        confirmButton = {
            TextButton(onClick = { if (value.isNotBlank()) onConfirm(value) }) { Text(stringResource(R.string.label_confirm)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.label_cancel)) } },
    )
}

private fun buildTree(root: File, expanded: Map<String, Boolean>): List<TreeEntry> {
    val result = mutableListOf<TreeEntry>()
    fun visit(directory: File, depth: Int) {
        directory.listFiles()
            .orEmpty()
            .filterNot { it.name.startsWith(".") }
            .sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() })
            .forEach { file ->
                result += TreeEntry(file, depth)
                if (file.isDirectory && expanded[file.absolutePath] == true) visit(file, depth + 1)
            }
    }
    visit(root, 0)
    return result
}

private fun fileIcon(file: File) = when (file.extension.lowercase()) {
    "c", "h", "cpp", "hpp", "cc", "cmake", "json", "toml", "yaml", "yml", "md", "txt", "sh" -> Icons.Filled.Description
    else -> Icons.Filled.InsertDriveFile
}
