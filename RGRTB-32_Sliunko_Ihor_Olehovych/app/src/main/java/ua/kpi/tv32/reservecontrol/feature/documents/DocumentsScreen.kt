package ua.kpi.tv32.reservecontrol.feature.documents

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ua.kpi.tv32.reservecontrol.core.text.formatBytes
import ua.kpi.tv32.reservecontrol.core.time.TimeText
import ua.kpi.tv32.reservecontrol.domain.model.Attachment
import ua.kpi.tv32.reservecontrol.domain.model.AttachmentKind
import ua.kpi.tv32.reservecontrol.ui.common.CollectMessages
import ua.kpi.tv32.reservecontrol.ui.common.LocalSession
import ua.kpi.tv32.reservecontrol.ui.common.containerViewModel
import ua.kpi.tv32.reservecontrol.ui.components.AppScreen
import ua.kpi.tv32.reservecontrol.ui.components.ConfirmDialog
import ua.kpi.tv32.reservecontrol.ui.components.EmptyState
import ua.kpi.tv32.reservecontrol.ui.components.FormField
import ua.kpi.tv32.reservecontrol.ui.components.LoadingBox
import ua.kpi.tv32.reservecontrol.ui.icons.AppIcons
import java.io.File
import java.io.FileNotFoundException

/** Фото й документи об'єкта: додавання з галереї, камери або файлів, перегляд і передача. */
@Composable
fun DocumentsScreen(
    siteId: String,
    onBack: () -> Unit,
    viewModel: DocumentsViewModel = containerViewModel { DocumentsViewModel(siteId, it.attachments, it.sites, it.attachmentFiles) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val canOperate = LocalSession.current?.role?.canOperate == true
    var opened by remember { mutableStateOf<Attachment?>(null) }
    var cameraPath by rememberSaveable { mutableStateOf<String?>(null) }
    CollectMessages(viewModel)

    fun importUri(uri: Uri) = viewModel.import(displayName(context, uri), context.contentResolver.getType(uri)) {
        context.contentResolver.openInputStream(uri) ?: throw FileNotFoundException("Файл недоступний")
    }

    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(::importUri) }
    val document = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(::importUri) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val file = cameraPath?.let(::File)
        if (ok && file != null) viewModel.import(
            "Фото ${TimeText.dateTime(System.currentTimeMillis()).replace(':', '.')}.jpg",
            "image/jpeg",
        ) { file.inputStream() }
    }

    AppScreen(title = "Фото й документи", onBack = onBack) {
        Column(Modifier.fillMaxSize()) {
            Text(
                state.siteName,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            if (canOperate) Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AddButton(
                    "Галерея",
                    Modifier.weight(1f),
                ) { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                AddButton("Камера", Modifier.weight(1f)) {
                    val file = File(File(context.cacheDir, "camera").apply { mkdirs() }, "shot_${System.currentTimeMillis()}.jpg")
                    cameraPath = file.path
                    try {
                        camera.launch(FileProvider.getUriForFile(context, "${context.packageName}.files", file))
                    } catch (e: ActivityNotFoundException) {
                        cameraPath = null
                    }
                }
                AddButton("Файл", Modifier.weight(1f)) { document.launch(arrayOf("*/*")) }
            }
            Row(
                Modifier.padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                (listOf<AttachmentKind?>(null) + AttachmentKind.entries.filter { it != AttachmentKind.OTHER }).forEach { k ->
                    FilterChip(
                        selected = state.kind == k,
                        onClick = { viewModel.setKind(k) },
                        label = { Text(k?.label ?: "Усі ${state.total}") },
                    )
                }
                if (state.importing) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            }
            when {
                state.loading -> LoadingBox()
                state.items.isEmpty() -> EmptyState(
                    AppIcons.Image,
                    "Файлів немає",
                    "Додайте фото обладнання, паспорт ДГУ або акт обслуговування",
                )
                else -> LazyVerticalGrid(
                    GridCells.Adaptive(150.dp),
                    Modifier.fillMaxSize().testTag("attachments"),
                    contentPadding = PaddingValues(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(state.items, key = { it.id }) { item -> AttachmentCard(item, viewModel, onClick = { opened = item }) }
                }
            }
        }
    }
    opened?.let { item -> AttachmentDialog(item, viewModel, canOperate, onDismiss = { opened = null }) }
}

@Composable
private fun AddButton(label: String, modifier: Modifier, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = modifier, contentPadding = PaddingValues(horizontal = 8.dp)) { Text(label) }
}

@Composable
private fun AttachmentCard(item: Attachment, viewModel: DocumentsViewModel, onClick: () -> Unit) {
    val bitmap by produceState<Bitmap?>(null, item.id) { value = viewModel.preview(item, 320) }
    Card(Modifier.clickable(onClick = onClick)) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1.2f).background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            val image = bitmap
            if (image != null) Image(image.asImageBitmap(), item.title, Modifier.fillMaxSize(), Alignment.TopCenter, ContentScale.Crop)
            else Icon(
                if (item.kind == AttachmentKind.PHOTO) AppIcons.Image else AppIcons.Journal,
                null,
                Modifier.size(40.dp),
                tint = MaterialTheme.colorScheme.outline,
            )
        }
        Column(Modifier.padding(10.dp)) {
            Text(item.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "${item.kind.label} · ${formatBytes(item.sizeBytes)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun AttachmentDialog(item: Attachment, viewModel: DocumentsViewModel, canOperate: Boolean, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var page by remember { mutableIntStateOf(0) }
    val pages by produceState(1, item.id) { value = viewModel.pages(item) }
    val bitmap by produceState<Bitmap?>(null, item.id, page) { value = viewModel.preview(item, 1400, page) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val transform = rememberTransformableState { zoom, pan, _ ->
        scale = (scale * zoom).coerceIn(1f, 5f)
        offset = if (scale == 1f) Offset.Zero else offset + pan * scale
    }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDismiss) { Icon(AppIcons.Close, "Закрити") }
                    Text(
                        item.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (canOperate) IconButton(onClick = { renaming = true }) { Icon(AppIcons.Edit, "Перейменувати") }
                    IconButton(onClick = { share(context, viewModel.file(item), item.mime) }) { Icon(AppIcons.Share, "Передати") }
                    if (canOperate) IconButton(onClick = { deleting = true }) { Icon(AppIcons.Delete, "Видалити") }
                }
                Box(
                    Modifier.weight(1f).fillMaxWidth().background(Color.Black).transformable(transform),
                    contentAlignment = Alignment.Center,
                ) {
                    val image = bitmap
                    if (image != null) {
                        Image(
                            image.asImageBitmap(), item.title,
                            Modifier.fillMaxSize().graphicsLayer(
                                scaleX = scale,
                                scaleY = scale,
                                translationX = offset.x,
                                translationY = offset.y,
                            ),
                            contentScale = ContentScale.Fit,
                        )
                    } else {
                        OutlinedButton(
                            onClick = { view(context, viewModel.file(item), item.mime) }
                        ) { Text("Відкрити в іншому застосунку", color = Color.White) }
                    }
                }
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "${TimeText.dateTime(item.createdAt)} · ${formatBytes(item.sizeBytes)}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (item.note.isNotBlank()) Text(item.note, style = MaterialTheme.typography.bodyMedium)
                    }
                    if (pages > 1) {
                        TextButton(onClick = { page-- }, enabled = page > 0) { Text("‹") }
                        Text("${page + 1} / $pages")
                        TextButton(onClick = { page++ }, enabled = page < pages - 1) { Text("›") }
                    }
                }
            }
        }
    }
    if (renaming) RenameDialog(
        item,
        onConfirm = { title, note -> viewModel.rename(item, title, note); onDismiss() },
        onDismiss = { renaming = false },
    )
    if (deleting) ConfirmDialog(
        "Видалити файл?",
        "«${item.title}» буде видалено з пристрою.",
        "Видалити",
        { viewModel.delete(item); onDismiss() },
        { deleting = false },
    )
}

@Composable
private fun RenameDialog(item: Attachment, onConfirm: (String, String) -> Unit, onDismiss: () -> Unit) {
    var title by rememberSaveable { mutableStateOf(item.title) }
    var note by rememberSaveable { mutableStateOf(item.note) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Відомості про файл") },
        text = {
            Column {
                FormField("Назва", title, { title = it }, error = if (title.isBlank()) "Введіть назву" else null)
                FormField("Примітка", note, { note = it }, singleLine = false)
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(title, note) }, enabled = title.isNotBlank()) { Text("Зберегти") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Скасувати") } },
    )
}

private fun displayName(context: Context, uri: Uri): String? =
    context.contentResolver.query(
        uri,
        arrayOf(OpenableColumns.DISPLAY_NAME),
        null,
        null,
        null,
    )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }

/** Передача файлу іншому застосунку через FileProvider. */
fun share(context: Context, file: File, mime: String) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val intent = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(intent, "Передати файл"))
}

private fun view(context: Context, file: File, mime: String) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(intent, "Відкрити файл"))
}
