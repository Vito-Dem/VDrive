package it.vdrive.app.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import it.vdrive.app.AppStore
import it.vdrive.app.data.ClearEventEntity
import it.vdrive.app.data.DiagnosticScanEntity
import it.vdrive.app.data.FaultEntity
import it.vdrive.app.data.FuelEntity
import it.vdrive.app.data.SampleEntity
import it.vdrive.app.data.TripEntity
import it.vdrive.app.data.VDriveDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.time.OffsetDateTime

/** Stato del ripristino, mostrato nelle impostazioni. */
object RestoreState {
    private val mutable = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = mutable.asStateFlow()

    fun set(text: String?) {
        mutable.value = text
    }
}

object RestoreScheduler {
    fun restore(context: Context) {
        val request = OneTimeWorkRequestBuilder<RestoreWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("restore", ExistingWorkPolicy.KEEP, request)
        RestoreState.set("Ripristino in attesa di rete…")
    }
}

/**
 * Scarica dal server quello che il telefono non ha: viaggi con tutti i campioni, errori,
 * rifornimenti, scansioni e cancellazioni. Non sovrascrive nulla e segna tutto come già inviato,
 * così la sincronizzazione non lo rimanda indietro. Le esplorazioni restano sul sito.
 */
class RestoreWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val database = VDriveDatabase.get(context)
    private val api = ApiClient(context)

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        if (!TokenVault(applicationContext).isPaired) return@withContext Result.success()
        try {
            val trips = restoreTrips()
            restoreRecords()
            RestoreState.set("Ripristino completato: $trips viaggi scaricati")
            AppStore.log(applicationContext, "Ripristino dal server completato: $trips viaggi")
            Result.success()
        } catch (error: SessionExpiredException) {
            RestoreState.set("Ripristino non riuscito: abbina di nuovo il telefono")
            Result.failure()
        } catch (error: IOException) {
            RestoreState.set("Ripristino interrotto: riprovo quando il server è raggiungibile")
            Result.retry()
        }
    }

    private fun array(path: String) = JSONArray(api.get(path))

    private fun time(value: String): Long = OffsetDateTime.parse(value).toInstant().toEpochMilli()

    private fun JSONObject.doubleOrNull(name: String): Double? = if (isNull(name)) null else getDouble(name)

    private fun JSONObject.stringOrNull(name: String): String? = if (isNull(name)) null else getString(name)

    /** Viaggi conclusi, dal più recente, a pagine; quelli già presenti si saltano. */
    private fun restoreTrips(): Int {
        val trips = database.trips()
        var before: String? = null
        var restored = 0
        while (true) {
            val query = "limit=$PAGE" + (before?.let { "&before=" + URLEncoder.encode(it, "UTF-8") } ?: "")
            val page = array("/v1/trips?$query")
            if (page.length() == 0) break
            for (index in 0 until page.length()) {
                val item = page.getJSONObject(index)
                val id = item.getString("id")
                val startedAt = item.getString("started_at")
                before = startedAt
                if (item.isNull("ended_at") || item.isNull("stats") || trips.find(id) != null) continue
                RestoreState.set("Ripristino: viaggio del ${startedAt.take(10)}")
                val samples = samples(id)
                trips.restoreTrip(trip(item, samples.lastOrNull()?.seq ?: -1), samples)
                restored++
            }
            if (page.length() < PAGE) break
        }
        return restored
    }

    private fun trip(item: JSONObject, lastSeq: Int): TripEntity {
        val stats = item.getJSONObject("stats")
        return TripEntity(
            id = item.getString("id"),
            startedAt = time(item.getString("started_at")),
            endedAt = time(item.getString("ended_at")),
            distanceKm = stats.getDouble("distance_km"),
            durationSeconds = stats.getLong("duration_s"),
            averageKmh = stats.getDouble("average_kmh"),
            maxKmh = stats.getDouble("max_kmh"),
            idlePercent = stats.getDouble("idle_pct"),
            fuelLiters = stats.doubleOrNull("fuel_l"),
            fuelEstimated = stats.getBoolean("fuel_estimated"),
            uploadedSeq = lastSeq,
            synced = true,
        )
    }

    private fun samples(tripId: String): List<SampleEntity> {
        val result = mutableListOf<SampleEntity>()
        var after = -1
        while (true) {
            val page = array("/v1/trips/$tripId/samples/raw?after=$after&limit=$SAMPLE_PAGE")
            for (index in 0 until page.length()) {
                val item = page.getJSONObject(index)
                result += SampleEntity(
                    tripId = tripId,
                    seq = item.getInt("seq"),
                    timeMs = time(item.getString("ts")),
                    lat = item.doubleOrNull("lat"),
                    lon = item.doubleOrNull("lon"),
                    accuracyM = item.doubleOrNull("accuracy_m"),
                    altitudeM = item.doubleOrNull("altitude_m"),
                    gpsSpeedKmh = item.doubleOrNull("gps_speed_kmh"),
                    obdSpeedKmh = item.doubleOrNull("obd_speed_kmh"),
                    rpm = item.doubleOrNull("rpm"),
                    coolantC = item.doubleOrNull("coolant_c"),
                    loadPercent = item.doubleOrNull("load_pct"),
                    mafGs = item.doubleOrNull("maf_gs"),
                    mapKpa = item.doubleOrNull("map_kpa"),
                    fuelLph = item.doubleOrNull("fuel_lph"),
                    voltageV = item.doubleOrNull("voltage_v"),
                )
            }
            if (page.length() < SAMPLE_PAGE) break
            after = result.last().seq
        }
        return result
    }

    private fun restoreRecords() {
        RestoreState.set("Ripristino: errori, rifornimenti e diagnosi")
        val records = database.records()
        val faults = array("/v1/dtc-events?limit=500")
        for (index in 0 until faults.length()) {
            val item = faults.getJSONObject(index)
            records.insertFault(
                FaultEntity(
                    id = item.getString("id"),
                    code = item.getString("code"),
                    state = item.getString("state"),
                    observedAt = time(item.getString("observed_at")),
                    tripId = item.stringOrNull("trip_id"),
                    synced = true,
                ),
            )
        }
        val fuel = array("/v1/fuel-logs?limit=500")
        for (index in 0 until fuel.length()) {
            val item = fuel.getJSONObject(index)
            records.insertFuelIfMissing(
                FuelEntity(
                    id = item.getString("id"),
                    filledAt = time(item.getString("filled_at")),
                    liters = item.getDouble("liters"),
                    totalEur = item.doubleOrNull("total_eur"),
                    odometerKm = item.getInt("odometer_km"),
                    fullTank = item.getBoolean("full_tank"),
                    synced = true,
                ),
            )
        }
        val diagnostics = database.diagnostics()
        val scans = array("/v1/diagnostics/scans?limit=100")
        for (index in 0 until scans.length()) {
            val item = scans.getJSONObject(index)
            diagnostics.insertScan(
                DiagnosticScanEntity(
                    id = item.getString("id"),
                    startedAt = time(item.getString("started_at")),
                    finishedAt = time(item.getString("finished_at")),
                    voltageV = item.doubleOrNull("voltage_v"),
                    ecusJson = item.getJSONArray("ecus").toString(),
                    synced = true,
                ),
            )
        }
        val clears = array("/v1/diagnostics/clears?limit=500")
        for (index in 0 until clears.length()) {
            val item = clears.getJSONObject(index)
            diagnostics.insertClear(
                ClearEventEntity(
                    id = item.getString("id"),
                    at = time(item.getString("at")),
                    ecuAddress = item.getInt("ecu_address"),
                    ecuName = item.getString("ecu_name"),
                    protocol = item.stringOrNull("protocol"),
                    success = item.getBoolean("success"),
                    message = item.getString("message"),
                    beforeJson = item.getJSONArray("before").toString(),
                    afterJson = if (item.isNull("after")) null else item.getJSONArray("after").toString(),
                    synced = true,
                ),
            )
        }
    }

    private companion object {
        const val PAGE = 50
        const val SAMPLE_PAGE = 2_000
    }
}
