package com.localdiary.app.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "diaries")
data class DiaryEntity(
    @PrimaryKey val day: String,
    val createdAt: Long,
    val updatedAt: Long,
    val revision: Long,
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
)

data class DiarySummary(val day: String, val excerpt: String?, val hasImages: Boolean)

@Dao
interface DiaryDao {
    @Query("SELECT * FROM diaries WHERE day = :day")
    suspend fun diary(day: String): DiaryEntity?

    @Query("SELECT * FROM diary_blocks WHERE day = :day ORDER BY position")
    suspend fun blocks(day: String): List<BlockEntity>

    @Query("""
        SELECT d.day,
        (SELECT substr(b.text, 1, 160) FROM diary_blocks b
         WHERE b.day = d.day AND length(trim(b.text)) > 0 ORDER BY b.position LIMIT 1) AS excerpt,
        EXISTS(SELECT 1 FROM diary_blocks b WHERE b.day = d.day AND b.imageName IS NOT NULL) AS hasImages
        FROM diaries d ORDER BY d.day DESC
    """)
    fun observeSummaries(): Flow<List<DiarySummary>>

    @Query("SELECT day FROM diaries WHERE day >= :start AND day < :end ORDER BY day")
    suspend fun datesBetween(start: String, end: String): List<String>

    @Query("SELECT imageName FROM diary_blocks WHERE imageName IS NOT NULL")
    suspend fun imageReferences(): List<String>

    @Insert
    suspend fun insertDiary(diary: DiaryEntity)

    @Query("UPDATE diaries SET updatedAt = :updatedAt, revision = :revision WHERE day = :day")
    suspend fun updateDiary(day: String, updatedAt: Long, revision: Long)

    @Insert
    suspend fun insertBlocks(blocks: List<BlockEntity>)

    @Query("DELETE FROM diary_blocks WHERE day = :day")
    suspend fun deleteBlocks(day: String)

    @Query("DELETE FROM diaries WHERE day = :day")
    suspend fun deleteDiary(day: String)
}

@Database(entities = [DiaryEntity::class, BlockEntity::class], version = 1, exportSchema = true)
abstract class DiaryDatabase : RoomDatabase() {
    abstract fun diaryDao(): DiaryDao
}
