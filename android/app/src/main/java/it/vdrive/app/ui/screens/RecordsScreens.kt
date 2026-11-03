package it.vdrive.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import it.vdrive.app.data.FuelEntity
import it.vdrive.app.data.TripEntity
import it.vdrive.app.data.VDriveDatabase
import it.vdrive.app.recording.FuelFill
import it.vdrive.app.recording.TripCalculator
import it.vdrive.app.recording.TripTotals
import it.vdrive.app.sync.SyncScheduler
import it.vdrive.app.ui.BarChart
import it.vdrive.app.ui.EmptyMessage
import it.vdrive.app.ui.Metric
import it.vdrive.app.ui.MetricTile
import it.vdrive.app.ui.ScreenColumn
import it.vdrive.app.ui.StatusDot
import it.vdrive.app.ui.VCard
import it.vdrive.app.ui.faultDescription
import it.vdrive.app.ui.formatDay
import it.vdrive.app.ui.money
import it.vdrive.app.ui.oneDecimal
import it.vdrive.app.ui.theme.VDriveColors
import it.vdrive.app.ui.wholeNumber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import java.util.UUID

private enum class Period(val label: String, val days: Long) {
    Week("7 giorni", 7),
    Month("30 giorni", 30),
    Year("12 mesi", 365),
}

private fun TripEntity.totals() =
    TripTotals(distanceKm, durationSeconds, maxKmh, idlePercent, fuelLiters, fuelEstimated)

private fun FuelEntity.fill() = FuelFill(odometerKm, liters, fullTank)

@Composable
fun StatsScreen() {
    val context = LocalContext.current
    val database = remember { VDriveDatabase.get(context) }
    val trips by remember { database.trips().observeFinished() }.collectAsStateWithLifecycle(emptyList())
    val fuel by remember { database.records().observeFuel() }.collectAsStateWithLifecycle(emptyList())
    var period by remember { mutableStateOf(Period.Month) }
    val since = System.currentTimeMillis() - period.days * 24 * 3600 * 1000
    val selected = trips.filter { it.startedAt >= since }
    val fills = fuel.filter { it.filledAt >= since }.map { it.fill() }
    val summary = TripCalculator.summarizePeriod(selected.map { it.totals() }, fills)

    ScreenColumn("Statistiche") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Period.entries.forEach {
                FilterChip(selected = period == it, onClick = { period = it }, label = { Text(it.label) })
            }
        }
        if (trips.isEmpty()) {
            EmptyMessage("Ancora nessun dato", "Le statistiche compariranno dopo il primo viaggio.")
            return@ScreenColumn
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MetricTile("Distanza", wholeNumber(summary.distanceKm), "km")
            MetricTile("Viaggi", summary.trips.toString(), "")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MetricTile("Velocità media", oneDecimal(summary.averageKmh), "km/h")
            MetricTile("Al minimo", oneDecimal(summary.idlePercent), "%")
        }
        VCard {
            CardTitle("Consumo")
            Metric("Da rifornimenti", oneDecimal(summary.realLitersPer100Km), "l/100 km")
            Metric(
                if (summary.estimated) "Dai viaggi, stimato" else "Dai viaggi",
                oneDecimal(summary.tripLitersPer100Km),
                "l/100 km",
            )
            if (summary.realLitersPer100Km == null) {
                SecondaryText("Inserisci almeno due pieni per ottenere il consumo reale.")
            }
        }
        val months = monthlyDistance(trips)
        if (months.isNotEmpty()) {
            VCard {
                CardTitle("Km per mese")
                BarChart(months)
            }
        }
    }
}

private fun monthlyDistance(trips: List<TripEntity>): List<Pair<String, Float>> {
    val zone = ZoneId.systemDefault()
    val now = YearMonth.now(zone)
    val totals = trips.groupBy { YearMonth.from(Instant.ofEpochMilli(it.startedAt).atZone(zone)) }
        .mapValues { (_, items) -> items.sumOf { it.distanceKm } }
    return (5L downTo 0L).map { now.minusMonths(it) }.map { month ->
        month.month.getDisplayName(TextStyle.SHORT, Locale.ITALIAN) to (totals[month] ?: 0.0).toFloat()
    }
}

@Composable
fun DiagnosticsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val faults by remember { VDriveDatabase.get(context).records().observeFaults() }
        .collectAsStateWithLifecycle(emptyList())
    ScreenColumn("Diagnosi", onBack = onBack) {
        SecondaryText("VDrive legge gli errori e non li cancella.")
        if (faults.isEmpty()) EmptyMessage("Nessun errore", "I codici letti durante i viaggi compariranno qui.")
        faults.forEach { fault ->
            VCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(fault.code, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    val (label, color) = when (fault.state) {
                        "pending" -> "In sospeso" to VDriveColors.Warning
                        "permanent" -> "Permanente" to VDriveColors.RedText
                        else -> "Memorizzato" to VDriveColors.RedText
                    }
                    StatusDot(label, color)
                }
                SecondaryText("${faultDescription(fault.code)} · ${formatDay(fault.observedAt)}")
            }
        }
    }
}

@Composable
fun FuelScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val records = remember { VDriveDatabase.get(context).records() }
    val entries by remember { records.observeFuel() }.collectAsStateWithLifecycle(emptyList())
    var adding by remember { mutableStateOf(false) }

    fun change(action: () -> Unit) {
        scope.launch(Dispatchers.IO) {
            action()
            SyncScheduler.syncNow(context)
        }
    }

    ScreenColumn("Rifornimenti", onBack = onBack) {
        Button(
            onClick = { adding = true },
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = VDriveColors.Red),
        ) {
            Text("Aggiungi rifornimento")
        }
        if (entries.isEmpty()) {
            EmptyMessage("Nessun rifornimento", "Con almeno due pieni VDrive calcola il consumo reale.")
        }
        entries.forEach { entry ->
            VCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        CardTitle(formatDay(entry.filledAt))
                        SecondaryText("${wholeNumber(entry.odometerKm)} km · ${if (entry.fullTank) "Pieno" else "Parziale"}")
                    }
                    IconButton(onClick = { change { records.markFuelDeleted(entry.id) } }) {
                        Icon(Icons.Outlined.Delete, contentDescription = "Elimina rifornimento")
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    Metric("Litri", oneDecimal(entry.liters), "l")
                    Metric("Costo", money(entry.totalEur), "€")
                }
            }
        }
    }
    if (adding) {
        FuelDialog(
            onDismiss = { adding = false },
            onSave = { entry ->
                adding = false
                change { records.saveFuel(entry) }
            },
        )
    }
}

private fun number(text: String) = text.trim().replace(',', '.').toDoubleOrNull()

@Composable
private fun FuelDialog(onDismiss: () -> Unit, onSave: (FuelEntity) -> Unit) {
    var liters by remember { mutableStateOf("") }
    var total by remember { mutableStateOf("") }
    var odometer by remember { mutableStateOf("") }
    var fullTank by remember { mutableStateOf(true) }
    val parsedLiters = number(liters)?.takeIf { it > 0 && it <= 200 }
    val parsedOdometer = odometer.trim().toIntOrNull()?.takeIf { it in 0..2_000_000 }
    val parsedTotal = number(total)
    val totalValid = total.isBlank() || (parsedTotal != null && parsedTotal in 0.0..1_000.0)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Nuovo rifornimento") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField("Litri", liters, KeyboardType.Decimal) { liters = it }
                NumberField("Chilometri totali", odometer, KeyboardType.Number) { odometer = it }
                NumberField("Costo in euro, facoltativo", total, KeyboardType.Decimal) { total = it }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = fullTank, onCheckedChange = { fullTank = it })
                    Text("Ho fatto il pieno")
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = parsedLiters != null && parsedOdometer != null && totalValid,
                onClick = {
                    onSave(
                        FuelEntity(
                            id = UUID.randomUUID().toString(),
                            filledAt = System.currentTimeMillis(),
                            liters = parsedLiters ?: return@TextButton,
                            totalEur = parsedTotal,
                            odometerKm = parsedOdometer ?: return@TextButton,
                            fullTank = fullTank,
                        ),
                    )
                },
            ) {
                Text("Salva")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annulla") } },
    )
}

@Composable
private fun NumberField(label: String, value: String, type: KeyboardType, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = type),
    )
}
