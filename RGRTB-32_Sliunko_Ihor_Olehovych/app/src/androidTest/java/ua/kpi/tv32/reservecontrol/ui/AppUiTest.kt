package ua.kpi.tv32.reservecontrol.ui

import android.Manifest
import android.os.Build
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import ua.kpi.tv32.reservecontrol.MainActivity
import ua.kpi.tv32.reservecontrol.ReserveApp
import ua.kpi.tv32.reservecontrol.core.di.AppContainer
import ua.kpi.tv32.reservecontrol.domain.model.FaultScenario

/** Сценарії користувача на справжньому застосунку з базою та імітаційним сервером. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class AppUiTest {
    private val container: AppContainer
        get() = (InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as ReserveApp).container

    private val compose = createAndroidComposeRule<MainActivity>()

    /**
     * До запуску Activity сесія завершується, тому кожен тест починає з екрана входу.
     * Дозвіл на сповіщення (Android 13+) надається заздалегідь: системний запит перекрив би застосунок.
     */
    private val cleanSession = object : ExternalResource() {
        override fun before() = runBlocking {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                instrumentation.uiAutomation.grantRuntimePermission(
                    instrumentation.targetContext.packageName,
                    Manifest.permission.POST_NOTIFICATIONS,
                )
            }
            container.settings.setFault(FaultScenario.NORMAL)
            container.auth.logout()
        }
    }

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(cleanSession).around(compose)

    @Before
    fun waitForLogin() = waitTag("auth_submit")

    private fun waitTag(tag: String) = compose.waitUntilAtLeastOneExists(hasTestTag(tag), TIMEOUT)
    private fun waitText(text: String) = compose.waitUntilAtLeastOneExists(hasText(text, substring = true), TIMEOUT)
    private fun tag(tag: String) = compose.onNodeWithTag(tag)

    /** Клавіатура перекриває кнопку збереження, тому перед натисканням її потрібно сховати. */
    private fun save() {
        Espresso.closeSoftKeyboard()
        compose.waitForIdle()
        tag("save").performScrollTo().performClick()
    }

    private fun login(user: String = "operator") {
        tag("demo_$user").performScrollTo().performClick()
        tag("auth_submit").performScrollTo().performClick()
        waitText("Готовність резерву")
    }

    @Test
    fun emptyLoginShowsFieldErrors() {
        tag("auth_submit").performScrollTo().performClick()
        compose.onNodeWithText("Введіть логін").assertIsDisplayed()
        compose.onNodeWithText("Введіть пароль").assertIsDisplayed()
    }

    @Test
    fun wrongPasswordShowsServerMessage() {
        tag("login_username").performTextInput("nobody")
        tag("login_password").performTextInput("wrong-password1")
        tag("auth_submit").performScrollTo().performClick()
        waitText("Невірний логін або пароль")
    }

    @Test
    fun tabsOpenAllSections() {
        login()
        tag("tab_SITES").performClick()
        waitTag("site_list")
        tag("tab_PLANNING").performClick()
        waitText("Забезпечено")
        tag("tab_JOURNAL").performClick()
        waitTag("journal_list")
        tag("tab_ALERTS").performClick()
        waitTag("open_thresholds")
        tag("tab_HOME").performClick()
        waitText("Готовність резерву")
    }

    @Test
    fun searchFindsSiteAndOpensDetails() {
        login()
        tag("tab_SITES").performClick()
        waitTag("site_list")
        tag("search").performTextInput("Енергохаб")
        compose.waitUntilDoesNotExist(hasTestTag("site_F-01"), TIMEOUT)
        tag("site_F-03").performClick()
        waitTag("open_monitor")
        compose.onNodeWithText("Черга 2.1").assertIsDisplayed()
    }

    @Test
    fun viewerCannotEdit() {
        login("viewer")
        tag("tab_SITES").performClick()
        waitTag("site_list")
        tag("add_site").assertDoesNotExist()
        tag("tab_JOURNAL").performClick()
        waitTag("journal_list")
        tag("add_event").assertDoesNotExist()
    }

    @Test
    fun siteFormValidatesLoads() {
        login()
        tag("tab_SITES").performClick()
        waitTag("add_site")
        tag("add_site").performClick()
        waitTag("site_name")
        tag("site_name").performTextInput("Тестовий об'єкт")
        tag("site_total").performScrollTo().performTextInput("50")
        tag("site_critical").performScrollTo().performTextInput("80")
        save()
        compose.onNodeWithText("Не більше повного навантаження").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun autonomyReactsToInput() {
        login()
        tag("tab_PLANNING").performClick()
        waitTag("open_autonomy")
        tag("open_autonomy").performScrollTo().performClick()
        waitTag("field_FUEL")
        tag("field_FUEL").performScrollTo().performTextReplacement("0")
        tag("field_BATTERY").performScrollTo().performTextReplacement("0")
        waitText("0 год 00 хв")
        tag("field_LOAD").performScrollTo().performTextReplacement("abc")
        waitText("Некоректне число")
    }

    @Test
    fun eventIsAddedToJournal() {
        login()
        val before = runBlocking { container.journal.events.first().size }
        tag("tab_JOURNAL").performClick()
        waitTag("add_event")
        tag("add_event").performClick()
        waitTag("event_duration")
        tag("event_duration").performTextReplacement("37")
        save()
        waitTag("journal_list")
        compose.waitUntil(TIMEOUT) { runBlocking { container.journal.events.first().size } == before + 1 }
        val added = runBlocking { container.journal.events.first().first { it.durationMin == 37 } }
        runBlocking { container.journal.delete(added.id) }
    }

    @Test
    fun serverFailureShowsCachedSchedule() {
        login()
        tag("tab_PLANNING").performClick()
        waitText("Забезпечено")
        runBlocking { container.settings.setFault(FaultScenario.OFFLINE) }
        compose.waitUntil(TIMEOUT) { runBlocking { container.settings.fault.first() } == FaultScenario.OFFLINE }
        compose.waitForIdle()
        tag("refresh").performClick()
        waitTag("cache_banner")
    }

    @Test
    fun atsTestRunsThroughSteps() {
        login()
        tag("tab_SITES").performClick()
        waitTag("site_list")
        tag("search").performTextInput("водопідготовки")
        waitTag("site_F-07")
        compose.waitUntilDoesNotExist(hasTestTag("site_F-01"), TIMEOUT)
        tag("site_F-07").performClick()
        waitTag("open_monitor")
        tag("open_monitor").performScrollTo().performClick()
        waitTag("start_test")
        tag("start_test").performScrollTo().assertIsEnabled().performClick()
        waitText("Триває…")
        tag("start_test").assertIsNotEnabled()
        compose.waitUntilAtLeastOneExists(hasTestTag("test_result"), 60_000)
    }

    @Test
    fun logoutReturnsToLogin() {
        login("admin")
        tag("open_profile").performClick()
        waitTag("logout")
        tag("open_admin").assertExists()
        tag("logout").performScrollTo().performClick()
        compose.waitUntil(TIMEOUT) { compose.onAllNodes(hasText("Вийти")).fetchSemanticsNodes().size >= 2 }
        compose.onAllNodes(hasText("Вийти"))[compose.onAllNodes(hasText("Вийти")).fetchSemanticsNodes().lastIndex].performClick()
        waitTag("auth_submit")
        compose.onNode(hasTestTag("login_username") and hasSetTextAction()).performTextClearance()
    }

    private companion object {
        const val TIMEOUT = 15_000L
    }
}
