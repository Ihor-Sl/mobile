package com.example.myapplication.pw26.data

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
import com.example.myapplication.pw26.domain.BatterySample
import com.example.myapplication.pw26.domain.CpuSample
import com.example.myapplication.pw26.domain.MemorySample
import com.example.myapplication.pw26.domain.NetworkSample
import com.example.myapplication.pw26.domain.StorageSample
import java.io.File

/** Джерело вимірювань ресурсів; інтерфейс дозволяє підмінити систему тестовими даними. */
interface ResourceSource {
    fun cpu(): CpuSample
    fun memory(): MemorySample
    fun battery(): BatterySample
    fun network(): NetworkSample
    fun storage(): StorageSample
}

/**
 * Вимірювання ресурсів пристрою стандартними API Android:
 * CPU — Process.getElapsedCpuTime (час процесора власного процесу), пам'ять — ActivityManager.MemoryInfo
 * і Runtime (купа застосунку), батарея — sticky-broadcast ACTION_BATTERY_CHANGED і BatteryManager,
 * мережа — TrafficStats і ConnectivityManager, сховище — StatFs і розміри даних занять.
 */
class AndroidResourceSource(
    context: Context,
    private val appStorage: () -> Map<String, Long>,
) : ResourceSource {
    private val app = context.applicationContext
    private val activityManager = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    private val batteryManager = app.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
    private val connectivity = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    override fun cpu() = CpuSample(
        processCpuMs = Process.getElapsedCpuTime(),
        elapsedMs = SystemClock.elapsedRealtime(),
        cores = Runtime.getRuntime().availableProcessors(),
        threads = File("/proc/self/task").list()?.size ?: Thread.activeCount(),
    )

    override fun memory(): MemorySample {
        val info = ActivityManager.MemoryInfo().also(activityManager::getMemoryInfo)
        val rt = Runtime.getRuntime()
        return MemorySample(info.totalMem, info.availMem, info.threshold, info.lowMemory, rt.totalMemory() - rt.freeMemory(), rt.maxMemory())
    }

    override fun battery(): BatterySample {
        val intent = ContextCompat.registerReceiver(app, null, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val plugged = when (intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)) {
            BatteryManager.BATTERY_PLUGGED_AC -> "мережа"
            BatteryManager.BATTERY_PLUGGED_USB -> "USB"
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> "бездротова"
            else -> "не підключено"
        }
        val health = when (intent?.getIntExtra(BatteryManager.EXTRA_HEALTH, 0)) {
            BatteryManager.BATTERY_HEALTH_GOOD -> "добрий"
            BatteryManager.BATTERY_HEALTH_OVERHEAT -> "перегрів"
            BatteryManager.BATTERY_HEALTH_COLD -> "переохолодження"
            BatteryManager.BATTERY_HEALTH_DEAD -> "зношена"
            else -> "невідомо"
        }
        val current = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
            .takeIf { it != Int.MIN_VALUE && it != 0 }?.let { it / 1000.0 }
        return BatterySample(
            levelPercent = if (level >= 0 && scale > 0) level * 100 / scale else 0,
            charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL,
            plugged = plugged,
            temperatureC = (intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10.0,
            voltageV = (intent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0) / 1000.0,
            currentMa = current,
            health = health,
        )
    }

    override fun network(): NetworkSample {
        val caps = connectivity.getNetworkCapabilities(connectivity.activeNetwork)
        val transport = when {
            caps == null -> "немає з'єднання"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "мобільна мережа"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            else -> "інше"
        }
        val uid = Process.myUid()
        return NetworkSample(
            timeMs = SystemClock.elapsedRealtime(),
            totalRx = TrafficStats.getTotalRxBytes().coerceAtLeast(0),
            totalTx = TrafficStats.getTotalTxBytes().coerceAtLeast(0),
            appRx = TrafficStats.getUidRxBytes(uid).coerceAtLeast(0),
            appTx = TrafficStats.getUidTxBytes(uid).coerceAtLeast(0),
            transport = transport,
            metered = caps != null && !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED),
        )
    }

    override fun storage(): StorageSample {
        val stat = StatFs(app.filesDir.path)
        return StorageSample(stat.totalBytes, stat.availableBytes, appStorage())
    }
}
