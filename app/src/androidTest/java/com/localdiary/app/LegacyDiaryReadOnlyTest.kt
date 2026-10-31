package com.localdiary.app

import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.localdiary.app.data.DiaryBlock
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalTestApi::class)
class LegacyDiaryReadOnlyTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun importedReceiptCannotUnlockEditedDiaryAndItsPhotoStillOpens() {
        val app = compose.activity.application as DiaryApplication
        assertTrue(app.packageName.endsWith(".debug"))
        compose.waitForIdle()
        if (compose.onAllNodesWithText("知道了").fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithText("知道了").performClick()
        }
        val day = LocalDate.of(2001, 1, 2)
        val source = File(app.cacheDir, "restored-photo.png")
        val bitmap = Bitmap.createBitmap(100, 60, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.GREEN) }
        source.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        val stored = runBlocking {
            val entry = app.repository.open(day)
            val image = app.repository.importImage(entry.session) { source.inputStream() }
            val blocks = listOf(DiaryBlock(text = "已校正的正文。\n\n第二段🌿。"),
                DiaryBlock(imageName = image, imageGroupId = "supplemented"))
            app.repository.save(entry.session, blocks, entry.revision + 1, "已完成补录")
            app.repository.close(entry.session)
            blocks
        }
        app.openOrCreateDatabase("diary.db", 0, null).use {
            it.execSQL("INSERT OR REPLACE INTO legacy_import_receipts VALUES ('2001-01-02', 'imported')")
        }
        assertTrue(source.delete())
        compose.onNodeWithText("按日期查找").performClick()
        compose.onAllNodes(hasSetTextAction()).onFirst().performTextReplacement("2001")
        compose.onAllNodes(hasSetTextAction()).onLast().performTextReplacement("1")
        compose.onNodeWithContentDescription("2001-01-02，已有日记").performScrollTo().performClick()
        assertReadOnly()
        compose.activityRule.scenario.recreate()
        assertReadOnly()
        compose.onNodeWithText("已校正的正文。\n\n第二段🌿。").assertExists()
        compose.onNodeWithContentDescription("日记图片").performScrollTo().performTouchInput { longClick() }
        compose.onNodeWithText("删除图片").assertDoesNotExist()
        compose.onNodeWithText("返回日记").performClick()
        compose.waitUntil { compose.onAllNodesWithText("返回日记").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithContentDescription("日记图片").performClick()
        compose.onNodeWithText("返回日记").performClick()
        compose.waitForIdle()
        runBlocking {
            val entry = app.repository.open(day)
            assertEquals("已完成补录", entry.title)
            assertEquals(stored, entry.blocks)
            assertTrue(app.repository.images.file(stored.last().imageName!!).isFile)
            app.repository.close(entry.session)
        }
    }

    private fun assertReadOnly() {
        compose.onNodeWithTag("diary-title").assertTextEquals("已完成补录")
        compose.onNodeWithText("编辑").assertDoesNotExist()
        compose.onNodeWithContentDescription("插入图片").assertDoesNotExist()
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
    }
}
