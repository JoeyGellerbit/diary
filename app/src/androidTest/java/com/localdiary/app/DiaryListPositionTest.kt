package com.localdiary.app

import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.localdiary.app.data.DiaryBlock
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalTestApi::class)
class DiaryListPositionTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val firstDay = LocalDate.now().minusDays(1)

    @Test fun listReturnsPreservePositionAcrossNeighborsAndSummaryRefresh() {
        seedDiaries()
        repeat(3) { index ->
            val day = firstDay.minusDays(25L + index)
            compose.onNodeWithTag("diary-list").performScrollToNode(hasTestTag("home-diary-$day"))
            val top = cardTop(day)
            compose.onNodeWithTag("home-diary-$day").performClick()
            waitForDiary()
            compose.onNodeWithText("编辑").assertDoesNotExist()
            if (index == 1) systemBack() else compose.onNodeWithText("返回").performClick()
            waitForHome()
            assertCardTop(day, top)
            if (index == 2) {
                val app = compose.activity.application as DiaryApplication
                runBlocking {
                    val opened = app.repository.open(day)
                    app.repository.save(opened.session, opened.blocks, opened.revision + 1, "位置检查已刷新")
                    app.repository.close(opened.session)
                }
                compose.waitUntil { compose.onAllNodesWithText("位置检查已刷新").fetchSemanticsNodes().isNotEmpty() }
                assertCardTop(day, top)
            }
        }
        saveScreen("list-return")
    }

    @Test fun calendarReturnLocatesSelectedDiaryAndThenPreservesManualScroll() {
        seedDiaries()
        val day = firstDay.minusDays(45)
        compose.onNodeWithTag("home-diary-$day").assertDoesNotExist()
        compose.onNodeWithText("按日期查找").performClick()
        compose.onAllNodes(hasSetTextAction()).onFirst().performTextReplacement(day.year.toString())
        compose.onAllNodes(hasSetTextAction()).onLast().performTextReplacement(day.monthValue.toString())
        compose.onNodeWithContentDescription("$day，已有日记").performScrollTo().performClick()
        waitForDiary()
        compose.activityRule.scenario.recreate()
        waitForDiary()
        systemBack()
        waitForHome()
        compose.onNodeWithTag("home-diary-$day").assertIsDisplayed()
        saveScreen("calendar-return")

        val neighbor = day.minusDays(2)
        compose.onNodeWithTag("diary-list").performScrollToNode(hasTestTag("home-diary-$neighbor"))
        val top = cardTop(neighbor)
        compose.onNodeWithTag("home-diary-$neighbor").performClick()
        waitForDiary()
        compose.onNodeWithText("返回").performClick()
        waitForHome()
        assertCardTop(neighbor, top)
        compose.onNodeWithText("说明").performClick()
        compose.onNodeWithText("知道了").performClick()
        assertCardTop(neighbor, top)
    }

    private fun seedDiaries() {
        val app = compose.activity.application as DiaryApplication
        assertTrue("Only use the isolated debug app", app.packageName.endsWith(".debug"))
        compose.waitForIdle()
        if (compose.onAllNodesWithText("知道了").fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithText("知道了").performClick()
        }
        runBlocking {
            repeat(60) { index ->
                val opened = app.repository.open(firstDay.minusDays(index.toLong()))
                app.repository.save(opened.session, listOf(DiaryBlock(text = "浏览位置验收正文 $index")),
                    opened.revision + 1, "浏览位置验收 $index")
                app.repository.close(opened.session)
            }
        }
        waitForHome()
    }

    private fun cardTop(day: LocalDate): Float =
        compose.onNodeWithTag("home-diary-$day").assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top

    private fun assertCardTop(day: LocalDate, expected: Float) {
        assertEquals("返回后卡片位置改变：$day", expected, cardTop(day), 1f)
    }

    private fun waitForHome() {
        compose.waitUntil(10000) { compose.onAllNodesWithTag("diary-list").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
    }

    private fun waitForDiary() {
        compose.waitUntil(10000) { compose.onAllNodesWithTag("diary-content").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
    }

    private fun systemBack() {
        ParcelFileDescriptor.AutoCloseInputStream(InstrumentationRegistry.getInstrumentation()
            .uiAutomation.executeShellCommand("input keyevent 4")).use { it.readBytes() }
    }

    private fun saveScreen(name: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val bitmap = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
        File(instrumentation.targetContext.getExternalFilesDir(null), "$name.png").outputStream().use {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
        bitmap.recycle()
    }
}
