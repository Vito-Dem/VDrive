package it.vdrive.app.recording

import it.vdrive.app.data.TripEntity
import it.vdrive.app.data.ZoneEntity
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Una giornata di viaggi, dal primo all'ultimo. */
data class TripDay(val date: LocalDate, val trips: List<TripEntity>) {
    val distanceKm: Double get() = trips.sumOf { it.distanceKm }
    val durationSeconds: Long get() = trips.sumOf { it.durationSeconds }
}

object TripDays {
    /** Il percorso ricomincia appena fuori dalla zona privata: i punti vicini al bordo contano come zona. */
    private const val PLACE_MARGIN_METERS = 200.0

    fun dateOf(timeMs: Long, timeZone: ZoneId = ZoneId.systemDefault()): LocalDate =
        Instant.ofEpochMilli(timeMs).atZone(timeZone).toLocalDate()

    /** Giorni dal più recente; un viaggio appartiene al giorno in cui è partito. */
    fun group(trips: List<TripEntity>, timeZone: ZoneId = ZoneId.systemDefault()): List<TripDay> =
        trips.groupBy { dateOf(it.startedAt, timeZone) }
            .map { (date, dayTrips) -> TripDay(date, dayTrips.sortedBy { it.startedAt }) }
            .sortedByDescending { it.date }

    /** Secondi di sosta tra due viaggi consecutivi. */
    fun stopSeconds(previous: TripEntity, next: TripEntity): Long =
        ((next.startedAt - (previous.endedAt ?: next.startedAt)) / 1000).coerceAtLeast(0)

    /** Nome della zona privata in cui, o accanto a cui, si trova il punto. I nomi restano sul telefono. */
    fun placeName(lat: Double, lon: Double, zones: List<ZoneEntity>): String? = zones
        .map { it to TripCalculator.distanceMeters(lat, lon, it.lat, it.lon) - it.radiusM }
        .filter { (_, fromEdge) -> fromEdge <= PLACE_MARGIN_METERS }
        .minByOrNull { (_, fromEdge) -> fromEdge }
        ?.first?.name
}
