package com.codeuncode.pith.find

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codeuncode.pith.ui.LocalPith
import com.codeuncode.pith.ui.Mono

/**
 * A text field in Pith's style: a raised, rounded well on the paper, with an
 * accent edge while focused. Text is monospaced, as in the editor.
 */
@Composable
internal fun PithField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    fieldModifier: Modifier = Modifier,
    error: Boolean = false,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    trailing: (@Composable () -> Unit)? = null,
) {
    val c = LocalPith.current
    var focused by remember { mutableStateOf(false) }
    val edge = when {
        error -> c.danger
        focused -> c.accent
        else -> c.hairline
    }
    // The whole well is the field, so a tap anywhere in it focuses it.
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = TextStyle(fontFamily = Mono, fontSize = 15.sp, color = c.ink),
        cursorBrush = SolidColor(c.accent),
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        modifier = modifier.then(fieldModifier).onFocusChanged { focused = it.isFocused }.semantics { contentDescription = placeholder },
        decorationBox = { inner ->
            Row(
                Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp)).background(c.raised)
                    .border(if (focused || error) 1.5.dp else 1.dp, edge, RoundedCornerShape(10.dp))
                    .padding(start = 12.dp, end = if (trailing != null) 4.dp else 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f).padding(vertical = 10.dp), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) Text(placeholder, color = c.muted, fontFamily = Mono, fontSize = 15.sp, maxLines = 1,
                        modifier = Modifier.clearAndSetSemantics {})
                    inner()
                }
                trailing?.invoke()
            }
        },
    )
}

/** A round icon button like the top bar's: 48dp to touch, a 40dp disc that fills when [selected]. */
@Composable
internal fun RoundButton(icon: Painter, label: String, enabled: Boolean = true, selected: Boolean = false, onClick: () -> Unit) {
    val c = LocalPith.current
    IconButton(onClick = onClick, enabled = enabled) {
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(if (selected) c.accentSoft else androidx.compose.ui.graphics.Color.Transparent),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = label, tint = when {
                !enabled -> c.muted.copy(alpha = 0.45f)
                selected -> c.accent
                else -> c.ink
            }, modifier = Modifier.size(22.dp))
        }
    }
}

/**
 * A search option such as Match Case, shown as a short code-like glyph (Aa,
 * ab, .*) but spoken by its full name, and toggled like a switch.
 */
@Composable
internal fun OptionChip(glyph: String, spoken: String, on: Boolean, underline: Boolean = false, onToggle: () -> Unit) {
    val c = LocalPith.current
    Box(
        Modifier.minimumInteractiveComponentSize()
            .widthIn(min = 44.dp).heightIn(min = 36.dp).clip(RoundedCornerShape(10.dp))
            .background(if (on) c.accentSoft else c.raised)
            .border(1.dp, if (on) c.accent.copy(alpha = 0.6f) else c.hairline, RoundedCornerShape(10.dp))
            .toggleable(value = on, role = Role.Switch, onValueChange = { onToggle() })
            .semantics { contentDescription = spoken; stateDescription = if (on) "On" else "Off" },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            glyph, fontFamily = Mono, fontSize = 15.sp, fontWeight = FontWeight.Medium,
            color = if (on) c.accent else c.ink,
            textDecoration = if (underline) TextDecoration.Underline else null,
            modifier = Modifier.padding(horizontal = 10.dp).clearAndSetSemantics {},
        )
    }
}

/** A rounded text button: [primary] ones are filled with the accent, the rest raised. */
@Composable
internal fun PillButton(text: String, modifier: Modifier = Modifier, spoken: String = text, primary: Boolean = false,
                        enabled: Boolean = true, leading: Painter? = null, onClick: () -> Unit) {
    val c = LocalPith.current
    val bg = when {
        !enabled -> c.raised
        primary -> c.accent
        else -> c.raised
    }
    val fg = when {
        !enabled -> c.muted.copy(alpha = 0.6f)
        primary -> c.onAccent
        else -> c.ink
    }
    Row(
        modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp)).background(bg)
            .then(if (!primary) Modifier.border(1.dp, c.hairline, RoundedCornerShape(10.dp)) else Modifier)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .then(if (spoken != text) Modifier.semantics { contentDescription = spoken } else Modifier)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (leading != null) {
            Icon(leading, null, tint = fg, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(text, color = fg, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1,
            modifier = if (spoken != text) Modifier.clearAndSetSemantics {} else Modifier)
    }
}

/** A labelled on/off button, such as the find bar's Replace: accent-tinted while on. */
@Composable
internal fun TogglePill(icon: Painter, label: String, on: Boolean, onToggle: () -> Unit) {
    val c = LocalPith.current
    Row(
        Modifier.minimumInteractiveComponentSize().heightIn(min = 36.dp).clip(RoundedCornerShape(10.dp))
            .background(if (on) c.accentSoft else androidx.compose.ui.graphics.Color.Transparent)
            .toggleable(value = on, role = Role.Switch, onValueChange = { onToggle() })
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = if (on) c.accent else c.ink, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, color = if (on) c.accent else c.ink, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}
