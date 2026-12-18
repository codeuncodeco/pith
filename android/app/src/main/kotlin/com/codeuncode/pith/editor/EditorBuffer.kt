package com.codeuncode.pith.editor

import android.os.SystemClock
import com.codeuncode.pith.core.GapBuffer

/**
 * A document being edited: its text, line index, selection, keyboard
 * composition and undo history. Knows nothing about drawing.
 *
 * Offsets are UTF-16 units. [anchor] is where a selection started and [caret]
 * where it ends, so either can be the larger.
 */
class EditorBuffer(initial: CharSequence = "") {
    val text = GapBuffer(initial)
    val lines = LineMap(text)
    val colorer = Colorer(text, lines)

    var anchor = 0
        private set
    var caret = 0
        private set
    val selectionStart get() = minOf(anchor, caret)
    val selectionEnd get() = maxOf(anchor, caret)
    val hasSelection get() = anchor != caret

    /** The keyboard's in-progress word, or -1. Undo groups never split it. */
    var composingStart = -1
        private set
    var composingEnd = -1
        private set

    /** What kind of change this is, so typing groups into one undo step and commands don't. */
    enum class Kind { TYPING, DELETING, OTHER }

    /** Told about every change, after it is made. */
    interface Listener {
        fun textChanged(start: Int, oldEnd: Int, newEnd: Int, firstLine: Int, fromInput: Boolean) {}
        fun selectionChanged() {}
    }

    private val listeners = mutableListOf<Listener>()
    fun addListener(l: Listener) { listeners += l }

    // MARK: Changes

    /**
     * Replaces `[start, end)` with [new] and puts the caret at [caretAfter]
     * (default: after the new text). [fromInput] is true for changes the
     * keyboard made through its connection, which already knows about them.
     */
    fun replace(start: Int, end: Int, new: CharSequence, caretAfter: Int = start + new.length,
                anchorAfter: Int = caretAfter, kind: Kind = Kind.OTHER, fromInput: Boolean = false) {
        val s = start.coerceIn(0, text.length)
        val e = end.coerceIn(s, text.length)
        val removed = text.substring(s, e)
        val inserted = new.toString()
        if (removed == inserted && anchorAfter == anchor && caretAfter == caret) return
        record(Edit(s, removed, inserted, anchor, caret, anchorAfter, caretAfter), kind)
        apply(s, e, inserted, anchorAfter, caretAfter, fromInput)
    }

    /** Debug builds set this to log how long each change takes, for the speed checks. */
    var timing: ((Long) -> Unit)? = null

    private fun apply(s: Int, e: Int, inserted: String, anchorAfter: Int, caretAfter: Int, fromInput: Boolean) {
        val started = System.nanoTime()
        applyChange(s, e, inserted, anchorAfter, caretAfter, fromInput)
        timing?.invoke(System.nanoTime() - started)
    }

    private fun applyChange(s: Int, e: Int, inserted: String, anchorAfter: Int, caretAfter: Int, fromInput: Boolean) {
        text.replace(s, e, inserted)
        val change = lines.edit(s, e, inserted.length, text)
        colorer.edited(change)
        // Change.first is the first line whose start moved; the line holding the edit changed too.
        val first = minOf(change.first, lines.lineAt(s))
        // Keep the composing region in step with the text around it.
        if (composingStart >= 0) {
            if (e <= composingStart) { composingStart += inserted.length - (e - s); composingEnd += inserted.length - (e - s) }
            else if (s >= composingEnd) Unit
            else { composingStart = -1; composingEnd = -1 }
        }
        anchor = anchorAfter.coerceIn(0, text.length)
        caret = caretAfter.coerceIn(0, text.length)
        listeners.forEach { it.textChanged(s, e, s + inserted.length, first, fromInput) }
        listeners.forEach { it.selectionChanged() }
    }

    /** Replaces the whole text, as when a file is opened. Clears undo. */
    fun setText(new: CharSequence) {
        val oldLength = text.length
        text.setText(new)
        lines.rebuild(text)
        colorer.reset()
        undo.clear(); redo.clear(); open = null
        composingStart = -1; composingEnd = -1
        anchor = 0; caret = 0
        listeners.forEach { it.textChanged(0, oldLength, text.length, 0, false) }
        listeners.forEach { it.selectionChanged() }
    }

    fun select(anchor: Int, caret: Int = anchor) {
        val a = anchor.coerceIn(0, text.length)
        val c = caret.coerceIn(0, text.length)
        if (a == this.anchor && c == this.caret) return
        this.anchor = a; this.caret = c
        breakUndoGroup()
        listeners.forEach { it.selectionChanged() }
    }

    fun setComposing(start: Int, end: Int) {
        if (start < 0 || start >= end) { composingStart = -1; composingEnd = -1; return }
        composingStart = start.coerceIn(0, text.length)
        composingEnd = end.coerceIn(composingStart, text.length)
    }

    fun finishComposing() {
        composingStart = -1; composingEnd = -1
    }

    // MARK: Undo

    private class Edit(val start: Int, val removed: String, val inserted: String,
                       val anchorBefore: Int, val caretBefore: Int, val anchorAfter: Int, val caretAfter: Int)

    private class Group(val kind: Kind, var time: Long) { val edits = mutableListOf<Edit>() }

    private val undo = ArrayDeque<Group>()
    private val redo = ArrayDeque<Group>()
    private var open: Group? = null

    val canUndo get() = undo.isNotEmpty()
    val canRedo get() = redo.isNotEmpty()

    /** Ends the current undo step, for example when the caret moves. */
    fun breakUndoGroup() { if (composingStart < 0) open = null }

    /** Keyboards commit a word at a time; a space or punctuation after it ends the undo step, as on the Mac. */
    fun breakUndoGroupAfterWord(committed: String) {
        val last = committed.lastOrNull() ?: return
        if (!last.isLetterOrDigit()) breakUndoGroup()
    }

    private fun record(edit: Edit, kind: Kind) {
        redo.clear()
        val now = SystemClock.uptimeMillis()
        val group = open
        val continues = group != null && (composingStart >= 0 ||
            (group.kind == kind && kind != Kind.OTHER && now - group.time < 2000 && !edit.inserted.contains('\n')))
        if (continues) {
            group!!.edits += edit
            group.time = now
        } else {
            val g = Group(kind, now).also { it.edits += edit }
            undo.addLast(g)
            if (undo.size > 1000) undo.removeFirst()
            open = if (kind == Kind.OTHER) null else g
        }
    }

    fun undo() {
        val g = undo.removeLastOrNull() ?: return
        open = null; finishComposing()
        for (e in g.edits.asReversed()) apply(e.start, e.start + e.inserted.length, e.removed, e.anchorBefore, e.caretBefore, false)
        redo.addLast(g)
    }

    fun redo() {
        val g = redo.removeLastOrNull() ?: return
        open = null; finishComposing()
        for (e in g.edits) apply(e.start, e.start + e.removed.length, e.inserted, e.anchorAfter, e.caretAfter, false)
        undo.addLast(g)
    }
}
