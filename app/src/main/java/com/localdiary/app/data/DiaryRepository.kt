package com.localdiary.app.data

import androidx.room.withTransaction
import com.localdiary.app.images.ImageStore
import java.io.InputStream
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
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
    val title: String = "", val importedForCorrection: Boolean = false)
data class SaveResult(val revision: Long, val exists: Boolean)

interface DiaryGateway {
    val summaries: Flow<List<DiarySummary>>
    suspend fun importLegacyDiaries(): LegacyImportResult = LegacyImportResult()
    suspend fun open(day: LocalDate): OpenedDiary
    suspend fun save(session: EditSession, blocks: List<DiaryBlock>, revision: Long, title: String = ""): SaveResult
    suspend fun delete(session: EditSession)
    suspend fun close(session: EditSession)
    suspend fun importImage(session: EditSession, openSource: () -> InputStream): String
}

class DiaryRepository(
    private val database: DiaryDatabase,
    val images: ImageStore,
    private val legacySource: (() -> InputStream)? = null,
) : DiaryGateway {
    private val dao = database.diaryDao()
    private val sessions = mutableMapOf<LocalDate, String>()
    private var recovered = false
    override val summaries = dao.observeSummaries()

    override suspend fun importLegacyDiaries(): LegacyImportResult = mutate {
        val source = legacySource ?: return@mutate LegacyImportResult()
        val entries = readLegacyDiaries(source())
        database.withTransaction {
            var imported = 0
            val conflicts = mutableListOf<String>()
            for (entry in entries) {
                val day = entry.day.toString()
                if (dao.legacyReceipt(day) != null) continue
                if (dao.diary(day) != null) {
                    dao.insertLegacyReceipt(LegacyImportReceipt(day, "conflict"))
                    conflicts += day
                } else {
                    val now = System.currentTimeMillis()
                    dao.insertDiary(DiaryEntity(day, now, now, 1, entry.title))
                    dao.insertBlocks(listOf(BlockEntity(UUID.randomUUID().toString(), day, 0, entry.text, null)))
                    dao.insertLegacyReceipt(LegacyImportReceipt(day, "imported"))
                    imported++
                }
            }
            LegacyImportResult(imported, conflicts)
        }
    }

    private suspend fun <T> mutate(action: suspend () -> T): T = withContext(Dispatchers.IO) {
        images.mutex.withLock {
            if (!recovered) {
                images.reconcile(dao.imageReferences().toSet())
                recovered = true
            }
            action()
        }
    }

    override suspend fun open(day: LocalDate): OpenedDiary = mutate {
        val session = EditSession(day)
        val (entry, blocks, receipt) = database.withTransaction {
            Triple(dao.diary(day.toString()), dao.blocks(day.toString()), dao.legacyReceipt(day.toString()))
        }
        sessions[day] = session.token
        OpenedDiary(session, blocks.map { DiaryBlock(it.id, it.text, it.imageName, it.imageGroupId) }, entry?.revision ?: 0, entry != null,
            entry?.title.orEmpty(), entry != null && receipt?.state == "imported")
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
        val result = database.withTransaction {
            val old = dao.diary(session.day.toString())
            when {
                old != null && revision <= old.revision -> SaveResult(old.revision, true)
                old == null && title.isBlank() && blocks.none { it.imageName != null || it.text.isNotBlank() } -> SaveResult(revision, false)
                else -> {
                    val now = System.currentTimeMillis()
                    if (old == null) dao.insertDiary(DiaryEntity(session.day.toString(), now, now, revision, title))
                    else dao.updateDiary(session.day.toString(), now, revision, title)
                    dao.deleteBlocks(session.day.toString())
                    dao.insertBlocks(blocks.mapIndexed { position, block ->
                        BlockEntity(block.id, session.day.toString(), position, block.text, block.imageName, block.imageGroupId)
                    })
                    SaveResult(revision, true)
                }
            }
        }
        images.committed(references)
        collectUnusedImages()
        result
    }

    override suspend fun importImage(session: EditSession, openSource: () -> InputStream): String = mutate {
        checkActive(session)
        images.import(session.token, openSource)
    }

    override suspend fun delete(session: EditSession) = mutate {
        checkActive(session)
        database.withTransaction {
            dao.deleteDiary(session.day.toString())
            dao.markLegacyDeleted(session.day.toString())
        }
        sessions.remove(session.day)
        images.release(session.token)
        collectUnusedImages()
    }

    override suspend fun close(session: EditSession) = mutate {
        if (sessions[session.day] == session.token) sessions.remove(session.day)
        images.release(session.token)
        collectUnusedImages()
    }

    private suspend fun collectUnusedImages() {
        try {
            images.reconcile(dao.imageReferences().toSet())
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            // 事务已提交；文件回收失败留待后续重试，不误报日记保存或删除失败。
        }
    }

    private fun checkActive(session: EditSession) {
        check(sessions[session.day] == session.token) { "此编辑会话已结束，请重新打开日记" }
    }
}
