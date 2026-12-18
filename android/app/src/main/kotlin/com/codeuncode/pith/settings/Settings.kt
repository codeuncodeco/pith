package com.codeuncode.pith.settings

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Pith's settings, saved as they change. Each one is Compose state, so
 * screens and the editor update the moment a switch is flipped.
 */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    enum class Appearance { SYSTEM, LIGHT, DARK }

    private var appearanceName by pref("appearance", Appearance.SYSTEM.name)
    var appearance: Appearance
        get() = runCatching { Appearance.valueOf(appearanceName) }.getOrDefault(Appearance.SYSTEM)
        set(value) { appearanceName = value.name }
    var wordWrap by pref("wordWrap", false)
    var lineNumbers by pref("lineNumbers", true)
    var textSize by pref("textSize", 14f)
    var tabWidth by pref("tabWidth", 4)
    var insertSpaces by pref("insertSpaces", true)
    var autoIndent by pref("autoIndent", true)
    /** Edits reach the file without pressing Save, as on the Mac. */
    var autosave by pref("autosave", true)
    /** The row of symbols and arrows above the on-screen keyboard. */
    var keyRow by pref("keyRow", true)
    /** Keyboard suggestions in code; plain text and Markdown always have them. */
    var suggestionsInCode by pref("suggestionsInCode", false)
    var highlightCurrentLine by pref("highlightCurrentLine", true)
    var matchBraces by pref("matchBraces", true)

    // MARK: Plumbing

    inner class Pref<T>(private val key: String, default: T) {
        private val state = mutableStateOf(read(key, default))
        operator fun getValue(owner: Any?, property: Any?): T = state.value
        operator fun setValue(owner: Any?, property: Any?, value: T) {
            if (state.value == value) return
            state.value = value
            write(key, value)
        }
    }

    private fun <T> pref(key: String, default: T) = Pref(key, default)

    @Suppress("UNCHECKED_CAST")
    private fun <T> read(key: String, default: T): T = when (default) {
        is Boolean -> prefs.getBoolean(key, default) as T
        is Int -> prefs.getInt(key, default) as T
        is Float -> prefs.getFloat(key, default) as T
        is String -> (prefs.getString(key, default) ?: default) as T
        else -> default
    }

    private fun <T> write(key: String, value: T) {
        prefs.edit().apply {
            when (value) {
                is Boolean -> putBoolean(key, value)
                is Int -> putInt(key, value)
                is Float -> putFloat(key, value)
                is String -> putString(key, value)
            }
        }.apply()
    }
}
