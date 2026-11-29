package com.example.myapplication.pw23.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.myapplication.pw23.data.AddResult
import com.example.myapplication.pw23.data.AttachmentStore
import com.example.myapplication.pw23.data.CacheStats
import com.example.myapplication.pw23.domain.Attachment
import com.example.myapplication.pw23.domain.AttachmentKind
import com.example.myapplication.pw23.domain.AttachmentQuery
import com.example.myapplication.pw23.domain.AttachmentRules
import com.example.myapplication.pw23.domain.AttachmentSort
import com.example.myapplication.pw23.domain.ENERGY_OBJECTS
import com.example.myapplication.pw23.domain.KindFilter
import com.example.myapplication.ui.common.Tone
import java.io.InputStream
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DocumentsMessage(val text: String, val tone: Tone, val undo: Attachment? = null)

data class DocumentsUiState(
    val query: AttachmentQuery = AttachmentQuery(ENERGY_OBJECTS.first().id),
    val items: List<Attachment> = emptyList(),
    val counts: Map<String, Int> = emptyMap(),
    val photos: Int = 0,
    val documents: Int = 0,
    val totalBytes: Long = 0,
    val savedBytes: Long = 0,
    val cache: CacheStats = CacheStats(),
    val message: DocumentsMessage? = null,
    val busy: Int = 0,
)

/** Опис файлу, вибраного користувачем, для передачі у ViewModel без залежності від Uri. */
class PickedFile(val name: String?, val mime: String?, val open: () -> InputStream)

/**
 * ViewModel ПЗ 23: індекс вкладень (StateFlow сховища) поєднується з вибраним об'єктом, фільтром
 * і сортуванням; імпорт кількох файлів виконується послідовно у фоні з лічильником [DocumentsUiState.busy].
 */
class DocumentsViewModel(private val store: AttachmentStore) : ViewModel() {
    private val query = MutableStateFlow(AttachmentQuery(ENERGY_OBJECTS.first().id))
    private val message = MutableStateFlow<DocumentsMessage?>(null)
    private val busy = MutableStateFlow(0)

    init {
        viewModelScope.launch { store.init() }
    }

    val uiState: StateFlow<DocumentsUiState> = combine(store.items, query, store.thumbnails.stats, message, busy) { all, q, cache, msg, working ->
        val ofObject = all.filter { it.objectId == q.objectId }
        DocumentsUiState(
            query = q,
            items = AttachmentRules.apply(all, q),
            counts = all.groupingBy { it.objectId }.eachCount(),
            photos = ofObject.count { it.kind == AttachmentKind.PHOTO },
            documents = ofObject.count { it.kind == AttachmentKind.DOCUMENT },
            totalBytes = ofObject.sumOf { it.sizeBytes },
            savedBytes = ofObject.sumOf { it.originalBytes - it.sizeBytes },
            cache = cache,
            message = msg,
            busy = working,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DocumentsUiState())

    fun selectObject(id: String) = query.update { it.copy(objectId = id) }
    fun setKind(kind: KindFilter) = query.update { it.copy(kind = kind) }
    fun setSort(sort: AttachmentSort) = query.update { if (it.sort == sort) it.copy(descending = !it.descending) else it.copy(sort = sort, descending = sort != AttachmentSort.NAME) }

    fun add(files: List<PickedFile>) {
        if (files.isEmpty()) return
        val objectId = query.value.objectId
        viewModelScope.launch {
            busy.update { it + files.size }
            val added = mutableListOf<String>()
            val problems = mutableListOf<String>()
            files.forEach { f ->
                when (val r = try { store.add(objectId, f.name, f.mime, f.open) } catch (e: Exception) { AddResult.Rejected(f.name ?: "файл", e.message ?: "помилка читання") }) {
                    is AddResult.Added -> {
                        added += r.attachment.name
                        r.warning?.let { problems += "${r.attachment.name}: $it" }
                    }
                    is AddResult.Rejected -> problems += "${r.name}: ${r.reason}"
                }
                busy.update { it - 1 }
            }
            val text = buildString {
                if (added.isNotEmpty()) append("Додано: ${added.joinToString()}")
                if (problems.isNotEmpty()) {
                    if (isNotEmpty()) append(". ")
                    append(problems.joinToString("; "))
                }
            }
            message.value = DocumentsMessage(text, when {
                added.isEmpty() -> Tone.BAD
                problems.isNotEmpty() -> Tone.WARN
                else -> Tone.GOOD
            })
        }
    }

    fun rename(id: String, name: String, onResult: (String?) -> Unit) {
        viewModelScope.launch { onResult(store.rename(id, name)) }
    }

    fun delete(id: String) {
        viewModelScope.launch {
            store.delete(id)?.let { message.value = DocumentsMessage("«${it.name}» видалено", Tone.NEUTRAL, undo = it) }
        }
    }

    fun undo() {
        val target = message.value?.undo ?: return
        viewModelScope.launch {
            store.restore(target)
            message.value = DocumentsMessage("«${target.name}» відновлено", Tone.GOOD)
        }
    }

    fun clearCache() = viewModelScope.launch { store.thumbnails.clear() }

    fun dismiss() { message.value = null }

    fun onError(text: String) { message.value = DocumentsMessage(text, Tone.BAD) }
}
