package com.localdiary.app.sync

import android.content.Context

data class DriveFolders(
    val rootId: String,
    val entriesId: String,
    val imagesId: String,
)

interface DriveFolderCache {
    fun get(): DriveFolders?
    fun save(folders: DriveFolders)
    fun clear()
}

class SharedPrefsDriveFolderCache(context: Context) : DriveFolderCache {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun get(): DriveFolders? {
        val root = prefs.getString(KEY_ROOT_ID, null)?.takeIf { it.isNotBlank() } ?: return null
        val entries = prefs.getString(KEY_ENTRIES_ID, null)?.takeIf { it.isNotBlank() } ?: return null
        val images = prefs.getString(KEY_IMAGES_ID, null)?.takeIf { it.isNotBlank() } ?: return null
        return DriveFolders(root, entries, images)
    }

    override fun save(folders: DriveFolders) {
        prefs.edit()
            .putString(KEY_ROOT_ID, folders.rootId)
            .putString(KEY_ENTRIES_ID, folders.entriesId)
            .putString(KEY_IMAGES_ID, folders.imagesId)
            .apply()
    }

    override fun clear() {
        prefs.edit().clear().apply()
    }

    companion object {
        private const val PREFS_NAME = "drive_backup_folders"
        private const val KEY_ROOT_ID = "root_folder_id"
        private const val KEY_ENTRIES_ID = "entries_folder_id"
        private const val KEY_IMAGES_ID = "images_folder_id"
    }
}
