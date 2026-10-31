package com.localdiary.app

import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.localdiary.app.data.DiaryBlock
import com.localdiary.app.ui.DiaryApp
import com.localdiary.app.ui.DiaryTheme
import com.localdiary.app.ui.DiaryViewModel
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalTestApi::class)
class DiaryDateAccessTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private var ownedViewModels: ViewModelStore? = null

    @After fun closeViewModels() { compose.runOnUiThread { ownedViewModels?.clear() } }

    @Test fun pastDiaryIsReadOnlyFromHomeAndCalendarIncludingEmptyRecords() {
        val app = compose.activity.application as DiaryApplication
        assertTrue(app.packageName.endsWith(".debug"))
        dismissPrivacy()
        val oldDay = LocalDate.now().minusDays(1)
        runBlocking {
            val opened = app.repository.open(oldDay)
            app.repository.save(opened.session, listOf(DiaryBlock(text = "过去日期的内容")), opened.revision + 1, "过去日期检查")
            app.repository.close(opened.session)
        }
        compose.waitUntil { compose.onAllNodesWithText("过去日期检查").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("过去日期检查").performClick()
        assertReadOnly()
        compose.onNodeWithText("过去日期的内容").assertExists()
        compose.activityRule.scenario.recreate()
        assertReadOnly()
        compose.onNodeWithText("返回").performClick()
        compose.onNodeWithText("按日期查找").performClick()
        compose.onAllNodes(hasSetTextAction()).onFirst().performTextReplacement(oldDay.year.toString())
        compose.onAllNodes(hasSetTextAction()).onLast().performTextReplacement(oldDay.monthValue.toString())
        compose.onNodeWithContentDescription("$oldDay，已有日记").performScrollTo().performClick()
        assertReadOnly()
        compose.onNodeWithText("返回").performClick()

        runBlocking {
            val opened = app.repository.open(oldDay)
            app.repository.save(opened.session, listOf(DiaryBlock()), opened.revision + 1)
            app.repository.close(opened.session)
        }
        compose.onNodeWithText("按日期查找").performClick()
        compose.onAllNodes(hasSetTextAction()).onFirst().performTextReplacement(oldDay.year.toString())
        compose.onAllNodes(hasSetTextAction()).onLast().performTextReplacement(oldDay.monthValue.toString())
        compose.onNodeWithContentDescription("$oldDay，已有日记").performScrollTo().performClick()
        assertReadOnly()
        compose.onNodeWithTag("diary-title").assertTextEquals("无标题")
    }

    @Test fun dateChangeStopsEditingAndAllowsRetryOfPreviouslyAcceptedInput() {
        val app = compose.activity.application as DiaryApplication
        assertTrue(app.packageName.endsWith(".debug"))
        dismissPrivacy()
        val day = LocalDate.now()
        var today = day
        runBlocking {
            val opened = app.repository.open(day)
            app.repository.save(opened.session, listOf(DiaryBlock(text = "原正文")), opened.revision + 1, "跨日检查")
            app.repository.close(opened.session)
        }
        lateinit var viewModel: DiaryViewModel
        compose.runOnUiThread {
            viewModel = DiaryViewModel(app.repository) { today }
            ownedViewModels = ViewModelStore().also { it.put("date-test", viewModel) }
            compose.activity.setContent { DiaryTheme { DiaryApp(viewModel, app.repository.images) } }
        }
        compose.onNodeWithText("写今天").performClick()
        compose.waitUntil { compose.onAllNodesWithText("编辑").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("编辑").performClick()
        app.openOrCreateDatabase("diary.db", 0, null).use { db ->
            db.execSQL("CREATE TRIGGER fail_midnight_ui BEFORE UPDATE ON diaries BEGIN SELECT RAISE(ABORT, 'simulated full storage'); END")
        }
        try {
            compose.onNodeWithTag("diary-title").performTextReplacement("午夜前的标题")
            compose.onNodeWithContentDescription("日记文字").performTextReplacement("午夜前的正文")
            compose.runOnUiThread { today = day.plusDays(1); viewModel.refreshDate() }
            assertReadOnly()
            compose.onNodeWithTag("diary-title").assertTextEquals("午夜前的标题")
            compose.onNodeWithText("午夜前的正文").assertExists()
            compose.waitUntil(10000) { compose.onAllNodesWithText("保存失败 · 重试").fetchSemanticsNodes().isNotEmpty() }
        } finally {
            app.openOrCreateDatabase("diary.db", 0, null).use { it.execSQL("DROP TRIGGER fail_midnight_ui") }
        }
        compose.onNodeWithText("保存失败 · 重试").performClick()
        compose.waitUntil(10000) { compose.onAllNodesWithText("已保存").fetchSemanticsNodes().isNotEmpty() }
        assertReadOnly()
        compose.onNodeWithText("返回").performClick()
        runBlocking {
            val restored = app.repository.open(day)
            assertEquals("午夜前的标题", restored.title)
            assertEquals("午夜前的正文", restored.blocks.single().text)
            app.repository.close(restored.session)
            val next = app.repository.open(today)
            assertFalse(next.exists)
            app.repository.close(next.session)
        }
    }

    private fun assertReadOnly() {
        compose.waitUntil { compose.onAllNodesWithTag("diary-content").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("编辑").assertDoesNotExist()
        compose.onNodeWithContentDescription("插入图片").assertDoesNotExist()
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
    }

    private fun dismissPrivacy() {
        repeat(2) {
            compose.waitForIdle()
            if (compose.onAllNodesWithText("知道了").fetchSemanticsNodes().isNotEmpty()) compose.onNodeWithText("知道了").performClick()
        }
    }
}
