package com.codeuncode.pith.doc

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import com.codeuncode.pith.PithViewModel
import com.codeuncode.pith.ui.LocalPith

/** The questions saving and opening ask: unsaved edits, characters an encoding can't store, changes made elsewhere. */
@Composable
fun FileDialogs(vm: PithViewModel) {
    val store = vm.store
    val prompt = store.prompt ?: return
    val done = { store.prompt = null }
    when (prompt) {
        is DocumentStore.Prompt.Unsaved -> Ask(
            title = "Save changes to “${prompt.name}”?",
            text = "Your edits will be lost if you don’t save them.",
            confirm = "Save" to { done(); prompt.save() },
            other = "Don’t save" to { done(); prompt.discard() },
            dismiss = "Cancel" to done,
        )
        is DocumentStore.Prompt.Unencodable -> Ask(
            title = prompt.message,
            text = "Save as UTF-8 to keep all the text, or remove what doesn’t fit.",
            confirm = "Save as UTF-8" to { done(); prompt.saveAsUtf8() },
            dismiss = "Cancel" to done,
        )
        is DocumentStore.Prompt.ChangedElsewhere -> Ask(
            title = "“${prompt.name}” was changed by another app",
            text = "Reload it to see the changes, or keep your version here. Keeping yours replaces theirs at the next save.",
            confirm = "Reload" to { done(); prompt.reload() },
            dismiss = "Keep mine" to { done(); prompt.keep() },
            dismissOnOutside = false,
        )
    }
}

@Composable
private fun Ask(
    title: String,
    text: String,
    confirm: Pair<String, () -> Unit>,
    dismiss: Pair<String, () -> Unit>,
    other: Pair<String, () -> Unit>? = null,
    dismissOnOutside: Boolean = true,
) {
    val c = LocalPith.current
    AlertDialog(
        onDismissRequest = { if (dismissOnOutside) dismiss.second() },
        shape = RoundedCornerShape(20.dp),
        containerColor = c.paper,
        titleContentColor = c.ink,
        textContentColor = c.muted,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = confirm.second) { Text(confirm.first, color = c.accent) } },
        dismissButton = {
            if (other != null) TextButton(onClick = other.second) { Text(other.first, color = c.danger) }
            TextButton(onClick = dismiss.second) { Text(dismiss.first, color = c.accent) }
        },
    )
}
