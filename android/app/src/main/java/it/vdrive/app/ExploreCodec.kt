package it.vdrive.app

/**
 * Esplorazione dei dati raggiungibili, senza dipendenze Android. Solo servizi di lettura:
 * OBD 01 (dati attuali), 02 (freeze frame), 06 (risultati dei test di bordo), 09 (informazioni veicolo),
 * UDS 22 (dato per identificativo), KWP2000 21 (dato locale) e 1A (identificazione centralina).
 */
object ExploreCodec {
    private val readPatterns = listOf(
        Regex("01[0-9A-F]{2}"),
        Regex("02[0-9A-F]{2}00"),
        Regex("06[0-9A-F]{2}"),
        Regex("09[0-9A-F]{2}"),
        Regex("22[0-9A-F]{4}"),
        Regex("21[0-9A-F]{2}"),
        Regex("1A[0-9A-F]{2}"),
        // Risposte OBD del motore quando l'auto usa il CAN a 11 bit per la diagnosi di legge.
        Regex("ATCRA7E8"),
    )

    fun isAllowed(command: String): Boolean {
        val clean = DiagCodec.normalize(command)
        return readPatterns.any { it.matches(clean) }
    }

    /* ---------- richieste ---------- */

    fun obdRequest(service: Int, id: Int): String = when (service) {
        0x02 -> "02%02X00".format(id)
        else -> "%02X%02X".format(service, id)
    }

    fun didRequest(did: Int): String = "22%04X".format(did)

    fun kwpRequest(service: Int, id: Int): String = "%02X%02X".format(service, id)

    /** Indirizzi che dicono quali altri sono supportati: 00, 20, 40 ... E0. */
    fun isSupportPid(id: Int): Boolean = id % 0x20 == 0

    /**
     * Identificativi supportati da una risposta "bitmap" (0100, 0600, 0900, 020000...).
     * Il servizio di risposta è quello richiesto + 0x40; il freeze frame ha un byte di frame in più.
     */
    fun parseSupport(bytes: List<Int>?, service: Int, base: Int): Set<Int> {
        if (bytes == null) return emptySet()
        val header = if (service == 0x02) 3 else 2
        if (bytes.size < header + 4 || bytes[0] != service + 0x40 || bytes[1] != base) return emptySet()
        val mask = bytes.subList(header, header + 4).fold(0L) { acc, value -> (acc shl 8) or value.toLong() }
        return (0 until 32).filter { mask and (1L shl (31 - it)) != 0L }.map { base + it + 1 }.toSet()
    }

    /** Dati utili di una risposta positiva, senza servizio e identificativo; null se negativa o diversa. */
    fun positiveData(bytes: List<Int>?, service: Int, id: Int): List<Int>? {
        if (bytes == null || bytes.isEmpty() || bytes[0] != service + 0x40) return null
        return when (service) {
            0x22 -> bytes.takeIf { it.size >= 3 && it[1] == id shr 8 && it[2] == (id and 0xFF) }?.drop(3)
            0x02 -> bytes.takeIf { it.size >= 3 && it[1] == id }?.drop(3)
            // Modalità 06: i risultati ripetono il monitor in ogni gruppo, quindi lo si lascia.
            0x06 -> bytes.takeIf { it.size >= 2 && it[1] == id }?.drop(1)
            else -> bytes.takeIf { it.size >= 2 && it[1] == id }?.drop(2)
        }
    }

    /** Esadecimale del valore, al massimo [MAX_VALUE_BYTES] byte: così un invio al server resta piccolo. */
    fun hex(bytes: List<Int>): String = bytes.take(MAX_VALUE_BYTES).joinToString("") { "%02X".format(it) }

    /* ---------- nomi e decodifica ---------- */

    private class Pid(val name: String, val decode: ((List<Int>) -> String?)? = null)

    private fun a(d: List<Int>) = d.getOrNull(0)
    private fun ab(d: List<Int>) = if (d.size >= 2) d[0] * 256 + d[1] else null
    private fun num(value: Double, unit: String, digits: Int = 1) = "%.${digits}f %s".format(java.util.Locale.ITALIAN, value, unit)
    private fun pct(d: List<Int>) = a(d)?.let { num(it * 100.0 / 255, "%") }
    private fun temp(d: List<Int>) = a(d)?.let { num(it - 40.0, "°C", 0) }
    private fun lambda(d: List<Int>) = ab(d)?.let { "λ " + "%.3f".format(java.util.Locale.ITALIAN, it * 2.0 / 65536) }

    // SAE J1979: i PID più utili su un diesel come la Giulietta. Gli altri restano in esadecimale.
    private val pids: Map<Int, Pid> = buildMap {
        put(0x01, Pid("Stato monitor dalla cancellazione") { d -> a(d)?.let { "spia ${if (it and 0x80 != 0) "accesa" else "spenta"}, errori memorizzati: ${it and 0x7F}" } })
        put(0x04, Pid("Carico motore", ::pct))
        put(0x05, Pid("Temperatura liquido", ::temp))
        put(0x0A, Pid("Pressione carburante") { d -> a(d)?.let { num(it * 3.0, "kPa", 0) } })
        put(0x0B, Pid("Pressione collettore") { d -> a(d)?.let { num(it.toDouble(), "kPa", 0) } })
        put(0x0C, Pid("Giri motore") { d -> ab(d)?.let { num(it / 4.0, "giri/min", 0) } })
        put(0x0D, Pid("Velocità") { d -> a(d)?.let { num(it.toDouble(), "km/h", 0) } })
        put(0x0E, Pid("Anticipo") { d -> a(d)?.let { num(it / 2.0 - 64, "°") } })
        put(0x0F, Pid("Temperatura aria aspirata", ::temp))
        put(0x10, Pid("Flusso d'aria (debimetro)") { d -> ab(d)?.let { num(it / 100.0, "g/s", 2) } })
        put(0x11, Pid("Posizione farfalla", ::pct))
        put(0x13, Pid("Sensori ossigeno presenti"))
        put(0x1C, Pid("Standard OBD dell'auto"))
        put(0x1F, Pid("Tempo dall'avviamento") { d -> ab(d)?.let { num(it.toDouble(), "s", 0) } })
        put(0x21, Pid("Km con spia motore accesa") { d -> ab(d)?.let { num(it.toDouble(), "km", 0) } })
        put(0x22, Pid("Pressione rail (relativa)") { d -> ab(d)?.let { num(it * 0.079, "kPa") } })
        put(0x23, Pid("Pressione rail") { d -> ab(d)?.let { num(it * 10.0, "kPa", 0) } })
        for (pid in 0x24..0x2B) put(pid, Pid("Sonda lambda ${pid - 0x23} (tensione)", ::lambda))
        put(0x2C, Pid("EGR comandata", ::pct))
        put(0x2D, Pid("Errore EGR") { d -> a(d)?.let { num(it * 100.0 / 128 - 100, "%") } })
        put(0x2F, Pid("Livello carburante", ::pct))
        put(0x30, Pid("Riscaldamenti dalla cancellazione") { d -> a(d)?.toString() })
        put(0x31, Pid("Km dalla cancellazione errori") { d -> ab(d)?.let { num(it.toDouble(), "km", 0) } })
        put(0x33, Pid("Pressione atmosferica") { d -> a(d)?.let { num(it.toDouble(), "kPa", 0) } })
        for (pid in 0x34..0x3B) put(pid, Pid("Sonda lambda ${pid - 0x33} (corrente)", ::lambda))
        for (pid in 0x3C..0x3F) put(pid, Pid("Temperatura catalizzatore ${pid - 0x3B}") { d -> ab(d)?.let { num(it / 10.0 - 40, "°C", 0) } })
        put(0x41, Pid("Stato monitor del ciclo"))
        put(0x42, Pid("Tensione centralina") { d -> ab(d)?.let { num(it / 1000.0, "V", 2) } })
        put(0x43, Pid("Carico assoluto") { d -> ab(d)?.let { num(it * 100.0 / 255, "%") } })
        put(0x44, Pid("Lambda comandato", ::lambda))
        put(0x45, Pid("Farfalla relativa", ::pct))
        put(0x46, Pid("Temperatura esterna", ::temp))
        put(0x49, Pid("Pedale acceleratore D", ::pct))
        put(0x4A, Pid("Pedale acceleratore E", ::pct))
        put(0x4C, Pid("Attuatore farfalla comandato", ::pct))
        put(0x4D, Pid("Minuti con spia motore accesa") { d -> ab(d)?.let { num(it.toDouble(), "min", 0) } })
        put(0x4E, Pid("Minuti dalla cancellazione errori") { d -> ab(d)?.let { num(it.toDouble(), "min", 0) } })
        put(0x51, Pid("Tipo di carburante") { d -> a(d)?.let { if (it == 4) "gasolio" else "codice $it" } })
        put(0x59, Pid("Pressione rail assoluta") { d -> ab(d)?.let { num(it * 10.0, "kPa", 0) } })
        put(0x5A, Pid("Pedale acceleratore relativo", ::pct))
        put(0x5C, Pid("Temperatura olio", ::temp))
        put(0x5E, Pid("Consumo istantaneo") { d -> ab(d)?.let { num(it / 20.0, "l/h", 2) } })
        put(0x61, Pid("Coppia richiesta") { d -> a(d)?.let { num(it - 125.0, "%", 0) } })
        put(0x62, Pid("Coppia effettiva") { d -> a(d)?.let { num(it - 125.0, "%", 0) } })
        put(0x63, Pid("Coppia di riferimento") { d -> ab(d)?.let { num(it.toDouble(), "Nm", 0) } })
        listOf(
            0x64 to "Punti di coppia", 0x65 to "Ingressi e uscite ausiliari", 0x66 to "Debimetro (sensori A/B)",
            0x67 to "Temperatura liquido (sensori)", 0x68 to "Temperatura aria (sensori)", 0x69 to "EGR comandata ed effettiva",
            0x6A to "Valvola aria aspirata", 0x6B to "Temperatura EGR", 0x6C to "Farfalla (attuatori)", 0x6D to "Pressione carburante",
            0x6E to "Pressione iniezione", 0x6F to "Pressione ingresso turbo", 0x70 to "Pressione di sovralimentazione",
            0x71 to "Geometria turbo (VGT)", 0x72 to "Wastegate", 0x73 to "Contropressione scarico", 0x74 to "Giri turbo",
            0x75 to "Temperatura turbo A", 0x76 to "Temperatura turbo B", 0x77 to "Temperatura intercooler",
            0x78 to "Temperatura gas di scarico banco 1", 0x79 to "Temperatura gas di scarico banco 2",
            0x7A to "Filtro antiparticolato: pressione differenziale banco 1",
            0x7B to "Filtro antiparticolato: pressione differenziale banco 2",
            0x7C to "Filtro antiparticolato: temperatura", 0x7D to "Stato area NTE NOx", 0x7E to "Stato area NTE particolato",
            0x7F to "Tempo di funzionamento motore", 0x83 to "Sensore NOx", 0x84 to "Temperatura collettore",
            0x85 to "Sistema reagente", 0x86 to "Sensore particolato", 0x87 to "Pressione collettore (sensori)",
            0x8B to "Post-trattamento diesel", 0x8E to "Coppia d'attrito", 0x9D to "Portata carburante iniettata",
            0x9E to "Portata gas di scarico", 0xA6 to "Contachilometri",
        ).forEach { (pid, name) -> put(pid, Pid(name)) }
    }

    private val vehicleInfo = mapOf(
        0x02 to "Telaio (VIN)", 0x04 to "Identificativo di calibrazione", 0x06 to "Verifica di calibrazione (CVN)",
        0x08 to "Contatori prestazioni monitor", 0x0A to "Nome centralina", 0x0B to "Contatori prestazioni monitor (diesel)",
    )

    // ISO 14229 F180–F19F: identificazione standard delle centraline UDS.
    private val identification = mapOf(
        0xF180 to "Software di boot", 0xF181 to "Software applicativo", 0xF182 to "Dati applicativi",
        0xF183 to "Impronta software di boot", 0xF184 to "Impronta software applicativo", 0xF186 to "Sessione attiva",
        0xF187 to "Codice ricambio", 0xF188 to "Numero software centralina", 0xF189 to "Versione software centralina",
        0xF18A to "Fornitore", 0xF18B to "Data di produzione", 0xF18C to "Numero di serie", 0xF190 to "Telaio (VIN)",
        0xF191 to "Numero hardware", 0xF192 to "Hardware del fornitore", 0xF193 to "Versione hardware del fornitore",
        0xF194 to "Software del fornitore", 0xF195 to "Versione software del fornitore", 0xF197 to "Nome del sistema",
        0xF19E to "File ODX",
    )

    // Monitor della modalità 06: quelli che riguardano il diesel e la sonda lambda (P0130).
    private val monitors = buildMap {
        for (mid in 0x01..0x08) put(mid, "Sonda lambda ${(mid - 1) / 4 + 1}-${(mid - 1) % 4 + 1}")
        for (mid in 0x31..0x34) put(mid, "EGR ${mid - 0x30}")
        for (mid in 0x41..0x48) put(mid, "Riscaldatore sonda lambda ${(mid - 0x41) / 4 + 1}-${(mid - 0x41) % 4 + 1}")
        put(0x81, "Sistema carburante 1")
        put(0x85, "Sovralimentazione 1")
        put(0x98, "Filtro antiparticolato 1")
    }

    fun name(service: Int, id: Int): String = when (service) {
        0x01, 0x02 -> pids[id]?.name ?: "PID %02X".format(id)
        0x06 -> monitors[id] ?: "Monitor %02X".format(id)
        0x09 -> vehicleInfo[id] ?: "Informazione %02X".format(id)
        0x22 -> identification[id] ?: "Identificativo %04X".format(id)
        0x21 -> "Dato locale %02X".format(id)
        0x1A -> "Identificazione %02X".format(id)
        else -> "%02X %X".format(service, id)
    }

    /** Valore leggibile quando lo si conosce: numeri per i PID noti, testo per gli identificativi. */
    fun decode(service: Int, id: Int, data: List<Int>): String? = when (service) {
        0x01, 0x02 -> pids[id]?.decode?.invoke(data)
        0x09 -> text(if (id in setOf(0x02, 0x04, 0x0A)) data.drop(1) else data)
        0x06 -> monitorResults(data)
        else -> text(data)
    }?.take(MAX_DECODED_CHARS)

    /** Testo stampabile, se i byte lo sono quasi tutti (codici ricambio, versioni, VIN). */
    fun text(data: List<Int>): String? {
        val printable = data.filter { it in 0x20..0x7E }
        if (data.isEmpty() || printable.size < data.size * 0.8 || printable.size < 3) return null
        return printable.joinToString("") { it.toChar().toString() }.trim().ifEmpty { null }
    }

    /** Modalità 06 su CAN: gruppi di 9 byte (monitor, test, unità, valore, minimo, massimo). */
    fun monitorResults(data: List<Int>): String? {
        val groups = data.chunked(9).filter { it.size == 9 }
        if (groups.isEmpty()) return null
        return groups.joinToString("; ") { g ->
            val value = g[3] * 256 + g[4]
            val min = g[5] * 256 + g[6]
            val max = g[7] * 256 + g[8]
            val outside = value < min || value > max
            "test %02X: %d (limiti %d–%d)%s".format(g[1], value, min, max, if (outside) " FUORI LIMITE" else "")
        }
    }

    /** Durata stimata, in secondi, della scansione completa di tutti gli identificativi UDS. */
    fun fullScanSeconds(remaining: Int, msPerRequest: Int = 60): Long = remaining.toLong() * msPerRequest / 1000

    const val FULL_SCAN_LAST = 0xFFFF
    const val MAX_VALUE_BYTES = 512
    // Limite del server per il valore decodificato.
    const val MAX_DECODED_CHARS = 300
    val IDENTIFICATION_RANGE = 0xF180..0xF1FF
}

/** Un dato raggiunto: centralina, servizio, identificativo e risposta grezza. */
data class ExploreEntry(
    val ecu: Int,
    val service: Int,
    val id: Int,
    val raw: String,
    val decoded: String?,
) {
    val name: String get() = ExploreCodec.name(service, id)
}
