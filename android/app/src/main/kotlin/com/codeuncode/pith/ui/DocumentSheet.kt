package com.codeuncode.pith.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.codeuncode.pith.PithViewModel
import com.codeuncode.pith.core.LineEnding
import com.codeuncode.pith.core.Syntax
import com.codeuncode.pith.core.TextEncoding
import com.codeuncode.pith.core.TextRange
import com.codeuncode.pith.core.commands.TextChange
import java.text.NumberFormat

/**
 * What Pith knows about the open file, and the three things you can change
 * about it: the language it's coloured as, the encoding it's saved in, and
 * its line endings. Opened by tapping the line under the file name.
 */
@Composable
fun DocumentSheet(vm: PithViewModel, onDismiss: () -> Unit) {
    val doc = vm.document
    var page by rememberSaveable { mutableStateOf(Page.MAIN) }
    @Suppress("UNUSED_VARIABLE") val rev = doc.revision // recompose on edits, for the counts
    val title = when (page) { Page.MAIN -> doc.name; Page.LANGUAGE -> "Language"; Page.ENCODING -> "Encoding" }
    PithSheet(title, onDismiss) {
        when (page) {
            Page.MAIN -> Column(Modifier.verticalScroll(rememberScrollState())) {
                Main(vm, onLanguage = { page = Page.LANGUAGE }, onEncoding = { page = Page.ENCODING })
            }
            Page.LANGUAGE -> Picker(
                items = Syntax.entries.sortedWith(compareBy({ it != Syntax.PLAIN }, { it.label.lowercase() })),
                selected = doc.syntax, label = { it.label }, group = { null }, onBack = { page = Page.MAIN },
                searchLabel = "Search languages",
            ) { doc.changeSyntax(it); vm.editor?.invalidate(); page = Page.MAIN }
            Page.ENCODING -> Picker(
                items = TextEncoding.allCases, selected = doc.encoding, label = { it.label }, group = { it.group },
                onBack = { page = Page.MAIN }, searchLabel = "Search encodings",
            ) { chooseEncoding(vm, it); page = Page.MAIN }
        }
    }
}

private enum class Page { MAIN, LANGUAGE, ENCODING }

@Composable
private fun Main(vm: PithViewModel, onLanguage: () -> Unit, onEncoding: () -> Unit) {
    val c = LocalPith.current
    val doc = vm.document
    val n = NumberFormat.getIntegerInstance()
    val lines = doc.buffer.lines.count
    val chars = doc.buffer.text.length
    Text(
        "${n.format(lines)} ${if (lines == 1) "line" else "lines"} · ${n.format(chars)} ${if (chars == 1) "character" else "characters"}" +
            if (doc.isReadOnly) " · Read-only" else "",
        style = MaterialTheme.typography.bodyMedium, color = c.muted,
        modifier = Modifier.padding(horizontal = 24.dp),
    )
    Spacer(Modifier.height(12.dp))
    Hairline()
    SettingRow("Language", detail = doc.syntax.label, onClick = onLanguage) { Chevron() }
    Hairline()
    SettingRow("Encoding", detail = doc.encoding.label, onClick = onEncoding) { Chevron() }
    Hairline()
    SectionLabel("Line endings")
    Segmented(
        options = LineEnding.entries, selected = doc.lineEnding,
        label = { it.label },
        modifier = Modifier.fillMaxWidth(),
    ) { changeLineEnding(vm, it) }
    Text(
        "LF is used on Android, Mac and Linux, CRLF on Windows, CR on classic Mac OS. Changing it rewrites every line ending; Undo puts them back.",
        style = MaterialTheme.typography.bodySmall, color = c.muted,
        modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 8.dp),
    )
}

@Composable
private fun Chevron() = Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = LocalPith.current.muted)

/** A searchable list of choices, grouped under small headings when [group] gives one. */
@Composable
private fun <T> Picker(
    items: List<T>, selected: T, label: (T) -> String, group: (T) -> String?, onBack: () -> Unit,
    searchLabel: String, onPick: (T) -> Unit,
) {
    val c = LocalPith.current
    var query by rememberSaveable { mutableStateOf("") }
    Row(Modifier.padding(start = 12.dp, end = 24.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = c.ink) }
        OutlinedTextField(
            value = query, onValueChange = { query = it }, singleLine = true,
            placeholder = { Text(searchLabel, color = c.muted) },
            modifier = Modifier.weight(1f).heightIn(min = 52.dp),
            shape = RoundedCornerShape(12.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            colors = OutlinedTextFieldDefaults.colors(
                unfocusedContainerColor = c.raised, focusedContainerColor = c.raised,
                unfocusedBorderColor = c.raised, focusedBorderColor = c.accent,
            ),
        )
    }
    val shown = remember(query, items) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) items else items.filter { label(it).lowercase().contains(q) || (group(it)?.lowercase()?.contains(q) == true) }
    }
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 560.dp).padding(top = 8.dp)) {
        var last: String? = null
        for (item in shown) {
            val g = group(item)
            if (g != null && g != last) {
                last = g
                item(key = "group:$g") {
                    Text(g.uppercase(), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
                        color = c.muted, modifier = Modifier.padding(start = 24.dp, top = 16.dp, bottom = 4.dp).semantics { heading() })
                }
            }
            item(key = "item:${label(item)}") {
                ChoiceRow(label(item), selected = item == selected) { onPick(item) }
            }
        }
        if (shown.isEmpty()) item {
            Text("Nothing matches “$query”.", color = c.muted, modifier = Modifier.padding(24.dp))
        }
    }
}

/** The encoding is what Save writes; the text on screen doesn't change. */
private fun chooseEncoding(vm: PithViewModel, encoding: TextEncoding) {
    val doc = vm.document
    if (encoding == doc.encoding) return
    if (encoding.encode(doc.buffer.text) == null) {
        vm.say("Some characters in this file can't be saved as ${encoding.label}.")
        return
    }
    doc.encoding = encoding
    doc.isDirty = true
    doc.revision++
    vm.say("Will save as ${encoding.label}")
}

private fun changeLineEnding(vm: PithViewModel, ending: LineEnding) {
    val doc = vm.document
    if (ending == doc.lineEnding) return
    val text = doc.buffer.text
    val converted = ending.normalize(text)
    doc.lineEnding = ending
    val editor = vm.editor
    if (converted != text.toString() && editor != null) {
        // Keep the caret on the same line and column.
        val line = doc.buffer.lines.lineAt(doc.buffer.caret)
        val column = doc.buffer.caret - doc.buffer.lines.start(line)
        var start = 0
        repeat(line) { start = converted.indexOf(ending.string, start) + ending.string.length }
        val caret = (start + column).coerceAtMost(converted.length)
        editor.applyChange(TextChange(TextRange(0, text.length), converted, TextRange(caret, 0)))
    }
    doc.isDirty = true
    doc.revision++
}
