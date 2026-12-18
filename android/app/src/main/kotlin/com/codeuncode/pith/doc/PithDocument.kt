package com.codeuncode.pith.doc

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.codeuncode.pith.core.LineEnding
import com.codeuncode.pith.core.Syntax
import com.codeuncode.pith.core.TextEncoding
import com.codeuncode.pith.editor.EditorBuffer

/**
 * The open document: its text and what Pith knows about the file behind it.
 * Opening, saving, autosave and recovery live in [DocumentStore].
 */
class PithDocument {
    val buffer = EditorBuffer()

    /** The file, or null for a new document that has never been saved. */
    var uri by mutableStateOf<Uri?>(null)
    var name by mutableStateOf("Untitled")
    var syntax by mutableStateOf(Syntax.PLAIN)
        private set
    var encoding by mutableStateOf(TextEncoding.utf8)
    var lineEnding by mutableStateOf(LineEnding.LF)
    /** Edits not yet written to the file. */
    var isDirty by mutableStateOf(false)
    /** The file can be read but not written, so Save offers Save a Copy. */
    var isReadOnly by mutableStateOf(false)
    /** Bumped on every change to the text or selection, so screens can recompose. */
    var revision by mutableIntStateOf(0)

    fun changeSyntax(new: Syntax) {
        syntax = new
        buffer.colorer.syntax = new
    }

    init {
        buffer.addListener(object : EditorBuffer.Listener {
            override fun textChanged(start: Int, oldEnd: Int, newEnd: Int, firstLine: Int, fromInput: Boolean) { revision++ }
            override fun selectionChanged() { revision++ }
        })
    }
}
