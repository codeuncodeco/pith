package com.codeuncode.pith

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.AndroidView
import com.codeuncode.pith.editor.EditorBuffer
import com.codeuncode.pith.editor.EditorTheme
import com.codeuncode.pith.editor.EditorView

class MainActivity : ComponentActivity() {
    private val buffer by lazy { EditorBuffer(WELCOME).also { it.colorer.syntax = com.codeuncode.pith.core.Syntax.MARKDOWN } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        debugOpen()
        enableEdgeToEdge()
        setContent { PithTheme { EditorScreen(buffer) } }
    }

    /** Debug builds only: `--es open name` loads a file from the app's own files, for speed tests. */
    private fun debugOpen() {
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE == 0) return
        val name = intent.getStringExtra("open") ?: return
        val started = System.nanoTime()
        val file = java.io.File(filesDir, name)
        if (!file.isFile) return android.util.Log.w("PithSpeed", "no file $name").let { }
        val text = file.readText()
        val read = System.nanoTime()
        buffer.setText(text)
        val firstLine = text.substring(0, buffer.lines.contentEnd(0, text))
        buffer.colorer.syntax = com.codeuncode.pith.core.Syntax.detect(name, firstLine)
        android.util.Log.i("PithSpeed", "open $name: ${text.length} units, read ${(read - started) / 1_000_000} ms, " +
            "index ${(System.nanoTime() - read) / 1_000_000} ms, ${buffer.lines.count} lines")
    }

    companion object {
        val WELCOME = """
            |# Welcome to Pith
            |
            |This is an early test version: type, select, undo and scroll.
            |Opening and saving files come next.
            |
            |```js
            |function greet(name) {
            |	// Tabs, emoji 👋🏽 and accents (café) should all behave.
            |	return `Hello, ${'$'}{name}!`;
            |}
            |```
            |""".trimMargin()
    }
}

@Composable
fun PithTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val colors = if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    MaterialTheme(colorScheme = colors, content = content)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(buffer: EditorBuffer) {
    val dark = isSystemInDarkTheme()
    // Bumped whenever the editor changes, so Undo and Redo enable and disable themselves.
    var revision by remember { mutableIntStateOf(0) }
    var editor by remember { mutableStateOfEditor() }
    Column(Modifier.fillMaxSize().imePadding().navigationBarsPadding()) {
        TopAppBar(
            title = { Text("Untitled") },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            actions = {
                val canUndo = revision >= 0 && buffer.canUndo
                val canRedo = revision >= 0 && buffer.canRedo
                IconButton(onClick = { editor?.undo() }, enabled = canUndo) {
                    Icon(painterResource(R.drawable.ic_undo), contentDescription = "Undo")
                }
                IconButton(onClick = { editor?.redo() }, enabled = canRedo) {
                    Icon(painterResource(R.drawable.ic_redo), contentDescription = "Redo")
                }
            },
        )
        AndroidView(
            modifier = Modifier.fillMaxSize().semantics { contentDescription = "Text" },
            factory = { context ->
                EditorView(context, buffer).also { view ->
                    view.onStateChanged = { revision++ }
                    editor = view
                }
            },
            update = { view -> view.theme = if (dark) EditorTheme.dark else EditorTheme.light },
        )
    }
}

private fun mutableStateOfEditor() = androidx.compose.runtime.mutableStateOf<EditorView?>(null)
