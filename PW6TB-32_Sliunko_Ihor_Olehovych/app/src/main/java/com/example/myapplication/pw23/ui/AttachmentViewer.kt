package com.example.myapplication.pw23.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.myapplication.pw23.data.AttachmentStore
import com.example.myapplication.pw23.data.DocxPreview
import com.example.myapplication.pw23.domain.Attachment
import com.example.myapplication.pw23.domain.AttachmentKind
import com.example.myapplication.pw23.domain.FileType
import com.example.myapplication.ui.common.formatBytes

/**
 * Перегляд усередині застосунку: фото з масштабуванням щипком (×1…×5), сторінки PDF через PdfRenderer,
 * текст DOCX; для XLSX і повноцінного редагування — відкриття в зовнішньому застосунку.
 */
@Composable
fun AttachmentViewer(a: Attachment, store: AttachmentStore, onDismiss: () -> Unit, onExternal: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().testTag("viewer"), color = MaterialTheme.colorScheme.surface) {
            Column {
                Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                        Text(a.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val original = if (a.originalBytes != a.sizeBytes) " (оригінал ${formatBytes(a.originalBytes)})" else ""
                        Text("${a.type.label} · ${formatBytes(a.sizeBytes)}$original", style = MaterialTheme.typography.labelMedium)
                    }
                    TextButton(onClick = onExternal) { Text("Відкрити в…") }
                    TextButton(onClick = onDismiss, modifier = Modifier.testTag("viewer_close")) { Text("Закрити") }
                }
                val background = if (a.kind == AttachmentKind.PHOTO) Color.Black else MaterialTheme.colorScheme.surfaceVariant
                Box(Modifier.weight(1f).fillMaxWidth().background(background), contentAlignment = Alignment.TopCenter) {
                    when {
                        a.kind == AttachmentKind.PHOTO -> ZoomableImage(a, store)
                        a.type == FileType.PDF -> PdfPages(a, store)
                        a.type == FileType.DOCX -> DocxText(a, store)
                        else -> Text("Попередній перегляд ${a.type.label} недоступний — відкрийте файл у застосунку для таблиць", Modifier.padding(24.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun ZoomableImage(a: Attachment, store: AttachmentStore) {
    val width = screenWidthPx()
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    LaunchedEffect(a.id) { bitmap = store.image(a, width * 2) }
    val bmp = bitmap
    if (bmp == null) {
        CircularProgressIndicator(Modifier.padding(48.dp))
        return
    }
    Image(
        bmp.asImageBitmap(),
        contentDescription = a.name,
        contentScale = ContentScale.Fit,
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, zoom, _ ->
                    scale = (scale * zoom).coerceIn(1f, 5f)
                    offset = if (scale == 1f) Offset.Zero else offset + pan
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = {
                    scale = if (scale > 1f) 1f else 2.5f
                    offset = Offset.Zero
                })
            }
            .graphicsLayer(scaleX = scale, scaleY = scale, translationX = offset.x, translationY = offset.y),
    )
}

@Composable
private fun PdfPages(a: Attachment, store: AttachmentStore) {
    val width = screenWidthPx()
    var page by remember { mutableIntStateOf(0) }
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    // Сторінка рендериться у фоні лише тоді, коли її відкривають: великий PDF не займає пам'ять цілком
    LaunchedEffect(a.id, page) {
        bitmap = null
        bitmap = runCatching { store.renderPdf(a, page, width) }.onFailure { error = it.message }.getOrNull()
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { page-- }, enabled = page > 0) { Text("◀") }
            Text("Сторінка ${page + 1} з ${a.pages}", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            OutlinedButton(onClick = { page++ }, enabled = page < a.pages - 1, modifier = Modifier.testTag("pdf_next")) { Text("▶") }
        }
        val bmp = bitmap
        when {
            error != null -> Text("Не вдалося відкрити сторінку: $error", Modifier.padding(16.dp))
            bmp == null -> CircularProgressIndicator(Modifier.padding(48.dp))
            else -> Image(bmp.asImageBitmap(), contentDescription = "Сторінка ${page + 1}", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().padding(8.dp))
        }
    }
}

@Composable
private fun DocxText(a: Attachment, store: AttachmentStore) {
    var preview by remember { mutableStateOf<DocxPreview?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(a.id) { preview = runCatching { store.docx(a) }.onFailure { error = it.message }.getOrNull() }
    val p = preview
    when {
        error != null -> Text("Не вдалося прочитати документ: $error", Modifier.padding(16.dp))
        p == null -> CircularProgressIndicator(Modifier.padding(48.dp))
        else -> LazyColumn(Modifier.fillMaxSize().background(Color.White).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Text(p.title ?: a.name, style = MaterialTheme.typography.titleLarge, color = Color.Black, fontWeight = FontWeight.Bold)
                Text("Абзаців: ${p.paragraphs.size} · слів: ${p.words}", style = MaterialTheme.typography.labelMedium, color = Color.DarkGray)
            }
            items(p.paragraphs) { Text(it, color = Color.Black, style = MaterialTheme.typography.bodyMedium) }
        }
    }
}
