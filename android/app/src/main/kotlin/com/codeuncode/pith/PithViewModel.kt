package com.codeuncode.pith

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.codeuncode.pith.doc.DocumentStore
import com.codeuncode.pith.doc.PithDocument
import com.codeuncode.pith.editor.EditorView
import com.codeuncode.pith.settings.Settings

/** Survives rotation and resizing; everything on screen reads from here. */
class PithViewModel(app: Application) : AndroidViewModel(app) {
    val settings = Settings(app)
    val document = PithDocument()
    /** Opening, saving, autosave, recovery and recent files. */
    val store = DocumentStore(app, this, viewModelScope)

    /** The editor on screen, while there is one. Set and cleared by the editor screen. */
    var editor: EditorView? = null

    /** Which panel is showing. Only one of the sheets at a time. */
    enum class Panel { NONE, OPEN, LINES, DOCUMENT, SETTINGS, ABOUT, GO_TO_LINE }
    var panel by mutableStateOf(Panel.NONE)
    var findVisible by mutableStateOf(false)
    /** Replace fields showing in the find bar. */
    var replaceVisible by mutableStateOf(false)
    /** Find and replace: the search, its options and its matches. */
    val finder = com.codeuncode.pith.find.Finder(viewModelScope, document.buffer, { editor },
        { app.getSystemService(android.content.ClipboardManager::class.java) })

    /** A short message shown at the bottom, such as "Saved" or an error. */
    var message by mutableStateOf<String?>(null)
    fun say(text: String) { message = text }
}
