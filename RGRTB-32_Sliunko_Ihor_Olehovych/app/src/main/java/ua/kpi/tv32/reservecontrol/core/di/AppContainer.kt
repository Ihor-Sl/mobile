package ua.kpi.tv32.reservecontrol.core.di

import android.content.Context
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import ua.kpi.tv32.reservecontrol.data.alert.AlertCenterImpl
import ua.kpi.tv32.reservecontrol.data.alert.AlertNotifier
import ua.kpi.tv32.reservecontrol.data.alert.WorkSnoozeScheduler
import ua.kpi.tv32.reservecontrol.data.device.FusedLocationSource
import ua.kpi.tv32.reservecontrol.data.device.LocationSource
import ua.kpi.tv32.reservecontrol.data.device.PhoneResources
import ua.kpi.tv32.reservecontrol.data.device.PhoneSensors
import ua.kpi.tv32.reservecontrol.data.device.ResourceSource
import ua.kpi.tv32.reservecontrol.data.device.SensorSource
import ua.kpi.tv32.reservecontrol.data.files.AttachmentFiles
import ua.kpi.tv32.reservecontrol.data.files.ReportGenerator
import ua.kpi.tv32.reservecontrol.data.files.ReportStore
import ua.kpi.tv32.reservecontrol.data.local.ReserveDatabase
import ua.kpi.tv32.reservecontrol.data.prefs.DataStoreTokenStorage
import ua.kpi.tv32.reservecontrol.data.prefs.SettingsStore
import ua.kpi.tv32.reservecontrol.data.remote.AndroidNetworkMonitor
import ua.kpi.tv32.reservecontrol.data.remote.AuthInterceptor
import ua.kpi.tv32.reservecontrol.data.remote.ConnectivityInterceptor
import ua.kpi.tv32.reservecontrol.data.remote.DispatchApi
import ua.kpi.tv32.reservecontrol.data.remote.Http
import ua.kpi.tv32.reservecontrol.data.remote.WeatherApi
import ua.kpi.tv32.reservecontrol.data.remote.server.FileSiteStore
import ua.kpi.tv32.reservecontrol.data.remote.server.MockDispatchServer
import ua.kpi.tv32.reservecontrol.data.remote.server.RoomAccountStore
import ua.kpi.tv32.reservecontrol.data.repository.AlertRepositoryImpl
import ua.kpi.tv32.reservecontrol.data.repository.AttachmentRepositoryImpl
import ua.kpi.tv32.reservecontrol.data.repository.AuthRepositoryImpl
import ua.kpi.tv32.reservecontrol.data.repository.JournalRepositoryImpl
import ua.kpi.tv32.reservecontrol.data.repository.PlanningRepositoryImpl
import ua.kpi.tv32.reservecontrol.data.repository.SiteRepositoryImpl
import ua.kpi.tv32.reservecontrol.data.sample.DatabaseSeeder
import ua.kpi.tv32.reservecontrol.data.telemetry.AlertMonitor
import ua.kpi.tv32.reservecontrol.data.telemetry.OutageRecorder
import ua.kpi.tv32.reservecontrol.data.telemetry.TelemetryEngine
import ua.kpi.tv32.reservecontrol.domain.calc.AtsSimulator
import ua.kpi.tv32.reservecontrol.domain.repository.AlertCenter
import ua.kpi.tv32.reservecontrol.domain.repository.AlertRepository
import ua.kpi.tv32.reservecontrol.domain.repository.AttachmentRepository
import ua.kpi.tv32.reservecontrol.domain.repository.AuthRepository
import ua.kpi.tv32.reservecontrol.domain.repository.JournalRepository
import ua.kpi.tv32.reservecontrol.domain.repository.PlanningRepository
import ua.kpi.tv32.reservecontrol.domain.repository.SettingsRepository
import ua.kpi.tv32.reservecontrol.domain.repository.SiteRepository
import ua.kpi.tv32.reservecontrol.domain.repository.TelemetryRepository
import ua.kpi.tv32.reservecontrol.domain.usecase.AtsTestRunner
import java.io.File
import kotlin.random.Random

private val Context.settingsStore by preferencesDataStore(name = "settings")
private val Context.sessionStore by preferencesDataStore(name = "session")

/**
 * Контейнер залежностей: створює об'єкти один раз на процес і передає їх через конструктори.
 * Шари залежать від інтерфейсів domain.repository, тому в тестах реалізації легко замінити.
 */
class AppContainer(context: Context) {
    private val app = context.applicationContext
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Застосунок на екрані: у фоні моніторинг телеметрії зупиняється. */
    val appActive = MutableStateFlow(false)

    /** Тривога, яку потрібно показати після натискання сповіщення. */
    val focusedAlert = MutableStateFlow<Long?>(null)

    private val db = ReserveDatabase.create(app)
    private val server = MockDispatchServer(RoomAccountStore(db.serverDao()), FileSiteStore(File(app.filesDir, "server_sites.json")))
    private val dispatchApi: DispatchApi = Http.retrofit(
        Http.DISPATCH_URL,
        AuthInterceptor { auth.session.value?.token },
        server,
    ).create(DispatchApi::class.java)
    private val network = AndroidNetworkMonitor(app)
    private val weatherApi: WeatherApi = Http.retrofit(
        Http.WEATHER_URL,
        ConnectivityInterceptor(network::isOnline),
    ).create(WeatherApi::class.java)

    val settings: SettingsRepository = SettingsStore(app.settingsStore)
    val auth: AuthRepository = AuthRepositoryImpl(dispatchApi, DataStoreTokenStorage(app.sessionStore))
    val sites: SiteRepository = SiteRepositoryImpl(db.siteDao(), dispatchApi)
    val journal: JournalRepository = JournalRepositoryImpl(db.journalDao(), dispatchApi)
    val alerts: AlertRepository = AlertRepositoryImpl(db.alertDao())
    val attachments: AttachmentRepository = AttachmentRepositoryImpl(db.attachmentDao())
    val planning: PlanningRepository = PlanningRepositoryImpl(dispatchApi, weatherApi, db.planningDao())
    val telemetry: TelemetryRepository = TelemetryEngine(
        scope, sites.sites, db.telemetryDao(),
        AtsSimulator { _, attempt -> Random.nextDouble() < if (attempt == 1) 0.85 else 0.9 },
    )
    val atsTests = AtsTestRunner(telemetry, auth)
    val notifier = AlertNotifier(app)
    val alertCenter: AlertCenter = AlertCenterImpl(alerts, settings, notifier, WorkSnoozeScheduler(app))
    val attachmentFiles = AttachmentFiles(File(app.filesDir, "attachments"))
    val reports: ReportGenerator = ReportStore(File(app.filesDir, "reports"))
    val resources: ResourceSource = PhoneResources(app) {
        mapOf(
            "База даних" to (app.getDatabasePath(ReserveDatabase.NAME).takeIf { it.exists() }?.length() ?: 0L),
            "Вкладення" to attachmentFiles.storageBytes(),
            "Звіти" to (reports as ReportStore).storageBytes(),
        )
    }
    val sensors: SensorSource = PhoneSensors(app)
    val location: LocationSource = FusedLocationSource(app)

    private val recorder = OutageRecorder(telemetry, sites, journal)
    private val monitor = AlertMonitor(telemetry, settings, alertCenter, appActive)

    /** Запускається один раз під час старту процесу. */
    fun start() {
        notifier.ensureChannels()
        scope.launch {
            DatabaseSeeder(db).seedIfEmpty()
            recorder.start(scope)
            monitor.start(scope)
        }
        scope.launch { settings.fault.collect { server.fault = it } }
    }
}
