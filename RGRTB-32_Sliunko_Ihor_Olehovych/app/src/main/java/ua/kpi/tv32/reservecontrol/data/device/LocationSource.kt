package ua.kpi.tv32.reservecontrol.data.device

import android.annotation.SuppressLint
import android.content.Context
import android.os.Looper
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import ua.kpi.tv32.reservecontrol.domain.model.GeoPoint

/** Джерело позиції користувача. */
fun interface LocationSource {
    fun updates(): Flow<GeoPoint>
}

/** Позиція від FusedLocationProviderClient; підписка існує, лише поки потік збирають. */
class FusedLocationSource(context: Context) : LocationSource {
    private val client = LocationServices.getFusedLocationProviderClient(context.applicationContext)

    // Дозвіл перевіряє екран: потік збирається лише після його надання
    @SuppressLint("MissingPermission")
    override fun updates(): Flow<GeoPoint> = callbackFlow {
        runCatching { client.lastLocation.await() }.getOrNull()?.let { trySend(GeoPoint(it.latitude, it.longitude)) }
        val callback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                result.lastLocation?.let { trySend(GeoPoint(it.latitude, it.longitude)) }
            }
        }
        val request = LocationRequest.Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, 10_000).setMinUpdateDistanceMeters(20f).build()
        client.requestLocationUpdates(request, callback, Looper.getMainLooper()).addOnFailureListener { close(it) }
        awaitClose { client.removeLocationUpdates(callback) }
    }
}
