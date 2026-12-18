package com.codeuncode.pith.editor

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.icu.text.BreakIterator
import android.os.SystemClock
import android.text.InputType
import android.util.TypedValue
import android.view.ActionMode
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import android.view.inputmethod.CursorAnchorInfo
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.Magnifier
import android.widget.OverScroller
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pith's editing area. Draws only the lines on screen, keeps its own caret,
 * selection handles and floating menu, and talks to keyboards directly
 * through [EditorInputConnection], so big files stay fast.
 */
@SuppressLint("ViewConstructor")
class EditorView(context: Context, val buffer: EditorBuffer) : View(context), EditorBuffer.Listener {

    var theme: EditorTheme = EditorTheme.light
        set(value) { field = value; invalidate() }

    /** Code turns autocorrect off; plain text and Markdown leave it on. */
    var isCode = false
        set(value) { if (field != value) { field = value; imm.restartInput(this) } }

    var showLineNumbers = true
        set(value) { field = value; relayout() }

    var wordWrap = false
        set(value) { if (field != value) { field = value; relayout() } }

    var onStateChanged: (() -> Unit)? = null

    /** Shown faintly while the document is empty. */
    var placeholder: String? = null
        set(value) { field = value; invalidate() }

    var highlightCurrentLine = true
        set(value) { field = value; invalidate() }

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    // MARK: Fonts and metrics

    /** Text size in sp; pinch to change. */
    var textSizeSp = 14f
        set(value) {
            val v = value.coerceIn(8f, 40f)
            if (v == field) return
            field = v
            applyTextSize()
            onZoom?.invoke(v)
        }

    val layouts = LineLayouts(buffer)
    private val paint get() = layouts.paint
    private val gutterPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fill = Paint()
    private var lineHeight = 0f
    private var baseline = 0f
    private var gutterWidth = 0f
    private val textPadding get() = dp(8f)
    private val textLeft get() = gutterWidth + textPadding

    /**
     * Pith brings its own monospace font: some phones' font settings (OnePlus,
     * for one) swap Android's monospace font for a proportional one.
     */
    private val mono: Typeface = runCatching { resources.getFont(com.codeuncode.pith.R.font.jetbrains_mono) }.getOrDefault(Typeface.MONOSPACE)

    private fun applyTextSize() {
        val px = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, textSizeSp, resources.displayMetrics)
        paint.typeface = mono
        // Ligatures would join characters such as != into one shape, so the caret couldn't sit between them.
        paint.fontFeatureSettings = "'calt' 0, 'liga' 0"
        paint.textSize = px
        gutterPaint.typeface = mono
        gutterPaint.textSize = px * 0.85f
        gutterPaint.textAlign = Paint.Align.RIGHT
        val fm = paint.fontMetrics
        lineHeight = ceil((fm.descent - fm.ascent) * 1.35f)
        baseline = (lineHeight - (fm.descent - fm.ascent)) / 2 - fm.ascent
        relayout()
    }

    private fun relayout() {
        val digits = max(2, buffer.lines.count.toString().length)
        gutterWidth = if (showLineNumbers) dp(12f) + gutterPaint.measureText("8".repeat(digits)) + dp(8f) else 0f
        layouts.wrapWidth = if (wordWrap && width > 0) max(dp(40f), width - textLeft - dp(12f)) else 0f
        layouts.clear()
        clampScroll()
        invalidate()
        updateCursorAnchor()
    }

    // MARK: Scrolling
    //
    // The top of the screen is a line plus a pixel offset into it, never a
    // pixel position in the whole file, so nothing needs measuring in full.

    private var topLine = 0
    private var topOffset = 0f
    private var scrollXf = 0f
    private val scroller = OverScroller(context)
    private var flingLastY = 0
    private var flingLastX = 0

    /** Scrolls by [dy] pixels down and [dx] right. */
    fun scrollByPixels(dx: Float, dy: Float) {
        var d = dy + topOffset
        var line = topLine
        val count = buffer.lines.count
        // Big jumps (a hard fling in a huge file) estimate instead of measuring every line.
        if (abs(d) > height * 20f && layouts.wrapWidth > 0f) {
            line = (line + (d / lineHeight).toInt()).coerceIn(0, count - 1); d = 0f
        }
        while (d < 0 && line > 0) { line--; d += rowsHeight(line) }
        if (d < 0) d = 0f
        while (line < count - 1 && d >= rowsHeight(line)) { d -= rowsHeight(line); line++ }
        topLine = line; topOffset = d
        if (layouts.wrapWidth <= 0f) scrollXf += dx
        clampScroll()
        invalidate()
        updateCursorAnchor()
    }

    private fun rowsHeight(line: Int) = layouts.rows(line) * lineHeight

    private fun clampScroll() {
        val count = buffer.lines.count
        if (topLine >= count) { topLine = max(0, count - 1); topOffset = 0f }
        // Let the last line scroll up to the middle of the screen, not out of sight.
        val maxTop = maxTopLine()
        if (topLine > maxTop.first || (topLine == maxTop.first && topOffset > maxTop.second)) { topLine = maxTop.first; topOffset = maxTop.second }
        val maxX = max(0f, layouts.widestSeen + textLeft + dp(24f) - width)
        scrollXf = if (layouts.wrapWidth > 0f) 0f else scrollXf.coerceIn(0f, maxX)
    }

    private fun maxTopLine(): Pair<Int, Float> {
        var room = height / 2f
        var line = buffer.lines.count - 1
        while (line > 0 && room - rowsHeight(line) > 0) { room -= rowsHeight(line); line-- }
        return if (line == 0 && room > 0) 0 to 0f else line to max(0f, rowsHeight(line) - room)
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            val dy = scroller.currY - flingLastY
            val dx = scroller.currX - flingLastX
            flingLastY = scroller.currY; flingLastX = scroller.currX
            scrollByPixels(dx.toFloat(), dy.toFloat())
            postInvalidateOnAnimation()
        }
    }

    private fun fling(vx: Float, vy: Float) {
        flingLastX = 0; flingLastY = 0
        scroller.fling(0, 0, -vx.toInt(), -vy.toInt(), Int.MIN_VALUE, Int.MAX_VALUE, Int.MIN_VALUE, Int.MAX_VALUE)
        postInvalidateOnAnimation()
    }

    /** y of the top of [line] on screen, if it's near enough to find by walking from the top line. */
    private fun lineTop(line: Int): Float? {
        var y = -topOffset
        if (line < topLine) {
            var l = topLine
            while (l > line) { l--; y -= rowsHeight(l); if (y < -height * 4) return null }
            return y
        }
        var l = topLine
        while (l < line) { y += rowsHeight(l); l++; if (y > height * 5) return null }
        return y
    }

    /** Scrolls the least distance that shows the caret, with a little room around it. */
    fun revealCaret() {
        if (width == 0 || height == 0) { post { revealCaret() }; return }
        val line = buffer.lines.lineAt(buffer.caret)
        val layout = layouts.get(line)
        val index = buffer.caret - layout.start
        val row = layout.rowOf(index)
        val margin = lineHeight
        val top = lineTop(line)
        if (top == null) {
            // Far away: jump there, with the caret a third of the way down.
            topLine = line; topOffset = 0f
            scrollByPixels(0f, -height / 3f + row * lineHeight)
        } else {
            val rowTop = top + row * lineHeight
            if (rowTop < margin) scrollByPixels(0f, rowTop - margin)
            else if (rowTop + lineHeight > height - margin) scrollByPixels(0f, rowTop + lineHeight - (height - margin))
        }
        if (layouts.wrapWidth <= 0f) {
            val x = layout.xAt(index)
            val visible = width - textLeft
            if (x - scrollXf < dp(16f)) scrollXf = max(0f, x - dp(48f))
            else if (x - scrollXf > visible - dp(16f)) scrollXf = x - visible + dp(48f)
            clampScroll()
        }
        invalidate()
    }

    // MARK: Hit testing

    /** The document offset nearest to a point on screen. */
    fun offsetAt(px: Float, py: Float): Int {
        var y = -topOffset
        var line = topLine
        val count = buffer.lines.count
        if (py < y) {
            while (line > 0 && py < y) { line--; y -= rowsHeight(line) }
        } else {
            while (line < count - 1 && py >= y + rowsHeight(line)) { y += rowsHeight(line); line++ }
        }
        val layout = layouts.get(line)
        val row = ((py - y) / lineHeight).toInt().coerceIn(0, layout.rows - 1)
        return layout.start + layout.indexAt(row, px - textLeft + scrollXf)
    }

    /** Where the caret for [offset] is drawn: left x, top y, or null if off screen. */
    private fun pointOf(offset: Int): Pair<Float, Float>? {
        val line = buffer.lines.lineAt(offset)
        val top = lineTop(line) ?: return null
        val layout = layouts.get(line)
        val index = (offset - layout.start).coerceIn(0, layout.length)
        return (textLeft - scrollXf + layout.xAt(index)) to (top + layout.rowOf(index) * lineHeight)
    }

    // MARK: Drawing

    private var lineColors = IntArray(256)

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        relayout()
        if (h < oldh && isFocused) revealCaret()     // the keyboard came up
    }

    /** Debug builds log how long drawing takes, for the speed checks. */
    private val measureDraw = context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0
    private var drawNanos = LongArray(120)
    private var drawCount = 0

    override fun onDraw(canvas: Canvas) {
        val started = if (measureDraw) System.nanoTime() else 0L
        drawEditor(canvas)
        if (measureDraw) {
            drawNanos[drawCount++ % drawNanos.size] = System.nanoTime() - started
            if (drawCount % drawNanos.size == 0) {
                val sorted = drawNanos.sorted()
                android.util.Log.i("PithSpeed", "draw ms: median %.2f, 95th %.2f, max %.2f".format(
                    sorted[sorted.size / 2] / 1e6, sorted[sorted.size * 95 / 100] / 1e6, sorted.last() / 1e6))
            }
        }
    }

    private fun drawEditor(canvas: Canvas) {
        val t = theme
        // Compose hosts this view without clipping, so stay inside our own bounds.
        canvas.clipRect(0, 0, width, height)
        canvas.drawColor(t.background)
        val count = buffer.lines.count
        val caretLine = buffer.lines.lineAt(buffer.caret)
        val selStart = buffer.selectionStart
        val selEnd = buffer.selectionEnd

        // Colour what's on screen, giving up for this frame if the file is long and still being read.
        val lastVisible = lastVisibleLine()
        val colored = buffer.colorer.prepare(lastVisible, System.nanoTime() + 6_000_000)
        if (!colored) postInvalidateOnAnimation()

        var y = -topOffset
        var line = topLine
        canvas.save()
        while (line < count && y < height) {
            val layout = layouts.get(line)
            val h = layout.rows * lineHeight
            if (highlightCurrentLine && line == caretLine && selStart == selEnd) {
                fill.color = t.currentLine
                canvas.drawRect(0f, y, width.toFloat(), y + h, fill)
            }
            drawMarks(canvas, layout, y, selStart == selEnd)
            drawSelection(canvas, layout, y, selStart, selEnd)
            drawText(canvas, layout, y)
            if (showLineNumbers) drawLineNumber(canvas, line, y, line == caretLine)
            y += h
            line++
        }
        canvas.restore()
        if (showLineNumbers) {
            fill.color = t.separator
            canvas.drawRect(gutterWidth - dp(1f), 0f, gutterWidth, height.toFloat(), fill)
        }
        drawPlaceholder(canvas)
        drawCaretAndHandles(canvas)
    }

    private fun drawPlaceholder(canvas: Canvas) {
        val hint = placeholder ?: return
        if (buffer.text.length != 0) return
        val color = paint.color
        paint.color = theme.gutterText
        canvas.drawText(hint, textLeft + dp(2f), -topOffset + baseline, paint)
        paint.color = color
    }

    private fun lastVisibleLine(): Int {
        var y = -topOffset
        var line = topLine
        val count = buffer.lines.count
        while (line < count - 1 && y + rowsHeight(line) < height) { y += rowsHeight(line); line++ }
        return line
    }

    private fun drawSelection(canvas: Canvas, layout: LineLayout, top: Float, selStart: Int, selEnd: Int) {
        if (selStart == selEnd) return
        val lineEnd = layout.start + layout.length
        // A selection starting after this line's break belongs to the next line.
        if (selEnd < layout.start || selStart > lineEnd) return
        if (selEnd == layout.start && selStart < layout.start) return
        fill.color = theme.selection
        val from = (selStart - layout.start).coerceIn(0, layout.length)
        val to = (selEnd - layout.start).coerceIn(0, layout.length)
        val includesBreak = selEnd > lineEnd
        canvas.save()
        canvas.clipRect(gutterWidth, 0f, width.toFloat(), height.toFloat())
        for (r in 0 until layout.rows) {
            val rs = layout.rowStarts[r]
            val re = layout.rowStarts[r + 1]
            val a = max(from, rs)
            val b = min(to, re)
            val lastRow = r == layout.rows - 1
            if (a > b || (a == b && !(lastRow && includesBreak && a == re))) continue
            val left = textLeft - scrollXf + layout.xAt(a)
            var right = textLeft - scrollXf + (if (b > a) layout.xEnd(b - 1) else layout.xAt(a))
            if (lastRow && includesBreak) right += layouts.spaceWidth
            canvas.drawRect(left, top + r * lineHeight, right, top + (r + 1) * lineHeight, fill)
        }
        canvas.restore()
    }

    private fun drawText(canvas: Canvas, layout: LineLayout, top: Float) {
        val n = layout.length
        if (n == 0) return
        // Colours for this line: plain text first, then tokens on top.
        if (lineColors.size < n) lineColors = IntArray(n + 256)
        java.util.Arrays.fill(lineColors, 0, n, theme.text)
        buffer.colorer.color(layout.line, layout.chars, n, lineColors, theme)
        canvas.save()
        canvas.clipRect(gutterWidth, 0f, width.toFloat(), height.toFloat())
        val left = textLeft - scrollXf
        val minX = scrollXf - dp(32f)
        val maxX = scrollXf + width
        for (r in 0 until layout.rows) {
            val rowY = top + r * lineHeight
            if (rowY + lineHeight < 0 || rowY > height) continue
            var i = layout.rowStarts[r]
            val end = layout.rowStarts[r + 1]
            // Skip what's scrolled off to the left of a long line.
            if (layouts.wrapWidth <= 0f && end - i > 200) i = firstAtOrAfter(layout, i, end, minX)
            while (i < end) {
                if (layout.xAt(i) > maxX) break
                val c = layout.chars[i]
                if (c == '\t' || c == ' ') { i++; continue }
                val color = lineColors[i]
                var j = i + 1
                while (j < end && lineColors[j] == color && layout.chars[j] != '\t' && j - i < 512) j++
                paint.color = color
                canvas.drawTextRun(layout.chars, i, j - i, i, j - i, left + layout.xAt(i), rowY + baseline, false, paint)
                i = j
            }
        }
        canvas.restore()
    }

    private fun firstAtOrAfter(layout: LineLayout, from: Int, to: Int, x: Float): Int {
        var lo = from; var hi = to
        while (lo < hi) { val mid = (lo + hi) ushr 1; if (layout.xAt(mid) < x) lo = mid + 1 else hi = mid }
        var i = max(from, lo - 1)
        if (i > from && Character.isLowSurrogate(layout.chars[i])) i--
        return i
    }

    private fun drawLineNumber(canvas: Canvas, line: Int, top: Float, current: Boolean) {
        fill.color = theme.background
        canvas.drawRect(0f, top, gutterWidth - dp(1f), top + lineHeight, fill)
        gutterPaint.color = if (current) theme.gutterCurrent else theme.gutterText
        canvas.drawText((line + 1).toString(), gutterWidth - dp(8f), top + baseline - (paint.textSize - gutterPaint.textSize) / 3, gutterPaint)
    }

    // MARK: Caret, handles and magnifier

    private var caretVisible = true
    private val blink = object : Runnable {
        override fun run() {
            caretVisible = !caretVisible
            invalidateCaret()
            postDelayed(this, 500)
        }
    }

    private fun restartBlink() {
        removeCallbacks(blink)
        caretVisible = true
        if (isFocused) postDelayed(blink, 500)
    }

    private fun invalidateCaret() = invalidate()

    private val handles: Array<Drawable?> = context.obtainStyledAttributes(
        intArrayOf(android.R.attr.textSelectHandleLeft, android.R.attr.textSelectHandleRight, android.R.attr.textSelectHandle)
    ).let { a -> Array(3) { a.getDrawable(it) }.also { a.recycle() } }

    /** Which handles show: none, the single insertion handle, or the two selection handles. */
    private enum class HandleMode { NONE, INSERTION, SELECTION }
    private var handleMode = HandleMode.NONE
    private val handleRects = arrayOf(RectF(), RectF(), RectF())
    private val hideInsertionHandle = Runnable { if (handleMode == HandleMode.INSERTION && dragging < 0) { handleMode = HandleMode.NONE; invalidate() } }

    private fun showHandles(mode: HandleMode) {
        handleMode = mode
        removeCallbacks(hideInsertionHandle)
        if (mode == HandleMode.INSERTION) postDelayed(hideInsertionHandle, 4000)
        invalidate()
    }

    private fun drawCaretAndHandles(canvas: Canvas) {
        for (r in handleRects) r.setEmpty()
        if (!buffer.hasSelection && isFocused && caretVisible) {
            pointOf(buffer.caret)?.let { (x, y) ->
                if (x >= gutterWidth - dp(1f)) {
                    fill.color = theme.caret
                    canvas.drawRect(x - dp(1f), y, x + dp(1f), y + lineHeight, fill)
                }
            }
        }
        when (handleMode) {
            HandleMode.NONE -> Unit
            HandleMode.INSERTION -> if (!buffer.hasSelection) drawHandle(canvas, 2, buffer.caret)
            HandleMode.SELECTION -> if (buffer.hasSelection) {
                drawHandle(canvas, 0, buffer.selectionStart)
                drawHandle(canvas, 1, buffer.selectionEnd)
            }
        }
    }

    private fun drawHandle(canvas: Canvas, which: Int, offset: Int) {
        val d = handles[which] ?: return
        val (x, y) = pointOf(offset) ?: return
        if (x < gutterWidth - dp(2f) || x > width + dp(2f)) return
        val w = d.intrinsicWidth
        val h = d.intrinsicHeight
        // Left handle's point is at its top right, right handle's at top left, the insertion handle's at top centre.
        val left = when (which) { 0 -> x - w * 3 / 4f; 1 -> x - w / 4f; else -> x - w / 2f }
        val top = y + lineHeight
        d.setBounds(left.roundToInt(), top.roundToInt(), (left + w).roundToInt(), (top + h).roundToInt())
        d.setTint(theme.handle)
        d.draw(canvas)
        handleRects[which].set(left - dp(8f), top - dp(8f), left + w + dp(8f), top + h + dp(8f))
    }

    private val magnifier: Magnifier? by lazy { runCatching { Magnifier.Builder(this).build() }.getOrNull() }

    private fun showMagnifier(offset: Int) {
        val (x, y) = pointOf(offset) ?: return
        magnifier?.show(x, y + lineHeight / 2)
    }

    // MARK: Touch

    /** -1, or the handle being dragged: 0 start, 1 end, 2 insertion. */
    private var dragging = -1
    private var dragOffsetY = 0f
    private var selectingByDrag = false
    private var selectingWords = false
    private var wordAnchorStart = 0
    private var wordAnchorEnd = 0
    private var mouseSelecting = false

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean {
            if (!scroller.isFinished) scroller.forceFinished(true)
            return true
        }

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            val offset = offsetAt(e.x, e.y)
            val tappedCaret = !buffer.hasSelection && offset == buffer.caret && isFocused
            buffer.finishComposing()
            buffer.select(offset)
            showKeyboard()
            if (tappedCaret) startActions() else stopActions()
            showHandles(HandleMode.INSERTION)
            return true
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            selectWordAt(offsetAt(e.x, e.y))
            return true
        }

        override fun onLongPress(e: MotionEvent) {
            if (scale.isInProgress) return
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            selectWordAt(offsetAt(e.x, e.y))
            selectingByDrag = true
            selectingWords = true
            wordAnchorStart = buffer.selectionStart
            wordAnchorEnd = buffer.selectionEnd
            showMagnifier(buffer.caret)
        }

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            if (selectingByDrag || dragging >= 0 || scale.isInProgress) return false
            // Keep scrolling to one axis unless the gesture is clearly diagonal.
            if (abs(dx) > abs(dy) * 2) scrollByPixels(dx, 0f) else if (abs(dy) > abs(dx) * 2) scrollByPixels(0f, dy) else scrollByPixels(dx, dy)
            return true
        }

        override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
            if (selectingByDrag || dragging >= 0) return false
            fling(if (abs(vx) > abs(vy) * 2) vx else 0f, if (abs(vy) > abs(vx) * 2) vy else vy)
            return true
        }
    })

    private val scale = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            textSizeSp *= detector.scaleFactor
            return true
        }
    })

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.isFromSource(android.view.InputDevice.SOURCE_MOUSE) && handleMouse(event)) return true
        scale.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragging = handleRects.indexOfFirst { !it.isEmpty && it.contains(event.x, event.y) }
                if (dragging >= 0) {
                    val offset = when (dragging) { 0 -> buffer.selectionStart; 1 -> buffer.selectionEnd; else -> buffer.caret }
                    val (_, y) = pointOf(offset) ?: (0f to event.y)
                    dragOffsetY = event.y - (y + lineHeight / 2)
                    parent?.requestDisallowInterceptTouchEvent(true)
                    removeCallbacks(hideInsertionHandle)
                    stopActions()
                    return true
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragging >= 0) { dragHandle(event); return true }
                if (selectingByDrag) { extendWordSelection(event); return true }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val wasSelecting = dragging >= 0 || selectingByDrag
                if (dragging == 2) showHandles(HandleMode.INSERTION)
                dragging = -1
                selectingByDrag = false
                selectingWords = false
                magnifier?.dismiss()
                if (wasSelecting) {
                    if (buffer.hasSelection) startActions()
                    gestures.onTouchEvent(MotionEvent.obtain(event).also { it.action = MotionEvent.ACTION_CANCEL })
                    return true
                }
            }
        }
        gestures.onTouchEvent(event)
        return true
    }

    private fun dragHandle(event: MotionEvent) {
        val offset = offsetAt(event.x, event.y - dragOffsetY)
        when (dragging) {
            0 -> if (offset < buffer.selectionEnd) buffer.select(buffer.selectionEnd, offset)
            1 -> if (offset > buffer.selectionStart) buffer.select(buffer.selectionStart, offset)
            2 -> buffer.select(offset)
        }
        autoScrollNearEdges(event.y)
        showMagnifier(offset)
    }

    private fun extendWordSelection(event: MotionEvent) {
        val offset = offsetAt(event.x, event.y)
        val word = wordAt(offset)
        if (offset < wordAnchorStart) buffer.select(wordAnchorEnd, word.first)
        else buffer.select(wordAnchorStart, max(word.second, wordAnchorEnd))
        autoScrollNearEdges(event.y)
        showMagnifier(buffer.caret)
    }

    private fun autoScrollNearEdges(y: Float) {
        val edge = lineHeight * 1.5f
        if (y < edge) scrollByPixels(0f, -lineHeight / 2) else if (y > height - edge) scrollByPixels(0f, lineHeight / 2)
    }

    private fun handleMouse(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (event.isButtonPressed(MotionEvent.BUTTON_SECONDARY)) { startActions(); return true }
                requestFocus()
                val offset = offsetAt(event.x, event.y)
                if (event.metaState and KeyEvent.META_SHIFT_ON != 0) buffer.select(buffer.anchor, offset) else buffer.select(offset)
                mouseSelecting = true
                stopActions()
                handleMode = HandleMode.NONE
                return true
            }
            MotionEvent.ACTION_MOVE -> if (mouseSelecting) {
                buffer.select(buffer.anchor, offsetAt(event.x, event.y))
                autoScrollNearEdges(event.y)
                return true
            }
            MotionEvent.ACTION_UP -> if (mouseSelecting) { mouseSelecting = false; return true }
        }
        return false
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_SCROLL) {
            val v = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
            val h = event.getAxisValue(MotionEvent.AXIS_HSCROLL)
            if (event.metaState and KeyEvent.META_CTRL_ON != 0) { textSizeSp += v; return true }
            scrollByPixels(-h * lineHeight * 3, -v * lineHeight * 3)
            return true
        }
        return super.onGenericMotionEvent(event)
    }

    // MARK: Words

    private fun wordAt(offset: Int): Pair<Int, Int> {
        val line = buffer.lines.lineAt(offset)
        val layout = layouts.get(line)
        val i = (offset - layout.start).coerceIn(0, layout.length)
        fun isWord(c: Char) = c.isLetterOrDigit() || c == '_' || Character.isSurrogate(c)
        var a = i; var b = i
        if (a < layout.length && isWord(layout.chars[a]) || a > 0 && isWord(layout.chars[a - 1])) {
            while (a > 0 && isWord(layout.chars[a - 1])) a--
            while (b < layout.length && isWord(layout.chars[b])) b++
        } else if (a < layout.length) b = a + 1
        return (layout.start + a) to (layout.start + b)
    }

    private fun selectWordAt(offset: Int) {
        val (a, b) = wordAt(offset)
        buffer.finishComposing()
        buffer.select(a, b)
        showKeyboard()
        showHandles(HandleMode.SELECTION)
        startActions()
    }

    // MARK: Floating menu

    private var actionMode: ActionMode? = null

    private val actions = object : ActionMode.Callback2() {
        override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean { fillMenu(menu); return true }
        override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean { menu.clear(); fillMenu(menu); return true }
        override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
            when (item.itemId) {
                android.R.id.cut -> cut()
                android.R.id.copy -> copy()
                android.R.id.paste -> paste()
                android.R.id.selectAll -> { selectAll(); return true }
            }
            mode.finish()
            return true
        }
        override fun onDestroyActionMode(mode: ActionMode) { actionMode = null }
        override fun onGetContentRect(mode: ActionMode, view: View, outRect: Rect) {
            val a = pointOf(buffer.selectionStart)
            val b = pointOf(buffer.selectionEnd)
            val top = (a?.second ?: 0f)
            val bottom = (b?.second ?: top) + lineHeight
            val left = if (a != null && b != null && a.second == b.second) a.first else textLeft
            val right = if (a != null && b != null && a.second == b.second) b.first else width.toFloat()
            outRect.set(left.toInt(), top.toInt(), max(left + 1, right).toInt(), bottom.toInt())
        }
    }

    private fun fillMenu(menu: Menu) {
        if (buffer.hasSelection) {
            menu.add(Menu.NONE, android.R.id.cut, 0, android.R.string.cut)
            menu.add(Menu.NONE, android.R.id.copy, 1, android.R.string.copy)
        }
        if (clipboard.hasPrimaryClip()) menu.add(Menu.NONE, android.R.id.paste, 2, android.R.string.paste)
        menu.add(Menu.NONE, android.R.id.selectAll, 3, android.R.string.selectAll)
    }

    private fun startActions() {
        actionMode?.invalidate() ?: run { actionMode = startActionMode(actions, ActionMode.TYPE_FLOATING) }
    }

    private fun stopActions() { actionMode?.finish(); actionMode = null }

    // MARK: Editing commands

    private val clipboard get() = context.getSystemService(ClipboardManager::class.java)

    fun copy() {
        if (!buffer.hasSelection) return
        clipboard.setPrimaryClip(ClipData.newPlainText("Pith", buffer.text.substring(buffer.selectionStart, buffer.selectionEnd)))
    }

    fun cut() {
        if (!buffer.hasSelection) return
        copy()
        edit(buffer.selectionStart, buffer.selectionEnd, "")
    }

    fun paste() {
        val clip = clipboard.primaryClip ?: return
        if (clip.itemCount == 0) return
        val text = clip.getItemAt(0).coerceToText(context)?.toString() ?: return
        edit(buffer.selectionStart, buffer.selectionEnd, text)
    }

    fun selectAll() {
        buffer.finishComposing()
        buffer.select(0, buffer.text.length)
        showHandles(HandleMode.SELECTION)
        startActions()
    }

    fun undo() { buffer.undo(); afterOutsideChange() }
    fun redo() { buffer.redo(); afterOutsideChange() }

    /**
     * Applies a text command's change as one undo step, then selects what it
     * asks for. Android v1 has one selection, so the first one wins.
     */
    fun applyChange(change: com.codeuncode.pith.core.commands.TextChange) {
        val small = change.trimmed(buffer.text) ?: change
        val sel = change.selections.firstOrNull()
        val caret = sel?.end ?: (small.range.location + small.replacement.length)
        val anchor = sel?.location ?: caret
        buffer.finishComposing()
        buffer.replace(small.range.location, small.range.end, small.replacement, caretAfter = caret, anchorAfter = anchor)
        afterOutsideChange()
    }

    /** A change that didn't come from the keyboard, so the keyboard must start afresh. */
    fun edit(start: Int, end: Int, text: CharSequence, kind: EditorBuffer.Kind = EditorBuffer.Kind.OTHER) {
        buffer.replace(start, end, text, kind = kind)
        afterOutsideChange()
    }

    private fun afterOutsideChange() {
        buffer.finishComposing()
        notifySelection()
        handleMode = HandleMode.NONE
        stopActions()
        revealCaret()
    }

    /** After the whole text was replaced, as when a file opens: the keyboard starts afresh. */
    fun documentReplaced() {
        topLine = 0; topOffset = 0f; scrollXf = 0f
        stopActions()
        handleMode = HandleMode.NONE
        relayout()
        imm.restartInput(this)
    }

    // MARK: Keyboard

    private val imm get() = context.getSystemService(InputMethodManager::class.java)
    internal var connection: EditorInputConnection? = null
    internal var batchDepth = 0
    private var cursorUpdates = 0

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        isHapticFeedbackEnabled = true
        // The caret shows focus; Android's grey focus wash would cover the text.
        defaultFocusHighlightEnabled = false
        if (measureDraw) buffer.timing = { nanos -> android.util.Log.i("PithSpeed", "edit ms: %.2f".format(nanos / 1e6)) }
        applyTextSize()
        buffer.addListener(this)
    }

    fun showKeyboard() {
        if (!isFocused) requestFocus()
        imm.showSoftInput(this, 0)
    }

    override fun onCheckIsTextEditor() = true

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            (if (isCode) InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS else InputType.TYPE_TEXT_FLAG_AUTO_CORRECT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_EXTRACT_UI or
            EditorInfo.IME_FLAG_NO_ENTER_ACTION or EditorInfo.IME_ACTION_NONE
        outAttrs.initialSelStart = buffer.selectionStart
        outAttrs.initialSelEnd = buffer.selectionEnd
        outAttrs.initialCapsMode = 0
        // Keyboards read the text around the caret from here instead of asking again.
        val from = max(0, buffer.selectionStart - 1000)
        val to = min(buffer.text.length, buffer.selectionEnd + 1000)
        // The sub-text form, so the selection offsets above stay absolute; the compat
        // call also works on Android 10, where EditorInfo lacks the method.
        if (to - from <= 4000) androidx.core.view.inputmethod.EditorInfoCompat.setInitialSurroundingSubText(outAttrs, SubText(buffer.text, from, to), from)
        return EditorInputConnection(this).also { connection = it }
    }

    /** Tells the keyboard where the selection is now. */
    internal fun notifySelection() {
        if (batchDepth > 0) return
        imm.updateSelection(this, buffer.selectionStart, buffer.selectionEnd, buffer.composingStart, buffer.composingEnd)
        updateCursorAnchor()
    }

    internal fun setCursorUpdates(mode: Int) { cursorUpdates = mode; updateCursorAnchor() }

    /** Where the caret and the word being typed are, for keyboards that show candidates beside them. */
    private fun updateCursorAnchor() {
        if (cursorUpdates == 0 || !isFocused || width == 0) return
        val p = pointOf(buffer.caret) ?: return
        val location = IntArray(2).also { getLocationOnScreen(it) }
        val matrix = android.graphics.Matrix().apply { setTranslate(location[0].toFloat(), location[1].toFloat()) }
        val info = CursorAnchorInfo.Builder()
            .setMatrix(matrix)
            .setSelectionRange(buffer.selectionStart, buffer.selectionEnd)
            .setInsertionMarkerLocation(p.first, p.second, p.second + baseline, p.second + lineHeight, CursorAnchorInfo.FLAG_HAS_VISIBLE_REGION)
        if (buffer.composingStart >= 0) {
            info.setComposingText(buffer.composingStart, buffer.text.substring(buffer.composingStart, buffer.composingEnd))
        }
        imm.updateCursorAnchorInfo(this, info.build())
        if (cursorUpdates and InputConnection.CURSOR_UPDATE_MONITOR == 0) cursorUpdates = 0
    }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        if (gainFocus) restartBlink() else { removeCallbacks(blink); stopActions(); buffer.finishComposing() }
        invalidate()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        removeCallbacks(blink)
        magnifier?.dismiss()
    }

    // MARK: Buffer changes

    override fun textChanged(start: Int, oldEnd: Int, newEnd: Int, firstLine: Int, fromInput: Boolean) {
        val oldDigits = gutterWidth
        if (showLineNumbers) {
            val digits = max(2, buffer.lines.count.toString().length)
            val w = dp(12f) + gutterPaint.measureText("8".repeat(digits)) + dp(8f)
            if (w != oldDigits) { relayout(); return }
        }
        layouts.invalidateFrom(firstLine)
        if (topLine >= buffer.lines.count) clampScroll()
        restartBlink()
        invalidate()
        onStateChanged?.invoke()
    }

    override fun selectionChanged() {
        restartBlink()
        if (handleMode == HandleMode.SELECTION && !buffer.hasSelection) handleMode = HandleMode.NONE
        if (actionMode != null && dragging < 0 && !selectingByDrag) actionMode?.invalidateContentRect()
        notifySelection()
        invalidate()
        onStateChanged?.invoke()
    }

    // MARK: Hardware keys

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val shift = event.isShiftPressed
        val ctrl = event.isCtrlPressed || event.isMetaPressed
        val b = buffer
        handleMode = HandleMode.NONE
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> move(if (ctrl) wordLeft(b.caret) else if (!shift && b.hasSelection) b.selectionStart else previousCluster(b.caret), shift)
            KeyEvent.KEYCODE_DPAD_RIGHT -> move(if (ctrl) wordRight(b.caret) else if (!shift && b.hasSelection) b.selectionEnd else nextCluster(b.caret), shift)
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN ->
                if (event.isAltPressed && onShortcut?.invoke(keyCode, shift, true) == true) Unit
                else if (keyCode == KeyEvent.KEYCODE_DPAD_UP) { if (ctrl) scrollByPixels(0f, -lineHeight) else move(verticalMove(-1), shift) }
                else { if (ctrl) scrollByPixels(0f, lineHeight) else move(verticalMove(1), shift) }
            KeyEvent.KEYCODE_MOVE_HOME -> move(if (ctrl) 0 else smartHome(), shift)
            KeyEvent.KEYCODE_MOVE_END -> move(if (ctrl) b.text.length else b.lines.contentEnd(b.lines.lineAt(b.caret), b.text), shift)
            KeyEvent.KEYCODE_PAGE_UP -> move(verticalMove(-max(1, (height / lineHeight).toInt() - 1)), shift)
            KeyEvent.KEYCODE_PAGE_DOWN -> move(verticalMove(max(1, (height / lineHeight).toInt() - 1)), shift)
            KeyEvent.KEYCODE_DEL -> deleteBackward(if (ctrl) wordLeft(b.caret) else null)
            KeyEvent.KEYCODE_FORWARD_DEL -> deleteForward(if (ctrl) wordRight(b.caret) else null)
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> newline(!ctrl)
            KeyEvent.KEYCODE_TAB -> if (!ctrl) insertTab() else return super.onKeyDown(keyCode, event)
            KeyEvent.KEYCODE_ESCAPE -> { stopActions(); if (b.hasSelection) b.select(b.caret) }
            KeyEvent.KEYCODE_F3 -> if (onShortcut?.invoke(keyCode, shift, event.isAltPressed) != true) return super.onKeyDown(keyCode, event)
            else -> {
                if (ctrl) return onShortcut?.invoke(keyCode, shift, event.isAltPressed) == true ||
                    shortcut(keyCode, shift) || super.onKeyDown(keyCode, event)
                val unicode = event.getUnicodeChar(event.metaState)
                if (unicode != 0 && unicode and KeyCharacterMap_COMBINING == 0) {
                    typed(String(Character.toChars(unicode)))
                    return true
                }
                return super.onKeyDown(keyCode, event)
            }
        }
        return true
    }

    /** App-wide shortcuts (Ctrl+S, Ctrl+F and so on), asked before the editor's own. */
    var onShortcut: ((keyCode: Int, shift: Boolean, alt: Boolean) -> Boolean)? = null

    /** Told when pinching or Ctrl+/- changes the text size, so it can be remembered. */
    var onZoom: ((Float) -> Unit)? = null

    /** A key from the key row, as if typed on a hardware keyboard. */
    fun press(keyCode: Int) {
        onKeyDown(keyCode, KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
    }

    private fun shortcut(keyCode: Int, shift: Boolean): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_A -> selectAll()
            KeyEvent.KEYCODE_C -> copy()
            KeyEvent.KEYCODE_X -> cut()
            KeyEvent.KEYCODE_V -> paste()
            KeyEvent.KEYCODE_Z -> if (shift) redo() else undo()
            KeyEvent.KEYCODE_Y -> redo()
            KeyEvent.KEYCODE_EQUALS, KeyEvent.KEYCODE_PLUS -> textSizeSp += 1f
            KeyEvent.KEYCODE_MINUS -> textSizeSp -= 1f
            KeyEvent.KEYCODE_0 -> textSizeSp = 14f
            else -> return false
        }
        return true
    }

    private fun move(to: Int, extend: Boolean) {
        buffer.finishComposing()
        if (extend) buffer.select(buffer.anchor, to) else buffer.select(to)
        stopActions()
        revealCaret()
    }

    /** Keeps the caret's x across lines of different lengths, as the Mac does. */
    private var goalX = -1f
    private var goalCaret = -1

    private fun verticalMove(lines: Int): Int {
        val caret = buffer.caret
        val line = buffer.lines.lineAt(caret)
        val layout = layouts.get(line)
        val index = caret - layout.start
        val row = layout.rowOf(index)
        if (goalCaret != caret) goalX = layout.xAt(index)
        var l = line; var r = row
        var steps = abs(lines)
        while (steps > 0) {
            if (lines < 0) {
                if (r > 0) r-- else if (l > 0) { l--; r = layouts.get(l).rows - 1 } else return 0.also { goalCaret = 0 }
            } else {
                if (r < layouts.get(l).rows - 1) r++ else if (l < buffer.lines.count - 1) { l++; r = 0 } else return buffer.text.length.also { goalCaret = it }
            }
            steps--
        }
        val target = layouts.get(l)
        return (target.start + target.indexAt(r, goalX)).also { goalCaret = it }
    }

    /** Home goes to the first non-blank, then to the very start, as in Notepad2. */
    private fun smartHome(): Int {
        val line = buffer.lines.lineAt(buffer.caret)
        val start = buffer.lines.start(line)
        val end = buffer.lines.contentEnd(line, buffer.text)
        var i = start
        while (i < end && (buffer.text[i] == ' ' || buffer.text[i] == '\t')) i++
        return if (buffer.caret == i) start else i
    }

    private fun wordLeft(from: Int): Int {
        var i = from
        val t = buffer.text
        while (i > 0 && t[i - 1].isWhitespace() && t[i - 1] != '\n') i--
        if (i > 0 && (t[i - 1].isLetterOrDigit() || t[i - 1] == '_')) { while (i > 0 && (t[i - 1].isLetterOrDigit() || t[i - 1] == '_')) i-- }
        else if (i > 0) i = previousCluster(i)
        return i
    }

    private fun wordRight(from: Int): Int {
        var i = from
        val t = buffer.text
        val n = t.length
        if (i < n && (t[i].isLetterOrDigit() || t[i] == '_')) { while (i < n && (t[i].isLetterOrDigit() || t[i] == '_')) i++ }
        else if (i < n) i = nextCluster(i)
        while (i < n && t[i].isWhitespace() && t[i] != '\n' && t[i] != '\r') i++
        return i
    }

    /** The start of the character before [offset], treating emoji and accents as one, and CRLF as one. */
    internal fun previousCluster(offset: Int): Int {
        if (offset <= 0) return 0
        val t = buffer.text
        if (offset >= 2 && t[offset - 1] == '\n' && t[offset - 2] == '\r') return offset - 2
        val from = max(0, offset - 64)
        val it = BreakIterator.getCharacterInstance().apply { setText(SubText(t, from, min(t.length, offset + 64)).toString()) }
        val p = it.preceding(offset - from)
        return if (p == BreakIterator.DONE) offset - 1 else from + p
    }

    internal fun nextCluster(offset: Int): Int {
        val t = buffer.text
        if (offset >= t.length) return t.length
        if (offset + 1 < t.length && t[offset] == '\r' && t[offset + 1] == '\n') return offset + 2
        val from = max(0, offset - 64)
        val it = BreakIterator.getCharacterInstance().apply { setText(SubText(t, from, min(t.length, offset + 64)).toString()) }
        val p = it.following(offset - from)
        return if (p == BreakIterator.DONE) offset + 1 else from + p
    }

    internal fun deleteBackward(to: Int? = null) {
        val b = buffer
        if (b.hasSelection) return edit(b.selectionStart, b.selectionEnd, "", EditorBuffer.Kind.DELETING)
        if (b.caret == 0) return
        b.replace(to ?: previousCluster(b.caret), b.caret, "", kind = EditorBuffer.Kind.DELETING)
        afterKey()
    }

    internal fun deleteForward(to: Int? = null) {
        val b = buffer
        if (b.hasSelection) return edit(b.selectionStart, b.selectionEnd, "", EditorBuffer.Kind.DELETING)
        if (b.caret >= b.text.length) return
        b.replace(b.caret, to ?: nextCluster(b.caret), "", kind = EditorBuffer.Kind.DELETING)
        afterKey()
    }

    /** The line ending new lines use: the file's own, else LF. */
    var lineEnding = "\n"
    var tabWidth = 4
        set(value) { field = value; layouts.tabWidth = value; relayout() }
    var insertSpaces = true
    var autoIndent = true

    internal fun newline(indent: Boolean) {
        val b = buffer
        var insert = lineEnding
        if (indent && autoIndent) {
            val line = b.lines.lineAt(b.selectionStart)
            val start = b.lines.start(line)
            var i = start
            while (i < b.selectionStart && (b.text[i] == ' ' || b.text[i] == '\t')) i++
            insert += b.text.substring(start, i)
        }
        typed(insert)
    }

    internal fun insertTab() {
        if (insertSpaces) {
            val b = buffer
            val line = b.lines.lineAt(b.selectionStart)
            var column = 0
            for (i in b.lines.start(line) until b.selectionStart) column = if (b.text[i] == '\t') (column / tabWidth + 1) * tabWidth else column + 1
            typed(" ".repeat(tabWidth - column % tabWidth))
        } else typed("\t")
    }

    /** Text from a hardware key or the key row; the keyboard connection has its own path. */
    fun typed(text: String) {
        val b = buffer
        b.finishComposing()
        b.replace(b.selectionStart, b.selectionEnd, text, kind = EditorBuffer.Kind.TYPING)
        afterKey()
    }

    private fun afterKey() {
        notifySelection()
        stopActions()
        revealCaret()
    }

    // MARK: Find matches and matching brackets
    //
    // Drawn behind the text, line by line, only for the lines on screen.

    /** Find matches as start/end offset pairs, in order. Set by the find bar. */
    var highlights: IntArray = IntArray(0)
        set(value) { field = value; invalidate() }

    /** Highlights the bracket beside the caret and its partner. */
    var matchBraces = true
        set(value) { if (field != value) { field = value; invalidate() } }

    /** The brackets to mark, worked out once per caret position and text: offsets, or -1. */
    private var braceAt = -1
    private var braceMatch = -1
    private var braceBad = false
    private var braceCaret = -1
    private var braceTextGeneration = 0
    private var braceComputedGeneration = -1

    init {
        buffer.addListener(object : EditorBuffer.Listener {
            override fun textChanged(start: Int, oldEnd: Int, newEnd: Int, firstLine: Int, fromInput: Boolean) { braceTextGeneration++ }
        })
    }

    private fun updateBraces() {
        val caret = buffer.caret
        if (caret == braceCaret && braceComputedGeneration == braceTextGeneration) return
        braceCaret = caret; braceComputedGeneration = braceTextGeneration
        braceAt = -1; braceMatch = -1; braceBad = false
        val text = buffer.text
        val found = com.codeuncode.pith.core.commands.ConvertCommands.matchingBrace(text, caret, BRACE_LIMIT) ?: return
        braceAt = found.brace
        val match = found.match
        if (match != null) { braceMatch = match; return }
        // Unmatched, unless the search gave up before reaching the end of the text.
        val forward = text[found.brace].let { it == '(' || it == '[' || it == '{' }
        val room = if (forward) text.length - found.brace else found.brace + 1
        braceBad = room <= BRACE_LIMIT
        if (!braceBad) braceAt = -1
    }

    private fun drawMarks(canvas: Canvas, layout: LineLayout, top: Float, noSelection: Boolean) {
        val pairs = highlights
        if (pairs.isNotEmpty()) {
            fill.color = theme.findMatch
            val lineEnd = layout.start + layout.length
            // The first match that ends after this line starts.
            var lo = 0; var hi = pairs.size / 2
            while (lo < hi) { val mid = (lo + hi) ushr 1; if (pairs[2 * mid + 1] <= layout.start) lo = mid + 1 else hi = mid }
            var i = lo
            while (i < pairs.size / 2 && pairs[2 * i] < lineEnd) {
                if (!drawSpan(canvas, layout, top, pairs[2 * i], pairs[2 * i + 1])) break
                i++
            }
        }
        if (matchBraces && noSelection) {
            updateBraces()
            if (braceAt < 0) return
            fill.color = if (braceBad) theme.badBrace else theme.brace
            for (at in intArrayOf(braceAt, braceMatch)) {
                if (at >= layout.start && at < layout.start + layout.length) drawSpan(canvas, layout, top, at, at + 1)
            }
        }
    }

    /** Fills `[from, to)` within one line in [fill]'s colour. Returns false once past the right edge. */
    private fun drawSpan(canvas: Canvas, layout: LineLayout, top: Float, from: Int, to: Int): Boolean {
        val a = (from - layout.start).coerceIn(0, layout.length)
        val b = (to - layout.start).coerceIn(0, layout.length)
        if (b <= a) return true
        canvas.save()
        canvas.clipRect(gutterWidth, 0f, width.toFloat(), height.toFloat())
        var onScreen = true
        for (r in 0 until layout.rows) {
            val rs = layout.rowStarts[r]
            val re = layout.rowStarts[r + 1]
            val x = max(a, rs); val y = min(b, re)
            if (x >= y) continue
            val rowTop = top + r * lineHeight
            if (rowTop > height) break
            val left = textLeft - scrollXf + layout.xAt(x)
            if (left > width) { onScreen = layouts.wrapWidth > 0f; continue }
            val right = textLeft - scrollXf + layout.xEnd(y - 1)
            canvas.drawRect(left, rowTop, right, rowTop + lineHeight, fill)
        }
        canvas.restore()
        return onScreen
    }

    // MARK: Accessibility
    //
    // The work is in EditorAccessibility.kt; these are its hooks and the few
    // measurements it needs from here.

    internal val a11y = EditorAccessibility(this)

    override fun getAccessibilityClassName(): CharSequence = EditorAccessibility.CLASS_NAME

    override fun onInitializeAccessibilityNodeInfo(info: android.view.accessibility.AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        a11y.initNode(info)
    }

    override fun performAccessibilityAction(action: Int, arguments: android.os.Bundle?): Boolean =
        a11y.perform(action, arguments) || super.performAccessibilityAction(action, arguments)

    override fun onPopulateAccessibilityEvent(event: android.view.accessibility.AccessibilityEvent) {
        super.onPopulateAccessibilityEvent(event)
        a11y.populate(event)
    }

    override fun addExtraDataToAccessibilityNodeInfo(info: android.view.accessibility.AccessibilityNodeInfo, extraDataKey: String, arguments: android.os.Bundle?) {
        a11y.addExtraData(info, extraDataKey, arguments)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean = a11y.handleFocusKey(event) || super.dispatchKeyEvent(event)

    internal val a11yInputType get() = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
        (if (isCode) InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS else InputType.TYPE_TEXT_FLAG_AUTO_CORRECT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
    internal val a11yLineHeight get() = lineHeight
    internal val a11yGutterWidth get() = gutterWidth
    /** x of the text's left edge on screen, after horizontal scrolling. */
    internal val a11yTextLeft get() = textLeft - scrollXf
    internal fun a11yLineTop(line: Int) = lineTop(line)

    internal fun a11ySelect(anchor: Int, caret: Int) {
        buffer.finishComposing()
        buffer.select(anchor, caret)
        stopActions()
        handleMode = if (buffer.hasSelection && isFocused) HandleMode.SELECTION else HandleMode.NONE
        revealCaret()
    }

    internal fun a11yLongClick() = selectWordAt(buffer.caret)

    internal fun a11yCanScroll(forward: Boolean): Boolean {
        if (!forward) return topLine > 0 || topOffset > 0f
        val (line, offset) = maxTopLine()
        return topLine < line || (topLine == line && topOffset < offset)
    }

    /** Scrolls a screenful, keeping a line of context. */
    internal fun a11yScroll(forward: Boolean): Boolean {
        val line = topLine
        val offset = topOffset
        scrollByPixels(0f, (if (forward) 1 else -1) * max(lineHeight, height - 2 * lineHeight))
        val moved = line != topLine || offset != topOffset
        if (moved) sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_VIEW_SCROLLED)
        return moved
    }

    private companion object {
        /** How far to look for a partner bracket, so huge files stay quick. */
        const val BRACE_LIMIT = 200_000
        const val KeyCharacterMap_COMBINING = 0x80000000.toInt()
    }
}

/** A window onto part of the text, so keyboards get a small String, not the whole file. */
internal class SubText(private val text: CharSequence, private val from: Int, private val to: Int) : CharSequence {
    override val length get() = to - from
    override fun get(index: Int) = text[from + index]
    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = SubText(text, from + startIndex, from + endIndex)
    override fun toString(): String = if (text is com.codeuncode.pith.core.GapBuffer) text.substring(from, to) else text.subSequence(from, to).toString()
}
