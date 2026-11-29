package com.example.myapplication.pw23.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.myapplication.core.AppServices
import com.example.myapplication.pw23.data.AttachmentStore
import com.example.myapplication.pw23.domain.Attachment
import com.example.myapplication.pw23.domain.AttachmentKind
import com.example.myapplication.pw23.domain.AttachmentSort
import com.example.myapplication.pw23.domain.ENERGY_OBJECTS
import com.example.myapplication.pw23.domain.FileType
import com.example.myapplication.pw23.domain.KindFilter
import com.example.myapplication.pw23.viewmodel.DocumentsUiState
import com.example.myapplication.pw23.viewmodel.DocumentsViewModel
import com.example.myapplication.pw23.viewmodel.PickedFile
import com.example.myapplication.ui.common.MessageBanner
import com.example.myapplication.ui.common.ScreenTitle
import com.example.myapplication.ui.common.SectionCard
import com.example.myapplication.ui.common.StatusBadge
import com.example.myapplication.ui.common.Tone
import com.example.myapplication.ui.common.formatBytes
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val ADDED = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
private const val THUMB_PX = 360

private val DOCUMENT_TYPES = arrayOf(FileType.PDF.mime, FileType.DOCX.mime, FileType.XLSX.mime, "image/*")

/** Екран ПЗ 23: фото та документи обладнання — галерея з мініатюрами, перегляд, перейменування, сортування. */
@Composable
fun DocumentsScreen() {
    val context = LocalContext.current
    val store = AppServices.attachments(context)
    val viewModel: DocumentsViewModel = viewModel { DocumentsViewModel(store) }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var viewing by remember { mutableStateOf<Attachment?>(null) }
    var renaming by remember { mutableStateOf<Attachment?>(null) }
    var cameraPath by rememberSaveable { mutableStateOf<String?>(null) }

    // Photo Picker (Android 13+, на старших версіях — бекпорт): доступ лише до вибраних фото, дозволи не потрібні
    val pickPhotos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { uris ->
        viewModel.add(uris.map { picked(context, it) })
    }
    val pickDocuments = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        viewModel.add(uris.map { picked(context, it) })
    }
    // Знімок робить системна камера у файл, переданий через FileProvider — дозвіл CAMERA не потрібен
    val takePicture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val path = cameraPath
        if (ok && path != null) {
            val name = "Фото ${java.time.LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH-mm-ss"))}.jpg"
            viewModel.add(listOf(PickedFile(name, "image/jpeg") { File(path).inputStream() }))
        }
    }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(160.dp),
        modifier = Modifier.fillMaxSize().testTag("documents_grid"),
        contentPadding = PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Header(
                state = state,
                viewModel = viewModel,
                onPhotos = { pickPhotos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                onDocuments = { pickDocuments.launch(DOCUMENT_TYPES) },
                onCamera = {
                    val dir = File(context.cacheDir, "camera").apply { deleteRecursively(); mkdirs() }
                    val file = File(dir, "capture_${System.currentTimeMillis()}.jpg")
                    cameraPath = file.path
                    try {
                        takePicture.launch(uriFor(context, file))
                    } catch (e: ActivityNotFoundException) {
                        viewModel.onError("На пристрої немає застосунку камери")
                    }
                },
            )
        }
        if (state.items.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    "Немає файлів для цього об'єкта. Додайте фото з галереї, зробіть знімок або оберіть PDF чи DOCX.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(8.dp),
                )
            }
        }
        items(state.items, key = { it.id }) { a ->
            AttachmentCard(
                a = a,
                store = store,
                onOpen = { viewing = a },
                onRename = { renaming = a },
                onDelete = { viewModel.delete(a.id) },
                onExternal = { openExternal(context, store.file(a), a, viewModel::onError) },
                onShare = { share(context, store.file(a), a, viewModel::onError) },
                modifier = Modifier.animateItem(),
            )
        }
    }

    viewing?.let { a ->
        AttachmentViewer(a, store, onDismiss = { viewing = null }, onExternal = { openExternal(context, store.file(a), a, viewModel::onError) })
    }
    renaming?.let { a ->
        RenameDialog(a, onDismiss = { renaming = null }) { name, onError ->
            viewModel.rename(a.id, name) { error -> if (error == null) renaming = null else onError(error) }
        }
    }
}

private fun picked(context: Context, uri: Uri): PickedFile {
    var name: String? = null
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) name = c.getString(0)
    }
    return PickedFile(name, context.contentResolver.getType(uri)) { context.contentResolver.openInputStream(uri) ?: error("файл недоступний") }
}

fun uriFor(context: Context, file: File): Uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)

/** Відкриття в іншому застосунку: тимчасовий дозвіл на читання content:// URI, без доступу до файлової системи. */
fun openExternal(context: Context, file: File, a: Attachment, onError: (String) -> Unit) {
    val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uriFor(context, file), a.type.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        context.startActivity(Intent.createChooser(intent, "Відкрити «${a.name}»"))
    } catch (e: ActivityNotFoundException) {
        onError("Немає застосунку для перегляду ${a.type.label}")
    }
}

fun share(context: Context, file: File, a: Attachment, onError: (String) -> Unit) {
    val uri = uriFor(context, file)
    val intent = Intent(Intent.ACTION_SEND).setType(a.type.mime)
        .putExtra(Intent.EXTRA_STREAM, uri)
        .putExtra(Intent.EXTRA_SUBJECT, a.name)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    intent.clipData = ClipData.newRawUri(a.name, uri)
    try {
        context.startActivity(Intent.createChooser(intent, "Поділитися «${a.name}»"))
    } catch (e: ActivityNotFoundException) {
        onError("Немає застосунку, щоб поділитися файлом")
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Header(state: DocumentsUiState, viewModel: DocumentsViewModel, onPhotos: () -> Unit, onDocuments: () -> Unit, onCamera: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val current = ENERGY_OBJECTS.first { it.id == state.query.objectId }
        ScreenTitle(current.name, current.description)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ENERGY_OBJECTS.forEach { o ->
                FilterChip(
                    selected = o.id == state.query.objectId,
                    onClick = { viewModel.selectObject(o.id) },
                    label = { Text("${o.name} (${state.counts[o.id] ?: 0})") },
                    modifier = Modifier.testTag("object_${o.id}"),
                )
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onPhotos, modifier = Modifier.testTag("btn_add_photos")) { Text("Фото з галереї") }
            OutlinedButton(onClick = onCamera) { Text("Камера") }
            OutlinedButton(onClick = onDocuments, modifier = Modifier.testTag("btn_add_documents")) { Text("PDF / DOCX") }
        }
        if (state.busy > 0) {
            Text("Обробка файлів: ${state.busy}", style = MaterialTheme.typography.labelMedium)
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        state.message?.let { m ->
            Column {
                MessageBanner(m.text, m.tone)
                Row {
                    if (m.undo != null) TextButton(onClick = viewModel::undo) { Text("Скасувати") }
                    TextButton(onClick = viewModel::dismiss) { Text("Закрити") }
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.Center) {
            KindFilter.entries.forEach { k ->
                FilterChip(selected = state.query.kind == k, onClick = { viewModel.setKind(k) }, label = { Text(k.label) })
            }
            Text("  Сортування:", style = MaterialTheme.typography.labelLarge, modifier = Modifier.align(Alignment.CenterVertically))
            AttachmentSort.entries.forEach { s ->
                val arrow = if (state.query.sort == s && s != AttachmentSort.TYPE) (if (state.query.descending) " ↓" else " ↑") else ""
                FilterChip(selected = state.query.sort == s, onClick = { viewModel.setSort(s) }, label = { Text(s.label + arrow) }, modifier = Modifier.testTag("sort_${s.name}"))
            }
        }
        SectionCard {
            Text(
                "Фото: ${state.photos} · документів: ${state.documents} · займають ${formatBytes(state.totalBytes)}" +
                    if (state.savedBytes > 0) " · стиснення зекономило ${formatBytes(state.savedBytes)}" else "",
                style = MaterialTheme.typography.bodyMedium,
            )
            val c = state.cache
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Кеш мініатюр: ${c.memoryItems} у пам'яті (${formatBytes(c.memoryBytes.toLong())}), влучань ${"%.0f".format(c.hitRate)} % з ${c.requests}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { viewModel.clearCache() }) { Text("Очистити") }
            }
        }
    }
}

@Composable
private fun AttachmentCard(
    a: Attachment,
    store: AttachmentStore,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onExternal: () -> Unit,
    onShare: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var menu by remember { mutableStateOf(false) }
    Card(modifier.testTag("attachment_${a.name}")) {
        Box(Modifier.combinedClickable(onClick = onOpen, onLongClick = { menu = true })) {
            Column {
                Thumbnail(a, store, Modifier.fillMaxWidth().aspectRatio(1f))
                Column(Modifier.padding(8.dp)) {
                    Text(a.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        StatusBadge(a.type.label, if (a.kind == AttachmentKind.PHOTO) Tone.GOOD else Tone.WARN)
                        Text(formatBytes(a.sizeBytes), style = MaterialTheme.typography.labelSmall)
                    }
                    Text(
                        Instant.ofEpochMilli(a.addedAt).atZone(ZoneId.systemDefault()).format(ADDED) +
                            if (a.pages > 0) " · ${a.pages} стор." else if (a.width > 0) " · ${a.width}×${a.height}" else "",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Box(Modifier.align(Alignment.TopEnd)) {
                TextButton(onClick = { menu = true }, modifier = Modifier.testTag("menu_${a.name}")) { Text("⋮", style = MaterialTheme.typography.titleLarge) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Перейменувати") }, onClick = { menu = false; onRename() }, modifier = Modifier.testTag("action_rename"))
                    DropdownMenuItem(text = { Text("Відкрити в застосунку…") }, onClick = { menu = false; onExternal() })
                    DropdownMenuItem(text = { Text("Поділитися…") }, onClick = { menu = false; onShare() })
                    DropdownMenuItem(text = { Text("Видалити") }, onClick = { menu = false; onDelete() })
                }
            }
        }
    }
}

/** Мініатюра з дворівневого кешу; поки вона завантажується, показується позначка типу файлу. */
@Composable
fun Thumbnail(a: Attachment, store: AttachmentStore, modifier: Modifier) {
    val key = "${a.id}_$THUMB_PX"
    var bitmap by remember(key) { mutableStateOf(store.thumbnails.peek(key)) }
    LaunchedEffect(key) {
        if (bitmap == null) bitmap = runCatching { store.thumbnail(a, THUMB_PX) }.getOrNull()
    }
    Box(modifier.clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)).background(typeColor(a.type)), contentAlignment = Alignment.Center) {
        val bmp = bitmap
        if (bmp != null) {
            Image(bmp.asImageBitmap(), contentDescription = a.name, contentScale = if (a.kind == AttachmentKind.PHOTO) ContentScale.Crop else ContentScale.FillWidth, modifier = Modifier.fillMaxSize())
        } else {
            Text(a.type.label, color = Color.White, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        }
    }
}

fun typeColor(type: FileType) = when (type) {
    FileType.PDF -> Color(0xFFC62828)
    FileType.DOCX -> Color(0xFF1565C0)
    FileType.XLSX -> Color(0xFF2E7D32)
    else -> Color(0xFF607D8B)
}

@Composable
private fun RenameDialog(a: Attachment, onDismiss: () -> Unit, onSubmit: (String, (String) -> Unit) -> Unit) {
    var name by remember { mutableStateOf(a.name) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Перейменувати") },
        text = {
            Column {
                Text("Початкова назва: ${a.originalName}", style = MaterialTheme.typography.labelMedium)
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it; error = null },
                    isError = error != null,
                    supportingText = { Text(error ?: "${name.trim().length} / 60") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("rename_field"),
                )
            }
        },
        confirmButton = { Button(onClick = { onSubmit(name) { error = it } }, modifier = Modifier.testTag("btn_rename_save")) { Text("Зберегти") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Скасувати") } },
    )
}

@Composable
fun screenWidthPx(): Int = LocalWindowInfo.current.containerSize.width.coerceAtLeast(600)
