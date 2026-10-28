package com.localdiary.app

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import androidx.core.content.res.ResourcesCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.max
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalTestApi::class)
class TitleAppearanceTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val sample = "春风拂面，记录生活"

    @Test fun bundledTitleFontAndCenterSurviveSaveReopenAndEditing() {
        val app = compose.activity.application as DiaryApplication
        assertTrue(app.packageName.endsWith(".debug"))
        if (compose.onAllNodesWithText("知道了").fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithText("知道了").performClick()
        }
        runBlocking {
            val old = app.repository.open(LocalDate.now())
            if (old.exists) app.repository.delete(old.session) else app.repository.close(old.session)
        }
        assertDistinctChineseGlyphs()
        compose.onNodeWithText("写今天").performClick()
        compose.waitUntil { compose.onAllNodesWithTag("diary-title").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("diary-title").performTextReplacement(sample)
        compose.onNodeWithContentDescription("日记文字").performTextReplacement(sample)
        assertTitleAppearance(sample)
        saveScreen("kai-title-edit")

        compose.onNodeWithText("完成").performClick()
        waitForReading()
        assertTitleAppearance(sample)
        saveScreen("kai-title-saved")
        compose.onNodeWithText("返回").performClick()
        compose.waitUntil { compose.onAllNodesWithText("写今天").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(sample).performClick()
        waitForReading()
        assertTitleAppearance(sample)
        compose.activityRule.scenario.recreate()
        waitForReading()
        assertTitleAppearance(sample)
        saveScreen("kai-title-reopened")

        compose.onNodeWithText("编辑").performClick()
        assertTitleAppearance(sample)
        compose.onNodeWithTag("diary-title").performTextReplacement("")
        compose.onNodeWithText("完成").performClick()
        waitForReading()
        assertTitleAppearance("无标题")
        compose.onNodeWithText(sample).assertExists()
        saveScreen("kai-title-blank")
        runBlocking {
            val restored = app.repository.open(LocalDate.now())
            assertEquals("", restored.title)
            assertEquals(sample, restored.blocks.single().text)
            app.repository.close(restored.session)
        }
    }

    private fun waitForReading() {
        compose.waitUntil { compose.onAllNodesWithText("编辑").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
    }

    private fun assertTitleAppearance(text: String) {
        val node = compose.onNodeWithTag("diary-title")
        node.assertTextContains(text)
        val layouts = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val style = layouts.single().layoutInput.style
        assertEquals(20.sp, style.fontSize)
        assertEquals(FontWeight.Bold, style.fontWeight)
        assertEquals(TextAlign.Center, style.textAlign)
        assertEquals(FontFamily(Font(R.font.fz_xiaobiaosong)), style.fontFamily)
        val titleBounds = node.fetchSemanticsNode().boundsInRoot
        val contentBounds = compose.onNodeWithTag("diary-content").fetchSemanticsNode().boundsInRoot
        assertEquals("Title container must center in the page", contentBounds.center.x, titleBounds.center.x, 1f)

        val pixels = node.captureToImage().toPixelMap()
        val background = pixels[0, pixels.height - 1]
        var left = pixels.width
        var right = -1
        for (y in 0 until pixels.height) for (x in 0 until pixels.width) {
            val pixel = pixels[x, y]
            val contrast = max(max(abs(pixel.red - background.red), abs(pixel.green - background.green)),
                max(abs(pixel.blue - background.blue), abs(pixel.alpha - background.alpha)))
            if (contrast > .4f) { left = minOf(left, x); right = maxOf(right, x) }
        }
        assertTrue("Title glyphs must be visible", right >= left)
        assertEquals("Rendered title must remain centered", pixels.width / 2f, (left + right + 1) / 2f, 8f)
    }

    private fun assertDistinctChineseGlyphs() {
        val paint = Paint().apply {
            textSize = 48f
            typeface = requireNotNull(ResourcesCompat.getFont(compose.activity, R.font.fz_xiaobiaosong))
        }
        val titleGlyphs = Path()
        paint.getTextPath(sample, 0, sample.length, 0f, 0f, titleGlyphs)
        val body = Path()
        paint.typeface = Typeface.DEFAULT
        paint.getTextPath(sample, 0, sample.length, 0f, 0f, body)
        assertFalse(titleGlyphs.isEmpty)
        assertFalse("Bundled Chinese glyphs must differ from the body font",
            titleGlyphs.approximate(.5f).contentEquals(body.approximate(.5f)))
    }

    private fun saveScreen(name: String) {
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        File(compose.activity.getExternalFilesDir(null), "$name.png").outputStream().use {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }
}
