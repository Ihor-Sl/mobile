package ua.kpi.tv32.reservecontrol.data.device

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.BatteryManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import ua.kpi.tv32.reservecontrol.domain.sensor.SensorChannel
import ua.kpi.tv32.reservecontrol.domain.sensor.SensorRules
import ua.kpi.tv32.reservecontrol.domain.sensor.SensorSample

/** Джерело вимірювань; інтерфейс дозволяє підмінити сенсори телефона в тестах. */
interface SensorSource {
    fun isAvailable(channel: SensorChannel): Boolean
    fun samples(channel: SensorChannel): Flow<SensorSample>
}

/** Слухач сенсора реєструється лише під час збирання потоку, awaitClose знімає реєстрацію. */
class PhoneSensors(context: Context) : SensorSource {
    private val app = context.applicationContext
    private val manager = app.getSystemService(Context.SENSOR_SERVICE) as SensorManager

    private fun typeOf(channel: SensorChannel): Int? = when (channel) {
        SensorChannel.VIBRATION -> Sensor.TYPE_ACCELEROMETER
        SensorChannel.ROTATION -> Sensor.TYPE_GYROSCOPE
        SensorChannel.MAGNETIC -> Sensor.TYPE_MAGNETIC_FIELD
        SensorChannel.LIGHT -> Sensor.TYPE_LIGHT
        SensorChannel.ROOM_TEMP -> Sensor.TYPE_AMBIENT_TEMPERATURE
        SensorChannel.BATTERY_TEMP -> null
    }

    override fun isAvailable(channel: SensorChannel): Boolean = typeOf(channel)?.let { manager.getDefaultSensor(it) != null } ?: true

    override fun samples(channel: SensorChannel): Flow<SensorSample> {
        val type = typeOf(channel) ?: return batteryTemperature(channel)
        val sensor = manager.getDefaultSensor(type) ?: return emptyFlow()
        return callbackFlow {
            val listener = object : SensorEventListener {
                override fun onSensorChanged(event: SensorEvent) {
                    val v = event.values
                    val value = SensorRules.valueOf(
                        channel,
                        v[0].toDouble(),
                        v.getOrElse(1) { 0f }.toDouble(),
                        v.getOrElse(2) { 0f }.toDouble(),
                    )
                    trySend(SensorSample(channel, value, System.currentTimeMillis()))
                }

                override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
            }
            manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
            awaitClose { manager.unregisterListener(listener) }
        }.conflate()
    }

    /** Температура батареї змінюється повільно, тому читається раз на секунду. */
    private fun batteryTemperature(channel: SensorChannel): Flow<SensorSample> = flow {
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        while (true) {
            val status = ContextCompat.registerReceiver(app, null, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            val raw = status?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
            emit(SensorSample(channel, if (raw == Int.MIN_VALUE) Double.NaN else raw / 10.0, System.currentTimeMillis()))
            delay(1_000)
        }
    }
}
