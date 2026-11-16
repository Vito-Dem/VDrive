package it.vdrive.app

/** Logica OBD pura, senza dipendenze Android. Tutti i comandi passano dalla whitelist di sola lettura. */
object ObdCodec {
    private val allowedCommands = setOf(
        "ATZ", "ATE0", "ATL0", "ATS0", "ATH0", "ATSP0", "ATI", "ATDPN", "ATRV",
        "0100", "0120", "0140", "0104", "0105", "010B", "010C", "010D", "0110", "015E",
        "03", "07", "0A",
    )

    fun isAllowed(command: String): Boolean = command.trim().uppercase() in allowedCommands

    /** Toglie prompt, spazi e messaggi dell'adattatore, lasciando una riga per ogni risposta. */
    fun cleanLines(raw: String): List<String> =
        raw.replace(">", "")
            .split('\r', '\n')
            .map { it.replace(" ", "").uppercase() }
            .filter { it.isNotEmpty() && !it.startsWith("SEARCHING") }

    fun hasError(raw: String): Boolean {
        val markers = listOf(
            "NODATA", "UNABLETOCONNECT", "CANERROR", "BUSINIT", "BUSERROR", "STOPPED", "?",
        )
        return cleanLines(raw).any { line -> markers.any { line.contains(it) } }
    }

    private fun payload(raw: String, prefix: String, bytes: Int): List<Int>? {
        val chars = bytes * 2
        val line = cleanLines(raw).firstOrNull { it.startsWith(prefix) } ?: return null
        val hex = line.removePrefix(prefix).take(chars)
        if (hex.length != chars) return null
        return hex.chunked(2).map { it.toIntOrNull(16) ?: return null }
    }

    fun parseRpm(raw: String): Double? {
        val value = payload(raw, "410C", 2) ?: return null
        return (value[0] * 256 + value[1]) / 4.0
    }

    fun parseSpeedKmh(raw: String): Int? = payload(raw, "410D", 1)?.first()

    fun parseCoolantC(raw: String): Int? = payload(raw, "4105", 1)?.let { it[0] - 40 }

    fun parseLoadPercent(raw: String): Double? = payload(raw, "4104", 1)?.let { it[0] * 100.0 / 255.0 }

    fun parseManifoldKpa(raw: String): Int? = payload(raw, "410B", 1)?.first()

    fun parseMafGramsPerSecond(raw: String): Double? =
        payload(raw, "4110", 2)?.let { (it[0] * 256 + it[1]) / 100.0 }

    fun parseFuelRateLitersPerHour(raw: String): Double? =
        payload(raw, "415E", 2)?.let { (it[0] * 256 + it[1]) / 20.0 }

    fun parseVoltage(raw: String): Double? =
        cleanLines(raw).firstOrNull()?.removeSuffix("V")?.toDoubleOrNull()

    /** Decodifica i PID supportati da una risposta a 0100, 0120 o 0140, unendo eventuali più centraline. */
    fun parseSupportedPids(raw: String, basePid: Int): Set<Int> {
        val prefix = "41%02X".format(basePid)
        val result = linkedSetOf<Int>()
        cleanLines(raw).filter { it.startsWith(prefix) }.forEach { line ->
            val hex = line.removePrefix(prefix).take(8)
            if (hex.length != 8) return@forEach
            val mask = hex.toLongOrNull(16) ?: return@forEach
            for (bit in 0 until 32) {
                if (mask and (1L shl (31 - bit)) != 0L) result += basePid + bit + 1
            }
        }
        return result
    }

    /** Decodifica gli errori da modalità 03 (prefisso 43), 07 (47) e 0A (4A). */
    fun parseFaultCodes(raw: String, responsePrefix: String): Set<String> {
        val lines = cleanLines(raw)
        val frames = lines.filter { FRAME.matches(it) }
        val messages = if (frames.isNotEmpty()) {
            listOf(frames.sortedBy { it.first() }.joinToString("") { it.substring(2) })
        } else {
            lines
        }
        val result = linkedSetOf<String>()
        messages.filter { it.startsWith(responsePrefix) }.forEach { message ->
            var bytes = message.removePrefix(responsePrefix).chunked(2).filter { it.length == 2 }
            // Su CAN il primo byte è il numero di errori: i codici sono sempre coppie di byte.
            if (bytes.size % 2 == 1) bytes = bytes.drop(1)
            bytes.chunked(2).forEach { pair ->
                val first = pair[0].toIntOrNull(16)
                val second = pair[1].toIntOrNull(16)
                if (first != null && second != null && (first != 0 || second != 0)) {
                    result += formatFaultCode(first, second)
                }
            }
        }
        return result
    }

    internal fun formatFaultCode(first: Int, second: Int): String {
        val system = "PCBU"[first shr 6]
        val digit = (first shr 4) and 0x3
        return "%c%d%X%02X".format(system, digit, first and 0xF, second)
    }

    private val FRAME = Regex("[0-9A-F]:[0-9A-F]+")
}
