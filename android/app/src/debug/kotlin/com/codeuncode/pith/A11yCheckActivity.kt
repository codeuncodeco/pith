package com.codeuncode.pith

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.RectF
import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.widget.FrameLayout
import com.codeuncode.pith.editor.EditorAccessibility
import com.codeuncode.pith.editor.EditorBuffer
import com.codeuncode.pith.editor.EditorView

/**
 * Checks the editor's accessibility node, actions and events in-process,
 * without TalkBack. Run with:
 * `adb shell am start -W -n com.codeuncode.pith/.A11yCheckActivity` and read `adb logcat -s PithA11y`.
 */
class A11yCheckActivity : Activity() {
    private val events = mutableListOf<AccessibilityEvent>()
    private var failures = 0
    private var checks = 0
    private lateinit var root: FrameLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        root = FrameLayout(this)
        setContentView(root)
    }

    private var ran = false
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // The clipboard is only readable with window focus.
        if (hasFocus && !ran) { ran = true; root.post { runAll() } }
    }

    private fun editor(text: String, wrap: Boolean = false): EditorView {
        root.removeAllViews()
        val view = EditorView(this, EditorBuffer(text)).apply { autoIndent = false; wordWrap = wrap; placeholder = "Start typing" }
        view.a11y.forceEnabled = true
        view.accessibilityDelegate = object : View.AccessibilityDelegate() {
            // Record and swallow: no accessibility service is running to send them to.
            @Suppress("DEPRECATION")
            override fun sendAccessibilityEventUnchecked(host: View, event: AccessibilityEvent) {
                host.onInitializeAccessibilityEvent(event)     // as View does before sending
                events += AccessibilityEvent.obtain(event)
            }
        }
        root.addView(view, ViewGroup.LayoutParams(1000, 1200))
        root.measure(View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1200, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 1000, 1200)
        view.requestFocus()
        view.a11y.flush()
        events.clear()
        return view
    }

    private fun check(name: String, ok: Boolean, detail: () -> String = { "" }) {
        checks++
        if (ok) Log.i(TAG, "ok   $name") else { failures++; Log.w(TAG, "FAIL $name ${detail()}") }
    }

    private fun node(v: EditorView): AccessibilityNodeInfo = v.createAccessibilityNodeInfo()
    private fun AccessibilityNodeInfo.has(a: AccessibilityAction) = actionList.any { it.id == a.id }

    private fun move(v: EditorView, forward: Boolean, granularity: Int, extend: Boolean = false): Boolean {
        val args = Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_MOVEMENT_GRANULARITY_INT, granularity)
            putBoolean(AccessibilityNodeInfo.ACTION_ARGUMENT_EXTEND_SELECTION_BOOLEAN, extend)
        }
        return v.performAccessibilityAction(
            if (forward) AccessibilityNodeInfo.ACTION_NEXT_AT_MOVEMENT_GRANULARITY else AccessibilityNodeInfo.ACTION_PREVIOUS_AT_MOVEMENT_GRANULARITY, args)
    }

    /** The text the last traversal event says was read. */
    private fun traversed(): String? {
        val e = events.lastOrNull { it.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_TRAVERSED_AT_MOVEMENT_GRANULARITY } ?: return null
        return e.text[0].subSequence(e.fromIndex, e.toIndex).toString()
    }

    private fun runAll() {
        val started = System.nanoTime()
        runCatching { smallDocument(); granularities(); editing(); hugeDocument(); bounds() }
            .onFailure { failures++; Log.e(TAG, "crashed", it) }
        Log.i(TAG, (if (failures == 0) "all $checks checks pass" else "$failures of $checks checks fail") +
            " in ${(System.nanoTime() - started) / 1_000_000} ms")
        finish()
    }

    private fun smallDocument() {
        var v = editor("")
        var n = node(v)
        check("empty: shows hint", n.isShowingHintText && n.text == "Start typing" && n.hintText == "Start typing")
        v = editor("hello world\nsecond line")
        v.buffer.select(3, 7)
        v.a11y.flush()
        n = node(v)
        check("class is EditText", n.className == "android.widget.EditText") { "${n.className}" }
        check("editable, multi-line, focusable, selectable", n.isEditable && n.isMultiLine && n.isFocusable && (android.os.Build.VERSION.SDK_INT < 33 || n.isTextSelectable))
        check("whole text exposed", n.text.toString() == "hello world\nsecond line")
        check("selection", n.textSelectionStart == 3 && n.textSelectionEnd == 7) { "${n.textSelectionStart},${n.textSelectionEnd}" }
        check("granularities", n.movementGranularities == 15) { "${n.movementGranularities}" }
        check("actions", n.has(AccessibilityAction.ACTION_SET_SELECTION) && n.has(AccessibilityAction.ACTION_SET_TEXT) &&
            n.has(AccessibilityAction.ACTION_NEXT_AT_MOVEMENT_GRANULARITY) && n.has(AccessibilityAction.ACTION_COPY) &&
            n.has(AccessibilityAction.ACTION_CUT) && n.has(AccessibilityAction.ACTION_CLICK) &&
            (android.os.Build.VERSION.SDK_INT < 30 || n.actionList.any { it.id == android.R.id.accessibilityActionImeEnter })) {
            n.actionList.joinToString { it.toString() }
        }
        check("input type multi-line text", n.inputType and android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0)
        check("character location extra data offered", n.availableExtraData.contains(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_KEY))
        val sel = events.lastOrNull { it.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED }
        check("selection event", sel != null && sel.fromIndex == 3 && sel.toIndex == 7 && sel.itemCount == 23 && sel.className == "android.widget.EditText")
    }

    private fun granularities() {
        val C = AccessibilityNodeInfo.MOVEMENT_GRANULARITY_CHARACTER
        val W = AccessibilityNodeInfo.MOVEMENT_GRANULARITY_WORD
        val L = AccessibilityNodeInfo.MOVEMENT_GRANULARITY_LINE
        val P = AccessibilityNodeInfo.MOVEMENT_GRANULARITY_PARAGRAPH
        val v = editor("fun main() {\n    println(\"hi 👋🏽\")\n\n\nlast_one")
        v.buffer.select(0)
        val words = mutableListOf<String>()
        while (move(v, true, W)) words += traversed()!!
        check("next word", words == listOf("fun", "main", "println", "hi", "last_one")) { "$words" }
        check("caret ends after last word", v.buffer.caret == v.buffer.text.length)
        val back = mutableListOf<String>()
        while (move(v, false, W)) back += traversed()!!
        check("previous word", back == listOf("last_one", "hi", "println", "main", "fun")) { "$back" }
        val lines = mutableListOf<String>()
        while (move(v, true, L)) lines += traversed()!!
        check("next line", lines == listOf("fun main() {\n", "    println(\"hi 👋🏽\")\n", "\n", "\n", "last_one")) { "$lines" }
        val paras = mutableListOf<String>()
        while (move(v, false, P)) paras += traversed()!!
        check("previous paragraph skips blank lines", paras == listOf("last_one", "    println(\"hi 👋🏽\")", "fun main() {")) { "$paras" }
        val wave = v.buffer.text.toString().indexOf("👋")
        v.buffer.select(wave)
        move(v, true, C)
        check("next character keeps emoji whole", traversed() == "👋🏽") { "${traversed()}" }
        move(v, false, C)
        check("previous character", traversed() == "👋🏽" && v.buffer.caret == wave)
        v.buffer.select(0)
        move(v, true, W, extend = true); move(v, true, W, extend = true)
        check("extend selection by word", v.buffer.selectionStart == 0 && v.buffer.selectionEnd == 8) { "${v.buffer.selectionStart},${v.buffer.selectionEnd}" }
        val t = events.last { it.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_TRAVERSED_AT_MOVEMENT_GRANULARITY }
        check("traversal event fields", t.movementGranularity == W && t.action == AccessibilityNodeInfo.ACTION_NEXT_AT_MOVEMENT_GRANULARITY)
        val i = events.indexOf(t)
        check("selection event comes before traversal", events.subList(0, i).lastOrNull()?.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED)

        // Wrapped rows are lines for TalkBack; paragraphs stay whole lines.
        val w = editor("word ".repeat(100).trim(), wrap = true)
        w.buffer.select(0)
        move(w, true, L)
        val row = traversed()!!
        check("wrapped row is a line", row.length in 5..200 && row.startsWith("word")) { row }
        w.buffer.select(0)
        move(w, true, P)
        check("paragraph is the whole line", traversed()!!.length == 499)
    }

    private fun editing() {
        val v = editor("abc def")
        v.buffer.select(3)
        v.a11y.flush(); events.clear()
        v.typed("X"); v.typed("Y")
        v.a11y.flush()
        val changes = events.filter { it.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED }
        check("typing coalesces into one text event", changes.size == 1) { "${changes.size}" }
        val e = changes.firstOrNull()
        check("text event fields", e != null && e.fromIndex == 3 && e.addedCount == 2 && e.removedCount == 0 &&
            e.beforeText.toString() == "abc def" && e.text[0].toString() == "abcXY def") { "$e" }

        events.clear()
        v.performAccessibilityAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0); putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, 3)
        })
        check("set selection", v.buffer.selectionStart == 0 && v.buffer.selectionEnd == 3)
        val clipboard = getSystemService(ClipboardManager::class.java)
        clipboard.setPrimaryClip(ClipData.newPlainText("t", "zz"))
        v.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CUT, null)
        check("cut", v.buffer.text.toString() == "XY def" && clipboard.primaryClip?.getItemAt(0)?.text == "abc") { v.buffer.text.toString() }
        v.performAccessibilityAction(AccessibilityNodeInfo.ACTION_PASTE, null)
        check("paste", v.buffer.text.toString() == "abcXY def")
        v.a11y.flush()
        val cutEvent = events.firstOrNull { it.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED }
        check("cut and paste in one pass report net change", cutEvent == null || cutEvent.text[0].toString() == "abcXY def")

        v.performAccessibilityAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "abcXY dog")
        })
        check("set text changes only what differs", v.buffer.text.toString() == "abcXY dog" && v.buffer.caret == 9)
        v.buffer.undo()
        check("set text undoes in one step", v.buffer.text.toString() == "abcXY def")
        v.buffer.select(5)
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            v.performAccessibilityAction(android.R.id.accessibilityActionImeEnter, null)
            check("IME enter inserts a line break", v.buffer.text.toString() == "abcXY\n def")
        }

        // In a run of spaces any position fits the diff; the event should still say where the caret typed.
        val spaces = editor("        ")
        spaces.buffer.select(4)
        spaces.a11y.flush(); events.clear()
        spaces.typed("  ")
        spaces.a11y.flush()
        val run = events.firstOrNull { it.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED }
        check("text event at the caret inside a run", run?.fromIndex == 4 && run.addedCount == 2) { "$run" }
    }

    private fun hugeDocument() {
        // 2 MB in 40,000 numbered lines.
        val text = buildString { for (i in 0 until 40_000) append("line ").append(i).append(" of the big file, with some words\n") }
        val v = editor(text)
        v.buffer.select(1_000_000)
        v.a11y.flush()
        var n = node(v)
        val a = v.a11y.start
        check("big file: window, not whole", n.text.length in 5_000..14_000) { "${n.text.length}" }
        check("big file: window starts at a line", a == 0 || text[a - 1] == '\n')
        check("big file: selection relative to window", n.textSelectionStart == 1_000_000 - a && n.text[n.textSelectionStart] == text[1_000_000])

        // Read forward line by line across window moves: every read must match the document.
        events.clear()
        val first = v.buffer.caret
        var ok = true
        var moves = 0
        repeat(400) {
            val before = v.buffer.caret
            move(v, true, AccessibilityNodeInfo.MOVEMENT_GRANULARITY_LINE)
            val read = traversed() ?: ""
            // The first step from mid-line reads the next line; after that the caret is at each line's start.
            if (moves > 0 && read != text.substring(before, v.buffer.caret)) ok = false
            moves++
        }
        check("big file: 400 lines read in order across window moves", ok && v.buffer.caret > first + 400 * 30)
        val moved = events.count { it.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED }
        check("big file: window moved and services told", moved >= 1) { "$moved" }
        n = node(v)
        check("big file: node follows caret", n.text[n.textSelectionStart] == text[v.buffer.caret])

        // Edits inside the window are reported relative to it.
        events.clear()
        val caret = v.buffer.caret
        v.typed("Z")
        v.a11y.flush()
        val e = events.firstOrNull { it.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED }
        check("big file: text event relative to window", e != null && e.addedCount == 1 && e.fromIndex == caret - v.a11y.start &&
            e.text[0][e.fromIndex] == 'Z' && e.beforeText!!.length + 1 == e.text[0].length) { "$e" }

        // A change before the window in the same pass as typing inside it; then one after it.
        events.clear()
        v.typed("Y")
        val c = v.buffer.caret + 5
        v.buffer.replace(0, 0, "head\n", caretAfter = c, anchorAfter = c)
        v.a11y.flush()
        val y = events.firstOrNull { it.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED }
        check("big file: typing survives an edit before the window", y != null && y.addedCount == 1 && y.removedCount == 0 &&
            y.text[0][y.fromIndex] == 'Y' && y.fromIndex == v.buffer.caret - 1 - v.a11y.start) { "$y" }
        events.clear()
        val end = v.buffer.text.length
        v.buffer.replace(end, end, "tail", caretAfter = v.buffer.caret, anchorAfter = v.buffer.caret)
        v.a11y.flush()
        check("big file: edits outside the window aren't reported", events.none { it.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED })

        // SET_TEXT replaces the window the service saw, nothing else.
        n = node(v)
        val window = n.text.toString()
        val start = v.a11y.start
        v.performAccessibilityAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "Q" + window)
        })
        check("big file: set text edits the window only", v.buffer.text.length == text.length + 2 + 1 + 5 + 4 && v.buffer.text[start] == 'Q' &&
            v.buffer.text.substring(5, start) == text.substring(0, start - 5))

        // Jumping far away moves the window there.
        v.buffer.select(10)
        v.a11y.flush()
        n = node(v)
        check("big file: jump to the top", v.a11y.start == 0 && n.textSelectionStart == 10)

        // Speed of typing into a big file, with events and without.
        fun perKey(): Long {
            repeat(20) { v.typed("k"); v.a11y.flush() }
            val t0 = System.nanoTime()
            repeat(200) { v.typed("k"); v.a11y.flush() }
            return (System.nanoTime() - t0) / 200 / 1000
        }
        v.a11y.forceEnabled = false
        val off = perKey()
        v.a11y.forceEnabled = true
        val on = perKey()
        var flushNanos = 0L
        repeat(200) { v.typed("k"); val t = System.nanoTime(); v.a11y.flush(); flushNanos += System.nanoTime() - t }
        Log.i(TAG, "big file: a typed key costs $off µs with accessibility off, $on µs on, of which ${flushNanos / 200 / 1000} µs is building events")
    }

    private fun bounds() {
        val v = editor("abc\ndef")
        val n = node(v)
        v.addExtraDataToAccessibilityNodeInfo(n, AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_KEY, Bundle().apply {
            putInt(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_ARG_START_INDEX, 0)
            putInt(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_ARG_LENGTH, 7)
        })
        @Suppress("DEPRECATION")
        val rects = n.extras.getParcelableArray(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_KEY)?.map { it as RectF? }
        check("character bounds", rects != null && rects.size == 7 && rects[0] != null && rects[3] == null && rects[4] != null &&
            rects[1]!!.left >= rects[0]!!.right - 0.5f && rects[4]!!.top >= rects[0]!!.bottom - 0.5f) { "$rects" }
        check("class name constant", EditorAccessibility.CLASS_NAME == "android.widget.EditText")
    }

    private companion object { const val TAG = "PithA11y" }
}
