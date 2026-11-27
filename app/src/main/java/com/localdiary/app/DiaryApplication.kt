package com.localdiary.app

import android.app.Application
import androidx.room.Room
import com.localdiary.app.data.DiaryDatabase
import com.localdiary.app.data.DiaryRepository
import com.localdiary.app.images.ImageStore
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class DiaryApplication : Application() {
    private val maintenanceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val repository: DiaryRepository by lazy {
        DiaryRepository(
            Room.databaseBuilder(this, DiaryDatabase::class.java, "diary.db")
                .addMigrations(DiaryDatabase.MIGRATION_1_2, DiaryDatabase.MIGRATION_2_3, DiaryDatabase.MIGRATION_3_4,
                    DiaryDatabase.MIGRATION_4_5).build(),
            ImageStore(File(filesDir, "images")),
            maintenanceScope,
        )
    }

    override fun onCreate() {
        super.onCreate()
        maintenanceScope.launch { repository.runStartupMaintenance() }
    }
}
