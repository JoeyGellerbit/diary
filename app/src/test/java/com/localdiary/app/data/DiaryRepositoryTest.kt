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

    private fun reopen(clock: () -> Long = System::currentTimeMillis) {
        database = Room.databaseBuilder(ApplicationProvider.getApplicationContext(), DiaryDatabase::class.java,
            File(directory, "diary.db").path).addMigrations(DiaryDatabase.MIGRATION_1_2, DiaryDatabase.MIGRATION_2_3,
                DiaryDatabase.MIGRATION_3_4, DiaryDatabase.MIGRATION_4_5, DiaryDatabase.MIGRATION_5_6).build()
        repository = DiaryRepository(database, ImageStore(File(directory, "images")), clock = clock)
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

    @Test fun importedImageAndBlockOrderRemainAfterSourceDeletionAndReopen() = runBlocking {
        val source = File(directory, "source.png").apply { writeBytes(png()) }
        val originalSize = source.length()
        val opened = repository.open(day)
        val image = repository.importImage(opened.session) { source.inputStream() }
        repository.save(opened.session, listOf(DiaryBlock(text = "前文"), DiaryBlock(imageName = image), DiaryBlock(text = "后文")), 1)
        source.delete()
        database.close(); reopen()
        val restored = repository.open(day)
        assertEquals(listOf("前文", "", "后文"), restored.blocks.map { it.text })
        val restoredName = restored.blocks[1].imageName!!
        assertTrue(repository.images.file(restoredName).length() <= originalSize)
        val decoded = repository.images.decode(restoredName, 1100)
        assertEquals(24, decoded.width)
        assertEquals(32, decoded.height)
        assertEquals(android.graphics.Color.GREEN, decoded.getPixel(12, 16))
        decoded.recycle()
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
    @Test fun supportedPhotoFormatsCompressOrKeepSmallerValidCopy() = runBlocking {
        val opened = repository.open(day)
        val blocks = mutableListOf<DiaryBlock>()
        for (format in listOf(Bitmap.CompressFormat.JPEG, Bitmap.CompressFormat.PNG, Bitmap.CompressFormat.WEBP)) {
            val bitmap = detailedBitmap(640, 480)
            val bytes = ByteArrayOutputStream().use { output ->
                assertTrue(bitmap.compress(format, 95, output))
                bitmap.recycle()
                output.toByteArray()
            }
            val image = repository.importImage(opened.session) { ByteArrayInputStream(bytes) }
            blocks += DiaryBlock(imageName = image)
            repository.save(opened.session, blocks, blocks.size.toLong())
            assertTrue(repository.images.file(image).length() <= bytes.size)
            val decoded = repository.images.decode(image, 1100)
            assertEquals(640, decoded.width)
            assertEquals(480, decoded.height)
            decoded.recycle()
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
        val image = repository.importImage(first.session) { ByteArrayInputStream(png(android.graphics.Color.GREEN)) }
        repository.save(first.session, listOf(DiaryBlock(imageName = image)), 1)
        val second = repository.open(day.minusDays(1))
        val otherImage = repository.importImage(second.session) { ByteArrayInputStream(png(android.graphics.Color.BLUE)) }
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
        val committed = repository.importImage(opened.session) { ByteArrayInputStream(png(android.graphics.Color.GREEN)) }
        repository.save(opened.session, listOf(DiaryBlock(imageName = committed)), 1)
        val uncommitted = repository.importImage(opened.session) { ByteArrayInputStream(png(android.graphics.Color.BLUE)) }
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
        val topColor = fitted.getPixel(fitted.width / 2, 0)
        val bottomColor = fitted.getPixel(fitted.width / 2, fitted.height - 1)
        assertTrue(android.graphics.Color.red(topColor) > 240 && android.graphics.Color.green(topColor) < 15 && android.graphics.Color.blue(topColor) < 15)
        assertTrue(android.graphics.Color.blue(bottomColor) > 240 && android.graphics.Color.red(bottomColor) < 15 && android.graphics.Color.green(bottomColor) < 15)
        fitted.recycle()
        assertTrue(repository.images.file(name).length() < bytes.size)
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
            assertTrue(repository.images.file(name).length() <= bytes.size)
        }
    }

    @Test fun highResCameraPhotoAndLongScreenshotCompressWhilePreservingClarity() = runBlocking {
        val cameraFile = File(directory, "camera-12mp.jpg")
        val cameraBitmap = detailedBitmap(4000, 3000)
        cameraFile.outputStream().use { cameraBitmap.compress(Bitmap.CompressFormat.JPEG, 98, it) }
        cameraBitmap.recycle()
        androidx.exifinterface.media.ExifInterface(cameraFile).apply {
            setAttribute(androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION,
                androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_90.toString())
            saveAttributes()
        }
        val opened = repository.open(day)
        val cameraName = repository.importImage(opened.session) { cameraFile.inputStream() }
        val storedCamera = repository.images.file(cameraName)
        assertTrue(storedCamera.length() < cameraFile.length() / 2)
        assertEquals(0.75f, repository.images.aspectRatio(cameraName), .01f)
        val decodedCamera = repository.images.decode(cameraName, 2048)
        assertEquals(1536, decodedCamera.width)
        assertEquals(2048, decodedCamera.height)
        decodedCamera.recycle()

        val longBitmap = detailedBitmap(1440, 6000)
        val longPngBytes = ByteArrayOutputStream().use { out ->
            longBitmap.compress(Bitmap.CompressFormat.PNG, 100, out); longBitmap.recycle(); out.toByteArray()
        }
        val longName = repository.importImage(opened.session) { ByteArrayInputStream(longPngBytes) }
        assertTrue(repository.images.file(longName).length() < longPngBytes.size / 2)
        val fullWidthCheck = repository.images.decode(longName, 6000)
        assertEquals(1440, fullWidthCheck.width)
        assertEquals(6000, fullWidthCheck.height)
        fullWidthCheck.recycle()
    }

    @Test fun duplicateImagesShareSingleFileUntilLastReferenceIsDeleted() = runBlocking {
        val sourceBytes = ByteArrayOutputStream().use { out ->
            val bitmap = detailedBitmap(800, 600)
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out); bitmap.recycle(); out.toByteArray()
        }
        val first = repository.open(day)
        val firstName = repository.importImage(first.session) { ByteArrayInputStream(sourceBytes) }
        repository.save(first.session, listOf(DiaryBlock(imageName = firstName)), 1)
        repository.close(first.session)

        val second = repository.open(day.minusDays(1))
        val secondName = repository.importImage(second.session) { ByteArrayInputStream(sourceBytes) }
        repository.save(second.session, listOf(DiaryBlock(imageName = secondName)), 1)
        repository.close(second.session)

        assertEquals(firstName, secondName)
        val storedFiles = File(directory, "images").listFiles()!!.filter { it.isFile }
        assertEquals(1, storedFiles.size)

        val reopenFirst = repository.open(day)
        repository.delete(reopenFirst.session)
        assertTrue(repository.images.file(secondName).isFile)

        val reopenSecond = repository.open(day.minusDays(1))
        repository.delete(reopenSecond.session)
        assertTrue(File(directory, "images").listFiles()!!.none { it.isFile })
    }

    @Test fun legacyImagesMigrateSafelyPauseWhenEditingAndRespectLowSpace() = runBlocking {
        val largeUuid = "${UUID.randomUUID()}.image"
        val dupUuid1 = "${UUID.randomUUID()}.image"
        val dupUuid2 = "${UUID.randomUUID()}.image"
        val tinyUuid = "${UUID.randomUUID()}.image"

        val cameraBitmap = detailedBitmap(4000, 3000)
        val cameraFile = File(directory, "images/$largeUuid").apply {
            outputStream().use { cameraBitmap.compress(Bitmap.CompressFormat.JPEG, 98, it) }
        }
        cameraBitmap.recycle()
        androidx.exifinterface.media.ExifInterface(cameraFile).apply {
            setAttribute(androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION,
                androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_90.toString())
            saveAttributes()
        }

        val dupBitmap = detailedBitmap(900, 600)
        val dupBytes = ByteArrayOutputStream().use { out ->
            dupBitmap.compress(Bitmap.CompressFormat.PNG, 100, out); dupBitmap.recycle(); out.toByteArray()
        }
        File(directory, "images/$dupUuid1").writeBytes(dupBytes)
        File(directory, "images/$dupUuid2").writeBytes(dupBytes)
        val tinyBytes = png()
        File(directory, "images/$tinyUuid").writeBytes(tinyBytes)

        val day1 = day
        val day2 = day.minusDays(1)
        database.diaryDao().insertDiary(DiaryEntity(day1.toString(), 1, 2, 1, "日1"))
        database.diaryDao().insertBlocks(listOf(
            BlockEntity("b1", day1.toString(), 0, "", largeUuid, "g1"),
            BlockEntity("b2", day1.toString(), 1, "", dupUuid1, "g1"),
        ))
        database.diaryDao().insertDiary(DiaryEntity(day2.toString(), 1, 2, 1, "日2"))
        database.diaryDao().insertBlocks(listOf(
            BlockEntity("b3", day2.toString(), 0, "", dupUuid2, "g2"),
            BlockEntity("b4", day2.toString(), 1, "", tinyUuid, "g2"),
        ))
        val beforeBytes = File(directory, "images").listFiles()!!.filter { it.isFile }.sumOf { it.length() }

        // Active edit session pauses migration.
        val openSession = repository.open(day1)
        assertEquals(0, repository.migrateLegacyImages())
        repository.close(openSession.session)

        // Low available space keeps original legacy images intact.
        val lowSpaceRepo = DiaryRepository(database, ImageStore(File(directory, "images")) { 100L })
        assertEquals(0, lowSpaceRepo.migrateLegacyImages())
        assertTrue(File(directory, "images/$largeUuid").isFile)

        val migratedCount = repository.migrateLegacyImages()
        assertEquals(4, migratedCount)
        assertEquals(0, repository.migrateLegacyImages())
        val afterFiles = File(directory, "images").listFiles()!!.filter { it.isFile }
        val afterBytes = afterFiles.sumOf { it.length() }
        assertEquals(3, afterFiles.size)
        assertTrue(afterBytes < beforeBytes / 2)

        val d1 = repository.open(day1)
        val d2 = repository.open(day2)
        assertEquals(d1.blocks[1].imageName, d2.blocks[0].imageName)
        assertTrue(repository.images.isCanonicalName(d1.blocks[0].imageName!!))
        assertEquals(0.75f, repository.images.aspectRatio(d1.blocks[0].imageName!!), .01f)
        assertTrue(repository.images.file(d2.blocks[1].imageName!!).length() <= tinyBytes.size)
        repository.close(d1.session)
        repository.close(d2.session)
    }

    @Test fun deleteReclaimsDatabaseSpaceWhilePreservingRemainingEntries() = runBlocking {
        val bigText = "测试存储回收段落 ".repeat(300)
        for (offset in 0 until 20) {
            val date = day.minusDays(offset.toLong())
            val opened = repository.open(date)
            repository.save(opened.session, List(4) { DiaryBlock(text = "$date-$it-$bigText") }, 1, "标题$offset")
            repository.close(opened.session)
        }
        val dbFile = File(directory, "diary.db")
        val walFile = File(directory, "diary.db-wal")
        repository.compactDatabaseIfNeeded(forceCheckpoint = true, vacuumThresholdPages = 1L)
        val fullSize = dbFile.length() + walFile.length()

        for (offset in 1 until 20) {
            val opened = repository.open(day.minusDays(offset.toLong()))
            repository.delete(opened.session)
        }
        val shrunkSize = dbFile.length() + walFile.length()
        assertTrue("Expected DB+WAL to shrink after deletes (before=$fullSize, after=$shrunkSize)", shrunkSize < fullSize / 2)
        val survivor = repository.open(day)
        assertTrue(survivor.exists)
        assertEquals("标题0", survivor.title)
        assertEquals(4, survivor.blocks.size)
    }

    @Test fun releasePendingImagesCleansUnreferencedFilesImmediatelyWithoutTouchingCommittedReferences() = runBlocking {
        val committedSession = repository.open(day.minusDays(1))
        val sharedBytes = ByteArrayOutputStream().use { out ->
            val bitmap = detailedBitmap(640, 480)
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out); bitmap.recycle(); out.toByteArray()
        }
        val sharedName = repository.importImage(committedSession.session) { ByteArrayInputStream(sharedBytes) }
        repository.save(committedSession.session, listOf(DiaryBlock(imageName = sharedName)), 1)
        repository.close(committedSession.session)

        val currentSession = repository.open(day)
        val batchShared = repository.importImage(currentSession.session) { ByteArrayInputStream(sharedBytes) }
        val uniqueBytes = ByteArrayOutputStream().use { out ->
            val bitmap = detailedBitmap(720, 480)
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out); bitmap.recycle(); out.toByteArray()
        }
        val batchUnique = repository.importImage(currentSession.session) { ByteArrayInputStream(uniqueBytes) }
        assertTrue(repository.images.file(batchUnique).isFile)

        repository.releasePendingImages(currentSession.session, listOf(batchShared, batchUnique))
        assertTrue(repository.images.file(sharedName).isFile)
        assertFalse(repository.images.file(batchUnique).exists())
        repository.close(currentSession.session)
    }

    private fun detailedBitmap(width: Int, height: Int): Bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
        val canvas = android.graphics.Canvas(this)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        paint.shader = android.graphics.LinearGradient(
            0f, 0f, width.toFloat(), height.toFloat(),
            intArrayOf(0xFFE8EEF5.toInt(), 0xFFD4E6D8.toInt(), 0xFFF5E6D3.toInt()),
            null,
            android.graphics.Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        paint.shader = null
        val step = (height / 24).coerceAtLeast(36)
        for (y in step until height step step) {
            paint.color = android.graphics.Color.rgb((y * 17) % 180, (y * 31) % 180, (y * 53) % 180)
            canvas.drawCircle(((y * 7) % width).toFloat(), y.toFloat(), 18f, paint)
            paint.color = android.graphics.Color.BLACK
            paint.textSize = 36f
            canvas.drawText("清晰度对照 $y 0123456789", 40f, y.toFloat(), paint)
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

    @Test fun versionFourMigrationPreservesExistingDiariesWithNullLastEditedAtAndTracksNewSaves() = runBlocking {
        database.close()
        SQLiteDatabase.openOrCreateDatabase(File(directory, "diary.db"), null).use { old ->
            old.execSQL("CREATE TABLE diaries (day TEXT NOT NULL PRIMARY KEY, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, revision INTEGER NOT NULL, title TEXT NOT NULL DEFAULT '')")
            old.execSQL("CREATE TABLE diary_blocks (id TEXT NOT NULL PRIMARY KEY, day TEXT NOT NULL, position INTEGER NOT NULL, text TEXT NOT NULL, imageName TEXT, imageGroupId TEXT, FOREIGN KEY(day) REFERENCES diaries(day) ON DELETE CASCADE)")
            old.execSQL("CREATE UNIQUE INDEX index_diary_blocks_day_position ON diary_blocks(day, position)")
            old.execSQL("CREATE TABLE legacy_import_receipts (day TEXT NOT NULL PRIMARY KEY, state TEXT NOT NULL)")
            old.execSQL("INSERT INTO diaries VALUES (?, 1000, 2000, 3, '旧日记标题')", arrayOf(day.toString()))
            old.execSQL("INSERT INTO diary_blocks VALUES ('old-b1', ?, 0, '旧日记正文', NULL, NULL)", arrayOf(day.toString()))
            old.version = 4
        }
        var currentTime = 1_700_000_000_000L
        reopen { currentTime }
        val legacy = repository.open(day)
        assertTrue(legacy.exists)
        assertNull(legacy.lastEditedAt)
        assertEquals("旧日记标题", legacy.title)
        assertEquals("旧日记正文", legacy.blocks.single().text)
        repository.close(legacy.session)

        val blankToday = repository.open(day.plusDays(2))
        val blankResult = repository.save(blankToday.session, listOf(DiaryBlock(text = " \n\t")), 1, " ")
        assertFalse(blankResult.exists)
        assertNull(blankResult.lastEditedAt)
        repository.close(blankToday.session)

        val newDay = day.plusDays(1)
        val created = repository.open(newDay)
        val firstSave = repository.save(created.session, listOf(DiaryBlock(text = "新日记正文")), 1, "新标题")
        assertTrue(firstSave.exists)
        assertEquals(1_700_000_000_000L, firstSave.lastEditedAt)

        val sqlite = database.openHelper.writableDatabase
        sqlite.execSQL("CREATE TRIGGER fail_edited_at BEFORE UPDATE ON diaries BEGIN SELECT RAISE(ABORT, 'simulated write failure'); END")
        currentTime = 1_700_000_060_000L
        assertThrows(Exception::class.java) {
            runBlocking { repository.save(created.session, listOf(DiaryBlock(text = "失败更新")), 2, "新标题") }
        }
        assertEquals(1_700_000_000_000L, database.diaryDao().diary(newDay.toString())!!.lastEditedAt)
        sqlite.execSQL("DROP TRIGGER fail_edited_at")

        val secondSave = repository.save(created.session, listOf(DiaryBlock(text = "二次成功保存")), 2, "新标题")
        assertEquals(1_700_000_060_000L, secondSave.lastEditedAt)
        repository.close(created.session)

        database.close()
        reopen { currentTime }
        assertNull(repository.open(day).lastEditedAt)
        assertEquals(1_700_000_060_000L, repository.open(newDay).lastEditedAt)
    }

    @Test fun effectiveDiaryCountOnlyCountsBodyTextOrImagesAndUpdatesOnDeleteAndClear() = runBlocking {
        val bodyDay = day
        val imageDay = day.minusDays(1)
        val titleOnlyDay = day.minusDays(2)
        val clearedDay = day.minusDays(3)
        val unsavedBlankDay = day.minusDays(4)

        repository.open(bodyDay).let {
            repository.save(it.session, listOf(DiaryBlock(text = "有正文的一天")), 1)
            repository.close(it.session)
        }
        repository.open(imageDay).let {
            val image = repository.importImage(it.session) { ByteArrayInputStream(png()) }
            repository.save(it.session, listOf(DiaryBlock(imageName = image)), 1)
            repository.close(it.session)
        }
        repository.open(titleOnlyDay).let {
            repository.save(it.session, emptyList(), 1, "仅标题日记")
            repository.close(it.session)
        }
        repository.open(clearedDay).let {
            repository.save(it.session, listOf(DiaryBlock(text = "先写再清空")), 1, "原标题")
            repository.save(it.session, listOf(DiaryBlock(text = " \n\t\u3000")), 2, "")
            repository.close(it.session)
        }
        repository.open(unsavedBlankDay).let {
            repository.save(it.session, listOf(DiaryBlock(text = " \n")), 1, " ")
            repository.close(it.session)
        }

        assertEquals(2, repository.effectiveDiaryCount.first())

        repository.open(titleOnlyDay).let {
            repository.save(it.session, listOf(DiaryBlock(text = "补上正文")), it.revision + 1, "仅标题日记")
            repository.close(it.session)
        }
        assertEquals(3, repository.effectiveDiaryCount.first())

        repository.open(bodyDay).let {
            repository.save(it.session, listOf(DiaryBlock(text = " \n\u3000")), it.revision + 1, "仅留标题")
            repository.close(it.session)
        }
        assertEquals(2, repository.effectiveDiaryCount.first())

        repository.open(imageDay).let {
            repository.delete(it.session)
        }
        assertEquals(1, repository.effectiveDiaryCount.first())
    }

    @Test fun versionFiveMigrationMarksExistingEntriesPendingTracksImagesAndResetsOnEdit() = runBlocking {
        database.close()
        val legacyImageName = "${UUID.randomUUID()}.image"
        val imagesDir = File(directory, "images").apply { mkdirs() }
        val legacyBytes = png(android.graphics.Color.BLUE)
        File(imagesDir, legacyImageName).writeBytes(legacyBytes)
        SQLiteDatabase.openOrCreateDatabase(File(directory, "diary.db"), null).use { old ->
            old.execSQL("CREATE TABLE diaries (day TEXT NOT NULL PRIMARY KEY, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, revision INTEGER NOT NULL, title TEXT NOT NULL DEFAULT '', lastEditedAt INTEGER)")
            old.execSQL("CREATE TABLE diary_blocks (id TEXT NOT NULL PRIMARY KEY, day TEXT NOT NULL, position INTEGER NOT NULL, text TEXT NOT NULL, imageName TEXT, imageGroupId TEXT, FOREIGN KEY(day) REFERENCES diaries(day) ON DELETE CASCADE)")
            old.execSQL("CREATE UNIQUE INDEX index_diary_blocks_day_position ON diary_blocks(day, position)")
            old.execSQL("CREATE TABLE legacy_import_receipts (day TEXT NOT NULL PRIMARY KEY, state TEXT NOT NULL)")
            old.execSQL("INSERT INTO diaries VALUES (?, 1000, 2000, 3, 'v5标题', 2000)", arrayOf(day.toString()))
            old.execSQL("INSERT INTO diary_blocks VALUES ('v5-text', ?, 0, 'v5正文', NULL, NULL)", arrayOf(day.toString()))
            old.execSQL("INSERT INTO diary_blocks VALUES ('v5-img', ?, 1, '', ?, NULL)", arrayOf(day.toString(), legacyImageName))
            old.execSQL("INSERT INTO legacy_import_receipts VALUES ('2020-01-01', 'imported')")
            old.version = 5
        }

        reopen()
        val opened = repository.open(day)
        assertTrue(opened.exists)
        assertEquals("v5标题", opened.title)
        assertEquals(2, opened.blocks.size)
        assertEquals(1, repository.pendingSyncCount.first())
        val migratedEntity = database.diaryDao().diary(day.toString())!!
        assertNull(migratedEntity.driveFileId)
        assertEquals(SyncStatus.PENDING, migratedEntity.syncStatus)
        assertEquals("imported", database.diaryDao().legacyReceipt("2020-01-01")?.state)

        val trackedImage = database.diaryDao().imageSyncByPath(File(imagesDir, legacyImageName).absolutePath)
        assertNotNull(trackedImage)
        assertEquals(64, trackedImage!!.sha256.length)
        assertEquals(SyncStatus.PENDING, trackedImage.syncStatus)

        repository.markDiarySynced(day.toString(), "drive-entry-1", opened.revision)
        assertEquals(0, repository.pendingSyncCount.first())

        val newImageName = repository.importImage(opened.session) { ByteArrayInputStream(png(android.graphics.Color.RED)) }
        val newImageRecord = database.diaryDao().imageSyncByPath(File(imagesDir, newImageName).absolutePath)
        assertNotNull(newImageRecord)
        assertEquals(repository.images.sha256(newImageName), newImageRecord!!.sha256)

        repository.save(opened.session, opened.blocks + DiaryBlock(imageName = newImageName), opened.revision + 1, "修改后的标题")
        val updatedEntity = database.diaryDao().diary(day.toString())!!
        assertEquals(SyncStatus.PENDING, updatedEntity.syncStatus)
        assertEquals("drive-entry-1", updatedEntity.driveFileId)
        assertEquals(1, repository.pendingSyncCount.first())

        // Removing the new image cleans its disk file and image sync table row
        repository.save(opened.session, opened.blocks, opened.revision + 2, "修改后的标题")
        assertFalse(repository.images.file(newImageName).exists())
        assertNull(database.diaryDao().imageSyncByPath(File(imagesDir, newImageName).absolutePath))
        repository.close(opened.session)
    }

    @Test fun backupWebpCompressionScalesDownLongEdgeWithoutMutatingOriginal(): Unit = runBlocking {
        val opened = repository.open(day)
        val largeBitmap = Bitmap.createBitmap(3000, 1500, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.CYAN) }
        val largeBytes = ByteArrayOutputStream().use { out ->
            largeBitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            largeBitmap.recycle()
            out.toByteArray()
        }
        val imageName = repository.importImage(opened.session) { ByteArrayInputStream(largeBytes) }
        repository.save(opened.session, listOf(DiaryBlock(imageName = imageName)), 1)
        repository.close(opened.session)

        val originalLength = repository.images.file(imageName).length()
        val tempDir = File(directory, "backup-temp")
        val compressed = repository.images.encodeWebpForBackup(imageName, tempDir, "test.webp")
        assertTrue(compressed.isFile)
        val decoded = android.graphics.BitmapFactory.decodeFile(compressed.path)
        assertNotNull(decoded)
        assertTrue(maxOf(decoded.width, decoded.height) <= 2048)
        decoded.recycle()
        assertEquals(originalLength, repository.images.file(imageName).length())
        tempDir.deleteRecursively()
    }

    private fun png(color: Int = android.graphics.Color.GREEN): ByteArray {
        val bitmap = Bitmap.createBitmap(24, 32, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        return ByteArrayOutputStream().use { stream ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
            bitmap.recycle()
            stream.toByteArray()
        }
    }
}
