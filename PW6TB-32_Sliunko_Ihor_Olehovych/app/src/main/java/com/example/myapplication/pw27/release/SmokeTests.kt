package com.example.myapplication.pw27.release

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.example.myapplication.journal.OutageGenerator
import com.example.myapplication.journal.io.CsvCodec
import com.example.myapplication.journal.io.JsonCodec
import com.example.myapplication.pw21.domain.AtsStage
import com.example.myapplication.pw21.domain.BusSimulator
import com.example.myapplication.pw21.domain.PhaseMath
import com.example.myapplication.pw21.domain.SimState
import com.example.myapplication.pw21.domain.ThreePhase
import com.example.myapplication.pw23.data.FileTypeDetector
import com.example.myapplication.pw23.data.ImageOptimizer
import com.example.myapplication.pw23.domain.FileType
import com.example.myapplication.pw24.report.PdfReportWriter
import com.example.myapplication.pw24.report.ReportData
import com.example.myapplication.pw24.report.ReportRequest
import com.example.myapplication.pw24.report.ReportStore
import com.example.myapplication.pw25.domain.AutonomyCalculator
import com.example.myapplication.pw25.domain.AutonomyInput
import com.example.myapplication.pw26.data.AndroidResourceSource
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

data class SmokeCheck(val lesson: String, val title: String)

data class SmokeResult(val check: SmokeCheck, val passed: Boolean, val detail: String, val millis: Long)

/**
 * Самоперевірка ключових функцій усередині встановленого застосунку. Найважливіше — запускати її саме
 * на release-збірці: R8 може видалити або перейменувати класи, потрібні для серіалізації, рефлексії
 * MPAndroidChart чи PdfDocument, і такі помилки не видно в debug.
 */
class SmokeTestRunner(private val context: Context) {

    val checks = listOf(
        SmokeCheck("ПЗ 21", "Векторна математика та модель АВР"),
        SmokeCheck("ПЗ 22", "CSV і JSON: запис і читання журналу"),
        SmokeCheck("ПЗ 22", "Класи MPAndroidChart після R8"),
        SmokeCheck("ПЗ 23", "Стиснення фото і визначення типу файлу"),
        SmokeCheck("ПЗ 24", "Генерація PDF і читання PdfRenderer"),
        SmokeCheck("ПЗ 25", "Калькулятор автономності"),
        SmokeCheck("ПЗ 26", "Датчики ресурсів пристрою"),
        SmokeCheck("ПЗ 26", "DataStore: запис і читання"),
    )

    suspend fun run(onResult: (SmokeResult) -> Unit) {
        checks.forEachIndexed { index, check ->
            val started = System.nanoTime()
            val outcome = withContext(Dispatchers.Default) {
                runCatching { execute(index) }
            }
            val millis = (System.nanoTime() - started) / 1_000_000
            onResult(
                outcome.fold(
                    onSuccess = { SmokeResult(check, true, it, millis) },
                    onFailure = { SmokeResult(check, false, "${it.javaClass.simpleName}: ${it.message}", millis) },
                ),
            )
        }
    }

    private suspend fun execute(index: Int): String = when (index) {
        0 -> phases()
        1 -> journal()
        2 -> chart()
        3 -> images()
        4 -> pdf()
        5 -> autonomy()
        6 -> sensors()
        else -> dataStore()
    }

    private fun phases(): String {
        val balanced = PhaseMath.unbalancePercent(ThreePhase.balanced(230.0))
        check(balanced < 1e-6) { "несиметрія симетричної системи $balanced" }
        var s = SimState(gridAvailable = false)
        val sim = BusSimulator()
        repeat(400) { s = sim.step(s, 0.05) } // 20 с модельного часу
        check(s.stage == AtsStage.GENSET) { "через 20 с АВР у стані ${s.stage}" }
        return "K2U=0 %, через 20 с без мережі — ${s.stage.label}, f=${"%.2f".format(s.frequency)} Гц"
    }

    private fun journal(): String {
        val records = OutageGenerator().generate(LocalDate.of(2026, 11, 27), 30)
        val csv = CsvCodec.decode(CsvCodec.encode(records))
        check(csv.issues.isEmpty() && csv.records == records) { "CSV: ${csv.issues.firstOrNull()?.message ?: "дані відрізняються"}" }
        val json = JsonCodec.decode(JsonCodec.encode(records, "Smoke", "2026-11-27T00:00"))
        check(json.records == records) { "JSON: ${json.issues.firstOrNull()?.message ?: "дані відрізняються"}" }
        return "${records.size} записів, CSV і JSON без втрат"
    }

    /** MPAndroidChart анімує графік через ObjectAnimator — рефлексію, яку R8 зламав би без keep-правила. */
    private fun chart(): String {
        val animator = Class.forName("com.github.mikephil.charting.animation.ChartAnimator")
        animator.getMethod("setPhaseY", Float::class.javaPrimitiveType)
        return "ChartAnimator.setPhaseY доступний для ObjectAnimator"
    }

    private fun images(): String {
        val bitmap = Bitmap.createBitmap(3000, 2000, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawColor(Color.rgb(0x12, 0x35, 0x5B))
        val source = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 100, it) }.toByteArray()
        bitmap.recycle()
        val type = FileTypeDetector.detect(source.copyOf(FileTypeDetector.HEADER_SIZE), "image/jpeg", "test.jpg")
        check(type is FileTypeDetector.Result.Accepted && type.type == FileType.JPEG) { "тип: $type" }
        val optimized = ImageOptimizer.optimize(source, keepPng = false)
        check(maxOf(optimized.width, optimized.height) <= ImageOptimizer.MAX_SIDE) { "розмір ${optimized.width}×${optimized.height}" }
        return "3000×2000 → ${optimized.width}×${optimized.height}, JPEG розпізнано"
    }

    private fun pdf(): String {
        val today = LocalDate.now()
        val records = OutageGenerator().generate(today, 14)
        val request = ReportRequest("Самоперевірка", "—", today.minusDays(13), today)
        val data = ReportData.build(request, records, emptyList(), LocalDateTime.now())
        val file = File(context.cacheDir, "smoke_report.pdf")
        try {
            val result = file.outputStream().buffered().use { PdfReportWriter().write(data, it) }
            val pages = ReportStore.pageCount(file)
            check(pages == result.pages) { "PdfRenderer: $pages, очікувалося ${result.pages}" }
            return "$pages стор., ${file.length() / 1024} КБ"
        } finally {
            file.delete()
        }
    }

    private fun autonomy(): String {
        val r = AutonomyCalculator.calculate(AutonomyInput(180.0, 40.0, 100.0, 80.0, 94.0, 1000.0, 24.0))
        // 40·0,8·0,94/180 = 0,167 год; паливо 180·(0,24+6/180) = 49,2 л/год → 1000/49,2 = 20,33 год
        check(abs(r.batteryHours - 0.16711) < 1e-3 && abs(r.gensetHours - 20.325) < 1e-2) { "АКБ ${r.batteryHours}, ДГУ ${r.gensetHours}" }
        return "АКБ ${AutonomyCalculator.formatHours(r.batteryHours)}, ДГУ ${AutonomyCalculator.formatHours(r.gensetHours)}"
    }

    private fun sensors(): String {
        val source = AndroidResourceSource(context) { emptyMap() }
        val cpu = source.cpu()
        val mem = source.memory()
        val bat = source.battery()
        val st = source.storage()
        check(cpu.cores > 0 && mem.totalBytes > 0 && st.totalBytes > 0 && bat.levelPercent in 0..100) { "некоректні значення" }
        source.network()
        return "${cpu.cores} ядер, ОЗП ${mem.totalBytes / 1024 / 1024} МБ, батарея ${bat.levelPercent} %"
    }

    /** Окремий тимчасовий файл DataStore, щоб не змінити налаштування користувача. */
    private suspend fun dataStore(): String {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val file = File(context.cacheDir, "smoke_${System.nanoTime()}.preferences_pb")
        try {
            val store = PreferenceDataStoreFactory.create(scope = scope) { file }
            val key = stringPreferencesKey("smoke")
            val value = "перевірка ${System.currentTimeMillis()}"
            store.edit { it[key] = value }
            check(store.data.first()[key] == value) { "значення не збереглося" }
            return "записано й прочитано ${file.length()} Б"
        } finally {
            scope.cancel()
            file.delete()
        }
    }
}
