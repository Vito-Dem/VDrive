package it.vdrive.app.ui.screens

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import it.vdrive.app.AppStore
import it.vdrive.app.ClearPermit
import it.vdrive.app.DiagCodec
import it.vdrive.app.DiagProtocol
import it.vdrive.app.data.VDriveDatabase
import it.vdrive.app.diagnostics.ClearResult
import it.vdrive.app.diagnostics.DiagnosticSession
import it.vdrive.app.diagnostics.DiagnosticsStore
import it.vdrive.app.diagnostics.EcuReport
import it.vdrive.app.diagnostics.ScanProgress
import it.vdrive.app.recording.RecordingService
import it.vdrive.app.ui.EmptyMessage
import it.vdrive.app.ui.ScreenColumn
import it.vdrive.app.ui.StatusDot
import it.vdrive.app.ui.VCard
import it.vdrive.app.ui.faultDescription
import it.vdrive.app.ui.formatDay
import it.vdrive.app.ui.formatTime
import it.vdrive.app.ui.theme.VDriveColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

private const val PERMIT_VALIDITY_MS = 60_000L
private const val RECORDER_STOP_WAIT_MS = 20_000L
private const val AIRBAG = 0x58

private fun progressText(progress: ScanProgress) = when (progress) {
    is ScanProgress.Searching ->
        "Cerco centraline: indirizzo %02X di FF, trovate %d".format(progress.address, progress.found)
    is ScanProgress.Reading ->
        "Leggo gli errori della centralina %02X (%d di %d)".format(progress.address, progress.index, progress.total)
}

private fun progressFraction(progress: ScanProgress) = when (progress) {
    is ScanProgress.Searching -> progress.address / 255f * 0.8f
    is ScanProgress.Reading -> 0.8f + progress.index.toFloat() / progress.total * 0.2f
}

private fun errorText(error: Exception): String = when (error) {
    is DiagnosticSession.CancelledException -> "Scansione interrotta"
    is IllegalStateException, is IOException -> error.message ?: "Errore di collegamento"
    else -> "Errore inatteso: ${error.javaClass.simpleName}"
}

/** Ferma la registrazione, che tiene occupato l'adattatore, e aspetta che lo liberi. */
private fun stopRecorder(): Boolean {
    if (!RecordingService.isRunning()) return true
    RecordingService.requestStop()
    val deadline = SystemClock.elapsedRealtime() + RECORDER_STOP_WAIT_MS
    while (RecordingService.isRunning() && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(250)
    return !RecordingService.isRunning()
}

@Composable
fun DiagnosticsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val database = remember { VDriveDatabase.get(context) }
    val latest by remember { database.diagnostics().observeLatestScan() }.collectAsStateWithLifecycle(null)
    val clears by remember { database.diagnostics().observeClears() }.collectAsStateWithLifecycle(emptyList())
    val tripFaults by remember { database.records().observeFaults() }.collectAsStateWithLifecycle(emptyList())
    val ecus = remember(latest) { latest?.let { DiagnosticsStore.ecusFromJson(it.ecusJson) }.orEmpty() }
    val cancel = remember { AtomicBoolean(false) }
    var busy by remember { mutableStateOf<String?>(null) }
    var fraction by remember { mutableStateOf<Float?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var lastClear by remember { mutableStateOf<ClearResult?>(null) }
    var clearTarget by remember { mutableStateOf<EcuReport?>(null) }
    var finalConfirm by remember { mutableStateOf(false) }

    fun runWithAdapter(start: String, work: (DiagnosticSession) -> Unit) {
        cancel.set(false)
        error = null
        busy = start
        fraction = null
        scope.launch(Dispatchers.IO) {
            try {
                busy = "Libero il vLinker dalla registrazione…"
                check(stopRecorder()) { "Non riesco a fermare la registrazione: riprova tra poco" }
                busy = "Collegamento al vLinker…"
                DiagnosticSession.open(context).use(work)
            } catch (failure: Exception) {
                error = errorText(failure)
                AppStore.log(context, "Diagnosi non riuscita: ${failure.javaClass.simpleName}")
            } finally {
                busy = null
                fraction = null
            }
        }
    }

    fun scan() = runWithAdapter("Avvio scansione…") { session ->
        val report = session.scan(
            onProgress = { progress ->
                busy = progressText(progress)
                fraction = progressFraction(progress)
            },
            cancelled = cancel::get,
        )
        DiagnosticsStore.saveScan(context, report)
    }

    fun clear(ecu: EcuReport) {
        val permit = ClearPermit(ecu.address, System.currentTimeMillis() + PERMIT_VALIDITY_MS)
        runWithAdapter("Preparo la cancellazione…") { session ->
            busy = "Cancello gli errori di ${ecu.name}…"
            val result = session.clear(ecu, permit)
            DiagnosticsStore.saveClear(context, result)
            lastClear = result
        }
    }

    ScreenColumn("Diagnosi", onBack = onBack) {
        VCard {
            CardTitle("Centraline")
            SecondaryText(
                "Cerca le centraline sul CAN principale e ne legge gli errori. Quadro acceso; " +
                    "se c'è una registrazione in corso viene fermata.",
            )
            val running = busy
            if (running != null) {
                Text(running, style = MaterialTheme.typography.bodyMedium)
                val value = fraction
                if (value != null) {
                    LinearProgressIndicator(progress = { value }, modifier = Modifier.fillMaxWidth(), color = VDriveColors.Red)
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = VDriveColors.Red)
                }
                OutlinedButton(onClick = { cancel.set(true) }, modifier = Modifier.fillMaxWidth()) { Text("Interrompi") }
            } else {
                Button(
                    onClick = { scan() },
                    enabled = AppStore.adapterAddress(context) != null,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = VDriveColors.Red),
                ) {
                    Text(if (latest == null) "Avvia scansione" else "Ripeti scansione")
                }
            }
            error?.let { Text(it, color = VDriveColors.RedText, style = MaterialTheme.typography.bodyMedium) }
            latest?.let {
                SecondaryText("Ultima scansione: ${formatDay(it.startedAt)} alle ${formatTime(it.startedAt)} · ${ecus.size} centraline")
            }
        }

        lastClear?.let { result -> ClearOutcome(result) }

        if (latest != null && ecus.isEmpty()) {
            EmptyMessage("Nessuna centralina trovata", "Controlla che il quadro sia acceso e riprova.")
        }
        ecus.forEach { ecu ->
            EcuCard(ecu, enabled = busy == null, onClear = { clearTarget = ecu })
        }

        VCard {
            CardTitle("Limiti")
            SecondaryText(
                "I nomi delle centraline sono indicativi. Airbag e body computer della Giulietta potrebbero " +
                    "stare sul CAN lento (pin 1 e 9) e non comparire: per raggiungerli servono comandi del " +
                    "vLinker MS non ancora documentati. Se il Security Gateway blocca la cancellazione, l'app lo segnala.",
            )
        }

        if (clears.isNotEmpty()) {
            VCard {
                CardTitle("Cancellazioni")
                clears.forEach { event ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${event.ecuName} · ${formatDay(event.at)} ${formatTime(event.at)}")
                            SecondaryText(event.message)
                        }
                        StatusDot(if (event.success) "Riuscita" else "Non riuscita", if (event.success) VDriveColors.Good else VDriveColors.RedText)
                    }
                }
            }
        }

        CardTitle("Errori letti durante i viaggi")
        if (tripFaults.isEmpty()) EmptyMessage("Nessun errore", "I codici del motore letti durante i viaggi compariranno qui.")
        tripFaults.forEach { fault ->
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

    clearTarget?.let { ecu ->
        if (!finalConfirm) {
            FirstConfirmation(ecu, onCancel = { clearTarget = null }, onContinue = { finalConfirm = true })
        } else {
            AlertDialog(
                onDismissRequest = {
                    finalConfirm = false
                    clearTarget = null
                },
                title = { Text("Conferma definitiva") },
                text = {
                    Text(
                        "Invio il comando di cancellazione a ${ecu.name} (indirizzo %02X). ".format(ecu.address) +
                            "Prima controllo che il motore sia spento. L'operazione non si può annullare.",
                    )
                },
                confirmButton = {
                    Button(
                        onClick = {
                            finalConfirm = false
                            clearTarget = null
                            clear(ecu)
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = VDriveColors.Red),
                    ) { Text("Cancella ora") }
                },
                dismissButton = {
                    TextButton(onClick = {
                        finalConfirm = false
                        clearTarget = null
                    }) { Text("Annulla") }
                },
            )
        }
    }
}

@Composable
private fun EcuCard(ecu: EcuReport, enabled: Boolean, onClear: () -> Unit) {
    VCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                CardTitle(ecu.name)
                val details = listOfNotNull(
                    "Indirizzo %02X".format(ecu.address),
                    ecu.protocol?.name,
                    ecu.partNumber?.let { "ricambio $it" },
                    if (DiagCodec.probableName(ecu.address) != null) "nome indicativo" else null,
                )
                SecondaryText(details.joinToString(" · "))
            }
            when {
                ecu.error != null -> StatusDot("Non letta", VDriveColors.Warning)
                ecu.faults.isEmpty() -> StatusDot("Nessun errore", VDriveColors.Good)
                else -> StatusDot("${ecu.faults.size} errori", VDriveColors.RedText)
            }
        }
        ecu.error?.let { SecondaryText(it) }
        val protocol = ecu.protocol ?: DiagProtocol.UDS
        ecu.faults.forEach { fault ->
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(fault.fullCode, style = MaterialTheme.typography.titleSmall)
                val states = DiagCodec.describeStatus(protocol, fault.status).joinToString(", ")
                SecondaryText(listOf(faultDescription(fault.code), states).filter { it.isNotEmpty() }.joinToString(" · "))
            }
        }
        if (ecu.faults.isNotEmpty() && ecu.protocol != null) {
            OutlinedButton(onClick = onClear, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
                Text("Cancella errori")
            }
        }
    }
}

@Composable
private fun FirstConfirmation(ecu: EcuReport, onCancel: () -> Unit, onContinue: () -> Unit) {
    var understood by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Cancellare gli errori di ${ecu.name}?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(ecu.faults.joinToString(", ") { it.fullCode }, style = MaterialTheme.typography.titleSmall)
                Text("Cancellare non ripara il guasto: se il problema c'è ancora, l'errore e la spia tornano.")
                Text("Serve il motore spento con il quadro acceso. Se il motore gira, l'app non cancella.")
                if (ecu.address == AIRBAG || ecu.faults.any { it.code.startsWith("B") }) {
                    Text(
                        "Con un guasto all'airbag ancora presente, l'airbag potrebbe non funzionare. " +
                            "Fai controllare l'impianto prima di cancellare.",
                        color = VDriveColors.RedText,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = understood, onCheckedChange = { understood = it })
                    Text("Ho capito")
                }
            }
        },
        confirmButton = { Button(onClick = onContinue, enabled = understood) { Text("Continua") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Annulla") } },
    )
}

@Composable
private fun ClearOutcome(result: ClearResult) {
    VCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { CardTitle("Cancellazione: ${result.ecu.name}") }
            StatusDot(if (result.success) "Riuscita" else "Non riuscita", if (result.success) VDriveColors.Good else VDriveColors.RedText)
        }
        Text(result.message)
        result.after?.takeIf { it.isNotEmpty() }?.let { remaining ->
            SecondaryText("Ancora presenti: ${remaining.joinToString(", ") { it.fullCode }}")
        }
        SecondaryText("Ripeti la scansione per aggiornare l'elenco delle centraline.")
    }
}
