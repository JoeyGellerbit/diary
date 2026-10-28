package com.localdiary.app.images

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts

class LocalPhotoPicker : ActivityResultContracts.PickMultipleVisualMedia(4) {
    override fun createIntent(context: Context, input: PickVisualMediaRequest): Intent =
        super.createIntent(context, input).apply {
            if (action == Intent.ACTION_OPEN_DOCUMENT) throw ActivityNotFoundException("此设备需要使用应用内相册")
            putExtra(Intent.EXTRA_LOCAL_ONLY, true)
        }
}

enum class PhotoAccess { None, Selected, Full }

fun photoPermissions(sdk: Int = Build.VERSION.SDK_INT): Array<String> = when {
    sdk >= 34 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
    sdk >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES)
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
}

fun photoAccess(sdk: Int = Build.VERSION.SDK_INT, granted: (String) -> Boolean): PhotoAccess = when {
    granted(if (sdk >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE) -> PhotoAccess.Full
    sdk >= 34 && granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) -> PhotoAccess.Selected
    else -> PhotoAccess.None
}

fun photoAccess(context: Context): PhotoAccess = photoAccess {
    context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
}

data class GalleryPhoto(val uri: Uri, val albumId: String, val albumName: String)

fun localPhotos(resolver: ContentResolver): List<GalleryPhoto> {
    val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    val projection = arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.BUCKET_ID, MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
    val cursor = resolver.query(collection, projection, null, null,
        "${MediaStore.Images.Media.DATE_ADDED} DESC, ${MediaStore.Images.Media._ID} DESC")
        ?: throw java.io.IOException("无法读取本地相册")
    return cursor.use {
        val photos = mutableListOf<GalleryPhoto>()
        while (it.moveToNext()) {
            photos += GalleryPhoto(ContentUris.withAppendedId(collection, it.getLong(0)),
                it.getString(1) ?: "", it.getString(2)?.takeIf(String::isNotBlank) ?: "其他图片")
        }
        photos
    }
}
