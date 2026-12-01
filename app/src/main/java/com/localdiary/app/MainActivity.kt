package com.localdiary.app

import android.os.Bundle
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.localdiary.app.ui.DiaryApp
import com.localdiary.app.ui.DiaryTheme
import com.localdiary.app.ui.DiaryViewModel
import java.time.Duration
import java.time.ZonedDateTime
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var midnightJob: Job? = null
    private val dateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { observeDate() }
    }
    private val diaryViewModel by lazy {
        ViewModelProvider(this, object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                val app = application as DiaryApplication
                return DiaryViewModel(app.repository, app.backupRunner) as T
            }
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

    override fun onStart() {
        super.onStart()
        ContextCompat.registerReceiver(this, dateReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        observeDate()
    }

    private fun observeDate() {
        diaryViewModel.refreshDate()
        midnightJob?.cancel()
        midnightJob = lifecycleScope.launch {
            while (isActive) {
                val now = ZonedDateTime.now()
                delay(Duration.between(now, now.toLocalDate().plusDays(1).atStartOfDay(now.zone)).toMillis().coerceAtLeast(1))
                diaryViewModel.refreshDate()
            }
        }
    }

    override fun onStop() {
        midnightJob?.cancel()
        unregisterReceiver(dateReceiver)
        diaryViewModel.saveInBackground()
        super.onStop()
    }
}
