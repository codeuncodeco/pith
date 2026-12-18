package com.codeuncode.pith.ui

import android.content.res.Configuration
import android.view.KeyEvent
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.codeuncode.pith.PithViewModel
import com.codeuncode.pith.PithViewModel.Panel
import com.codeuncode.pith.core.Syntax
import com.codeuncode.pith.doc.FileActions
import com.codeuncode.pith.doc.OpenSheet
import com.codeuncode.pith.doc.rememberFileActions
import com.codeuncode.pith.editor.EditorView
import com.codeuncode.pith.find.FindBar
import com.codeuncode.pith.find.GoToLineDialog
import com.codeuncode.pith.find.LinesSheet
import com.codeuncode.pith.find.lineShortcut

/** True when a hardware keyboard is attached, so menus show shortcuts and the key row hides. */
val LocalHardwareKeyboard = compositionLocalOf { false }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EditorScreen(vm: PithViewModel, files: FileActions = rememberFileActions(vm)) {
    val c = LocalPith.current
    val config = LocalConfiguration.current
    val hardwareKeyboard = config.keyboard == Configuration.KEYBOARD_QWERTY && config.hardKeyboardHidden == Configuration.HARDKEYBOARDHIDDEN_NO
    val wide = config.screenWidthDp >= 600
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(vm.message) {
        val text = vm.message ?: return@LaunchedEffect
        snackbar.showSnackbar(text)
        vm.message = null
    }

    CompositionLocalProvider(LocalHardwareKeyboard provides hardwareKeyboard) {
        Box(Modifier.fillMaxSize().background(c.paper)) {
            Column(
                Modifier.fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                    .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars).only(WindowInsetsSides.Bottom)),
            ) {
                Box(Modifier.windowInsetsPadding(WindowInsets.statusBars)) { TopBar(vm, files, wide) }
                if (vm.findVisible) FindBar(vm)
                Editor(vm, files, Modifier.weight(1f).fillMaxWidth())
                if (vm.settings.keyRow && !hardwareKeyboard && WindowInsets.isImeVisible && !vm.finder.fieldFocused) KeyRow(vm)
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing).padding(bottom = 56.dp))
        }

        val dismiss = { vm.panel = Panel.NONE }
        when (vm.panel) {
            Panel.NONE -> Unit
            Panel.OPEN -> OpenSheet(vm, files, dismiss)
            Panel.LINES -> LinesSheet(vm, dismiss)
            Panel.DOCUMENT -> DocumentSheet(vm, dismiss)
            Panel.SETTINGS -> SettingsScreen(vm, dismiss)
            Panel.ABOUT -> AboutSheet(dismiss)
            Panel.GO_TO_LINE -> GoToLineDialog(vm, dismiss)
        }
    }
}

@Composable
private fun Editor(vm: PithViewModel, files: FileActions, modifier: Modifier) {
    val c = LocalPith.current
    val s = vm.settings
    val doc = vm.document
    AndroidView(
        modifier = modifier,
        factory = { context ->
            EditorView(context, doc.buffer).also { view ->
                vm.editor = view
                view.placeholder = "Start typing, or open a file"
                view.onZoom = { size -> s.textSize = size }
                view.onShortcut = { key, shift, alt -> shortcut(vm, files, key, shift, alt) }
                // With a keyboard or D-pad, start in the text rather than on the file name.
                // Not in touch mode, where focusing could pop up the on-screen keyboard.
                view.post { if (!view.isInTouchMode) view.requestFocus() }
            }
        },
        update = { view ->
            view.theme = c.editor
            view.wordWrap = s.wordWrap
            view.showLineNumbers = s.lineNumbers
            if (view.textSizeSp != s.textSize) view.textSizeSp = s.textSize
            if (view.tabWidth != s.tabWidth) view.tabWidth = s.tabWidth
            view.insertSpaces = s.insertSpaces
            view.autoIndent = s.autoIndent
            view.highlightCurrentLine = s.highlightCurrentLine
            view.matchBraces = s.matchBraces
            view.lineEnding = doc.lineEnding.string
            // Autocorrect helps prose and gets in the way of code.
            view.isCode = doc.syntax != Syntax.PLAIN && doc.syntax != Syntax.MARKDOWN && !s.suggestionsInCode
        },
    )
    DisposableEffect(vm) { onDispose { vm.editor = null } }
}

/** Ctrl shortcuts from hardware keyboards, beyond the editor's own (undo, copy and so on). */
private fun shortcut(vm: PithViewModel, files: FileActions, keyCode: Int, shift: Boolean, alt: Boolean): Boolean {
    if (!alt) when (keyCode) {
        KeyEvent.KEYCODE_S -> { if (shift) files.saveCopy() else files.save(); return true }
        KeyEvent.KEYCODE_O -> { vm.panel = Panel.OPEN; return true }
        KeyEvent.KEYCODE_N -> { files.new(); return true }
        KeyEvent.KEYCODE_F -> { vm.findVisible = true; vm.replaceVisible = false; return true }
        KeyEvent.KEYCODE_H -> { vm.findVisible = true; vm.replaceVisible = true; return true }
        KeyEvent.KEYCODE_G -> { vm.panel = Panel.GO_TO_LINE; return true }
        KeyEvent.KEYCODE_COMMA -> { vm.panel = Panel.SETTINGS; return true }
    }
    return lineShortcut(vm, keyCode, shift, alt)
}
