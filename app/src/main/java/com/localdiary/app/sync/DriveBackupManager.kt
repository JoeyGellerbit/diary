package com.localdiary.app.sync

import android.app.PendingIntent
import android.content.Intent
import com.localdiary.app.data.BlockEntity
import com.localdiary.app.data.DiaryEntity
import com.localdiary.app.data.DiaryRepository
import com.localdiary.app.data.ImageSyncEntity
import com.localdiary.app.data.PendingDiaryBackup
import com.localdiary.app.data.SyncStatus
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

sealed interface SyncProgress {
    data object Authorizing : SyncProgress
    data object PreparingFolders : SyncProgress
    data class SyncingImages(val current: Int, val total: Int) : SyncProgress
    data class SyncingDiaries(val current: Int, val total: Int) : SyncProgress
}

sealed interface SyncOutcome {
    data class Success(val syncedDiaries: Int, val syncedImages: Int) : SyncOutcome
    data class PartialSuccess(
        val syncedDiaries: Int,
        val failedDiaries: Int,
        val errorSummary: String,
    ) : SyncOutcome
    data class Failed(val reason: String, val syncedDiaries: Int = 0) : SyncOutcome
}

interface DriveBackupRunner {
    suspend fun sync(
        launchResolution: suspend (PendingIntent) -> Intent?,
        onProgress: (SyncProgress) -> Unit,
    ): SyncOutcome
}

class DriveBackupManager(
    private val repository: DiaryRepository,
    private val authProvider: DriveAuthProvider,
    private val driveApi: DriveApiGateway,
    private val folderCache: DriveFolderCache,
    private val tempRootDir: File,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : DriveBackupRunner {
    override suspend fun sync(
        launchResolution: suspend (PendingIntent) -> Intent?,
        onProgress: (SyncProgress) -> Unit,
    ): SyncOutcome = withContext(ioDispatcher) {
        val pendingList = repository.pendingBackupDiaries()
        if (pendingList.isEmpty()) return@withContext SyncOutcome.Success(0, 0)

        val tempDir = File(tempRootDir, "drive-sync-work")
        var syncedDiaries = 0
        var syncedImages = 0
        val failedImages = mutableMapOf<String, String>()
        val diaryErrors = mutableListOf<String>()

        try {
            ensureActive()
            onProgress(SyncProgress.Authorizing)
            val accessToken = try {
                authProvider.acquireAccessToken(launchResolution)
            } catch (error: CancellationException) {
                throw error
            } catch (error: AuthCancelledException) {
                return@withContext SyncOutcome.Failed(error.message ?: "已取消 Google 账号授权。")
            } catch (error: AuthFailedException) {
                return@withContext SyncOutcome.Failed(error.message ?: "Google 授权失败，请稍后重试。")
            }

            ensureActive()
            onProgress(SyncProgress.PreparingFolders)
            var folders = try {
                resolveFolders(accessToken, forceRefresh = false)
            } catch (error: CancellationException) {
                throw error
            } catch (error: DriveClientException) {
                return@withContext SyncOutcome.Failed(error.message ?: "初始化 Google Drive 目录失败。")
            }

            suspend fun <T> withFolder404Retry(block: suspend (DriveFolders) -> T): T {
                return try {
                    block(folders)
                } catch (_: DriveNotFoundException) {
                    folderCache.clear()
                    folders = resolveFolders(accessToken, forceRefresh = true)
                    block(folders)
                }
            }

            val allReferencedImages = pendingList
                .flatMap { it.blocks }
                .mapNotNull { it.imageName }
                .distinct()

            val imageRecords = mutableMapOf<String, ImageSyncEntity>()
            val pendingImages = mutableListOf<Pair<String, ImageSyncEntity>>()
            for (imageName in allReferencedImages) {
                val record = repository.ensureImageSyncRecord(imageName)
                if (record == null) {
                    failedImages[imageName] = "本地图片文件缺失"
                    continue
                }
                imageRecords[imageName] = record
                if (record.syncStatus != SyncStatus.SYNCED || record.driveFileId.isNullOrBlank()) {
                    pendingImages += imageName to record
                }
            }

            val uploadedShaCache = mutableMapOf<String, String>()
            for ((index, pair) in pendingImages.withIndex()) {
                ensureActive()
                onProgress(SyncProgress.SyncingImages(index + 1, pendingImages.size))
                val (imageName, record) = pair
                try {
                    val reusedId = uploadedShaCache[record.sha256]
                        ?: repository.findSyncedImageBySha256(record.sha256)?.driveFileId
                    if (!reusedId.isNullOrBlank()) {
                        repository.markImageSynced(record.localPath, reusedId)
                        imageRecords[imageName] = record.copy(driveFileId = reusedId, syncStatus = SyncStatus.SYNCED)
                        uploadedShaCache[record.sha256] = reusedId
                        syncedImages++
                        continue
                    }

                    val remoteName = "${record.sha256}.webp"
                    val existingRemoteId = withFolder404Retry { currentFolders ->
                        driveApi.findFile(accessToken, remoteName, currentFolders.imagesId)
                    }
                    val driveId = if (!existingRemoteId.isNullOrBlank()) {
                        existingRemoteId
                    } else {
                        val compressedTemp = repository.images.encodeWebpForBackup(imageName, tempDir, remoteName)
                        try {
                            withFolder404Retry { currentFolders ->
                                driveApi.uploadMultipartFile(
                                    accessToken = accessToken,
                                    name = remoteName,
                                    parentId = currentFolders.imagesId,
                                    mediaMimeType = MIME_WEBP,
                                    file = compressedTemp,
                                )
                            }
                        } finally {
                            compressedTemp.delete()
                        }
                    }

                    repository.markImageSynced(record.localPath, driveId)
                    imageRecords[imageName] = record.copy(driveFileId = driveId, syncStatus = SyncStatus.SYNCED)
                    uploadedShaCache[record.sha256] = driveId
                    syncedImages++
                } catch (error: CancellationException) {
                    throw error
                } catch (error: DriveClientException) {
                    return@withContext SyncOutcome.Failed(
                        error.message ?: "上传图片时连接 Google Drive 失败。",
                        syncedDiaries = syncedDiaries,
                    )
                } catch (error: IOException) {
                    failedImages[imageName] = error.message ?: "图片压缩或读取失败"
                } catch (_: OutOfMemoryError) {
                    failedImages[imageName] = "图片过大，压缩内存不足"
                }
            }

            for ((index, entry) in pendingList.withIndex()) {
                ensureActive()
                onProgress(SyncProgress.SyncingDiaries(index + 1, pendingList.size))

                val resolvedImages = mutableMapOf<String, ImageSyncEntity>()
                var imageFailure: String? = null
                for (imageName in entry.blocks.mapNotNull { it.imageName }.distinct()) {
                    val errorReason = failedImages[imageName]
                    if (errorReason != null) {
                        imageFailure = errorReason
                        break
                    }
                    val synced = imageRecords[imageName]?.takeIf {
                        it.syncStatus == SyncStatus.SYNCED && !it.driveFileId.isNullOrBlank()
                    } ?: repository.ensureImageSyncRecord(imageName)?.takeIf {
                        it.syncStatus == SyncStatus.SYNCED && !it.driveFileId.isNullOrBlank()
                    }
                    if (synced == null) {
                        imageFailure = "关联图片未完成上传"
                        break
                    }
                    resolvedImages[imageName] = synced
                }

                if (imageFailure != null) {
                    diaryErrors += "${entry.diary.day}：$imageFailure"
                    continue
                }

                val payloadBytes = serializeDiaryJson(entry.diary, entry.blocks, resolvedImages).toByteArray(Charsets.UTF_8)
                val entryFileName = "entry_${entry.diary.day}.json"

                try {
                    val resultFileId = uploadOrUpdateEntry(
                        accessToken = accessToken,
                        entry = entry,
                        entryFileName = entryFileName,
                        payloadBytes = payloadBytes,
                        withFolder404Retry = { block -> withFolder404Retry(block) },
                    )
                    repository.markDiarySynced(entry.diary.day, resultFileId, entry.diary.revision)
                    syncedDiaries++
                } catch (error: CancellationException) {
                    throw error
                } catch (error: DriveClientException) {
                    return@withContext SyncOutcome.Failed(
                        error.message ?: "上传日记时连接 Google Drive 失败。",
                        syncedDiaries = syncedDiaries,
                    )
                } catch (error: Exception) {
                    diaryErrors += "${entry.diary.day}：${error.message ?: "本地序列化或处理失败"}"
                }
            }

            return@withContext if (diaryErrors.isEmpty()) {
                SyncOutcome.Success(syncedDiaries, syncedImages)
            } else {
                SyncOutcome.PartialSuccess(
                    syncedDiaries = syncedDiaries,
                    failedDiaries = diaryErrors.size,
                    errorSummary = diaryErrors.take(3).joinToString("\n") +
                        if (diaryErrors.size > 3) "\n…另有 ${diaryErrors.size - 3} 篇失败" else "",
                )
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    private suspend fun uploadOrUpdateEntry(
        accessToken: String,
        entry: PendingDiaryBackup,
        entryFileName: String,
        payloadBytes: ByteArray,
        withFolder404Retry: suspend (suspend (DriveFolders) -> String) -> String,
    ): String {
        val existingId = entry.diary.driveFileId?.takeIf { it.isNotBlank() }
        if (existingId != null) {
            try {
                return driveApi.updateFileMedia(accessToken, existingId, MIME_JSON, payloadBytes)
            } catch (_: DriveNotFoundException) {
                repository.clearDiaryDriveFileId(entry.diary.day)
            }
        }

        return withFolder404Retry { currentFolders ->
            val foundId = driveApi.findFile(accessToken, entryFileName, currentFolders.entriesId)
            if (!foundId.isNullOrBlank()) {
                driveApi.updateFileMedia(accessToken, foundId, MIME_JSON, payloadBytes)
            } else {
                driveApi.uploadMultipartBytes(accessToken, entryFileName, currentFolders.entriesId, MIME_JSON, payloadBytes)
            }
        }
    }

    private suspend fun resolveFolders(accessToken: String, forceRefresh: Boolean): DriveFolders {
        if (!forceRefresh) {
            folderCache.get()?.let { return it }
        }
        val rootId = ensureFolder(accessToken, ROOT_FOLDER_NAME, DRIVE_ROOT_PARENT)
        val entriesId = ensureFolder(accessToken, ENTRIES_FOLDER_NAME, rootId)
        val imagesId = ensureFolder(accessToken, IMAGES_FOLDER_NAME, rootId)
        return DriveFolders(rootId, entriesId, imagesId).also(folderCache::save)
    }

    private suspend fun ensureFolder(accessToken: String, name: String, parentId: String): String {
        return driveApi.findFolder(accessToken, name, parentId)
            ?: driveApi.createFolder(accessToken, name, parentId)
    }

    internal fun serializeDiaryJson(
        diary: DiaryEntity,
        blocks: List<BlockEntity>,
        imagesByFileName: Map<String, ImageSyncEntity>,
    ): String {
        val bodyText = blocks.filter { it.imageName == null && it.text.isNotEmpty() }.joinToString("\n") { it.text }
        val blocksJson = JSONArray()
        blocks.forEach { block ->
            val item = JSONObject().put("position", block.position)
            if (block.imageName != null) {
                val synced = imagesByFileName[block.imageName]
                item.put("type", "image")
                    .put("fileName", block.imageName)
                    .put("sha256", synced?.sha256.orEmpty())
                    .put("driveFileId", synced?.driveFileId.orEmpty())
                block.imageGroupId?.let { item.put("imageGroupId", it) }
            } else {
                item.put("type", "text").put("text", block.text)
            }
            blocksJson.put(item)
        }

        val imagesJson = JSONArray()
        blocks.mapNotNull { it.imageName }.distinct().forEach { imageName ->
            val synced = imagesByFileName[imageName]
            imagesJson.put(
                JSONObject()
                    .put("fileName", imageName)
                    .put("sha256", synced?.sha256.orEmpty())
                    .put("driveFileId", synced?.driveFileId.orEmpty())
            )
        }

        val root = JSONObject()
            .put("day", diary.day)
            .put("title", diary.title)
            .put("body", bodyText)
            .put("createdAt", diary.createdAt)
            .put("updatedAt", diary.updatedAt)
            .put("blocks", blocksJson)
            .put("images", imagesJson)
        diary.lastEditedAt?.let { root.put("lastEditedAt", it) }
        return root.toString(2)
    }

    companion object {
        private const val DRIVE_ROOT_PARENT = "root"
        private const val ROOT_FOLDER_NAME = "DiaryBackup"
        private const val ENTRIES_FOLDER_NAME = "entries"
        private const val IMAGES_FOLDER_NAME = "images"
        private const val MIME_WEBP = "image/webp"
        private const val MIME_JSON = "application/json; charset=UTF-8"
    }
}
