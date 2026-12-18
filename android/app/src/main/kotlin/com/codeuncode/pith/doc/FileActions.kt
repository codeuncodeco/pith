package com.codeuncode.pith.doc

import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.codeuncode.pith.PithViewModel

/** What the screen can ask of files. Opening, saving and autosave are implemented in DocumentStore. */
class FileActions(
    val new: () -> Unit,
    /** Shows the system's file picker. */
    val open: () -> Unit,
    val save: () -> Unit,
    val saveCopy: () -> Unit,
    val share: () -> Unit,
    /** Opens what another app sent: ACTION_VIEW, ACTION_EDIT or ACTION_SEND. */
    val handleIntent: (Intent) -> Unit,
)

// STUB: replaced by the files work.
@Composable
fun rememberFileActions(vm: PithViewModel): FileActions = remember(vm) {
    FileActions(new = {}, open = {}, save = { vm.say("Saving comes next") }, saveCopy = {}, share = {}, handleIntent = {})
}
