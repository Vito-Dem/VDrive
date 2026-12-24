package it.vdrive.app.ui

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val italian = Locale.ITALIAN
private val dayFormat = DateTimeFormatter.ofPattern("d MMM yyyy", italian)
private val weekdayFormat = DateTimeFormatter.ofPattern("EEEE d MMMM", italian)
private val weekdayYearFormat = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", italian)
private val timeFormat = DateTimeFormatter.ofPattern("HH:mm", italian)

fun oneDecimal(value: Double?): String = value?.let { "%.1f".format(italian, it) } ?: "n/d"

fun wholeNumber(value: Number?): String = value?.let { "%,d".format(italian, it.toLong()) } ?: "n/d"

fun money(value: Double?): String = value?.let { "%.2f".format(italian, it) } ?: "n/d"

fun literPrice(value: Double?): String = value?.let { "%.3f".format(italian, it) } ?: "n/d"

fun formatDay(timeMs: Long): String =
    dayFormat.format(Instant.ofEpochMilli(timeMs).atZone(ZoneId.systemDefault()))

/** Titolo di una giornata: "Oggi", "Ieri" o "Mercoledì 23 dicembre", con l'anno se non è quello in corso. */
fun formatDayTitle(date: LocalDate, today: LocalDate = LocalDate.now()): String = when (date) {
    today -> "Oggi"
    today.minusDays(1) -> "Ieri"
    else -> (if (date.year == today.year) weekdayFormat else weekdayYearFormat).format(date)
        .replaceFirstChar { it.titlecase(italian) }
}

fun formatTime(timeMs: Long): String =
    timeFormat.format(Instant.ofEpochMilli(timeMs).atZone(ZoneId.systemDefault()))

fun formatDuration(seconds: Long): String {
    val minutes = seconds / 60
    return if (minutes < 60) "$minutes min" else "${minutes / 60} h ${minutes % 60} min"
}

fun faultDescription(code: String): String = when (code) {
    "P0087" -> "Pressione carburante troppo bassa"
    "P0101" -> "Segnale del debimetro fuori range"
    "P0234" -> "Sovralimentazione eccessiva"
    "P0299" -> "Sovralimentazione insufficiente"
    "P0380" -> "Circuito candelette"
    "P0401" -> "Flusso EGR insufficiente"
    "P0402" -> "Flusso EGR eccessivo"
    "P0670" -> "Modulo candelette"
    "P2002" -> "Efficienza del filtro antiparticolato bassa"
    "P242F" -> "Accumulo di cenere nel filtro antiparticolato"
    else -> "Descrizione non disponibile"
}
