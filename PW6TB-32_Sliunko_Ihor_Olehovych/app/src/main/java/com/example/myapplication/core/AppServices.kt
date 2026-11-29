package com.example.myapplication.core

import android.content.Context
import androidx.datastore.preferences.preferencesDataStore
import com.example.myapplication.journal.JournalRepository
import com.example.myapplication.pw23.data.AttachmentStore
import com.example.myapplication.pw24.report.ReportStore
import com.example.myapplication.pw25.data.DemoForecastService
import com.example.myapplication.pw26.data.SettingsStore
import java.io.File

/** DataStore має бути єдиним на процес, тому створюється делегатом на рівні файлу. */
private val Context.settingsDataStore by preferencesDataStore(name = "settings")

/**
 * Простий локатор сервісів: спільні сховища створюються один раз на процес і використовуються
 * кількома заняттями (журнал — ПЗ 22, 24, 26; налаштування — ПЗ 26 і тема всього застосунку).
 */
object AppServices {
    @Volatile private var journal: JournalRepository? = null
    @Volatile private var settings: SettingsStore? = null
    @Volatile private var attachments: AttachmentStore? = null
    @Volatile private var reports: ReportStore? = null

    /** ПЗ 25: імітація сервера прогнозів, спільна для екрана й перемикача «немає зв'язку». */
    val forecastService = DemoForecastService()

    fun journal(context: Context): JournalRepository = journal ?: synchronized(this) {
        journal ?: JournalRepository(File(context.applicationContext.filesDir, "journal")).also { journal = it }
    }

    fun attachments(context: Context): AttachmentStore = attachments ?: synchronized(this) {
        attachments ?: context.applicationContext.let { app ->
            AttachmentStore(File(app.filesDir, "attachments"), app.cacheDir)
        }.also { attachments = it }
    }

    fun reports(context: Context): ReportStore = reports ?: synchronized(this) {
        reports ?: ReportStore(File(context.applicationContext.filesDir, "reports")).also { reports = it }
    }

    fun settings(context: Context): SettingsStore = settings ?: synchronized(this) {
        settings ?: SettingsStore(context.applicationContext.settingsDataStore).also { settings = it }
    }
}
