package io.esphub.app.ui.project

import android.graphics.Typeface
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.NavigateBefore
import androidx.compose.material.icons.filled.NavigateNext
import androidx.compose.material.icons.filled.Redo
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import io.esphub.app.R
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.EditorSearcher
import io.github.rosemoe.sora.widget.subscribeAlways
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun ProjectEditorScreen(filePath: String, onBack: () -> Unit) {
    val file = remember(filePath) { File(filePath).canonicalFile }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var loadedText by remember(filePath) { mutableStateOf<String?>(null) }
    var editor by remember { mutableStateOf<CodeEditor?>(null) }
    var dirty by remember { mutableStateOf(false) }
    var editorVersion by remember { mutableStateOf(0) }
    var searchVisible by remember { mutableStateOf(false) }
    var searchText by remember { mutableStateOf("") }
    var replaceText by remember { mutableStateOf("") }

    LaunchedEffect(filePath) {
        loadedText = withContext(Dispatchers.IO) { file.takeIf { it.isFile }?.readText() ?: "" }
    }

    LaunchedEffect(editor, searchText) {
        editor?.let { codeEditor ->
            if (searchText.isBlank()) {
                codeEditor.searcher.stopSearch()
            } else {
                codeEditor.searcher.search(searchText, EditorSearcher.SearchOptions(false, false))
            }
        }
    }

    SubEditorScreen(
        title = file.name,
        dirty = dirty,
        onBack = onBack,
        editor = editor,
        canUndo = editorVersion.let { editor?.canUndo() == true },
        canRedo = editorVersion.let { editor?.canRedo() == true },
        searchVisible = searchVisible,
        searchText = searchText,
        replaceText = replaceText,
        onSearchText = { searchText = it },
        onReplaceText = { replaceText = it },
        onSearchToggle = {
            searchVisible = !searchVisible
            if (searchVisible) searchText = ""
            else editor?.searcher?.stopSearch()
        },
        onPrevious = { editor?.searcher?.gotoPrevious() },
        onNext = { editor?.searcher?.gotoNext() },
        onReplace = { editor?.searcher?.replaceCurrentMatch(replaceText); editorVersion++ },
        onReplaceAll = { editor?.searcher?.replaceAll(replaceText); editorVersion++ },
        onSave = {
            editor?.let { codeEditor ->
                val text = codeEditor.text.toString()
                scope.launch {
                    withContext(Dispatchers.IO) { file.writeText(text) }
                    dirty = false
                }
            }
        },
    ) {
        loadedText?.let { text ->
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { viewContext ->
                    CodeEditor(viewContext).also { codeEditor ->
                        codeEditor.typefaceText = Typeface.MONOSPACE
                        codeEditor.setText(text)
                        configureSyntax(codeEditor, file)
                        codeEditor.subscribeAlways<io.github.rosemoe.sora.event.ContentChangeEvent> {
                            dirty = true
                            editorVersion++
                        }
                        editor = codeEditor
                    }
                },
                update = { codeEditor ->
                    editor = codeEditor
                },
                onRelease = { codeEditor -> codeEditor.release() },
            )
        }
    }
}

@Composable
private fun SubEditorScreen(
    title: String,
    dirty: Boolean,
    onBack: () -> Unit,
    editor: CodeEditor?,
    canUndo: Boolean,
    canRedo: Boolean,
    searchVisible: Boolean,
    searchText: String,
    replaceText: String,
    onSearchText: (String) -> Unit,
    onReplaceText: (String) -> Unit,
    onSearchToggle: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onReplace: () -> Unit,
    onReplaceAll: () -> Unit,
    onSave: () -> Unit,
    content: @Composable () -> Unit,
) {
    Scaffold(
        topBar = {
            androidx.compose.material3.TopAppBar(
                title = { androidx.compose.material3.Text(if (dirty) "$title *" else title) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.label_back),
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { editor?.undo() }, enabled = canUndo) {
                        Icon(Icons.Filled.Undo, contentDescription = stringResource(R.string.file_undo))
                    }
                    IconButton(onClick = { editor?.redo() }, enabled = canRedo) {
                        Icon(Icons.Filled.Redo, contentDescription = stringResource(R.string.file_redo))
                    }
                    IconButton(onClick = onSearchToggle) {
                        Icon(Icons.Filled.Search, contentDescription = stringResource(R.string.file_search))
                    }
                    TextButton(onClick = onSave) { Text(stringResource(R.string.file_save)) }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (searchVisible) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    OutlinedTextField(
                        value = searchText,
                        onValueChange = onSearchText,
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        label = { Text(stringResource(R.string.file_search)) },
                    )
                    OutlinedTextField(
                        value = replaceText,
                        onValueChange = onReplaceText,
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        label = { Text(stringResource(R.string.file_replace)) },
                    )
                    IconButton(onClick = onPrevious, enabled = searchText.isNotBlank()) {
                        Icon(Icons.Filled.NavigateBefore, contentDescription = stringResource(R.string.file_search_previous))
                    }
                    IconButton(onClick = onNext, enabled = searchText.isNotBlank()) {
                        Icon(Icons.Filled.NavigateNext, contentDescription = stringResource(R.string.file_search_next))
                    }
                    IconButton(onClick = onReplace, enabled = searchText.isNotBlank()) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.file_replace))
                    }
                    TextButton(onClick = onReplaceAll, enabled = searchText.isNotBlank()) {
                        Text(stringResource(R.string.file_replace_all))
                    }
                }
            }
            androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().weight(1f)) { content() }
        }
    }
}

private fun configureSyntax(editor: CodeEditor, file: File) {
    val scope = when (file.name.lowercase()) {
        "cmakelists.txt" -> "source.cmake"
        else -> when (file.extension.lowercase()) {
        "c", "h", "cpp", "cc", "cxx", "hpp" -> "source.cpp"
        "json" -> "source.json"
        "cmake" -> "source.cmake"
        "sh", "bash", "zsh", "fish" -> "source.shell"
        "yml", "yaml" -> "source.yaml"
        "toml" -> "source.toml"
        "md", "markdown" -> "text.html.markdown"
        else -> null
        }
    } ?: return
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
