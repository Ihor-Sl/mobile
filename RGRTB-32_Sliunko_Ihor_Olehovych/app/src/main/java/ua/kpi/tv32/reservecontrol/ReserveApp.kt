package ua.kpi.tv32.reservecontrol

import android.app.Application
import ua.kpi.tv32.reservecontrol.core.di.AppContainer
import ua.kpi.tv32.reservecontrol.data.alert.MaintenanceWorker

class ReserveApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.start()
        MaintenanceWorker.schedule(this)
    }
}
