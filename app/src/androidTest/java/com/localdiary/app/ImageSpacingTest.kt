package com.localdiary.app

import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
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
class ImageSpacingTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun textSpacingMatchesLeadingInReadingAndEditing() {
        val app = compose.activity.application as DiaryApplication
        assertTrue(app.packageName.endsWith(".debug"))
        if (compose.onAllNodesWithText("知道了").fetchSemanticsNodes().isNotEmpty()) compose.onNodeWithText("知道了").performClick()
        runBlocking {
            val opened = app.repository.open(LocalDate.now())
            val pictures = listOf(600 to 150, 300 to 600, 400 to 200, 300 to 300).map { (width, height) ->
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.rgb(65, 133, 94)) }
                val bytes = ByteArrayOutputStream().use { output ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, output); bitmap.recycle(); output.toByteArray()
                }
                DiaryBlock(imageName = app.repository.importImage(opened.session) { ByteArrayInputStream(bytes) }, imageGroupId = "spacing")
            }
            app.repository.save(opened.session, listOf(DiaryBlock(id = "before", text = "前文第一行\n前文第二行")) + pictures +
                DiaryBlock(id = "after", text = "图片后的正文"), opened.revision + 1, "图片间距检查")
            app.repository.close(opened.session)
        }
        compose.onNodeWithText("写今天").performClick()
        compose.waitUntil(10000) { compose.onAllNodesWithContentDescription("日记图片").fetchSemanticsNodes().size == 4 }
        checkSpacing()
        val pictures = compose.onAllNodesWithContentDescription("日记图片").fetchSemanticsNodes().map { it.boundsInRoot }
        pictures.forEach { assertEquals(pictures.first().height, it.height, 1f) }
        saveScreen("image-spacing-read")
        compose.onNodeWithText("编辑").performClick()
        compose.runOnIdle {
            val keyboard = compose.activity.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
            keyboard.hideSoftInputFromWindow(compose.activity.window.decorView.windowToken, 0)
        }
        compose.onNodeWithTag("diary-content").performScrollToIndex(0)
        checkSpacing()
        saveScreen("image-spacing-edit")
        compose.onNodeWithTag("diary-text-after").performTextReplacement("图片后的正文已修改")
        compose.onNodeWithText("完成").performClick()
        compose.waitUntil(10000) { compose.onAllNodesWithText("编辑").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("图片后的正文已修改").assertExists()
        compose.onNodeWithText("前文第一行\n前文第二行").assertExists()
        checkSpacing()
    }

    private fun checkSpacing() {
        val before = compose.onNodeWithTag("diary-text-before").getUnclippedBoundsInRoot()
        val group = compose.onNodeWithTag("image-group-spacing").getUnclippedBoundsInRoot()
        val after = compose.onNodeWithTag("diary-text-after").getUnclippedBoundsInRoot()
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithTag("diary-text-before").performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        val expected = with(layout.layoutInput.density) {
            ((layout.getLineBaseline(1) - layout.getLineBaseline(0)).toDp() - layout.layoutInput.style.fontSize.toDp()).value
        }
        assertEquals("Text density=${layout.layoutInput.density}, baselines=${layout.getLineBaseline(0)},${layout.getLineBaseline(1)}, before=$before, group=$group",
            expected, (group.top - before.bottom).value, 1f)
        assertEquals(expected, (after.top - group.bottom).value, 1f)
    }

    private fun saveScreen(name: String) {
        val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()!!
        File(compose.activity.getExternalFilesDir(null), "$name-api${android.os.Build.VERSION.SDK_INT}.png")
            .outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
}
