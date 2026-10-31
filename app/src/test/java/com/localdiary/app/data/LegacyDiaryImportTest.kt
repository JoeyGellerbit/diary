package com.localdiary.app.data

import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.localdiary.app.images.ImageStore
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = android.app.Application::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LegacyDiaryImportTest {
    private lateinit var directory: File
    private lateinit var database: DiaryDatabase
    private lateinit var repository: DiaryRepository
    private val day = LocalDate.of(2001, 1, 2)
    private val bundle = """{"batchId":"old-diary-20261031","entries":[
        {"day":"2001-01-02","title":"旧标题","text":"第一段。\n\n第二段🌿。"},
        {"day":"2001-01-03","title":"","text":"另一篇。"}]}"""

    @Before fun setUp() {
        directory = File(System.getProperty("diary.test.root"), "legacy-${UUID.randomUUID()}").apply { mkdirs() }
        reopen()
    }

    private fun reopen() {
        database = Room.databaseBuilder(ApplicationProvider.getApplicationContext(), DiaryDatabase::class.java,
            File(directory, "diary.db").path)
            .addMigrations(DiaryDatabase.MIGRATION_3_4).build()
        repository = DiaryRepository(database, ImageStore(File(directory, "images")),
            legacySource = { ByteArrayInputStream(bundle.toByteArray()) })
    }

    @After fun tearDown() { database.close(); directory.deleteRecursively() }

    @Test fun importPreservesParagraphsAndEditsAndImagesSurviveReopenAndRepeatedImport() = runBlocking {
        assertEquals(2, repository.importLegacyDiaries().imported)
        val opened = repository.open(day)
        assertTrue(opened.importedForCorrection)
        assertEquals("第一段。\n\n第二段🌿。", opened.blocks.single().text)
        val bitmap = Bitmap.createBitmap(24, 32, Bitmap.Config.ARGB_8888)
        val bytes = ByteArrayOutputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it); it.toByteArray() }
        bitmap.recycle()
        val source = File(directory, "source.png").apply { writeBytes(bytes) }
        val image = repository.importImage(opened.session) { source.inputStream() }
        val edited = listOf(DiaryBlock(text = "改好的正文\n\n第二段"), DiaryBlock(imageName = image, imageGroupId = "added"))
        repository.save(opened.session, edited, opened.revision + 1, "改好的标题")
        assertTrue(source.delete())
        database.close(); reopen()
        assertEquals(LegacyImportResult(), repository.importLegacyDiaries())
        val restored = repository.open(day)
        assertEquals("改好的标题", restored.title)
        assertEquals(edited, restored.blocks)
        assertTrue(restored.importedForCorrection)
        assertArrayEquals(bytes, repository.images.file(image).readBytes())
        assertEquals(2, repository.summaries.first().size)
    }

    @Test fun clearedEntryStaysEditableButDeletedEntryNeverReturnsOrTransfersPermission() = runBlocking {
        repository.importLegacyDiaries()
        val opened = repository.open(day)
        repository.save(opened.session, emptyList(), 2, "")
        repository.importLegacyDiaries()
        val empty = repository.open(day)
        assertTrue(empty.exists)
        assertTrue(empty.importedForCorrection)
        assertTrue(empty.blocks.isEmpty())
        repository.delete(empty.session)
        database.close(); reopen()
        repository.importLegacyDiaries()
        val deleted = repository.open(day)
        assertFalse(deleted.exists)
        assertFalse(deleted.importedForCorrection)
        repository.save(deleted.session, listOf(DiaryBlock(text = "另行创建的记录")), 1)
        assertFalse(repository.open(day).importedForCorrection)
        assertEquals("deleted", database.diaryDao().legacyReceipt(day.toString())!!.state)
    }

    @Test fun conflictingDateIsReportedWithoutOverwritingOrUnlockingExistingDiary() = runBlocking {
        val old = repository.open(day)
        repository.save(old.session, listOf(DiaryBlock(text = "手机原文")), 7, "手机原标题")
        val result = repository.importLegacyDiaries()
        assertEquals(1, result.imported)
        assertEquals(listOf(day.toString()), result.conflicts)
        val preserved = repository.open(day)
        assertEquals("手机原标题", preserved.title)
        assertEquals("手机原文", preserved.blocks.single().text)
        assertEquals(7L, preserved.revision)
        assertFalse(preserved.importedForCorrection)
        database.close(); reopen()
        assertEquals(0, repository.importLegacyDiaries().imported)
        assertFalse(repository.open(day).importedForCorrection)
    }

    @Test fun interruptedTransactionRollsBackDiariesAndReceiptsAndCanRetry() = runBlocking {
        val sql = database.openHelper.writableDatabase
        sql.execSQL("CREATE TRIGGER fail_import BEFORE INSERT ON legacy_import_receipts WHEN NEW.day = '2001-01-03' BEGIN SELECT RAISE(ABORT, 'simulated full storage'); END")
        assertThrows(Exception::class.java) { runBlocking { repository.importLegacyDiaries() } }
        assertTrue(repository.summaries.first().isEmpty())
        assertNull(database.diaryDao().legacyReceipt(day.toString()))
        sql.execSQL("DROP TRIGGER fail_import")
        assertEquals(2, repository.importLegacyDiaries().imported)
        assertTrue(repository.open(day).importedForCorrection)
    }

    @Test fun malformedBundleCannotPartiallyImport() = runBlocking {
        for (invalid in listOf(
            bundle.replace("2001-01-03", "2001-01-02"),
            bundle.replace("2001-01-03", "2001-02-30"),
            bundle.replace("old-diary-20261031", "different-batch"),
        )) {
            val importer = DiaryRepository(database, repository.images) { ByteArrayInputStream(invalid.toByteArray()) }
            assertThrows(Exception::class.java) { runBlocking { importer.importLegacyDiaries() } }
            assertTrue(repository.summaries.first().isEmpty())
        }
        assertEquals(2, repository.importLegacyDiaries().imported)
    }

    @Test fun versionThreeMigrationPreservesExistingTitleBlocksAndImageAndOnlyAddsReceipts() = runBlocking {
        database.close()
        val image = "${UUID.randomUUID()}.image"
        val bytes = byteArrayOf(9, 8, 7, 6)
        File(directory, "images/$image").writeBytes(bytes)
        SQLiteDatabase.openOrCreateDatabase(File(directory, "diary.db"), null).use { old ->
            old.execSQL("CREATE TABLE diaries (day TEXT NOT NULL PRIMARY KEY, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, revision INTEGER NOT NULL, title TEXT NOT NULL DEFAULT '')")
            old.execSQL("CREATE TABLE diary_blocks (id TEXT NOT NULL PRIMARY KEY, day TEXT NOT NULL, position INTEGER NOT NULL, text TEXT NOT NULL, imageName TEXT, imageGroupId TEXT, FOREIGN KEY(day) REFERENCES diaries(day) ON DELETE CASCADE)")
            old.execSQL("CREATE UNIQUE INDEX index_diary_blocks_day_position ON diary_blocks(day, position)")
            old.execSQL("INSERT INTO diaries VALUES ('2000-12-31', 1, 2, 3, '1.4.1 原标题')")
            old.execSQL("INSERT INTO diary_blocks VALUES ('text', '2000-12-31', 0, '1.4.1 原文', NULL, NULL)")
            old.execSQL("INSERT INTO diary_blocks VALUES ('image', '2000-12-31', 1, '', ?, 'old-group')", arrayOf(image))
            old.version = 3
        }
        reopen()
        assertEquals(2, repository.importLegacyDiaries().imported)
        val old = repository.open(LocalDate.of(2000, 12, 31))
        assertEquals("1.4.1 原标题", old.title)
        assertEquals("1.4.1 原文", old.blocks.first().text)
        assertEquals("old-group", old.blocks.last().imageGroupId)
        assertArrayEquals(bytes, repository.images.file(image).readBytes())
        assertFalse(old.importedForCorrection)
        assertEquals(3L, old.revision)
        assertEquals(3, repository.summaries.first().size)
    }
}
