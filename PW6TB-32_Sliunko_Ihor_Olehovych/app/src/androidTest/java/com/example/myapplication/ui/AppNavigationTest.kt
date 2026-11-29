package com.example.myapplication.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.myapplication.MainActivity
import com.example.myapplication.host.PracticeWork
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** ПЗ 25 · UI-тести всього застосунку: навігація між заняттями та сценарій АВР на ПЗ 21. */
@RunWith(AndroidJUnit4::class)
class AppNavigationTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun everyTabOpensItsScreen() {
        PracticeWork.entries.forEach { work ->
            compose.onNodeWithTag("tab_${work.name}").performScrollTo().performClick()
            compose.onNodeWithTag("tab_${work.name}").assertIsSelected()
            compose.onNodeWithText(work.title).assertIsDisplayed()
        }
    }

    @Test
    fun gridOutageSwitchesBusToGenset() {
        compose.onNodeWithTag("tab_PW21").performClick()
        compose.onNodeWithTag("btn_disconnect").performScrollTo().performClick()
        // Модель працює в реальному часі: ДБЖ → пуск ДГУ (2 с) → розгін ≈ 5,8 с → перемикання
        compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag("stage_label") and hasText("Пуск ДГУ")).fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(15_000) { compose.onAllNodes(hasTestTag("stage_label") and hasText("Живлення від ДГУ")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("btn_restore").performScrollTo().performClick()
        compose.waitUntil(15_000) { compose.onAllNodes(hasTestTag("stage_label") and hasText("Живлення від мережі")).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun releaseScreenSmokeTestPasses() {
        compose.onNodeWithTag("tab_PW27").performScrollTo().performClick()
        compose.onNodeWithTag("btn_smoke").performScrollTo().performClick()
        compose.waitUntil(30_000) { compose.onAllNodes(hasTestTag("smoke_summary")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasTestTag("smoke_summary") and hasText("Пройдено 8 з 8", substring = true)).performScrollTo().assertIsDisplayed()
    }
}
