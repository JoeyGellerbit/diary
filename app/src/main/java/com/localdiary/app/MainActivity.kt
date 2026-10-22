package com.localdiary.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.localdiary.app.ui.DiaryApp
import com.localdiary.app.ui.DiaryTheme
import com.localdiary.app.ui.DiaryViewModel

class MainActivity : ComponentActivity() {
    private val diaryViewModel by lazy {
        ViewModelProvider(this, object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                DiaryViewModel((application as DiaryApplication).repository) as T
        })[DiaryViewModel::class.java]
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            DiaryTheme {
                DiaryApp(diaryViewModel, (application as DiaryApplication).repository.images)
            }
        }
    }

    override fun onStop() {
        diaryViewModel.saveInBackground()
        super.onStop()
    }
}
