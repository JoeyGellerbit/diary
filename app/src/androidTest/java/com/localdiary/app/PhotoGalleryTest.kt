package com.localdiary.app

import android.content.ContentValues
import android.graphics.Bitmap
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.localdiary.app.ui.DiaryTheme
import com.localdiary.app.ui.GalleryPicker
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PhotoGalleryTest {
    @get:Rule val compose = createComposeRule()

    @Test fun albumSelectionRequiresConfirmationAndCancelDoesNotImport() {
        assumeTrue(Build.VERSION.SDK_INT >= 29)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        assertTrue(context.packageName.endsWith(".debug"))
        val selectedOnly = InstrumentationRegistry.getArguments().getString("photoAccess") == "selected"
        if (selectedOnly) {
            assumeTrue(Build.VERSION.SDK_INT >= 34)
            assertNotEquals(PackageManager.PERMISSION_GRANTED, context.checkSelfPermission("android.permission.READ_MEDIA_IMAGES"))
        }
        val permission = when {
            selectedOnly -> "android.permission.READ_MEDIA_VISUAL_USER_SELECTED"
            Build.VERSION.SDK_INT >= 33 -> "android.permission.READ_MEDIA_IMAGES"
            else -> "android.permission.READ_EXTERNAL_STORAGE"
        }
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand("pm grant ${context.packageName} $permission")).use { it.readBytes() }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "diary-gallery-test-${System.nanoTime()}.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/DiaryGalleryTest")
        })!!
        try {
            val bitmap = Bitmap.createBitmap(80, 60, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.GREEN) }
            resolver.openOutputStream(uri)!!.use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            bitmap.recycle()
            var imported: List<Uri>? = null
            var canceled = false
            compose.setContent { DiaryTheme { GalleryPicker(onSelected = { imported = it }, onCancel = { canceled = true }) } }
            compose.waitUntil(10000) { compose.onAllNodesWithContentDescription("选择照片 ${uri.lastPathSegment}").fetchSemanticsNodes().isNotEmpty() }
            if (selectedOnly) {
                compose.onNodeWithText("仅显示已授权照片").assertExists()
                saveScreen("photo-partial-gallery-api35.png")
                compose.onNodeWithText("调整授权照片").performClick()
                val keepSelection = "com.android.permissioncontroller:id/permission_dont_allow_more_selected_button"
                compose.waitUntil(10000) {
                    instrumentation.uiAutomation.rootInActiveWindow?.findAccessibilityNodeInfosByViewId(keepSelection)?.any { it.isVisibleToUser } == true
                }
                saveScreen("photo-partial-adjust-api35.png")
                assertTrue(instrumentation.uiAutomation.rootInActiveWindow.findAccessibilityNodeInfosByViewId(keepSelection)
                    .first().performAction(AccessibilityNodeInfo.ACTION_CLICK))
                compose.waitUntil(10000) { instrumentation.uiAutomation.rootInActiveWindow?.packageName?.toString() == context.packageName }
                compose.waitUntil(10000) { compose.onAllNodesWithText("仅显示已授权照片").fetchSemanticsNodes().isNotEmpty() }
            }
            compose.onNodeWithText("插入图片").assertIsNotEnabled()
            compose.onNodeWithText("相册", substring = false).performClick()
            compose.onNodeWithText("DiaryGalleryTest").performClick()
            compose.onNodeWithContentDescription("选择照片 ${uri.lastPathSegment}").performClick()
            compose.runOnIdle { assertNull(imported) }
            compose.onNodeWithText("插入图片").assertIsEnabled().performClick()
            compose.runOnIdle { assertEquals(listOf(uri), imported); imported = null }
            compose.onNodeWithText("取消").performClick()
            compose.runOnIdle { assertTrue(canceled); assertNull(imported) }
        } finally { resolver.delete(uri, null, null) }
    }

    @Test fun multiplePhotosKeepOrderAcrossAlbumsAndRejectFifthSelection() {
        assumeTrue(Build.VERSION.SDK_INT >= 29)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        assertTrue(context.packageName.endsWith(".debug"))
        val selectedOnly = InstrumentationRegistry.getArguments().getString("photoAccess") == "selected"
        val permission = if (selectedOnly) "android.permission.READ_MEDIA_VISUAL_USER_SELECTED"
            else if (Build.VERSION.SDK_INT >= 33) "android.permission.READ_MEDIA_IMAGES" else "android.permission.READ_EXTERNAL_STORAGE"
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand("pm grant ${context.packageName} $permission")).use { it.readBytes() }
        val resolver = context.contentResolver
        val uris = (0..4).map { index ->
            resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "diary-batch-${System.nanoTime()}-$index.png")
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/DiaryBatch${if (index < 3) "A" else "B"}")
            })!!.also { uri ->
                val bitmap = Bitmap.createBitmap(80, 60, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.BLUE) }
                resolver.openOutputStream(uri)!!.use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }; bitmap.recycle()
            }
        }
        try {
            var imported: List<Uri>? = null
            compose.setContent { DiaryTheme { GalleryPicker(onSelected = { imported = it }, onCancel = {}) } }
            compose.waitUntil(10000) { compose.onAllNodesWithContentDescription("选择照片 ${uris[0].lastPathSegment}").fetchSemanticsNodes().isNotEmpty() }
            fun choose(index: Int) { compose.onNodeWithContentDescription("选择照片 ${uris[index].lastPathSegment}").performScrollTo().performClick() }
            choose(0); choose(1)
            compose.onNodeWithText("相册", substring = false).performClick()
            compose.onNodeWithText("DiaryBatchB").performClick()
            choose(3); choose(4)
            compose.onNodeWithText("已选 4/4 张").assertExists()
            compose.onNodeWithText("所有照片").performClick()
            choose(2)
            compose.onNodeWithText("每次最多选择 4 张").assertExists()
            compose.onNodeWithText("已选 4/4 张").assertExists()
            compose.runOnIdle { assertNull(imported) }
            choose(1); choose(2)
            compose.onNodeWithText("插入图片").performClick()
            compose.runOnIdle { assertEquals(listOf(uris[0], uris[3], uris[4], uris[2]), imported) }
        } finally { uris.forEach { resolver.delete(it, null, null) } }
    }

    private fun saveScreen(name: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val bitmap = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
        java.io.File(instrumentation.targetContext.getExternalFilesDir(null), name).outputStream().use {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
        bitmap.recycle()
    }
}
