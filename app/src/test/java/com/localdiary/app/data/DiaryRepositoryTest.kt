package com.localdiary.app.data

import android.content.Context
import android.graphics.Bitmap
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.localdiary.app.images.ImageStore
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.time.YearMonth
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
class DiaryRepositoryTest {
    private lateinit var directory: File
    private lateinit var database: DiaryDatabase
    private lateinit var repository: DiaryRepository
    private val day = LocalDate.of(2026, 10, 22)

    @Before fun setUp() {
        val shortRoot = System.getProperty("diary.test.root") ?: System.getProperty("java.io.tmpdir")
        directory = File(shortRoot, "diary-${UUID.randomUUID()}").apply { mkdirs() }
        reopen()
    }

    private fun reopen() {
        database = Room.databaseBuilder(ApplicationProvider.getApplicationContext(), DiaryDatabase::class.java,
            File(directory, "diary.db").path).addMigrations(DiaryDatabase.MIGRATION_1_2, DiaryDatabase.MIGRATION_2_3,
                DiaryDatabase.MIGRATION_3_4).build()
        repository = DiaryRepository(database, ImageStore(File(directory, "images")))
    }

    @After fun tearDown() { database.close(); directory.deleteRecursively() }

    @Test fun sameDateHasOneEntryAndLatestRevisionSurvivesReopen() = runBlocking {
        val opened = repository.open(day)
        repository.save(opened.session, listOf(DiaryBlock(text = "最新文字\n你好 🌿")), 2)
        repository.save(opened.session, listOf(DiaryBlock(text = "较早的快照")), 1)
        assertEquals(1, repository.summaries.first().size)
        database.close(); reopen()
        assertEquals("最新文字\n你好 🌿", repository.open(day).blocks.single().text)
    }

    @Test fun blankNewDiaryIsAbsentButExistingDiaryCanBecomeBlank() = runBlocking {
        val opened = repository.open(day)
        repository.save(opened.session, listOf(DiaryBlock(text = " \n\t")), 1)
        assertTrue(repository.summaries.first().isEmpty())
        repository.save(opened.session, listOf(DiaryBlock(text = "记录")), 2)
        repository.save(opened.session, listOf(DiaryBlock()), 3)
        assertTrue(repository.open(day).exists)
        assertTrue(repository.summaries.first().single().title.isEmpty())
    }

    @Test fun titleOnlyDiarySurvivesReopenAndCanBeClearedWithoutDeletion() = runBlocking {
        val opened = repository.open(day)
        repository.save(opened.session, emptyList(), 1, " \n\t")
        assertTrue(repository.summaries.first().isEmpty())
        repository.save(opened.session, emptyList(), 2, "待补充的一天")
        assertEquals("待补充的一天", repository.summaries.first().single().title)
        database.close(); reopen()
        val restored = repository.open(day)
        assertEquals("待补充的一天", restored.title)
        assertTrue(restored.blocks.isEmpty())
        repository.save(restored.session, emptyList(), 3, "")
        assertTrue(repository.open(day).exists)
        assertEquals("", repository.summaries.first().single().title)
    }

    @Test fun titleUpdatesPreserveImagesAndRejectStaleRevisionsAndFailedWrites() = runBlocking {
        val opened = repository.open(day)
        val image = repository.importImage(opened.session) { ByteArrayInputStream(png()) }
        val blocks = listOf(DiaryBlock(text = "前文"), DiaryBlock(imageName = image), DiaryBlock(text = "后文"))
        repository.save(opened.session, blocks, 1, "原标题")
        val sqlite = database.openHelper.writableDatabase
        sqlite.execSQL("CREATE TRIGGER fail_title BEFORE UPDATE ON diaries BEGIN SELECT RAISE(ABORT, 'simulated full storage'); END")
        assertThrows(Exception::class.java) { runBlocking { repository.save(opened.session, blocks, 2, "新标题") } }
        assertEquals("原标题", database.diaryDao().diary(day.toString())!!.title)
        assertTrue(repository.images.file(image).isFile)
        sqlite.execSQL("DROP TRIGGER fail_title")
        repository.save(opened.session, blocks, 2, "新标题")
        repository.save(opened.session, blocks, 1, "过期标题")
        database.close(); reopen()
        val restored = repository.open(day)
        assertEquals("新标题", restored.title)
        assertEquals(blocks, restored.blocks)
        assertTrue(repository.images.file(image).isFile)
    }

    @Test fun versionOneMigrationPreservesDatesBlocksAndImageBytes() = runBlocking {
        database.close()
        val image = "${UUID.randomUUID()}.image"
        val bytes = png()
        File(directory, "images/$image").writeBytes(bytes)
        SQLiteDatabase.openOrCreateDatabase(File(directory, "diary.db"), null).use { old ->
            old.execSQL("CREATE TABLE diaries (day TEXT NOT NULL PRIMARY KEY, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, revision INTEGER NOT NULL)")
            old.execSQL("CREATE TABLE diary_blocks (id TEXT NOT NULL PRIMARY KEY, day TEXT NOT NULL, position INTEGER NOT NULL, text TEXT NOT NULL, imageName TEXT, FOREIGN KEY(day) REFERENCES diaries(day) ON DELETE CASCADE)")
            old.execSQL("CREATE UNIQUE INDEX index_diary_blocks_day_position ON diary_blocks(day, position)")
            old.execSQL("INSERT INTO diaries VALUES (?, 1, 2, 3)", arrayOf(day.toString()))
            old.execSQL("INSERT INTO diary_blocks VALUES ('before', ?, 0, '旧前文', NULL)", arrayOf(day.toString()))
            old.execSQL("INSERT INTO diary_blocks VALUES ('image', ?, 1, '', ?)", arrayOf(day.toString(), image))
            old.execSQL("INSERT INTO diary_blocks VALUES ('after', ?, 2, '旧后文', NULL)", arrayOf(day.toString()))
            old.version = 1
        }
        reopen()
        val migrated = repository.open(day)
        assertTrue(migrated.exists)
        assertEquals("", migrated.title)
        assertEquals(3L, migrated.revision)
        assertEquals(listOf("旧前文", "", "旧后文"), migrated.blocks.map { it.text })
        assertArrayEquals(bytes, repository.images.file(image).readBytes())
        assertEquals(listOf(day.toString()), repository.summaries.first().map { it.day })
        repository.save(migrated.session, migrated.blocks, 4, "旧日记的新标题")
        database.close(); reopen()
        val restored = repository.open(day)
        assertEquals("旧日记的新标题", restored.title)
        assertEquals(migrated.blocks, restored.blocks)
        assertArrayEquals(bytes, repository.images.file(image).readBytes())
    }

    @Test fun versionTwoMigrationPreservesTitleLegacyImagesAndNewGroups() = runBlocking {
        database.close()
        val image = "${UUID.randomUUID()}.image"
        val bytes = png()
        File(directory, "images/$image").writeBytes(bytes)
        SQLiteDatabase.openOrCreateDatabase(File(directory, "diary.db"), null).use { old ->
            old.execSQL("CREATE TABLE diaries (day TEXT NOT NULL PRIMARY KEY, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, revision INTEGER NOT NULL, title TEXT NOT NULL DEFAULT '')")
            old.execSQL("CREATE TABLE diary_blocks (id TEXT NOT NULL PRIMARY KEY, day TEXT NOT NULL, position INTEGER NOT NULL, text TEXT NOT NULL, imageName TEXT, FOREIGN KEY(day) REFERENCES diaries(day) ON DELETE CASCADE)")
            old.execSQL("CREATE UNIQUE INDEX index_diary_blocks_day_position ON diary_blocks(day, position)")
            old.execSQL("INSERT INTO diaries VALUES (?, 1, 2, 3, '原标题')", arrayOf(day.toString()))
            old.execSQL("INSERT INTO diary_blocks VALUES ('before', ?, 0, '原文', NULL)", arrayOf(day.toString()))
            old.execSQL("INSERT INTO diary_blocks VALUES ('image', ?, 1, '', ?)", arrayOf(day.toString(), image))
            old.version = 2
        }
        reopen()
        val migrated = repository.open(day)
        assertEquals("原标题", migrated.title)
        assertNull(migrated.blocks.last().imageGroupId)
        assertArrayEquals(bytes, repository.images.file(image).readBytes())
        val group = List(4) { DiaryBlock(imageName = image, imageGroupId = "batch") }
        repository.save(migrated.session, migrated.blocks + group, 4, migrated.title)
        database.close(); reopen()
        val restored = repository.open(day)
        assertEquals("原标题", restored.title)
        assertEquals(migrated.blocks + group, restored.blocks)
        assertArrayEquals(bytes, repository.images.file(image).readBytes())
    }

    @Test fun summariesAndMonthQueriesUseDiaryDateRatherThanCreationTime() = runBlocking {
        for (date in listOf(day, LocalDate.of(2025, 1, 2), day.minusDays(1))) {
            val opened = repository.open(date)
            repository.save(opened.session, listOf(DiaryBlock(text = date.toString())), 1)
        }
        assertEquals(listOf(day.toString(), day.minusDays(1).toString(), "2025-01-02"), repository.summaries.first().map { it.day })
        assertEquals(listOf(day.minusDays(1), day), repository.datesInMonth(YearMonth.of(2026, 10)))
    }

    @Test fun importedBytesAndBlockOrderRemainAfterSourceDeletionAndReopen() = runBlocking {
        val source = File(directory, "source.png").apply { writeBytes(png()) }
        val original = source.readBytes()
        val opened = repository.open(day)
        val image = repository.importImage(opened.session) { source.inputStream() }
        repository.save(opened.session, listOf(DiaryBlock(text = "前文"), DiaryBlock(imageName = image), DiaryBlock(text = "后文")), 1)
        source.delete()
        database.close(); reopen()
        val restored = repository.open(day)
        assertEquals(listOf("前文", "", "后文"), restored.blocks.map { it.text })
        assertArrayEquals(original, repository.images.file(restored.blocks[1].imageName!!).readBytes())
    }

    @Test fun failedImportDoesNotBreakCommittedDiaryOrLeavePartialFiles() = runBlocking {
        val opened = repository.open(day)
        repository.save(opened.session, listOf(DiaryBlock(text = "原记录")), 1)
        assertThrows(IOException::class.java) {
            runBlocking { repository.importImage(opened.session) { object : java.io.InputStream() {
                override fun read(): Int = throw IOException("模拟存储写入失败")
            } } }
        }
        assertEquals("原记录", repository.open(day).blocks.single().text)
        assertTrue(File(directory, "images").listFiles()!!.isEmpty())
    }

    @Test fun invalidFileIsRejectedWithoutAnImageReference() = runBlocking {
        val opened = repository.open(day)
        assertThrows(IOException::class.java) {
            runBlocking { repository.importImage(opened.session) { ByteArrayInputStream("not an image".toByteArray()) } }
        }
        assertTrue(repository.summaries.first().isEmpty())
    }

    @Suppress("DEPRECATION")
    @Test fun supportedPhotoFormatsRetainOriginalBytes() = runBlocking {
        val opened = repository.open(day)
        val blocks = mutableListOf<DiaryBlock>()
        for (format in listOf(Bitmap.CompressFormat.JPEG, Bitmap.CompressFormat.PNG, Bitmap.CompressFormat.WEBP)) {
            val bitmap = Bitmap.createBitmap(32, 24, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.BLUE) }
            val bytes = ByteArrayOutputStream().use { output ->
                assertTrue(bitmap.compress(format, 95, output))
                bitmap.recycle()
                output.toByteArray()
            }
            val image = repository.importImage(opened.session) { ByteArrayInputStream(bytes) }
            blocks += DiaryBlock(imageName = image)
            repository.save(opened.session, blocks, blocks.size.toLong())
            assertArrayEquals(bytes, repository.images.file(image).readBytes())
        }
        database.close(); reopen()
        assertEquals(3, repository.open(day).blocks.size)
    }

    @Test fun failedTransactionKeepsThePreviousImageUntilRemovalIsCommitted() = runBlocking {
        val opened = repository.open(day)
        val image = repository.importImage(opened.session) { ByteArrayInputStream(png()) }
        val imageBlock = DiaryBlock(imageName = image)
        repository.save(opened.session, listOf(imageBlock), 1)
        assertTrue(repository.summaries.first().single().hasImages)
        val trigger = database.openHelper.writableDatabase
        trigger.execSQL("CREATE TRIGGER fail_save BEFORE UPDATE ON diaries BEGIN SELECT RAISE(ABORT, 'simulated full storage'); END")
        var failed = false
        try { repository.save(opened.session, listOf(DiaryBlock(text = "移除了图片")), 2) }
        catch (_: Exception) { failed = true }
        assertTrue(failed)
        assertTrue(repository.images.file(image).isFile)
        assertEquals(image, database.diaryDao().blocks(day.toString()).single().imageName)
        trigger.execSQL("DROP TRIGGER fail_save")
        repository.save(opened.session, listOf(DiaryBlock(text = "移除了图片")), 2)
        assertFalse(repository.images.file(image).exists())
    }

    @Test fun deleteInvalidatesQueuedSavesAndOnlyCleansItsOwnImages() = runBlocking {
        val first = repository.open(day)
        val image = repository.importImage(first.session) { ByteArrayInputStream(png()) }
        repository.save(first.session, listOf(DiaryBlock(imageName = image)), 1)
        val second = repository.open(day.minusDays(1))
        val otherImage = repository.importImage(second.session) { ByteArrayInputStream(png()) }
        repository.save(second.session, listOf(DiaryBlock(imageName = otherImage)), 1)
        repository.delete(first.session)
        assertThrows(IllegalStateException::class.java) {
            runBlocking { repository.save(first.session, listOf(DiaryBlock(text = "迟到保存")), 2) }
        }
        assertFalse(repository.images.file(image).exists())
        assertTrue(repository.images.file(otherImage).isFile)
        assertFalse(repository.open(day).exists)
    }

    @Test fun interruptedImportIsReclaimedAfterRestartWithoutLosingCommittedImages() = runBlocking {
        val opened = repository.open(day)
        val committed = repository.importImage(opened.session) { ByteArrayInputStream(png()) }
        repository.save(opened.session, listOf(DiaryBlock(imageName = committed)), 1)
        val uncommitted = repository.importImage(opened.session) { ByteArrayInputStream(png()) }
        assertTrue(repository.images.file(uncommitted).exists())
        database.close(); reopen()
        repository.open(day)
        assertTrue(repository.images.file(committed).exists())
        assertFalse(repository.images.file(uncommitted).exists())
    }

    @Test fun failedDeleteKeepsTheCommittedDiaryImageAndSessionUsable() = runBlocking {
        val opened = repository.open(day)
        val image = repository.importImage(opened.session) { ByteArrayInputStream(png()) }
        repository.save(opened.session, listOf(DiaryBlock(text = "删除前"), DiaryBlock(imageName = image)), 1)
        val sqlite = database.openHelper.writableDatabase
        sqlite.execSQL("CREATE TRIGGER fail_delete BEFORE DELETE ON diaries BEGIN SELECT RAISE(ABORT, 'simulated write failure'); END")
        var failed = false
        try { repository.delete(opened.session) } catch (_: Exception) { failed = true }
        assertTrue(failed)
        assertEquals(image, database.diaryDao().blocks(day.toString()).last().imageName)
        assertTrue(repository.images.file(image).isFile)
        sqlite.execSQL("DROP TRIGGER fail_delete")
        repository.delete(opened.session)
        assertFalse(repository.open(day).exists)
    }

    @Test fun largeCameraImageIsSampledAndExifRotationIsApplied() = runBlocking {
        val source = File(directory, "camera.jpg")
        val bitmap = Bitmap.createBitmap(4000, 3000, Bitmap.Config.ARGB_8888)
        source.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        bitmap.recycle()
        androidx.exifinterface.media.ExifInterface(source).apply {
            setAttribute(androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION,
                androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_90.toString())
            saveAttributes()
        }
        val opened = repository.open(day)
        val image = repository.importImage(opened.session) { source.inputStream() }
        val decoded = repository.images.decode(image, 1100)
        assertTrue(decoded.height > decoded.width)
        assertTrue(maxOf(decoded.width, decoded.height) <= 1100)
        decoded.recycle()
    }

    @Test fun displayDecodeKeepsScreenPixelsAndBoundsLongScreenshotMemory() = runBlocking {
        val bitmap = Bitmap.createBitmap(1080, 8000, Bitmap.Config.ARGB_8888).apply {
            eraseColor(android.graphics.Color.GREEN)
            android.graphics.Canvas(this).apply {
                drawRect(0f, 0f, 1080f, 2000f, android.graphics.Paint().apply { color = android.graphics.Color.RED })
                drawRect(0f, 6000f, 1080f, 8000f, android.graphics.Paint().apply { color = android.graphics.Color.BLUE })
            }
        }
        val bytes = ByteArrayOutputStream().use { output ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, output); bitmap.recycle(); output.toByteArray()
        }
        val opened = repository.open(day)
        val name = repository.importImage(opened.session) { ByteArrayInputStream(bytes) }
        val cropped = repository.images.decodeForDisplay(name, 640, 320, crop = true)
        assertTrue(cropped.width >= 640 && cropped.height >= 320)
        assertTrue(cropped.allocationByteCount <= 1280 * 640 * 4)
        // 本地 RegionDecoder 替身不解码像素，实际裁剪画面由设备测试核验。
        cropped.recycle()
        val fitted = repository.images.decodeForDisplay(name, 320, 640, crop = false)
        assertEquals(1080f / 8000, fitted.width.toFloat() / fitted.height, .001f)
        assertTrue(fitted.height >= 640)
        assertEquals(android.graphics.Color.RED, fitted.getPixel(fitted.width / 2, 0))
        assertEquals(android.graphics.Color.BLUE, fitted.getPixel(fitted.width / 2, fitted.height - 1))
        fitted.recycle()
        assertArrayEquals(bytes, repository.images.file(name).readBytes())
    }

    @Test fun displayDecodeHonorsExifRotationAndRequestedPixelSize() = runBlocking {
        val source = File(directory, "rotated-display.jpg")
        val bitmap = Bitmap.createBitmap(3000, 1000, Bitmap.Config.ARGB_8888)
        source.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }; bitmap.recycle()
        androidx.exifinterface.media.ExifInterface(source).apply {
            setAttribute(androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION,
                androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_90.toString())
            saveAttributes()
        }
        val opened = repository.open(day)
        val name = repository.importImage(opened.session) { source.inputStream() }
        assertEquals(1f / 3, repository.images.aspectRatio(name), .001f)
        val cropped = repository.images.decodeForDisplay(name, 320, 160, crop = true)
        assertTrue(cropped.width >= 320 && cropped.height >= 160)
        assertEquals(2f, cropped.width.toFloat() / cropped.height, .01f)
        cropped.recycle()
    }

    @Test fun displayCropSupportsAllAcceptedStaticFormats() = runBlocking {
        val opened = repository.open(day)
        for (format in listOf(Bitmap.CompressFormat.PNG, Bitmap.CompressFormat.JPEG, Bitmap.CompressFormat.WEBP)) {
            val bitmap = Bitmap.createBitmap(1200, 800, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.GREEN) }
            val bytes = ByteArrayOutputStream().use { output ->
                bitmap.compress(format, 95, output); bitmap.recycle(); output.toByteArray()
            }
            val name = repository.importImage(opened.session) { ByteArrayInputStream(bytes) }
            val decoded = repository.images.decodeForDisplay(name, 320, 160, crop = true)
            assertTrue(decoded.width >= 320 && decoded.height >= 160)
            assertEquals(2f, decoded.width.toFloat() / decoded.height, .01f)
            decoded.recycle()
            assertArrayEquals(bytes, repository.images.file(name).readBytes())
        }
    }

    @Test fun insufficientSpaceDuringCopyKeepsThePreviousDiaryAndNoPartialImage() = runBlocking {
        val opened = repository.open(day)
        val image = repository.importImage(opened.session) { ByteArrayInputStream(png()) }
        repository.save(opened.session, listOf(DiaryBlock(text = "原记录"), DiaryBlock(imageName = image)), 1)
        var space = 10L * 1024 * 1024
        val store = ImageStore(File(directory, "images")) { space }
        assertThrows(IOException::class.java) {
            store.import("test-owner") {
                object : ByteArrayInputStream(png()) {
                    override fun close() { super.close(); space = 0 }
                }
            }
        }
        assertTrue(repository.images.file(image).isFile)
        assertEquals(1, File(directory, "images").listFiles()!!.size)
        assertEquals("原记录", database.diaryDao().blocks(day.toString()).first().text)
    }

    private fun png(): ByteArray {
        val bitmap = Bitmap.createBitmap(24, 32, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.GREEN) }
        return ByteArrayOutputStream().use { stream ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
            bitmap.recycle()
            stream.toByteArray()
        }
    }
}
