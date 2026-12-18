package com.codeuncode.pith.editor

import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.os.Parcelable
import android.view.KeyEvent
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import kotlin.math.max
import kotlin.math.min

/**
 * Makes [EditorView] look like a multi-line EditText to TalkBack, Switch
 * Access, Voice Access, Select to Speak and magnifiers.
 *
 * ## The text window
 *
 * Android's text APIs for accessibility assume the node's text is the whole
 * text: selection, granularity events, character bounds and ACTION_SET_TEXT
 * all use offsets into it, and every event carries it again. Handing a 10 MB
 * file over on each keystroke would make typing crawl and can overflow the
 * binder. So the editor exposes a *window*:
 *
 *  - Documents up to [WHOLE_LIMIT] units expose all their text, exactly as an
 *    EditText would.
 *  - Bigger ones expose about [HALF] units either side of the caret, widened
 *    to whole lines where that's cheap. Every offset that crosses the API
 *    (node selection, event indices, SET_SELECTION, SET_TEXT, character
 *    bounds) is relative to the window's start. When the caret comes within
 *    [MARGIN] of an edge that isn't the document's, the window is centred on
 *    the caret again and services are told to re-read the node with
 *    TYPE_WINDOW_CONTENT_CHANGED (CONTENT_CHANGE_TYPE_TEXT).
 *
 * The other design, a virtual node per visible line through an
 * AccessibilityNodeProvider, would let explore-by-touch land on single
 * lines, but TalkBack and Voice Access would no longer see one editable field
 * (no editing actions, no typing echo, no cursor control), which matters more
 * in an editor. The window keeps all EditText behaviour; its costs are that
 * services can't see text far from the caret (reading moves the caret, and
 * the window follows, so continuous reading still covers the whole file),
 * and that SET_TEXT replaces only the window, which is the text the service
 * was shown. Granularity moves are done here on the whole document and each
 * step is at most [SEGMENT_CAP] units, so a step always fits in the window.
 *
 * ## Cost when accessibility is off
 *
 * Buffer changes check [AccessibilityManager.isEnabled] (a cached boolean)
 * and return; nothing is built or posted. When it is on, text and selection
 * events are coalesced to one set per pass of the main loop, so a keyboard's
 * batch of edits is reported once.
 */
class EditorAccessibility internal constructor(private val view: EditorView) : EditorBuffer.Listener {
    private val buffer get() = view.buffer
    private val manager = view.context.getSystemService(AccessibilityManager::class.java)

    /** Debug checks set this to get events without an accessibility service running. */
    internal var forceEnabled = false
    val enabled get() = forceEnabled || manager.isEnabled

    // The window [start, end) in document offsets, and its text as services last saw it.
    internal var start = 0
        private set
    internal var end = 0
        private set
    private var reported: String? = null
    private var replaced = false
    // What changed since the last flush, merged into one span: [changedFrom, changedTo) of the
    // text now replaced changedRemoved units of the text before. changedFrom is -1 if nothing did.
    private var changedFrom = -1
    private var changedTo = 0
    private var changedRemoved = 0
    private var selectionDirty = false
    private var flushPosted = false
    private val flushRunnable = Runnable { flushPosted = false; flush() }

    init { buffer.addListener(this) }

    // MARK: Buffer changes

    override fun textChanged(start: Int, oldEnd: Int, newEnd: Int, firstLine: Int, fromInput: Boolean) {
        if (!enabled) { reported = null; return }
        if (reported == null) return schedule()
        // setText (a file opened) is the only change that leaves no undo or redo behind.
        if (start == 0 && newEnd == buffer.text.length && !buffer.canUndo && !buffer.canRedo) {
            replaced = true; return schedule()
        }
        // Keep the window over the same text: shift it, or stretch it over the change.
        val delta = newEnd - oldEnd
        if (oldEnd < this.start) {
            this.start += delta; this.end += delta
            if (changedFrom >= 0) { changedFrom += delta; changedTo += delta }
        } else if (start <= this.end) {
            this.start = min(this.start, start)
            this.end = max(this.end + delta, newEnd)
            if (changedFrom < 0) { changedFrom = start; changedTo = newEnd; changedRemoved = oldEnd - start }
            else {
                // Widen the span over the new change; untouched text it takes in counts as removed and added again.
                val from = min(changedFrom, start)
                val to = max(changedTo, oldEnd)
                changedRemoved += (changedFrom - from) + (to - changedTo)
                changedFrom = from
                changedTo = to + delta
            }
        }
        schedule()
    }

    override fun selectionChanged() {
        if (!enabled) return
        selectionDirty = true
        schedule()
    }

    private fun schedule() {
        if (flushPosted) return
        flushPosted = true
        view.post(flushRunnable)
    }

    /** Sends what changed since the last flush: text, then selection. */
    internal fun flush() {
        if (flushPosted) { view.removeCallbacks(flushRunnable); flushPosted = false }
        if (!enabled) return
        val before = if (replaced) null else reported
        replaced = false
        val moved = placeWindow(before == null)
        val now = buffer.text.substring(start, end)
        reported = now
        if (before == null || moved) send(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) { it.contentChangeTypes = AccessibilityEvent.CONTENT_CHANGE_TYPE_TEXT }
        else if (changedFrom >= 0) sendTextChanged(before, now, changedFrom - start, changedRemoved, changedTo - changedFrom)
        changedFrom = -1
        if (selectionDirty) {
            selectionDirty = false
            send(AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED) {
                it.fromIndex = rel(buffer.anchor); it.toIndex = rel(buffer.caret); it.itemCount = now.length
                it.text.add(now)
            }
        }
    }

    /** Puts the window where it should be. Returns true if it moved rather than just followed edits. */
    private fun placeWindow(fresh: Boolean): Boolean {
        val n = buffer.text.length
        if (n <= WHOLE_LIMIT) {
            val moved = start != 0 || end != n
            start = 0; end = n
            return moved && !fresh
        }
        val caret = buffer.caret
        val fits = !fresh && end - start <= 4 * HALF && start <= caret && caret <= end &&
            (start == 0 || caret - start >= MARGIN) && (end == n || end - caret >= MARGIN)
        if (fits) return false
        var a = max(0, caret - HALF)
        var b = min(n, a + 2 * HALF)
        a = max(0, b - 2 * HALF)
        start = snapStart(a); end = snapEnd(b)
        return true
    }

    private fun snapStart(a: Int): Int {
        val lineStart = buffer.lines.start(buffer.lines.lineAt(a))
        return if (a - lineStart <= SNAP) lineStart else unsplit(a)
    }

    private fun snapEnd(b: Int): Int {
        val t = buffer.text
        if (b >= t.length) return t.length
        val line = buffer.lines.lineAt(b)
        if (b == buffer.lines.start(line)) return b
        val lineEnd = buffer.lines.end(line, t)
        return if (lineEnd - b <= SNAP) lineEnd else unsplit(b)
    }

    /** Never cut between the halves of a surrogate pair. */
    private fun unsplit(i: Int): Int {
        val t = buffer.text
        return if (i in 1 until t.length && Character.isLowSurrogate(t[i]) && Character.isHighSurrogate(t[i - 1])) i - 1 else i
    }

    private fun rel(offset: Int) = (offset - start).coerceIn(0, end - start)

    /** The window's text, current. */
    private fun exposed(): String {
        if (flushPosted) flush()
        reported?.let { if (!replaced) return it }
        replaced = false
        placeWindow(true)
        return buffer.text.substring(start, end).also { reported = it }
    }

    // MARK: Events

    private inline fun send(type: Int, fill: (AccessibilityEvent) -> Unit) {
        @Suppress("DEPRECATION")
        val e = if (Build.VERSION.SDK_INT >= 30) AccessibilityEvent(type) else AccessibilityEvent.obtain(type)
        fill(e)
        view.sendAccessibilityEventUnchecked(e)
    }

    /**
     * Reports that [removed] units at [from] in [before] became [added] units in [now],
     * trimmed to what really differs (a keyboard often rewrites a whole word to add a
     * letter). Only the changed span is compared, so big windows cost nothing extra.
     */
    private fun sendTextChanged(before: String, now: String, from: Int, removed: Int, added: Int) {
        var p = from
        var r = removed
        var a = added
        if (p < 0 || p + r > before.length || p + a > now.length || before.length - r != now.length - a) {
            // Shouldn't happen; fall back to comparing everything.
            p = 0; r = before.length; a = now.length
        }
        while (r > 0 && a > 0 && before[p] == now[p]) { p++; r--; a-- }
        while (r > 0 && a > 0 && before[p + r - 1] == now[p + a - 1]) { r--; a-- }
        // Keep surrogate pairs whole.
        if (p > 0 && Character.isHighSurrogate(now[p - 1]) && (r > 0 || a > 0)) { p--; r++; a++ }
        if ((r > 0 || a > 0) && p + a < now.length && Character.isLowSurrogate(now[p + a])) { r++; a++ }
        if (r == 0 && a == 0) return
        send(AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED) {
            it.fromIndex = p
            it.removedCount = r
            it.addedCount = a
            it.beforeText = before
            it.text.add(now)
        }
    }

    /** Text for events Android sends on its own, such as focus, as TextView adds it. */
    internal fun populate(event: AccessibilityEvent) {
        if (!event.text.isEmpty()) return
        val text = if (buffer.text.length == 0) view.placeholder else reported ?: run { placeWindow(true); buffer.text.substring(start, end).also { reported = it } }
        if (!text.isNullOrEmpty()) event.text.add(text)
    }

    // MARK: Node

    internal fun initNode(info: AccessibilityNodeInfo) {
        info.className = CLASS_NAME
        val text = exposed()
        val hint = view.placeholder
        val empty = buffer.text.length == 0
        if (empty && hint != null) {
            info.text = hint
            info.isShowingHintText = true
        } else {
            info.text = text
            info.setTextSelection(rel(buffer.anchor), rel(buffer.caret))
        }
        info.hintText = hint
        info.isEditable = true
        info.isMultiLine = true
        info.inputType = view.a11yInputType
        info.isFocusable = true
        info.isClickable = true
        info.isLongClickable = true
        if (Build.VERSION.SDK_INT >= 33) info.isTextSelectable = true
        info.addAction(AccessibilityAction.ACTION_CLICK)
        info.addAction(AccessibilityAction.ACTION_LONG_CLICK)
        info.addAction(AccessibilityAction.ACTION_SET_TEXT)
        if (!empty) {
            info.movementGranularities = GRANULARITIES
            info.addAction(AccessibilityAction.ACTION_NEXT_AT_MOVEMENT_GRANULARITY)
            info.addAction(AccessibilityAction.ACTION_PREVIOUS_AT_MOVEMENT_GRANULARITY)
            info.addAction(AccessibilityAction.ACTION_SET_SELECTION)
        }
        if (buffer.hasSelection) {
            info.addAction(AccessibilityAction.ACTION_COPY)
            info.addAction(AccessibilityAction.ACTION_CUT)
        }
        if (runCatching { view.context.getSystemService(ClipboardManager::class.java).hasPrimaryClip() }.getOrDefault(false)) {
            info.addAction(AccessibilityAction.ACTION_PASTE)
        }
        if (view.isFocused && Build.VERSION.SDK_INT >= 30) info.addAction(AccessibilityAction.ACTION_IME_ENTER)
        val back = view.a11yCanScroll(false)
        val forward = view.a11yCanScroll(true)
        info.isScrollable = back || forward
        if (back) { info.addAction(AccessibilityAction.ACTION_SCROLL_BACKWARD); info.addAction(AccessibilityAction.ACTION_SCROLL_UP) }
        if (forward) { info.addAction(AccessibilityAction.ACTION_SCROLL_FORWARD); info.addAction(AccessibilityAction.ACTION_SCROLL_DOWN) }
        info.availableExtraData = if (Build.VERSION.SDK_INT >= 36) {
            listOf(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_KEY, AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_IN_WINDOW_KEY)
        } else listOf(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_KEY)
    }

    // MARK: Actions

    internal fun perform(action: Int, args: Bundle?): Boolean {
        when (action) {
            AccessibilityNodeInfo.ACTION_CLICK -> { view.showKeyboard(); return true }
            AccessibilityNodeInfo.ACTION_LONG_CLICK -> { view.a11yLongClick(); return true }
            AccessibilityNodeInfo.ACTION_NEXT_AT_MOVEMENT_GRANULARITY, AccessibilityNodeInfo.ACTION_PREVIOUS_AT_MOVEMENT_GRANULARITY -> {
                val g = args?.getInt(AccessibilityNodeInfo.ACTION_ARGUMENT_MOVEMENT_GRANULARITY_INT) ?: return false
                val extend = args.getBoolean(AccessibilityNodeInfo.ACTION_ARGUMENT_EXTEND_SELECTION_BOOLEAN)
                return traverse(action == AccessibilityNodeInfo.ACTION_NEXT_AT_MOVEMENT_GRANULARITY, g, extend)
            }
            AccessibilityNodeInfo.ACTION_SET_SELECTION -> {
                val length = exposed().length
                val a = args?.getInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, -1) ?: -1
                val b = args?.getInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, -1) ?: -1
                if (a == -1 && b == -1) { view.a11ySelect(buffer.caret, buffer.caret); return true }
                if (a !in 0..length || b !in 0..length) return false
                view.a11ySelect(start + a, start + b)
                return true
            }
            AccessibilityNodeInfo.ACTION_COPY -> { if (!buffer.hasSelection) return false; view.copy(); return true }
            AccessibilityNodeInfo.ACTION_CUT -> { if (!buffer.hasSelection) return false; view.cut(); return true }
            AccessibilityNodeInfo.ACTION_PASTE -> { view.paste(); return true }
            AccessibilityNodeInfo.ACTION_SET_TEXT -> {
                setText(args?.getCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE)?.toString() ?: "")
                return true
            }
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, android.R.id.accessibilityActionScrollDown -> return view.a11yScroll(true)
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD, android.R.id.accessibilityActionScrollUp -> return view.a11yScroll(false)
        }
        if (Build.VERSION.SDK_INT >= 30 && action == android.R.id.accessibilityActionImeEnter) {
            view.press(KeyEvent.KEYCODE_ENTER)
            return true
        }
        return false
    }

    /**
     * Replaces the window (all of a small document) with [new], as one undo
     * step that touches only what differs, so the caret and undo stay sensible.
     * The caret ends after the changed part.
     */
    private fun setText(new: String) {
        val old = exposed()
        val m = min(old.length, new.length)
        var p = 0
        while (p < m && old[p] == new[p]) p++
        if (p > 0 && Character.isHighSurrogate(old[p - 1])) p--
        var s = 0
        while (s < m - p && old[old.length - 1 - s] == new[new.length - 1 - s]) s++
        if (s > 0 && Character.isLowSurrogate(new[new.length - s])) s--
        if (p == old.length && p == new.length) return
        view.edit(start + p, end - s, new.substring(p, new.length - s))
    }

    // MARK: Moving by granularity
    //
    // As TextView does: forward reads the segment after the caret and leaves
    // the caret at its end, backward reads the one before and leaves it at the
    // start; extending moves only the caret end of the selection.

    private fun traverse(forward: Boolean, granularity: Int, extend: Boolean): Boolean {
        if (buffer.text.length == 0) return false
        val caret = buffer.caret
        val segment = when (granularity) {
            AccessibilityNodeInfo.MOVEMENT_GRANULARITY_CHARACTER -> if (forward) nextCharacter(caret) else previousCharacter(caret)
            AccessibilityNodeInfo.MOVEMENT_GRANULARITY_WORD -> if (forward) nextWord(caret) else previousWord(caret)
            AccessibilityNodeInfo.MOVEMENT_GRANULARITY_LINE -> if (forward) nextRow(caret) else previousRow(caret)
            AccessibilityNodeInfo.MOVEMENT_GRANULARITY_PARAGRAPH -> if (forward) nextParagraph(caret) else previousParagraph(caret)
            else -> null
        } ?: return false
        val (a, b) = cap(segment, forward)
        val to = if (forward) b else a
        view.a11ySelect(if (extend) buffer.anchor else to, to)
        if (!enabled) return true
        flush()
        send(AccessibilityEvent.TYPE_VIEW_TEXT_TRAVERSED_AT_MOVEMENT_GRANULARITY) {
            it.movementGranularity = granularity
            it.action = if (forward) AccessibilityNodeInfo.ACTION_NEXT_AT_MOVEMENT_GRANULARITY else AccessibilityNodeInfo.ACTION_PREVIOUS_AT_MOVEMENT_GRANULARITY
            it.fromIndex = rel(a)
            it.toIndex = rel(b)
            it.text.add(reported ?: "")
        }
        return true
    }

    /** Long segments (a minified line, say) are read in pieces, broken after a space if one is near. */
    private fun cap(segment: Pair<Int, Int>, forward: Boolean): Pair<Int, Int> {
        var (a, b) = segment
        if (b - a <= SEGMENT_CAP) return segment
        val t = buffer.text
        if (forward) {
            b = a + SEGMENT_CAP
            for (i in b downTo b - 200) if (t[i - 1] == ' ' || t[i - 1] == '\t') { b = i; break }
            b = unsplit(b)
        } else {
            a = b - SEGMENT_CAP
            for (i in a..a + 200) if (t[i] == ' ' || t[i] == '\t') { a = i + 1; break }
            a = unsplit(a)
        }
        return a to b
    }

    private fun nextCharacter(o: Int) = if (o >= buffer.text.length) null else o to view.nextCluster(o)
    private fun previousCharacter(o: Int) = if (o <= 0) null else view.previousCluster(o) to o

    private fun isWord(i: Int): Boolean {
        val t = buffer.text
        val c = t[i]
        if (c == '_' || c.isLetterOrDigit()) return true
        if (!Character.isSurrogate(c)) return false
        return Character.isLetterOrDigit(Character.codePointAt(t, if (Character.isLowSurrogate(c) && i > 0) i - 1 else i))
    }

    private fun nextWord(o: Int): Pair<Int, Int>? {
        val n = buffer.text.length
        var a = o
        while (a < n && !isWord(a)) a++
        if (a >= n) return null
        var b = a
        while (b < n && isWord(b)) b++
        return a to b
    }

    private fun previousWord(o: Int): Pair<Int, Int>? {
        var b = o
        while (b > 0 && !isWord(b - 1)) b--
        if (b == 0) return null
        var a = b
        while (a > 0 && isWord(a - 1)) a--
        return a to b
    }

    /** The screen row holding [o], with its line break if it ends the line. */
    private fun rowAt(o: Int): Pair<Int, Int> {
        val line = buffer.lines.lineAt(o)
        val layout = view.layouts.get(line)
        val r = layout.rowOf((o - layout.start).coerceIn(0, layout.length))
        val a = layout.start + layout.rowStarts[r]
        val b = if (r + 1 < layout.rows) layout.start + layout.rowStarts[r + 1] else buffer.lines.end(line, buffer.text)
        return a to b
    }

    private fun nextRow(o: Int): Pair<Int, Int>? {
        val n = buffer.text.length
        if (o >= n) return null
        val (a, b) = rowAt(o)
        if (o == a) return a to b
        if (b - a > SEGMENT_CAP) return o to b     // carry on through a long row
        return if (b >= n) null else rowAt(b)
    }

    private fun previousRow(o: Int): Pair<Int, Int>? {
        if (o <= 0) return null
        val (a, b) = rowAt(o - 1)
        return if (b > o && b - a > SEGMENT_CAP) a to o else a to b
    }

    private fun isBreak(c: Char) = c == '\n' || c == '\r'

    /** Paragraphs are lines with something on them; blank lines are skipped, as TextView does. */
    private fun nextParagraph(o: Int): Pair<Int, Int>? {
        val t = buffer.text
        var a = o
        while (a < t.length && isBreak(t[a])) a++
        if (a >= t.length) return null
        return a to buffer.lines.contentEnd(buffer.lines.lineAt(a), t)
    }

    private fun previousParagraph(o: Int): Pair<Int, Int>? {
        val t = buffer.text
        var b = o
        while (b > 0 && isBreak(t[b - 1])) b--
        if (b == 0) return null
        return buffer.lines.start(buffer.lines.lineAt(b - 1)) to b
    }

    // MARK: Character bounds, for magnifiers and Select to Speak

    internal fun addExtraData(info: AccessibilityNodeInfo, key: String, args: Bundle?) {
        val inWindow = Build.VERSION.SDK_INT >= 36 && key == AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_IN_WINDOW_KEY
        if (key != AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_KEY && !inWindow) return
        val text = exposed()
        val from = args?.getInt(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_ARG_START_INDEX, -1) ?: -1
        val count = args?.getInt(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_ARG_LENGTH, -1) ?: -1
        if (from < 0 || count <= 0 || from >= text.length) return
        val n = min(count, min(text.length - from, MAX_LOCATIONS))
        val origin = IntArray(2).also { if (inWindow) view.getLocationInWindow(it) else view.getLocationOnScreen(it) }
        val rects = arrayOfNulls<Parcelable>(n)
        val left = view.a11yTextLeft
        val rowHeight = view.a11yLineHeight
        val gutter = view.a11yGutterWidth
        var line = -1
        var layout: LineLayout? = null
        var top: Float? = null
        for (k in 0 until n) {
            val o = start + from + k
            if (layout == null || o < layout.start || o > layout.start + layout.length) {
                line = buffer.lines.lineAt(o)
                layout = view.layouts.get(line)
                top = view.a11yLineTop(line)
            }
            val y0 = top ?: continue
            val i = o - layout.start
            if (i >= layout.length) continue                   // a line break has no box
            val y = y0 + layout.rowOf(i) * rowHeight
            val r = RectF(left + layout.xAt(i), y, left + layout.xEnd(i), y + rowHeight)
            if (r.bottom <= 0 || r.top >= view.height || r.right <= gutter || r.left >= view.width) continue
            r.offset(origin[0].toFloat(), origin[1].toFloat())
            rects[k] = r
        }
        info.extras.putParcelableArray(key, rects)
    }

    // MARK: Keyboard focus
    //
    // Tab types a tab, so it can't also leave the editor. Ctrl+Tab and
    // Ctrl+Shift+Tab move focus out (as in GTK and many IDEs), and so does Tab
    // or Shift+Tab straight after Escape (as in CodeMirror and VS Code's
    // "tab moves focus").

    private var escaped = false

    internal fun handleFocusKey(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN) return false
        when (event.keyCode) {
            KeyEvent.KEYCODE_ESCAPE -> { escaped = true; return false }
            KeyEvent.KEYCODE_TAB -> {
                val leave = event.isCtrlPressed || (escaped && !event.isAltPressed && !event.isMetaPressed)
                escaped = false
                if (!leave) return false
                val direction = if (event.isShiftPressed) View.FOCUS_BACKWARD else View.FOCUS_FORWARD
                // Forward and backward aren't in focusSearch's annotation, but ViewRootImpl
                // searches this way for Tab itself, and Compose handles it for its own views.
                @SuppressLint("WrongConstant")
                val next = view.focusSearch(direction)
                if (next != null && next !== view) next.requestFocus(direction)
                return true
            }
            KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_SHIFT_RIGHT, KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_CTRL_RIGHT -> return false
            else -> { escaped = false; return false }
        }
    }

    companion object {
        const val CLASS_NAME = "android.widget.EditText"
        /** Documents up to this size are exposed whole, as an EditText would. */
        const val WHOLE_LIMIT = 50_000
        /** Bigger ones expose this much either side of the caret. */
        const val HALF = 5_000
        /** The window moves when the caret gets this close to one of its edges. */
        const val MARGIN = 2_500
        /** The longest single step of reading by line, paragraph or word. Must stay below [MARGIN]. */
        const val SEGMENT_CAP = 2_000
        /** How far the window's edges may stretch to reach a line boundary. */
        private const val SNAP = 1_000
        /** AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_ARG_MAX_LENGTH, which is API 31+. */
        private const val MAX_LOCATIONS = 20_000
        private const val GRANULARITIES = AccessibilityNodeInfo.MOVEMENT_GRANULARITY_CHARACTER or
            AccessibilityNodeInfo.MOVEMENT_GRANULARITY_WORD or AccessibilityNodeInfo.MOVEMENT_GRANULARITY_LINE or
            AccessibilityNodeInfo.MOVEMENT_GRANULARITY_PARAGRAPH
    }
}
