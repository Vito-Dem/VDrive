package it.vdrive.app

/** Logica OBD pura, senza dipendenze Android. Tutti i comandi passano dalla whitelist di sola lettura. */
object ObdCodec {
    private val allowedCommands = setOf(
        "ATZ", "ATE0", "ATL0", "ATS0", "ATH0", "ATSP0", "ATI", "ATDPN", "ATRV",
        "0100", "0120", "0140", "010C", "010D",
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
}
