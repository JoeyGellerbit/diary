package com.localdiary.app.sync

import android.app.PendingIntent
import android.content.Intent
import android.graphics.Bitmap
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.localdiary.app.data.DiaryBlock
import com.localdiary.app.data.DiaryDatabase
import com.localdiary.app.data.DiaryRepository
import com.localdiary.app.data.SyncStatus
import com.localdiary.app.images.ImageStore
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONObject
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
class DriveBackupManagerTest {
    private lateinit var directory: File
    private lateinit var tempDir: File
    private lateinit var database: DiaryDatabase
    private lateinit var repository: DiaryRepository
    private lateinit var server: MockWebServer
    private lateinit var folderCache: InMemoryFolderCache

    @Before
    fun setUp() {
        val shortRoot = System.getProperty("diary.test.root") ?: System.getProperty("java.io.tmpdir")
        directory = File(shortRoot, "drive-sync-${UUID.randomUUID()}").apply { mkdirs() }
        tempDir = File(directory, "cache").apply { mkdirs() }
        database = Room.databaseBuilder(
            ApplicationProvider.getApplicationContext(),
            DiaryDatabase::class.java,
            File(directory, "diary.db").path,
        ).addMigrations(
            DiaryDatabase.MIGRATION_1_2,
            DiaryDatabase.MIGRATION_2_3,
            DiaryDatabase.MIGRATION_3_4,
            DiaryDatabase.MIGRATION_4_5,
            DiaryDatabase.MIGRATION_5_6,
        ).build()
        repository = DiaryRepository(database, ImageStore(File(directory, "images")))
        server = MockWebServer()
        server.start()
        folderCache = InMemoryFolderCache()
    }

    @After
    fun tearDown() {
        server.shutdown()
        database.close()
        directory.deleteRecursively()
    }

    @Test
    fun fullSyncCreatesFoldersCompressesDeduplicatesImagesUploadsAndUpdatesOnEdit() = runBlocking {
        val day1 = LocalDate.of(2026, 11, 1)
        val day2 = LocalDate.of(2026, 11, 2)
        val samePng = png(android.graphics.Color.MAGENTA)

        val img1 = repository.open(day1).let { opened ->
            val img = repository.importImage(opened.session) { ByteArrayInputStream(samePng) }
            repository.save(opened.session, listOf(DiaryBlock(text = "第一天"), DiaryBlock(imageName = img)), 1, "标题一")
            repository.close(opened.session)
            img
        }
        repository.open(day2).let { opened ->
            val img2 = repository.importImage(opened.session) { ByteArrayInputStream(samePng) }
            assertEquals(img1, img2)
            repository.save(opened.session, listOf(DiaryBlock(text = "第二天"), DiaryBlock(imageName = img2)), 1, "标题二")
            repository.close(opened.session)
        }

        val state = FakeDriveState()
        server.dispatcher = state.dispatcher()

        val apiClient = DriveApiClient(
            client = OkHttpClient(),
            apiBaseUrl = server.url("/drive/v3").toString().trimEnd('/'),
            uploadBaseUrl = server.url("/upload/drive/v3").toString().trimEnd('/'),
        )
        val manager = DriveBackupManager(
            repository = repository,
            authProvider = FakeAuthProvider("token-123"),
            driveApi = apiClient,
            folderCache = folderCache,
            tempRootDir = tempDir,
        )

        val progressEvents = mutableListOf<SyncProgress>()
        val firstOutcome = manager.sync({ null }) { progressEvents += it }
        assertTrue(firstOutcome is SyncOutcome.Success)
        firstOutcome as SyncOutcome.Success
        assertEquals(2, firstOutcome.syncedDiaries)
        assertEquals(1, firstOutcome.syncedImages)
        assertEquals(0, repository.pendingSyncCount.first())
        assertNotNull(folderCache.get())
        assertEquals(1, state.imageUploadCount)
        assertEquals(2, state.entryCreateCount)
        assertEquals(0, state.entryPatchCount)
        assertFalse(File(tempDir, "drive-sync-work").exists())

        val entry1Json = JSONObject(state.uploadedFiles.values.first { it.name == "entry_$day1.json" }.content.toString(Charsets.UTF_8))
        assertEquals("标题一", entry1Json.getString("title"))
        assertEquals("第一天", entry1Json.getString("body"))
        assertEquals(1, entry1Json.getJSONArray("images").length())
        assertTrue(entry1Json.getJSONArray("images").getJSONObject(0).getString("driveFileId").isNotBlank())

        // Progress included image and diary steps
        assertTrue(progressEvents.any { it == SyncProgress.SyncingImages(1, 1) })
        assertTrue(progressEvents.any { it == SyncProgress.SyncingDiaries(2, 2) })

        // Edit day1 -> status becomes PENDING, second sync uses PATCH media update
        repository.open(day1).let { opened ->
            repository.save(opened.session, listOf(DiaryBlock(text = "第一天修订"), DiaryBlock(imageName = img1)), opened.revision + 1, "标题一修订")
            repository.close(opened.session)
        }
        assertEquals(1, repository.pendingSyncCount.first())

        val secondOutcome = manager.sync({ null }) {}
        assertTrue(secondOutcome is SyncOutcome.Success)
        assertEquals(1, state.imageUploadCount)
        assertEquals(1, state.entryPatchCount)
        assertEquals(0, repository.pendingSyncCount.first())
        val patchedJson = JSONObject(state.uploadedFiles.values.first { it.name == "entry_$day1.json" }.content.toString(Charsets.UTF_8))
        assertEquals("标题一修订", patchedJson.getString("title"))
        assertEquals("第一天修订", patchedJson.getString("body"))
    }

    @Test
    fun folderAndEntry404AutomaticallyRebuildAndRecreate() = runBlocking {
        val day1 = LocalDate.of(2026, 11, 5)
        repository.open(day1).let { opened ->
            repository.save(opened.session, listOf(DiaryBlock(text = "测试404重建")), 1, "404测试")
            repository.close(opened.session)
        }

        val state = FakeDriveState()
        server.dispatcher = state.dispatcher()
        val apiClient = DriveApiClient(
            client = OkHttpClient(),
            apiBaseUrl = server.url("/drive/v3").toString().trimEnd('/'),
            uploadBaseUrl = server.url("/upload/drive/v3").toString().trimEnd('/'),
        )
        val manager = DriveBackupManager(
            repository = repository,
            authProvider = FakeAuthProvider("token-404"),
            driveApi = apiClient,
            folderCache = folderCache,
            tempRootDir = tempDir,
        )

        // Pre-seed stale folder cache AND stale entry drive_file_id
        folderCache.save(DriveFolders("deleted-root", "deleted-entries", "deleted-images"))
        val entity = database.diaryDao().diary(day1.toString())!!
        database.diaryDao().markDiarySynced(day1.toString(), "deleted-file-id", entity.revision)
        database.diaryDao().markDiaryPending(day1.toString())

        val outcome = manager.sync({ null }) {}
        assertTrue("Expected Success after 404 rebuild, got $outcome", outcome is SyncOutcome.Success)
        assertEquals(0, repository.pendingSyncCount.first())
        val updated = database.diaryDao().diary(day1.toString())!!
        assertNotEquals("deleted-file-id", updated.driveFileId)
        assertNotNull(folderCache.get())
        assertNotEquals("deleted-entries", folderCache.get()!!.entriesId)
    }

    @Test
    fun failedImageSkipsOnlyAffectedDiaryAndGlobalErrorPreservesPriorSyncedEntries() = runBlocking {
        val badDay = LocalDate.of(2026, 11, 10)
        val goodDay1 = LocalDate.of(2026, 11, 11)
        val goodDay2 = LocalDate.of(2026, 11, 12)

        val missingImg = repository.open(badDay).let { opened ->
            val img = repository.importImage(opened.session) { ByteArrayInputStream(png(android.graphics.Color.YELLOW)) }
            repository.save(opened.session, listOf(DiaryBlock(imageName = img)), 1, "缺图日记")
            repository.close(opened.session)
            img
        }
        // Delete local image file to simulate corrupt/missing local image
        assertTrue(repository.images.file(missingImg).delete())

        repository.open(goodDay1).let { opened ->
            repository.save(opened.session, listOf(DiaryBlock(text = "正常日记1")), 1, "正常1")
            repository.close(opened.session)
        }
        repository.open(goodDay2).let { opened ->
            repository.save(opened.session, listOf(DiaryBlock(text = "正常日记2")), 1, "正常2")
            repository.close(opened.session)
        }

        val state = FakeDriveState()
        server.dispatcher = state.dispatcher()
        val apiClient = DriveApiClient(
            client = OkHttpClient(),
            apiBaseUrl = server.url("/drive/v3").toString().trimEnd('/'),
            uploadBaseUrl = server.url("/upload/drive/v3").toString().trimEnd('/'),
        )
        val manager = DriveBackupManager(
            repository = repository,
            authProvider = FakeAuthProvider("token-ok"),
            driveApi = apiClient,
            folderCache = folderCache,
            tempRootDir = tempDir,
        )

        val partial = manager.sync({ null }) {}
        assertTrue("Expected PartialSuccess, got $partial", partial is SyncOutcome.PartialSuccess)
        partial as SyncOutcome.PartialSuccess
        assertEquals(2, partial.syncedDiaries)
        assertEquals(1, partial.failedDiaries)
        assertEquals(SyncStatus.PENDING, database.diaryDao().diary(badDay.toString())!!.syncStatus)
        assertEquals(SyncStatus.SYNCED, database.diaryDao().diary(goodDay1.toString())!!.syncStatus)
        assertEquals(SyncStatus.SYNCED, database.diaryDao().diary(goodDay2.toString())!!.syncStatus)
        assertFalse(state.uploadedFiles.values.any { it.name == "entry_$badDay.json" })

        // Now simulate global 500 error mid-batch when syncing 2 fresh entries
        val day3 = LocalDate.of(2026, 11, 13)
        val day4 = LocalDate.of(2026, 11, 14)
        repository.open(day3).let { opened ->
            repository.save(opened.session, listOf(DiaryBlock(text = "第三篇")), 1, "三")
            repository.close(opened.session)
        }
        repository.open(day4).let { opened ->
            repository.save(opened.session, listOf(DiaryBlock(text = "第四篇")), 1, "四")
            repository.close(opened.session)
        }
        state.failOnMultipartEntryNumber = 4 // fail when uploading the 2nd new entry (total 4th multipart entry)
        val failed = manager.sync({ null }) {}
        assertTrue("Expected Failed on HTTP 500, got $failed", failed is SyncOutcome.Failed)
        failed as SyncOutcome.Failed
        assertEquals(1, failed.syncedDiaries)
        assertEquals(SyncStatus.SYNCED, database.diaryDao().diary(day3.toString())!!.syncStatus)
        assertEquals(SyncStatus.PENDING, database.diaryDao().diary(day4.toString())!!.syncStatus)
    }

    @Test
    fun cancelledAuthorizationReturnsFriendlyFailureWithoutTouchDrive() = runBlocking {
        val day1 = LocalDate.of(2026, 11, 15)
        repository.open(day1).let { opened ->
            repository.save(opened.session, listOf(DiaryBlock(text = "未授权")), 1)
            repository.close(opened.session)
        }
        val manager = DriveBackupManager(
            repository = repository,
            authProvider = object : DriveAuthProvider {
                override suspend fun acquireAccessToken(launchResolution: suspend (PendingIntent) -> Intent?): String {
                    throw AuthCancelledException("已取消 Google 账号授权。")
                }
            },
            driveApi = DriveApiClient(apiBaseUrl = server.url("/drive/v3").toString().trimEnd('/')),
            folderCache = folderCache,
            tempRootDir = tempDir,
        )
        val outcome = manager.sync({ null }) {}
        assertTrue(outcome is SyncOutcome.Failed)
        assertEquals("已取消 Google 账号授权。", (outcome as SyncOutcome.Failed).reason)
        assertEquals(0, server.requestCount)
    }

    private class InMemoryFolderCache : DriveFolderCache {
        private var current: DriveFolders? = null
        override fun get(): DriveFolders? = current
        override fun save(folders: DriveFolders) { current = folders }
        override fun clear() { current = null }
    }

    private class FakeAuthProvider(private val token: String) : DriveAuthProvider {
        override suspend fun acquireAccessToken(launchResolution: suspend (PendingIntent) -> Intent?): String = token
    }

    private data class StoredDriveFile(val id: String, val name: String, val parentId: String, val content: ByteArray)

    private class FakeDriveState {
        private var nextId = 1
        val folders = mutableMapOf<String, Triple<String, String, String>>() // id -> (name, parentId, id)
        val uploadedFiles = mutableMapOf<String, StoredDriveFile>()
        var imageUploadCount = 0
        var entryCreateCount = 0
        var entryPatchCount = 0
        var failOnMultipartEntryNumber = Int.MAX_VALUE

        fun dispatcher(): Dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.getHeader("Authorization")?.startsWith("Bearer ") != true) {
                    return MockResponse().setResponseCode(401)
                }
                val path = request.requestUrl!!.encodedPath
                return when {
                    request.method == "GET" && path == "/drive/v3/files" -> handleQuery(request)
                    request.method == "POST" && path == "/drive/v3/files" -> handleCreateFolder(request)
                    request.method == "POST" && path == "/upload/drive/v3/files" -> handleMultipartUpload(request)
                    request.method == "PATCH" && path.startsWith("/upload/drive/v3/files/") -> handlePatchMedia(request, path)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        private fun handleQuery(request: RecordedRequest): MockResponse {
            val q = request.requestUrl!!.queryParameter("q").orEmpty()
            val name = Regex("name = '([^']+)'").find(q)?.groupValues?.get(1).orEmpty()
            val parent = Regex("'([^']+)' in parents").find(q)?.groupValues?.get(1).orEmpty()
            if (parent != "root" && !folders.containsKey(parent)) {
                return MockResponse().setResponseCode(404).setBody("""{"error":{"message":"Parent not found"}}""")
            }
            val arr = org.json.JSONArray()
            if (q.contains("mimeType = 'application/vnd.google-apps.folder'")) {
                folders.values.firstOrNull { it.first == name && it.second == parent }?.let {
                    arr.put(JSONObject().put("id", it.third).put("name", it.first))
                }
            } else {
                uploadedFiles.values.firstOrNull { it.name == name && it.parentId == parent }?.let {
                    arr.put(JSONObject().put("id", it.id).put("name", it.name))
                }
            }
            return MockResponse().setResponseCode(200).setBody(JSONObject().put("files", arr).toString())
        }

        private fun handleCreateFolder(request: RecordedRequest): MockResponse {
            val json = JSONObject(request.body.readUtf8())
            val name = json.getString("name")
            val parent = json.getJSONArray("parents").getString(0)
            if (parent != "root" && !folders.containsKey(parent)) {
                return MockResponse().setResponseCode(404).setBody("""{"error":{"message":"Parent not found"}}""")
            }
            val id = "folder-${nextId++}"
            folders[id] = Triple(name, parent, id)
            return MockResponse().setResponseCode(200).setBody(JSONObject().put("id", id).toString())
        }

        private fun handleMultipartUpload(request: RecordedRequest): MockResponse {
            val contentType = request.getHeader("Content-Type").orEmpty()
            val boundary = contentType.substringAfter("boundary=").trim()
            val rawBytes = request.body.readByteArray()
            val rawText = rawBytes.toString(Charsets.ISO_8859_1)
            val parts = rawText.split("--$boundary").filter { it.contains("\r\n\r\n") }
            val metaText = parts[0].substringAfter("\r\n\r\n").trimEnd('\r', '\n')
            val meta = JSONObject(metaText)
            val name = meta.getString("name")
            val parent = meta.getJSONArray("parents").getString(0)
            if (!folders.containsKey(parent)) {
                return MockResponse().setResponseCode(404).setBody("""{"error":{"message":"Parent folder missing"}}""")
            }
            val payloadStart = rawText.indexOf("\r\n\r\n", rawText.indexOf(parts[1])) + 4
            val payloadEnd = rawText.lastIndexOf("\r\n--$boundary--")
            val mediaBytes = rawBytes.copyOfRange(payloadStart, payloadEnd)

            if (name.endsWith(".webp")) {
                imageUploadCount++
            } else {
                entryCreateCount++
                if (entryCreateCount >= failOnMultipartEntryNumber) {
                    return MockResponse().setResponseCode(500).setBody("""{"error":{"message":"Simulated Drive 500"}}""")
                }
            }
            val id = "file-${nextId++}"
            uploadedFiles[id] = StoredDriveFile(id, name, parent, mediaBytes)
            return MockResponse().setResponseCode(200).setBody(JSONObject().put("id", id).toString())
        }

        private fun handlePatchMedia(request: RecordedRequest, path: String): MockResponse {
            val fileId = path.substringAfterLast("/")
            val existing = uploadedFiles[fileId]
                ?: return MockResponse().setResponseCode(404).setBody("""{"error":{"message":"File not found"}}""")
            entryPatchCount++
            val updatedBytes = request.body.readByteArray()
            uploadedFiles[fileId] = existing.copy(content = updatedBytes)
            return MockResponse().setResponseCode(200).setBody(JSONObject().put("id", fileId).toString())
        }
    }

    private fun png(color: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(32, 24, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        return ByteArrayOutputStream().use { stream ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
            bitmap.recycle()
            stream.toByteArray()
        }
    }
}
