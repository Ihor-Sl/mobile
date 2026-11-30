package ua.kpi.tv32.reservecontrol.feature.sites

import android.content.pm.PackageManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.ElevatedFilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.MapsInitializer
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapProperties
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.Marker
import com.google.maps.android.compose.rememberCameraPositionState
import com.google.maps.android.compose.rememberUpdatedMarkerState
import ua.kpi.tv32.reservecontrol.core.time.TimeText
import ua.kpi.tv32.reservecontrol.domain.calc.SiteItem
import ua.kpi.tv32.reservecontrol.domain.model.GeoPoint
import ua.kpi.tv32.reservecontrol.domain.model.Readiness
import ua.kpi.tv32.reservecontrol.ui.components.StatusBadge
import ua.kpi.tv32.reservecontrol.ui.components.colors
import ua.kpi.tv32.reservecontrol.ui.components.tone
import kotlin.math.cos

/** Google Maps, якщо в збірці є ключ; інакше — схема розташування, яка працює офлайн. */
@Composable
fun SiteMap(
    items: List<SiteItem>,
    selectedId: String?,
    onSelect: (String) -> Unit,
    onOpen: (String) -> Unit,
    myLocation: GeoPoint?,
    modifier: Modifier = Modifier,
) {
    val mapsAvailable = rememberMapsAvailable()
    var scheme by rememberSaveable { mutableStateOf(!mapsAvailable) }
    Box(modifier) {
        if (scheme || !mapsAvailable) SchemeMap(items, selectedId, onSelect, myLocation)
        else GoogleSiteMap(items, selectedId, onSelect, onOpen, myLocation)
        // Схема не потребує інтернету, тому доступна завжди; без ключа Google Maps вона єдина
        if (mapsAvailable) {
            ElevatedFilterChip(
                selected = scheme,
                onClick = { scheme = !scheme },
                label = { Text("Схема") },
                modifier = Modifier.align(Alignment.TopStart).padding(8.dp).testTag("map_mode"),
            )
        }
        items.firstOrNull { it.site.id == selectedId }?.let { item ->
            Card(
                onClick = { onOpen(item.site.id) },
                modifier = Modifier.align(Alignment.BottomStart).padding(start = 12.dp, end = 84.dp, bottom = 16.dp).testTag("map_card"),
            ) {
                Column(Modifier.padding(14.dp)) {
                    Text(item.facility.name, style = MaterialTheme.typography.titleMedium)
                    Text(
                        "${item.facility.address} · автономність ${TimeText.hours(item.assessment.totalHours)}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    StatusBadge(item.assessment.readiness.label, item.assessment.readiness.tone(), Modifier.padding(top = 6.dp))
                }
            }
        }
    }
}

/**
 * Google Maps доступні, якщо в збірці є ключ і сервіси Google Play на пристрої.
 * MapsInitializer викликається до створення мапи: інакше CameraUpdateFactory, потрібна для
 * переходу до вже вибраного об'єкта, ще не ініціалізована і застосунок аварійно завершується.
 */
@Composable
private fun rememberMapsAvailable(): Boolean {
    val context = LocalContext.current
    return remember {
        val info = context.packageManager.getApplicationInfo(context.packageName, PackageManager.GET_META_DATA)
        val hasKey = !info.metaData?.getString("com.google.android.geo.API_KEY").isNullOrBlank()
        hasKey && MapsInitializer.initialize(context) == ConnectionResult.SUCCESS
    }
}

@Composable
private fun GoogleSiteMap(
    items: List<SiteItem>,
    selectedId: String?,
    onSelect: (String) -> Unit,
    onOpen: (String) -> Unit,
    myLocation: GeoPoint?,
) {
    val camera = rememberCameraPositionState { position = CameraPosition.fromLatLngZoom(LatLng(50.45, 30.52), 10.3f) }
    LaunchedEffect(selectedId) {
        val target = items.firstOrNull { it.site.id == selectedId }?.facility?.location ?: return@LaunchedEffect
        camera.animate(CameraUpdateFactory.newLatLngZoom(LatLng(target.latitude, target.longitude), 13f), 600)
    }
    var loaded by remember { mutableStateOf(false) }
    var fitted by rememberSaveable { mutableStateOf(false) }
    val padding = with(LocalDensity.current) { 48.dp.roundToPx() }
    LaunchedEffect(loaded, items.isEmpty()) {
        // Під час першого показу камера охоплює всі об'єкти; межі можна задати лише після завантаження мапи
        if (!loaded || fitted || items.isEmpty()) return@LaunchedEffect
        fitted = true
        if (selectedId == null) camera.move(CameraUpdateFactory.newLatLngBounds(boundsOf(items), padding))
    }
    GoogleMap(
        modifier = Modifier.fillMaxSize().testTag("google_map"),
        cameraPositionState = camera,
        onMapLoaded = { loaded = true },
        // Картка вибраного об'єкта не закриває логотип Google і центр мапи
        contentPadding = PaddingValues(bottom = if (selectedId != null) CARD_SPACE else 0.dp),
        // Шар «моє місце» вмикається лише після отримання позиції, тобто наданого дозволу
        properties = MapProperties(isMyLocationEnabled = myLocation != null),
        uiSettings = MapUiSettings(zoomControlsEnabled = false, mapToolbarEnabled = false),
    ) {
        items.forEach { item ->
            key(item.site.id) {
                val selected = item.site.id == selectedId
                val state = rememberUpdatedMarkerState(LatLng(item.facility.location.latitude, item.facility.location.longitude))
                Marker(
                    state = state,
                    title = item.facility.name,
                    snippet = "${item.assessment.readiness.label}, ${TimeText.hours(item.assessment.totalHours)}",
                    icon = BitmapDescriptorFactory.defaultMarker(
                        if (selected) BitmapDescriptorFactory.HUE_AZURE else hue(item.assessment.readiness)
                    ),
                    zIndex = if (selected) 1f else 0f,
                    onClick = { onSelect(item.site.id); false },
                    onInfoWindowClick = { onOpen(item.site.id) },
                )
            }
        }
    }
}

private val CARD_SPACE = 116.dp

private fun boundsOf(items: List<SiteItem>): LatLngBounds = LatLngBounds.builder().apply {
    items.forEach { include(LatLng(it.facility.location.latitude, it.facility.location.longitude)) }
}.build()

private fun hue(readiness: Readiness) = when (readiness) {
    Readiness.READY -> BitmapDescriptorFactory.HUE_GREEN
    Readiness.LIMITED -> BitmapDescriptorFactory.HUE_ORANGE
    Readiness.CRITICAL -> BitmapDescriptorFactory.HUE_RED
}

/** Перетворення координат на площину екрана з поправкою на широту. */
class MapProjection(points: List<GeoPoint>, private val width: Float, private val height: Float, private val padding: Float) {
    private val minLat = points.minOfOrNull { it.latitude } ?: 0.0
    private val maxLat = points.maxOfOrNull { it.latitude } ?: 1.0
    private val minLon = points.minOfOrNull { it.longitude } ?: 0.0
    private val maxLon = points.maxOfOrNull { it.longitude } ?: 1.0
    private val k = cos(Math.toRadians((minLat + maxLat) / 2))
    private val spanX = ((maxLon - minLon) * k).coerceAtLeast(1e-4)
    private val spanY = (maxLat - minLat).coerceAtLeast(1e-4)
    private val scale = minOf((width - 2 * padding) / spanX, (height - 2 * padding) / spanY)

    fun toScreen(p: GeoPoint): Offset {
        val x = width / 2 + ((p.longitude - (minLon + maxLon) / 2) * k * scale).toFloat()
        val y = height / 2 - ((p.latitude - (minLat + maxLat) / 2) * scale).toFloat()
        return Offset(x, y)
    }
}

/** Схема розташування об'єктів: кольором показано готовність, натискання вибирає об'єкт. */
@Composable
private fun SchemeMap(items: List<SiteItem>, selectedId: String?, onSelect: (String) -> Unit, myLocation: GeoPoint?) {
    val measurer = rememberTextMeasurer()
    val colors = Readiness.entries.associateWith { it.tone().colors().second }
    val grid = MaterialTheme.colorScheme.outlineVariant
    val text = MaterialTheme.colorScheme.onSurface
    val accent = MaterialTheme.colorScheme.primary
    val current by rememberUpdatedState(items)
    val select by rememberUpdatedState(onSelect)
    Canvas(
        Modifier.fillMaxSize().testTag("scheme_map").pointerInput(Unit) {
            detectTapGestures { tap ->
                val projection = MapProjection(
                    current.map { it.facility.location },
                    size.width.toFloat(),
                    size.height.toFloat(),
                    48.dp.toPx(),
                )
                current.minByOrNull { (projection.toScreen(it.facility.location) - tap).getDistance() }
                    ?.takeIf { (projection.toScreen(it.facility.location) - tap).getDistance() < 36.dp.toPx() }
                    ?.let { select(it.site.id) }
            }
        }
    ) {
        val projection = MapProjection(items.map { it.facility.location }, size.width, size.height, 48.dp.toPx())
        for (i in 1..7) {
            drawLine(grid, Offset(size.width * i / 8, 0f), Offset(size.width * i / 8, size.height), 1f)
            drawLine(grid, Offset(0f, size.height * i / 8), Offset(size.width, size.height * i / 8), 1f)
        }
        items.forEach { item ->
            val p = projection.toScreen(item.facility.location)
            val selected = item.site.id == selectedId
            drawCircle(colors.getValue(item.assessment.readiness), (if (selected) 13.dp else 9.dp).toPx(), p)
            if (selected) drawCircle(accent, 17.dp.toPx(), p, style = Stroke(3.dp.toPx()))
        }
        // Підписи малюються після всіх позначок; вибраний об'єкт підписується першим
        val taken = items.map { item ->
            Rect(projection.toScreen(item.facility.location), (if (item.site.id == selectedId) 18.dp else 9.dp).toPx())
        }.toMutableList()
        items.sortedByDescending { it.site.id == selectedId }.forEach { item ->
            val label = measurer.measure(item.facility.name, TextStyle(fontSize = 10.sp, color = text))
            val gap = (if (item.site.id == selectedId) 21.dp else 12.dp).toPx()
            val place = placeLabel(projection.toScreen(item.facility.location), label.size.toSize(), size, gap, taken)
            if (place != null) {
                taken += place
                drawText(label, topLeft = place.topLeft)
            }
        }
        myLocation?.let { drawCircle(Color(0xFF1E88E5), 6.dp.toPx(), projection.toScreen(it)) }
    }
}

/** Підбирає місце підпису поруч із позначкою так, щоб він не перекривав інші; null — вільного місця немає. */
private fun placeLabel(point: Offset, label: Size, bounds: Size, gap: Float, taken: List<Rect>): Rect? {
    val top = point.y - label.height / 2
    val left = point.x - label.width / 2
    return listOf(
        Offset(left, point.y + gap),
        Offset(left, point.y - gap - label.height),
        Offset(point.x + gap, top),
        Offset(point.x - gap - label.width, top),
    ).map { Rect(it, label) }.firstOrNull { r ->
        r.left >= 0 && r.top >= 0 && r.right <= bounds.width && r.bottom <= bounds.height && taken.none { it.overlaps(r) }
    }
}
