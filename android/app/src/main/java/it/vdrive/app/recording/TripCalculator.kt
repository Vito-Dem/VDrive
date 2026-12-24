package it.vdrive.app.recording

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

data class TripPoint(
    val timeMs: Long,
    val obdSpeedKmh: Double?,
    val gpsSpeedKmh: Double?,
    val rpm: Double?,
    val mafGs: Double?,
    val fuelLph: Double?,
)

data class TripSummary(
    val distanceKm: Double,
    val durationSeconds: Long,
    val averageKmh: Double,
    val maxKmh: Double,
    val idlePercent: Double,
    val fuelLiters: Double?,
    val fuelEstimated: Boolean,
)

data class FuelFill(val filledAt: Long, val odometerKm: Int?, val liters: Double?, val fullTank: Boolean)

data class TripTotals(
    val distanceKm: Double,
    val durationSeconds: Long,
    val maxKmh: Double,
    val idlePercent: Double,
    val fuelLiters: Double?,
    val fuelEstimated: Boolean,
)

data class PeriodSummary(
    val trips: Int,
    val distanceKm: Double,
    val maxKmh: Double,
    val averageKmh: Double,
    val idlePercent: Double,
    val tripLitersPer100Km: Double?,
    val estimated: Boolean,
    val realLitersPer100Km: Double?,
) {
    /** Il dato dei rifornimenti è il più affidabile, poi quello misurato durante i viaggi. */
    val bestLitersPer100Km: Double? get() = realLitersPer100Km ?: tripLitersPer100Km
}

/** Stessa logica del backend, così i dati restano disponibili anche senza rete. */
object TripCalculator {
    private const val MAX_GAP_SECONDS = 10.0
    private const val IDLE_SPEED_KMH = 1.0
    private const val DIESEL_AIR_FUEL_RATIO = 22.0
    private const val DIESEL_GRAMS_PER_LITER = 832.0

    private fun speed(point: TripPoint) = point.obdSpeedKmh ?: point.gpsSpeedKmh

    fun summarize(points: List<TripPoint>): TripSummary {
        val ordered = points.sortedBy { it.timeMs }
        var distance = 0.0
        var moving = 0.0
        var idle = 0.0
        var covered = 0.0
        var fuel = 0.0
        var hasFuel = false
        var estimated = false

        ordered.zipWithNext { current, following ->
            val gap = (following.timeMs - current.timeMs) / 1000.0
            if (gap <= 0 || gap > MAX_GAP_SECONDS) return@zipWithNext
            covered += gap
            speed(current)?.let { value ->
                distance += value * gap / 3600
                when {
                    value > IDLE_SPEED_KMH -> moving += gap
                    (current.rpm ?: 0.0) > 0 -> idle += gap
                }
            }
            // Motore spento, per esempio con lo Start&Stop: il debimetro segna valori senza senso
            // (circa 179 g/s sulla Giulietta), ma il consumo è zero.
            val engineOff = current.rpm != null && current.rpm <= 0
            val measured = current.fuelLph
            val derived = current.mafGs?.let { it * 3600 / (DIESEL_AIR_FUEL_RATIO * DIESEL_GRAMS_PER_LITER) }
            val rate = if (engineOff) null else measured ?: derived
            if (rate != null) {
                hasFuel = true
                estimated = estimated || measured == null
                fuel += rate * gap / 3600
            }
        }

        val duration = if (ordered.size > 1) (ordered.last().timeMs - ordered.first().timeMs) / 1000 else 0
        return TripSummary(
            distanceKm = distance,
            durationSeconds = duration,
            averageKmh = if (moving > 0) distance / (moving / 3600) else 0.0,
            maxKmh = ordered.mapNotNull(::speed).maxOrNull() ?: 0.0,
            idlePercent = if (covered > 0) idle / covered * 100 else 0.0,
            fuelLiters = if (hasFuel) fuel else null,
            fuelEstimated = estimated,
        )
    }

    /**
     * Consumo reale tra i pieni con i chilometri: i litri del primo pieno non contano.
     * Un tratto in cui mancano i litri di un rifornimento si scarta.
     */
    fun realLitersPer100Km(fills: List<FuelFill>): Double? {
        var liters = 0.0
        var distance = 0
        var previousKm: Int? = null
        var sincePrevious: Double? = null
        for (fill in fills.sortedBy { it.filledAt }) {
            val added = fill.liters
            sincePrevious = sincePrevious?.let { if (added == null) null else it + added }
            val km = fill.odometerKm
            if (fill.fullTank && km != null) {
                val start = previousKm
                val used = sincePrevious
                if (start != null && used != null && km > start) {
                    liters += used
                    distance += km - start
                }
                previousKm = km
                sincePrevious = 0.0
            }
        }
        return if (distance > 0) liters / distance * 100 else null
    }

    fun summarizePeriod(trips: List<TripTotals>, fills: List<FuelFill>): PeriodSummary {
        val distance = trips.sumOf { it.distanceKm }
        val fueled = trips.filter { it.fuelLiters != null }
        val fuelDistance = fueled.sumOf { it.distanceKm }
        val tripRate = if (fuelDistance > 0) fueled.sumOf { it.fuelLiters ?: 0.0 } / fuelDistance * 100 else null
        val real = realLitersPer100Km(fills)
        val duration = trips.sumOf { it.durationSeconds }
        return PeriodSummary(
            trips = trips.size,
            distanceKm = distance,
            maxKmh = trips.maxOfOrNull { it.maxKmh } ?: 0.0,
            averageKmh = if (duration > 0) distance / (duration / 3600.0) else 0.0,
            idlePercent = if (duration > 0) trips.sumOf { it.idlePercent * it.durationSeconds } / duration else 0.0,
            tripLitersPer100Km = tripRate,
            estimated = trips.any { it.fuelEstimated },
            realLitersPer100Km = real,
        )
    }

    fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val deltaLat = Math.toRadians(lat2 - lat1)
        val deltaLon = Math.toRadians(lon2 - lon1)
        val value = sin(deltaLat / 2).pow(2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(deltaLon / 2).pow(2)
        return 2 * EARTH_RADIUS_METERS * asin(sqrt(value))
    }

    private const val EARTH_RADIUS_METERS = 6_371_000.0
}
