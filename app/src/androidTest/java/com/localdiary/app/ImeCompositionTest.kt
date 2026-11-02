package com.localdiary.app

import android.content.Context
import android.graphics.Bitmap
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.localdiary.app.data.DiaryBlock
import com.localdiary.app.data.DiaryDatabase
import com.localdiary.app.data.DiaryRepository
import com.localdiary.app.images.ImageStore
import com.localdiary.app.ui.DiaryApp
import com.localdiary.app.ui.DiaryTheme
import com.localdiary.app.ui.DiaryViewModel
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalComposeUiApi::class)
class ImeCompositionTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var database: DiaryDatabase
    private lateinit var repository: DiaryRepository
    private lateinit var viewModel: DiaryViewModel
    private var today = LocalDate.now()
    private val store = ViewModelStore()
    @Volatile private var connection: InputConnection? = null
    private var sessions = 0
    private val interceptor = PlatformTextInputInterceptor { request, _ ->
        connection = request.createInputConnection(EditorInfo())
        sessions++
        try { awaitCancellation() } finally { connection = null }
    }

    @Before fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertTrue(context.packageName.endsWith(".debug"))
        database = Room.inMemoryDatabaseBuilder(context, DiaryDatabase::class.java).build()
        repository = DiaryRepository(database, ImageStore(File(context.cacheDir, "ime-test-images")))
        today = LocalDate.now()
        viewModel = DiaryViewModel(repository) { today }
        store.put("editor", viewModel)
    }

    @After fun tearDown() {
        compose.runOnIdle { store.clear() }
        database.close()
    }

    @Test fun bodyCompositionReplacesAcrossSavingAndPreservesIntentionalRepeats() {
        verifyComposition(title = false)
    }

    @Test fun titleCompositionReplacesAcrossSavingAndPreservesIntentionalRepeats() {
        verifyComposition(title = true)
    }

    @Test fun expiredDiaryRejectsImeChangesBeforeTheActivityRefreshes() {
        val prefix = "原文："
        val suffix = "，后文保留"
        openEditor(title = false, prefix, suffix)
        edit { setComposingText("午夜前输入", 1) }
        val expected = prefix + "午夜前输入" + suffix
        val originalDay = today
        compose.runOnUiThread { today = today.plusDays(1) }
        edit { setComposingText("午夜后不能写入", 1) }
        compose.onNodeWithTag("diary-text-ime-body").assertTextEquals(expected)
        compose.runOnIdle {
            assertEquals(expected, currentValue(false).text)
            assertFalse(viewModel.isInputAllowed())
            viewModel.refreshDate()
            assertFalse(viewModel.editor.value!!.editing)
            viewModel.back()
        }
        compose.waitUntil(5000) { viewModel.editor.value == null }
        runBlocking {
            val restored = repository.open(originalDay)
            assertEquals(expected, restored.blocks.single().text)
            repository.close(restored.session)
        }
    }

    private fun openEditor(title: Boolean, prefix: String, suffix: String): Int {
        runBlocking {
            val opened = repository.open(today)
            repository.save(opened.session, listOf(DiaryBlock(id = "ime-body", text = prefix + suffix)),
                opened.revision + 1, prefix + suffix)
            repository.close(opened.session)
        }
        compose.setContent {
            DiaryTheme {
                InterceptPlatformTextInput(interceptor) { DiaryApp(viewModel, repository.images) }
            }
        }
        if (compose.onAllNodesWithText("知道了").fetchSemanticsNodes().isNotEmpty())
            compose.onNodeWithText("知道了").performClick()
        compose.onNodeWithText("写今天").performClick()
        compose.waitUntil { viewModel.editor.value != null }
        compose.onNodeWithText("编辑").performClick()
        compose.onNodeWithTag(if (title) "diary-title" else "diary-text-ime-body").performClick()
        compose.waitUntil { connection != null }
        val sessionCount = compose.runOnIdle { sessions }
        edit { setSelection(prefix.length, prefix.length) }
        return sessionCount
    }

    private fun verifyComposition(title: Boolean) {
        val prefix = "原文："
        val suffix = "，后文保留"
        val sessionCount = openEditor(title, prefix, suffix)
        val revisions = listOf("今天", "今天很", "今天很鱼快", "今天很愉快") +
            List(24) { if (it % 2 == 0) "今天很愉快" else "今天很愉快。" }
        revisions.forEachIndexed { index, text ->
            edit { setComposingText(text, 1) }
            assertValue(title, prefix + text + suffix, TextRange(prefix.length + text.length),
                TextRange(prefix.length, prefix.length + text.length))
            if (index % 7 == 0) {
                compose.waitUntil(5000) {
                    viewModel.editor.value!!.let { it.savedRevision == it.revision }
                }
                assertValue(title, prefix + text + suffix, TextRange(prefix.length + text.length),
                    TextRange(prefix.length, prefix.length + text.length))
            }
        }
        val phrase = "今天很愉快。"
        compose.runOnUiThread {
            repeat(40) { index ->
                requireNotNull(connection).setComposingText(if (index % 2 == 0) "今天很鱼快。" else phrase, 1)
            }
        }
        compose.waitForIdle()
        assertValue(title, prefix + phrase + suffix, TextRange(prefix.length + phrase.length),
            TextRange(prefix.length, prefix.length + phrase.length))
        edit {
            setComposingRegion(prefix.length, prefix.length + phrase.length)
            setSelection(prefix.length + 2, prefix.length + 2)
        }
        assertValue(title, prefix + phrase + suffix, TextRange(prefix.length + 2),
            TextRange(prefix.length, prefix.length + phrase.length))
        edit { setComposingText(phrase, 1) }
        compose.waitUntil(5000) { viewModel.editor.value!!.let { it.savedRevision == it.revision } }
        assertValue(title, prefix + phrase + suffix, TextRange(prefix.length + phrase.length),
            TextRange(prefix.length, prefix.length + phrase.length))
        compose.runOnIdle { assertEquals(sessionCount, sessions) }
        saveScreen(if (title) "ime-title-composing" else "ime-body-composing")

        edit { commitText(phrase, 1) }
        assertValue(title, prefix + phrase + suffix, TextRange(prefix.length + phrase.length), null)
        edit { setComposingText(phrase, 1) }
        assertValue(title, prefix + phrase.repeat(2) + suffix, TextRange(prefix.length + phrase.length * 2),
            TextRange(prefix.length + phrase.length, prefix.length + phrase.length * 2))
        edit { finishComposingText() }
        assertValue(title, prefix + phrase.repeat(2) + suffix, TextRange(prefix.length + phrase.length * 2), null)
        val pasted = " " + phrase.repeat(2)
        edit { commitText(pasted, 1) }
        val expected = prefix + phrase.repeat(2) + pasted + suffix
        assertValue(title, expected, TextRange(expected.length - suffix.length), null)

        compose.runOnIdle { viewModel.back() }
        compose.waitUntil(5000) { viewModel.editor.value == null }
        compose.runOnIdle { viewModel.openToday() }
        compose.waitUntil(5000) { viewModel.editor.value != null }
        compose.runOnIdle {
            assertEquals(expected, currentValue(title).text)
            assertEquals(prefix + suffix, currentValue(!title).text)
        }
    }

    private fun edit(commands: InputConnection.() -> Unit) {
        compose.runOnUiThread {
            val input = requireNotNull(connection)
            input.beginBatchEdit()
            try { input.commands() } finally { input.endBatchEdit() }
        }
        compose.waitForIdle()
    }

    private fun currentValue(title: Boolean): TextFieldValue = viewModel.editor.value!!.let {
        val field = if (title) it.title else it.blocks.single().value
        TextFieldValue(field.text.toString(), field.selection, field.composition)
    }

    private fun assertValue(title: Boolean, text: String, selection: TextRange, composition: TextRange?) {
        compose.runOnIdle {
            val value = currentValue(title)
            assertEquals(text, value.text)
            assertEquals(selection, value.selection)
            assertEquals(composition, value.composition)
        }
        compose.onNodeWithTag(if (title) "diary-title" else "diary-text-ime-body").assertTextEquals(text)
    }

    private fun saveScreen(name: String) {
        val bitmap = requireNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
        val context = ApplicationProvider.getApplicationContext<Context>()
        File(context.getExternalFilesDir(null), "$name-api${android.os.Build.VERSION.SDK_INT}.png")
            .outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
}
