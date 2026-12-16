package it.vdrive.app

/**
 * Diagnosi delle centraline su CAN a 29 bit (ISO 15765-4, 500 kbit/s), senza dipendenze Android.
 *
 * Indirizzamento FCA: richiesta 18DA<centralina>F1, risposta 18DAF1<centralina>. Solo l'indirizzo
 * del motore (0x10) è documentato con certezza: le altre centraline si trovano con una scansione.
 */
object DiagCodec {
    const val TESTER = 0xF1

    /** Nomi indicativi per gli indirizzi più comuni sulle FCA: vanno confermati sull'auto. */
    private val probableNames = mapOf(
        0x10 to "Motore",
        0x18 to "Cambio",
        0x28 to "ABS / ESC",
        0x30 to "Servosterzo",
        0x40 to "Body computer",
        0x58 to "Airbag",
        0x60 to "Quadro strumenti",
    )

    fun probableName(address: Int): String? = probableNames[address]

    /* ---------- politica dei comandi ---------- */

    private val readCommands = setOf(
        "ATH0", "ATH1", "ATSP7", "ATCAF1", "ATCP18", "ATCF18DAF100", "ATCM1FFFFF00",
        "ATFCSD300000", "ATFCSM1", "ATAR",
        // TesterPresent, lettura errori UDS e KWP2000, identificazione, ritorno alla sessione normale.
        "3E00", "1902FF", "1800FF00", "22F187", "22F195", "1001",
    )

    /** Cancellazione degli errori e sessione estesa: solo con un permesso valido per quella centralina. */
    private val clearCommands = setOf("14FFFFFF", "14FF00", "1003")

    private val targetHeader = Regex("ATSHDA([0-9A-F]{2})F1")
    private val receiveFilter = Regex("ATCRA18DAF1([0-9A-F]{2})")
    private val flowControlHeader = Regex("ATFCSH18DA([0-9A-F]{2})F1")
    private val timeout = Regex("ATST[0-9A-F]{2}")

    fun normalize(command: String): String = command.trim().uppercase().replace(" ", "")

    /** Centralina a cui un comando ATSH indirizza le richieste successive, se è un ATSH valido. */
    fun targetOf(command: String): Int? =
        targetHeader.matchEntire(normalize(command))?.groupValues?.get(1)?.toInt(16)?.takeIf { it != TESTER }

    fun isAllowed(command: String, permit: ClearPermit?, target: Int?, nowMs: Long): Boolean {
        val clean = normalize(command)
        if (clean in readCommands || timeout.matches(clean)) return true
        if (targetOf(clean) != null) return true
        if (receiveFilter.matches(clean) || flowControlHeader.matches(clean)) return true
        if (clean in clearCommands) {
            return permit != null && permit.isValid(nowMs) && target != null && permit.address == target
        }
        return false
    }

    /* ---------- risposte ---------- */

    private val frame = Regex("([0-9A-F]):([0-9A-F]+)")
    private val lengthLine = Regex("[0-9A-F]{3}")
    private val hexLine = Regex("([0-9A-F]{2})+")
    private val responsePending = Regex("7F[0-9A-F]{2}78")

    /**
     * Byte utili di una risposta con intestazioni spente. Unisce le risposte su più frame
     * ("00A", "0:...", "1:...") e ignora gli avvisi "risposta in arrivo" (7F xx 78).
     */
    fun payload(raw: String): List<Int>? {
        if (ObdCodec.hasError(raw)) return null
        val lines = ObdCodec.cleanLines(raw).filterNot { responsePending.matches(it) }
        val frames = lines.mapNotNull { frame.matchEntire(it) }
        val hex = if (frames.isNotEmpty()) {
            val length = lines.firstOrNull { lengthLine.matches(it) }?.toInt(16)
            val joined = frames.joinToString("") { it.groupValues[2] }
            if (length != null) joined.take(length * 2) else joined
        } else {
            lines.firstOrNull { hexLine.matches(it) } ?: return null
        }
        if (hex.length % 2 != 0) return null
        return hex.chunked(2).map { it.toInt(16) }
    }

    /** Codice di risposta negativa (7F servizio codice), per esempio 0x11 servizio non supportato. */
    fun negativeCode(bytes: List<Int>?, service: Int): Int? =
        bytes?.takeIf { it.size >= 3 && it[0] == 0x7F && it[1] == service }?.get(2)

    /** Centraline che rispondono al TesterPresent, lette con le intestazioni accese. */
    fun respondingAddresses(raw: String): Set<Int> =
        ObdCodec.cleanLines(raw).mapNotNull { line ->
            val match = DISCOVERY.matchEntire(line) ?: return@mapNotNull null
            // Con le intestazioni accese alcuni adattatori mostrano anche il byte di lunghezza (02, 03).
            val data = match.groupValues[2]
            val answered = listOf("7E", "7F3E", "027E", "037F3E").any(data::startsWith)
            if (answered) match.groupValues[1].toInt(16) else null
        }.toSet()

    /** UDS 19 02: 59 02 <maschera> poi gruppi di 4 byte (codice alto, medio, tipo di guasto, stato). */
    fun parseUdsFaults(bytes: List<Int>?): List<EcuFault>? {
        if (bytes == null || bytes.size < 3 || bytes[0] != 0x59 || bytes[1] != 0x02) return null
        return bytes.drop(3).chunked(4).filter { it.size == 4 && (it[0] != 0 || it[1] != 0) }.map {
            EcuFault(ObdCodec.formatFaultCode(it[0], it[1]), failureType = it[2], status = it[3])
        }.filter { it.status and UDS_RELEVANT != 0 }
    }

    /** KWP2000 18: 58 <numero> poi gruppi di 3 byte (codice alto, basso, stato). */
    fun parseKwpFaults(bytes: List<Int>?): List<EcuFault>? {
        if (bytes == null || bytes.size < 2 || bytes[0] != 0x58) return null
        return bytes.drop(2).chunked(3).filter { it.size == 3 && (it[0] != 0 || it[1] != 0) }.map {
            EcuFault(ObdCodec.formatFaultCode(it[0], it[1]), failureType = null, status = it[2])
        }
    }

    /** Testo leggibile di un identificativo UDS (62 F1 87 ...), per esempio il codice ricambio. */
    fun parseIdentifier(bytes: List<Int>?, identifier: Int): String? {
        if (bytes == null || bytes.size < 4 || bytes[0] != 0x62) return null
        if (bytes[1] != identifier shr 8 || bytes[2] != (identifier and 0xFF)) return null
        val text = bytes.drop(3).filter { it in 0x20..0x7E }.joinToString("") { it.toChar().toString() }.trim()
        // Il server accetta al massimo 40 caratteri per codice ricambio e versione.
        return text.take(MAX_IDENTIFIER_TEXT).ifEmpty { null }
    }

    fun isClearAccepted(bytes: List<Int>?): Boolean = bytes?.firstOrNull() == 0x54

    fun describeStatus(protocol: DiagProtocol, status: Int): List<String> = when (protocol) {
        DiagProtocol.UDS -> buildList {
            if (status and 0x01 != 0) add("presente ora")
            if (status and 0x04 != 0) add("in sospeso")
            if (status and 0x08 != 0) add("memorizzato")
            if (status and 0x80 != 0) add("spia accesa")
        }
        DiagProtocol.KWP -> buildList {
            when ((status shr 5) and 0x3) {
                1 -> add("memorizzato")
                2 -> add("presente")
                3 -> add("presente ora")
            }
            if (status and 0x80 != 0) add("spia accesa")
        }
    }

    // Presente ora, in sospeso, memorizzato o spia accesa: il resto è solo lo stato dei test.
    private const val UDS_RELEVANT = 0x01 or 0x04 or 0x08 or 0x80
    private const val MAX_IDENTIFIER_TEXT = 40
    private val DISCOVERY = Regex("18DAF1([0-9A-F]{2})([0-9A-F]*)")
}

enum class DiagProtocol { UDS, KWP }

/**
 * Bus della Giulietta. Principale: CAN alta velocità, pin 6 e 14. Carrozzeria (B-CAN): pin 1 e 9,
 * 50 kbit/s, raggiunto dal canale a filo singolo del vLinker MS (preset STN 64); la prova in auto
 * ha ricevuto 456 frame in 3 secondi senza errori. Entrambi usano l'indirizzamento FCA 18DAxxF1.
 */
enum class CanBus(val setup: List<String>, val label: String) {
    MAIN(listOf("ATSP7", "ATCAF1", "ATCP18"), "CAN principale"),
    BODY(listOf("STP 64", "STPBR 50000", "ATCAF1", "ATCP18"), "CAN lento"),
}

data class EcuFault(val code: String, val failureType: Int?, val status: Int) {
    /** Codice con il tipo di guasto UDS, come lo mostrano gli strumenti di officina: P0401-00. */
    val fullCode: String get() = failureType?.let { "%s-%02X".format(code, it) } ?: code
}

/** Permesso temporaneo per cancellare gli errori di una sola centralina, creato dopo la doppia conferma. */
data class ClearPermit(val address: Int, val expiresAtMs: Long) {
    fun isValid(nowMs: Long): Boolean = nowMs < expiresAtMs
}
