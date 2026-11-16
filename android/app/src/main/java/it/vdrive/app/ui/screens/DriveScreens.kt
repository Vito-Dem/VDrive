package it.vdrive.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import it.vdrive.app.data.TripEntity
import it.vdrive.app.data.VDriveDatabase
import it.vdrive.app.recording.LiveData
import it.vdrive.app.recording.LiveState
import it.vdrive.app.recording.RecorderState
import it.vdrive.app.ui.EmptyMessage
import it.vdrive.app.ui.Metric
import it.vdrive.app.ui.MetricTile
import it.vdrive.app.ui.ScreenColumn
import it.vdrive.app.ui.StatusDot
import it.vdrive.app.ui.VCard
import it.vdrive.app.ui.formatDay
import it.vdrive.app.ui.formatDuration
import it.vdrive.app.ui.formatTime
import it.vdrive.app.ui.oneDecimal
import it.vdrive.app.ui.theme.VDriveColors
import it.vdrive.app.ui.wholeNumber
import java.time.LocalDate
import java.time.ZoneId

private const val RPM_SCALE = 5_000f

@Composable
internal fun CardTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium)
}

@Composable
internal fun SecondaryText(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = VDriveColors.TextSecondary)
}

private fun statusLabel(state: RecorderState) = when (state) {
    RecorderState.Idle -> "Auto non collegata"
    RecorderState.WaitingAdapter -> "Ricerca vLinker"
    RecorderState.Ready -> "OBD pronto, motore spento"
    RecorderState.Recording -> "Registrazione in corso"
    RecorderState.Reconnecting -> "Riconnessione OBD"
    RecorderState.Finishing -> "Chiusura viaggio"
}

@Composable
fun HomeScreen(onOpenTrip: (String) -> Unit, onOpenDiagnostics: () -> Unit) {
    val context = LocalContext.current
    val database = remember { VDriveDatabase.get(context) }
    val trips by remember { database.trips().observeFinished() }.collectAsStateWithLifecycle(emptyList())
    val faults by remember { database.records().observeFaults() }.collectAsStateWithLifecycle(emptyList())
    val pending by remember { database.trips().observeUnsyncedCount() }.collectAsStateWithLifecycle(0)
    val live by LiveState.data.collectAsStateWithLifecycle()
    val monthStart = remember {
        LocalDate.now().withDayOfMonth(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }
    val month = trips.filter { it.startedAt >= monthStart }
    val fueled = month.filter { it.fuelLiters != null }
    val fuelDistance = fueled.sumOf { it.distanceKm }
    val rate = if (fuelDistance > 0) fueled.sumOf { it.fuelLiters ?: 0.0 } / fuelDistance * 100 else null

    ScreenColumn("VDrive") {
        VCard {
            CardTitle("La tua auto")
            StatusDot(
                statusLabel(live.state),
                if (live.state == RecorderState.Recording) VDriveColors.RedText else VDriveColors.TextSecondary,
            )
            StatusDot(
                if (pending == 0) "Viaggi sincronizzati" else "$pending viaggi da sincronizzare",
                if (pending == 0) VDriveColors.Good else VDriveColors.Warning,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MetricTile("Consumo del mese", oneDecimal(rate), "l/100 km")
            MetricTile("Percorsi del mese", wholeNumber(month.sumOf { it.distanceKm }), "km")
        }
        val last = trips.firstOrNull()
        if (last == null) {
            EmptyMessage("Nessun viaggio", "Il primo viaggio comparirà qui quando vLinker e motore saranno attivi.")
        } else {
            CardTitle("Ultimo viaggio")
            TripCard(last, onOpenTrip)
        }
        val day = remember { System.currentTimeMillis() - 30L * 24 * 3600 * 1000 }
        val recentFaults = faults.filter { it.observedAt >= day }.map { it.code }.distinct()
        VCard(modifier = Modifier.clickable(onClick = onOpenDiagnostics)) {
            CardTitle("Diagnosi")
            SecondaryText(
                if (recentFaults.isEmpty()) "Nessun errore negli ultimi 30 giorni"
                else "${recentFaults.size} codici negli ultimi 30 giorni",
            )
        }
    }
}

@Composable
fun LiveScreen() {
    val live by LiveState.data.collectAsStateWithLifecycle()
    // In auto lo schermo resta acceso finché la pagina Live è aperta, poi torna al comportamento normale.
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    ScreenColumn("Live") {
        LivePanel(live)
    }
}

@Composable
private fun LivePanel(live: LiveData) {
    VCard {
        Text(
            text = live.speedKmh?.toString() ?: "--",
            style = TextStyle(fontWeight = FontWeight.Bold, fontSize = 104.sp, fontFeatureSettings = "tnum"),
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
        Text(
            text = "km/h",
            style = MaterialTheme.typography.titleMedium,
            color = VDriveColors.TextSecondary,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
        Metric("Giri motore", wholeNumber(live.rpm), "rpm")
        LinearProgressIndicator(
            progress = { ((live.rpm ?: 0) / RPM_SCALE).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().height(10.dp),
            color = VDriveColors.Red,
            trackColor = VDriveColors.SurfaceHigh,
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        MetricTile("Temperatura", live.coolantC?.toString() ?: "n/d", "°C")
        MetricTile("Batteria", oneDecimal(live.voltageV), "V")
    }
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        StatusDot("OBD", if (live.adapterConnected) VDriveColors.Good else VDriveColors.TextSecondary)
        StatusDot("GPS", if (live.gpsReady) VDriveColors.Good else VDriveColors.TextSecondary)
        StatusDot(
            statusLabel(live.state),
            if (live.state == RecorderState.Recording) VDriveColors.RedText else VDriveColors.TextSecondary,
        )
    }
}

@Composable
internal fun TripCard(trip: TripEntity, onOpenTrip: (String) -> Unit) {
    VCard(modifier = Modifier.clickable { onOpenTrip(trip.id) }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                CardTitle(formatDay(trip.startedAt))
                SecondaryText("${formatTime(trip.startedAt)} · ${formatDuration(trip.durationSeconds)}")
            }
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = "Apri viaggio")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Metric("Distanza", oneDecimal(trip.distanceKm), "km")
            val fuel = trip.fuelLiters
            val rate = if (fuel != null && trip.distanceKm > 0) fuel / trip.distanceKm * 100 else null
            Metric(if (trip.fuelEstimated) "Consumo stimato" else "Consumo", oneDecimal(rate), "l/100 km")
        }
    }
}

@Composable
fun TripsScreen(onOpenTrip: (String) -> Unit) {
    val context = LocalContext.current
    val trips by remember { VDriveDatabase.get(context).trips().observeFinished() }
        .collectAsStateWithLifecycle(emptyList())
    ScreenColumn("Viaggi") {
        if (trips.isEmpty()) EmptyMessage("Nessun viaggio", "Qui troverai percorsi, distanze e consumi.")
        trips.forEach { TripCard(it, onOpenTrip) }
    }
}
