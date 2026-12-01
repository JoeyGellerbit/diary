package com.localdiary.app

import android.app.Application
import androidx.room.Room
import com.localdiary.app.data.DiaryDatabase
import com.localdiary.app.data.DiaryRepository
import com.localdiary.app.images.ImageStore
import com.localdiary.app.sync.DriveApiClient
import com.localdiary.app.sync.DriveBackupManager
import com.localdiary.app.sync.DriveBackupRunner
import com.localdiary.app.sync.GoogleDriveAuthProvider
import com.localdiary.app.sync.SharedPrefsDriveFolderCache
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
                    DiaryDatabase.MIGRATION_4_5, DiaryDatabase.MIGRATION_5_6).build(),
            ImageStore(File(filesDir, "images")),
            maintenanceScope,
        )
    }

    val backupRunner: DriveBackupRunner by lazy {
        DriveBackupManager(
            repository = repository,
            authProvider = GoogleDriveAuthProvider(this),
            driveApi = DriveApiClient(),
            folderCache = SharedPrefsDriveFolderCache(this),
            tempRootDir = cacheDir,
        )
    }

    override fun onCreate() {
        super.onCreate()
        maintenanceScope.launch { repository.runStartupMaintenance() }
    }
}
