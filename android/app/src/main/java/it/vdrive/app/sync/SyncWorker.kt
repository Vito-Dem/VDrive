package it.vdrive.app.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import it.vdrive.app.AppStore
import it.vdrive.app.data.VDriveDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Avanzamento della sincronizzazione, mostrato nelle impostazioni; null quando non è in corso. */
object SyncState {
    private val mutable = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = mutable.asStateFlow()

    fun set(text: String?) {
        mutable.value = text
    }
}

object SyncScheduler {
    private val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    fun syncNow(context: Context) {
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(constraints)
            // Chiesta dall'utente o a fine viaggio: il risparmio energetico la limita meno.
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        // Una richiesta durante un invio in corso viene accodata, non scartata.
        WorkManager.getInstance(context).enqueueUniqueWork("sync-now", ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }

    fun schedulePeriodic(context: Context) {
        val request = PeriodicWorkRequestBuilder<SyncWorker>(6, TimeUnit.HOURS).setConstraints(constraints).build()
        WorkManager.getInstance(context)
            .enqueueUniquePeriodicWork("sync-periodic", ExistingPeriodicWorkPolicy.KEEP, request)
    }
}

/** Invia a blocchi e ricorda il punto raggiunto, così riprende senza duplicare. */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        // Quella periodica e quella richiesta possono partire insieme: una aspetta l'altra,
        // poi trova già inviato quello che c'era da inviare.
        running.withLock {
            try {
                sync { ensureActive() }
            } finally {
                SyncState.set(null)
            }
        }
    }

    private fun sync(checkActive: () -> Unit): Result {
        if (!TokenVault(applicationContext).isConnected) return Result.success()
        SyncState.set("Sincronizzazione in corso…")
        return try {
            upload(checkActive)
            AppStore.setLastSync(applicationContext, System.currentTimeMillis(), null)
            Result.success()
        } catch (error: SessionExpiredException) {
            AppStore.setLastSync(applicationContext, null, "Accedi di nuovo con email e password")
            Result.failure()
        } catch (error: ServerErrorException) {
            AppStore.log(applicationContext, "Sincronizzazione: ${error.message}")
            AppStore.setLastSync(applicationContext, null, "Il server ha risposto con un errore (${error.status}): riprovo da solo")
            Result.retry()
        } catch (error: IOException) {
            AppStore.log(applicationContext, "Sincronizzazione interrotta: ${error.javaClass.simpleName} ${error.message.orEmpty()}")
            AppStore.setLastSync(applicationContext, null, "Connessione interrotta: riprovo da solo")
            Result.retry()
        }
    }

    /** [checkActive] ferma l'invio tra un blocco e l'altro quando Android annulla il lavoro. */
    private fun upload(checkActive: () -> Unit) {
        val database = VDriveDatabase.get(applicationContext)
        val trips = database.trips()
        val records = database.records()
        val api = ApiClient(applicationContext)

        val pending = trips.findUnsynced()
        for ((index, trip) in pending.withIndex()) {
            SyncState.set("Sincronizzazione in corso: viaggio ${index + 1} di ${pending.size}")
            api.uploadTripStart(trip)
            var uploaded = trip.uploadedSeq
            while (true) {
                checkActive()
                val batch = trips.samplesAfter(trip.id, uploaded, SAMPLES_BATCH)
                if (batch.isEmpty()) break
                api.uploadSamples(trip.id, batch)
                uploaded = batch.last().seq
                trips.setUploadedSeq(trip.id, uploaded)
            }
            api.uploadTripEnd(trip)
            trips.markSynced(trip.id)
        }
        SyncState.set("Sincronizzazione in corso: errori, rifornimenti e diagnosi")
        for (fault in records.unsyncedFaults()) {
            api.uploadFault(fault)
            records.markFaultSynced(fault.id)
        }
        for (entry in records.unsyncedFuel()) {
            if (entry.deleted) {
                api.deleteFuel(entry.id)
                records.removeFuel(entry.id)
            } else {
                api.uploadFuel(entry)
                records.markFuelSynced(entry.id)
            }
        }
        val fuel = api.fuel()
        // Con l'elenco pieno i più vecchi non ci sono: non vanno presi per eliminati.
        records.alignFuel(fuel, since = if (fuel.size < ApiClient.FUEL_LIMIT) 0 else fuel.last().filledAt)
        // Per ultima: un server non ancora aggiornato risponde 404 e non deve bloccare il resto.
        val diagnostics = database.diagnostics()
        for (scan in diagnostics.unsyncedScans()) {
            api.uploadScan(scan)
            diagnostics.markScanSynced(scan.id)
        }
        for (event in diagnostics.unsyncedClears()) {
            api.uploadClear(event)
            diagnostics.markClearSynced(event.id)
        }
        val explorations = database.explorations()
        for (exploration in explorations.needingSync()) {
            api.uploadExploration(exploration)
            explorations.markSynced(exploration.id, exploration.finishedAt, exploration.nextIdentifier, exploration.message)
            while (true) {
                checkActive()
                val batch = explorations.unsyncedEntries(exploration.id, ENTRIES_BATCH)
                if (batch.isEmpty()) break
                api.uploadExplorationEntries(exploration.id, batch)
                explorations.saveEntries(batch.map { it.copy(synced = true) })
            }
        }
    }

    private companion object {
        // I massimi accettati dal server.
        const val SAMPLES_BATCH = 2_000
        const val ENTRIES_BATCH = 1_000
        val running = Mutex()
    }
}
