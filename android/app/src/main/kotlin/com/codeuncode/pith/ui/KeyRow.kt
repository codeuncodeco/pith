package com.codeuncode.pith.ui

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codeuncode.pith.PithViewModel

/**
 * What phone keyboards hide, one tap away above them: Tab, arrows, and the
 * symbols code is full of.
 */
@Composable
fun KeyRow(vm: PithViewModel) {
    val c = LocalPith.current
    Column(Modifier.background(c.raised)) {
        HorizontalDivider(color = c.hairline, thickness = 1.dp)
        Row(
            Modifier.fillMaxWidth().height(48.dp).horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Key("⇥", "Tab", wide = true) { vm.editor?.insertTab() }
            Key("←", "Left") { vm.editor?.press(KeyEvent.KEYCODE_DPAD_LEFT) }
            Key("↓", "Down") { vm.editor?.press(KeyEvent.KEYCODE_DPAD_DOWN) }
            Key("↑", "Up") { vm.editor?.press(KeyEvent.KEYCODE_DPAD_UP) }
            Key("→", "Right") { vm.editor?.press(KeyEvent.KEYCODE_DPAD_RIGHT) }
            for ((symbol, name) in SYMBOLS) Key(symbol, name) { vm.editor?.typed(symbol) }
        }
    }
}

private val SYMBOLS = listOf(
    "{" to "Open brace", "}" to "Close brace", "(" to "Open parenthesis", ")" to "Close parenthesis",
    "[" to "Open bracket", "]" to "Close bracket", "<" to "Less than", ">" to "Greater than",
    "\"" to "Double quote", "'" to "Single quote", "`" to "Backtick", "/" to "Slash", "\\" to "Backslash",
    "|" to "Vertical bar", ";" to "Semicolon", ":" to "Colon", "=" to "Equals", "+" to "Plus", "-" to "Minus",
    "_" to "Underscore", "*" to "Asterisk", "&" to "Ampersand", "#" to "Hash", "$" to "Dollar", "%" to "Percent",
    "!" to "Exclamation mark", "?" to "Question mark", "~" to "Tilde", "^" to "Caret", "@" to "At sign",
)

@Composable
private fun Key(label: String, spoken: String, wide: Boolean = false, onClick: () -> Unit) {
    val c = LocalPith.current
    Box(
        Modifier.widthIn(min = if (wide) 56.dp else 40.dp).height(40.dp).clip(RoundedCornerShape(9.dp)).background(c.paper)
            .clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = spoken },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, fontFamily = Mono, fontSize = 17.sp, color = c.ink, modifier = Modifier.padding(horizontal = 6.dp))
    }
}
