package com.localdiary.app

import android.graphics.Bitmap
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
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
import com.localdiary.app.ui.LocalImageContent
import com.localdiary.app.ui.localBitmap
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

    @Test fun croppedStaticFormatsDisplayTheirActualPixels() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(context.cacheDir, "display-format-test-${System.nanoTime()}")
        val store = ImageStore(directory)
        val names = listOf(Bitmap.CompressFormat.PNG, Bitmap.CompressFormat.JPEG, Bitmap.CompressFormat.WEBP).map { format ->
            val bitmap = Bitmap.createBitmap(1200, 800, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.GREEN) }
            val bytes = ByteArrayOutputStream().use { output ->
                bitmap.compress(format, 95, output); bitmap.recycle(); output.toByteArray()
            }
            store.import("test") { ByteArrayInputStream(bytes) }
        }
        val selected = mutableStateOf(names.first())
        try {
            compose.setContent { DiaryTheme {
                ImageGroup(listOf(EditableBlock(id = selected.value, imageName = selected.value),
                    EditableBlock(id = "reference", imageName = names.first())), store, false, {}, {})
            } }
            for (name in names) {
                compose.runOnIdle { selected.value = name }
                compose.waitUntil(10000) { compose.onAllNodesWithContentDescription("日记图片").fetchSemanticsNodes().size == 2 }
                val pixels = compose.onNodeWithTag("image-cell-$name").captureToImage().toPixelMap()
                assertTrue(pixels[pixels.width / 2, pixels.height / 2].green > .9f)
                assertTrue(pixels[pixels.width / 2, pixels.height / 2].red < .1f)
            }
        } finally { directory.deleteRecursively() }
    }

    @Test fun pagePreviewPreservesFineTextDetailComparedWithLegacyThumbnail() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(context.cacheDir, "image-quality-test-${System.nanoTime()}")
        val store = ImageStore(directory)
        val blocks = listOf(1440 to 6000, 1440 to 720).mapIndexed { index, (width, height) ->
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
                eraseColor(android.graphics.Color.WHITE)
                val canvas = android.graphics.Canvas(this)
                val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    color = android.graphics.Color.BLACK; textSize = 80f
                }
                canvas.drawText("清晰度对照 0123456789", 40f, height / 2f - 110f, paint)
                if (index == 0) {
                    for (x in 0 until width step 8) canvas.drawRect(x.toFloat(), height / 2f - 60,
                        x + 4f, height / 2f + 60, paint)
                }
            }
            val bytes = ByteArrayOutputStream().use { output ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, output); bitmap.recycle(); output.toByteArray()
            }
            EditableBlock(imageName = store.import("test") { ByteArrayInputStream(bytes) }, imageGroupId = "quality")
        }
        try {
            compose.setContent { DiaryTheme { Column {
                Text("旧缩略图（对照）")
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    blocks.forEachIndexed { index, block ->
                        Box(Modifier.weight(1f).testTag("legacy-$index")) {
                            LocalImageContent(localBitmap(block.imageName!!, store, 600),
                                Modifier.fillMaxWidth().aspectRatio(2f), ContentScale.Crop)
                        }
                    }
                }
                Text("修正版：按显示像素加载")
                ImageGroup(blocks, store, false, {}, {})
            } } }
            compose.waitUntil(10000) { compose.onAllNodesWithContentDescription("日记图片").fetchSemanticsNodes().size == 4 }
            fun detailRange(pixels: androidx.compose.ui.graphics.PixelMap): Float {
                val values = (pixels.width / 5 until pixels.width * 4 / 5).map { pixels[it, pixels.height / 2].red }
                return values.maxOrNull()!! - values.minOrNull()!!
            }
            val legacy = compose.onNodeWithTag("legacy-0").captureToImage().toPixelMap()
            val improved = compose.onNodeWithTag("image-cell-${blocks[0].id}").captureToImage().toPixelMap()
            assertTrue("Fine detail must survive instead of enlarging an undersized thumbnail",
                detailRange(improved) > detailRange(legacy) + .2f)
            val screen = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()!!
            File(context.getExternalFilesDir(null), "image-quality-text-comparison-api${android.os.Build.VERSION.SDK_INT}.png")
                .outputStream().use { screen.compress(Bitmap.CompressFormat.PNG, 100, it) }
            screen.recycle()
        } finally { directory.deleteRecursively() }
    }

    @Test fun singlePortraitFitsHeightWithoutCroppingAndLandscapeKeepsWidth() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(context.cacheDir, "portrait-size-test-${System.nanoTime()}")
        val store = ImageStore(directory)
        val all = listOf(600 to 2400, 1200 to 600).map { (width, height) ->
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
                eraseColor(android.graphics.Color.GREEN)
                android.graphics.Canvas(this).apply {
                    drawRect(0f, 0f, width.toFloat(), height / 3f, android.graphics.Paint().apply { color = android.graphics.Color.RED })
                    drawRect(0f, height * 2f / 3f, width.toFloat(), height.toFloat(), android.graphics.Paint().apply { color = android.graphics.Color.BLUE })
                }
            }
            val bytes = ByteArrayOutputStream().use { output ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, output); bitmap.recycle(); output.toByteArray()
            }
            EditableBlock(imageName = store.import("test") { ByteArrayInputStream(bytes) }, imageGroupId = "single")
        }
        val current = mutableStateOf(listOf(all.first()))
        try {
            compose.setContent { DiaryTheme { ImageGroup(current.value, store, true, {}, {}) } }
            compose.waitUntil(10000) { compose.onAllNodesWithContentDescription("日记图片").fetchSemanticsNodes().size == 1 }
            val portraitNode = compose.onNodeWithTag("image-cell-${all[0].id}")
            val portrait = portraitNode.getUnclippedBoundsInRoot()
            assertTrue((portrait.bottom - portrait.top).value <= 360.5f)
            assertEquals(.25f, (portrait.right - portrait.left).value / (portrait.bottom - portrait.top).value, .01f)
            val pixels = portraitNode.captureToImage().toPixelMap()
            assertTrue(pixels[pixels.width / 2, pixels.height / 6].red > .9f)
            assertTrue(pixels[pixels.width / 2, pixels.height * 5 / 6].blue > .9f)
            val portraitScreen = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()!!
            File(context.getExternalFilesDir(null), "image-single-portrait-api${android.os.Build.VERSION.SDK_INT}.png")
                .outputStream().use { portraitScreen.compress(Bitmap.CompressFormat.PNG, 100, it) }
            portraitScreen.recycle()
            compose.runOnIdle { current.value = listOf(all.last()) }
            compose.waitUntil(10000) { compose.onAllNodesWithContentDescription("日记图片").fetchSemanticsNodes().size == 1 }
            val landscape = compose.onNodeWithTag("image-cell-${all[1].id}").getUnclippedBoundsInRoot()
            val group = compose.onNodeWithTag("image-group-single").getUnclippedBoundsInRoot()
            assertEquals((group.right - group.left).value, (landscape.right - landscape.left).value, .5f)
            assertEquals(2f, (landscape.right - landscape.left).value / (landscape.bottom - landscape.top).value, .01f)
        } finally { directory.deleteRecursively() }
    }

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
