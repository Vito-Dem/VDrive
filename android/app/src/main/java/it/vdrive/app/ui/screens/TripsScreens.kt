package it.vdrive.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import it.vdrive.app.data.SampleEntity
import it.vdrive.app.data.TripEntity
import it.vdrive.app.data.VDriveDatabase
import it.vdrive.app.recording.TripDay
import it.vdrive.app.recording.TripDays
import it.vdrive.app.ui.EmptyMessage
import it.vdrive.app.ui.ScreenColumn
import it.vdrive.app.ui.VCard
import it.vdrive.app.ui.formatDay
import it.vdrive.app.ui.formatDayTitle
import it.vdrive.app.ui.formatDuration
import it.vdrive.app.ui.formatTime
import it.vdrive.app.ui.oneDecimal
import it.vdrive.app.ui.theme.VDriveColors
import it.vdrive.app.ui.wholeNumber
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Zone private in cui un viaggio parte e arriva, se si riconoscono. */
private data class TripPlaces(val start: String?, val end: String?)

@Composable
fun TripsScreen(onOpenTrip: (String) -> Unit, onOpenDay: (LocalDate) -> Unit) {
    val context = LocalContext.current
    val trips by remember { VDriveDatabase.get(context).trips().observeFinished() }
        .collectAsStateWithLifecycle(emptyList())
    val days = remember(trips) { TripDays.group(trips) }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Text("Viaggi", style = MaterialTheme.typography.headlineMedium) }
        if (days.isEmpty()) item { EmptyMessage("Nessun viaggio", "Qui troverai percorsi, distanze e consumi.") }
        items(days, key = { it.date.toString() }) { day ->
            VCard {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClickLabel = "Apri la mappa della giornata") { onOpenDay(day.date) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        CardTitle(formatDayTitle(day.date))
                        SecondaryText(dayTotals(day))
                    }
                    Icon(Icons.Outlined.Map, contentDescription = null, tint = VDriveColors.TextSecondary)
                }
                DayTimeline(day, onOpenTrip)
            }
        }
    }
}

@Composable
fun DayScreen(date: LocalDate, onOpenTrip: (String) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val database = remember { VDriveDatabase.get(context) }
    val trips by remember { database.trips().observeFinished() }.collectAsStateWithLifecycle(emptyList())
    val day = remember(trips, date) { TripDays.group(trips).find { it.date == date } }
    var routes by remember { mutableStateOf<List<List<SampleEntity>>?>(null) }
    val ids = day?.trips?.map { it.id }
    LaunchedEffect(ids) {
        if (ids == null) return@LaunchedEffect
        routes = withContext(Dispatchers.IO) {
            ids.map { id -> database.trips().samples(id).filter { it.lat != null && it.lon != null } }
                .filter { it.size >= 2 }
        }
    }
    ScreenColumn(formatDayTitle(date), onBack = onBack) {
        if (day == null) return@ScreenColumn
        SecondaryText(dayTotals(day))
        routes?.let {
            if (it.isEmpty()) {
                EmptyMessage("Percorsi non disponibili", "Non ci sono punti GPS utilizzabili per questa giornata.")
            } else {
                TripMap(it)
            }
        }
        VCard { DayTimeline(day, onOpenTrip) }
    }
}

private fun dayTotals(day: TripDay): String {
    val count = if (day.trips.size == 1) "1 viaggio" else "${day.trips.size} viaggi"
    return "$count · ${oneDecimal(day.distanceKm)} km · ${formatDuration(day.durationSeconds)}"
}

/** Cronologia della giornata: partenza, viaggi e soste, arrivo. */
@Composable
private fun DayTimeline(day: TripDay, onOpenTrip: (String) -> Unit) {
    val context = LocalContext.current
    val database = remember { VDriveDatabase.get(context) }
    val zones by remember { database.records().observeZones() }.collectAsStateWithLifecycle(emptyList())
    val places by produceState(emptyMap<String, TripPlaces>(), day, zones) {
        value = if (zones.isEmpty()) {
            emptyMap()
        } else {
            withContext(Dispatchers.IO) {
                day.trips.associate { trip ->
                    val start = database.trips().firstPosition(trip.id)
                    val end = database.trips().lastPosition(trip.id)
                    trip.id to TripPlaces(
                        start?.let { TripDays.placeName(it.lat, it.lon, zones) },
                        end?.let { TripDays.placeName(it.lat, it.lon, zones) },
                    )
                }
            }
        }
    }
    val first = day.trips.first()
    Column {
        StopRow(listOf(first.startedAt), places[first.id]?.start ?: "Partenza", null, VDriveColors.TextPrimary)
        day.trips.forEachIndexed { index, trip ->
            LegRow(trip, onOpenTrip)
            val next = day.trips.getOrNull(index + 1)
            val end = trip.endedAt ?: trip.startedAt
            // Tra due viaggi l'auto è ferma: arrivo del primo e partenza del secondo sono la stessa sosta.
            if (next == null) {
                val laterDay = TripDays.dateOf(end) != day.date
                StopRow(listOf(end), places[trip.id]?.end ?: "Arrivo", if (laterDay) formatDay(end) else null, VDriveColors.Red)
            } else {
                val seconds = TripDays.stopSeconds(trip, next)
                StopRow(
                    times = listOf(end, next.startedAt),
                    name = places[trip.id]?.end ?: places[next.id]?.start ?: "Sosta",
                    detail = if (seconds < 60) "meno di 1 min" else formatDuration(seconds),
                    color = VDriveColors.Route,
                )
            }
        }
    }
}

@Composable
private fun StopRow(times: List<Long>, name: String, detail: String?, color: Color) {
    Row(Modifier.fillMaxWidth().heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.width(TIME_WIDTH)) {
            times.forEach {
                Text(
                    formatTime(it),
                    modifier = Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.labelMedium,
                    color = VDriveColors.TextSecondary,
                    textAlign = TextAlign.End,
                )
            }
        }
        Box(Modifier.width(RAIL_WIDTH), contentAlignment = Alignment.Center) {
            Box(Modifier.size(14.dp).clip(CircleShape).background(color).border(3.dp, VDriveColors.TextPrimary, CircleShape))
        }
        Text(name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        if (detail != null) SecondaryText(" · $detail")
    }
}

@Composable
private fun LegRow(trip: TripEntity, onOpenTrip: (String) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClickLabel = "Apri viaggio") { onOpenTrip(trip.id) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(Modifier.width(TIME_WIDTH))
        Box(Modifier.width(RAIL_WIDTH).fillMaxHeight(), contentAlignment = Alignment.Center) {
            Box(Modifier.width(4.dp).fillMaxHeight().clip(CircleShape).background(VDriveColors.Route))
        }
        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
            Text(
                "${oneDecimal(trip.distanceKm)} km · ${formatDuration(trip.durationSeconds)}",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(legDetail(trip), style = MaterialTheme.typography.labelMedium, color = VDriveColors.TextSecondary)
        }
        Icon(
            Icons.AutoMirrored.Outlined.KeyboardArrowRight,
            contentDescription = null,
            tint = VDriveColors.TextSecondary,
        )
    }
}

private fun legDetail(trip: TripEntity): String {
    val speeds = "Media ${wholeNumber(trip.averageKmh)} · max ${wholeNumber(trip.maxKmh)} km/h"
    val fuel = trip.fuelLiters
    if (fuel == null || trip.distanceKm <= 0) return speeds
    val rate = "${oneDecimal(fuel / trip.distanceKm * 100)} l/100 km"
    return "$speeds\n$rate${if (trip.fuelEstimated) " (stimato)" else ""}"
}

private val TIME_WIDTH = 40.dp
private val RAIL_WIDTH = 36.dp
