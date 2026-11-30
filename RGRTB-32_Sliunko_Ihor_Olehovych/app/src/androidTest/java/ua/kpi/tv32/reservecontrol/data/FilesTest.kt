package ua.kpi.tv32.reservecontrol.data

import android.graphics.Bitmap
import android.graphics.Color
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import ua.kpi.tv32.reservecontrol.core.error.AppException
import ua.kpi.tv32.reservecontrol.data.files.AttachmentFiles
import ua.kpi.tv32.reservecontrol.data.files.ReportStore
import ua.kpi.tv32.reservecontrol.data.prefs.SettingsStore
import ua.kpi.tv32.reservecontrol.data.sample.SampleData
import ua.kpi.tv32.reservecontrol.domain.calc.JournalAnalytics
import ua.kpi.tv32.reservecontrol.domain.calc.PeriodPreset
import ua.kpi.tv32.reservecontrol.domain.model.AlertCategory
import ua.kpi.tv32.reservecontrol.domain.model.Appearance
import ua.kpi.tv32.reservecontrol.domain.model.AttachmentKind
import ua.kpi.tv32.reservecontrol.domain.model.ThemeMode
import ua.kpi.tv32.reservecontrol.domain.model.ThemePalette
import ua.kpi.tv32.reservecontrol.domain.model.Thresholds
import ua.kpi.tv32.reservecontrol.domain.report.ReportData
import ua.kpi.tv32.reservecontrol.domain.report.ReportPhoto
import ua.kpi.tv32.reservecontrol.domain.report.ReportRequest
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

/** Файли, PDF і DataStore на пристрої. */
@RunWith(AndroidJUnit4::class)
class FilesTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private lateinit var dir: File
    private lateinit var files: AttachmentFiles

    @Before
    fun setUp() {
        dir = File(context.cacheDir, "test_${UUID.randomUUID()}").apply { mkdirs() }
        files = AttachmentFiles(dir)
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun png(width: Int, height: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(200, 120, 40)) }
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    @Test
    fun photoIsStoredAndPreviewed() = runBlocking {
        val a = files.import("F-01", "щит ДГУ.png", "image/png") { png(640, 480).inputStream() }
        assertEquals(AttachmentKind.PHOTO, a.kind)
        assertEquals("щит ДГУ", a.title)
        assertTrue(files.file(a).exists())
        val preview = files.preview(a, 160)!!
        assertEquals(160, maxOf(preview.width, preview.height))
        files.delete(a)
        assertFalse(files.file(a).exists())
    }

    @Test
    fun executableRenamedToPdfIsRejected() = runBlocking {
        val error = runCatching { files.import("F-01", "паспорт.pdf", "application/pdf") { "MZ program".byteInputStream() } }.exceptionOrNull()
        assertTrue(error is AppException)
        assertTrue(dir.walkTopDown().none { it.isFile })
    }

    @Test
    fun brokenPdfIsRejected() = runBlocking {
        val error = runCatching { files.import("F-01", "акт.pdf", null) { "%PDF-1.4 broken".byteInputStream() } }.exceptionOrNull()
        assertEquals("PDF пошкоджений або захищений паролем", error!!.message)
    }

    @Test
    fun reportIsGeneratedWithAllSections() = runBlocking {
        val now = System.currentTimeMillis()
        val sites = SampleData.sites(now)
        val events = SampleData.journal(sites, now)
        val photo = files.import("F-01", "фото.png", null) { png(300, 200).inputStream() }
        val request = ReportRequest("Усі об'єкти", "Ігор Слюнько", JournalAnalytics.range(PeriodPreset.MONTH, now, events))
        val data = ReportData.build(request, sites, events, listOf(ReportPhoto("Щит", files.file(photo))), now)
        val store = ReportStore(File(dir, "reports"))
        var progress = 0f
        val report = store.generate(data) { progress = it }
        assertTrue("сторінок: ${report.pages}", report.pages >= 7)
        assertEquals(1f, progress, 0.001f)
        assertEquals(listOf(report), store.reports.value)
        assertNotNull(store.page(report, 0, 400))
        store.delete(report)
        assertTrue(store.reports.value.isEmpty())
    }

    @Test
    fun settingsSurviveRestart() = runBlocking {
        val file = File(dir, "test.preferences_pb")
        fun open(scope: CoroutineScope) = SettingsStore(PreferenceDataStoreFactory.create(scope = scope) { file })
        val first = CoroutineScope(Dispatchers.IO + SupervisorJob())
        open(first).apply {
            setAppearance(Appearance(ThemeMode.DARK, ThemePalette.CONTRAST, 1.15f))
            setThresholds(Thresholds(fuelWarnHours = 12.0))
            setCategoryEnabled(AlertCategory.REMINDER, false)
        }
        first.cancel()
        Thread.sleep(300)
        val second = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val restored = open(second)
        assertEquals(Appearance(ThemeMode.DARK, ThemePalette.CONTRAST, 1.15f), restored.appearance.first())
        assertEquals(12.0, restored.thresholds.first().fuelWarnHours, 1e-9)
        assertFalse(AlertCategory.REMINDER in restored.enabledCategories.first())
        second.cancel()
    }
}
