package com.codeuncode.pith.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.codeuncode.pith.PithViewModel
import com.codeuncode.pith.core.TokenKind
import com.codeuncode.pith.settings.Settings
import kotlin.math.roundToInt

/** Every setting on one scrolling page, grouped as on the Mac. */
@Composable
fun SettingsScreen(vm: PithViewModel, onDismiss: () -> Unit) {
    val s = vm.settings
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        // The dialog's own window: re-provide the theme so it follows the appearance setting live.
        PithTheme(s) {
            val c = LocalPith.current
            // The dialog has its own window, so its status and navigation bar icons need setting too.
            val view = LocalView.current
            SideEffect {
                (view.parent as? DialogWindowProvider)?.window?.let { w ->
                    WindowCompat.getInsetsController(w, view).apply {
                        isAppearanceLightStatusBars = !c.dark
                        isAppearanceLightNavigationBars = !c.dark
                    }
                }
            }
            Column(Modifier.fillMaxSize().background(c.paper).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
                Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDismiss) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = c.ink) }
                    Text("Settings", style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp),
                        color = c.ink, modifier = Modifier.semantics { heading() })
                }
                HorizontalDivider(thickness = 1.dp, color = c.hairline)
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                    Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState())) {
                        Content(s)
                        Spacer(Modifier.height(24.dp))
                        Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
                    }
                }
            }
        }
    }
}

@Composable
private fun Content(s: Settings) {
    val c = LocalPith.current

    SectionLabel("Appearance")
    Segmented(
        options = Settings.Appearance.entries, selected = s.appearance,
        label = { when (it) { Settings.Appearance.SYSTEM -> "System"; Settings.Appearance.LIGHT -> "Light"; Settings.Appearance.DARK -> "Dark" } },
        modifier = Modifier.fillMaxWidth(),
    ) { s.appearance = it }

    SectionLabel("Text size")
    Preview(s)
    Row(Modifier.padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("A", fontSize = 13.sp, color = c.muted)
        Slider(
            value = s.textSize, onValueChange = { s.textSize = (it * 2).roundToInt() / 2f },
            valueRange = 9f..28f, steps = 37,
            modifier = Modifier.weight(1f).padding(horizontal = 12.dp).semantics {
                contentDescription = "Text size"; stateDescription = "${fmt(s.textSize)} points"
            },
            colors = SliderDefaults.colors(thumbColor = c.accent, activeTrackColor = c.accent, inactiveTrackColor = c.raised,
                activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent),
        )
        Text("A", fontSize = 22.sp, color = c.muted)
    }
    Text("Pinch the text to zoom, too. ${fmt(s.textSize)} pt.", style = MaterialTheme.typography.bodySmall, color = c.muted,
        modifier = Modifier.padding(horizontal = 24.dp))

    SectionLabel("Editor")
    SwitchRow("Line numbers", s.lineNumbers) { s.lineNumbers = it }
    Hairline()
    SwitchRow("Wrap long lines", s.wordWrap) { s.wordWrap = it }
    Hairline()
    SwitchRow("Highlight the current line", s.highlightCurrentLine) { s.highlightCurrentLine = it }
    Hairline()
    SwitchRow("Match brackets", s.matchBraces, detail = "Highlights the bracket that pairs with the one at the cursor") { s.matchBraces = it }

    SectionLabel("Typing")
    Text("Tab width", style = MaterialTheme.typography.bodyLarge, color = c.ink,
        modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 4.dp, bottom = 10.dp))
    Segmented(options = listOf(2, 4, 8), selected = s.tabWidth, label = { "$it spaces" }, modifier = Modifier.fillMaxWidth()) { s.tabWidth = it }
    Spacer(Modifier.height(8.dp))
    SwitchRow("Insert spaces for Tab", s.insertSpaces, detail = if (s.insertSpaces) "Tab types ${s.tabWidth} spaces" else "Tab types a tab character") { s.insertSpaces = it }
    Hairline()
    SwitchRow("Auto-indent", s.autoIndent, detail = "New lines start with the indent of the line above") { s.autoIndent = it }
    Hairline()
    SwitchRow("Keyboard suggestions in code", s.suggestionsInCode,
        detail = "Autocorrect and suggestions are always on in plain text and Markdown") { s.suggestionsInCode = it }
    Hairline()
    SwitchRow("Extra keys above the keyboard", s.keyRow, detail = "Tab, arrows, brackets and symbols") { s.keyRow = it }

    SectionLabel("Files")
    SwitchRow("Autosave", s.autosave,
        detail = if (s.autosave) "Edits are written to the file as you work" else "Edits are written only when you tap Save") { s.autosave = it }
}

private fun fmt(size: Float) = if (size % 1f == 0f) size.toInt().toString() else size.toString()

/** A few lines of code in the editor's own font and colours, at the chosen size. */
@Composable
private fun Preview(s: Settings) {
    val c = LocalPith.current
    val e = c.editor
    fun col(k: TokenKind) = Color(e.tokens[k.ordinal])
    val code = buildAnnotatedString {
        withStyle(SpanStyle(color = col(TokenKind.COMMENT))) { append("// pith: small, fast, yours\n") }
        withStyle(SpanStyle(color = col(TokenKind.KEYWORD))) { append("fun ") }
        append("greet(name: ")
        withStyle(SpanStyle(color = col(TokenKind.TYPE))) { append("String") }
        append(") =\n    ")
        withStyle(SpanStyle(color = col(TokenKind.STRING))) { append("\"Hello, \$name!\"") }
    }
    Box(
        Modifier.padding(horizontal = 24.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(Color(e.background)).border(1.dp, c.hairline, RoundedCornerShape(12.dp))
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .semantics(mergeDescendants = true) { contentDescription = "Preview of code at the chosen text size" },
    ) {
        Text(code, fontFamily = Mono, fontSize = s.textSize.sp, lineHeight = (s.textSize * 1.45f).sp, color = Color(e.text), softWrap = false)
    }
    Spacer(Modifier.height(8.dp))
}
