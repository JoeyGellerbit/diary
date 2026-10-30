package com.localdiary.app

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.localdiary.app.ui.CalendarDialog
import java.io.File
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CalendarDialogTest {
    @get:Rule val compose = createComposeRule()

    @Test fun lightCalendarOnlySelectsRecordedDatesAndUpdatesAfterDeletion() = checkCalendar(false)
    @Test fun darkCalendarOnlySelectsRecordedDatesAndUpdatesAfterDeletion() = checkCalendar(true)

    private fun checkCalendar(dark: Boolean) {
        val today = LocalDate.of(2026, 10, 30)
        val existing = today.minusDays(2)
        var recorded by mutableStateOf(setOf(existing))
        var selected: LocalDate? = null
        val colors = if (dark) darkColorScheme() else lightColorScheme()
        compose.setContent {
            MaterialTheme(colorScheme = colors) {
                CalendarDialog(recorded, today, {}, { selected = it })
            }
        }
        val available = compose.onNodeWithContentDescription("$existing，已有日记")
        val empty = compose.onNodeWithContentDescription("$today，未记录")
        available.performScrollTo().assertIsEnabled()
        empty.performScrollTo().assertIsNotEnabled().performTouchInput { click() }
        compose.onNodeWithText("今天").performScrollTo().assertIsNotEnabled()
        compose.runOnIdle { assertNull(selected) }
        assertEquals(colors.onSurface, dateColor(existing.dayOfMonth.toString()))
        assertEquals(colors.onSurface.copy(alpha = .38f), dateColor(today.dayOfMonth.toString()))
        available.performScrollTo().performClick()
        compose.runOnIdle { assertEquals(existing, selected) }
        saveScreen(if (dark) "calendar-dark" else "calendar-light")

        compose.runOnIdle { recorded = setOf(today) }
        compose.onNodeWithContentDescription("$existing，未记录").assertIsNotEnabled()
        compose.onNodeWithText("今天").performScrollTo().assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(today, selected); recorded = emptySet() }
        compose.onNodeWithContentDescription("$today，未记录").assertIsNotEnabled()
        compose.onNodeWithText("今天").assertIsNotEnabled()

        compose.onAllNodes(hasSetTextAction()).onFirst().performTextReplacement("2024")
        compose.onAllNodes(hasSetTextAction()).onLast().performTextReplacement("6")
        compose.onNodeWithContentDescription("2024-06-16，未记录").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("上月").performScrollTo().performClick()
        compose.onNodeWithContentDescription("2024-05-16，未记录").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("下月").performScrollTo().performClick()
        compose.onNodeWithContentDescription("2024-06-16，未记录").performScrollTo().assertIsNotEnabled()
    }

    private fun dateColor(text: String): Color {
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(text, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        return layouts.single().layoutInput.style.color
    }

    private fun saveScreen(name: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val bitmap = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
        File(instrumentation.targetContext.getExternalFilesDir(null), "$name-api${android.os.Build.VERSION.SDK_INT}.png")
            .outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
}
