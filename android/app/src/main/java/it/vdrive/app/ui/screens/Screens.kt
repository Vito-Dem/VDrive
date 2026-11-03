package it.vdrive.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.LocalGasStation
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import it.vdrive.app.ui.BarChart
import it.vdrive.app.ui.FaultState
import it.vdrive.app.ui.LineChart
import it.vdrive.app.ui.Metric
import it.vdrive.app.ui.MetricTile
import it.vdrive.app.ui.RouteSketch
import it.vdrive.app.ui.SampleData
import it.vdrive.app.ui.SampleTrip
import it.vdrive.app.ui.ScreenColumn
import it.vdrive.app.ui.StatusDot
import it.vdrive.app.ui.VCard
import it.vdrive.app.ui.theme.VDriveColors

private fun decimal(value: Double) = "%.1f".format(value)

@Composable
private fun SecondaryText(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = VDriveColors.TextSecondary)
}

@Composable
private fun CardTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium)
}

@Composable
fun HomeScreen(onOpenTrip: (Int) -> Unit) {
    val lastTrip = SampleData.trips.first()
    ScreenColumn("VDrive") {
        VCard {
            CardTitle("Giulietta")
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                StatusDot("Auto spenta", VDriveColors.TextSecondary)
                StatusDot("Dati sincronizzati", VDriveColors.Good)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MetricTile("Consumo mese", "5,3", "l/100 km")
            MetricTile("Percorsi mese", "842", "km")
        }
        CardTitle("Ultimo viaggio")
        TripCard(lastTrip, onOpenTrip)
        VCard {
            CardTitle("Diagnosi")
            SecondaryText("1 errore in sospeso, nessun errore attivo")
        }
    }
}

@Composable
fun LiveScreen() {
    ScreenColumn("Live") {
        VCard {
            Text(
                text = "87",
                style = TextStyle(fontWeight = FontWeight.Bold, fontSize = 104.sp, fontFeatureSettings = "tnum"),
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
            Text(
                text = "km/h",
                style = MaterialTheme.typography.titleMedium,
                color = VDriveColors.TextSecondary,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
            Metric("Giri motore", "2.140", "rpm")
            LinearProgressIndicator(
                progress = { 2_140f / 5_000f },
                modifier = Modifier.fillMaxWidth().height(10.dp),
                color = VDriveColors.Red,
                trackColor = VDriveColors.SurfaceHigh,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MetricTile("Temperatura", "88", "°C")
            MetricTile("Batteria", "14,1", "V")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            StatusDot("OBD connesso", VDriveColors.Good)
            StatusDot("GPS attivo", VDriveColors.Good)
            StatusDot("Registrazione", VDriveColors.RedText)
        }
    }
}

@Composable
private fun TripCard(trip: SampleTrip, onOpenTrip: (Int) -> Unit) {
    VCard(modifier = Modifier.clickable { onOpenTrip(trip.id) }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                CardTitle(trip.title)
                SecondaryText("${trip.day} · ${trip.minutes} min")
            }
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = "Apri viaggio")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Metric("Distanza", decimal(trip.km), "km")
            Metric("Consumo", decimal(trip.litersPer100), "l/100 km")
        }
    }
}

@Composable
fun TripsScreen(onOpenTrip: (Int) -> Unit) {
    ScreenColumn("Viaggi") {
        SampleData.trips.forEach { TripCard(it, onOpenTrip) }
    }
}

@Composable
fun TripDetailScreen(tripId: Int, onBack: () -> Unit) {
    val trip = SampleData.trips.firstOrNull { it.id == tripId } ?: SampleData.trips.first()
    ScreenColumn(trip.title, onBack = onBack) {
        RouteSketch(trip.route)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MetricTile("Distanza", decimal(trip.km), "km")
            MetricTile("Durata", trip.minutes.toString(), "min")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MetricTile("Media", trip.averageKmh.toString(), "km/h")
            MetricTile("Massima", trip.maxKmh.toString(), "km/h")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MetricTile("Consumo", decimal(trip.litersPer100), "l/100 km")
            MetricTile("Al minimo", trip.idlePercent.toString(), "%")
        }
        VCard {
            CardTitle("Velocità nel viaggio")
            LineChart(trip.speeds)
        }
    }
}

@Composable
fun StatsScreen() {
    ScreenColumn("Statistiche") {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MetricTile("Quest'anno", "11.240", "km")
            MetricTile("Media anno", "5,2", "l/100 km")
        }
        VCard {
            CardTitle("Consumo mensile")
            BarChart(SampleData.monthlyConsumption)
        }
        VCard {
            CardTitle("Guida")
            Metric("Tempo al minimo", "9", "%")
            Metric("Velocità media", "46", "km/h")
        }
    }
}

@Composable
fun MoreScreen(onNavigate: (String) -> Unit) {
    ScreenColumn("Altro") {
        MoreRow("Diagnosi", "Errori della centralina", Icons.Outlined.Build) { onNavigate("diagnostics") }
        MoreRow("Rifornimenti", "Litri, costi e calibrazione", Icons.Outlined.LocalGasStation) { onNavigate("fuel") }
        MoreRow("Impostazioni", "Dispositivi, server e privacy", Icons.Outlined.Settings) { onNavigate("settings") }
    }
}

@Composable
private fun MoreRow(title: String, subtitle: String, icon: ImageVector, onClick: () -> Unit) {
    VCard(modifier = Modifier.clickable(onClick = onClick)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(icon, contentDescription = null, tint = VDriveColors.RedText)
            Column(Modifier.weight(1f)) {
                CardTitle(title)
                SecondaryText(subtitle)
            }
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null)
        }
    }
}

@Composable
fun DiagnosticsScreen(onBack: () -> Unit) {
    ScreenColumn("Diagnosi", onBack = onBack) {
        SecondaryText("VDrive legge gli errori e non li cancella.")
        SampleData.faults.forEach { fault ->
            VCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(fault.code, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    val color = when (fault.state) {
                        FaultState.Active -> VDriveColors.RedText
                        FaultState.Pending -> VDriveColors.Warning
                        FaultState.Past -> VDriveColors.TextSecondary
                    }
                    StatusDot(fault.state.label, color)
                }
                SecondaryText("${fault.title} · ${fault.date}")
            }
        }
    }
}

@Composable
fun FuelScreen(onBack: () -> Unit) {
    ScreenColumn("Rifornimenti", onBack = onBack) {
        SampleData.fuel.forEach { entry ->
            VCard {
                CardTitle(entry.date)
                Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    Metric("Litri", decimal(entry.liters), "l")
                    Metric("Costo", "%.2f".format(entry.euro), "€")
                }
                SecondaryText("${"%,d".format(entry.odometerKm).replace(',', '.')} km")
            }
        }
    }
}

@Composable
fun SettingsScreen(onBack: () -> Unit, onOpenConnectionTest: () -> Unit) {
    ScreenColumn("Impostazioni", onBack = onBack) {
        VCard {
            CardTitle("Prova connessione")
            SecondaryText("Controlla Uconnect, vLinker e GPS con lo strumento di prova.")
            Button(
                onClick = onOpenConnectionTest,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                colors = ButtonDefaults.buttonColors(containerColor = VDriveColors.Red),
            ) {
                Text("Apri prova connessione")
            }
        }
        VCard {
            CardTitle("Server")
            SecondaryText("Non collegato. Arriverà nelle prossime fasi.")
        }
        VCard {
            CardTitle("Privacy")
            SecondaryText("Zone private, esportazione e cancellazione arriveranno con il backend.")
        }
    }
}
