package com.localdiary.app.images

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.MediaStore
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class LocalPhotoPickerTest {
    @Test fun systemPickerIsLocalImageOnlyAndLimitedToFour() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        assertTrue(ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(context))
        val intent = LocalPhotoPicker().createIntent(context,
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        assertEquals(MediaStore.ACTION_PICK_IMAGES, intent.action)
        assertEquals("image/*", intent.type)
        assertTrue(intent.getBooleanExtra(Intent.EXTRA_LOCAL_ONLY, false))
        assertEquals(4, intent.getIntExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, 0))
    }

    @Test
    @Config(sdk = [28])
    fun missingPickerCannotSilentlyOpenDocuments() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        assertFalse(ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(context))
        assertThrows(ActivityNotFoundException::class.java) {
            LocalPhotoPicker().createIntent(context, PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
    }
}
