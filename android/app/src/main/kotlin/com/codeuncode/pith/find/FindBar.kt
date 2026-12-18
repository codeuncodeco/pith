package com.codeuncode.pith.find

import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codeuncode.pith.PithViewModel
import com.codeuncode.pith.R
import com.codeuncode.pith.ui.LocalPith
import com.codeuncode.pith.ui.Mono

/**
 * Find and replace, under the top bar: the search, its options and count,
 * moving between matches, and an optional replace row.
 */
@Composable
fun FindBar(vm: PithViewModel) {
    val c = LocalPith.current
    val f = vm.finder
    val wide = LocalConfiguration.current.screenWidthDp >= 600
    val largeText = LocalDensity.current.fontScale > 1.3f
    val searchFocus = remember { FocusRequester() }
    val owner = remember { Any() }

    DisposableEffect(f) {
        f.shown()
        onDispose {
            f.fieldFocusChanged(owner, false)
            f.hidden()
            vm.editor?.requestFocus()
        }
    }
    LaunchedEffect(Unit) { runCatching { searchFocus.requestFocus() } }

    val close = { vm.findVisible = false }
    val keys = Modifier.onFocusChanged { f.fieldFocusChanged(owner, it.isFocused) }.onPreviewKeyEvent { e ->
        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        when (e.key) {
            Key.Escape -> { close(); true }
            Key.F3 -> { f.find(backwards = e.isShiftPressed); true }
            Key.Enter, Key.NumPadEnter -> if (e.isShiftPressed) { f.find(backwards = true); true } else false
            else -> false
        }
    }
    val noAutocorrect = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false)

    Column(Modifier.background(c.paper).semantics { paneTitle = "Find" }) {
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = if (wide) 6.dp else 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PithField(
                value = f.text,
                onValueChange = f::changeText,
                placeholder = "Find",
                modifier = Modifier.weight(1f),
                fieldModifier = Modifier.focusRequester(searchFocus).then(keys),
                error = f.problem && f.text.isNotEmpty() && f.status == "Invalid pattern",
                keyboardOptions = noAutocorrect.copy(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { f.find(backwards = false) }),
            )
            if (wide) {
                Spacer(Modifier.width(8.dp))
                Options(f)
                Count(f, Modifier.padding(horizontal = 8.dp).width(120.dp))
            } else Spacer(Modifier.width(4.dp))
            RoundButton(rememberVectorPainter(Icons.Filled.KeyboardArrowUp), "Previous match", enabled = f.text.isNotEmpty()) { f.find(backwards = true) }
            RoundButton(rememberVectorPainter(Icons.Filled.KeyboardArrowDown), "Next match", enabled = f.text.isNotEmpty()) { f.find(backwards = false) }
            if (wide) ReplaceToggle(vm, labelled = false)
            RoundButton(rememberVectorPainter(Icons.Filled.Close), "Close find") { close() }
        }
        if (!wide) {
            Row(
                Modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Options(f)
                if (largeText) Spacer(Modifier.weight(1f)) else Count(f, Modifier.weight(1f).padding(horizontal = 8.dp))
                ReplaceToggle(vm, labelled = true)
            }
            // With large text there's no room beside the options, so the count gets a line of its own.
            if (largeText) Count(f, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp))
        }
        if (vm.replaceVisible) {
            Row(
                Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PithField(
                    value = f.replacement,
                    onValueChange = { f.replacement = it },
                    placeholder = "Replace with",
                    modifier = Modifier.weight(1f),
                    fieldModifier = Modifier.then(keys),
                    keyboardOptions = noAutocorrect.copy(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { f.replace() }),
                )
                PillButton("Replace", enabled = f.text.isNotEmpty()) { f.replace() }
                PillButton("All", spoken = "Replace all", primary = true, enabled = f.text.isNotEmpty()) { f.replaceAll() }
            }
        } else if (!wide) Spacer(Modifier.padding(bottom = 4.dp))
        HorizontalDivider(color = c.hairline, thickness = 1.dp)
    }
}

@Composable
private fun Options(f: Finder) {
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
        OptionChip("Aa", "Match case", f.caseSensitive) { f.toggleCase() }
        OptionChip("ab", "Whole words", f.wholeWord, underline = true) { f.toggleWholeWord() }
        OptionChip(".*", "Regular expression", f.regex) { f.toggleRegex() }
    }
}

@Composable
private fun Count(f: Finder, modifier: Modifier) {
    val c = LocalPith.current
    // One line that shrinks to fit, so "89,843 of 89,843" never wraps.
    BasicText(
        f.status,
        style = TextStyle(color = if (f.problem) c.danger else c.muted, fontFamily = Mono, fontSize = 13.sp, textAlign = TextAlign.End),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = 13.sp),
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
private fun ReplaceToggle(vm: PithViewModel, labelled: Boolean) {
    val icon = painterResource(R.drawable.ic_find_replace)
    if (labelled) {
        TogglePill(icon, "Replace", on = vm.replaceVisible) { vm.replaceVisible = !vm.replaceVisible }
    } else {
        RoundButton(icon, "Replace", selected = vm.replaceVisible) { vm.replaceVisible = !vm.replaceVisible }
    }
}
