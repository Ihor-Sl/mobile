package ua.kpi.tv32.reservecontrol.data.device

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.Process
import android.os.StatFs
import android.os.SystemClock
import androidx.core.content.ContextCompat
import ua.kpi.tv32.reservecontrol.domain.calc.BatterySample
import ua.kpi.tv32.reservecontrol.domain.calc.CpuSample
import ua.kpi.tv32.reservecontrol.domain.calc.MemorySample
import ua.kpi.tv32.reservecontrol.domain.calc.NetworkSample
import ua.kpi.tv32.reservecontrol.domain.calc.StorageSample
import java.io.File

/** Вимірювання ресурсів телефона; інтерфейс дозволяє підмінити систему в тестах. */
interface ResourceSource {
    fun cpu(): CpuSample
    fun memory(): MemorySample
    fun battery(): BatterySample
    fun network(): NetworkSample
    fun storage(): StorageSample
}

class PhoneResources(context: Context, private val appStorage: () -> Map<String, Long>) : ResourceSource {
    private val app = context.applicationContext
    private val activityManager = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    private val connectivity = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    override fun cpu() = CpuSample(
        Process.getElapsedCpuTime(), SystemClock.elapsedRealtime(), Runtime.getRuntime().availableProcessors(),
        File("/proc/self/task").list()?.size ?: Thread.activeCount(),
    )

    override fun memory(): MemorySample {
        val info = ActivityManager.MemoryInfo().also(activityManager::getMemoryInfo)
        val rt = Runtime.getRuntime()
        return MemorySample(info.totalMem, info.availMem, rt.totalMemory() - rt.freeMemory(), rt.maxMemory())
    }

    override fun battery(): BatterySample {
        val intent = ContextCompat.registerReceiver(
            app,
            null,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) ?: 0
        val scale = (intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100).coerceAtLeast(1)
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        return BatterySample(
            levelPercent = level * 100 / scale,
            charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL,
            temperatureC = (intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10.0,
            voltageV = (intent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0) / 1000.0,
        )
    }

    override fun network(): NetworkSample {
        val caps = connectivity.getNetworkCapabilities(connectivity.activeNetwork)
        val transport = when {
            caps == null -> "Немає з'єднання"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Мобільна мережа"
            else -> "Інше"
        }
        val uid = Process.myUid()
        return NetworkSample(
            SystemClock.elapsedRealtime(), TrafficStats.getUidRxBytes(uid).coerceAtLeast(0), TrafficStats.getUidTxBytes(uid).coerceAtLeast(0), transport,
        )
    }

    override fun storage(): StorageSample {
        val stat = StatFs(app.filesDir.path)
        return StorageSample(stat.totalBytes, stat.availableBytes, appStorage())
    }
}
