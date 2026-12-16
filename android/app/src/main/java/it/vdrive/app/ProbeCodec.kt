package it.vdrive.app

/**
 * Prova sperimentale del CAN lento della Giulietta (B-CAN, 50 kbit/s, pin 1 e 9), senza dipendenze
 * Android. Solo comandi che configurano l'adattatore o lo mettono in ascolto: nessuno trasmette sul bus.
 * I comandi VT sono propri del vLinker MS e non hanno documentazione pubblica: si ricavano dal changelog
 * del firmware (chip MIC3425), dove compare l'interruttore FCAN.
 */
object ProbeCodec {
    /** Numeri di protocollo STN da provare: CAN ad alta e media velocità, filo singolo e i canali extra. */
    val CANDIDATE_PRESETS = listOf(31, 32, 33, 34, 51, 52, 53, 54, 61, 62, 63, 64) +
        (71..76) + (81..86) + (91..96)

    /** Preset su cui ascoltare: tutti tranne l'alta velocità sui pin 6 e 14, che VDrive usa già. */
    fun listenPresets(supported: List<Int>): List<Int> = supported.filter { it !in 31..36 }

    const val SLOW_CAN_BAUD = 50_000

    private val fixed = setOf(
        "ATI", "STI", "STDI", "ATH1", "ATSP0", "ATZ",
        "STPBR50000", "STCMM0", "STMA",
        "VTSWGPFCAN0", "VTSWGPFCAN1",
    )
    private val preset = Regex("STP[0-9]{2}")

    fun isAllowed(command: String): Boolean {
        val clean = DiagCodec.normalize(command)
        return clean in fixed || preset.matches(clean)
    }

    fun accepted(raw: String): Boolean = ObdCodec.cleanLines(raw).any { it == "OK" }

    /** Riassunto di quanto ricevuto in ascolto: frame validi, errori e qualche esempio. */
    data class Capture(val frames: Int, val identifiers: Set<String>, val errors: Int, val samples: List<String>)

    private val frame = Regex("([0-9A-F]{3}|[0-9A-F]{8})([0-9A-F]{2}){0,8}")
    private val errorMarkers = listOf("CANERROR", "BUFFERFULL", "BUSERROR", "<RXERROR", "ERR")

    fun parseCapture(raw: String): Capture {
        val lines = ObdCodec.cleanLines(raw).filterNot { it == "STMA" || it == "OK" || it == "STOPPED" }
        val frames = lines.filter { frame.matches(it) }
        val identifiers = frames.map { if (it.length % 2 == 1) it.take(3) else it.take(8) }.toSet()
        val errors = lines.count { line -> errorMarkers.any { line.contains(it) } }
        return Capture(frames.size, identifiers, errors, frames.take(5))
    }
}
