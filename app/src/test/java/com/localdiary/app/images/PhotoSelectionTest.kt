package com.localdiary.app.images

import android.Manifest
import org.junit.Assert.*
import org.junit.Test

class PhotoSelectionTest {
    @Test fun permissionRequestsMatchSupportedAndroidVersions() {
        for (sdk in listOf(26, 29, 32)) assertArrayEquals(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE), photoPermissions(sdk))
        assertArrayEquals(arrayOf(Manifest.permission.READ_MEDIA_IMAGES), photoPermissions(33))
        for (sdk in listOf(34, 35)) assertArrayEquals(arrayOf(Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED), photoPermissions(sdk))
    }

    @Test fun partialPhotoGrantIsUsableAndRevocationIsDetected() {
        val granted = mutableSetOf(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        assertEquals(PhotoAccess.Selected, photoAccess(34, granted::contains))
        granted += Manifest.permission.READ_MEDIA_IMAGES
        assertEquals(PhotoAccess.Full, photoAccess(34, granted::contains))
        granted.clear()
        assertEquals(PhotoAccess.None, photoAccess(34, granted::contains))
        assertEquals(PhotoAccess.None, photoAccess(35, granted::contains))
    }

    @Test fun oldAndNewReadGrantsAreNotConfused() {
        assertEquals(PhotoAccess.Full, photoAccess(26) { it == Manifest.permission.READ_EXTERNAL_STORAGE })
        assertEquals(PhotoAccess.None, photoAccess(33) { it == Manifest.permission.READ_EXTERNAL_STORAGE })
        assertEquals(PhotoAccess.Full, photoAccess(33) { it == Manifest.permission.READ_MEDIA_IMAGES })
        assertEquals(PhotoAccess.None, photoAccess(33) { it == Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED })
    }
}
