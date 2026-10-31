package com.localdiary.app.ui

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.localdiary.app.data.DiaryBlock
import com.localdiary.app.data.DiaryGateway
import com.localdiary.app.data.EditSession
import java.io.InputStream
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class EditableBlock(
    val id: String = UUID.randomUUID().toString(),
    val value: TextFieldValue = TextFieldValue(),
    val imageName: String? = null,
    val imageGroupId: String? = null,
) {
    fun stored() = DiaryBlock(id, value.text, imageName, imageGroupId)
}

data class EditorState(
    val session: EditSession,
    val blocks: List<EditableBlock>,
    val revision: Long,
    val savedRevision: Long,
    val exists: Boolean,
    val editing: Boolean,
    val title: TextFieldValue = TextFieldValue(),
    val saveFailed: Boolean = false,
    val imageBusy: Boolean = false,
    val closing: Boolean = false,
    val focusId: String? = null,
    val importedForCorrection: Boolean = false,
) {
    fun canEdit(today: LocalDate) = session.day == today || (exists && importedForCorrection)
}

data class LegacyImportNotice(val message: String, val failed: Boolean = false)

class DiaryViewModel(private val repository: DiaryGateway, private val currentDate: () -> LocalDate = { LocalDate.now() }) : ViewModel() {
    val summaries = repository.summaries.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    private val _editor = MutableStateFlow<EditorState?>(null)
    val editor = _editor.asStateFlow()
    private val _today = MutableStateFlow(currentDate())
    val today = _today.asStateFlow()
    val loading = MutableStateFlow(false)
    val notice = MutableStateFlow<String?>(null)
    val legacyImportNotice = MutableStateFlow<LegacyImportNotice?>(null)
    private var legacyImportFinished = false
    private val saves = Channel<Unit>(Channel.CONFLATED)
    private val saveMutex = Mutex()
    private var importJob: Job? = null
    private var insertionAnchor: Pair<String, Int>? = null
    private var activeTextId: String? = null

    init {
        viewModelScope.launch {
            for (ignored in saves) {
                delay(300)
                flush()
            }
        }
    }

    fun openToday() = open(currentDate())

    fun importLegacyDiaries() {
        if (legacyImportFinished || loading.value || _editor.value != null) return
        loading.value = true
        legacyImportNotice.value = null
        viewModelScope.launch {
            try {
                val result = repository.importLegacyDiaries()
                legacyImportFinished = true
                if (result.imported > 0 || result.conflicts.isNotEmpty()) {
                    legacyImportNotice.value = LegacyImportNotice(buildString {
                        append("已导入 ${result.imported} 篇旧日记，可按原日期查找。此次导入的日记暂时可编辑和补充图片。")
                        if (result.conflicts.isNotEmpty()) {
                            append("\n\n以下日期已有日记，已保留手机原记录，未导入：\n")
                            append(result.conflicts.joinToString("、"))
                        }
                    })
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                legacyImportNotice.value = LegacyImportNotice(
                    "旧日记尚未导入，手机原记录未覆盖。请检查可用空间后重试。\n错误类型：${error.javaClass.simpleName}", true)
            } finally { loading.value = false }
        }
    }

    fun open(day: LocalDate) {
        if (loading.value || _editor.value != null) return
        loading.value = true
        viewModelScope.launch {
            try {
                val opened = repository.open(day)
                refreshDate()
                if (!opened.exists && day != today.value) {
                    repository.close(opened.session)
                    notice.value = "只能新建今天的日记。"
                    return@launch
                }
                val blocks = editable(opened.blocks)
                _editor.value = EditorState(opened.session, blocks, opened.revision, opened.revision,
                    opened.exists, !opened.exists, title = TextFieldValue(opened.title),
                    focusId = if (opened.exists) null else blocks.first().id,
                    importedForCorrection = opened.importedForCorrection)
                activeTextId = null
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                notice.value = "日记暂时无法打开，请检查手机存储空间后重试。"
            } finally { loading.value = false }
        }
    }

    fun edit() {
        refreshDate()
        _editor.value?.let { current ->
            if (!current.canEdit(today.value) || current.closing || current.imageBusy) return
            _editor.value = current.copy(editing = true, focusId = current.blocks.lastOrNull { it.imageName == null }?.id)
        }
    }

    fun refreshDate() {
        _today.value = currentDate()
        val current = _editor.value ?: return
        if (current.editing && !current.canEdit(today.value)) {
            _editor.value = current.copy(editing = false, focusId = null)
            activeTextId = null
            insertionAnchor = null
            saves.trySend(Unit)
        }
    }

    private fun editableState(): EditorState? {
        refreshDate()
        return _editor.value?.takeIf { it.editing && !it.closing }
    }

    fun focused(id: String?) { activeTextId = id }

    fun focusHandled(id: String) {
        _editor.value?.takeIf { it.focusId == id }?.let { _editor.value = it.copy(focusId = null) }
    }

    fun changeTitle(value: TextFieldValue) {
        val current = editableState() ?: return
        val changed = current.title.text != value.text
        _editor.value = current.copy(title = value,
            revision = current.revision + if (changed) 1 else 0,
            saveFailed = if (changed) false else current.saveFailed)
        if (changed) saves.trySend(Unit)
    }

    fun changeText(id: String, value: TextFieldValue) {
        val current = editableState() ?: return
        val old = current.blocks.firstOrNull { it.id == id && it.imageName == null } ?: return
        val changed = old.value.text != value.text
        _editor.value = current.copy(
            blocks = current.blocks.map { if (it.id == id) it.copy(value = value) else it },
            revision = current.revision + if (changed) 1 else 0,
            saveFailed = if (changed) false else current.saveFailed,
        )
        if (changed) saves.trySend(Unit)
    }

    suspend fun flush(): Boolean = saveMutex.withLock {
        while (true) {
            val snapshot = _editor.value ?: return@withLock true
            if (snapshot.savedRevision >= snapshot.revision) return@withLock true
            try {
                val result = repository.save(snapshot.session, snapshot.blocks.map { it.stored() }, snapshot.revision,
                    snapshot.title.text)
                val latest = _editor.value
                if (latest?.session != snapshot.session) return@withLock true
                _editor.value = latest.copy(savedRevision = result.revision, exists = result.exists, saveFailed = false)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                _editor.value?.takeIf { it.session == snapshot.session }?.let { _editor.value = it.copy(saveFailed = true) }
                return@withLock false
            }
        }
        @Suppress("UNREACHABLE_CODE")
        false
    }

    fun saveInBackground() { viewModelScope.launch { flush() } }

    fun retry() {
        _editor.value?.let { _editor.value = it.copy(saveFailed = false) }
        saveInBackground()
    }

    fun finishEditing() {
        val current = _editor.value ?: return
        if (current.closing || current.imageBusy) return
        _editor.value = current.copy(closing = true)
        viewModelScope.launch {
            val success = flush()
            _editor.value?.let { _editor.value = it.copy(closing = false, editing = if (success) false else it.editing) }
        }
    }

    fun back() {
        val current = _editor.value ?: return
        if (current.closing) return
        _editor.value = current.copy(closing = true)
        viewModelScope.launch {
            importJob?.join()
            if (!flush()) {
                _editor.value?.let { _editor.value = it.copy(closing = false) }
                return@launch
            }
            saveMutex.withLock {
                try {
                    repository.close(current.session)
                    _editor.value = null
                    insertionAnchor = null
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    _editor.value?.let { _editor.value = it.copy(closing = false) }
                    notice.value = "暂时无法结束编辑，请重试。"
                }
            }
        }
    }

    fun prepareImport(launchPicker: () -> Unit) {
        val current = editableState() ?: return
        if (current.imageBusy) return
        insertionAnchor = current.blocks.firstOrNull { it.id == activeTextId }?.let { it.id to it.value.selection.max }
        viewModelScope.launch { if (flush() && editableState()?.session == current.session) launchPicker() }
    }

    fun cancelImport() { insertionAnchor = null }

    fun importImage(openSource: () -> InputStream) = importImages(listOf(openSource))

    fun importImages(sources: List<() -> InputStream>) {
        val current = editableState() ?: return
        if (current.imageBusy) return
        if (sources.size !in 1..4) {
            insertionAnchor = null
            notice.value = "每次请选择 1～4 张图片。"
            return
        }
        val anchor = insertionAnchor
        insertionAnchor = null
        _editor.value = current.copy(imageBusy = true)
        importJob = viewModelScope.launch {
            try {
                val groupId = UUID.randomUUID().toString()
                val imported = sources.map { source ->
                    EditableBlock(imageName = repository.importImage(current.session, source), imageGroupId = groupId)
                }
                refreshDate()
                val latest = _editor.value?.takeIf { it.session == current.session } ?: return@launch
                val index = latest.blocks.indexOfFirst { it.id == anchor?.first && it.imageName == null }
                val result = latest.blocks.toMutableList()
                val trailing: EditableBlock
                if (index >= 0) {
                    val text = result[index]
                    val offset = anchor!!.second.coerceIn(0, text.value.text.length)
                    trailing = EditableBlock(value = TextFieldValue(text.value.text.substring(offset)))
                    result[index] = text.copy(value = TextFieldValue(text.value.text.substring(0, offset)))
                    result.addAll(index + 1, imported + trailing)
                } else {
                    trailing = EditableBlock()
                    result.addAll(imported + trailing)
                }
                _editor.value = latest.copy(blocks = result, revision = latest.revision + 1,
                    imageBusy = false, saveFailed = false, focusId = if (latest.editing) trailing.id else null)
                activeTextId = if (latest.editing) trailing.id else null
                flush()
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                _editor.value?.takeIf { it.session == current.session }?.let { _editor.value = it.copy(imageBusy = false) }
                notice.value = "本批图片未插入。请选择可读取的 JPEG、PNG 或静态 WebP，并检查手机可用空间后重试。"
            }
        }
    }

    fun removeImage(id: String) {
        val current = editableState() ?: return
        if (current.imageBusy) return
        if (current.blocks.none { it.id == id && it.imageName != null }) return
        val blocks = editable(current.blocks.filterNot { it.id == id }.map { it.stored() })
        _editor.value = current.copy(blocks = blocks, revision = current.revision + 1, saveFailed = false)
        saves.trySend(Unit)
    }

    fun delete() {
        val current = _editor.value ?: return
        if (current.closing) return
        _editor.value = current.copy(closing = true)
        viewModelScope.launch {
            importJob?.join()
            saveMutex.withLock {
                try {
                    repository.delete(current.session)
                    _editor.value = null
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    _editor.value?.let { _editor.value = it.copy(closing = false) }
                    notice.value = "删除失败，原日记已保留，请重试。"
                }
            }
        }
    }

    private fun editable(blocks: List<DiaryBlock>): List<EditableBlock> {
        val result = mutableListOf<EditableBlock>()
        blocks.forEach { block ->
            if (block.imageName != null) {
                val previous = result.lastOrNull()
                if (previous == null || (previous.imageName != null &&
                        (block.imageGroupId == null || previous.imageGroupId != block.imageGroupId))) result += EditableBlock()
                result += EditableBlock(block.id, imageName = block.imageName, imageGroupId = block.imageGroupId)
            } else if (result.lastOrNull()?.imageName == null && result.isNotEmpty()) {
                val previous = result.removeAt(result.lastIndex)
                result += previous.copy(value = TextFieldValue(previous.value.text + block.text, TextRange(previous.value.text.length)))
            } else result += EditableBlock(block.id, TextFieldValue(block.text))
        }
        if (result.isEmpty() || result.last().imageName != null) result += EditableBlock()
        return result
    }
}
