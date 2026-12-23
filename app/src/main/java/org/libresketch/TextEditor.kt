// SPDX-License-Identifier: AGPL-3.0-or-later
package org.libresketch

import android.graphics.Typeface
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.roundToInt

@Composable
internal fun TextEditor(
    drawing: Drawing, activeId: String, original: Layer?, ink: Int, dismiss: () -> Unit, apply: (Layer) -> Unit,
) {
    val old = original?.text
    val id = rememberSaveable { original?.id ?: newId() }
    var content by rememberSaveable { mutableStateOf(old?.content.orEmpty()) }
    var font by rememberSaveable { mutableStateOf(old?.font ?: Lettering.Sans) }
    var size by rememberSaveable { mutableStateOf((old?.size ?: (drawing.width / 12).coerceIn(4, 180)).toString()) }
    var color by rememberSaveable { mutableIntStateOf(old?.color ?: (ink or 0xff000000.toInt())) }
    var bold by rememberSaveable { mutableStateOf(old?.bold ?: false) }
    var italic by rememberSaveable { mutableStateOf(old?.italic ?: false) }
    var underline by rememberSaveable { mutableStateOf(old?.underline ?: false) }
    var strike by rememberSaveable { mutableStateOf(old?.strike ?: false) }
    var align by rememberSaveable { mutableStateOf(old?.align ?: Justification.Center) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var placing by rememberSaveable { mutableStateOf(false) }
    val px = size.toIntOrNull()?.takeIf { it in 4..512 }
    val label = if (content.isBlank() || px == null || color ushr 24 == 0) null else TextLabel(
        content, font, px, color, bold, italic, underline, strike, align,
        old?.wrapWidth ?: (drawing.width * 0.9f).roundToInt().coerceAtLeast(1),
    )
    if (placing && label != null) {
        val layer = remember(label) { Layer(id = id, name = "Text · ${content.trim().lineSequence().first().take(32)}", text = label) }
        val preview = remember(drawing, layer, activeId) { drawing.insertAbove(activeId, layer) }
        val frame = remember(preview) { LayerTransform(preview, layer) }
        ImageLayerEditor(preview, layer, dismiss = { placing = false }, initialMode = ImageEditMode.Transform,
            frame = frame) { edits ->
            apply(requireNotNull(frame.apply(edits.placements.getValue(id))))
        }
        return
    }
    val decoration = TextDecoration.combine(buildList {
        if (underline) add(TextDecoration.Underline)
        if (strike) add(TextDecoration.LineThrough)
    })
    val family = remember(font) { FontFamily(Typeface.create(font.family, Typeface.NORMAL)) }
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.safeDrawingPadding().imePadding().padding(12.dp).widthIn(max = 520.dp).fillMaxWidth(),
            shape = MaterialTheme.shapes.extraLarge) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (old == null) "Add text" else "Edit text", Modifier.weight(1f),
                        style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = dismiss) { Text("Cancel") }
                    Button(onClick = {
                        if (original == null) placing = true else apply(original.copy(text = label))
                    }, enabled = label != null) { Text(if (old == null) "Place" else "Apply") }
                }
                Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val background = if (Color(color).luminance() > 0.45f) Color(0xFF30353B) else Color(0xFFF8F8F8)
                    OutlinedTextField(content, { if (it.length <= MAX_TEXT_LENGTH) content = it },
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Text content" },
                        placeholder = { Text("Type here", color = Color.Gray) }, minLines = 2, maxLines = 5,
                        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = background,
                            unfocusedContainerColor = background),
                        textStyle = TextStyle(color = Color(color), fontFamily = family,
                            fontSize = ((px ?: 4) / 5f).coerceIn(16f, 42f).sp,
                            fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
                            fontStyle = if (italic) FontStyle.Italic else FontStyle.Normal,
                            textDecoration = decoration, textAlign = when (align) {
                                Justification.Start -> TextAlign.Start
                                Justification.Center -> TextAlign.Center
                                Justification.End -> TextAlign.End
                            }))
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Lettering.entries.forEach { choice ->
                            val face = remember(choice) { FontFamily(Typeface.create(choice.family, Typeface.NORMAL)) }
                            FilterChip(font == choice, { font = choice }, label = { Text(choice.label, fontFamily = face) })
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedTextField(size, { if (it.length <= 3 && it.all(Char::isDigit)) size = it },
                            label = { Text("Size") }, suffix = { Text("px") }, singleLine = true, isError = px == null,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.width(100.dp))
                        Slider((px ?: 4).toFloat(), { size = it.roundToInt().toString() }, valueRange = 4f..512f,
                            modifier = Modifier.weight(1f).semantics { contentDescription = "Text size" })
                        IconButton(onClick = { picking = true }) {
                            Box(Modifier.size(32.dp).background(Color(color), CircleShape)
                                .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                                .semantics { contentDescription = "Text color" })
                        }
                    }
                    if (px == null || color ushr 24 == 0) Text(
                        if (px == null) "Use a size from 4 to 512 px." else "Choose a color with visible opacity.",
                        color = MaterialTheme.colorScheme.error)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        StyleToggle("B", "Bold", bold, TextStyle(fontWeight = FontWeight.Bold)) { bold = it }
                        StyleToggle("I", "Italic", italic, TextStyle(fontStyle = FontStyle.Italic)) { italic = it }
                        StyleToggle("U", "Underline", underline, TextStyle(textDecoration = TextDecoration.Underline)) { underline = it }
                        StyleToggle("S", "Strikethrough", strike, TextStyle(textDecoration = TextDecoration.LineThrough)) { strike = it }
                    }
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        Justification.entries.forEachIndexed { index, option ->
                            SegmentedButton(align == option, { align = option },
                                SegmentedButtonDefaults.itemShape(index, Justification.entries.size),
                                icon = {}) { Text(option.name) }
                        }
                    }
                }
            }
        }
    }
    if (picking) ColorDialog(color, { picking = false }, "Text color") { color = it; picking = false }
}

@Composable
private fun StyleToggle(letter: String, label: String, active: Boolean, style: TextStyle, change: (Boolean) -> Unit) {
    FilledTonalIconToggleButton(active, change, Modifier.semantics { contentDescription = label }) {
        Text(letter, fontSize = 20.sp, style = style)
    }
}
