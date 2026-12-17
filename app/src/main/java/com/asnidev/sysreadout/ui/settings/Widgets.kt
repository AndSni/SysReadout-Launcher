package com.asnidev.sysreadout.ui.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.asnidev.sysreadout.data.Theme
import com.asnidev.sysreadout.ui.Palette
import com.asnidev.sysreadout.ui.Type

// Settings chrome keeps a fixed look so no theme can make it unreadable.

/** Opens a file picker or system screen; some phones have none, which must not crash the launcher. */
fun <I> ActivityResultLauncher<I>.launchOr(context: Context, missing: String, input: I) {
    try {
        launch(input)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, missing, Toast.LENGTH_SHORT).show()
    }
}

@Composable
fun Section(title: String) =
    Text("# $title", style = Type.row, color = Palette.log, modifier = Modifier.padding(top = 20.dp, bottom = 4.dp))

@Composable
fun Note(text: String) =
    Text(text, style = Type.small, color = Palette.dim, modifier = Modifier.padding(bottom = 6.dp))

/** One merged button node (label + value), so TalkBack and uiautomator see the label too. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SettingRow(
    label: String,
    value: String,
    onLongClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {}
            .combinedClickable(enabled = enabled, role = Role.Button, onClick = onClick, onLongClick = onLongClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = Type.row, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(value, style = Type.row, color = if (enabled) Palette.log else Palette.dim, maxLines = 1)
    }
}

/** A switch node with the label and its on/off state; the "[x]" glyph is only for the eye. */
@Composable
fun Toggle(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(value = value, role = Role.Switch, onValueChange = onChange).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = Type.row, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(if (value) "[x]" else "[ ]", style = Type.row, color = Palette.log, maxLines = 1, modifier = Modifier.clearAndSetSemantics {})
    }
}

/** Tapping cycles through [options]. */
@Composable
fun <T> Cycle(label: String, value: T, options: List<T>, show: (T) -> String = { it.toString().lowercase() }, onChange: (T) -> Unit) =
    SettingRow(label, show(value)) { onChange(options[(options.indexOf(value) + 1) % options.size]) }

@Composable
fun Link(label: String, value: String = "›", enabled: Boolean = true, onClick: () -> Unit) =
    SettingRow(label, value, enabled = enabled, onClick = onClick)

/** label ....... value  [−] [+] */
@Composable
fun Stepper(label: String, value: String, onMinus: () -> Unit, onPlus: () -> Unit) {
    // Label and value read as one node; each button says what it changes.
    Row(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = Type.row, modifier = Modifier.weight(1f))
        Text(value, style = Type.row, color = Palette.log)
        Text(" [−] ", style = Type.row, modifier = stepButton("less $label", onMinus))
        Text("[+]", style = Type.row, modifier = stepButton("more $label", onPlus))
    }
}

private fun stepButton(description: String, onClick: () -> Unit) = Modifier
    .clickable(role = Role.Button, onClick = onClick)
    .semantics { contentDescription = description }
    .padding(vertical = 6.dp)

@Composable
fun ColorRow(label: String, color: Long, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(label, style = Type.row, modifier = Modifier.weight(1f))
        Swatch(color, 18)
        Text(Theme.hex(color), style = Type.row, color = Palette.log)
    }
}

@Composable
fun Swatch(color: Long, sizeDp: Int, modifier: Modifier = Modifier, selected: Boolean = false) {
    Box(
        modifier
            .size(sizeDp.dp)
            .background(Color(color))
            .border(if (selected) 2.dp else 1.dp, if (selected) Palette.fg else Palette.dim.copy(alpha = 0.5f)),
    )
}

@Composable
fun Header(path: List<String>, onBack: (() -> Unit)?, closes: Boolean = false) {
    Column(Modifier.padding(bottom = 4.dp)) {
        Text(
            "sysreadout --config" + path.joinToString("") { " › $it" },
            style = Type.entry,
            color = Palette.log,
            modifier = if (onBack != null) Modifier.clickable(onClick = onBack) else Modifier,
        )
        if (onBack != null) Note(if (closes) "tap here or press back to close" else "tap here or press back to go up")
    }
}
