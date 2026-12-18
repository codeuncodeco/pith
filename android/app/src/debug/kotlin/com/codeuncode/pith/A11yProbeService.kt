package com.codeuncode.pith

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.RectF
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * A stand-in for TalkBack on emulators that lack it: logs what Pith sends and
 * performs actions on the editor through the real accessibility system.
 *
 * Enable: `adb shell settings put secure enabled_accessibility_services com.codeuncode.pith/.A11yProbeService`
 * Command: `adb shell am broadcast -a com.codeuncode.pith.PROBE --es do "move next word"`, then `adb logcat -s PithProbe`.
 * Commands: dump; move next|prev char|word|line|paragraph [extend]; sel A B; settext TEXT;
 * act click|copy|cut|paste|enter|scrollf|scrollb; bounds FROM COUNT.
 * Disable: `adb shell settings delete secure enabled_accessibility_services`.
 */
@SuppressLint("InlinedApi", "SwitchIntDef") // debug only, run on recent emulators
class A11yProbeService : AccessibilityService() {
    private val thread = HandlerThread("probe").also { it.start() }
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val command = intent.getStringExtra("do") ?: return
            runCatching { run(command) }.onFailure { Log.e(TAG, "command failed: $command", it) }
        }
    }

    override fun onServiceConnected() {
        registerReceiver(receiver, IntentFilter(ACTION), null, Handler(thread.looper), RECEIVER_EXPORTED)
        Log.i(TAG, "connected")
    }

    override fun onDestroy() { runCatching { unregisterReceiver(receiver) }; thread.quitSafely(); super.onDestroy() }
    override fun onInterrupt() {}

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        if (e.eventType == AccessibilityEvent.TYPE_VIEW_FOCUSED && e.className != "android.widget.EditText") {
            val n = e.source
            Log.i(TAG, "event focused ${e.className} \"${n?.contentDescription ?: n?.text ?: (0 until (n?.childCount ?: 0)).firstNotNullOfOrNull { n?.getChild(it)?.contentDescription } ?: ""}\""); return
        }
        if (e.className != "android.widget.EditText") return
        val text = e.text.firstOrNull()?.toString() ?: ""
        when (e.eventType) {
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> Log.i(TAG, "event text changed: from ${e.fromIndex}, removed ${e.removedCount} " +
                "\"${e.beforeText?.toString()?.safe(e.fromIndex, e.fromIndex + e.removedCount)}\", added ${e.addedCount} " +
                "\"${text.safe(e.fromIndex, e.fromIndex + e.addedCount)}\", length ${text.length}")
            AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED -> Log.i(TAG, "event selection: ${e.fromIndex}..${e.toIndex} of ${e.itemCount}")
            AccessibilityEvent.TYPE_VIEW_TEXT_TRAVERSED_AT_MOVEMENT_GRANULARITY -> Log.i(TAG, "event traversed g=${e.movementGranularity}: " +
                "\"${text.safe(e.fromIndex, e.toIndex).replace("\n", "\\n")}\"")
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> if (e.contentChangeTypes and AccessibilityEvent.CONTENT_CHANGE_TYPE_TEXT != 0) Log.i(TAG, "event content changed (text)")
            AccessibilityEvent.TYPE_VIEW_FOCUSED -> Log.i(TAG, "event focused, text length ${text.length}")
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> Log.i(TAG, "event scrolled")
            AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED -> Log.i(TAG, "event accessibility focused")
        }
    }

    private fun String.safe(a: Int, b: Int) = if (a in 0..length && b in a..length) substring(a, b) else "<$a..$b out of $length>"

    private fun editor(): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: windows.firstNotNullOfOrNull { it.root } ?: return null
        root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.className == "android.widget.EditText" }?.let { return it }
        fun find(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (n.className == "android.widget.EditText") return n
            for (i in 0 until n.childCount) n.getChild(i)?.let { c -> find(c)?.let { return it } }
            return null
        }
        return find(root)
    }

    private fun run(command: String) {
        val words = command.trim().split(" ")
        if (words[0] == "tree") {
            // What TalkBack's swipe navigation walks: the tree from the root, not the focused view.
            fun walk(n: AccessibilityNodeInfo, depth: Int) {
                val r = android.graphics.Rect().also { n.getBoundsInScreen(it) }
                Log.i(TAG, "tree " + "  ".repeat(depth) + "${n.className} \"${n.text?.take(20) ?: n.contentDescription ?: ""}\" $r visible=${n.isVisibleToUser}")
                for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it, depth + 1) }
            }
            (rootInActiveWindow ?: return).let { walk(it, 0) }
            return
        }
        val node = editor() ?: run { Log.w(TAG, "no editor on screen"); return }
        when (words[0]) {
            "dump" -> dump(node)
            "move" -> {
                val g = when (words[2]) { "char" -> 1; "word" -> 2; "line" -> 4; "paragraph" -> 8; else -> 16 }
                val args = Bundle().apply {
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_MOVEMENT_GRANULARITY_INT, g)
                    putBoolean(AccessibilityNodeInfo.ACTION_ARGUMENT_EXTEND_SELECTION_BOOLEAN, words.getOrNull(3) == "extend")
                }
                val action = if (words[1] == "next") AccessibilityNodeInfo.ACTION_NEXT_AT_MOVEMENT_GRANULARITY else AccessibilityNodeInfo.ACTION_PREVIOUS_AT_MOVEMENT_GRANULARITY
                Log.i(TAG, "move ${words[1]} ${words[2]}: ${node.performAction(action, args)}")
            }
            "sel" -> Log.i(TAG, "set selection: " + node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, words[1].toInt())
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, words[2].toInt())
            }))
            "settext" -> {
                val text = command.trim().removePrefix("settext").trimStart().replace("\\n", "\n")
                Log.i(TAG, "set text: " + node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
                }))
            }
            "act" -> {
                val id = when (words[1]) {
                    "click" -> AccessibilityNodeInfo.ACTION_CLICK
                    "copy" -> AccessibilityNodeInfo.ACTION_COPY
                    "cut" -> AccessibilityNodeInfo.ACTION_CUT
                    "paste" -> AccessibilityNodeInfo.ACTION_PASTE
                    "enter" -> android.R.id.accessibilityActionImeEnter
                    "scrollf" -> AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                    "scrollb" -> AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                    else -> { Log.w(TAG, "unknown action ${words[1]}"); return }
                }
                Log.i(TAG, "${words[1]}: ${node.performAction(id)}")
            }
            "bounds" -> {
                val key = AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_KEY
                val ok = node.refreshWithExtraData(key, Bundle().apply {
                    putInt(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_ARG_START_INDEX, words[1].toInt())
                    putInt(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_ARG_LENGTH, words[2].toInt())
                })
                @Suppress("DEPRECATION")
                val rects = node.extras.getParcelableArray(key)?.map { (it as RectF?)?.toShortString() ?: "null" }
                Log.i(TAG, "bounds ($ok): $rects")
            }
        }
    }

    private fun dump(n: AccessibilityNodeInfo) {
        n.refresh()
        val text = n.text?.toString() ?: ""
        val s = n.textSelectionStart
        val e = n.textSelectionEnd
        Log.i(TAG, "node ${n.className} editable=${n.isEditable} multiLine=${n.isMultiLine} focused=${n.isFocused} " +
            "showingHint=${n.isShowingHintText} hint=${n.hintText} inputType=0x${Integer.toHexString(n.inputType)} " +
            "granularities=${n.movementGranularities} scrollable=${n.isScrollable} length=${text.length} selection=$s..$e")
        Log.i(TAG, "node text near selection: \"${text.safe(maxOf(0, minOf(s, e) - 20), minOf(text.length, maxOf(s, e) + 20)).replace("\n", "\\n")}\"")
        Log.i(TAG, "node actions: " + n.actionList.joinToString { it.label?.toString() ?: actionName(it.id) })
        Log.i(TAG, "node extra data: ${n.availableExtraData}")
    }

    private fun actionName(id: Int) = AccessibilityNodeInfo.AccessibilityAction::class.java.fields
        .mapNotNull { f -> (f.get(null) as? AccessibilityNodeInfo.AccessibilityAction)?.takeIf { it.id == id }?.let { f.name.removePrefix("ACTION_") } }
        .firstOrNull() ?: id.toString()

    private companion object {
        const val TAG = "PithProbe"
        const val ACTION = "com.codeuncode.pith.PROBE"
    }
}
