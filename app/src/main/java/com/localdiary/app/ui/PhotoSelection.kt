package com.localdiary.app.ui

import android.content.ActivityNotFoundException
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.Settings
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.localdiary.app.images.GalleryPhoto
import com.localdiary.app.images.LocalPhotoPicker
import com.localdiary.app.images.PhotoAccess
import com.localdiary.app.images.localPhotos
import com.localdiary.app.images.photoAccess
import com.localdiary.app.images.photoPermissions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun rememberPhotoSelection(onSelected: (List<Uri>) -> Unit, onCancel: () -> Unit, onError: (String) -> Unit): () -> Unit {
    val context = LocalContext.current
    var showGallery by rememberSaveable { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(LocalPhotoPicker()) { uris ->
        when {
            uris.isEmpty() -> onCancel()
            uris.size > 4 -> { onCancel(); onError("每次最多插入 4 张图片，请重新选择。") }
            else -> onSelected(uris)
        }
    }
    if (showGallery) GalleryPicker(onSelected = {
        showGallery = false
        onSelected(it)
    }, onCancel = { showGallery = false; onCancel() })

    return {
        if (ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(context)) {
            try {
                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            } catch (_: ActivityNotFoundException) {
                onCancel()
                onError("系统照片选择器无法打开，请稍后重试。")
            }
        } else showGallery = true
    }
}

@Composable
internal fun GalleryPicker(onSelected: (List<Uri>) -> Unit, onCancel: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var refresh by remember { mutableIntStateOf(0) }
    var requested by rememberSaveable { mutableStateOf(false) }
    var albumTab by rememberSaveable { mutableStateOf(false) }
    var albumId by rememberSaveable { mutableStateOf<String?>(null) }
    var selected by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var selectionNotice by remember { mutableStateOf(false) }
    val access = remember(refresh) { photoAccess(context) }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh++ }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) refresh++ }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(Unit) {
        if (!requested && access == PhotoAccess.None) {
            requested = true
            permissions.launch(photoPermissions())
        }
    }
    val result by produceState<Result<List<GalleryPhoto>>?>(null, access, refresh) {
        value = null
        if (access != PhotoAccess.None) value = withContext(Dispatchers.IO) {
            try { Result.success(localPhotos(context.contentResolver)) }
            catch (error: Exception) {
                if (error is CancellationException) throw error
                Result.failure(error)
            }
        }
    }
    val photos = result?.getOrNull().orEmpty()
    LaunchedEffect(result) {
        result?.onSuccess { available ->
            val accessible = available.map { it.uri.toString() }.toSet()
            selected = selected.filter { it in accessible }
        }
    }
    val chosen = selected.mapNotNull { uri -> photos.firstOrNull { it.uri.toString() == uri } }
    Dialog(onDismissRequest = onCancel, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Scaffold(topBar = {
                Column {
                    Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = onCancel) { Text("取消") }
                        TextButton(onClick = { albumTab = false; albumId = null }) {
                            Text("所有照片", color = if (!albumTab) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                        }
                        TextButton(onClick = { albumTab = true; albumId = null }) {
                            Text("相册", color = if (albumTab) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                        }
                    }
                    if (access == PhotoAccess.Selected) Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("仅显示已授权照片", modifier = Modifier.weight(1f))
                        TextButton(onClick = { permissions.launch(photoPermissions()) }) { Text("调整授权照片") }
                    }
                    if (albumTab && albumId != null) TextButton(onClick = { albumId = null }) {
                        Text("返回相册 · ${photos.firstOrNull { it.albumId == albumId }?.albumName ?: "相册"}")
                    }
                }
            }, bottomBar = {
                Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("已选 ${chosen.size}/4 张")
                        if (selectionNotice) Text("每次最多选择 4 张", color = MaterialTheme.colorScheme.error)
                    }
                    Button(onClick = { onSelected(chosen.map { it.uri }) }, enabled = chosen.isNotEmpty() && access != PhotoAccess.None) {
                        Text("插入图片")
                    }
                }
            }) { padding ->
                Box(Modifier.fillMaxSize().padding(padding)) {
                    when {
                        access == PhotoAccess.None -> Column(Modifier.align(Alignment.Center).padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text("需要相册访问权限", style = MaterialTheme.typography.titleMedium)
                            Text("允许访问照片后，即可从相册选择图片。你也可以取消，继续写日记。")
                            Button(onClick = { permissions.launch(photoPermissions()) }) { Text("允许访问照片") }
                            TextButton(onClick = {
                                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
                            }) { Text("打开系统设置") }
                        }
                        result == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                        result!!.isFailure -> Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("相册读取失败，请检查照片权限后重试。")
                            TextButton(onClick = { refresh++ }) { Text("重试") }
                        }
                        photos.isEmpty() -> Text("暂无可访问的本地照片", Modifier.align(Alignment.Center))
                        albumTab && albumId == null -> {
                            val albums = photos.groupBy { it.albumId }.values.toList()
                            LazyVerticalGrid(GridCells.Adaptive(140.dp), contentPadding = PaddingValues(12.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                                items(albums, key = { it.first().albumId }) { album ->
                                    Column(Modifier.clickable { albumId = album.first().albumId }) {
                                        PhotoThumbnail(album.first(), Modifier.fillMaxWidth().aspectRatio(1f))
                                        Text(album.first().albumName, style = MaterialTheme.typography.titleSmall)
                                        Text("${album.size} 张", style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                        }
                        else -> LazyVerticalGrid(GridCells.Adaptive(100.dp), contentPadding = PaddingValues(4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            items(if (albumTab) photos.filter { it.albumId == albumId } else photos, key = { it.uri.toString() }) { photo ->
                                val uri = photo.uri.toString()
                                val isSelected = uri in selected
                                Box(Modifier.aspectRatio(1f).border(if (isSelected) 3.dp else 0.dp, MaterialTheme.colorScheme.primary)
                                    .clickable {
                                        when {
                                            isSelected -> { selected = selected - uri; selectionNotice = false }
                                            selected.size < 4 -> { selected = selected + uri; selectionNotice = false }
                                            else -> selectionNotice = true
                                        }
                                    }
                                    .semantics { contentDescription = "选择照片 ${photo.uri.lastPathSegment}" }) {
                                    PhotoThumbnail(photo, Modifier.fillMaxSize())
                                    if (isSelected) Text("${selected.indexOf(uri) + 1}", Modifier.align(Alignment.TopEnd).background(MaterialTheme.colorScheme.primary).padding(4.dp),
                                        color = MaterialTheme.colorScheme.onPrimary)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PhotoThumbnail(photo: GalleryPhoto, modifier: Modifier) {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(null, photo.uri) {
        value = withContext(Dispatchers.IO) {
            try { thumbnail(context, photo.uri) }
            catch (error: Exception) {
                if (error is CancellationException) throw error
                null
            }
        }
    }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
        if (bitmap != null) Image(bitmap!!.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Text("暂无预览", style = MaterialTheme.typography.labelSmall)
    }
}

@Suppress("DEPRECATION")
private fun thumbnail(context: Context, uri: Uri): Bitmap? = if (Build.VERSION.SDK_INT >= 29) {
    context.contentResolver.loadThumbnail(uri, Size(240, 240), null)
} else MediaStore.Images.Thumbnails.getThumbnail(context.contentResolver, ContentUris.parseId(uri), MediaStore.Images.Thumbnails.MINI_KIND, null)
