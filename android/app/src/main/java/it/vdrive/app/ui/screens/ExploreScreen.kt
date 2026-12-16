package it.vdrive.app.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import it.vdrive.app.AppStore
import it.vdrive.app.CanBus
import it.vdrive.app.DiagCodec
import it.vdrive.app.ExploreCodec
import it.vdrive.app.data.ExplorationEntity
import it.vdrive.app.data.ExplorationEntryEntity
import it.vdrive.app.data.VDriveDatabase
import it.vdrive.app.diagnostics.DiagnosticSession
import it.vdrive.app.diagnostics.ExploreStore
import it.vdrive.app.diagnostics.ScanProgress
import it.vdrive.app.ui.ScreenColumn
import it.vdrive.app.ui.StatusDot
import it.vdrive.app.ui.VCard
import it.vdrive.app.ui.formatDay
import it.vdrive.app.ui.formatTime
import it.vdrive.app.ui.theme.VDriveColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

// Sotto questa tensione la scansione completa si ferma: con il quadro acceso a lungo la batteria si scarica.
private const val MIN_BATTERY_V = 12.1
private const val SHOWN_PER_ECU = 60

private val SERVICE_TITLES = mapOf(
    0x01 to "Dati attuali (OBD 01)",
    0x02 to "Freeze frame (OBD 02)",
    0x06 to "Test di bordo (OBD 06)",
    0x09 to "Informazioni veicolo (OBD 09)",
    0x22 to "Identificativi UDS (22)",
    0x21 to "Dati locali KWP2000 (21)",
    0x1A to "Identificazione KWP2000 (1A)",
)

private fun ecuLabel(address: Int) = DiagCodec.probableName(address)?.let { "$it (%02X)".format(address) } ?: "Centralina %02X".format(address)

private fun minutes(seconds: Long) = if (seconds < 120) "$seconds s" else "${seconds / 60} min"

@Composable
fun ExploreScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dao = remember { VDriveDatabase.get(context).explorations() }
    val explorations by remember { dao.observeExplorations() }.collectAsStateWithLifecycle(emptyList())
    var selectedId by remember { mutableStateOf<String?>(null) }
    val selected = explorations.firstOrNull { it.id == selectedId } ?: explorations.firstOrNull()
    val entries by remember(selected?.id) { selected?.let { dao.observeEntries(it.id) } ?: kotlinx.coroutines.flow.flowOf(emptyList()) }
        .collectAsStateWithLifecycle(emptyList())
    val lastQuick = explorations.firstOrNull { it.kind == ExploreStore.QUICK && it.finishedAt != null }
    val quickEcus by remember(lastQuick?.id) {
        lastQuick?.let { dao.observeEntries(it.id) } ?: kotlinx.coroutines.flow.flowOf(emptyList())
    }.collectAsStateWithLifecycle(emptyList())
    val runner = rememberAdapterRunner()
    var message by remember { mutableStateOf<String?>(null) }
    var probeLines by remember { mutableStateOf<List<String>>(emptyList()) }

    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val id = selected?.id
        if (uri != null && id != null) {
            scope.launch(Dispatchers.IO) {
                message = try {
                    ExploreStore.export(context, id, uri)
                    "File salvato"
                } catch (error: Exception) {
                    "Salvataggio non riuscito"
                }
            }
        }
    }

    fun quick() = runner.run("Collegamento al vLinker…") { session ->
        var exploration = ExploreStore.start(context, ExploreStore.QUICK, null, session.voltage(), null)
        selectedId = exploration.id
        // Prima i dati OBD di legge del motore, con il protocollo che l'auto usa davvero.
        val obd = session.exploreObd(onStep = { runner.busy = it }, cancelled = runner.cancel::get)
        ExploreStore.addEntries(context, exploration.id, obd)
        val ecus = session.discover(
            onProgress = { progress ->
                if (progress is ScanProgress.Searching) {
                    runner.busy = "Cerco centraline: %02X di FF, trovate %d".format(progress.address, progress.found)
                    runner.fraction = progress.address / 255f * 0.3f
                }
            },
            cancelled = runner.cancel::get,
        )
        var total = obd.size
        ecus.forEachIndexed { index, ecu ->
            val found = session.exploreEcu(ecu, onStep = { runner.busy = it }, cancelled = runner.cancel::get)
            ExploreStore.addEntries(context, exploration.id, found)
            total += found.size
            runner.fraction = 0.3f + 0.7f * (index + 1) / ecus.size
        }
        var bodyEcus = emptyList<Int>()
        if (AppStore.includeBodyCan(context)) {
            // Sul CAN lento solo le centraline che non rispondono già su quello principale.
            bodyEcus = session.discover(
                onProgress = { progress ->
                    if (progress is ScanProgress.Searching) {
                        runner.busy = "CAN lento: cerco centraline, %02X di FF, trovate %d".format(progress.address, progress.found)
                    }
                },
                cancelled = runner.cancel::get,
                bus = CanBus.BODY,
            ) - ecus.toSet()
            bodyEcus.forEach { ecu ->
                val found = session.exploreEcu(ecu, onStep = { runner.busy = it }, cancelled = runner.cancel::get, bus = CanBus.BODY)
                ExploreStore.addEntries(context, exploration.id, found)
                total += found.size
            }
        }
        val count = ecus.size + bodyEcus.size
        exploration = exploration.copy(
            finishedAt = System.currentTimeMillis(),
            message = "$count centraline${if (bodyEcus.isNotEmpty()) " (${bodyEcus.size} sul CAN lento)" else ""}, $total dati",
        )
        ExploreStore.update(context, exploration)
    }

    fun full(ecu: Int) = runner.run("Collegamento al vLinker…") { session ->
        val resumable = explorations.firstOrNull {
            it.kind == ExploreStore.FULL && it.ecuAddress == ecu && it.finishedAt == null && it.nextIdentifier != null
        }
        var exploration = resumable ?: ExploreStore.start(context, ExploreStore.FULL, ecu, session.voltage(), 0)
        selectedId = exploration.id
        try {
            val next = session.exploreDids(
                ecu = ecu,
                from = exploration.nextIdentifier ?: 0,
                minVoltage = MIN_BATTERY_V,
                onBlock = { block, nextId ->
                    ExploreStore.addEntries(context, exploration.id, block)
                    exploration = exploration.copy(nextIdentifier = nextId)
                    ExploreStore.update(context, exploration)
                    val remaining = ExploreCodec.FULL_SCAN_LAST + 1 - nextId
                    runner.fraction = nextId / 65536f
                    runner.busy = "${ecuLabel(ecu)}: identificativo %04X, mancano circa %s".format(
                        nextId, minutes(ExploreCodec.fullScanSeconds(remaining)),
                    )
                },
                cancelled = runner.cancel::get,
            )
            exploration = if (next == null) {
                exploration.copy(finishedAt = System.currentTimeMillis(), nextIdentifier = null, message = "Completata")
            } else {
                exploration.copy(message = "Interrotta a %04X: puoi riprendere".format(next))
            }
        } catch (error: DiagnosticSession.LowBatteryException) {
            exploration = exploration.copy(message = "Fermata per batteria bassa: puoi riprendere")
            throw error
        } finally {
            ExploreStore.update(context, exploration)
        }
    }

    ScreenColumn("Esplora dati", onBack = onBack) {
        VCard {
            CardTitle("Tutto ciò che la Giulietta risponde")
            SecondaryText(
                "Chiede a ogni centralina sul CAN principale tutti i dati che espone: PID OBD supportati, " +
                    "freeze frame, test di bordo (utili per il P0130), informazioni veicolo e identificazione. " +
                    "Solo richieste di lettura. Quadro acceso; l'eventuale registrazione viene fermata.",
            )
            AdapterProgress(runner)
            if (runner.busy == null) {
                Button(
                    onClick = { quick() },
                    enabled = AppStore.adapterAddress(context) != null,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = VDriveColors.Red),
                ) { Text("Esplorazione rapida (pochi minuti)") }
                BodyCanSwitch()
            }
            (runner.error ?: message)?.let { Text(it, color = VDriveColors.Warning, style = MaterialTheme.typography.bodyMedium) }
        }

        val quickAddresses = quickEcus.map { it.ecuAddress }.distinct()
        VCard {
            CardTitle("CAN lento (prova sperimentale)")
            SecondaryText(
                "Cerca il bus di body computer e airbag (pin 1 e 9, 50 kbit/s) solo ascoltando: " +
                    "il vLinker non trasmette nulla sul bus. Quadro acceso e motore spento. " +
                    "Alla fine l'adattatore torna alle impostazioni normali.",
            )
            if (runner.busy == null) {
                OutlinedButton(
                    onClick = {
                        probeLines = emptyList()
                        runner.run("Collegamento al vLinker…") { session ->
                            runner.busy = "Provo i canali del vLinker…"
                            session.probeSlowCan(
                                report = { line -> probeLines = probeLines + line },
                                cancelled = runner.cancel::get,
                            )
                        }
                    },
                    enabled = AppStore.adapterAddress(context) != null,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Prova CAN lento") }
            }
            if (probeLines.isNotEmpty()) {
                Text(
                    probeLines.joinToString("\n"),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    color = VDriveColors.TextSecondary,
                )
                SecondaryText("Il risultato è anche nel log: Impostazioni → Prova connessione → Condividi log.")
            }
        }

        if (lastQuick != null && runner.busy == null) {
            VCard {
                CardTitle("Scansione completa degli identificativi")
                SecondaryText(
                    "Prova tutti i 65.536 identificativi UDS di una centralina: è lì che stanno i dati Alfa, " +
                        "come filtro antiparticolato e degrado olio. Dura a lungo: si può interrompere e riprendere, " +
                        "e si ferma da sola se la batteria scende sotto %.1f V. Meglio a motore acceso.".format(MIN_BATTERY_V),
                )
                quickAddresses.forEach { ecu ->
                    val partial = explorations.firstOrNull {
                        it.kind == ExploreStore.FULL && it.ecuAddress == ecu && it.finishedAt == null && it.nextIdentifier != null
                    }
                    val from = partial?.nextIdentifier ?: 0
                    val estimate = minutes(ExploreCodec.fullScanSeconds(ExploreCodec.FULL_SCAN_LAST + 1 - from))
                    OutlinedButton(onClick = { full(ecu) }, modifier = Modifier.fillMaxWidth()) {
                        Text(if (partial != null) "Riprendi ${ecuLabel(ecu)} da %04X (circa $estimate)".format(from) else "${ecuLabel(ecu)} (circa $estimate)")
                    }
                }
            }
        }

        if (explorations.isNotEmpty()) {
            VCard {
                CardTitle("Esplorazioni")
                explorations.take(10).forEach { exploration ->
                    ExplorationRow(exploration, selected = exploration.id == selected?.id, onSelect = { selectedId = exploration.id })
                }
            }
        }

        if (selected != null) {
            VCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        CardTitle("${entries.size} dati letti")
                        SecondaryText("${selected.kind} · ${formatDay(selected.startedAt)} ${formatTime(selected.startedAt)}")
                    }
                    OutlinedButton(onClick = { saver.launch("vdrive-esplorazione-${selected.startedAt}.json") }) { Text("Salva file") }
                }
                SecondaryText("Il file e il server contengono tutti i dati; qui ne vedi i primi $SHOWN_PER_ECU per centralina.")
            }
            entries.groupBy { it.ecuAddress }.forEach { (ecu, list) -> EcuEntries(ecu, list) }
        }
    }
}

@Composable
private fun ExplorationRow(exploration: ExplorationEntity, selected: Boolean, onSelect: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            val target = exploration.ecuAddress?.let { " · ${ecuLabel(it)}" }.orEmpty()
            Text("${formatDay(exploration.startedAt)} ${formatTime(exploration.startedAt)} · ${exploration.kind}$target")
            exploration.message?.let { SecondaryText(it) }
        }
        when {
            exploration.finishedAt != null -> StatusDot("Conclusa", VDriveColors.Good)
            exploration.nextIdentifier != null -> StatusDot("Da riprendere", VDriveColors.Warning)
            else -> StatusDot("Incompleta", VDriveColors.Warning)
        }
        OutlinedButton(onClick = onSelect, enabled = !selected) { Text(if (selected) "Aperta" else "Apri") }
    }
}

@Composable
private fun EcuEntries(ecu: Int, entries: List<ExplorationEntryEntity>) {
    VCard {
        CardTitle(ecuLabel(ecu))
        val counts = entries.groupingBy { it.service }.eachCount()
        SecondaryText(counts.entries.joinToString(" · ") { (service, count) -> "${SERVICE_TITLES[service] ?: "%02X".format(service)}: $count" })
        entries.take(SHOWN_PER_ECU).forEach { entry ->
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(ExploreCodec.name(entry.service, entry.identifier), style = MaterialTheme.typography.bodyMedium)
                Text(
                    entry.decoded ?: entry.raw.ifEmpty { "(vuoto)" },
                    fontFamily = if (entry.decoded == null) FontFamily.Monospace else FontFamily.Default,
                    fontSize = 12.sp,
                    color = VDriveColors.TextSecondary,
                )
            }
        }
        if (entries.size > SHOWN_PER_ECU) SecondaryText("Altri ${entries.size - SHOWN_PER_ECU} nel file")
    }
}
