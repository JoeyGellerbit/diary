package com.localdiary.app

import android.graphics.Bitmap
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.localdiary.app.images.ImageStore
import com.localdiary.app.ui.DiaryTheme
import com.localdiary.app.ui.EditableBlock
import com.localdiary.app.ui.ImageGroup
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ImageGroupTest {
    @get:Rule val compose = createComposeRule()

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
