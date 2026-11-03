package it.vdrive.app.ui.screens

import android.os.Bundle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import it.vdrive.app.data.SampleEntity
import it.vdrive.app.data.VDriveDatabase
import it.vdrive.app.ui.EmptyMessage
import it.vdrive.app.ui.LineChart
import it.vdrive.app.ui.MetricTile
import it.vdrive.app.ui.ScreenColumn
import it.vdrive.app.ui.VCard
import it.vdrive.app.ui.formatDay
import it.vdrive.app.ui.oneDecimal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

private const val STYLE_URL = "https://tiles.openfreemap.org/styles/dark"
private const val MAX_MAP_POINTS = 1_500
private const val MAX_CHART_POINTS = 240

@Composable
fun TripDetailScreen(tripId: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val database = remember { VDriveDatabase.get(context) }
    val trip by remember(tripId) { database.trips().observe(tripId) }.collectAsStateWithLifecycle(null)
    var samples by remember { mutableStateOf<List<SampleEntity>>(emptyList()) }
    LaunchedEffect(tripId) {
        samples = withContext(Dispatchers.IO) { database.trips().samples(tripId) }
    }
    val current = trip
    ScreenColumn(current?.let { formatDay(it.startedAt) } ?: "Viaggio", onBack = onBack) {
        val route = samples.filter { it.lat != null && it.lon != null }
        if (route.size >= 2) {
            TripMap(route)
        } else {
            EmptyMessage("Percorso non disponibile", "Non ci sono punti GPS utilizzabili per questo viaggio.")
        }
        if (current != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MetricTile("Distanza", oneDecimal(current.distanceKm), "km")
                MetricTile("Durata", (current.durationSeconds / 60).toString(), "min")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MetricTile("Media", oneDecimal(current.averageKmh), "km/h")
                MetricTile("Massima", oneDecimal(current.maxKmh), "km/h")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val fuel = current.fuelLiters
                val rate = if (fuel != null && current.distanceKm > 0) fuel / current.distanceKm * 100 else null
                MetricTile(if (current.fuelEstimated) "Consumo stimato" else "Consumo", oneDecimal(rate), "l/100 km")
                MetricTile("Al minimo", oneDecimal(current.idlePercent), "%")
            }
        }
        val speeds = samples.mapNotNull { (it.obdSpeedKmh ?: it.gpsSpeedKmh)?.toFloat() }
        if (speeds.size >= 2) {
            val step = (speeds.size / MAX_CHART_POINTS).coerceAtLeast(1)
            VCard {
                CardTitle("Velocità nel viaggio")
                LineChart(speeds.filterIndexed { index, _ -> index % step == 0 })
            }
        }
    }
}

private fun speedColor(speed: Double?) = when {
    speed == null -> "#A7ADB8"
    speed < 50 -> "#4ADE80"
    speed < 100 -> "#FBBF24"
    else -> "#FF6B6B"
}

private fun routeFeatures(route: List<SampleEntity>): FeatureCollection {
    val step = (route.size / MAX_MAP_POINTS).coerceAtLeast(1)
    val points = route.filterIndexed { index, _ -> index % step == 0 }
    val features = points.zipWithNext { start, end ->
        val line = LineString.fromLngLats(
            listOf(Point.fromLngLat(start.lon!!, start.lat!!), Point.fromLngLat(end.lon!!, end.lat!!)),
        )
        Feature.fromGeometry(line).apply {
            addStringProperty("color", speedColor(start.obdSpeedKmh ?: start.gpsSpeedKmh))
        }
    }
    return FeatureCollection.fromFeatures(features)
}

@Composable
private fun TripMap(route: List<SampleEntity>) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val mapView = remember {
        MapLibre.getInstance(context)
        MapView(context).apply { onCreate(Bundle()) }
    }
    DisposableEffect(lifecycle, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            mapView.onDestroy()
        }
    }
    LaunchedEffect(mapView, route) {
        mapView.getMapAsync { map ->
            map.setStyle(Style.Builder().fromUri(STYLE_URL)) { style ->
                style.addSource(GeoJsonSource("route", routeFeatures(route)))
                style.addLayer(
                    LineLayer("route-line", "route").withProperties(
                        PropertyFactory.lineColor(Expression.get("color")),
                        PropertyFactory.lineWidth(5f),
                        PropertyFactory.lineCap("round"),
                        PropertyFactory.lineJoin("round"),
                    ),
                )
                val bounds = LatLngBounds.Builder()
                    .includes(route.map { LatLng(it.lat!!, it.lon!!) })
                    .build()
                map.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds, 56))
            }
        }
    }
    AndroidView(
        factory = { mapView },
        modifier = Modifier
            .fillMaxWidth()
            .height(280.dp)
            .clip(RoundedCornerShape(12.dp)),
    )
}
