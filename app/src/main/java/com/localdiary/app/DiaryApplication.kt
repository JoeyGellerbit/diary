package com.localdiary.app

import android.app.Application
import androidx.room.Room
import com.localdiary.app.data.DiaryDatabase
import com.localdiary.app.data.DiaryRepository
import com.localdiary.app.images.ImageStore
import java.io.File

class DiaryApplication : Application() {
    val repository: DiaryRepository by lazy {
        DiaryRepository(
            Room.databaseBuilder(this, DiaryDatabase::class.java, "diary.db")
                .addMigrations(DiaryDatabase.MIGRATION_1_2, DiaryDatabase.MIGRATION_2_3, DiaryDatabase.MIGRATION_3_4).build(),
            ImageStore(File(filesDir, "images")),
            legacySource = { assets.open("legacy-diaries.json") },
        )
    }
}
