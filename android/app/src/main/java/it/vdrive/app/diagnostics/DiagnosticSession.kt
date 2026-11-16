package it.vdrive.app.diagnostics

import android.content.Context
import android.os.SystemClock
import it.vdrive.app.AppStore
import it.vdrive.app.CanBus
import it.vdrive.app.ClearPermit
import it.vdrive.app.DiagCodec
import it.vdrive.app.DiagProtocol
import it.vdrive.app.EcuFault
import it.vdrive.app.ExploreCodec
import it.vdrive.app.ExploreEntry
import it.vdrive.app.ObdCodec
import it.vdrive.app.ProbeCodec
import it.vdrive.app.recording.AdapterLink
import it.vdrive.app.recording.ElmConnection
import it.vdrive.app.recording.RecordingService
import java.io.Closeable
import java.io.IOException
import java.util.UUID

data class EcuReport(
    val address: Int,
    val protocol: DiagProtocol?,
    val partNumber: String? = null,
    val software: String? = null,
    val faults: List<EcuFault> = emptyList(),
    val error: String? = null,
    val bus: CanBus = CanBus.MAIN,
) {
    val name: String get() = DiagCodec.probableName(address) ?: "Centralina %02X".format(address)
}

data class ScanReport(
    val id: String,
    val startedAt: Long,
    val finishedAt: Long,
    val voltageV: Double?,
    val ecus: List<EcuReport>,
)

data class ClearResult(
    val id: String,
    val at: Long,
    val ecu: EcuReport,
    val success: Boolean,
    val message: String,
    val before: List<EcuFault>,
    val after: List<EcuFault>?,
)

sealed interface ScanProgress {
    data class Searching(val address: Int, val found: Int, val bus: CanBus = CanBus.MAIN) : ScanProgress
    data class Reading(val address: Int, val index: Int, val total: Int) : ScanProgress
}

/**
 * Sessione diagnostica sul CAN ad alta velocità (pin 6 e 14). Usa l'adattatore in esclusiva:
 * la registrazione deve essere ferma e non può ripartire finché la sessione è aperta.
 */
class DiagnosticSession private constructor(
    private val context: Context,
    private val connection: ElmConnection,
) : Closeable {

    private fun log(message: String) = AppStore.log(context, "Diagnosi: $message")

    /** Configurazione attiva dell'adattatore: un bus FCA oppure l'OBD di legge a protocollo automatico. */
    private var mode: Any? = null
    private val obdMode = "OBD"

    private fun reset() {
        connection.send("ATZ", RESET_TIMEOUT_MS)
        listOf("ATE0", "ATL0", "ATS0", "ATH0").forEach { connection.send(it) }
    }

    /** Passa a un bus ripartendo da zero: nessuna impostazione dell'altro bus resta attiva. */
    private fun use(bus: CanBus) {
        if (mode == bus) return
        reset()
        bus.setup.forEach { connection.send(it) }
        connection.send(DISCOVERY_TIMEOUT)
        mode = bus
    }

    /**
     * OBD di legge, come la registrazione dei viaggi: protocollo automatico e intestazioni standard.
     * Il motore della Giulietta non risponde ai servizi OBD sull'indirizzo diagnostico a 29 bit.
     */
    private fun useObd() {
        if (mode == obdMode) return
        reset()
        connection.send("ATSP0")
        mode = obdMode
    }

    private fun prepare() = use(CanBus.MAIN)

    fun voltage(): Double? = ObdCodec.parseVoltage(connection.send("ATRV"))

    /** Centraline che rispondono al TesterPresent sul bus indicato. */
    fun discover(onProgress: (ScanProgress) -> Unit, cancelled: () -> Boolean, bus: CanBus = CanBus.MAIN): List<Int> {
        use(bus)
        val found = sortedSetOf<Int>()
        connection.send("ATH1")
        connection.send(DISCOVERY_TIMEOUT)
        connection.send("ATCF18DAF100")
        connection.send("ATCM1FFFFF00")
        for (address in 0x00..0xFF) {
            if (cancelled()) throw CancelledException()
            if (address == DiagCodec.TESTER) continue
            onProgress(ScanProgress.Searching(address, found.size, bus))
            connection.send("ATSHDA%02XF1".format(address))
            found += DiagCodec.respondingAddresses(connection.send("3E00", PROBE_TIMEOUT_MS))
        }
        connection.send("ATAR")
        connection.send("ATH0")
        log("${bus.label}, centraline trovate: ${found.joinToString(" ") { "%02X".format(it) }}")
        return found.toList()
    }

    fun scan(onProgress: (ScanProgress) -> Unit, cancelled: () -> Boolean, includeBody: Boolean = false): ScanReport {
        val startedAt = System.currentTimeMillis()
        val voltage = voltage()
        val reports = readBus(CanBus.MAIN, emptySet(), onProgress, cancelled).toMutableList()
        if (includeBody) {
            // Il body computer risponde su entrambi i bus: sul CAN lento si leggono solo le altre centraline.
            reports += readBus(CanBus.BODY, reports.map { it.address }.toSet(), onProgress, cancelled)
        }
        return ScanReport(UUID.randomUUID().toString(), startedAt, System.currentTimeMillis(), voltage, reports)
    }

    private fun readBus(
        bus: CanBus,
        skip: Set<Int>,
        onProgress: (ScanProgress) -> Unit,
        cancelled: () -> Boolean,
    ): List<EcuReport> {
        val found = discover(onProgress, cancelled, bus) - skip
        connection.send("ATH0")
        connection.send(READ_TIMEOUT)
        val reports = found.mapIndexed { index, address ->
            if (cancelled()) throw CancelledException()
            onProgress(ScanProgress.Reading(address, index + 1, found.size))
            readEcu(address, bus)
        }
        connection.send("ATAR")
        return reports
    }

    private fun select(address: Int) {
        connection.send("ATCRA18DAF1%02X".format(address))
        connection.send("ATFCSH18DA%02XF1".format(address))
        connection.send("ATFCSD300000")
        connection.send("ATFCSM1")
        connection.send("ATSHDA%02XF1".format(address))
    }

    private fun readFaults(): Pair<DiagProtocol, List<EcuFault>>? {
        val uds = DiagCodec.payload(connection.send("1902FF", READ_COMMAND_TIMEOUT_MS))
        DiagCodec.parseUdsFaults(uds)?.let { return DiagProtocol.UDS to it }
        val kwp = DiagCodec.payload(connection.send("1800FF00", READ_COMMAND_TIMEOUT_MS))
        DiagCodec.parseKwpFaults(kwp)?.let { return DiagProtocol.KWP to it }
        return null
    }

    private fun readEcu(address: Int, bus: CanBus): EcuReport {
        select(address)
        // Una centralina lenta o muta non deve fermare la lettura delle altre.
        val result = try {
            readFaults()
        } catch (error: IOException) {
            null
        } ?: return EcuReport(address, protocol = null, error = "La centralina risponde ma non fornisce gli errori", bus = bus)
        val (protocol, faults) = result
        val identity = if (protocol == DiagProtocol.UDS) {
            readIdentifier(0xF187) to readIdentifier(0xF195)
        } else {
            null to null
        }
        log("%02X %s: %d errori".format(address, protocol, faults.size))
        return EcuReport(address, protocol, identity.first, identity.second, faults, bus = bus)
    }

    private fun readIdentifier(identifier: Int): String? = try {
        DiagCodec.parseIdentifier(DiagCodec.payload(connection.send("22%04X".format(identifier))), identifier)
    } catch (error: IOException) {
        null
    }

    /* ---------- esplorazione dei dati ---------- */

    /** Una lettura: risposta positiva come voce, negativa o assente come null. */
    private fun read(ecu: Int, service: Int, id: Int, command: String, timeoutMs: Long = READ_COMMAND_TIMEOUT_MS): ExploreEntry? {
        val bytes = try {
            DiagCodec.payload(connection.send(command, timeoutMs))
        } catch (error: IOException) {
            null
        }
        val data = ExploreCodec.positiveData(bytes, service, id) ?: return null
        return ExploreEntry(ecu, service, id, ExploreCodec.hex(data), ExploreCodec.decode(service, id, data))
    }

    /** Identificativi supportati di un servizio OBD, seguendo le bitmap 00, 20, 40... */
    private fun supported(ecu: Int, service: Int): List<Int> {
        val result = sortedSetOf<Int>()
        var base = 0x00
        while (base <= 0xE0) {
            val raw = try {
                connection.send(ExploreCodec.obdRequest(service, base), READ_COMMAND_TIMEOUT_MS)
            } catch (error: IOException) {
                break
            }
            val ids = ExploreCodec.parseSupport(DiagCodec.payload(raw), service, base)
            if (ids.isEmpty()) break
            result += ids.filterNot(ExploreCodec::isSupportPid)
            if (base + 0x20 !in ids) break
            base += 0x20
        }
        return result.toList()
    }

    /**
     * Esplorazione rapida di una centralina: tutti i PID OBD supportati, freeze frame, risultati dei
     * test di bordo, informazioni veicolo, identificazione UDS e, per le centraline KWP2000, i dati locali.
     */
    /**
     * Servizi OBD di legge del motore (dati attuali, freeze frame, test di bordo, informazioni veicolo),
     * con il protocollo che l'auto usa davvero: lo stesso rilevamento automatico della registrazione.
     */
    fun exploreObd(onStep: (String) -> Unit, cancelled: () -> Boolean): List<ExploreEntry> {
        useObd()
        onStep("Motore: rilevo il protocollo OBD")
        connection.send("0100", OBD_SEARCH_TIMEOUT_MS)
        val protocol = ObdCodec.cleanLines(connection.send("ATDPN")).firstOrNull().orEmpty().removePrefix("A")
        log("esplorazione OBD: protocollo $protocol")
        // Solo le risposte del motore: 7E8 sul CAN a 11 bit, 18DAF110 su quello a 29 bit.
        when (protocol) {
            "6", "8" -> connection.send("ATCRA7E8")
            "7", "9" -> connection.send("ATCRA18DAF110")
        }
        connection.send(READ_TIMEOUT)
        val entries = mutableListOf<ExploreEntry>()
        for ((service, title) in listOf(0x01 to "dati attuali", 0x02 to "freeze frame", 0x06 to "test di bordo", 0x09 to "informazioni")) {
            if (cancelled()) throw CancelledException()
            onStep("Motore: $title")
            supported(ENGINE, service).forEach { id ->
                read(ENGINE, service, id, ExploreCodec.obdRequest(service, id))?.let(entries::add)
            }
        }
        log("esplorazione OBD: %d dati".format(entries.size))
        return entries
    }

    fun exploreEcu(ecu: Int, onStep: (String) -> Unit, cancelled: () -> Boolean, bus: CanBus = CanBus.MAIN): List<ExploreEntry> {
        use(bus)
        // Circa 200 ms per frame: una centralina che non risponde a una richiesta costa poco.
        connection.send(PROBE_READ_TIMEOUT)
        select(ecu)
        val entries = mutableListOf<ExploreEntry>()
        val label = (DiagCodec.probableName(ecu) ?: "centralina %02X".format(ecu)) +
            if (bus == CanBus.BODY) " (CAN lento)" else ""
        onStep("$label: identificazione")
        for (did in ExploreCodec.IDENTIFICATION_RANGE) {
            if (cancelled()) throw CancelledException()
            read(ecu, 0x22, did, ExploreCodec.didRequest(did))?.let(entries::add)
        }
        val udsAnswered = entries.any { it.service == 0x22 }
        if (!udsAnswered) {
            onStep("$label: dati KWP2000")
            for (id in 0x80..0x9F) read(ecu, 0x1A, id, ExploreCodec.kwpRequest(0x1A, id))?.let(entries::add)
            for (id in 0x00..0xFF) {
                if (cancelled()) throw CancelledException()
                read(ecu, 0x21, id, ExploreCodec.kwpRequest(0x21, id))?.let(entries::add)
            }
        }
        log("esplorazione %02X: %d dati".format(ecu, entries.size))
        return entries
    }

    /**
     * Scansione completa degli identificativi UDS di una centralina, da [from] in poi. Salva a blocchi
     * con [onBlock] e si ferma se la batteria scende sotto [minVoltage]. Restituisce il prossimo da leggere,
     * oppure null quando ha finito.
     */
    fun exploreDids(
        ecu: Int,
        from: Int,
        minVoltage: Double,
        onBlock: (entries: List<ExploreEntry>, next: Int) -> Unit,
        cancelled: () -> Boolean,
    ): Int? {
        use(CanBus.MAIN)
        connection.send(FAST_TIMEOUT)
        select(ecu)
        var did = from
        while (did <= ExploreCodec.FULL_SCAN_LAST) {
            if (cancelled()) return did
            val battery = voltage()
            if (battery != null && battery < minVoltage) throw LowBatteryException(battery)
            val blockEnd = minOf(did + BLOCK_SIZE - 1, ExploreCodec.FULL_SCAN_LAST)
            val block = (did..blockEnd).mapNotNull { id ->
                read(ecu, 0x22, id, ExploreCodec.didRequest(id), FAST_COMMAND_TIMEOUT_MS)
            }
            did = blockEnd + 1
            onBlock(block, did)
        }
        return null
    }

    class LowBatteryException(val voltage: Double) : IOException("Batteria a %.1f V".format(voltage))

    /**
     * True o false dai giri del motore; null se la centralina non li fornisce. La tensione non basta:
     * sulla Giulietta la ricarica intelligente tiene la batteria a 12,2–12,8 V anche a motore acceso.
     */
    private fun engineRunning(): Boolean? {
        useObd()
        return ObdCodec.parseRpm(connection.send("010C", OBD_SEARCH_TIMEOUT_MS))?.let { it > 0 }
    }

    /**
     * Cancella gli errori di una centralina. Serve il permesso creato dopo la doppia conferma:
     * senza, l'adattatore rifiuta i comandi di cancellazione.
     */
    fun clear(ecu: EcuReport, permit: ClearPermit): ClearResult {
        require(permit.address == ecu.address) { "Permesso per un'altra centralina" }
        val id = UUID.randomUUID().toString()
        val at = System.currentTimeMillis()
        fun result(success: Boolean, message: String, before: List<EcuFault>, after: List<EcuFault>?) =
            ClearResult(id, at, ecu, success, message, before, after).also {
                log("cancellazione %02X: %s".format(ecu.address, message))
            }

        connection.send("ATH0")
        connection.send(READ_TIMEOUT)
        when (engineRunning()) {
            true -> return result(false, "Il motore è acceso: spegnilo e lascia il quadro acceso", ecu.faults, null)
            null -> return result(false, "Non riesco a capire se il motore è spento: nessuna cancellazione", ecu.faults, null)
            false -> Unit
        }

        use(ecu.bus)
        connection.send("ATH0")
        connection.send(READ_TIMEOUT)
        select(ecu.address)
        val (protocol, before) = readFaults()
            ?: return result(false, "La centralina non risponde più", ecu.faults, null)
        if (before.isEmpty()) return result(true, "Nessun errore da cancellare", before, before)

        val command = if (protocol == DiagProtocol.UDS) "14FFFFFF" else "14FF00"
        var reply = DiagCodec.payload(connection.send(command, CLEAR_TIMEOUT_MS, permit))
        val refused = DiagCodec.negativeCode(reply, 0x14)
        if (!DiagCodec.isClearAccepted(reply) && protocol == DiagProtocol.UDS && refused in SESSION_REFUSALS) {
            // Alcune centraline accettano la cancellazione solo nella sessione estesa.
            connection.send("1003", READ_COMMAND_TIMEOUT_MS, permit)
            reply = DiagCodec.payload(connection.send(command, CLEAR_TIMEOUT_MS, permit))
            connection.send("1001", READ_COMMAND_TIMEOUT_MS)
        }
        val after = readFaults()?.second
        return when {
            DiagCodec.isClearAccepted(reply) && after.isNullOrEmpty() -> result(true, "Errori cancellati", before, after)
            DiagCodec.isClearAccepted(reply) -> result(true, "Cancellati, ma alcuni errori sono tornati: il guasto è ancora presente", before, after)
            else -> result(false, refusalMessage(DiagCodec.negativeCode(reply, 0x14)), before, after)
        }
    }

    private fun refusalMessage(code: Int?): String = when (code) {
        null -> "Nessuna risposta alla cancellazione"
        0x22 -> "La centralina rifiuta: condizioni non corrette (motore, velocità o tensione)"
        0x33 -> "La centralina richiede un accesso protetto: probabilmente il Security Gateway"
        0x11, 0x7F -> "La centralina non permette la cancellazione da qui"
        else -> "Cancellazione rifiutata (codice %02X)".format(code)
    }

    override fun close() {
        try {
            connection.close()
        } finally {
            AdapterLink.diagnosticsActive.set(false)
        }
    }

    /* ---------- prova del CAN lento ---------- */

    /**
     * Cerca il CAN lento della Giulietta senza trasmettere: prova i preset accettati dal vLinker,
     * a 50 kbit/s, in ascolto silenzioso (STCMM 0, nessun ACK), prima normalmente e poi con
     * l'interruttore FCAN. Alla fine rimette sempre l'adattatore com'era.
     */
    fun probeSlowCan(report: (String) -> Unit, cancelled: () -> Boolean) {
        fun ask(command: String): String {
            val raw = try {
                connection.send(command, PROBE_COMMAND_TIMEOUT_MS)
            } catch (error: IOException) {
                "(nessuna risposta)"
            }
            val text = ObdCodec.cleanLines(raw).joinToString(" ").ifEmpty { "(vuoto)" }
            report("$command → $text")
            log("CAN lento: $command → $text")
            return raw
        }

        try {
            ask("ATI")
            ask("STI")
            ask("STDI")
            val supported = ProbeCodec.CANDIDATE_PRESETS.filter { preset ->
                if (cancelled()) throw CancelledException()
                runCatching { ProbeCodec.accepted(connection.send("STP $preset", PROBE_COMMAND_TIMEOUT_MS)) }
                    .getOrDefault(false)
            }
            report("Preset accettati: ${supported.joinToString(" ").ifEmpty { "nessuno" }}")
            log("CAN lento: preset accettati ${supported.joinToString(" ")}")
            val presets = ProbeCodec.listenPresets(supported)
            if (presets.isEmpty()) {
                report("Nessun canale oltre a quello principale: mi fermo")
                return
            }
            ask("ATH1")
            for (fcan in listOf(false, true)) {
                if (fcan && !ProbeCodec.accepted(ask("VTSWGP FCAN1"))) {
                    report("L'interruttore FCAN non è accettato: fine della prova")
                    break
                }
                for (preset in presets) {
                    if (cancelled()) throw CancelledException()
                    val label = "preset $preset${if (fcan) " con FCAN" else ""}"
                    if (!ProbeCodec.accepted(ask("STP $preset")) || !ProbeCodec.accepted(ask("STPBR ${ProbeCodec.SLOW_CAN_BAUD}"))) {
                        report("$label: non configurabile")
                        continue
                    }
                    // Senza ascolto silenzioso l'adattatore confermerebbe i frame: alla velocità sbagliata
                    // disturberebbe il bus. In quel caso non si ascolta affatto.
                    if (!ProbeCodec.accepted(ask("STCMM 0"))) {
                        report("$label: ascolto silenzioso non supportato, salto")
                        continue
                    }
                    val capture = ProbeCodec.parseCapture(connection.monitor("STMA", LISTEN_MS))
                    val summary = "$label: ${capture.frames} frame, ${capture.identifiers.size} identificativi, ${capture.errors} errori"
                    report(summary)
                    log("CAN lento: $summary ${capture.samples.joinToString(" ")}")
                    capture.samples.forEach { report("   $it") }
                }
            }
        } finally {
            // Sempre: l'interruttore torna spento e l'adattatore riparte dalle impostazioni normali.
            runCatching { ask("VTSWGP FCAN0") }
            runCatching { ask("ATZ") }
            mode = null
        }
    }

    class CancelledException : IOException("Scansione interrotta")

    companion object {
        private const val ENGINE = 0x10
        private const val RESET_TIMEOUT_MS = 5_000L
        private const val PROBE_TIMEOUT_MS = 2_000L
        private const val READ_COMMAND_TIMEOUT_MS = 8_000L
        private const val CLEAR_TIMEOUT_MS = 15_000L
        private const val CONNECT_WINDOW_MS = 20_000L
        private const val CONNECT_RETRY_MS = 3_000L
        // Attesa per frame: circa 100 ms nella ricerca, circa 1 s nelle letture.
        private const val DISCOVERY_TIMEOUT = "ATST19"
        private const val READ_TIMEOUT = "ATSTFF"
        // Scansione completa: le centraline rispondono "non supportato" in pochi millisecondi.
        private const val FAST_TIMEOUT = "ATST0C"
        private const val PROBE_READ_TIMEOUT = "ATST32"
        private const val FAST_COMMAND_TIMEOUT_MS = 2_000L
        private const val BLOCK_SIZE = 256
        private const val PROBE_COMMAND_TIMEOUT_MS = 2_000L
        private const val LISTEN_MS = 3_000L
        // Il primo comando OBD con protocollo automatico prova i protocolli uno dopo l'altro.
        private const val OBD_SEARCH_TIMEOUT_MS = 15_000L
        // Sessione non adatta o condizioni non corrette: si riprova nella sessione estesa.
        private val SESSION_REFUSALS = setOf(0x22, 0x7E, 0x7F)

        private const val RECORDER_STOP_WAIT_MS = 20_000L

        /** Ferma la registrazione, che tiene occupato il vLinker, e apre la sessione. */
        fun openStoppingRecorder(context: Context): DiagnosticSession {
            if (RecordingService.isRunning()) {
                RecordingService.requestStop()
                val deadline = SystemClock.elapsedRealtime() + RECORDER_STOP_WAIT_MS
                while (RecordingService.isRunning() && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(250)
                check(!RecordingService.isRunning()) { "Non riesco a fermare la registrazione: riprova tra poco" }
            }
            return open(context)
        }

        /** Apre la sessione: fallisce se la registrazione è attiva o il vLinker non risponde. */
        fun open(context: Context): DiagnosticSession {
            check(!RecordingService.isRunning()) { "La registrazione è in corso" }
            check(AdapterLink.diagnosticsActive.compareAndSet(false, true)) { "Una diagnosi è già in corso" }
            try {
                val socket = AdapterLink.connect(context, CONNECT_WINDOW_MS, CONNECT_RETRY_MS) { false }
                    ?: throw IOException("vLinker non raggiunto: quadro acceso e Bluetooth attivo?")
                val connection = ElmConnection(socket)
                return DiagnosticSession(context, connection).also {
                    try {
                        it.prepare()
                    } catch (error: Exception) {
                        it.close()
                        throw error
                    }
                }
            } catch (error: Exception) {
                AdapterLink.diagnosticsActive.set(false)
                throw error
            }
        }
    }
}
