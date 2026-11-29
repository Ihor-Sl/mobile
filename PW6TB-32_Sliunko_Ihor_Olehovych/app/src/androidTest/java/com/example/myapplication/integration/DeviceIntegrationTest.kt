package com.example.myapplication.integration

import android.graphics.Bitmap
import android.graphics.Color
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.myapplication.journal.OutageGenerator
import com.example.myapplication.pw24.report.PdfReportWriter
import com.example.myapplication.pw24.report.ReportData
import com.example.myapplication.pw24.report.ReportPhoto
import com.example.myapplication.pw24.report.ReportRequest
import com.example.myapplication.pw24.report.ReportSection
import com.example.myapplication.pw24.report.ReportStore
import com.example.myapplication.pw26.data.MonitorSettings
import com.example.myapplication.pw26.data.SettingsStore
import com.example.myapplication.pw27.release.SmokeTestRunner
import com.example.myapplication.ui.theme.AppearanceSettings
import com.example.myapplication.ui.theme.ThemeMode
import com.example.myapplication.ui.theme.ThemePalette
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/** ПЗ 25 · інструментальні інтеграційні тести: реальні PdfDocument/PdfRenderer, DataStore і самоперевірка. */
@RunWith(AndroidJUnit4::class)
class DeviceIntegrationTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = File(context.cacheDir, "it_${System.nanoTime()}").apply { mkdirs() }
    private val today = LocalDate.of(2026, 11, 27)

    @After
    fun cleanUp() {
        dir.deleteRecursively()
    }

    private fun photo(name: String, color: Int): ReportPhoto {
        val file = File(dir, "$name.jpg")
        val bitmap = Bitmap.createBitmap(1600, 1200, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        return ReportPhoto(name, file)
    }

    private fun report(sections: Set<ReportSection> = ReportSection.entries.toSet(), days: Long = 30) = ReportData.build(
        ReportRequest("Міська лікарня", "Слюнько І. О.", today.minusDays(days - 1), today, sections),
        OutageGenerator().generate(today),
        listOf(photo("ДГУ", Color.YELLOW), photo("АВР", Color.GRAY), photo("ДБЖ", Color.GREEN)),
        LocalDateTime.of(2026, 11, 27, 12, 0),
    )

    @Test
    fun pdfHasAsManyPagesAsPlannedAndTocPointsForward() {
        val data = report()
        val file = File(dir, "report.pdf")
        val progress = mutableListOf<Float>()
        val result = file.outputStream().buffered().use { PdfReportWriter().write(data, it, onProgress = { p -> progress += p }) }
        assertEquals(result.pages, ReportStore.pageCount(file))
        assertTrue("сторінок ${result.pages}", result.pages >= 5)
        val starts = ReportSection.entries.map { result.sectionPages.getValue(it) }
        assertEquals(2, starts.first()) // перша сторінка — титульна зі змістом
        assertTrue(starts.zipWithNext().all { (a, b) -> b > a })
        assertEquals(1f, progress.last(), 1e-6f)
        val page = ReportStore.render(file, 0, 600)
        assertEquals(600, page.width)
        assertEquals(849, page.height) // пропорції A4: 600 · 842 / 595
    }

    @Test
    fun longPeriodTableIsSplitAcrossSeveralPages() {
        val short = File(dir, "short.pdf").outputStream().use { PdfReportWriter().write(report(setOf(ReportSection.TABLE), 7), it) }
        val long = File(dir, "long.pdf").outputStream().use { PdfReportWriter().write(report(setOf(ReportSection.TABLE), 120), it) }
        assertEquals(2, short.pages)
        assertTrue("сторінок ${long.pages}", long.pages > 3)
    }

    @Test
    fun cancellationStopsGeneration() {
        var checks = 0
        try {
            File(dir, "cancel.pdf").outputStream().use {
                PdfReportWriter().write(report(), it, checkCancelled = { if (++checks > 20) throw CancellationException("скасовано") })
            }
            fail("генерація мала перерватися")
        } catch (e: CancellationException) {
            assertEquals("скасовано", e.message)
        }
    }

    @Test
    fun settingsArePersistedInFileAcrossInstances() = runBlocking {
        val file = File(dir, "settings.preferences_pb")
        val scope1 = CoroutineScope(Dispatchers.IO + Job())
        val first = SettingsStore(PreferenceDataStoreFactory.create(scope = scope1) { file })
        first.setAppearance(AppearanceSettings(ThemeMode.DARK, ThemePalette.CONTRAST, 1.15f))
        first.setMonitor(MonitorSettings(periodMs = 2_000, adaptiveSaver = false))
        scope1.coroutineContext[Job]!!.cancelAndJoin()

        val scope2 = CoroutineScope(Dispatchers.IO + Job())
        val second = SettingsStore(PreferenceDataStoreFactory.create(scope = scope2) { file })
        assertEquals(AppearanceSettings(ThemeMode.DARK, ThemePalette.CONTRAST, 1.15f), second.appearance.first())
        assertEquals(MonitorSettings(periodMs = 2_000, adaptiveSaver = false), second.monitor.first())
        scope2.coroutineContext[Job]!!.cancelAndJoin()
    }

    @Test
    fun releaseSmokeChecksPassOnDevice() = runBlocking {
        val results = mutableListOf<com.example.myapplication.pw27.release.SmokeResult>()
        SmokeTestRunner(context).run { results += it }
        assertEquals(8, results.size)
        val failed = results.filterNot { it.passed }
        assertTrue(failed.joinToString { "${it.check.title}: ${it.detail}" }, failed.isEmpty())
    }
}
