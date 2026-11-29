package com.example.myapplication.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.myapplication.pw25.data.OutageForecastService
import com.example.myapplication.pw25.domain.OutageSlot
import com.example.myapplication.pw25.ui.AutonomyScreen
import com.example.myapplication.pw25.viewmodel.AutonomyViewModel
import com.example.myapplication.ui.theme.MyApplicationTheme
import java.io.IOException
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.delay
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * ПЗ 25 · UI-тести екрана калькулятора: введення, повідомлення про помилки, асинхронний прогноз.
 * Сервіс прогнозу підмінено тестовими даними (mocked data), тому тест не залежить від мережі.
 */
@RunWith(AndroidJUnit4::class)
class AutonomyScreenTest {
    @get:Rule val compose = createComposeRule()

    private class FakeForecast(var fail: Boolean = false) : OutageForecastService {
        var calls = 0
        override suspend fun forecast(date: LocalDate, queue: String): List<OutageSlot> {
            calls++
            delay(400)
            if (fail) throw IOException("немає з'єднання")
            return listOf(OutageSlot(LocalTime.of(8, 0), 240), OutageSlot(LocalTime.of(18, 0), 180))
        }
    }

    private fun show(service: OutageForecastService = FakeForecast()) {
        val viewModel = AutonomyViewModel(service, today = { LocalDate.of(2026, 11, 27) })
        compose.setContent {
            MyApplicationTheme {
                AutonomyScreen(viewModel = viewModel, demo = null)
            }
        }
    }

    private fun waitForTag(tag: String) = compose.waitUntil(5_000) {
        compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
    }

    @Test
    fun defaultValuesShowTotalAndFuelShortage() {
        show()
        compose.onNode(hasText("20 год 30 хв") and hasAnyAncestor(hasTestTag("result_total"))).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("result_shortage").performScrollTo().assertTextEquals("Бракує палива: 173 л")
    }

    @Test
    fun invalidInputShowsFieldErrorAndHidesResult() {
        show()
        compose.onNodeWithTag("input_load").performTextReplacement("-5")
        compose.onNodeWithTag("btn_calculate").performScrollTo().performClick()
        compose.onNodeWithTag("input_load_error", useUnmergedTree = true).assertTextEquals("Від 0,1 до 2000 кВт")
        compose.onNodeWithTag("result_invalid").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun correctingInputRestoresResult() {
        show()
        compose.onNodeWithTag("input_load").performTextReplacement("abc")
        compose.onNodeWithTag("btn_calculate").performScrollTo().performClick()
        compose.onNodeWithTag("input_load_error", useUnmergedTree = true).assertTextEquals("Введіть число")
        compose.onNodeWithTag("input_load").performScrollTo().performTextReplacement("150")
        compose.onNodeWithTag("input_fuel").performScrollTo().performTextReplacement("1200,5")
        compose.onNodeWithTag("btn_calculate").performScrollTo().performClick()
        compose.onNodeWithTag("result_ok").performScrollTo().assertTextEquals("Цільова автономність забезпечена")
        assertEquals(0, compose.onAllNodes(hasTestTag("input_load_error"), useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test
    fun forecastShowsLoadingThenVerdict() {
        val service = FakeForecast()
        show(service)
        compose.onNodeWithTag("btn_forecast").performScrollTo().performClick()
        waitForTag("forecast_ready")
        compose.onNodeWithTag("forecast_ready").assertTextEquals("28.11.2026: 2 відключення, разом 7 год")
        compose.onNodeWithTag("forecast_verdict").performScrollTo().assertTextEquals("Резерву вистачить на всі відключення")
        assertEquals(1, service.calls)
    }

    @Test
    fun forecastErrorIsShownToUser() {
        show(FakeForecast(fail = true))
        compose.onNodeWithTag("btn_forecast").performScrollTo().performClick()
        waitForTag("forecast_error")
        compose.onNodeWithTag("forecast_error").performScrollTo().assertTextEquals("Не вдалося отримати прогноз: немає з'єднання")
    }
}
