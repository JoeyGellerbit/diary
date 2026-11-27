package com.localdiary.app.data

import androidx.room.Dao
import androidx.room.ColumnInfo
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "diaries")
data class DiaryEntity(
    @PrimaryKey val day: String,
    val createdAt: Long,
    val updatedAt: Long,
    val revision: Long,
    @ColumnInfo(defaultValue = "''") val title: String = "",
    val lastEditedAt: Long? = null,
)

@Entity(
    tableName = "diary_blocks",
    foreignKeys = [ForeignKey(
        entity = DiaryEntity::class,
        parentColumns = ["day"],
        childColumns = ["day"],
        onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index(value = ["day", "position"], unique = true)],
)
data class BlockEntity(
    @PrimaryKey val id: String,
    val day: String,
    val position: Int,
    val text: String,
    val imageName: String?,
    val imageGroupId: String? = null,
)

data class DiarySummary(val day: String, val title: String, val hasImages: Boolean)

data class DiaryContentSlice(val day: String, val text: String, val hasImage: Boolean)

// 整篇删除后仍保留回执，防止 APK 内原文在下次启动时复活。
@Entity(tableName = "legacy_import_receipts")
data class LegacyImportReceipt(@PrimaryKey val day: String, val state: String)

@Dao
interface DiaryDao {
    @Query("SELECT * FROM legacy_import_receipts WHERE day = :day")
    suspend fun legacyReceipt(day: String): LegacyImportReceipt?

    @Insert
    suspend fun insertLegacyReceipt(receipt: LegacyImportReceipt)

    @Query("UPDATE legacy_import_receipts SET state = 'deleted' WHERE day = :day AND state = 'imported'")
    suspend fun markLegacyDeleted(day: String)

    @Query("SELECT * FROM diaries WHERE day = :day")
    suspend fun diary(day: String): DiaryEntity?

    @Query("SELECT * FROM diary_blocks WHERE day = :day ORDER BY position")
    suspend fun blocks(day: String): List<BlockEntity>

    @Query("""
        SELECT d.day, d.title,
        EXISTS(SELECT 1 FROM diary_blocks b WHERE b.day = d.day AND b.imageName IS NOT NULL) AS hasImages
        FROM diaries d ORDER BY d.day DESC
    """)
    fun observeSummaries(): Flow<List<DiarySummary>>

    @Query("""
        SELECT b.day, b.text, (b.imageName IS NOT NULL) AS hasImage
        FROM diaries d
        INNER JOIN diary_blocks b ON b.day = d.day
        WHERE b.imageName IS NOT NULL OR b.text != ''
    """)
    fun observeContentSlices(): Flow<List<DiaryContentSlice>>

    @Query("SELECT day FROM diaries WHERE day >= :start AND day < :end ORDER BY day")
    suspend fun datesBetween(start: String, end: String): List<String>

    @Query("SELECT imageName FROM diary_blocks WHERE imageName IS NOT NULL")
    suspend fun imageReferences(): List<String>

    @Query("UPDATE diary_blocks SET imageName = :newName WHERE imageName = :oldName")
    suspend fun replaceImageName(oldName: String, newName: String)

    @Insert
    suspend fun insertDiary(diary: DiaryEntity)

    @Query("UPDATE diaries SET updatedAt = :updatedAt, revision = :revision, title = :title, lastEditedAt = :lastEditedAt WHERE day = :day")
    suspend fun updateDiary(day: String, updatedAt: Long, revision: Long, title: String, lastEditedAt: Long)

    @Insert
    suspend fun insertBlocks(blocks: List<BlockEntity>)

    @Query("DELETE FROM diary_blocks WHERE day = :day")
    suspend fun deleteBlocks(day: String)

    @Query("DELETE FROM diaries WHERE day = :day")
    suspend fun deleteDiary(day: String)
}

@Database(entities = [DiaryEntity::class, BlockEntity::class, LegacyImportReceipt::class], version = 5, exportSchema = true)
abstract class DiaryDatabase : RoomDatabase() {
    abstract fun diaryDao(): DiaryDao

    companion object {
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE diaries ADD COLUMN lastEditedAt INTEGER")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS legacy_import_receipts (day TEXT NOT NULL PRIMARY KEY, state TEXT NOT NULL)")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE diary_blocks ADD COLUMN imageGroupId TEXT")
            }
        }

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE diaries ADD COLUMN title TEXT NOT NULL DEFAULT ''")
            }
        }
    }
}
