package ua.kpi.tv32.reservecontrol.feature.documents

import android.graphics.Bitmap
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import ua.kpi.tv32.reservecontrol.data.files.AttachmentFiles
import ua.kpi.tv32.reservecontrol.domain.model.Attachment
import ua.kpi.tv32.reservecontrol.domain.model.AttachmentKind
import ua.kpi.tv32.reservecontrol.domain.repository.AttachmentRepository
import ua.kpi.tv32.reservecontrol.domain.repository.SiteRepository
import ua.kpi.tv32.reservecontrol.ui.common.MessageViewModel
import java.io.InputStream

data class DocumentsUiState(
    val loading: Boolean = true,
    val siteName: String = "",
    val items: List<Attachment> = emptyList(),
    val kind: AttachmentKind? = null,
    val total: Int = 0,
    val importing: Boolean = false,
)

class DocumentsViewModel(
    private val siteId: String,
    private val repository: AttachmentRepository,
    sites: SiteRepository,
    private val files: AttachmentFiles,
) : MessageViewModel() {
    private val kind = MutableStateFlow<AttachmentKind?>(null)
    private val importing = MutableStateFlow(false)

    val state: StateFlow<DocumentsUiState> = combine(
        repository.attachments(siteId),
        sites.site(siteId),
        kind,
        importing,
    ) { all, site, k, busy ->
        DocumentsUiState(false, site?.facility?.name.orEmpty(), all.filter { k == null || it.kind == k }, k, all.size, busy)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DocumentsUiState())

    fun setKind(value: AttachmentKind?) { kind.value = value }

    fun import(name: String?, mime: String?, open: () -> InputStream) {
        importing.value = true
        launchSafely {
            val attachment = files.import(siteId, name, mime, open)
            repository.add(attachment)
            notify("Додано «${attachment.title}»")
        }.invokeOnCompletion { importing.value = false }
    }

    fun rename(item: Attachment, title: String, note: String) = launchSafely {
        repository.update(item.copy(title = title.trim().ifEmpty { item.title }, note = note.trim()))
    }

    fun delete(item: Attachment) = launchSafely {
        repository.delete(item)
        files.delete(item)
        notify("Файл «${item.title}» видалено")
    }

    suspend fun preview(item: Attachment, side: Int, page: Int = 0): Bitmap? = runCatching { files.preview(item, side, page) }.getOrNull()

    suspend fun pages(item: Attachment): Int = files.pageCount(item)

    fun file(item: Attachment) = files.file(item)
}
