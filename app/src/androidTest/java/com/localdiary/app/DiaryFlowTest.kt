package com.localdiary.app

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.localdiary.app.data.DiaryBlock
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalTestApi::class)
class DiaryFlowTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun textCalendarRotationImagePreviewAndConfirmedDeletion() {
        val app = compose.activity.application as DiaryApplication
        assertTrue("UI tests must use the isolated debug app", app.packageName.endsWith(".debug"))
        dismissPrivacy()
        runBlocking {
            val previous = app.repository.open(LocalDate.now())
            if (previous.exists) app.repository.delete(previous.session) else app.repository.close(previous.session)
        }
        compose.waitForIdle()
        compose.onNodeWithText("写今天").performClick()
        compose.waitUntil { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() || compose.onAllNodesWithText("编辑").fetchSemanticsNodes().isNotEmpty() }
        if (compose.onAllNodesWithText("编辑").fetchSemanticsNodes().isNotEmpty()) compose.onNodeWithText("编辑").performClick()
        compose.onNodeWithTag("diary-title").performTextReplacement("秋日散步")
        compose.onNodeWithContentDescription("日记文字").performTextReplacement("今天记录：中文与表情 🌿\n第二段文字")
        compose.activityRule.scenario.recreate()
        compose.onNodeWithTag("diary-title").assertTextContains("秋日散步")
        compose.onNodeWithContentDescription("日记文字").assertTextContains("第二段文字", substring = true)
        compose.onNodeWithText("返回").performClick()
        compose.waitUntil { compose.onAllNodesWithText("写今天").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("秋日散步").assertExists()
        compose.onNodeWithText("今天记录：中文与表情 🌿\n第二段文字").assertDoesNotExist()
        compose.onNodeWithText("按日期查找").performClick()
        compose.onNodeWithContentDescription("${LocalDate.now()}，已有日记").performScrollTo().performClick()
        compose.onNodeWithText("今天记录：中文与表情 🌿\n第二段文字").assertExists()
        compose.onNodeWithText("返回").performClick()
        compose.waitForIdle()

        runBlocking {
            val opened = app.repository.open(LocalDate.now())
            val bitmap = Bitmap.createBitmap(4000, 3000, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.rgb(75, 126, 91)) }
            val bytes = ByteArrayOutputStream().use { output -> bitmap.compress(Bitmap.CompressFormat.JPEG, 90, output); bitmap.recycle(); output.toByteArray() }
            val image = app.repository.importImage(opened.session) { ByteArrayInputStream(bytes) }
            app.repository.save(opened.session, opened.blocks + DiaryBlock(imageName = image), opened.revision + 1, opened.title)
            app.repository.close(opened.session)
        }
        compose.onNodeWithText("写今天").performClick()
        compose.waitUntil(10000) { compose.onAllNodesWithContentDescription("日记图片").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("日记图片").performClick()
        compose.onNode(hasContentDescription("日记图片") and hasAnyAncestor(isDialog())).performTouchInput {
            pinch(Offset(width * .4f, height * .4f), Offset(width * .6f, height * .6f),
                Offset(width * .2f, height * .2f), Offset(width * .8f, height * .8f))
        }
        compose.onNodeWithText("返回日记").assertExists().performClick()
        compose.onNodeWithText("编辑").performClick()
        compose.onNodeWithText("移除图片").assertDoesNotExist()
        compose.onNodeWithContentDescription("日记图片").performTouchInput { longClick() }
        compose.onNodeWithText("删除图片").assertExists()
        android.os.ParcelFileDescriptor.AutoCloseInputStream(InstrumentationRegistry.getInstrumentation()
            .uiAutomation.executeShellCommand("input keyevent 4")).use { it.readBytes() }
        compose.waitUntil(10000) { compose.onAllNodesWithText("删除图片").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithContentDescription("日记图片").assertExists()
        compose.onNodeWithContentDescription("日记图片").performTouchInput { longClick() }
        compose.onNodeWithText("删除图片").performClick()
        compose.onNodeWithText("移除这张图片？").assertDoesNotExist()
        compose.onNodeWithContentDescription("日记图片").assertDoesNotExist()
        compose.onNodeWithText("完成").performClick()
        compose.waitUntil { compose.onAllNodesWithText("编辑").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("更多").performClick()
        compose.onNodeWithText("删除日记").performClick()
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithText("今天记录：中文与表情 🌿\n第二段文字").assertExists()
        compose.onNodeWithText("更多").performClick()
        compose.onNodeWithText("删除日记").performClick()
        compose.onNodeWithText("确认删除").performClick()
        compose.waitUntil { compose.onAllNodesWithText("写今天").fetchSemanticsNodes().isNotEmpty() }
        runBlocking { assertFalse(app.repository.open(LocalDate.now()).exists) }
    }

    private fun dismissPrivacy() {
        compose.waitForIdle()
        if (compose.onAllNodesWithText("知道了").fetchSemanticsNodes().isNotEmpty()) compose.onNodeWithText("知道了").performClick()
    }

    @Test fun crossYearLookupAndLargePastDiaryRemainReadable() {
        val app = compose.activity.application as DiaryApplication
        assertTrue(app.packageName.endsWith(".debug"))
        dismissPrivacy()
        val largeDay = LocalDate.of(2024, 6, 16)
        val longText = "日记测试 ".repeat(2000)
        runBlocking {
            repeat(365) { index ->
                val date = LocalDate.of(2023, 1, 1).plusDays(index * 2L)
                val opened = app.repository.open(date)
                app.repository.save(opened.session, listOf(DiaryBlock(text = "合成验收记录 $date")), opened.revision + 1)
                app.repository.close(opened.session)
            }
            val opened = app.repository.open(largeDay)
            val bitmap = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.LTGRAY) }
            val bytes = ByteArrayOutputStream().use { output -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, output); bitmap.recycle(); output.toByteArray() }
            val blocks = mutableListOf(DiaryBlock(text = longText))
            repeat(10) { index ->
                val image = app.repository.importImage(opened.session) { ByteArrayInputStream(bytes) }
                blocks += DiaryBlock(imageName = image)
                blocks += DiaryBlock(text = "合成图片 ${index + 1}")
            }
            app.repository.save(opened.session, blocks, opened.revision + 1)
            app.repository.close(opened.session)
        }
        compose.onNodeWithText("按日期查找").performClick()
        compose.onAllNodes(hasSetTextAction()).onFirst().performTextReplacement("2024")
        compose.onAllNodes(hasSetTextAction()).onLast().performTextReplacement("6")
        compose.onNodeWithContentDescription("2024-06-16，已有日记").performScrollTo().performClick()
        compose.waitUntil { compose.onAllNodesWithTag("diary-content").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(longText).assertExists()
        compose.onNodeWithText("编辑").assertDoesNotExist()
        compose.onNodeWithContentDescription("插入图片").assertDoesNotExist()
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        compose.onNodeWithTag("diary-content").performScrollToIndex(2)
        compose.onAllNodesWithContentDescription("日记图片").onFirst().performClick()
        compose.onNodeWithText("返回日记").performClick()
        compose.onNodeWithText("返回").performClick()
        compose.waitUntil { compose.onAllNodesWithText("写今天").fetchSemanticsNodes().isNotEmpty() }
        runBlocking {
            val restored = app.repository.open(largeDay)
            assertEquals(10, restored.blocks.count { it.imageName != null })
            assertEquals(longText, restored.blocks.first().text)
            app.repository.close(restored.session)
        }
    }

    @Test fun titleOnlyFailureRetryBlankTitleAndReopen() {
        val app = compose.activity.application as DiaryApplication
        assertTrue(app.packageName.endsWith(".debug"))
        dismissPrivacy()
        runBlocking {
            val previous = app.repository.open(LocalDate.now())
            if (previous.exists) app.repository.delete(previous.session) else app.repository.close(previous.session)
        }
        compose.onNodeWithText("写今天").performClick()
        compose.waitUntil { compose.onAllNodesWithTag("diary-title").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("diary-title").performTextReplacement("只有标题的一天")
        compose.onNodeWithText("返回").performClick()
        compose.waitUntil { compose.onAllNodesWithText("写今天").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("diary-list").performScrollToNode(hasTestTag("home-diary-${LocalDate.now()}"))
        compose.onNodeWithText("只有标题的一天").assertExists().performClick()
        compose.waitUntil { compose.onAllNodesWithText("编辑").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("diary-title").assertTextEquals("只有标题的一天")
        compose.onNodeWithText("编辑").performClick()
        app.openOrCreateDatabase("diary.db", 0, null).use { db ->
            db.execSQL("CREATE TRIGGER fail_title_ui BEFORE UPDATE ON diaries BEGIN SELECT RAISE(ABORT, 'simulated full storage'); END")
        }
        try {
            compose.onNodeWithTag("diary-title").performTextReplacement("重试后的标题")
            compose.onNodeWithText("返回").performClick()
            compose.waitUntil { compose.onAllNodesWithText("保存失败 · 重试").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("diary-title").assertTextContains("重试后的标题")
            saveScreen("title-save-failure")
        } finally {
            app.openOrCreateDatabase("diary.db", 0, null).use { it.execSQL("DROP TRIGGER fail_title_ui") }
        }
        compose.onNodeWithText("保存失败 · 重试").performClick()
        compose.waitUntil { compose.onAllNodesWithText("已保存").fetchSemanticsNodes().isNotEmpty() }
        compose.activityRule.scenario.recreate()
        compose.onNodeWithTag("diary-title").assertTextContains("重试后的标题")
        saveScreen("title-editor")
        compose.onNodeWithText("返回").performClick()
        compose.waitUntil { compose.onAllNodesWithText("写今天").fetchSemanticsNodes().isNotEmpty() }
        saveScreen("title-home")
        runBlocking { assertEquals("重试后的标题", app.repository.open(LocalDate.now()).title) }
        compose.onNodeWithText("重试后的标题").performClick()
        compose.waitUntil { compose.onAllNodesWithText("编辑").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("编辑").performClick()
        compose.onNodeWithTag("diary-title").performTextReplacement("  ")
        compose.onNodeWithText("完成").performClick()
        compose.waitUntil { compose.onAllNodesWithText("编辑").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("diary-title").assertTextEquals("无标题")
        compose.onNodeWithText("返回").performClick()
        compose.waitUntil { compose.onAllNodesWithText("写今天").fetchSemanticsNodes().isNotEmpty() }
        val today = LocalDate.now()
        compose.onNode(hasText("无标题") and hasText("${today.year}年${today.monthValue}月${today.dayOfMonth}日")).assertExists()
        runBlocking { assertTrue(app.repository.open(LocalDate.now()).exists) }
    }

    @Test fun timestampWordCountAndHomeStatsRespectPersistenceAndCompactLayout() {
        val app = compose.activity.application as DiaryApplication
        assertTrue("UI tests must use the isolated debug app", app.packageName.endsWith(".debug"))
        compose.waitForIdle()
        compose.onNodeWithText("说明").assertDoesNotExist()
        compose.onNodeWithText("关于你的日记").assertDoesNotExist()
        compose.onNodeWithText("知道了").assertDoesNotExist()

        val legacyDay = LocalDate.now().minusDays(2)
        val titleOnlyDay = LocalDate.now().minusDays(3)
        val blankDay = LocalDate.now().minusDays(4)
        runBlocking {
            val todayEntry = app.repository.open(LocalDate.now())
            if (todayEntry.exists) app.repository.delete(todayEntry.session) else app.repository.close(todayEntry.session)
            val titleOnly = app.repository.open(titleOnlyDay)
            app.repository.save(titleOnly.session, emptyList(), titleOnly.revision + 1, "只有标题不计篇数")
            app.repository.close(titleOnly.session)
            val blankCleared = app.repository.open(blankDay)
            app.repository.save(blankCleared.session, listOf(DiaryBlock(text = "先写后删")), blankCleared.revision + 1, "临时")
            app.repository.save(blankCleared.session, listOf(DiaryBlock(text = " \n\t")), blankCleared.revision + 2, "")
            app.repository.close(blankCleared.session)
        }
        compose.onNodeWithText("统计").performClick()
        compose.onNodeWithTag("stats-total-count").assertTextEquals("0 篇")
        compose.onNodeWithText("关闭").performClick()

        runBlocking {
            val legacy = app.repository.open(legacyDay)
            app.repository.save(legacy.session, listOf(DiaryBlock(text = "旧日记正文")), legacy.revision + 1, "旧日记标题")
            app.repository.close(legacy.session)
        }
        app.openOrCreateDatabase("diary.db", 0, null).use { db ->
            db.execSQL("UPDATE diaries SET lastEditedAt = NULL WHERE day = ?", arrayOf(legacyDay.toString()))
        }
        compose.activityRule.scenario.recreate()
        compose.waitUntil(10000) { compose.onAllNodesWithText("旧日记标题").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("统计").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("1 篇").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("stats-total-count").assertTextEquals("1 篇")
        compose.onNodeWithText("关闭").performClick()

        compose.onNodeWithText("旧日记标题").performClick()
        compose.waitUntil { compose.onAllNodesWithTag("diary-content").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("diary-last-edited-time").assertDoesNotExist()
        compose.onNodeWithTag("diary-word-count").assertTextEquals("5 字")
        compose.onNodeWithText("返回").performClick()
        compose.waitUntil { compose.onAllNodesWithText("写今天").fetchSemanticsNodes().isNotEmpty() }

        compose.onNodeWithText("写今天").performClick()
        compose.waitUntil { compose.onAllNodesWithTag("diary-title").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("diary-last-edited-time").assertDoesNotExist()
        compose.onNodeWithTag("diary-word-count").assertTextEquals("0 字")

        compose.onNodeWithTag("diary-title").performTextReplacement("仅标题不算正文字数")
        compose.onNodeWithTag("diary-word-count").assertTextEquals("0 字")
        compose.onNodeWithContentDescription("日记文字").performTextReplacement("你好 world 12\n🌿 ")
        compose.onNodeWithTag("diary-word-count").assertTextEquals("10 字")

        val toolbarBounds = compose.onNodeWithTag("editor-toolbar").getUnclippedBoundsInRoot()
        assertTrue("Editor toolbar height must stay compact: $toolbarBounds", (toolbarBounds.bottom - toolbarBounds.top).value <= 48.5f)
        val wordCountBounds = compose.onNodeWithTag("diary-word-count").getUnclippedBoundsInRoot()
        val insertImageBounds = compose.onNodeWithContentDescription("插入图片").getUnclippedBoundsInRoot()
        assertTrue("Word count must sit left of insert-image icon", wordCountBounds.right.value <= insertImageBounds.left.value + 0.5f)

        compose.waitUntil(10000) { compose.onAllNodesWithText("已保存").fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(10000) { compose.onAllNodesWithTag("diary-last-edited-time").fetchSemanticsNodes().isNotEmpty() }
        val weekdayNode = compose.onNode(hasText("星期", substring = true))
        val timeNode = compose.onNodeWithTag("diary-last-edited-time")
        val timeText = timeNode.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString { it.text }
        assertTrue("Expected HH:mm time format, got: $timeText", Regex("""^\d{2}:\d{2}$""").matches(timeText))
        val weekdayBounds = weekdayNode.getUnclippedBoundsInRoot()
        val timeBounds = timeNode.getUnclippedBoundsInRoot()
        assertTrue("Time must be to the right of weekday", timeBounds.left.value >= weekdayBounds.right.value)

        compose.onNodeWithText("完成").performClick()
        compose.waitUntil { compose.onAllNodesWithText("编辑").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("diary-word-count").assertTextEquals("10 字")
        compose.onNodeWithTag("diary-last-edited-time").assertExists()

        compose.activityRule.scenario.recreate()
        compose.waitUntil { compose.onAllNodesWithTag("diary-last-edited-time").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("diary-word-count").assertTextEquals("10 字")
        compose.onNodeWithText("返回").performClick()
        compose.waitUntil { compose.onAllNodesWithText("写今天").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("统计").performClick()
        compose.onNodeWithTag("stats-total-count").assertTextEquals("2 篇")
        compose.onNodeWithText("关闭").performClick()
    }

    private fun saveScreen(name: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val bitmap = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
        java.io.File(instrumentation.targetContext.getExternalFilesDir(null), "$name.png").outputStream().use {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
        bitmap.recycle()
    }
}
