package com.codeuncode.pith.doc

import android.content.Context
import android.content.Intent
import android.webkit.MimeTypeMap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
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

/**
 * The system's save dialog, with the MIME type taken from the name: asking
 * for text/plain makes some providers add ".txt" to "notes.json".
 */
private class CreateTextDocument : ActivityResultContracts.CreateDocument("text/plain") {
    override fun createIntent(context: Context, input: String): Intent =
        super.createIntent(context, input).setType(mimeType(input))

    private fun mimeType(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext.isEmpty() || ext == "txt") return "text/plain"
        // An unknown type keeps the name exactly as given.
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }
}

@Composable
fun rememberFileActions(vm: PithViewModel): FileActions {
    val store = vm.store
    val context = LocalContext.current
    // Any type: many text files (.kt, .toml, .env) have no text MIME type at all.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) store.openPicked(uri)
    }
    val creator = rememberLauncherForActivityResult(CreateTextDocument()) { uri -> store.locationChosen(uri) }
    DisposableEffect(store, creator) {
        store.chooseLocation = { name ->
            try { creator.launch(name) } catch (e: Exception) { vm.say("There’s no app here to choose where to save.") }
        }
        onDispose { store.chooseLocation = null }
    }
    return remember(vm, context, picker) {
        FileActions(
            new = { store.new() },
            open = {
                try { picker.launch(arrayOf("*/*")) } catch (e: Exception) { vm.say("There’s no app here to choose files.") }
            },
            save = { store.save() },
            saveCopy = { store.saveAs() },
            share = { store.share(context) },
            handleIntent = { store.handleIntent(it) },
        )
    }
}
