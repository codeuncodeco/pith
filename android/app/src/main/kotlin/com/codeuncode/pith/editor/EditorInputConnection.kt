package com.codeuncode.pith.editor

import android.os.Bundle
import android.text.TextUtils
import android.view.KeyEvent
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.CompletionInfo
import android.view.inputmethod.CorrectionInfo
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedText
import android.view.inputmethod.ExtractedTextRequest
import kotlin.math.max
import kotlin.math.min

/**
 * How keyboards edit the text: typing, autocorrect, swipe and voice typing,
 * and composing in Japanese, Chinese and Korean. Works on the buffer directly,
 * so no copy of the file is ever handed to the keyboard.
 */
class EditorInputConnection(private val view: EditorView) : BaseInputConnection(view, false) {
    private val buffer get() = view.buffer
    private val text get() = buffer.text

    override fun beginBatchEdit(): Boolean { view.batchDepth++; return true }

    override fun endBatchEdit(): Boolean {
        if (view.batchDepth > 0) view.batchDepth--
        if (view.batchDepth == 0) { view.notifySelection(); view.revealCaret() }
        return view.batchDepth > 0
    }

    override fun closeConnection() {
        super.closeConnection()
        view.batchDepth = 0
        buffer.finishComposing()
        if (view.connection === this) view.connection = null
    }

    // MARK: Reading

    override fun getTextBeforeCursor(n: Int, flags: Int): CharSequence {
        val end = buffer.selectionStart
        return text.substring(max(0, end - max(0, n)), end)
    }

    override fun getTextAfterCursor(n: Int, flags: Int): CharSequence {
        val start = buffer.selectionEnd
        return text.substring(start, min(text.length, start + max(0, n)))
    }

    override fun getSelectedText(flags: Int): CharSequence? =
        if (buffer.hasSelection) text.substring(buffer.selectionStart, buffer.selectionEnd) else null

    override fun getCursorCapsMode(reqModes: Int): Int {
        val start = buffer.selectionStart
        val from = max(0, start - 200)
        return TextUtils.getCapsMode(SubText(text, from, start), start - from, reqModes)
    }

    override fun getExtractedText(request: ExtractedTextRequest?, flags: Int): ExtractedText {
        // A window around the selection: enough for keyboards that check it, never the whole file.
        val from = max(0, buffer.selectionStart - 2000)
        val to = min(text.length, buffer.selectionEnd + 2000)
        val window = text.substring(from, to)     // read before apply {}, where `text` means ExtractedText.text
        return ExtractedText().apply {
            this.text = window
            startOffset = from
            partialStartOffset = -1
            partialEndOffset = -1
            selectionStart = buffer.selectionStart - from
            selectionEnd = buffer.selectionEnd - from
            this.flags = 0
        }
    }

    // MARK: Writing

    /** Where new text goes: the word being composed, else the selection. */
    private fun target(): Pair<Int, Int> =
        if (buffer.composingStart >= 0) buffer.composingStart to buffer.composingEnd
        else buffer.selectionStart to buffer.selectionEnd

    /** The caret position Android's newCursorPosition rule asks for, after inserting at [start]. */
    private fun caretFor(start: Int, length: Int, newCursorPosition: Int): Int =
        (if (newCursorPosition > 0) start + length + newCursorPosition - 1 else start + newCursorPosition)

    override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
        // Enter from keyboards that send it as text still gets auto-indent.
        if (text.toString() == "\n") {
            buffer.finishComposing()
            view.newline(true)
            return true
        }
        val (s, e) = target()
        val committed = text.toString()
        val caret = caretFor(s, committed.length, newCursorPosition).coerceIn(0, this.text.length - (e - s) + committed.length)
        buffer.finishComposing()
        buffer.replace(s, e, committed, caretAfter = caret, kind = EditorBuffer.Kind.TYPING, fromInput = true)
        buffer.breakUndoGroupAfterWord(committed)
        return true
    }

    override fun setComposingText(text: CharSequence, newCursorPosition: Int): Boolean {
        val (s, e) = target()
        val composing = text.toString()
        val caret = caretFor(s, composing.length, newCursorPosition).coerceIn(0, this.text.length - (e - s) + composing.length)
        // Mark the region first so the undo group holds the whole word.
        buffer.setComposing(s, max(s + 1, e))
        buffer.replace(s, e, composing, caretAfter = caret, kind = EditorBuffer.Kind.TYPING, fromInput = true)
        if (composing.isEmpty()) buffer.finishComposing() else buffer.setComposing(s, s + composing.length)
        if (view.batchDepth == 0) view.notifySelection()
        return true
    }

    override fun setComposingRegion(start: Int, end: Int): Boolean {
        val a = min(start, end).coerceIn(0, text.length)
        val b = max(start, end).coerceIn(0, text.length)
        if (a == b) buffer.finishComposing() else buffer.setComposing(a, b)
        if (view.batchDepth == 0) view.notifySelection()
        return true
    }

    override fun finishComposingText(): Boolean {
        buffer.finishComposing()
        buffer.breakUndoGroup()
        if (view.batchDepth == 0) view.notifySelection()
        return true
    }

    override fun setSelection(start: Int, end: Int): Boolean {
        buffer.select(start.coerceIn(0, text.length), end.coerceIn(0, text.length))
        return true
    }

    override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
        val selStart = buffer.selectionStart
        val selEnd = buffer.selectionEnd
        var a = max(0, selStart - max(0, beforeLength))
        var b = min(text.length, selEnd + max(0, afterLength))
        // Don't leave half of an emoji behind.
        if (a > 0 && a < text.length && Character.isLowSurrogate(text[a]) && Character.isHighSurrogate(text[a - 1])) a--
        if (b > 0 && b < text.length && Character.isLowSurrogate(text[b]) && Character.isHighSurrogate(text[b - 1])) b++
        // Delete after first so the offsets before stay right.
        if (b > selEnd) buffer.replace(selEnd, b, "", caretAfter = buffer.caret, anchorAfter = buffer.anchor, kind = EditorBuffer.Kind.DELETING, fromInput = true)
        if (a < selStart) buffer.replace(a, selStart, "", caretAfter = a + (buffer.caret - selStart), anchorAfter = a + (buffer.anchor - selStart),
            kind = EditorBuffer.Kind.DELETING, fromInput = true)
        return true
    }

    override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean {
        val selStart = buffer.selectionStart
        val selEnd = buffer.selectionEnd
        var a = selStart
        repeat(max(0, beforeLength)) { if (a > 0) a = if (a >= 2 && Character.isLowSurrogate(text[a - 1]) && Character.isHighSurrogate(text[a - 2])) a - 2 else a - 1 }
        var b = selEnd
        repeat(max(0, afterLength)) { if (b < text.length) b = if (b + 1 < text.length && Character.isHighSurrogate(text[b]) && Character.isLowSurrogate(text[b + 1])) b + 2 else b + 1 }
        return deleteSurroundingText(selStart - a, b - selEnd)
    }

    override fun sendKeyEvent(event: KeyEvent): Boolean {
        // Keyboards send Backspace and Enter as keys; handle them here so they arrive in order with text.
        if (event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DEL -> { if (buffer.composingStart >= 0) buffer.finishComposing(); view.deleteBackward(); return true }
                KeyEvent.KEYCODE_FORWARD_DEL -> { view.deleteForward(); return true }
                KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> { buffer.finishComposing(); view.newline(true); return true }
            }
        }
        return super.sendKeyEvent(event)
    }

    override fun performEditorAction(actionCode: Int): Boolean {
        if (actionCode == EditorInfo.IME_ACTION_UNSPECIFIED || actionCode == EditorInfo.IME_ACTION_NONE) {
            buffer.finishComposing(); view.newline(true); return true
        }
        return false
    }

    override fun performContextMenuAction(id: Int): Boolean {
        when (id) {
            android.R.id.selectAll -> view.selectAll()
            android.R.id.cut -> view.cut()
            android.R.id.copy -> view.copy()
            android.R.id.paste, android.R.id.pasteAsPlainText -> view.paste()
            android.R.id.undo -> view.undo()
            android.R.id.redo -> view.redo()
            else -> return false
        }
        return true
    }

    override fun requestCursorUpdates(cursorUpdateMode: Int): Boolean {
        view.setCursorUpdates(cursorUpdateMode)
        return true
    }

    override fun commitCompletion(text: CompletionInfo?) = false
    override fun commitCorrection(correctionInfo: CorrectionInfo?) = true
    override fun performPrivateCommand(action: String?, data: Bundle?) = false
    override fun clearMetaKeyStates(states: Int) = true
    override fun getEditable() = null
    override fun reportFullscreenMode(enabled: Boolean) = true
}
