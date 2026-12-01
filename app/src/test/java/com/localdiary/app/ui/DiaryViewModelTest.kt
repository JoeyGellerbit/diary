package com.localdiary.app.ui

import android.app.PendingIntent
import android.content.Intent
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.localdiary.app.data.*
import com.localdiary.app.sync.DriveBackupRunner
import com.localdiary.app.sync.SyncOutcome
import com.localdiary.app.sync.SyncProgress
import java.io.InputStream
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DiaryViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private lateinit var gateway: FakeDiary
    private lateinit var viewModel: DiaryViewModel
    private val day = LocalDate.of(2026, 10, 22)
    private var today = day

    @Before fun setUp() {
        Dispatchers.setMain(dispatcher)
        gateway = FakeDiary()
        today = day
        viewModel = DiaryViewModel(gateway) { today }
    }
    @After fun tearDown() { Dispatchers.resetMain() }

    @Test fun delayedEarlierSaveNeverConfirmsOrOverwritesLaterText() = runTest(dispatcher) {
        viewModel.open(day); runCurrent()
        val id = viewModel.editor.value!!.blocks.single().id
        gateway.saveDelay = 600
        viewModel.changeText(id, TextFieldValue("甲"))
        advanceTimeBy(301); runCurrent()
        viewModel.editor.value!!.blocks.single().value.edit { replace(0, length, "乙") }
        advanceTimeBy(601); runCurrent()
        assertTrue(viewModel.editor.value!!.revision > viewModel.editor.value!!.savedRevision)
        advanceUntilIdle()
        assertEquals("乙", gateway.blocks.single().text)
        assertEquals(viewModel.editor.value!!.revision, viewModel.editor.value!!.savedRevision)
    }

    @Test fun titleAndTextShareLatestRevisionAndTitleSelectionDoesNotResave() = runTest(dispatcher) {
        viewModel.open(day); runCurrent()
        val id = viewModel.editor.value!!.blocks.single().id
        gateway.saveDelay = 600
        viewModel.changeTitle(TextFieldValue("甲"))
        advanceTimeBy(301); runCurrent()
        viewModel.editor.value!!.title.edit { replace(0, length, "中文标题"); selection = TextRange(4) }
        viewModel.changeText(id, TextFieldValue("共同保存的正文"))
        advanceTimeBy(601); runCurrent()
        assertTrue(viewModel.editor.value!!.revision > viewModel.editor.value!!.savedRevision)
        advanceUntilIdle()
        assertEquals("中文标题", gateway.title)
        assertEquals("共同保存的正文", gateway.blocks.single().text)
        val count = gateway.saveCount
        viewModel.editor.value!!.title.edit { selection = TextRange(2) }
        advanceUntilIdle()
        assertEquals(count, gateway.saveCount)
        assertEquals(TextRange(2), viewModel.editor.value!!.title.selection)
    }

    @Test fun titleOnlyImmediateBackFailureKeepsInputAndRetryRestoresIt() = runTest(dispatcher) {
        viewModel.open(day); runCurrent()
        gateway.failSave = true
        viewModel.changeTitle(TextFieldValue("保留的标题"))
        viewModel.back(); advanceUntilIdle()
        assertEquals("保留的标题", viewModel.editor.value!!.title.text.toString())
        assertTrue(viewModel.editor.value!!.saveFailed)
        assertFalse(gateway.closed)
        gateway.failSave = false
        viewModel.retry(); advanceUntilIdle()
        viewModel.back(); advanceUntilIdle()
        assertNull(viewModel.editor.value)
        viewModel.open(day); advanceUntilIdle()
        assertEquals("保留的标题", viewModel.editor.value!!.title.text.toString())
    }

    @Test fun immediateBackFlushesAndSaveFailureKeepsTheEditorOpen() = runTest(dispatcher) {
        viewModel.open(day); runCurrent()
        val id = viewModel.editor.value!!.blocks.single().id
        gateway.failSave = true
        viewModel.changeText(id, TextFieldValue("没有丢失的输入"))
        viewModel.back(); advanceUntilIdle()
        assertEquals("没有丢失的输入", viewModel.editor.value!!.blocks.single().value.text.toString())
        assertTrue(viewModel.editor.value!!.saveFailed)
        assertFalse(gateway.closed)
        gateway.failSave = false
        viewModel.back(); advanceUntilIdle()
        assertNull(viewModel.editor.value)
        assertEquals("没有丢失的输入", gateway.blocks.single().text)
        assertTrue(gateway.closed)
    }

    @Test fun selectionUpdatesDoNotStartAnotherSave() = runTest(dispatcher) {
        viewModel.open(day); runCurrent()
        val id = viewModel.editor.value!!.blocks.single().id
        viewModel.changeText(id, TextFieldValue("中文", TextRange(2)))
        advanceUntilIdle()
        val count = gateway.saveCount
        viewModel.editor.value!!.blocks.single().value.edit { selection = TextRange(1) }
        advanceUntilIdle()
        assertEquals(count, gateway.saveCount)
        assertEquals(TextRange(1), viewModel.editor.value!!.blocks.single().value.selection)
    }

    @Test fun leavingBeforeInputObserverRunsFlushesTheLiveTextStates() = runTest(dispatcher) {
        viewModel.open(day); runCurrent()
        viewModel.editor.value!!.title.edit { append("即时标题") }
        viewModel.editor.value!!.blocks.single().value.edit { append("刚确认的语音正文") }
        viewModel.back()
        advanceUntilIdle()
        assertNull(viewModel.editor.value)
        assertEquals("即时标题", gateway.title)
        assertEquals("刚确认的语音正文", gateway.blocks.single().text)
    }

    @Test fun cursorImageInsertionPreservesBothTextHalvesAndSupportsContinuedTyping() = runTest(dispatcher) {
        viewModel.open(day); runCurrent()
        val id = viewModel.editor.value!!.blocks.single().id
        viewModel.changeText(id, TextFieldValue("上午散步下午读书", TextRange(4)))
        viewModel.focused(id)
        var pickerOpened = false
        viewModel.prepareImport { pickerOpened = true }; advanceUntilIdle()
        assertTrue(pickerOpened)
        viewModel.importImage { error("fake gateway does not open the source") }; advanceUntilIdle()
        assertEquals(listOf("上午散步", "", "下午读书"), gateway.blocks.map { it.text })
        assertEquals("fake-image-1", gateway.blocks[1].imageName)
        val trailing = viewModel.editor.value!!.blocks.last().id
        viewModel.changeText(trailing, TextFieldValue("下午读书，天气很好。")); advanceUntilIdle()
        assertEquals("下午读书，天气很好。", gateway.blocks.last().text)
    }

    @Test fun deleteDoesNotLetAnAlreadyScheduledAutosaveRecreateTheEntry() = runTest(dispatcher) {
        viewModel.open(day); runCurrent()
        val id = viewModel.editor.value!!.blocks.single().id
        viewModel.changeText(id, TextFieldValue("待保存"))
        viewModel.delete(); advanceUntilIdle()
        assertTrue(gateway.deleted)
        assertTrue(gateway.blocks.isEmpty())
        assertNull(viewModel.editor.value)
    }

    @Test fun failedDeleteKeepsInputAndAllowsRetry() = runTest(dispatcher) {
        viewModel.open(day); runCurrent()
        val id = viewModel.editor.value!!.blocks.single().id
        viewModel.changeText(id, TextFieldValue("仍可访问的内容")); advanceUntilIdle()
        gateway.failDelete = true
        viewModel.delete(); advanceUntilIdle()
        assertEquals("仍可访问的内容", viewModel.editor.value!!.blocks.single().value.text.toString())
        assertFalse(viewModel.editor.value!!.closing)
        assertNotNull(viewModel.notice.value)
        gateway.failDelete = false
        viewModel.delete(); advanceUntilIdle()
        assertNull(viewModel.editor.value)
    }

    @Test fun selectionEndInsertionAndImageRemovalPreserveText() = runTest(dispatcher) {
        viewModel.open(day); runCurrent()
        val id = viewModel.editor.value!!.blocks.single().id
        viewModel.changeText(id, TextFieldValue("中文\n表情🌿继续", TextRange(0, 3)))
        viewModel.focused(id)
        viewModel.prepareImport {}; advanceUntilIdle()
        viewModel.importImage { error("unused") }; advanceUntilIdle()
        assertEquals("中文\n", gateway.blocks.first().text)
        assertEquals("表情🌿继续", gateway.blocks.last().text)
        val trailing = viewModel.editor.value!!.blocks.last()
        trailing.value.edit { selection = TextRange(0, 2) }
        advanceUntilIdle()
        assertEquals(TextRange(0, 2), viewModel.editor.value!!.blocks.last().value.selection)
        val imageId = viewModel.editor.value!!.blocks.first { it.imageName != null }.id
        viewModel.removeImage(imageId); advanceUntilIdle()
        assertEquals("中文\n表情🌿继续", gateway.blocks.single().text)
    }

    @Test fun canceledSelectionAndFailedImportAllowReselectionAtTheNewCursor() = runTest(dispatcher) {
        viewModel.open(day); runCurrent()
        val id = viewModel.editor.value!!.blocks.single().id
        viewModel.changeText(id, TextFieldValue("前文后文", TextRange(1)))
        viewModel.focused(id)
        viewModel.prepareImport {}; advanceUntilIdle()
        viewModel.cancelImport()
        assertEquals("前文后文", gateway.blocks.single().text)
        gateway.failImport = true
        viewModel.prepareImport {}; advanceUntilIdle()
        viewModel.importImage { error("unused") }; advanceUntilIdle()
        assertEquals("前文后文", gateway.blocks.single().text)
        assertFalse(viewModel.editor.value!!.imageBusy)
        assertNotNull(viewModel.notice.value)
        gateway.failImport = false
        viewModel.changeText(id, TextFieldValue("前文后文", TextRange(2)))
        viewModel.prepareImport {}; advanceUntilIdle()
        viewModel.importImage { error("unused") }; advanceUntilIdle()
        assertEquals(listOf("前文", "", "后文"), gateway.blocks.map { it.text })
    }

    @Test fun batchInsertionAndReopenKeepSeparateGroupsAndText() = runTest(dispatcher) {
        viewModel.open(day); runCurrent()
        val text = viewModel.editor.value!!.blocks.single().id
        viewModel.changeText(text, TextFieldValue("前文后文", TextRange(2)))
        viewModel.focused(text)
        viewModel.prepareImport {}; advanceUntilIdle()
        viewModel.importImages(List(4) { { error("unused") } }); advanceUntilIdle()
        val first = gateway.blocks.filter { it.imageName != null }
        assertEquals(4, first.size)
        assertEquals(1, first.map { it.imageGroupId }.distinct().size)
        assertNotNull(first.first().imageGroupId)
        assertEquals(listOf("前文", "后文"), gateway.blocks.filter { it.imageName == null }.map { it.text })
        viewModel.focused(null)
        viewModel.prepareImport {}; advanceUntilIdle()
        viewModel.importImages(List(3) { { error("unused") } }); advanceUntilIdle()
        val saved = gateway.blocks
        viewModel.back(); advanceUntilIdle()
        viewModel.open(day); advanceUntilIdle()
        assertEquals(listOf(4, 3), editorItems(viewModel.editor.value!!.blocks)
            .filter { it.first().imageName != null }.map { it.size })
        assertEquals(saved.filter { it.imageName != null }, viewModel.editor.value!!.blocks.filter { it.imageName != null }.map { it.stored() })
        val removed = first[1].id
        viewModel.removeImage(removed); advanceUntilIdle()
        assertEquals(listOf(3, 3), editorItems(viewModel.editor.value!!.blocks)
            .filter { it.first().imageName != null }.map { it.size })
        assertFalse(gateway.blocks.any { it.id == removed })
    }

    @Test fun failedBatchAndOversizeSelectionNeverInsertPartialGroups() = runTest(dispatcher) {
        viewModel.open(day); runCurrent()
        val id = viewModel.editor.value!!.blocks.single().id
        viewModel.changeText(id, TextFieldValue("原文")); advanceUntilIdle()
        gateway.failImportAt = 2
        viewModel.importImages(List(3) { { error("unused") } }); advanceUntilIdle()
        assertEquals("原文", gateway.blocks.single().text)
        assertFalse(viewModel.editor.value!!.imageBusy)
        assertNotNull(viewModel.notice.value)
        assertEquals(listOf("fake-image-1"), gateway.releasedPending)
        val calls = gateway.importCount
        viewModel.importImages(List(5) { { error("unused") } }); advanceUntilIdle()
        assertEquals(calls, gateway.importCount)
        assertEquals("原文", gateway.blocks.single().text)
    }

    @Test fun batchSaveFailureKeepsTheWholeGroupForRetry() = runTest(dispatcher) {
        viewModel.open(day); runCurrent()
        gateway.failSave = true
        viewModel.importImages(List(4) { { error("unused") } }); advanceUntilIdle()
        assertTrue(viewModel.editor.value!!.saveFailed)
        assertEquals(4, viewModel.editor.value!!.blocks.count { it.imageName != null })
        assertTrue(gateway.blocks.isEmpty())
        gateway.failSave = false
        viewModel.retry(); advanceUntilIdle()
        assertEquals(4, gateway.blocks.count { it.imageName != null })
        assertFalse(viewModel.editor.value!!.saveFailed)
    }

    @Test fun pastDiaryIsReadableButAllContentMutationsAreRejected() = runTest(dispatcher) {
        gateway.exists = true
        gateway.title = "旧标题"
        gateway.blocks = listOf(DiaryBlock(id = "text", text = "旧正文"), DiaryBlock(id = "image", imageName = "old-image"))
        viewModel.open(day.minusDays(1)); advanceUntilIdle()
        assertFalse(viewModel.editor.value!!.editing)
        val before = viewModel.editor.value!!
        viewModel.edit()
        viewModel.changeTitle(TextFieldValue("改标题"))
        viewModel.changeText("text", TextFieldValue("改正文"))
        viewModel.removeImage("image")
        viewModel.importImage { error("must not open") }
        var pickerOpened = false
        viewModel.prepareImport { pickerOpened = true }
        advanceUntilIdle()
        assertEquals(before, viewModel.editor.value)
        assertFalse(pickerOpened)
        assertEquals(0, gateway.importCount)
        assertEquals(0, gateway.saveCount)
    }

    @Test fun unrecordedPastDateCannotCreateAnEditor() = runTest(dispatcher) {
        viewModel.open(day.minusDays(1)); advanceUntilIdle()
        assertNull(viewModel.editor.value)
        assertTrue(gateway.closed)
        assertNotNull(viewModel.notice.value)
        assertEquals(0, gateway.saveCount)
    }

    @Test fun midnightStopsEditingAndSavesPreviouslyAcceptedChanges() = runTest(dispatcher) {
        viewModel.open(day); runCurrent()
        val id = viewModel.editor.value!!.blocks.single().id
        viewModel.changeText(id, TextFieldValue("午夜前输入", TextRange(5)))
        viewModel.changeTitle(TextFieldValue("旧日期标题"))
        today = day.plusDays(1)
        viewModel.refreshDate()
        assertFalse(viewModel.editor.value!!.editing)
        assertNull(viewModel.editor.value!!.focusId)
        viewModel.edit()
        viewModel.changeText(id, TextFieldValue("午夜后输入"))
        viewModel.changeTitle(TextFieldValue("不应保存"))
        advanceUntilIdle()
        assertEquals("午夜前输入", gateway.blocks.single().text)
        assertEquals("旧日期标题", gateway.title)
        assertEquals(day, gateway.savedDay)
        assertFalse(viewModel.editor.value!!.editing)
        assertEquals(TextRange(5), viewModel.editor.value!!.blocks.single().value.selection)
        assertEquals(today, viewModel.today.value)
    }

    @Test fun contentMutationRechecksDateWithoutWaitingForAnActivityEvent() = runTest(dispatcher) {
        viewModel.open(day); runCurrent()
        val id = viewModel.editor.value!!.blocks.single().id
        viewModel.changeText(id, TextFieldValue("此前输入"))
        today = day.plusDays(1)
        viewModel.changeText(id, TextFieldValue("过期修改"))
        advanceUntilIdle()
        assertFalse(viewModel.editor.value!!.editing)
        assertEquals("此前输入", gateway.blocks.single().text)
    }

    @Test fun midnightSaveFailureCanRetryWithoutUnlockingPastDiary() = runTest(dispatcher) {
        viewModel.open(day); runCurrent()
        viewModel.changeTitle(TextFieldValue("待保存标题"))
        gateway.failSave = true
        today = day.plusDays(1)
        viewModel.refreshDate(); advanceUntilIdle()
        assertTrue(viewModel.editor.value!!.saveFailed)
        assertFalse(viewModel.editor.value!!.editing)
        assertEquals("待保存标题", viewModel.editor.value!!.title.text.toString())
        gateway.failSave = false
        viewModel.retry(); advanceUntilIdle()
        assertEquals("待保存标题", gateway.title)
        assertEquals(day, gateway.savedDay)
        assertFalse(viewModel.editor.value!!.saveFailed)
        assertFalse(viewModel.editor.value!!.editing)
    }

    @Test fun latePickerResultCannotImportIntoPastDiary() = runTest(dispatcher) {
        viewModel.open(day); runCurrent()
        viewModel.changeTitle(TextFieldValue("选图前"))
        var pickerOpened = false
        viewModel.prepareImport { pickerOpened = true }; advanceUntilIdle()
        assertTrue(pickerOpened)
        today = day.plusDays(1)
        viewModel.importImage { error("must not open") }; advanceUntilIdle()
        assertFalse(viewModel.editor.value!!.editing)
        assertEquals(0, gateway.importCount)
        assertEquals("选图前", gateway.title)
    }

    @Test fun importAcceptedBeforeMidnightFinishesSavingWithoutReopeningEditing() = runTest(dispatcher) {
        viewModel.open(day); runCurrent()
        gateway.importDelay = 600
        viewModel.importImages(List(2) { { error("unused") } }); runCurrent()
        assertTrue(viewModel.editor.value!!.imageBusy)
        today = day.plusDays(1)
        viewModel.refreshDate(); advanceUntilIdle()
        assertFalse(viewModel.editor.value!!.editing)
        assertFalse(viewModel.editor.value!!.imageBusy)
        assertNull(viewModel.editor.value!!.focusId)
        assertEquals(2, gateway.blocks.count { it.imageName != null })
        assertEquals(day, gateway.savedDay)
    }

    @Test fun lastEditedAtTracksSuccessfulSavesOnlyAndWordCountIgnoresWhitespaceAndTitle() = runTest(dispatcher) {
        viewModel.open(day); runCurrent()
        assertNull(viewModel.editor.value!!.lastEditedAt)
        assertEquals(0, countBodyCharacters(viewModel.editor.value!!.blocks))

        val id = viewModel.editor.value!!.blocks.single().id
        viewModel.changeTitle(TextFieldValue("只算正文的标题"))
        assertEquals(0, countBodyCharacters(viewModel.editor.value!!.blocks))

        gateway.failSave = true
        viewModel.changeText(id, TextFieldValue("初次保存失败"))
        advanceUntilIdle()
        assertTrue(viewModel.editor.value!!.saveFailed)
        assertNull(viewModel.editor.value!!.lastEditedAt)

        gateway.failSave = false
        gateway.nextSaveTimestamp = 1_700_000_000_000L
        viewModel.retry(); advanceUntilIdle()
        assertEquals(1_700_000_000_000L, viewModel.editor.value!!.lastEditedAt)

        gateway.nextSaveTimestamp = 1_700_000_060_000L
        viewModel.changeText(id, TextFieldValue("你好 world 123！\n\t\u3000🌿"))
        assertEquals(12, countBodyCharacters(viewModel.editor.value!!.blocks))
        advanceUntilIdle()
        assertEquals(1_700_000_060_000L, viewModel.editor.value!!.lastEditedAt)
        assertEquals("06:14", formatLastEditedTime(1_700_000_060_000L, ZoneId.of("Asia/Shanghai")))

        viewModel.back(); advanceUntilIdle()
        gateway.exists = true
        gateway.lastEditedAt = null
        gateway.blocks = listOf(DiaryBlock(text = "  \n\t"), DiaryBlock(imageName = "old-image"))
        viewModel.open(day.minusDays(1)); advanceUntilIdle()
        assertNull(viewModel.editor.value!!.lastEditedAt)
        assertEquals(0, countBodyCharacters(viewModel.editor.value!!.blocks))
    }

    @Test fun backupZeroPendingPromptsAndForceFullBackupResetsAndRuns() = runTest(dispatcher) {
        val gate = CompletableDeferred<SyncOutcome>()
        var calls = 0
        val runner = object : DriveBackupRunner {
            override suspend fun sync(
                launchResolution: suspend (PendingIntent) -> Intent?,
                onProgress: (SyncProgress) -> Unit,
            ): SyncOutcome {
                calls++
                onProgress(SyncProgress.SyncingDiaries(1, 1))
                return gate.await()
            }
        }
        val syncVm = DiaryViewModel(gateway, runner) { today }
        runCurrent()

        syncVm.requestBackup { null }
        assertEquals(BackupUiState.AlreadySyncedPrompt, syncVm.backupState.value)
        assertEquals(0, calls)

        syncVm.forceFullBackup { null }
        runCurrent()
        assertEquals(1, gateway.resetFullCount)
        assertEquals(1, calls)
        assertTrue(syncVm.backupState.value is BackupUiState.Running)

        // Duplicate clicks while running are ignored
        syncVm.requestBackup { null }
        assertEquals(1, calls)

        gate.complete(SyncOutcome.Success(syncedDiaries = 2, syncedImages = 1))
        advanceUntilIdle()
        val result = syncVm.backupState.value as BackupUiState.ResultDialog
        assertEquals("备份完成", result.title)
        assertTrue(result.message.contains("2 篇日记"))
    }

    @Test fun backupCancellationStopsSyncAndReportsPreservedProgress() = runTest(dispatcher) {
        gateway.pendingSyncCount.value = 3
        val neverFinishes = CompletableDeferred<SyncOutcome>()
        val runner = object : DriveBackupRunner {
            override suspend fun sync(
                launchResolution: suspend (PendingIntent) -> Intent?,
                onProgress: (SyncProgress) -> Unit,
            ): SyncOutcome {
                onProgress(SyncProgress.SyncingImages(1, 2))
                return neverFinishes.await()
            }
        }
        val syncVm = DiaryViewModel(gateway, runner) { today }
        runCurrent()

        syncVm.requestBackup { null }
        runCurrent()
        assertEquals(BackupUiState.Running(SyncProgress.SyncingImages(1, 2)), syncVm.backupState.value)

        syncVm.cancelBackup()
        advanceUntilIdle()
        val cancelled = syncVm.backupState.value as BackupUiState.ResultDialog
        assertEquals("备份已取消", cancelled.title)
    }

    private class FakeDiary : DiaryGateway {
        override val summaries = MutableStateFlow(emptyList<DiarySummary>())
        override val effectiveDiaryCount = MutableStateFlow(0)
        override val pendingSyncCount = MutableStateFlow(0)
        var resetFullCount = 0
        var blocks = emptyList<DiaryBlock>()
        var title = ""
        var exists = false
        var lastEditedAt: Long? = null
        var nextSaveTimestamp = 1_700_000_000_000L
        var savedDay: LocalDate? = null
        var importDelay = 0L
        var saveDelay = 0L
        var failSave = false
        var failDelete = false
        var failImport = false
        var failImportAt = -1
        var importCount = 0
        var saveCount = 0
        var closed = false
        var deleted = false
        val releasedPending = mutableListOf<String>()
        override suspend fun open(day: LocalDate) = OpenedDiary(EditSession(day), blocks, 0, exists, title, lastEditedAt)
        override suspend fun save(session: EditSession, blocks: List<DiaryBlock>, revision: Long, title: String): SaveResult {
            delay(saveDelay)
            if (failSave) throw IOException("模拟磁盘满")
            check(!deleted)
            this.blocks = blocks; this.title = title; saveCount++
            savedDay = session.day
            lastEditedAt = nextSaveTimestamp
            effectiveDiaryCount.value = if (blocks.any { it.imageName != null || it.text.isNotBlank() }) 1 else 0
            return SaveResult(revision, true, lastEditedAt)
        }
        override suspend fun close(session: EditSession) { closed = true }
        override suspend fun delete(session: EditSession) {
            if (failDelete) throw IOException("模拟删除失败")
            deleted = true; blocks = emptyList()
        }
        override suspend fun importImage(session: EditSession, openSource: () -> InputStream): String {
            importCount++
            delay(importDelay)
            if (failImport || importCount == failImportAt) throw IOException("模拟读取失败")
            return "fake-image-$importCount"
        }
        override suspend fun releasePendingImages(session: EditSession, names: List<String>) {
            releasedPending += names
        }
        override suspend fun resetAllForFullBackup() {
            resetFullCount++
        }
    }
}
