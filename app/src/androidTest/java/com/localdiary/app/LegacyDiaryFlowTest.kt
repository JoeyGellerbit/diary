package com.localdiary.app

import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.localdiary.app.data.DiaryBlock
import com.localdiary.app.ui.DiaryViewModel
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalTestApi::class)
class LegacyDiaryFlowTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun importedDiaryEditsPhotosRecreationAndDeletionKeepOrdinaryDatesReadOnly() {
        val app = compose.activity.application as DiaryApplication
        assertTrue(app.packageName.endsWith(".debug"))
        compose.waitUntil(10000) {
            runBlocking { app.repository.open(LocalDate.of(2001, 1, 2)).exists }
        }
        repeat(2) {
            compose.waitForIdle()
            if (compose.onAllNodesWithText("知道了").fetchSemanticsNodes().isNotEmpty()) {
                compose.onNodeWithText("知道了").performClick()
            }
        }
        runBlocking {
            val ordinary = app.repository.open(LocalDate.of(2000, 12, 31))
            app.repository.save(ordinary.session, listOf(DiaryBlock(text = "普通历史正文")), ordinary.revision + 1, "普通历史记录")
            app.repository.close(ordinary.session)
        }
        openDate("2001", "1", "2001-01-02")
        compose.onNodeWithText("第一段旧正文。\n\n第二段旧正文，保留表情🌿。").assertExists()
        compose.onNodeWithText("编辑").performClick()
        compose.onNodeWithTag("diary-title").performTextReplacement("已核对的旧标题")
        compose.onNodeWithContentDescription("日记文字").performTextReplacement("已核对的旧正文。\n\n保留第二段🌿。")
        compose.activityRule.scenario.recreate()
        compose.onNodeWithTag("diary-title").assertTextContains("已核对的旧标题")
        compose.onNodeWithContentDescription("插入图片").assertIsEnabled()
        val source = File(app.cacheDir, "legacy-source.png")
        val bitmap = Bitmap.createBitmap(240, 180, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.GREEN) }
        source.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        compose.runOnUiThread {
            val model = ViewModelProvider(compose.activity)[DiaryViewModel::class.java]
            model.importImage { source.inputStream() }
        }
        compose.waitUntil(10000) { compose.onAllNodesWithContentDescription("日记图片").fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(10000) { compose.onAllNodesWithText("已保存").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(source.delete())
        compose.onNodeWithText("完成").performClick()
        compose.onNodeWithText("返回").performClick()
        runBlocking { assertEquals(0, app.repository.importLegacyDiaries().imported) }
        compose.activityRule.scenario.recreate()
        openDate("2001", "1", "2001-01-02")
        compose.onNodeWithTag("diary-title").assertTextEquals("已核对的旧标题")
        compose.onNodeWithText("已核对的旧正文。\n\n保留第二段🌿。").assertExists()
        compose.onNodeWithContentDescription("日记图片").performScrollTo().performClick()
        compose.onNodeWithText("返回日记").performClick()
        saveScreen()
        runBlocking {
            val stored = app.repository.open(LocalDate.of(2001, 1, 2))
            assertTrue(stored.importedForCorrection)
            assertTrue(app.repository.images.file(stored.blocks.first { it.imageName != null }.imageName!!).isFile)
            app.repository.close(stored.session)
        }
        compose.onNodeWithText("返回").performClick()
        openDate("2000", "12", "2000-12-31")
        compose.onNodeWithText("编辑").assertDoesNotExist()
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        compose.onNodeWithContentDescription("插入图片").assertDoesNotExist()
        compose.onNodeWithText("返回").performClick()
        openDate("2001", "1", "2001-01-03")
        compose.onNodeWithText("更多").performClick()
        compose.onNodeWithText("删除日记").performClick()
        compose.onNodeWithText("确认删除").performClick()
        compose.waitUntil { compose.onAllNodesWithText("按日期查找").fetchSemanticsNodes().isNotEmpty() }
        runBlocking {
            assertEquals(0, app.repository.importLegacyDiaries().imported)
            assertFalse(app.repository.open(LocalDate.of(2001, 1, 3)).exists)
        }
        compose.onNodeWithText("按日期查找").performClick()
        compose.onAllNodes(hasSetTextAction()).onFirst().performTextReplacement("2001")
        compose.onAllNodes(hasSetTextAction()).onLast().performTextReplacement("1")
        compose.onNodeWithContentDescription("2001-01-03，未记录").assertIsNotEnabled()
    }

    private fun openDate(year: String, month: String, day: String) {
        compose.onNodeWithText("按日期查找").performClick()
        compose.onAllNodes(hasSetTextAction()).onFirst().performTextReplacement(year)
        compose.onAllNodes(hasSetTextAction()).onLast().performTextReplacement(month)
        compose.onNodeWithContentDescription("$day，已有日记").performScrollTo().performClick()
        compose.waitUntil { compose.onAllNodesWithTag("diary-content").fetchSemanticsNodes().isNotEmpty() }
    }

    private fun saveScreen() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val screenshot = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
        File(instrumentation.targetContext.getExternalFilesDir(null), "legacy-flow-api${android.os.Build.VERSION.SDK_INT}.png")
            .outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG, 100, it) }
        screenshot.recycle()
    }
}
