package it.vdrive.app

import it.vdrive.app.data.TripEntity
import it.vdrive.app.data.ZoneEntity
import it.vdrive.app.recording.TripDays
import it.vdrive.app.ui.formatDayTitle
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TripDaysTest {
    private val rome = ZoneId.of("Europe/Rome")

    private fun trip(id: String, start: String, end: String?): TripEntity {
        fun ms(text: String) = LocalDateTime.parse(text).atZone(rome).toInstant().toEpochMilli()
        return TripEntity(id = id, startedAt = ms(start), endedAt = end?.let(::ms), distanceKm = 10.0, durationSeconds = 600)
    }

    @Test
    fun `groups by local departure day with newest day first and trips in order`() {
        val days = TripDays.group(
            listOf(
                trip("d", "2026-12-24T00:10", "2026-12-24T00:30"),
                trip("c", "2026-12-23T23:50", "2026-12-24T00:05"),
                trip("b", "2026-12-23T12:00", "2026-12-23T12:10"),
                trip("a", "2026-12-23T08:00", "2026-12-23T08:10"),
            ),
            rome,
        )
        assertEquals(listOf("2026-12-24", "2026-12-23"), days.map { it.date.toString() })
        assertEquals(listOf("a", "b", "c"), days[1].trips.map { it.id })
        assertEquals(30.0, days[1].distanceKm, 0.001)
        assertEquals(1800, days[1].durationSeconds)
    }

    @Test
    fun `stop lasts from arrival to next departure`() {
        val first = trip("a", "2026-12-23T08:00", "2026-12-23T08:10")
        assertEquals(3000, TripDays.stopSeconds(first, trip("b", "2026-12-23T09:00", null)))
        assertEquals(0, TripDays.stopSeconds(first, trip("b", "2026-12-23T08:09", null)))
    }

    @Test
    fun `names the nearest private zone only when close to it`() {
        val zones = listOf(ZoneEntity("1", "Casa", 41.0, 16.0, 200.0), ZoneEntity("2", "Lavoro", 41.1, 16.0, 200.0))
        // Circa 300 metri dal centro: appena fuori dalla zona.
        assertEquals("Casa", TripDays.placeName(41.0027, 16.0, zones))
        assertEquals("Lavoro", TripDays.placeName(41.1, 16.0, zones))
        assertNull(TripDays.placeName(41.05, 16.0, zones))
    }

    @Test
    fun `day titles are relative only for today and yesterday`() {
        val today = LocalDate.of(2026, 12, 24)
        assertEquals("Oggi", formatDayTitle(today, today))
        assertEquals("Ieri", formatDayTitle(LocalDate.of(2026, 12, 23), today))
        assertEquals("Martedì 22 dicembre", formatDayTitle(LocalDate.of(2026, 12, 22), today))
        assertEquals("Mercoledì 31 dicembre 2025", formatDayTitle(LocalDate.of(2025, 12, 31), today))
    }
}
