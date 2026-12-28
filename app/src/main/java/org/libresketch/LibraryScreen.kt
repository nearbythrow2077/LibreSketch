// SPDX-License-Identifier: AGPL-3.0-or-later
package org.libresketch

import android.graphics.Bitmap
import androidx.core.content.FileProvider
import androidx.compose.ui.platform.LocalContext
import java.io.File
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntSize
import java.text.DateFormat
import java.util.Date
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LibraryScreen(
    studio: Studio, snackbar: SnackbarHostState, exportPicture: (String) -> Unit, onSettings: () -> Unit,
) {
    var filesOpen by remember { mutableStateOf(false) }
    var pendingId by rememberSaveable { mutableStateOf<String?>(null) }
    val write = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val id = pendingId
        pendingId = null
        if (id != null && uri != null) studio.writeProject(uri, id)
    }
    val exportProject: (ProjectSummary) -> Unit = { project ->
        pendingId = project.id
        write.launch(project.title.take(70).replace('/', '_') + ".lsk")
    }
    val backup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        uri?.let { studio.writeProject(it, null) }
    }
    val read = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { studio.readProjects(it, false) }
    }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { studio.readProjects(it, true) }
    }
    var newDrawing by rememberSaveable { mutableStateOf(false) }
    var previewId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteId by rememberSaveable { mutableStateOf<String?>(null) }
    var renameId by rememberSaveable { mutableStateOf<String?>(null) }
    val delete = studio.projects.firstOrNull { it.id == deleteId }
    val rename = studio.projects.firstOrNull { it.id == renameId }
    val previewIndex = studio.projects.indexOfFirst { it.id == previewId }
    val photo = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { studio.preparePhoto(it) }
    }

    if (previewIndex >= 0) {
        GalleryPreview(studio, previewIndex, snackbar, exportPicture, exportProject, { previewId = null },
            { studio.open(it.id) }, { renameId = it.id }, { deleteId = it.id })
    } else Scaffold(
        topBar = {
            TopAppBar(title = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Image(painterResource(R.drawable.ic_libresketch), null, Modifier.size(32.dp))
                    Text("LibreSketch")
                }
            }, actions = {
                Box {
                    TextButton(enabled = !studio.busy, onClick = { filesOpen = true }) { Text("Files") }
                    DropdownMenu(filesOpen, { filesOpen = false }) {
                        DropdownMenuItem(text = { Text("Import project (.lsk)") }, onClick = {
                            filesOpen = false
                            read.launch(arrayOf("*/*"))
                        })
                        DropdownMenuItem(text = { Text("Back up library (.zip)") }, enabled = studio.projects.isNotEmpty(),
                            onClick = { filesOpen = false; backup.launch("LibreSketch.zip") })
                        DropdownMenuItem(text = { Text("Restore as copies (.zip)") }, onClick = {
                            filesOpen = false
                            restore.launch(arrayOf("*/*"))
                        })
                    }
                }
                IconButton(onClick = onSettings) { Icon(painterResource(R.drawable.ic_settings), "Settings") }
            })
        },
        floatingActionButton = {
            LibraryCreateActions(studio, { newDrawing = true }, { photo.launch("image/*") })
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { insets ->
        Column(Modifier.padding(insets).fillMaxSize()) {
            Text("Your drawings", Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                style = MaterialTheme.typography.titleLarge)
            when {
                studio.busy -> LinearProgressIndicator(Modifier.fillMaxWidth())
                studio.projects.isEmpty() -> Box(Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) {
                    Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth()) {
                        Column(Modifier.padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            Image(painterResource(R.drawable.ic_libresketch), null, Modifier.size(76.dp))
                            Text("No drawings yet", style = MaterialTheme.typography.titleLarge)
                            Text("Tap + to draw or start from a photo. Your work is saved on this device.",
                                style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                else -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(160.dp),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    items(studio.projects, key = { it.id }) { item ->
                        ProjectCard(item, studio, { exportProject(item) }, { previewId = item.id }, { renameId = item.id },
                            { studio.duplicateProject(item) }, { exportPicture(item.id) }, { deleteId = item.id })
                    }
                }
            }
        }
    }

    if (newDrawing) NewDrawingDialog({ newDrawing = false }) { width, height, color ->
        newDrawing = false
        studio.create(width, height, color)
    }
    if (delete != null) ConfirmDialog("Delete drawing?", "“${delete.title}” and its recovery copy will be removed from this device.", "Delete",
        { deleteId = null }, { deleteId = null; studio.delete(delete) })
    if (rename != null) NameDialog("Rename drawing", rename.title, { renameId = null }) {
        renameId = null
        studio.renameProject(rename, it)
    }
    studio.photoDraft?.let { draft ->
        ImageLayerEditor(draft, draft.layers.single(), studio::cancelPhoto,
            creatingFromPhoto = true, applying = studio.busy) { studio.createFromPhoto(it.placements.getValue(it.activeLayer)) }
    }
}

@Composable
private fun LibraryCreateActions(studio: Studio, blank: () -> Unit, photo: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val directory = File(context.cacheDir, "captures")
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    fun captureUri(file: File) = FileProvider.getUriForFile(context, "${context.packageName}.captures", file)
    var captured by rememberSaveable { mutableStateOf(false) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
        if (saved) captured = true else {
            pending?.let { File(directory, it).delete() }
            pending = null
        }
    }
    // The library may still be loading if Android recreated the process during capture.
    LaunchedEffect(captured, studio.busy) {
        if (captured && !studio.busy) {
            captured = false
            val file = pending?.let { File(directory, it) } ?: return@LaunchedEffect
            pending = null
            studio.preparePhoto(captureUri(file)) { file.delete() }
        }
    }
    fun capture() {
        try {
            directory.mkdirs()
            val file = File.createTempFile("photo-", ".jpg", directory)
            pending = file.name
            camera.launch(captureUri(file))
        } catch (error: Exception) {
            pending?.let { File(directory, it).delete() }
            pending = null
            studio.message = "Couldn’t start the camera. Choose an existing photo instead."
        }
    }
    if (studio.busy || captured || studio.photoDraft != null) return
    Box {
        FloatingActionButton(onClick = { expanded = !expanded }, shape = androidx.compose.foundation.shape.CircleShape,
            containerColor = MaterialTheme.colorScheme.primary) {
            Icon(painterResource(if (expanded) R.drawable.ic_close else R.drawable.ic_add),
                if (expanded) "Close create menu" else "Create drawing")
        }
        DropdownMenu(expanded, { expanded = false }) {
            DropdownMenuItem(text = { Text("Take photo") },
                leadingIcon = { Icon(painterResource(R.drawable.ic_camera), null) },
                onClick = { expanded = false; capture() })
            DropdownMenuItem(text = { Text("From photo") },
                leadingIcon = { Icon(painterResource(R.drawable.ic_image), null) },
                onClick = { expanded = false; photo() })
            DropdownMenuItem(text = { Text("New drawing") },
                leadingIcon = { Icon(painterResource(R.drawable.ic_pen), null) },
                onClick = { expanded = false; blank() })
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GalleryPreview(
    studio: Studio,
    initialIndex: Int,
    snackbar: SnackbarHostState,
    export: (String) -> Unit,
    exportProject: (ProjectSummary) -> Unit,
    back: () -> Unit,
    edit: (ProjectSummary) -> Unit,
    rename: (ProjectSummary) -> Unit,
    delete: (ProjectSummary) -> Unit,
) {
    val projects = studio.projects
    val pager = rememberPagerState(initialPage = initialIndex) { projects.size }
    var chrome by rememberSaveable { mutableStateOf(true) }
    var menu by remember { mutableStateOf(false) }
    val current = projects[pager.currentPage.coerceIn(projects.indices)]
    BackHandler(onBack = back)
    Scaffold(
        topBar = {
            if (chrome) TopAppBar(title = { Text(current.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = back) { Icon(painterResource(R.drawable.ic_back), "Back to library") }
                },
                actions = {
                    TextButton(onClick = { edit(current) }, enabled = !studio.busy) { Text("Edit drawing") }
                    Box {
                        IconButton(onClick = { menu = true }) {
                            Icon(painterResource(R.drawable.ic_more), "Drawing actions")
                        }
                        ProjectActions(menu, { menu = false }, current, studio, { exportProject(current) }, { rename(current) }, { studio.duplicateProject(current) },
                            { export(current.id) }, { delete(current) })
                    }
                })
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { insets ->
        HorizontalPager(pager, Modifier.padding(insets).fillMaxSize(), key = { projects[it].id }) { page ->
            val item = projects[page]
            val image by produceState<Result<Bitmap>?>(null, item.id, item.modified) {
                value = suspendCoroutine { continuation ->
                    studio.preview(item.id) {
                        continuation.resume(it?.let(Result.Companion::success)
                            ?: Result.failure(IllegalStateException("Drawing preview unavailable")))
                    }
                }
            }
            PreviewArtwork(image, item.title) { chrome = !chrome }
        }
    }
}

@Composable
private fun PreviewArtwork(result: Result<Bitmap>?, title: String, toggleChrome: () -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    val toggle by rememberUpdatedState(toggleChrome)
    val transform = rememberTransformableState { zoom, pan, _ ->
        scale = (scale * zoom).coerceIn(1f, 6f)
        val width = viewport.width * (scale - 1f) / 2f
        val height = viewport.height * (scale - 1f) / 2f
        offset = Offset((offset.x + pan.x).coerceIn(-width, width), (offset.y + pan.y).coerceIn(-height, height))
    }
    Box(Modifier.fillMaxSize().clipToBounds().background(MaterialTheme.colorScheme.surfaceContainerHighest)
        .onSizeChanged { viewport = it }
        .transformable(transform, canPan = { scale > 1f })
        .pointerInput(Unit) {
            detectTapGestures(onTap = { toggle() }, onDoubleTap = {
                scale = if (scale == 1f) 2f else 1f
                offset = Offset.Zero
            })
        }, contentAlignment = Alignment.Center) {
        when {
            result == null -> CircularProgressIndicator()
            result.isFailure -> Text("Couldn’t preview this drawing.")
            else -> Image(result.getOrThrow().asImageBitmap(), title, Modifier.fillMaxSize().graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y
            }, contentScale = ContentScale.Fit)
        }
    }
}

@Composable
private fun ProjectCard(
    item: ProjectSummary, studio: Studio, exportProject: () -> Unit, open: () -> Unit, rename: () -> Unit, duplicate: () -> Unit,
    export: () -> Unit, delete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val preview by produceState<Bitmap?>(null, item.id, item.modified) {
        value = suspendCoroutine { continuation -> studio.thumbnail(item.id) { continuation.resume(it) } }
    }
    Card(onClick = open, modifier = Modifier.fillMaxWidth()) {
        Box(Modifier.padding(8.dp).fillMaxWidth().aspectRatio(1.4f).clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
            if (item.damaged) Text("Unable to open", Modifier.align(Alignment.Center))
            else preview?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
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
                ProjectActions(menu, { menu = false }, item, studio, exportProject, rename, duplicate, export, delete)
            }
        }
    }
}

@Composable
private fun ProjectActions(
    expanded: Boolean, close: () -> Unit, item: ProjectSummary, studio: Studio,
    exportProject: () -> Unit, rename: () -> Unit, duplicate: () -> Unit,
    export: () -> Unit, delete: () -> Unit,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = close) {
        DropdownMenuItem(text = { Text(if (item.damaged) "Save original file" else "Export project (.lsk)") },
            enabled = !studio.busy, onClick = { close(); exportProject() })
        if (item.recoverable) DropdownMenuItem(text = { Text("Recover previous version as copy") },
            enabled = !studio.busy, onClick = { close(); studio.recover(item.id) })
        DropdownMenuItem(text = { Text("Rename") }, enabled = !item.damaged && !studio.busy, onClick = { close(); rename() })
        DropdownMenuItem(text = { Text("Duplicate") }, enabled = !item.damaged && !studio.busy, onClick = { close(); duplicate() })
        DropdownMenuItem(text = { Text("Export PNG") }, enabled = !item.damaged && !studio.busy, onClick = { close(); export() })
        DropdownMenuItem(text = { Text("Delete", color = MaterialTheme.colorScheme.error) }, enabled = !studio.busy,
            onClick = { close(); delete() })
    }
}

@Composable
private fun NewDrawingDialog(dismiss: () -> Unit, create: (Int, Int, Int) -> Unit) {
    var preset by rememberSaveable { mutableIntStateOf(0) }
    var customWidth by rememberSaveable { mutableStateOf(DEFAULT_SIZE.toString()) }
    var customHeight by rememberSaveable { mutableStateOf(DEFAULT_SIZE.toString()) }
    var paper by rememberSaveable { mutableIntStateOf(0) }
    var swapped by rememberSaveable { mutableStateOf(false) }
    val ratio = canvasPresets.getOrNull(preset)
    val width = ratio?.let { if (swapped) it.height else it.width } ?: customWidth.toIntOrNull() ?: 0
    val height = ratio?.let { if (swapped) it.width else it.height } ?: customHeight.toIntOrNull() ?: 0
    val valid = validCanvasSize(width, height)
    AlertDialog(
        onDismissRequest = dismiss, title = { Text("New drawing") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Canvas", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (canvasPresets.map { it.label } + "Custom").forEachIndexed { index, label ->
                        val shown = if (swapped && index < canvasPresets.size) label.split(':').reversed().joinToString(":") else label
                        FilterChip(preset == index, { preset = index }, label = { Text(shown) })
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
                TextButton(onClick = {
                    if (ratio == null) {
                        val previousWidth = customWidth
                        customWidth = customHeight
                        customHeight = previousWidth
                    } else swapped = !swapped
                }, enabled = ratio == null || ratio.width != ratio.height) { Text("Swap width and height") }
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
