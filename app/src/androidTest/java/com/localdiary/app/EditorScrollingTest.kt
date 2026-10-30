package com.localdiary.app

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.sp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.localdiary.app.data.DiaryBlock
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalTestApi::class)
class EditorScrollingTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun longTextFollowsCursorButManualScrollSurvivesSavingAndPreview() {
        val app = compose.activity.application as DiaryApplication
        assertTrue(app.packageName.endsWith(".debug"))
        if (compose.onAllNodesWithText("知道了").fetchSemanticsNodes().isNotEmpty()) compose.onNodeWithText("知道了").performClick()
        val longText = (1..90).joinToString("\n") { "第${it}行：中文日记，光标位置测试 🌿" }
        runBlocking {
            val opened = app.repository.open(LocalDate.now())
            val bitmap = Bitmap.createBitmap(300, 150, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.GREEN) }
            val bytes = ByteArrayOutputStream().use { output ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, output); bitmap.recycle(); output.toByteArray()
            }
            val image = app.repository.importImage(opened.session) { ByteArrayInputStream(bytes) }
            app.repository.save(opened.session, listOf(DiaryBlock(id = "scroll-before", text = "图片前的正文"),
                DiaryBlock(imageName = image, imageGroupId = "scroll-image"),
                DiaryBlock(id = "scroll-long", text = longText)), opened.revision + 1, "长文滚动检查")
            app.repository.close(opened.session)
        }
        compose.onNodeWithText("写今天").performClick()
        compose.waitUntil { compose.onAllNodesWithText("编辑").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("编辑").performClick()
        val imageButton = compose.onNodeWithContentDescription("插入图片").assertIsDisplayed().assertHasClickAction()
        compose.onNodeWithText("插入图片").assertDoesNotExist()
        val imageButtonBounds = imageButton.getUnclippedBoundsInRoot()
        assertTrue("Image button bounds: $imageButtonBounds", (imageButtonBounds.right - imageButtonBounds.left).value >= 47.5f &&
            (imageButtonBounds.bottom - imageButtonBounds.top).value >= 47.5f)
        val toolbarBounds = compose.onNodeWithTag("editor-toolbar").getUnclippedBoundsInRoot()
        assertTrue("Editor toolbar should fit a compact touch row", (toolbarBounds.bottom - toolbarBounds.top).value <= 48.5f)
        val field = compose.onNodeWithTag("diary-text-scroll-long")
        compose.waitUntil { compose.onAllNodesWithTag("diary-text-scroll-long").fetchSemanticsNodes().isNotEmpty() }
        field.performTextInputSelection(TextRange(longText.length))
        field.performTextInput("\n末尾继续输入")
        compose.waitUntil(10000) { ViewCompat.getRootWindowInsets(compose.activity.window.decorView)?.isVisible(WindowInsetsCompat.Type.ime()) == true }
        assertCursorVisible()
        assertBottomGap()
        saveScreen("cursor-at-end")

        repeat(3) { compose.onNodeWithTag("diary-content").performTouchInput { swipeDown(durationMillis = 350) } }
        compose.waitForIdle()
        val manualPosition = field.fetchSemanticsNode().positionInRoot.y
        assertTrue("Cursor must be allowed outside viewport during manual reading", cursorRect().top > viewport().bottom)
        compose.waitUntil(10000) { compose.onAllNodesWithText("已保存").fetchSemanticsNodes().isNotEmpty() }
        compose.mainClock.advanceTimeBy(1200)
        compose.waitForIdle()
        assertEquals(manualPosition, field.fetchSemanticsNode().positionInRoot.y, 2f)
        saveScreen("cursor-manual-reading")

        field.performTextInput("\n回看后继续输入")
        assertCursorVisible()
        assertBottomGap()
        field.performTextInputSelection(TextRange(8))
        assertCursorVisible()
        field.performTextInput("上文补充")
        assertCursorVisible()

        compose.onNodeWithTag("diary-content").performScrollToIndex(2)
        compose.onNodeWithContentDescription("日记图片").performClick()
        compose.onNodeWithText("返回日记").performClick()
        compose.mainClock.advanceTimeBy(1000)
        compose.waitForIdle()
        saveScreen("cursor-preview-return")
        compose.onNodeWithContentDescription("日记图片").assertIsDisplayed()
        compose.onNodeWithTag("diary-content").performScrollToIndex(1)
        saveScreen("cursor-before-edit")
        compose.onNodeWithTag("diary-text-scroll-before").performTextInputSelection(TextRange(7))
        compose.onNodeWithTag("diary-text-scroll-before").performTextInput("继续编辑")
        compose.onNodeWithText("返回").performClick()
        compose.waitUntil { compose.onAllNodesWithText("写今天").fetchSemanticsNodes().isNotEmpty() }
        runBlocking {
            val restored = app.repository.open(LocalDate.now())
            assertTrue(restored.blocks.first().text.contains("继续编辑"))
            assertEquals(1, restored.blocks.count { it.imageName != null })
            assertEquals(longText.take(8) + "上文补充" + longText.drop(8) + "\n末尾继续输入\n回看后继续输入", restored.blocks.last().text)
            app.repository.close(restored.session)
        }
        compose.onNodeWithText("写今天").performClick()
        compose.waitUntil { compose.onAllNodesWithText("编辑").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("diary-content").performScrollToIndex(3)
        compose.onNodeWithTag("diary-text-scroll-long").assertTextContains("回看后继续输入", substring = true)
    }

    private fun viewport() = compose.onNodeWithTag("diary-content").fetchSemanticsNode().boundsInRoot

    private fun cursorRect(): Rect {
        val field = compose.onNodeWithTag("diary-text-scroll-long")
        val layouts = mutableListOf<TextLayoutResult>()
        field.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val node = field.fetchSemanticsNode()
        return layouts.single().getCursorRect(node.config[SemanticsProperties.TextSelectionRange].end)
            .translate(node.positionInRoot)
    }

    private fun assertCursorVisible() {
        compose.waitForIdle()
        val cursor = cursorRect()
        val viewport = viewport()
        assertTrue("Cursor $cursor outside $viewport", cursor.top >= viewport.top - 2f && cursor.bottom <= viewport.bottom + 2f)
    }

    private fun assertBottomGap() {
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithTag("diary-text-scroll-long")
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val lineHeight = with(layouts.single().layoutInput.density) { 28.sp.toPx() }
        val gap = viewport().bottom - cursorRect().bottom
        assertTrue("Expected 1–2 lines below cursor, got $gap px for line height $lineHeight",
            gap >= lineHeight - 2f && gap <= lineHeight * 2f + 2f)
    }

    private fun saveScreen(name: String) {
        val bitmap = requireNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
        File(compose.activity.getExternalFilesDir(null), "$name-api${android.os.Build.VERSION.SDK_INT}.png")
            .outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
}
