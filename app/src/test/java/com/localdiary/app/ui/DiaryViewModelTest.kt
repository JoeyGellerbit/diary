package com.localdiary.app.ui

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.localdiary.app.data.*
import java.io.InputStream
import java.io.IOException
import java.time.LocalDate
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
        viewModel.changeText(id, TextFieldValue("乙"))
        advanceTimeBy(601); runCurrent()
        assertTrue(viewModel.editor.value!!.revision > viewModel.editor.value!!.savedRevision)
        advanceUntilIdle()
        assertEquals("乙", gateway.blocks.single().text)
        assertEquals(viewModel.editor.value!!.revision, viewModel.editor.value!!.savedRevision)
    }

    @Test fun titleAndTextShareLatestRevisionAndTitleCompositionDoesNotResave() = runTest(dispatcher) {
        viewModel.open(day); runCurrent()
        val id = viewModel.editor.value!!.blocks.single().id
        gateway.saveDelay = 600
        viewModel.changeTitle(TextFieldValue("甲"))
        advanceTimeBy(301); runCurrent()
        viewModel.changeTitle(TextFieldValue("中文标题", TextRange(4), TextRange(0, 4)))
        viewModel.changeText(id, TextFieldValue("共同保存的正文"))
        advanceTimeBy(601); runCurrent()
        assertTrue(viewModel.editor.value!!.revision > viewModel.editor.value!!.savedRevision)
        advanceUntilIdle()
        assertEquals("中文标题", gateway.title)
        assertEquals("共同保存的正文", gateway.blocks.single().text)
        val count = gateway.saveCount
        viewModel.changeTitle(TextFieldValue("中文标题", TextRange(2), TextRange(0, 2)))
        advanceUntilIdle()
        assertEquals(count, gateway.saveCount)
        assertEquals(TextRange(0, 2), viewModel.editor.value!!.title.composition)
        assertEquals(TextRange(2), viewModel.editor.value!!.title.selection)
    }

    @Test fun titleOnlyImmediateBackFailureKeepsInputAndRetryRestoresIt() = runTest(dispatcher) {
        viewModel.open(day); runCurrent()
        gateway.failSave = true
        viewModel.changeTitle(TextFieldValue("保留的标题"))
        viewModel.back(); advanceUntilIdle()
        assertEquals("保留的标题", viewModel.editor.value!!.title.text)
        assertTrue(viewModel.editor.value!!.saveFailed)
        assertFalse(gateway.closed)
        gateway.failSave = false
        viewModel.retry(); advanceUntilIdle()
        viewModel.back(); advanceUntilIdle()
        assertNull(viewModel.editor.value)
        viewModel.open(day); advanceUntilIdle()
        assertEquals("保留的标题", viewModel.editor.value!!.title.text)
    }

    @Test fun immediateBackFlushesAndSaveFailureKeepsTheEditorOpen() = runTest(dispatcher) {
        viewModel.open(day); runCurrent()
        val id = viewModel.editor.value!!.blocks.single().id
        gateway.failSave = true
        viewModel.changeText(id, TextFieldValue("没有丢失的输入"))
        viewModel.back(); advanceUntilIdle()
        assertEquals("没有丢失的输入", viewModel.editor.value!!.blocks.single().value.text)
        assertTrue(viewModel.editor.value!!.saveFailed)
        assertFalse(gateway.closed)
        gateway.failSave = false
        viewModel.back(); advanceUntilIdle()
        assertNull(viewModel.editor.value)
        assertEquals("没有丢失的输入", gateway.blocks.single().text)
        assertTrue(gateway.closed)
    }

    @Test fun selectionAndCompositionUpdatesDoNotStartAnotherSave() = runTest(dispatcher) {
        viewModel.open(day); runCurrent()
        val id = viewModel.editor.value!!.blocks.single().id
        viewModel.changeText(id, TextFieldValue("中文", TextRange(2), TextRange(0, 2)))
        advanceUntilIdle()
        val count = gateway.saveCount
        viewModel.changeText(id, TextFieldValue("中文", TextRange(1), TextRange(0, 2)))
        advanceUntilIdle()
        assertEquals(count, gateway.saveCount)
        assertEquals(TextRange(0, 2), viewModel.editor.value!!.blocks.single().value.composition)
        assertEquals(TextRange(1), viewModel.editor.value!!.blocks.single().value.selection)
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
        assertEquals("fake-image", gateway.blocks[1].imageName)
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
        assertEquals("仍可访问的内容", viewModel.editor.value!!.blocks.single().value.text)
        assertFalse(viewModel.editor.value!!.closing)
        assertNotNull(viewModel.notice.value)
        gateway.failDelete = false
        viewModel.delete(); advanceUntilIdle()
        assertNull(viewModel.editor.value)
    }

    @Test fun selectionEndInsertionAndImageRemovalPreserveTextAndComposition() = runTest(dispatcher) {
        viewModel.open(day); runCurrent()
        val id = viewModel.editor.value!!.blocks.single().id
        viewModel.changeText(id, TextFieldValue("中文\n表情🌿继续", TextRange(0, 3)))
        viewModel.focused(id)
        viewModel.prepareImport {}; advanceUntilIdle()
        viewModel.importImage { error("unused") }; advanceUntilIdle()
        assertEquals("中文\n", gateway.blocks.first().text)
        assertEquals("表情🌿继续", gateway.blocks.last().text)
        val trailing = viewModel.editor.value!!.blocks.last()
        viewModel.changeText(trailing.id, trailing.value.copy(composition = TextRange(0, 2)))
        advanceUntilIdle()
        assertEquals(TextRange(0, 2), viewModel.editor.value!!.blocks.last().value.composition)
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
        viewModel.changeText(id, TextFieldValue("午夜前输入", TextRange(5), TextRange(2, 5)))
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
        assertEquals(TextRange(2, 5), viewModel.editor.value!!.blocks.single().value.composition)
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
        assertEquals("待保存标题", viewModel.editor.value!!.title.text)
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

    @Test fun importedPastDiaryKeepsExistingEditingAndSavingRulesAcrossDateChanges() = runTest(dispatcher) {
        gateway.exists = true
        gateway.importedForCorrection = true
        gateway.blocks = listOf(DiaryBlock(id = "text", text = "旧正文"))
        viewModel.open(day.minusDays(1)); advanceUntilIdle()
        assertFalse(viewModel.editor.value!!.editing)
        viewModel.edit()
        viewModel.changeTitle(TextFieldValue("校正标题"))
        viewModel.changeText("text", TextFieldValue("校正正文\n\n第二段"))
        today = day.plusDays(1)
        viewModel.refreshDate()
        assertTrue(viewModel.editor.value!!.editing)
        gateway.failSave = true
        viewModel.back(); advanceUntilIdle()
        assertTrue(viewModel.editor.value!!.saveFailed)
        gateway.failSave = false
        viewModel.retry(); advanceUntilIdle()
        viewModel.importImage { error("fake source") }; advanceUntilIdle()
        assertEquals(1, gateway.importCount)
        assertEquals("校正标题", gateway.title)
        assertEquals("校正正文\n\n第二段", gateway.blocks.first().text)
        assertEquals(day.minusDays(1), gateway.savedDay)
        val image = viewModel.editor.value!!.blocks.first { it.imageName != null }
        viewModel.removeImage(image.id); advanceUntilIdle()
        assertTrue(gateway.blocks.none { it.imageName != null })
    }

    @Test fun failedLegacyImportCanRetryWithoutClaimingSuccess() = runTest(dispatcher) {
        gateway.failLegacy = true
        viewModel.importLegacyDiaries(); advanceUntilIdle()
        assertTrue(viewModel.legacyImportNotice.value!!.failed)
        assertFalse(viewModel.loading.value)
        gateway.failLegacy = false
        viewModel.importLegacyDiaries(); advanceUntilIdle()
        assertFalse(viewModel.legacyImportNotice.value!!.failed)
        assertTrue(viewModel.legacyImportNotice.value!!.message.contains("2 篇"))
        viewModel.importLegacyDiaries(); advanceUntilIdle()
        assertEquals(2, gateway.legacyAttempts)
    }

    private class FakeDiary : DiaryGateway {
        override val summaries = MutableStateFlow(emptyList<DiarySummary>())
        var blocks = emptyList<DiaryBlock>()
        var title = ""
        var exists = false
        var importedForCorrection = false
        var failLegacy = false
        var legacyAttempts = 0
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
        override suspend fun open(day: LocalDate) = OpenedDiary(EditSession(day), blocks, 0, exists, title, importedForCorrection)
        override suspend fun importLegacyDiaries(): LegacyImportResult {
            legacyAttempts++
            if (failLegacy) throw IOException("模拟导入失败")
            return LegacyImportResult(2)
        }
        override suspend fun save(session: EditSession, blocks: List<DiaryBlock>, revision: Long, title: String): SaveResult {
            delay(saveDelay)
            if (failSave) throw IOException("模拟磁盘满")
            check(!deleted)
            this.blocks = blocks; this.title = title; saveCount++
            savedDay = session.day
            return SaveResult(revision, true)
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
            return "fake-image"
        }
    }
}
