package com.codeuncode.pith

import android.app.Activity
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.EditText
import android.widget.LinearLayout
import com.codeuncode.pith.editor.EditorBuffer
import com.codeuncode.pith.editor.EditorView

/**
 * Plays the same keyboard sessions into Pith's editor and into an EditText,
 * then compares text and selection. Run with:
 * `adb shell am start -W -n com.codeuncode.pith/.ImeCheckActivity` and read `adb logcat -s PithIme`.
 */
class ImeCheckActivity : Activity() {
    /** [expected] is for steps EditText handles later than this check can wait, such as key events. */
    private class Session(val name: String, val start: String, val selStart: Int, val selEnd: Int,
                          val expected: String? = null, val steps: (InputConnection) -> Unit)

    private val sessions = listOf(
        Session("type and commit", "", 0, 0) { it.commitText("hello", 1); it.commitText(" ", 1); it.commitText("world", 1) },
        Session("compose then commit", "ab", 2, 2) {
            it.setComposingText("w", 1); it.setComposingText("wo", 1); it.setComposingText("wor", 1); it.commitText("word", 1)
        },
        Session("autocorrect replaces the word before", "teh ", 4, 4) {
            it.beginBatchEdit(); it.setComposingRegion(0, 3); it.commitText("the", 1); it.endBatchEdit()
        },
        Session("compose inside text", "one  two", 4, 4) { it.setComposingText("x", 1); it.setComposingText("xy", 1); it.finishComposingText() },
        Session("cursor before composed text", "abc", 3, 3) { it.setComposingText("12", 0); it.finishComposingText() },
        Session("cursor beyond composed text", "abcdef", 3, 3) { it.setComposingText("12", 3); it.finishComposingText() },
        Session("delete an emoji", "a👋🏽", 5, 5) { it.deleteSurroundingText(2, 0) },
        Session("delete in code points", "a👋b", 3, 3) { it.deleteSurroundingTextInCodePoints(1, 0) },
        Session("delete around", "abcdef", 3, 3) { it.deleteSurroundingText(1, 2) },
        Session("delete around selection", "abcdef", 2, 4) { it.deleteSurroundingText(1, 1) },
        Session("backspace key", "abc", 3, 3, expected = "ab|2,2") { it.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL)); it.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL)) },
        Session("selection moves mid-word", "hello world", 3, 3) {
            it.setComposingRegion(0, 5); it.setSelection(8, 8); it.setComposingRegion(6, 11); it.setComposingText("there", 1); it.finishComposingText()
        },
        Session("replace a selection", "keep THIS keep", 5, 9) { it.commitText("that", 1) },
        Session("compose over a selection", "keep THIS keep", 5, 9) { it.setComposingText("th", 1); it.setComposingText("that", 1); it.finishComposingText() },
        Session("japanese composing", "", 0, 0) {
            it.setComposingText("に", 1); it.setComposingText("にほ", 1); it.setComposingText("にほん", 1); it.setComposingText("日本", 1); it.commitText("日本", 1)
        },
        Session("swipe word with space", "x", 1, 1) { it.beginBatchEdit(); it.commitText(" ", 1); it.setComposingText("swiped", 1); it.endBatchEdit(); it.finishComposingText() },
        Session("set selection backwards", "abcdef", 0, 0) { it.setSelection(5, 1) },
        Session("text before and after", "0123456789", 4, 6) {
            val before = it.getTextBeforeCursor(3, 0); val after = it.getTextAfterCursor(3, 0); val sel = it.getSelectedText(0)
            it.commitText("[$before|$sel|$after]", 1)
        },
        Session("compose empty clears", "ab", 2, 2) { it.setComposingText("xyz", 1); it.setComposingText("", 1); it.finishComposingText() },
        Session("commit with newline", "a", 1, 1) { it.commitText("b\nc", 1) },
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this)
        setContentView(root)
        var failures = 0
        for (s in sessions) {
            val field = EditText(this)
            val buffer = EditorBuffer(s.start)
            val editor = EditorView(this, buffer).apply { autoIndent = false }
            root.addView(field); root.addView(editor)
            field.setText(s.start); field.setSelection(s.selStart, s.selEnd)
            buffer.select(s.selStart, s.selEnd)
            val a = field.onCreateInputConnection(EditorInfo())!!
            val b = editor.onCreateInputConnection(EditorInfo())
            s.steps(a); s.steps(b)
            // Compare start and end: EditText reports a backwards selection as anchor and caret.
            val want = s.expected ?: "${field.text}|${minOf(field.selectionStart, field.selectionEnd)},${maxOf(field.selectionStart, field.selectionEnd)}"
            val got = "${buffer.text}|${buffer.selectionStart},${buffer.selectionEnd}"
            if (want == got) Log.i(TAG, "ok   ${s.name}") else { failures++; Log.w(TAG, "DIFF ${s.name}: EditText $want, Pith $got") }
            root.removeAllViews()
        }
        Log.i(TAG, if (failures == 0) "all ${sessions.size} sessions match" else "$failures of ${sessions.size} sessions differ")
        finish()
    }

    private companion object { const val TAG = "PithIme" }
}
