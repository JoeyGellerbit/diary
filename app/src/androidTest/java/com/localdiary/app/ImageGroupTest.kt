package com.localdiary.app

import android.graphics.Bitmap
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.graphics.toPixelMap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.localdiary.app.images.ImageStore
import com.localdiary.app.ui.DiaryTheme
import com.localdiary.app.ui.EditableBlock
import com.localdiary.app.ui.ImageGroup
import com.localdiary.app.ui.ImagePreview
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalTestApi::class)
class ImageGroupTest {
    @get:Rule val compose = createComposeRule()

    @Test fun shortestImageSetsHeightCenteredCropKeepsFullPreview() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertTrue(context.packageName.endsWith(".debug"))
        val directory = File(context.cacheDir, "image-crop-test-${System.nanoTime()}")
        val store = ImageStore(directory)
        val blocks = listOf(600 to 150, 300 to 600).mapIndexed { index, (width, height) ->
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
                eraseColor(android.graphics.Color.GREEN)
                if (index == 1) android.graphics.Canvas(this).apply {
                    drawRect(0f, 0f, width.toFloat(), height / 3f,
                        android.graphics.Paint().apply { color = android.graphics.Color.RED })
                    drawRect(0f, height * 2f / 3f, width.toFloat(), height.toFloat(),
                        android.graphics.Paint().apply { color = android.graphics.Color.BLUE })
                }
            }
            val bytes = ByteArrayOutputStream().use { output ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, output); bitmap.recycle(); output.toByteArray()
            }
            EditableBlock(imageName = store.import("test") { ByteArrayInputStream(bytes) }, imageGroupId = "crop")
        }
        val preview = mutableStateOf<String?>(null)
        try {
            compose.setContent { DiaryTheme {
                ImageGroup(blocks, store, true, { preview.value = it }, {})
                preview.value?.let { ImagePreview(it, store) { preview.value = null } }
            } }
            compose.waitUntil(10000) { compose.onAllNodesWithContentDescription("日记图片").fetchSemanticsNodes().size == 2 }
            val first = compose.onNodeWithTag("image-cell-${blocks[0].id}").getUnclippedBoundsInRoot()
            val secondNode = compose.onNodeWithTag("image-cell-${blocks[1].id}")
            val second = secondNode.getUnclippedBoundsInRoot()
            assertEquals((first.right - first.left).value / 4, (first.bottom - first.top).value, 1f)
            assertEquals((first.bottom - first.top).value, (second.bottom - second.top).value, .1f)
            val cropped = secondNode.captureToImage().toPixelMap()
            for (fraction in listOf(.2f, .5f, .8f)) {
                val color = cropped[cropped.width / 2, (cropped.height * fraction).toInt()]
                assertTrue("Thumbnail must show the middle green band", color.green > .9f && color.red < .1f && color.blue < .1f)
            }
            secondNode.onChildren().filter(hasClickAction()).onFirst().performClick()
            val full = compose.onNode(hasContentDescription("日记图片") and hasAnyAncestor(isDialog()))
            compose.waitUntil(10000) { compose.onAllNodes(hasContentDescription("日记图片") and hasAnyAncestor(isDialog())).fetchSemanticsNodes().size == 1 }
            val bounds = full.fetchSemanticsNode().boundsInRoot
            var screen = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()!!
            var top = android.graphics.Color.BLACK
            var bottom = android.graphics.Color.BLACK
            compose.waitUntil(10000) {
                screen.recycle()
                screen = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()!!
                top = screen.getPixel(bounds.center.x.toInt(), (bounds.top + bounds.height / 6).toInt())
                bottom = screen.getPixel(bounds.center.x.toInt(), (bounds.top + bounds.height * 5 / 6).toInt())
                android.graphics.Color.red(top) > 230 && android.graphics.Color.blue(top) < 25 &&
                    android.graphics.Color.blue(bottom) > 230 && android.graphics.Color.red(bottom) < 25
            }
            File(context.getExternalFilesDir(null), "image-crop-full-preview-api${android.os.Build.VERSION.SDK_INT}.png")
                .outputStream().use { screen.compress(Bitmap.CompressFormat.PNG, 100, it) }
            File(context.getExternalFilesDir(null), "image-crop-preview-bounds.txt").writeText(bounds.toString())
            assertTrue("Preview must retain the top red band", android.graphics.Color.red(top) > 230 && android.graphics.Color.blue(top) < 25)
            assertTrue("Preview must retain the bottom blue band", android.graphics.Color.blue(bottom) > 230 && android.graphics.Color.red(bottom) < 25)
            screen.recycle()
            compose.onNodeWithText("返回日记").performClick()
            compose.onNodeWithTag("image-group-crop").assertExists()
        } finally { directory.deleteRecursively() }
    }

    @Test fun countsReflowMenuDismissesAndDeleteNeedsNoConfirmation() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        assertTrue(context.packageName.endsWith(".debug"))
        val directory = File(context.cacheDir, "image-group-test-${System.nanoTime()}")
        val store = ImageStore(directory)
        val all = List(4) { index ->
            val bitmap = Bitmap.createBitmap(160 + index * 20, 120, Bitmap.Config.ARGB_8888).apply {
                eraseColor(listOf(0xff62926d, 0xffbf8257, 0xff6187b5, 0xffa575a3)[index].toInt())
            }
            val bytes = ByteArrayOutputStream().use { output ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, output); bitmap.recycle(); output.toByteArray()
            }
            EditableBlock(imageName = store.import("test") { ByteArrayInputStream(bytes) }, imageGroupId = "group")
        }
        val blocks = mutableStateOf(all)
        var previews = 0
        try {
            compose.setContent { DiaryTheme {
                if (blocks.value.isNotEmpty()) ImageGroup(blocks.value, store, true,
                    { previews++ }, { id -> blocks.value = blocks.value.filterNot { it.id == id } })
            } }
            for (count in listOf(4, 3, 2, 1)) {
                compose.waitUntil(10000) { compose.onAllNodesWithContentDescription("日记图片").fetchSemanticsNodes().size == count }
                val bounds = blocks.value.map { compose.onNodeWithTag("image-cell-${it.id}").getUnclippedBoundsInRoot() }
                if (count == 4) {
                    assertEquals(bounds[0].top, bounds[1].top)
                    assertEquals(bounds[2].top, bounds[3].top)
                    assertTrue(bounds[2].top > bounds[0].bottom)
                } else bounds.forEach { assertEquals(bounds[0].top, it.top) }
                bounds.forEach { assertTrue((it.right - it.left).value >= 48); assertTrue(it.right <= bounds.last().right || count == 4) }
                val image = compose.onNodeWithTag("image-cell-${blocks.value.first().id}")
                compose.onNodeWithText("移除图片").assertDoesNotExist()
                image.onChildren().filter(hasClickAction()).onFirst().performTouchInput { longClick() }
                compose.onNodeWithText("删除图片").assertExists()
                assertEquals(0, previews)
                if (count == 4) {
                    val screenshot = instrumentation.uiAutomation.takeScreenshot()!!
                    File(context.getExternalFilesDir(null), "image-group-menu-api${android.os.Build.VERSION.SDK_INT}.png")
                        .outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    screenshot.recycle()
                    android.os.ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand("input keyevent 4")).use { it.readBytes() }
                    compose.waitUntil(10000) { compose.onAllNodesWithText("删除图片").fetchSemanticsNodes().isEmpty() }
                    compose.onNodeWithText("删除图片").assertDoesNotExist()
                    assertEquals(4, blocks.value.size)
                    image.onChildren().filter(hasClickAction()).onFirst().performTouchInput { longClick() }
                }
                compose.onNodeWithText("删除图片").performClick()
                compose.onNodeWithText("移除这张图片？").assertDoesNotExist()
                compose.runOnIdle { assertEquals(count - 1, blocks.value.size) }
            }
        } finally { directory.deleteRecursively() }
    }
}
