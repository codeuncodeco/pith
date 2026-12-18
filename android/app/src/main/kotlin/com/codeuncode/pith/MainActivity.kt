package com.codeuncode.pith

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.codeuncode.pith.core.Syntax
import com.codeuncode.pith.doc.FileDialogs
import com.codeuncode.pith.doc.rememberFileActions
import com.codeuncode.pith.ui.EditorScreen
import com.codeuncode.pith.ui.PithTheme

class MainActivity : ComponentActivity() {
    private val vm: PithViewModel by viewModels()

    /** A file or text another app sent, waiting for the screen to open it. */
    private var incoming by mutableStateOf<Intent?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Autosave and recovery when the app goes to the background; changes made elsewhere when it returns.
        lifecycle.addObserver(vm.store)
        if (savedInstanceState == null && !debugOpen()) incoming = intent
        setContent {
            PithTheme(vm.settings) {
                val files = rememberFileActions(vm)
                LaunchedEffect(incoming) {
                    incoming?.let { files.handleIntent(it); incoming = null }
                }
                EditorScreen(vm, files)
                FileDialogs(vm)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        incoming = intent
    }

    /** Debug builds only: `--es open name` loads a file from the app's own files, for speed tests. */
    private fun debugOpen(): Boolean {
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) return false
        val name = intent.getStringExtra("open") ?: return false
        val file = java.io.File(filesDir, name)
        if (!file.isFile) { Log.w("PithSpeed", "no file $name"); return true }
        val started = System.nanoTime()
        val text = file.readText()
        val read = System.nanoTime()
        val doc = vm.document
        doc.buffer.setText(text)
        doc.name = name
        doc.changeSyntax(Syntax.detect(name, text.substring(0, doc.buffer.lines.contentEnd(0, text))))
        Log.i("PithSpeed", "open $name: ${text.length} units, read ${(read - started) / 1_000_000} ms, " +
            "index ${(System.nanoTime() - read) / 1_000_000} ms, ${doc.buffer.lines.count} lines")
        return true
    }
}
