package com.codeuncode.pith.doc

import androidx.compose.runtime.Composable
import com.codeuncode.pith.PithViewModel

// STUB: recent files and Browse, replaced by the files work.
@Composable
fun OpenSheet(vm: PithViewModel, files: FileActions, onDismiss: () -> Unit) {
    files.open()
    onDismiss()
}
