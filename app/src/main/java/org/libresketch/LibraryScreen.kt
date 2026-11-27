// SPDX-License-Identifier: AGPL-3.0-or-later
package org.libresketch

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.text.input.ImeAction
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
    val delete = studio.projects.firstOrNull { it.id == deleteId }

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
                        ProjectCard(item, studio, { studio.open(item.id) }, { deleteId = item.id })
                    }
                }
            }
        }
    }

    if (newDrawing) NewDrawingDialog({ newDrawing = false }) { title, width, height, color ->
        newDrawing = false
        studio.create(title, width, height, color)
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
}

@Composable
private fun ProjectCard(item: ProjectSummary, studio: Studio, open: () -> Unit, delete: () -> Unit) {
    val preview by produceState<Bitmap?>(null, item.id, item.modified) {
        value = suspendCoroutine { continuation -> studio.thumbnail(item.id) { continuation.resume(it) } }
    }
    Card(onClick = open, modifier = Modifier.fillMaxWidth()) {
        Box(Modifier.padding(8.dp).fillMaxWidth().aspectRatio(1.4f).clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
            preview?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
        }
        Column(Modifier.padding(horizontal = 12.dp)) {
            Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
            Text(DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(item.modified)),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = delete, contentPadding = PaddingValues(0.dp)) { Text("Delete") }
        }
    }
}

@Composable
private fun NewDrawingDialog(dismiss: () -> Unit, create: (String, Int, Int, Int) -> Unit) {
    var title by rememberSaveable { mutableStateOf("") }
    var shape by rememberSaveable { mutableIntStateOf(0) }
    var paper by rememberSaveable { mutableIntStateOf(0) }
    AlertDialog(
        onDismissRequest = dismiss, title = { Text("New drawing") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(title, { title = it.take(80) }, label = { Text("Drawing name") },
                    placeholder = { Text("Untitled") }, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    singleLine = true)
                Text("Canvas", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("Square", "Tall", "Wide").forEachIndexed { index, label ->
                        FilterChip(shape == index, { shape = index }, label = { Text(label) })
                    }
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
            Button(onClick = {
                val width = if (shape == 1) 900 else DEFAULT_SIZE
                val height = if (shape == 2) 900 else DEFAULT_SIZE
                val color = listOf(0xFFFFFFFF, 0xFFFDF6E3, 0xFF1A1B26)[paper].toInt()
                create(title.trim().ifBlank { "Untitled" }, width, height, color)
            }) { Text("Create") }
        },
    )
}

@Composable
internal fun ConfirmDialog(title: String, message: String, action: String, dismiss: () -> Unit, confirm: () -> Unit) {
    AlertDialog(onDismissRequest = dismiss, title = { Text(title) }, text = { Text(message) },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } },
        confirmButton = { Button(onClick = confirm) { Text(action) } })
}
