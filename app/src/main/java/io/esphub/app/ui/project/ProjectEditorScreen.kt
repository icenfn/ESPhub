package io.esphub.app.ui.project

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Redo
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.rememberDrawerState
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.esphub.app.R
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.EditorSearcher
import io.github.rosemoe.sora.widget.subscribeAlways
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ProjectEditorScreen(projectPath: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val project = remember(projectPath) { File(projectPath).canonicalFile }
    val scope = rememberCoroutineScope()
    val tabs = remember(projectPath) { mutableStateListOf<String>() }
    val documents = remember(projectPath) { mutableStateMapOf<String, String>() }
    val dirty = remember(projectPath) { mutableStateMapOf<String, Boolean>() }
    val loading = remember(projectPath) { mutableStateMapOf<String, Boolean>() }
    var activePath by remember(projectPath) { mutableStateOf<String?>(null) }
    var pendingClose by remember { mutableStateOf<String?>(null) }
    var confirmExit by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf<String?>(null) }
    val drawerState = rememberDrawerState(DrawerValue.Open)

    fun openFile(path: String) {
        val file = File(path).canonicalFile
        if (file.path != project.path && !file.path.startsWith(project.path + File.separator)) return
        val canonicalPath = file.path
        if (canonicalPath !in tabs) tabs.add(canonicalPath)
        activePath = canonicalPath
        scope.launch { drawerState.close() }
        if (isImageFile(canonicalPath)) {
            loading.remove(canonicalPath)
        } else if (canonicalPath !in documents && loading[canonicalPath] != true) {
            loading[canonicalPath] = true
            scope.launch {
                val result = runCatching { withContext(Dispatchers.IO) { file.readText() } }
                result.onSuccess { if (canonicalPath in tabs) documents[canonicalPath] = it }
                    .onFailure { saveError = it.message ?: context.getString(R.string.project_file_open_failed) }
                loading.remove(canonicalPath)
            }
        }
    }

    fun closeTab(path: String) {
        val index = tabs.indexOf(path)
        if (index < 0) return
        tabs.removeAt(index)
        documents.remove(path)
        dirty.remove(path)
        loading.remove(path)
        if (activePath == path) activePath = tabs.getOrNull((index - 1).coerceAtLeast(0)) ?: tabs.lastOrNull()
    }

    suspend fun saveFile(path: String): Boolean {
        val text = documents[path] ?: return false
        return runCatching {
            withContext(Dispatchers.IO) {
                val file = File(path).canonicalFile
                require(file.path.startsWith(project.path + File.separator))
                require(file.isFile) { context.getString(R.string.project_file_missing) }
                file.writeText(text)
            }
        }
            .onSuccess { if (path in tabs) dirty[path] = documents[path] != text }
            .onFailure { saveError = it.message ?: context.getString(R.string.project_save_failed) }
            .isSuccess
    }

    fun requestExit() {
        if (drawerState.isOpen) {
            scope.launch { drawerState.close() }
            return
        }
        if (pendingClose != null) return
        if (dirty.values.any { it }) confirmExit = true else onBack()
    }

    BackHandler(enabled = true) {
        if (drawerState.isOpen) scope.launch { drawerState.close() } else requestExit()
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = androidx.compose.material3.TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.background,
                ),
                title = {
                    Column {
                        Text(
                            activePath?.let { File(it).name + if (dirty[it] == true) " •" else "" } ?: project.name,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (activePath != null) {
                            Text(project.name, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = ::requestExit) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.label_back))
                    }
                },
                actions = {
                    IconButton(onClick = {
                        scope.launch { if (drawerState.isOpen) drawerState.close() else drawerState.open() }
                    }) {
                        Icon(Icons.Filled.Menu, contentDescription = stringResource(R.string.project_toggle_files))
                    }
                    IconButton(
                        onClick = { activePath?.let { path -> scope.launch { saveFile(path) } } },
                        enabled = activePath?.let { dirty[it] == true } == true,
                    ) {
                        Icon(Icons.Filled.Save, contentDescription = stringResource(R.string.file_save))
                    }
                },
            )
        },
    ) { scaffoldPadding ->
        ModalNavigationDrawer(
            modifier = Modifier.fillMaxSize().padding(scaffoldPadding),
            drawerState = drawerState,
            gesturesEnabled = drawerState.isOpen,
            drawerContent = {
                ModalDrawerSheet(Modifier.fillMaxWidth(0.85f).widthIn(max = 320.dp)) {
                    ProjectFilesScreen(projectPath = project.path, onOpenFile = ::openFile,
                        onClose = { scope.launch { drawerState.close() } })
                }
            },
        ) {
            Column(Modifier.fillMaxSize()) {
                if (tabs.isNotEmpty()) {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        tabs.forEach { path ->
                            val selected = path == activePath
                            Surface(
                                color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                                shape = MaterialTheme.shapes.small,
                                onClick = { activePath = path },
                            ) {
                                Row(
                                    Modifier.padding(start = 7.dp, end = 1.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        File(path).name + if (dirty[path] == true) " •" else "",
                                        modifier = Modifier.padding(vertical = 4.dp),
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                    )
                                    IconButton(
                                        onClick = { if (dirty[path] == true) pendingClose = path else closeTab(path) },
                                        modifier = Modifier.width(26.dp),
                                    ) {
                                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.project_close_tab, File(path).name))
                                    }
                                }
                            }
                        }
                    }
                    HorizontalDivider()
                }
                val selectedPath = activePath
                when {
                    selectedPath == null -> EmptyEditorMessage(Modifier.weight(1f))
                    loading[selectedPath] == true -> Box(Modifier.fillMaxSize().weight(1f), contentAlignment = Alignment.Center) {
                        Text(stringResource(R.string.project_file_loading), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    isImageFile(selectedPath) -> key(selectedPath) { ImagePreview(selectedPath, Modifier.weight(1f)) }
                    documents[selectedPath] != null -> key(selectedPath) {
                        ProjectEditorPane(
                            filePath = selectedPath,
                            content = documents.getValue(selectedPath),
                            modifier = Modifier.weight(1f),
                            onContentChange = { text ->
                                documents[selectedPath] = text
                                dirty[selectedPath] = true
                            },
                        )
                    }
                    else -> EmptyEditorMessage(Modifier.weight(1f))
                }
            }
        }
    }

    pendingClose?.let { path ->
        AlertDialog(
            onDismissRequest = { pendingClose = null },
            title = { Text(stringResource(R.string.project_close_tab_title)) },
            text = { Text(stringResource(R.string.project_close_tab_message, File(path).name)) },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        if (saveFile(path)) closeTab(path)
                        pendingClose = null
                    }
                }) {
                    Text(stringResource(R.string.project_save_and_close))
                }
            },
            dismissButton = {
                TextButton(onClick = { closeTab(path); pendingClose = null }) {
                    Text(stringResource(R.string.project_close_without_saving))
                }
            },
        )
    }

    if (confirmExit) {
        AlertDialog(
            onDismissRequest = { confirmExit = false },
            title = { Text(stringResource(R.string.project_unsaved_title)) },
            text = { Text(stringResource(R.string.project_unsaved_message, dirty.values.count { it })) },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        val pathsToSave = tabs.filter { dirty[it] == true }
                        var saved = true
                        for (path in pathsToSave) if (!saveFile(path)) { saved = false; break }
                        if (saved) { confirmExit = false; onBack() }
                    }
                }) { Text(stringResource(R.string.project_save_and_exit)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmExit = false; onBack() }) {
                    Text(stringResource(R.string.project_discard_and_exit))
                }
            },
        )
    }

    saveError?.let { message ->
        AlertDialog(
            onDismissRequest = { saveError = null },
            title = { Text(stringResource(R.string.label_action_failure)) },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { saveError = null }) { Text(stringResource(R.string.label_confirm)) } },
        )
    }
}

@Composable
private fun EmptyEditorMessage(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Filled.Search, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Text(stringResource(R.string.project_editor_empty), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.project_editor_open_file), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ImagePreview(filePath: String, modifier: Modifier = Modifier) {
    var scale by remember(filePath) { mutableStateOf(1f) }
    var offset by remember(filePath) { mutableStateOf(Offset.Zero) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    var imageLoading by remember(filePath) { mutableStateOf(true) }
    val bitmap by produceState<Bitmap?>(initialValue = null, filePath) {
        value = withContext(Dispatchers.IO) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(filePath, bounds)
            val options = BitmapFactory.Options().apply {
                while (bounds.outWidth / inSampleSize > 4096 || bounds.outHeight / inSampleSize > 4096) inSampleSize *= 2
            }
            BitmapFactory.decodeFile(filePath, options)
        }
        imageLoading = false
    }
    if (bitmap == null) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (imageLoading) CircularProgressIndicator()
            else Text(stringResource(R.string.project_file_open_failed), color = MaterialTheme.colorScheme.error)
        }
    } else {
        val image = bitmap!!
        fun bounded(pan: Offset, zoom: Float): Offset {
            val fit = minOf(viewport.width.toFloat() / image.width, viewport.height.toFloat() / image.height)
            val x = ((image.width * fit * zoom - viewport.width) / 2).coerceAtLeast(0f)
            val y = ((image.height * fit * zoom - viewport.height) / 2).coerceAtLeast(0f)
            return Offset(pan.x.coerceIn(-x, x), pan.y.coerceIn(-y, y))
        }
        Box(modifier.fillMaxSize().clipToBounds()
            .onSizeChanged { viewport = it; offset = bounded(offset, scale) }
            .pointerInput(filePath) {
                detectTapGestures(onDoubleTap = {
                    scale = if (scale > 1f) 1f else 2f
                    offset = Offset.Zero
                })
            }
            .pointerInput(filePath, viewport) {
                detectTransformGestures { centroid, pan, zoom, _ ->
                    val next = (scale * zoom).coerceIn(1f, 8f)
                    val focus = centroid - Offset(viewport.width / 2f, viewport.height / 2f)
                    offset = bounded((offset - focus) * (next / scale) + focus + pan, next)
                    scale = next
                }
            }) {
            Image(
                bitmap = image.asImageBitmap(),
                contentDescription = File(filePath).name,
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    scaleX = scale; scaleY = scale
                    translationX = offset.x; translationY = offset.y
                },
                contentScale = ContentScale.Fit,
            )
            Surface(Modifier.align(Alignment.TopEnd).padding(12.dp), shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surfaceContainer) {
                TextButton(onClick = { scale = 1f; offset = Offset.Zero }) { Text("${(scale * 100).toInt()}% · 复位") }
            }
        }
    }
}

@Composable
private fun ProjectEditorPane(
    filePath: String,
    content: String,
    modifier: Modifier = Modifier,
    onContentChange: (String) -> Unit,
) {
    val file = remember(filePath) { File(filePath) }
    var editor by remember(filePath) { mutableStateOf<CodeEditor?>(null) }
    var editorVersion by remember(filePath) { mutableStateOf(0) }
    var searchVisible by remember(filePath) { mutableStateOf(false) }
    var query by remember(filePath) { mutableStateOf("") }
    var replacement by remember(filePath) { mutableStateOf("") }

    LaunchedEffect(editor, query) {
        editor?.let { codeEditor ->
            if (query.isBlank()) codeEditor.searcher.stopSearch()
            else codeEditor.searcher.search(query, EditorSearcher.SearchOptions(false, false))
        }
    }

    Column(modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { editor?.undo() }, enabled = editorVersion.let { editor?.canUndo() == true }) {
                Icon(Icons.Filled.Undo, contentDescription = stringResource(R.string.file_undo))
            }
            IconButton(onClick = { editor?.redo() }, enabled = editorVersion.let { editor?.canRedo() == true }) {
                Icon(Icons.Filled.Redo, contentDescription = stringResource(R.string.file_redo))
            }
            IconButton(onClick = { searchVisible = !searchVisible; if (searchVisible) query = "" }) {
                Icon(Icons.Filled.Search, contentDescription = stringResource(R.string.file_search))
            }
            Text(file.name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (searchVisible) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        label = { Text(stringResource(R.string.file_search)) },
                    )
                    IconButton(onClick = { editor?.searcher?.gotoPrevious() }, enabled = query.isNotBlank()) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.file_search_previous))
                    }
                    IconButton(onClick = { editor?.searcher?.gotoNext() }, enabled = query.isNotBlank()) {
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = stringResource(R.string.file_search_next))
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedTextField(
                        value = replacement,
                        onValueChange = { replacement = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        label = { Text(stringResource(R.string.file_replace)) },
                    )
                    TextButton(onClick = { editor?.searcher?.replaceCurrentMatch(replacement) }, enabled = query.isNotBlank()) {
                        Text(stringResource(R.string.file_replace))
                    }
                    TextButton(onClick = { editor?.searcher?.replaceAll(replacement) }, enabled = query.isNotBlank()) {
                        Text(stringResource(R.string.file_replace_all))
                    }
                }
            }
        }
        AndroidView(
            modifier = Modifier.fillMaxSize().weight(1f),
            factory = { viewContext ->
                CodeEditor(viewContext).also { codeEditor ->
                    codeEditor.typefaceText = Typeface.MONOSPACE
                    codeEditor.setTextSize(13f)
                    codeEditor.setText(content)
                    configureSyntax(codeEditor, file)
                    codeEditor.subscribeAlways<io.github.rosemoe.sora.event.ContentChangeEvent> {
                        onContentChange(codeEditor.text.toString())
                        editorVersion++
                    }
                    editor = codeEditor
                }
            },
            update = { codeEditor -> editor = codeEditor },
            onRelease = { codeEditor ->
                codeEditor.release()
                if (editor === codeEditor) editor = null
            },
        )
    }
}

private fun isImageFile(path: String): Boolean = File(path).extension.lowercase() in setOf(
    "png", "jpg", "jpeg", "webp", "gif", "bmp", "heic", "heif",
)

private fun configureSyntax(editor: CodeEditor, file: File) {
    val scope = io.esphub.app.core.project.EditorSyntax.scopeFor(file.name) ?: return
    runCatching {
        editor.colorScheme = io.github.rosemoe.sora.langs.textmate.TextMateColorScheme.create(
            io.github.rosemoe.sora.langs.textmate.registry.ThemeRegistry.getInstance(),
        )
        editor.setEditorLanguage(
            io.github.rosemoe.sora.langs.textmate.TextMateLanguage.create(
                scope,
                io.github.rosemoe.sora.langs.textmate.registry.GrammarRegistry.getInstance(),
                true,
            ),
        )
    }
}
