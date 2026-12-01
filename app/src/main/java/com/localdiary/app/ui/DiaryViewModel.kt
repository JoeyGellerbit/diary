package com.localdiary.app.ui

import android.app.PendingIntent
import android.content.Intent
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.localdiary.app.data.DiaryBlock
import com.localdiary.app.data.DiaryGateway
import com.localdiary.app.data.EditSession
import com.localdiary.app.sync.DriveBackupRunner
import com.localdiary.app.sync.SyncOutcome
import com.localdiary.app.sync.SyncProgress
import java.io.InputStream
import java.text.BreakIterator
import java.time.LocalDate
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class EditableBlock(
    val id: String = UUID.randomUUID().toString(),
    val value: TextFieldState = TextFieldState(),
    val imageName: String? = null,
    val imageGroupId: String? = null,
) {
    fun stored() = DiaryBlock(id, value.text.toString(), imageName, imageGroupId)
}

data class EditorState(
    val session: EditSession,
    val blocks: List<EditableBlock>,
    val revision: Long,
    val savedRevision: Long,
    val exists: Boolean,
    val editing: Boolean,
    val title: TextFieldState = TextFieldState(),
    val lastEditedAt: Long? = null,
    val saveFailed: Boolean = false,
    val imageBusy: Boolean = false,
    val closing: Boolean = false,
    val focusId: String? = null,
)

fun countBodyCharacters(blocks: List<EditableBlock>): Int =
    blocks.sumOf { block -> if (block.imageName != null) 0 else countEffectiveCharacters(block.value.text) }

internal fun countEffectiveCharacters(text: CharSequence): Int {
    val source = text.toString()
    if (source.isEmpty()) return 0
    val iterator = BreakIterator.getCharacterInstance(Locale.SIMPLIFIED_CHINESE)
    iterator.setText(source)
    var count = 0
    var start = iterator.first()
    var end = iterator.next()
    while (end != BreakIterator.DONE) {
        if (source.subSequence(start, end).any { !it.isWhitespace() }) {
            count++
        }
        start = end
        end = iterator.next()
    }
    return count
}

sealed interface BackupUiState {
    data object Idle : BackupUiState
    data class Running(val progress: SyncProgress) : BackupUiState
    data object AlreadySyncedPrompt : BackupUiState
    data class ResultDialog(val title: String, val message: String) : BackupUiState
}

private data class EditorContent(val title: String, val blocks: List<DiaryBlock>)

class DiaryViewModel(
    private val repository: DiaryGateway,
    private val backupRunner: DriveBackupRunner? = null,
    private val currentDate: () -> LocalDate = { LocalDate.now() },
) : ViewModel() {
    val summaries = repository.summaries.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val effectiveDiaryCount = repository.effectiveDiaryCount.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)
    val pendingSyncCount = repository.pendingSyncCount.stateIn(viewModelScope, SharingStarted.Eagerly, 0)
    private val _editor = mutableStateOf<EditorState?>(null)
    val editor: State<EditorState?> = _editor
    private val _today = MutableStateFlow(currentDate())
    val today = _today.asStateFlow()
    val loading = MutableStateFlow(false)
    val notice = MutableStateFlow<String?>(null)
    private val _backupState = MutableStateFlow<BackupUiState>(BackupUiState.Idle)
    val backupState = _backupState.asStateFlow()
    private val saves = Channel<Unit>(Channel.CONFLATED)
    private val saveMutex = Mutex()
    private var importJob: Job? = null
    private var syncJob: Job? = null
    private var insertionAnchor: Pair<String, Int>? = null
    private var activeTextId: String? = null
    private var recordedContent: EditorContent? = null

    init {
        viewModelScope.launch {
            snapshotFlow { _editor.value?.let(::content) }.collect { recordInputChanges() }
        }
        viewModelScope.launch {
            for (ignored in saves) {
                delay(300)
                flush()
            }
        }
    }

    fun openToday() = open(currentDate())

    fun requestBackup(launchResolution: suspend (PendingIntent) -> Intent?) {
        if (syncJob?.isActive == true || _backupState.value is BackupUiState.Running) return
        if (pendingSyncCount.value <= 0) {
            _backupState.value = BackupUiState.AlreadySyncedPrompt
            return
        }
        startSync(resetAll = false, launchResolution = launchResolution)
    }

    fun forceFullBackup(launchResolution: suspend (PendingIntent) -> Intent?) {
        if (syncJob?.isActive == true || _backupState.value is BackupUiState.Running) return
        startSync(resetAll = true, launchResolution = launchResolution)
    }

    private fun startSync(resetAll: Boolean, launchResolution: suspend (PendingIntent) -> Intent?) {
        val runner = backupRunner ?: return
        _backupState.value = BackupUiState.Running(SyncProgress.Authorizing)
        syncJob = viewModelScope.launch {
            try {
                if (resetAll) {
                    repository.resetAllForFullBackup()
                }
                val outcome = runner.sync(launchResolution) { progress ->
                    _backupState.value = BackupUiState.Running(progress)
                }
                _backupState.value = when (outcome) {
                    is SyncOutcome.Success -> BackupUiState.ResultDialog(
                        title = "备份完成",
                        message = if (outcome.syncedDiaries == 0) {
                            "所有日记已是最新备份状态。"
                        } else {
                            "已成功备份 ${outcome.syncedDiaries} 篇日记" +
                                if (outcome.syncedImages > 0) "及 ${outcome.syncedImages} 张图片。" else "。"
                        },
                    )
                    is SyncOutcome.PartialSuccess -> BackupUiState.ResultDialog(
                        title = "部分备份完成",
                        message = "已成功备份 ${outcome.syncedDiaries} 篇，${outcome.failedDiaries} 篇失败：\n${outcome.errorSummary}",
                    )
                    is SyncOutcome.Failed -> BackupUiState.ResultDialog(
                        title = "备份未完成",
                        message = buildString {
                            if (outcome.syncedDiaries > 0) {
                                append("已完成 ${outcome.syncedDiaries} 篇日记的备份并保存进度。\n\n")
                            }
                            append(outcome.reason)
                        },
                    )
                }
            } catch (error: CancellationException) {
                if (_backupState.value is BackupUiState.Running) {
                    _backupState.value = BackupUiState.ResultDialog("备份已取消", "已完成条目的同步状态已保留。")
                }
                throw error
            } finally {
                syncJob = null
            }
        }
    }

    fun cancelBackup() {
        syncJob?.cancel()
        syncJob = null
        _backupState.value = BackupUiState.ResultDialog("备份已取消", "已完成的图片和日记同步状态已保留，未完成条目可稍后继续同步。")
    }

    fun dismissBackupDialog() {
        if (_backupState.value !is BackupUiState.Running) {
            _backupState.value = BackupUiState.Idle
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
                val state = EditorState(opened.session, blocks, opened.revision, opened.revision,
                    opened.exists, !opened.exists, title = TextFieldState(opened.title, TextRange.Zero),
                    lastEditedAt = opened.lastEditedAt,
                    focusId = if (opened.exists) null else blocks.first().id)
                recordedContent = content(state)
                _editor.value = state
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
            if (current.session.day != today.value || current.closing || current.imageBusy) return
            _editor.value = current.copy(editing = true, focusId = current.blocks.lastOrNull { it.imageName == null }?.id)
        }
    }

    fun refreshDate() {
        recordInputChanges()
        _today.value = currentDate()
        val current = _editor.value ?: return
        if (current.editing && current.session.day != today.value) {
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
        current.title.edit {
            replace(0, length, value.text)
            selection = value.selection
        }
        recordInputChanges()
    }

    fun changeText(id: String, value: TextFieldValue) {
        val current = editableState() ?: return
        val block = current.blocks.firstOrNull { it.id == id && it.imageName == null } ?: return
        block.value.edit {
            replace(0, length, value.text)
            selection = value.selection
        }
        recordInputChanges()
    }

    fun isInputAllowed(): Boolean = _editor.value?.let {
        it.editing && !it.closing && !it.imageBusy && it.session.day == currentDate()
    } == true

    private fun content(state: EditorState) = EditorContent(state.title.text.toString(), state.blocks.map { it.stored() })

    private fun recordInputChanges() {
        val current = _editor.value ?: return
        val latest = content(current)
        if (latest == recordedContent) return
        recordedContent = latest
        _editor.value = current.copy(revision = current.revision + 1, saveFailed = false)
        saves.trySend(Unit)
    }

    suspend fun flush(): Boolean = saveMutex.withLock {
        while (true) {
            // Capture input even when leaving before the snapshot observer has run.
            recordInputChanges()
            val snapshot = _editor.value ?: return@withLock true
            if (snapshot.savedRevision >= snapshot.revision) return@withLock true
            try {
                val result = repository.save(snapshot.session, snapshot.blocks.map { it.stored() }, snapshot.revision,
                    snapshot.title.text.toString())
                val latest = _editor.value
                if (latest?.session != snapshot.session) return@withLock true
                _editor.value = latest.copy(savedRevision = result.revision, exists = result.exists,
                    lastEditedAt = result.lastEditedAt, saveFailed = false)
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
        recordInputChanges()
        val current = _editor.value ?: return
        if (current.closing || current.imageBusy) return
        _editor.value = current.copy(closing = true)
        viewModelScope.launch {
            val success = flush()
            _editor.value?.let { _editor.value = it.copy(closing = false, editing = if (success) false else it.editing) }
        }
    }

    fun back() {
        recordInputChanges()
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
            val importedNames = mutableListOf<String>()
            try {
                val groupId = UUID.randomUUID().toString()
                val imported = sources.map { source ->
                    val name = repository.importImage(current.session, source)
                    importedNames += name
                    EditableBlock(imageName = name, imageGroupId = groupId)
                }
                refreshDate()
                val latest = _editor.value?.takeIf { it.session == current.session }
                if (latest == null) {
                    withContext(NonCancellable) { repository.releasePendingImages(current.session, importedNames) }
                    return@launch
                }
                val index = latest.blocks.indexOfFirst { it.id == anchor?.first && it.imageName == null }
                val result = latest.blocks.toMutableList()
                val trailing: EditableBlock
                if (index >= 0) {
                    val text = result[index]
                    val offset = anchor!!.second.coerceIn(0, text.value.text.length)
                    trailing = EditableBlock(value = TextFieldState(text.value.text.substring(offset), TextRange.Zero))
                    result[index] = text.copy(value = TextFieldState(text.value.text.substring(0, offset), TextRange.Zero))
                    result.addAll(index + 1, imported + trailing)
                } else {
                    trailing = EditableBlock()
                    result.addAll(imported + trailing)
                }
                _editor.value = latest.copy(blocks = result,
                    imageBusy = false, saveFailed = false, focusId = if (latest.editing) trailing.id else null)
                recordInputChanges()
                activeTextId = if (latest.editing) trailing.id else null
                flush()
            } catch (error: Exception) {
                withContext(NonCancellable) { repository.releasePendingImages(current.session, importedNames) }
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
        _editor.value = current.copy(blocks = blocks)
        recordInputChanges()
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
                result += previous.copy(value = TextFieldState(previous.value.text.toString() + block.text, TextRange(previous.value.text.length)))
            } else result += EditableBlock(block.id, TextFieldState(block.text, TextRange.Zero))
        }
        if (result.isEmpty() || result.last().imageName != null) result += EditableBlock()
        return result
    }
}
