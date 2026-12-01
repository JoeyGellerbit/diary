package com.localdiary.app.ui

import android.app.Activity
import android.app.PendingIntent
import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.localdiary.app.data.DiarySummary
import com.localdiary.app.R
import com.localdiary.app.images.ImageStore
import com.localdiary.app.sync.SyncProgress
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val dateFormat = DateTimeFormatter.ofPattern("yyyy年M月d日", Locale.SIMPLIFIED_CHINESE)
private val timeFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.SIMPLIFIED_CHINESE)
private val DiaryTitleFont = FontFamily(Font(R.font.fz_xiaobiaosong))

internal fun formatLastEditedTime(timestamp: Long, zoneId: ZoneId = ZoneId.systemDefault()): String =
    Instant.ofEpochMilli(timestamp).atZone(zoneId).toLocalTime().format(timeFormat)

@Composable
fun DiaryApp(viewModel: DiaryViewModel, images: ImageStore) {
    val editor by viewModel.editor
    val today by viewModel.today.collectAsStateWithLifecycle()
    val summaries by viewModel.summaries.collectAsStateWithLifecycle()
    val effectiveDiaryCount by viewModel.effectiveDiaryCount.collectAsStateWithLifecycle()
    val pendingSyncCount by viewModel.pendingSyncCount.collectAsStateWithLifecycle()
    val backupState by viewModel.backupState.collectAsStateWithLifecycle()
    val loading by viewModel.loading.collectAsStateWithLifecycle()
    val notice by viewModel.notice.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var showStats by rememberSaveable { mutableStateOf(false) }
    var showCalendar by rememberSaveable { mutableStateOf(false) }
    var preview by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    val homeListState = rememberLazyListState()
    var homeReturnDay by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingResolutionDeferred by remember { mutableStateOf<CompletableDeferred<Intent?>?>(null) }
    val authLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val deferred = pendingResolutionDeferred
        pendingResolutionDeferred = null
        deferred?.complete(if (result.resultCode == Activity.RESULT_OK) result.data else null)
    }
    val launchAuthResolution: suspend (PendingIntent) -> Intent? = { pendingIntent ->
        val deferred = CompletableDeferred<Intent?>()
        pendingResolutionDeferred = deferred
        try {
            authLauncher.launch(IntentSenderRequest.Builder(pendingIntent).build())
            deferred.await()
        } catch (error: Throwable) {
            if (pendingResolutionDeferred === deferred) pendingResolutionDeferred = null
            throw error
        }
    }
    val selectPhoto = rememberPhotoSelection(
        onSelected = { uris -> viewModel.importImages(uris.map { uri ->
            { context.contentResolver.openInputStream(uri) ?: throw IOException("无法读取图片") }
        }) },
        onCancel = viewModel::cancelImport,
        onError = { viewModel.notice.value = it },
    )

    BackHandler(enabled = editor != null) { viewModel.back() }

    LaunchedEffect(editor == null, loading, summaries, homeReturnDay) {
        val day = homeReturnDay
        if (editor == null && !loading && day != null) {
            val index = summaries.indexOfFirst { it.day == day }
            if (index >= 0) homeListState.scrollToItem(index)
            homeReturnDay = null
        }
    }

    if (editor == null) {
        Home(
            summaries = summaries,
            loading = loading,
            pendingSyncCount = pendingSyncCount,
            syncRunning = backupState is BackupUiState.Running,
            listState = homeListState,
            today = viewModel::openToday,
            calendar = { showCalendar = true },
            stats = { showStats = true },
            syncBackup = { viewModel.requestBackup(launchAuthResolution) },
            open = viewModel::open,
        )
    } else {
        Editor(editor!!, today, images, viewModel, onImage = { preview = it }, removeImage = viewModel::removeImage,
            delete = { confirmDelete = true }, addImage = {
                viewModel.prepareImport(selectPhoto)
            })
    }

    if (showCalendar) CalendarDialog(summaries.map { LocalDate.parse(it.day) }.toSet(), today,
        dismiss = { showCalendar = false }, select = {
            showCalendar = false
            homeReturnDay = it.toString()
            viewModel.open(it)
        })
    if (showStats) AlertDialog(
        onDismissRequest = { showStats = false },
        title = { Text("日记统计") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("已记录日记总篇数", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("$effectiveDiaryCount 篇", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Medium,
                    modifier = Modifier.testTag("stats-total-count"))
            }
        },
        confirmButton = {
            TextButton(onClick = { showStats = false }) { Text("关闭") }
        },
    )
    when (val currentBackup = backupState) {
        BackupUiState.Idle -> Unit
        is BackupUiState.Running -> {
            val progressText = when (val progress = currentBackup.progress) {
                SyncProgress.Authorizing -> "正在请求 Google 授权…"
                SyncProgress.PreparingFolders -> "正在检查 Google Drive 备份目录…"
                is SyncProgress.SyncingImages -> "正在同步图片 ${progress.current}/${progress.total}"
                is SyncProgress.SyncingDiaries -> "正在同步日记 ${progress.current}/${progress.total}"
            }
            AlertDialog(
                onDismissRequest = {},
                properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
                title = { Text("正在云备份") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(progressText, modifier = Modifier.testTag("backup-progress-text"))
                        when (val progress = currentBackup.progress) {
                            is SyncProgress.SyncingImages -> LinearProgressIndicator(
                                progress = { (progress.current.toFloat() / progress.total.coerceAtLeast(1)).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            is SyncProgress.SyncingDiaries -> LinearProgressIndicator(
                                progress = { (progress.current.toFloat() / progress.total.coerceAtLeast(1)).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            else -> LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = viewModel::cancelBackup) { Text("取消") }
                },
            )
        }
        BackupUiState.AlreadySyncedPrompt -> AlertDialog(
            onDismissRequest = viewModel::dismissBackupDialog,
            title = { Text("云备份") },
            text = {
                Text(
                    if (summaries.isEmpty()) "当前还没有可备份的日记。"
                    else "当前所有日记均已同步至 Google Drive。"
                )
            },
            confirmButton = {
                TextButton(onClick = viewModel::dismissBackupDialog) { Text("关闭") }
            },
            dismissButton = if (summaries.isNotEmpty()) {
                {
                    TextButton(onClick = { viewModel.forceFullBackup(launchAuthResolution) }) {
                        Text("重新全量备份")
                    }
                }
            } else null,
        )
        is BackupUiState.ResultDialog -> AlertDialog(
            onDismissRequest = viewModel::dismissBackupDialog,
            title = { Text(currentBackup.title) },
            text = { Text(currentBackup.message, modifier = Modifier.testTag("backup-result-message")) },
            confirmButton = {
                TextButton(onClick = viewModel::dismissBackupDialog) { Text("知道了") }
            },
        )
    }
    if (notice != null) AlertDialog(onDismissRequest = { viewModel.notice.value = null }, title = { Text("操作未完成") },
        text = { Text(notice!!) }, confirmButton = { TextButton(onClick = { viewModel.notice.value = null }) { Text("知道了") } })
    if (confirmDelete && editor != null) AlertDialog(onDismissRequest = { confirmDelete = false },
        title = { Text("删除这篇日记？") }, text = { Text("将删除${editor!!.session.day.format(dateFormat)}的全部文字和图片。此操作不可恢复。") },
        confirmButton = { TextButton(onClick = { confirmDelete = false; viewModel.delete() }) { Text("确认删除", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } })
    preview?.let { name -> ImagePreview(name, images) { preview = null } }
}

@Composable
private fun Home(
    summaries: List<DiarySummary>,
    loading: Boolean,
    pendingSyncCount: Int,
    syncRunning: Boolean,
    listState: LazyListState,
    today: () -> Unit,
    calendar: () -> Unit,
    stats: () -> Unit,
    syncBackup: () -> Unit,
    open: (LocalDate) -> Unit,
) {
    Scaffold(floatingActionButton = {
        ExtendedFloatingActionButton(onClick = { if (!loading) today() }) { Text("写今天") }
    }, topBar = {
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("日记", fontSize = 30.sp, fontWeight = FontWeight.Medium, maxLines = 1, modifier = Modifier.weight(1f))
            TextButton(onClick = calendar, enabled = !loading, contentPadding = PaddingValues(horizontal = 8.dp)) {
                Text("按日期查找", maxLines = 1)
            }
            TextButton(onClick = stats, contentPadding = PaddingValues(horizontal = 8.dp)) {
                Text("统计", maxLines = 1)
            }
            IconButton(
                onClick = syncBackup,
                enabled = !loading && !syncRunning,
                modifier = Modifier.size(48.dp).testTag("home-cloud-backup"),
            ) {
                BadgedBox(
                    badge = {
                        if (pendingSyncCount > 0) {
                            Badge(modifier = Modifier.testTag("home-cloud-backup-badge")) {
                                Text(if (pendingSyncCount > 99) "99+" else pendingSyncCount.toString())
                            }
                        }
                    },
                ) {
                    Icon(
                        painter = painterResource(if (pendingSyncCount == 0) R.drawable.ic_cloud_done else R.drawable.ic_cloud_sync),
                        contentDescription = if (pendingSyncCount == 0) "云备份，已同步" else "云备份，${pendingSyncCount} 篇待同步",
                        tint = if (pendingSyncCount == 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }) { padding ->
        if (loading) Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        else if (summaries.isEmpty()) Box(Modifier.fillMaxSize().padding(padding).padding(32.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("还没有日记", style = MaterialTheme.typography.headlineSmall)
                Text("从今天开始，记录一点生活。", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onClick = today) { Text("写下第一篇") }
            }
        } else LazyColumn(state = listState, modifier = Modifier.fillMaxSize().padding(padding).testTag("diary-list"), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 100.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(summaries, key = { it.day }) { summary ->
                Card(onClick = { open(LocalDate.parse(summary.day)) }, modifier = Modifier.testTag("home-diary-${summary.day}"),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(LocalDate.parse(summary.day).format(dateFormat), style = MaterialTheme.typography.titleMedium)
                        Text(summary.title.trim().ifBlank { "无标题" },
                            maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (summary.hasImages) Text("有图片", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}

@Composable
private fun Editor(state: EditorState, today: LocalDate, images: ImageStore, viewModel: DiaryViewModel, onImage: (String) -> Unit,
    removeImage: (String) -> Unit, delete: () -> Unit, addImage: () -> Unit) {
    var showMenu by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val enabled = state.editing && !state.closing && !state.imageBusy
    val inputTransformation = remember(viewModel) {
        InputTransformation { if (!viewModel.isInputAllowed()) revertAllChanges() }
    }
    val bodyLineSpacing = with(LocalDensity.current) { (28 - 17).sp.toDp() }
    val cursorBottomGap = with(LocalDensity.current) { EditorCursorBottomGap.toDp() }
    val content = remember(state.blocks, state.editing) {
        editorItems(state.blocks.filter { state.editing || it.imageName != null || it.value.text.isNotEmpty() })
    }
    val bodyWordCount by remember(state.blocks) { derivedStateOf { countBodyCharacters(state.blocks) } }
    LaunchedEffect(state.focusId, state.editing) {
        if (state.editing && state.focusId != null) {
            val index = content.indexOfFirst { item -> item.any { it.id == state.focusId } }
            if (index >= 0) listState.animateScrollToItem(index + 1)
        }
    }
    Scaffold(Modifier.imePadding(), topBar = {
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 4.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = viewModel::back, enabled = !state.closing) { Text("返回") }
            Column(Modifier.weight(1f)) {
                Text(state.session.day.format(dateFormat), fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        state.session.day.format(DateTimeFormatter.ofPattern("EEEE", Locale.SIMPLIFIED_CHINESE)),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp,
                        modifier = Modifier.alignByBaseline(),
                    )
                    state.lastEditedAt?.takeIf { it > 0L }?.let { timestamp ->
                        Text(
                            formatLastEditedTime(timestamp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 12.sp,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.alignByBaseline().testTag("diary-last-edited-time"),
                        )
                    }
                }
            }
            if (state.session.day == today) {
                TextButton(onClick = { if (state.editing) viewModel.finishEditing() else viewModel.edit() }, enabled = !state.closing && !state.imageBusy) {
                    Text(if (state.editing) "完成" else "编辑")
                }
            }
            Box {
                TextButton(onClick = { showMenu = true }, enabled = state.exists && !state.closing && !state.imageBusy) { Text("更多") }
                DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                    DropdownMenuItem(text = { Text("删除日记", color = MaterialTheme.colorScheme.error) }, onClick = { showMenu = false; delete() })
                }
            }
        }
    }, bottomBar = {
        Surface(tonalElevation = 2.dp) {
            Box(Modifier.navigationBarsPadding()) {
                Row(Modifier.fillMaxWidth().testTag("editor-toolbar")
                    .padding(horizontal = 16.dp, vertical = if (state.editing) 0.dp else 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (state.saveFailed) TextButton(onClick = viewModel::retry) {
                            Text("保存失败 · 重试", color = MaterialTheme.colorScheme.error, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        } else Text(when {
                            state.imageBusy -> "正在导入图片…"
                            state.revision > state.savedRevision || state.closing -> "保存中…"
                            else -> "已保存"
                        }, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            "$bodyWordCount 字",
                            fontSize = 14.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.testTag("diary-word-count"),
                        )
                        if (state.editing) IconButton(onClick = addImage, enabled = enabled, modifier = Modifier.size(48.dp)) {
                            Icon(painterResource(R.drawable.ic_insert_image), contentDescription = "插入图片",
                                tint = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = .38f),
                                modifier = Modifier.size(24.dp))
                        }
                    }
                }
            }
        }
    }) { padding ->
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize().padding(padding).testTag("diary-content"),
            contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 16.dp,
                bottom = 16.dp + if (state.editing) cursorBottomGap else 0.dp), verticalArrangement = Arrangement.spacedBy(bodyLineSpacing)) {
            item(key = "title") {
                val titleStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = DiaryTitleFont,
                    fontSize = 20.sp, fontWeight = FontWeight.Bold, lineHeight = 28.sp, textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurface)
                if (state.editing) BasicTextField(state.title, inputTransformation = inputTransformation, enabled = enabled,
                    lineLimits = TextFieldLineLimits.SingleLine,
                    textStyle = titleStyle,
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("diary-title")
                        .onFocusChanged { if (it.isFocused) viewModel.focused(null) }
                        .semantics { contentDescription = "日记标题" },
                    decorator = { input ->
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                            if (state.title.text.isBlank()) Text("无标题", style = titleStyle, modifier = Modifier.fillMaxWidth(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            input()
                        }
                    })
                else Text(state.title.text.toString().trim().ifBlank { "无标题" }, style = titleStyle,
                    modifier = Modifier.fillMaxWidth().testTag("diary-title"))
            }
            items(content, key = { it.first().imageGroupId ?: it.first().id }) { item ->
                val block = item.first()
                if (block.imageName != null) {
                    ImageGroup(item, images, enabled, onImage, removeImage)
                } else if (state.editing) {
                    CursorTextField(block.value, inputTransformation = inputTransformation, enabled = enabled,
                        requestFocus = state.focusId == block.id, onFocusHandled = { viewModel.focusHandled(block.id) },
                        onFocused = { viewModel.focused(block.id) }, scrollInteractions = listState.interactionSource,
                        modifier = Modifier.testTag("diary-text-${block.id}").semantics { contentDescription = "日记文字" })
                } else if (block.value.text.isNotEmpty()) Text(block.value.text.toString(), fontSize = 17.sp, lineHeight = 28.sp,
                    modifier = Modifier.testTag("diary-text-${block.id}"))
            }
        }
    }
}

@Composable
internal fun LocalImage(name: String, images: ImageStore, modifier: Modifier, maxDimension: Int = 1100) {
    LocalImageContent(localBitmap(name, images, maxDimension), modifier)
}

@Composable
internal fun localBitmap(name: String, images: ImageStore, maxDimension: Int): Result<Bitmap>? {
    val bitmap by produceState<Result<Bitmap>?>(null, name, maxDimension) {
        value = null
        value = withContext(Dispatchers.IO) { runCatching { images.decode(name, maxDimension) } }
    }
    return bitmap
}

@Composable
internal fun LocalImageContent(bitmap: Result<Bitmap>?, modifier: Modifier, contentScale: ContentScale = ContentScale.Fit) {
    Box(modifier, contentAlignment = Alignment.Center) {
        when {
            bitmap == null -> CircularProgressIndicator(Modifier.size(28.dp))
            bitmap.isSuccess -> Image(bitmap.getOrThrow().asImageBitmap(), contentDescription = "日记图片", modifier = Modifier.fillMaxSize(), contentScale = contentScale,
                filterQuality = FilterQuality.High)
            else -> Text("图片暂时无法读取", modifier = Modifier.padding(24.dp))
        }
    }
}

@Composable
internal fun ImagePreview(name: String, images: ImageStore, close: () -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Color.Black)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = close) { Text("返回日记", color = Color.White) }
                TextButton(onClick = { scale = 1f; offset = Offset.Zero }) { Text("复位", color = Color.White) }
            }
            Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(0.dp)).pointerInput(name) {
                detectTransformGestures { _, pan, zoom, _ ->
                    scale = (scale * zoom).coerceIn(1f, 5f)
                    offset = if (scale == 1f) Offset.Zero else offset + pan
                }
            }, contentAlignment = Alignment.Center) {
                LocalImage(name, images, Modifier.fillMaxWidth().graphicsLayer {
                    scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y
                }, maxDimension = 2048)
            }
        }
    }
}
