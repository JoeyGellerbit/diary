package com.localdiary.app.data

import androidx.room.withTransaction
import com.localdiary.app.images.ImageStore
import java.io.File
import java.io.InputStream
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class DiaryBlock(
    val id: String = UUID.randomUUID().toString(),
    val text: String = "",
    val imageName: String? = null,
    val imageGroupId: String? = null,
)

data class EditSession(val day: LocalDate, val token: String = UUID.randomUUID().toString())
data class OpenedDiary(val session: EditSession, val blocks: List<DiaryBlock>, val revision: Long, val exists: Boolean,
    val title: String = "", val lastEditedAt: Long? = null)
data class SaveResult(val revision: Long, val exists: Boolean, val lastEditedAt: Long? = null)

data class PendingDiaryBackup(
    val diary: DiaryEntity,
    val blocks: List<BlockEntity>,
)

interface DiaryGateway {
    val summaries: Flow<List<DiarySummary>>
    val effectiveDiaryCount: Flow<Int>
    val pendingSyncCount: Flow<Int> get() = flowOf(0)
    suspend fun open(day: LocalDate): OpenedDiary
    suspend fun save(session: EditSession, blocks: List<DiaryBlock>, revision: Long, title: String = ""): SaveResult
    suspend fun delete(session: EditSession)
    suspend fun close(session: EditSession)
    suspend fun importImage(session: EditSession, openSource: () -> InputStream): String
    suspend fun releasePendingImages(session: EditSession, names: List<String>) {}
    suspend fun resetAllForFullBackup() {}
}

class DiaryRepository(
    private val database: DiaryDatabase,
    val images: ImageStore,
    private val maintenanceScope: CoroutineScope? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) : DiaryGateway {
    private val dao = database.diaryDao()
    private val sessions = mutableMapOf<LocalDate, String>()
    private val maintenanceMutex = Mutex()
    private var recovered = false
    override val summaries = dao.observeSummaries()
    override val pendingSyncCount: Flow<Int> = dao.observePendingSyncCount()
    override val effectiveDiaryCount: Flow<Int> = dao.observeContentSlices().map { slices ->
        slices.asSequence()
            .filter { it.hasImage || it.text.isNotBlank() }
            .map { it.day }
            .distinct()
            .count()
    }

    private suspend fun <T> mutate(action: suspend () -> T): T = withContext(Dispatchers.IO) {
        images.mutex.withLock {
            ensureRecoveredLocked()
            action()
        }
    }

    private suspend fun ensureRecoveredLocked() {
        if (!recovered) {
            val refs = dao.imageReferences().toSet()
            images.reconcile(refs)
            images.clearWorkDirectory()
            refs.forEach { ensureImageSyncTrackedLocked(it) }
            pruneMissingImageSyncRecordsLocked(refs)
            recovered = true
        }
    }

    override suspend fun open(day: LocalDate): OpenedDiary = mutate {
        val session = EditSession(day)
        val (entry, blocks) = database.withTransaction {
            dao.diary(day.toString()) to dao.blocks(day.toString())
        }
        sessions[day] = session.token
        OpenedDiary(session, blocks.map { DiaryBlock(it.id, it.text, it.imageName, it.imageGroupId) }, entry?.revision ?: 0, entry != null,
            entry?.title.orEmpty(), entry?.lastEditedAt)
    }

    suspend fun datesInMonth(month: YearMonth): List<LocalDate> = withContext(Dispatchers.IO) {
        dao.datesBetween(month.atDay(1).toString(), month.plusMonths(1).atDay(1).toString()).map(LocalDate::parse)
    }

    override suspend fun save(session: EditSession, blocks: List<DiaryBlock>, revision: Long, title: String): SaveResult = mutate {
        checkActive(session)
        require(blocks.map { it.id }.distinct().size == blocks.size)
        require(blocks.none { it.imageName != null && it.text.isNotEmpty() })
        val references = blocks.mapNotNull { it.imageName }.toSet()
        references.forEach { require(images.file(it).isFile) { "图片副本不存在，请重试导入" } }
        var committed = false
        val result = database.withTransaction {
            val old = dao.diary(session.day.toString())
            when {
                old != null && revision <= old.revision -> SaveResult(old.revision, true, old.lastEditedAt)
                old == null && title.isBlank() && blocks.none { it.imageName != null || it.text.isNotBlank() } -> {
                    committed = true
                    SaveResult(revision, false, null)
                }
                else -> {
                    committed = true
                    val now = clock()
                    if (old == null) dao.insertDiary(DiaryEntity(session.day.toString(), now, now, revision, title, now))
                    else dao.updateDiary(session.day.toString(), now, revision, title, now)
                    val newEntities = blocks.mapIndexed { position, block ->
                        BlockEntity(block.id, session.day.toString(), position, block.text, block.imageName, block.imageGroupId)
                    }
                    if (dao.blocks(session.day.toString()) != newEntities) {
                        dao.deleteBlocks(session.day.toString())
                        dao.insertBlocks(newEntities)
                    }
                    SaveResult(revision, true, now)
                }
            }
        }
        if (committed) {
            images.release(session.token)
            collectUnusedImages()
        }
        result
    }

    override suspend fun importImage(session: EditSession, openSource: () -> InputStream): String = mutate {
        checkActive(session)
        val name = images.import(session.token, openSource)
        ensureImageSyncTrackedLocked(name)
        name
    }

    override suspend fun releasePendingImages(session: EditSession, names: List<String>) {
        if (names.isEmpty()) return
        withContext(Dispatchers.IO) {
            images.mutex.withLock {
                ensureRecoveredLocked()
                images.release(session.token, names)
                collectUnusedImages()
            }
        }
    }

    override suspend fun delete(session: EditSession) = mutate {
        checkActive(session)
        database.withTransaction { dao.deleteDiary(session.day.toString()) }
        sessions.remove(session.day)
        images.release(session.token)
        collectUnusedImages()
        if (sessions.isEmpty()) compactDatabaseLocked(forceCheckpoint = true, vacuumThresholdPages = 1L)
    }

    override suspend fun close(session: EditSession) {
        var idle = false
        mutate {
            if (sessions[session.day] == session.token) sessions.remove(session.day)
            images.release(session.token)
            collectUnusedImages()
            idle = sessions.isEmpty()
        }
        if (idle) {
            maintenanceScope?.launch { runStartupMaintenance() }
        }
    }

    suspend fun runStartupMaintenance() {
        migrateLegacyImages()
        compactDatabaseIfNeeded(forceCheckpoint = true)
    }

    suspend fun migrateLegacyImages(): Int = withContext(Dispatchers.IO) {
        maintenanceMutex.withLock {
            var migrated = 0
            val skipped = mutableSetOf<String>()
            while (true) {
                val nextLegacy = images.mutex.withLock {
                    ensureRecoveredLocked()
                    if (sessions.isNotEmpty()) return@withLock null
                    dao.imageReferences().distinct().firstOrNull { name ->
                        name !in skipped && !images.isCanonicalName(name)
                    }
                } ?: break

                val prepared = images.prepareMigration(nextLegacy)
                if (prepared == null) {
                    skipped += nextLegacy
                    continue
                }

                var committed = false
                try {
                    committed = images.mutex.withLock {
                        if (sessions.isNotEmpty()) return@withLock false
                        if (nextLegacy !in dao.imageReferences()) return@withLock false
                        if (!images.installMigrationTarget(prepared)) return@withLock false
                        database.withTransaction {
                            val affectedSyncedDays = dao.syncedDaysUsingImage(prepared.oldName)
                            dao.replaceImageName(prepared.oldName, prepared.newName)
                            val newSync = ensureImageSyncTrackedLocked(prepared.newName)
                            if (newSync?.syncStatus != SyncStatus.SYNCED) {
                                affectedSyncedDays.forEach { dao.markDiaryPending(it) }
                            }
                        }
                        collectUnusedImages()
                        true
                    }
                } finally {
                    prepared.stagedFile.delete()
                }
                if (committed) {
                    migrated++
                } else {
                    if (sessions.isNotEmpty()) break
                    skipped += nextLegacy
                }
            }
            images.mutex.withLock {
                if (sessions.isEmpty()) images.clearWorkDirectory()
            }
            migrated
        }
    }

    suspend fun compactDatabaseIfNeeded(forceCheckpoint: Boolean = false, vacuumThresholdPages: Long = 8L) {
        withContext(Dispatchers.IO) {
            maintenanceMutex.withLock {
                images.mutex.withLock {
                    if (sessions.isEmpty()) compactDatabaseLocked(forceCheckpoint, vacuumThresholdPages)
                }
            }
        }
    }

    private fun compactDatabaseLocked(forceCheckpoint: Boolean, vacuumThresholdPages: Long) {
        val db = database.openHelper.writableDatabase
        if (db.inTransaction()) return
        try {
            if (forceCheckpoint) {
                db.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
            }
            val freelistCount = db.query("PRAGMA freelist_count").use { cursor ->
                if (cursor.moveToFirst()) cursor.getLong(0) else 0L
            }
            if (freelistCount >= vacuumThresholdPages) {
                db.execSQL("VACUUM")
                db.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
            }
        } catch (error: Exception) {
            if (error is CancellationException) throw error
        }
    }

    private suspend fun collectUnusedImages() {
        try {
            val refs = dao.imageReferences().toSet()
            images.reconcile(refs)
            pruneMissingImageSyncRecordsLocked(refs)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            // 事务已提交；文件回收失败留待后续重试，不误报日记保存或删除失败。
        }
    }

    private suspend fun ensureImageSyncTrackedLocked(imageName: String): ImageSyncEntity? {
        val file = runCatching { images.file(imageName) }.getOrNull() ?: return null
        if (!file.isFile) return null
        val path = file.absolutePath
        val existing = dao.imageSyncByPath(path)
        if (existing != null) {
            if (existing.sha256.isEmpty()) {
                val sha256 = images.sha256(imageName)
                dao.updateImageSha256(path, sha256)
                return existing.copy(sha256 = sha256)
            }
            return existing
        }
        val sha256 = images.sha256(imageName)
        val created = ImageSyncEntity(localPath = path, sha256 = sha256, syncStatus = SyncStatus.PENDING)
        dao.insertImageSyncIgnore(created)
        return dao.imageSyncByPath(path)
    }

    private suspend fun pruneMissingImageSyncRecordsLocked(activeRefs: Set<String>) {
        val activePaths = activeRefs.mapNotNull { runCatching { images.file(it).absolutePath }.getOrNull() }.toSet()
        dao.allImageSyncs().forEach { record ->
            if (record.localPath !in activePaths && !File(record.localPath).isFile) {
                dao.deleteImageSync(record.localPath)
            }
        }
    }

    suspend fun pendingBackupDiaries(): List<PendingDiaryBackup> = mutate {
        dao.pendingDiaries().map { diary ->
            val blocks = dao.blocks(diary.day)
            blocks.mapNotNull { it.imageName }.distinct().forEach { ensureImageSyncTrackedLocked(it) }
            PendingDiaryBackup(diary, blocks)
        }
    }

    suspend fun ensureImageSyncRecord(imageName: String): ImageSyncEntity? = mutate {
        ensureImageSyncTrackedLocked(imageName)
    }

    suspend fun findSyncedImageBySha256(sha256: String): ImageSyncEntity? = withContext(Dispatchers.IO) {
        dao.findSyncedImageBySha256(sha256)
    }

    suspend fun markImageSynced(localPath: String, driveFileId: String) = withContext(Dispatchers.IO) {
        dao.markImageSynced(localPath, driveFileId)
    }

    suspend fun markDiarySynced(day: String, driveFileId: String, expectedRevision: Long) = withContext(Dispatchers.IO) {
        dao.markDiarySynced(day, driveFileId, expectedRevision)
    }

    suspend fun clearDiaryDriveFileId(day: String) = withContext(Dispatchers.IO) {
        dao.clearDiaryDriveFileId(day)
    }

    override suspend fun resetAllForFullBackup() = withContext(Dispatchers.IO) {
        database.withTransaction {
            dao.resetAllDiariesForFullBackup()
            dao.resetAllImagesForFullBackup()
        }
    }

    private fun checkActive(session: EditSession) {
        check(sessions[session.day] == session.token) { "此编辑会话已结束，请重新打开日记" }
    }
}
