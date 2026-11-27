// SPDX-License-Identifier: AGPL-3.0-or-later
package org.libresketch

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LibraryScreen(studio: Studio, snackbar: SnackbarHostState) {
    var newDrawing by rememberSaveable { mutableStateOf(false) }
    var appearance by rememberSaveable { mutableStateOf(false) }
    var deleteId by rememberSaveable { mutableStateOf<String?>(null) }
    var renameId by rememberSaveable { mutableStateOf<String?>(null) }
    var exportId by rememberSaveable { mutableStateOf<String?>(null) }
    val delete = studio.projects.firstOrNull { it.id == deleteId }
    val rename = studio.projects.firstOrNull { it.id == renameId }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        val id = exportId
        exportId = null
        if (uri != null && id != null) studio.exportProject(id, uri)
    }

    Scaffold(
        topBar = {
            TopAppBar(title = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Image(painterResource(R.drawable.ic_libresketch), null, Modifier.size(32.dp))
                    Text("LibreSketch")
                }
            }, actions = { TextButton(onClick = { appearance = true }) { Text("Appearance") } })
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { insets ->
        Column(Modifier.padding(insets).fillMaxSize()) {
            BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
                if (maxWidth < 500.dp) {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text("Your drawings", style = MaterialTheme.typography.headlineMedium)
                        Button(onClick = { newDrawing = true }, enabled = !studio.busy) { Text("New drawing") }
                    }
                } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("Your drawings", style = MaterialTheme.typography.headlineMedium)
                        Button(onClick = { newDrawing = true }, enabled = !studio.busy) { Text("New drawing") }
                    }
                }
            }
            when {
                studio.busy -> LinearProgressIndicator(Modifier.fillMaxWidth())
                studio.projects.isEmpty() -> Box(Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) {
                    Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth()) {
                        Column(Modifier.padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            Image(painterResource(R.drawable.ic_libresketch), null, Modifier.size(76.dp))
                            Text("No drawings yet", style = MaterialTheme.typography.titleLarge)
                            Text("Create a drawing to get started. Your work is saved on this device.",
                                style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                else -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(160.dp),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    items(studio.projects, key = { it.id }) { item ->
                        ProjectCard(item, studio, { studio.open(item.id) }, { renameId = item.id }, {
                            exportId = item.id
                            export.launch(exportFilename(item.title))
                        }, { deleteId = item.id })
                    }
                }
            }
        }
    }

    if (newDrawing) NewDrawingDialog({ newDrawing = false }) { width, height, color ->
        newDrawing = false
        studio.create(width, height, color)
    }
    if (appearance) AlertDialog(
        onDismissRequest = { appearance = false }, title = { Text("Appearance") },
        text = {
            Column {
                Appearance.entries.forEach { value ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = value == studio.appearance, onClick = { studio.theme(value) })
                        TextButton(onClick = { studio.theme(value) }) {
                            Text(when (value) {
                                Appearance.System -> "Follow system"
                                Appearance.Light -> "Everforest Light"
                                Appearance.Dark -> "Tokyo Night"
                            })
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { appearance = false }) { Text("Done") } },
    )
    if (delete != null) ConfirmDialog("Delete drawing?", "“${delete.title}” will be removed from this device.", "Delete",
        { deleteId = null }, { deleteId = null; studio.delete(delete) })
    if (rename != null) NameDialog("Rename drawing", rename.title, { renameId = null }) {
        renameId = null
        studio.renameProject(rename, it)
    }
}

@Composable
private fun ProjectCard(
    item: ProjectSummary, studio: Studio, open: () -> Unit, rename: () -> Unit, export: () -> Unit, delete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val preview by produceState<Bitmap?>(null, item.id, item.modified) {
        value = suspendCoroutine { continuation -> studio.thumbnail(item.id) { continuation.resume(it) } }
    }
    Card(onClick = open, modifier = Modifier.fillMaxWidth()) {
        Box(Modifier.padding(8.dp).fillMaxWidth().aspectRatio(1.4f).clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
            preview?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
        }
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                Text(DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(item.modified)),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Box {
                IconButton(onClick = { menu = true }) {
                    Icon(painterResource(R.drawable.ic_more), "More actions for ${item.title}")
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Rename") }, onClick = { menu = false; rename() })
                    DropdownMenuItem(text = { Text("Export PNG") }, onClick = { menu = false; export() })
                    DropdownMenuItem(text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                        onClick = { menu = false; delete() })
                }
            }
        }
    }
}

@Composable
private fun NewDrawingDialog(dismiss: () -> Unit, create: (Int, Int, Int) -> Unit) {
    var preset by rememberSaveable { mutableIntStateOf(0) }
    var customWidth by rememberSaveable { mutableStateOf(DEFAULT_SIZE.toString()) }
    var customHeight by rememberSaveable { mutableStateOf(DEFAULT_SIZE.toString()) }
    var paper by rememberSaveable { mutableIntStateOf(0) }
    val ratio = canvasPresets.getOrNull(preset)
    val width = ratio?.width ?: customWidth.toIntOrNull() ?: 0
    val height = ratio?.height ?: customHeight.toIntOrNull() ?: 0
    val valid = validCanvasSize(width, height)
    AlertDialog(
        onDismissRequest = dismiss, title = { Text("New drawing") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Canvas", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (canvasPresets.map { it.label } + "Custom").forEachIndexed { index, label ->
                        FilterChip(preset == index, { preset = index }, label = { Text(label) })
                    }
                }
                if (ratio == null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DimensionField("Width", customWidth, { customWidth = it }, Modifier.weight(1f))
                        DimensionField("Height", customHeight, { customHeight = it }, Modifier.weight(1f))
                    }
                    if (!valid) Text("Use 1–4096 px per side and up to 8,388,608 pixels total.",
                        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                } else {
                    Text("$width × $height px", style = MaterialTheme.typography.bodyMedium)
                }
                Text("Paper", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("White", "Cream", "Ink").forEachIndexed { index, label ->
                        FilterChip(paper == index, { paper = index }, label = { Text(label) })
                    }
                }
            }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } },
        confirmButton = {
            Button(enabled = valid, onClick = {
                val color = listOf(0xFFFFFFFF, 0xFFFDF6E3, 0xFF1A1B26)[paper].toInt()
                create(width, height, color)
            }) { Text("Create") }
        },
    )
}

private data class CanvasPreset(val label: String, val width: Int, val height: Int)

private val canvasPresets = listOf(
    CanvasPreset("1:1", DEFAULT_SIZE, DEFAULT_SIZE),
    CanvasPreset("3:5", 900, 1500),
    CanvasPreset("4:3", 1600, 1200),
    CanvasPreset("16:9", 1920, 1080),
)

@Composable
private fun DimensionField(label: String, value: String, change: (String) -> Unit, modifier: Modifier = Modifier) {
    OutlinedTextField(value, { change(it.filter { digit -> digit in '0'..'9' }.take(4)) }, modifier = modifier,
        label = { Text(label) }, suffix = { Text("px") },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
}

@Composable
internal fun ConfirmDialog(title: String, message: String, action: String, dismiss: () -> Unit, confirm: () -> Unit) {
    AlertDialog(onDismissRequest = dismiss, title = { Text(title) }, text = { Text(message) },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } },
        confirmButton = { Button(onClick = confirm) { Text(action) } })
}
